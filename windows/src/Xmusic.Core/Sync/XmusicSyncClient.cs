using System.IO.Compression;
using System.Net;
using System.Net.Http.Headers;
using System.Net.WebSockets;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using Xmusic.Core.Models;
using Xmusic.Core.Storage;

namespace Xmusic.Core.Sync;

public static class SyncModules
{
    public const string Playlists = "playlists";
    public const string ListeningStats = "listening_stats";
    public const string Settings = "settings";
    public const string EqProfiles = "eq_profiles";
    public const string DislikeRules = "dislike_rules";
    public const string UserApis = "user_apis";

    public static readonly string[] All =
    [
        Playlists, ListeningStats, Settings, EqProfiles, DislikeRules, UserApis,
    ];

    public static readonly string[] DefaultEnabled =
    [
        Playlists, ListeningStats, Settings, EqProfiles, DislikeRules,
    ];
}

public interface ISyncTokenStore
{
    string? LoadToken(string account);
    bool SaveToken(string account, string token);
    void DeleteToken(string account);
}

public sealed class InMemorySyncTokenStore : ISyncTokenStore
{
    private readonly object _lock = new();
    private readonly Dictionary<string, string> _map = new(StringComparer.Ordinal);

    public string? LoadToken(string account) { lock (_lock) { return _map.GetValueOrDefault(account); } }
    public bool SaveToken(string account, string token) { lock (_lock) { _map[account] = token; return true; } }
    public void DeleteToken(string account) { lock (_lock) { _map.Remove(account); } }
}

/// <summary>
/// Windows DPAPI (`CryptProtectData` / `CryptUnprotectData`, CurrentUser scope) encrypted token store.
/// Zero reflection, zero extra packages, 100% NativeAOT-safe.
/// </summary>
public sealed class WindowsDpapiSyncTokenStore : ISyncTokenStore
{
    private readonly string _dir;

    public WindowsDpapiSyncTokenStore(string directoryPath)
    {
        _dir = directoryPath;
        Directory.CreateDirectory(_dir);
    }

    private string PathFor(string account)
    {
        string safe = string.Concat(account.Select(c => char.IsLetterOrDigit(c) || c == '_' ? c : '_'));
        return Path.Combine(_dir, $"sync_{safe}.dpapi");
    }

    public string? LoadToken(string account)
    {
        try
        {
            string path = PathFor(account);
            if (!File.Exists(path)) return null;
            byte[] encrypted = File.ReadAllBytes(path);
            if (encrypted.Length == 0) return null;
            byte[] plain = OperatingSystem.IsWindows() ? UnprotectWindows(encrypted) : encrypted;
            string s = Encoding.UTF8.GetString(plain);
            return string.IsNullOrWhiteSpace(s) ? null : s;
        }
        catch
        {
            return null;
        }
    }

    public bool SaveToken(string account, string token)
    {
        try
        {
            Directory.CreateDirectory(_dir);
            byte[] plain = Encoding.UTF8.GetBytes(token);
            byte[] data = OperatingSystem.IsWindows() ? ProtectWindows(plain) : plain;
            File.WriteAllBytes(PathFor(account), data);
            return true;
        }
        catch
        {
            return false;
        }
    }

    public void DeleteToken(string account)
    {
        try
        {
            string path = PathFor(account);
            if (File.Exists(path)) File.Delete(path);
        }
        catch { }
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct DataBlob
    {
        public int cbData;
        public nint pbData;
    }

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool CryptProtectData(
        ref DataBlob pDataIn,
        string? szDataDescr,
        nint pOptionalEntropy,
        nint pvReserved,
        nint pPromptStruct,
        uint dwFlags,
        out DataBlob pDataOut);

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool CryptUnprotectData(
        ref DataBlob pDataIn,
        nint ppszDataDescr,
        nint pOptionalEntropy,
        nint pvReserved,
        nint pPromptStruct,
        uint dwFlags,
        out DataBlob pDataOut);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern nint LocalFree(nint hMem);

    private static unsafe byte[] ProtectWindows(byte[] plain)
    {
        fixed (byte* ptr = plain)
        {
            var input = new DataBlob { cbData = plain.Length, pbData = (nint)ptr };
            if (!CryptProtectData(ref input, "XmusicSyncToken", 0, 0, 0, 0x01 /* CRYPTPROTECT_UI_FORBIDDEN */, out var output))
            {
                throw new InvalidOperationException($"CryptProtectData failed (err={Marshal.GetLastWin32Error()})");
            }
            try
            {
                var result = new byte[output.cbData];
                Marshal.Copy(output.pbData, result, 0, output.cbData);
                return result;
            }
            finally
            {
                LocalFree(output.pbData);
            }
        }
    }

    private static unsafe byte[] UnprotectWindows(byte[] encrypted)
    {
        fixed (byte* ptr = encrypted)
        {
            var input = new DataBlob { cbData = encrypted.Length, pbData = (nint)ptr };
            if (!CryptUnprotectData(ref input, 0, 0, 0, 0, 0x01 /* CRYPTPROTECT_UI_FORBIDDEN */, out var output))
            {
                throw new InvalidOperationException($"CryptUnprotectData failed (err={Marshal.GetLastWin32Error()})");
            }
            try
            {
                var result = new byte[output.cbData];
                Marshal.Copy(output.pbData, result, 0, output.cbData);
                return result;
            }
            finally
            {
                LocalFree(output.pbData);
            }
        }
    }
}

public sealed record SyncStateSnapshot(
    bool IsPaired,
    string ServerUrl,
    string ServerName,
    string DeviceId,
    string DeviceName,
    bool IsConnected,
    bool IsSyncing,
    long LastSyncAt,
    int DeviceCount,
    string? LastError
);

/// <summary>
/// Full 6-module bidirectional cloud sync client communicating with Go `sync-server`
/// (POST /api/v1/auth/pair with platform="windows", Gzip REST, WebSocket 30s heartbeat).
/// </summary>
public sealed class XmusicSyncClient : IDisposable
{
    public const string KeySyncConfig = "@xmusic_cloud_sync_v1";
    public const string KeyDislikeRules = "@dislike_list";
    public const string KeyUserApis = "@user_api_list_v1";
    public const string PlatformName = "windows";

    private static readonly HttpClient SharedHttp = new(new SocketsHttpHandler
    {
        AutomaticDecompression = DecompressionMethods.All,
        ConnectTimeout = TimeSpan.FromSeconds(15),
        PooledConnectionLifetime = TimeSpan.FromMinutes(5),
    })
    {
        Timeout = TimeSpan.FromSeconds(30),
    };

    private readonly XmusicStorageEngine _storage;
    private readonly PlaylistRepository _playlists;
    private readonly ListeningStatsRepository _stats;
    private readonly ISyncTokenStore _tokenStore;
    private readonly Func<AppSettings> _getSettings;
    private readonly Action<AppSettings, string> _applySettings;
    private readonly Func<JsonObject>? _exportUserApis;
    private readonly Action<JsonObject>? _applyUserApis;
    private readonly SemaphoreSlim _syncLock = new(1, 1);

    private string _serverUrl = string.Empty;
    private string _serverName = string.Empty;
    private string _deviceId = string.Empty;
    private string _deviceName = string.Empty;
    private string _token = string.Empty;
    private readonly HashSet<string> _enabledModules = new(SyncModules.DefaultEnabled, StringComparer.Ordinal);
    private readonly Dictionary<string, long> _revisions = new(StringComparer.Ordinal);
    private readonly HashSet<string> _dirtyModules = new(StringComparer.Ordinal);
    private long _lastSyncAt;
    private int _deviceCount;
    private bool _isConnected;
    private bool _isSyncing;
    private string? _lastError;

    private CancellationTokenSource? _wsCts;
    private bool _disposed;

    public event Action<SyncStateSnapshot>? StateChanged;

    public bool IsPaired =>
        !string.IsNullOrWhiteSpace(_serverUrl)
        && !string.IsNullOrWhiteSpace(_deviceId)
        && !string.IsNullOrWhiteSpace(_token);

    public SyncStateSnapshot Snapshot => new(
        IsPaired, _serverUrl, _serverName, _deviceId, _deviceName,
        _isConnected, _isSyncing, _lastSyncAt, _deviceCount, _lastError
    );

    public XmusicSyncClient(
        XmusicStorageEngine storage,
        PlaylistRepository playlists,
        ListeningStatsRepository stats,
        ISyncTokenStore tokenStore,
        Func<AppSettings> getSettings,
        Action<AppSettings, string> applySettings,
        Func<JsonObject>? exportUserApis = null,
        Action<JsonObject>? applyUserApis = null)
    {
        _storage = storage;
        _playlists = playlists;
        _stats = stats;
        _tokenStore = tokenStore;
        _getSettings = getSettings;
        _applySettings = applySettings;
        _exportUserApis = exportUserApis;
        _applyUserApis = applyUserApis;
        LoadConfig();
    }

    public static string NormalizeServerUrl(string raw)
    {
        string trimmed = raw.Trim().TrimEnd('/');
        if (string.IsNullOrEmpty(trimmed)) throw new ArgumentException("Server URL cannot be empty");
        if (!trimmed.Contains("://", StringComparison.Ordinal))
        {
            trimmed = "https://" + trimmed;
        }
        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var uri))
        {
            throw new ArgumentException("Invalid sync server URL");
        }
        bool isHttp = string.Equals(uri.Scheme, Uri.UriSchemeHttp, StringComparison.OrdinalIgnoreCase);
        bool isHttps = string.Equals(uri.Scheme, Uri.UriSchemeHttps, StringComparison.OrdinalIgnoreCase);
        if (!isHttp && !isHttps) throw new ArgumentException("Only http(s) URLs are supported");
        if (isHttp && !IsLocalOrLanHost(uri.Host))
        {
            throw new ArgumentException("Public sync servers must use HTTPS");
        }
        return uri.AbsoluteUri.TrimEnd('/');
    }

    private static bool IsLocalOrLanHost(string host)
    {
        string h = host.Trim('[', ']').ToLowerInvariant();
        if (h == "localhost" || h.EndsWith(".localhost") || h.EndsWith(".local") || h == "::1") return true;
        if (IPAddress.TryParse(h, out var ip) && ip.AddressFamily == System.Net.Sockets.AddressFamily.InterNetwork)
        {
            byte[] b = ip.GetAddressBytes();
            return b[0] == 127 || b[0] == 10 || (b[0] == 172 && b[1] >= 16 && b[1] <= 31) || (b[0] == 192 && b[1] == 168);
        }
        return false;
    }

    public static string ToWebSocketUrl(string httpBase)
    {
        if (httpBase.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
            return "wss://" + httpBase[8..] + "/api/v1/ws";
        if (httpBase.StartsWith("http://", StringComparison.OrdinalIgnoreCase))
            return "ws://" + httpBase[7..] + "/api/v1/ws";
        return "wss://" + httpBase + "/api/v1/ws";
    }

    public async Task PairAsync(string rawServerUrl, string secret, string deviceName)
    {
        string baseUrl = NormalizeServerUrl(rawServerUrl);
        string cleanSecret = secret.Trim();
        if (string.IsNullOrEmpty(cleanSecret)) throw new ArgumentException("Pair code / master key cannot be empty");
        string cleanDevice = string.IsNullOrWhiteSpace(deviceName) ? Environment.MachineName : deviceName.Trim();

        _lastError = null;
        EmitState();

        var body = new JsonObject
        {
            ["secret"] = cleanSecret,
            ["deviceName"] = cleanDevice,
            ["platform"] = PlatformName,
        };

        var resp = await SendJsonAsync($"{baseUrl}/api/v1/auth/pair", HttpMethod.Post, token: null, body, gzip: false).ConfigureAwait(false);
        string deviceId = resp["deviceId"]?.GetValue<string>() ?? string.Empty;
        string token = resp["token"]?.GetValue<string>() ?? string.Empty;
        if (string.IsNullOrEmpty(deviceId) || string.IsNullOrEmpty(token))
        {
            throw new InvalidOperationException("Invalid pair response from sync server");
        }

        _serverUrl = baseUrl;
        _serverName = resp["serverName"]?.GetValue<string>() ?? string.Empty;
        _deviceId = deviceId;
        _deviceName = resp["deviceName"]?.GetValue<string>() ?? cleanDevice;
        _token = token;
        _revisions.Clear();
        _dirtyModules.Clear();
        _tokenStore.SaveToken($"sync_token_{deviceId}", token);
        SaveConfig();
        EmitState();

        StartWebSocketLoop();
        await SyncAllAsync().ConfigureAwait(false);
    }

    public void Unpair()
    {
        StopWebSocketLoop();
        if (!string.IsNullOrEmpty(_deviceId)) _tokenStore.DeleteToken($"sync_token_{_deviceId}");
        _serverUrl = string.Empty;
        _serverName = string.Empty;
        _deviceId = string.Empty;
        _deviceName = string.Empty;
        _token = string.Empty;
        _revisions.Clear();
        _dirtyModules.Clear();
        _isConnected = false;
        _lastError = null;
        SaveConfig();
        EmitState();
    }

    public void MarkModuleDirty(string module)
    {
        if (!IsPaired || !_enabledModules.Contains(module)) return;
        _dirtyModules.Add(module);
        SaveConfig();
    }

    public void StartIfPaired()
    {
        if (!IsPaired) return;
        StartWebSocketLoop();
        _ = SyncAllAsync();
    }

    public async Task SyncAllAsync()
    {
        if (!IsPaired) return;
        await _syncLock.WaitAsync().ConfigureAwait(false);
        _isSyncing = true;
        _lastError = null;
        EmitState();
        try
        {
            var summary = await SendJsonAsync($"{_serverUrl}/api/v1/sync/summary", HttpMethod.Get, _token, null, gzip: false).ConfigureAwait(false);
            _deviceCount = summary["deviceCount"] is JsonValue dc && dc.TryGetValue<int>(out var cnt) ? cnt : _deviceCount;
            if (summary["serverName"] is JsonValue sn && sn.TryGetValue<string>(out var snStr) && !string.IsNullOrEmpty(snStr))
            {
                _serverName = snStr;
            }
            var remoteMods = summary["modules"] as JsonObject ?? new JsonObject();

            foreach (string mod in SyncModules.All)
            {
                if (!IsPaired || !_enabledModules.Contains(mod)) continue;
                long localRev = _revisions.GetValueOrDefault(mod);
                long remoteRev = remoteMods[mod] is JsonObject mObj && mObj["revision"] is JsonValue rv && rv.TryGetValue<long>(out var r) ? r : 0;
                bool isDirty = _dirtyModules.Contains(mod);

                if (mod == SyncModules.Settings && localRev == 0 && remoteRev > 0 && !isDirty)
                {
                    await PullModuleAsync(mod).ConfigureAwait(false);
                }
                else if (isDirty || (localRev == 0 && remoteRev == 0))
                {
                    await PushModuleAsync(mod, localRev).ConfigureAwait(false);
                }
                else if (remoteRev > localRev)
                {
                    await PullModuleAsync(mod).ConfigureAwait(false);
                }
            }

            _lastSyncAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            SaveConfig();
        }
        catch (Exception ex)
        {
            _lastError = ex.Message;
        }
        finally
        {
            _isSyncing = false;
            _syncLock.Release();
            EmitState();
        }
    }

    private async Task PushModuleAsync(string module, long baseRev)
    {
        var payload = ExportLocalModule(module);
        var req = new JsonObject
        {
            ["baseRevision"] = baseRev,
            ["payload"] = payload,
        };
        var resp = await SendJsonAsync($"{_serverUrl}/api/v1/sync/modules/{module}", HttpMethod.Post, _token, req, gzip: true).ConfigureAwait(false);
        long newRev = resp["revision"] is JsonValue rv && rv.TryGetValue<long>(out var r) ? r : baseRev;
        bool merged = resp["merged"] is JsonValue mv && mv.TryGetValue<bool>(out var m) && m;
        if ((merged || module == SyncModules.ListeningStats) && resp["payload"] is JsonObject serverPayload)
        {
            ApplyRemoteModule(module, serverPayload);
        }
        _revisions[module] = newRev;
        _dirtyModules.Remove(module);
        SaveConfig();
    }

    private async Task PullModuleAsync(string module)
    {
        var resp = await SendJsonAsync($"{_serverUrl}/api/v1/sync/modules/{module}", HttpMethod.Get, _token, null, gzip: false).ConfigureAwait(false);
        long rev = resp["revision"] is JsonValue rv && rv.TryGetValue<long>(out var r) ? r : 0;
        if (resp["payload"] is JsonObject payload)
        {
            ApplyRemoteModule(module, payload);
            _revisions[module] = rev;
            _dirtyModules.Remove(module);
            SaveConfig();
        }
    }

    private JsonObject ExportLocalModule(string module) => module switch
    {
        SyncModules.Playlists => _playlists.ExportSyncPayload(),
        SyncModules.ListeningStats => _stats.ExportSyncShard(),
        SyncModules.Settings => SettingsCodec.ExportSyncableSettings(
            _storage.GetItem(SettingsCodec.KeySetting) ?? SettingsCodec.MergeSettingsJson(null, _getSettings()),
            includeApiSource: _enabledModules.Contains(SyncModules.UserApis)
        ),
        SyncModules.EqProfiles => EqPresets.ExportSyncableProfiles(_storage.GetItem(EqPresets.KeyEqProfiles)),
        SyncModules.DislikeRules => new JsonObject { ["rules"] = _storage.GetItem(KeyDislikeRules) ?? string.Empty },
        SyncModules.UserApis => _exportUserApis?.Invoke() ?? new JsonObject { ["scripts"] = new JsonArray() },
        _ => new JsonObject(),
    };

    private void ApplyRemoteModule(string module, JsonObject payload)
    {
        switch (module)
        {
            case SyncModules.Playlists:
                _playlists.ApplyRemoteSyncPayload(payload);
                break;
            case SyncModules.ListeningStats:
                _stats.ApplyRemotePayload(payload);
                break;
            case SyncModules.Settings:
            {
                string existing = _storage.GetItem(SettingsCodec.KeySetting) ?? SettingsCodec.MergeSettingsJson(null, _getSettings());
                var mergedObj = JsonNode.Parse(existing) as JsonObject ?? new JsonObject();
                foreach (var kv in payload)
                {
                    if (SettingsCodec.IsLocalOnlyKey(kv.Key)) continue;
                    mergedObj[kv.Key] = kv.Value?.DeepClone();
                }
                string mergedRaw = mergedObj.ToJsonString();
                _storage.SetItem(SettingsCodec.KeySetting, mergedRaw);
                _applySettings(SettingsCodec.ParseSettingsJson(mergedRaw), mergedRaw);
                break;
            }
            case SyncModules.EqProfiles:
                _storage.SetItem(EqPresets.KeyEqProfiles, payload.ToJsonString());
                break;
            case SyncModules.DislikeRules:
                if (payload["rules"] is JsonValue rv && rv.TryGetValue<string>(out var rules))
                {
                    _storage.SetItem(KeyDislikeRules, rules);
                }
                break;
            case SyncModules.UserApis:
                _applyUserApis?.Invoke(payload);
                break;
        }
    }

    private void StartWebSocketLoop()
    {
        StopWebSocketLoop();
        if (!IsPaired) return;
        var cts = new CancellationTokenSource();
        _wsCts = cts;
        _ = Task.Run(() => WebSocketLoopAsync(cts.Token));
    }

    private void StopWebSocketLoop()
    {
        _wsCts?.Cancel();
        _wsCts = null;
        _isConnected = false;
    }

    private async Task WebSocketLoopAsync(CancellationToken ct)
    {
        int[] delaysSec = [2, 4, 8, 15, 30];
        int attempt = 0;
        while (!ct.IsCancellationRequested && IsPaired)
        {
            using var ws = new ClientWebSocket();
            ws.Options.SetRequestHeader("Authorization", $"Bearer {_token}");
            ws.Options.KeepAliveInterval = TimeSpan.FromSeconds(30);
            try
            {
                await ws.ConnectAsync(new Uri(ToWebSocketUrl(_serverUrl)), ct).ConfigureAwait(false);
                attempt = 0;
                _isConnected = true;
                EmitState();

                byte[] buf = new byte[8192];
                while (ws.State == WebSocketState.Open && !ct.IsCancellationRequested)
                {
                    var res = await ws.ReceiveAsync(buf, ct).ConfigureAwait(false);
                    if (res.MessageType == WebSocketMessageType.Close) break;
                    if (res.MessageType == WebSocketMessageType.Text && res.Count > 0)
                    {
                        string msg = Encoding.UTF8.GetString(buf, 0, res.Count);
                        if (msg.Contains("module_updated", StringComparison.OrdinalIgnoreCase))
                        {
                            _ = SyncAllAsync();
                        }
                    }
                }
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch
            {
                // Reconnect with backoff
            }
            finally
            {
                _isConnected = false;
                EmitState();
            }

            if (ct.IsCancellationRequested) break;
            int wait = delaysSec[Math.Min(attempt++, delaysSec.Length - 1)];
            try { await Task.Delay(TimeSpan.FromSeconds(wait), ct).ConfigureAwait(false); }
            catch (OperationCanceledException) { break; }
        }
    }

    private static async Task<JsonObject> SendJsonAsync(string url, HttpMethod method, string? token, JsonObject? body, bool gzip)
    {
        using var req = new HttpRequestMessage(method, url);
        if (!string.IsNullOrEmpty(token))
        {
            req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);
        }
        if (body is not null)
        {
            byte[] jsonBytes = Encoding.UTF8.GetBytes(body.ToJsonString());
            if (gzip)
            {
                using var ms = new MemoryStream();
                using (var gz = new GZipStream(ms, CompressionLevel.Fastest, leaveOpen: true))
                {
                    gz.Write(jsonBytes, 0, jsonBytes.Length);
                }
                var content = new ByteArrayContent(ms.ToArray());
                content.Headers.ContentType = new MediaTypeHeaderValue("application/json");
                content.Headers.ContentEncoding.Add("gzip");
                req.Content = content;
            }
            else
            {
                req.Content = new StringContent(body.ToJsonString(), Encoding.UTF8, "application/json");
            }
        }

        using var resp = await SharedHttp.SendAsync(req).ConfigureAwait(false);
        string text = await resp.Content.ReadAsStringAsync().ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode)
        {
            throw new HttpRequestException($"HTTP {(int)resp.StatusCode}: {text}");
        }
        return JsonNode.Parse(text) as JsonObject ?? new JsonObject();
    }

    private void LoadConfig()
    {
        string? raw = _storage.GetItem(KeySyncConfig);
        if (string.IsNullOrWhiteSpace(raw)) return;
        try
        {
            if (JsonNode.Parse(raw) is not JsonObject obj) return;
            _serverUrl = obj["serverUrl"]?.GetValue<string>() ?? string.Empty;
            _serverName = obj["serverName"]?.GetValue<string>() ?? string.Empty;
            _deviceId = obj["deviceId"]?.GetValue<string>() ?? string.Empty;
            _deviceName = obj["deviceName"]?.GetValue<string>() ?? string.Empty;
            _lastSyncAt = obj["lastSyncAt"] is JsonValue lv && lv.TryGetValue<long>(out var l) ? l : 0;

            if (!string.IsNullOrEmpty(_deviceId))
            {
                _token = _tokenStore.LoadToken($"sync_token_{_deviceId}") ?? string.Empty;
            }
            if (obj["revisions"] is JsonObject revObj)
            {
                foreach (var kv in revObj)
                {
                    if (kv.Value is JsonValue rv && rv.TryGetValue<long>(out var r)) _revisions[kv.Key] = r;
                }
            }
            if (obj["dirtyModules"] is JsonArray dmArr)
            {
                foreach (var n in dmArr)
                {
                    if (n is JsonValue dv && dv.TryGetValue<string>(out var s)) _dirtyModules.Add(s);
                }
            }
        }
        catch (JsonException) { }
    }

    private void SaveConfig()
    {
        var revObj = new JsonObject();
        foreach (var kv in _revisions) revObj[kv.Key] = kv.Value;

        var enabledArr = new JsonArray();
        foreach (var m in _enabledModules.OrderBy(x => x, StringComparer.Ordinal)) enabledArr.Add((JsonNode)JsonValue.Create(m));

        var dirtyArr = new JsonArray();
        foreach (var m in _dirtyModules.OrderBy(x => x, StringComparer.Ordinal)) dirtyArr.Add((JsonNode)JsonValue.Create(m));

        var obj = new JsonObject
        {
            ["serverUrl"] = _serverUrl,
            ["serverName"] = _serverName,
            ["deviceId"] = _deviceId,
            ["deviceName"] = _deviceName,
            ["token"] = string.Empty, // Always stored encrypted in DPAPI token store
            ["enabledModules"] = enabledArr,
            ["revisions"] = revObj,
            ["dirtyModules"] = dirtyArr,
            ["lastSyncAt"] = _lastSyncAt,
        };
        _storage.SetItem(KeySyncConfig, obj.ToJsonString());
    }

    private void EmitState() => StateChanged?.Invoke(Snapshot);

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        StopWebSocketLoop();
        _syncLock.Dispose();
    }
}
