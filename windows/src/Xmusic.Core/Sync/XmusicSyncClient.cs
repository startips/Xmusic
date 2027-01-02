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
    string? LastError,
    bool StatsRequirePairing = false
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
    private object Gate => _storage.MutationLock;
    private bool StatsRequirePairing => _deviceId.Length > 0 && _stats.LegacyDeviceId == _deviceId;
    private readonly Dictionary<string, long> _edits = new(StringComparer.Ordinal);
    private readonly Dictionary<string, long> _moduleChanges = new(StringComparer.Ordinal);
    private readonly Dictionary<string, CancellationTokenSource> _delays = new(StringComparer.Ordinal);
    private CancellationTokenSource _session = new();
    private long? _statsEpoch;
    private JsonObject? _initialSettings;
    private int _pairAttempt;

    internal HttpClient Http { get; init; } = SharedHttp;
    internal bool EnableWebSocket { get; init; } = true;
    internal TimeSpan UploadDelay { get; init; } = TimeSpan.FromSeconds(1.5);
    internal TimeSpan StatsUploadDelay { get; init; } = TimeSpan.FromSeconds(15);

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

    private bool _wsStarted;
    private bool _disposed;

    public event Action<SyncStateSnapshot>? StateChanged;
    public event Action<string>? DislikeRulesReceived;

    public bool IsPaired
    {
        get
        {
            lock (Gate) return !_disposed && !string.IsNullOrWhiteSpace(_serverUrl)
                && !string.IsNullOrWhiteSpace(_deviceId) && !string.IsNullOrWhiteSpace(_token);
        }
    }

    public SyncStateSnapshot Snapshot
    {
        get
        {
            lock (Gate) return new(IsPaired, _serverUrl, _serverName, _deviceId, _deviceName,
                _isConnected, _isSyncing, _lastSyncAt, _deviceCount, _lastError, StatsRequirePairing);
        }
    }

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
        _playlists.LocalPlaylistMutated += OnPlaylistsChanged;
        _stats.LocalStatsMutated += OnLocalStatsChanged;
    }

    private void OnPlaylistsChanged() => MarkModuleDirty(SyncModules.Playlists);
    private void OnLocalStatsChanged() => MarkModuleDirty(SyncModules.ListeningStats);

    public AppSettings SaveSettings(AppSettings settings, bool markSyncDirty, AppSettings? previous = null)
    {
        lock (Gate)
        {
            if (_disposed) return settings;
            string? existing = _storage.GetItem(SettingsCodec.KeySetting);
            string merged = previous is not null
                ? SettingsCodec.MergeSettingsDeltaJson(existing, previous, settings)
                : SettingsCodec.MergeSettingsJson(existing, settings);
            _storage.SetItem(SettingsCodec.KeySetting, merged);
            if (markSyncDirty) MarkModuleDirty(SyncModules.Settings);
            return SettingsCodec.ParseSettingsJson(merged);
        }
    }

    public bool IsModuleEnabled(string module)
    {
        lock (Gate) return _enabledModules.Contains(module);
    }

    public void SetModuleEnabled(string module, bool enabled)
    {
        if (!SyncModules.All.Contains(module)) throw new ArgumentOutOfRangeException(nameof(module));
        lock (Gate)
        {
            if (_disposed || _enabledModules.Contains(module) == enabled) return;
            if (enabled) _enabledModules.Add(module);
            else _enabledModules.Remove(module);

            // Merge the two collections again after a period with sync disabled.
            _moduleChanges[module] = _moduleChanges.GetValueOrDefault(module) + 1;
            _revisions.Remove(module);
            if (module == SyncModules.Settings) _initialSettings = enabled ? ExportLocalModule(module) : null;
            CancelDelay(module);
            if (enabled && IsPaired && module != SyncModules.Settings) _dirtyModules.Add(module);
            else _dirtyModules.Remove(module);
            SaveConfig();
        }
        EmitState();
        if (enabled) _ = SyncAllAsync();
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

        int attempt;
        lock (Gate)
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            attempt = ++_pairAttempt;
            _lastError = null;
        }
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

        lock (Gate)
        {
            if (_disposed || attempt != _pairAttempt) return;
            if (!_tokenStore.SaveToken($"sync_token_{deviceId}", token))
                throw new InvalidOperationException("Could not save the device token");
            EndSession();
            if (_deviceId.Length > 0 && _deviceId != deviceId)
            {
                _tokenStore.DeleteToken($"sync_token_{_deviceId}");
                _stats.ResetLocalShard(keepPending: true);
            }
            _serverUrl = baseUrl;
            _serverName = resp["serverName"]?.GetValue<string>() ?? string.Empty;
            _deviceId = deviceId;
            _deviceName = resp["deviceName"]?.GetValue<string>() ?? cleanDevice;
            _token = token;
            _revisions.Clear();
            _dirtyModules.Clear();
            // A push with baseRevision=0 invokes the server's union merge. Pull existing
            // settings first so that defaults on a new device cannot replace them.
            _dirtyModules.UnionWith(_enabledModules);
            _dirtyModules.Remove(SyncModules.Settings);
            // Pairing can spend time syncing playlists before the first settings GET.
            // Persist a baseline so local edits during that wait also survive a retry.
            _initialSettings = _enabledModules.Contains(SyncModules.Settings) ? ExportLocalModule(SyncModules.Settings) : null;
            _lastSyncAt = 0;
            _statsEpoch = null;
            SaveConfig();
            StartWebSocketLoop();
        }
        EmitState();
        await SyncAllAsync().ConfigureAwait(false);
    }

    public void Unpair()
    {
        lock (Gate)
        {
            if (_disposed) return;
            ++_pairAttempt;
            EndSession();
            if (_deviceId.Length > 0)
            {
                _tokenStore.DeleteToken($"sync_token_{_deviceId}");
                _stats.ResetLocalShard(keepPending: true);
            }
            _serverUrl = _serverName = _deviceId = _deviceName = _token = string.Empty;
            _revisions.Clear();
            _dirtyModules.Clear();
            _initialSettings = null;
            _statsEpoch = null;
            _lastSyncAt = 0;
            _deviceCount = 0;
            _lastError = null;
            SaveConfig();
        }
        EmitState();
    }

    public void MarkModuleDirty(string module)
    {
        lock (Gate)
        {
            if (!IsPaired || !_enabledModules.Contains(module)) return;
            _edits[module] = _edits.GetValueOrDefault(module) + 1;
            if (_dirtyModules.Add(module)) SaveConfig();
            if (module == SyncModules.ListeningStats && StatsRequirePairing) return;
            // Continuous playback emits a change every five seconds. Keep the first
            // deadline for stats so the upload can't be postponed indefinitely.
            if (module == SyncModules.ListeningStats && _delays.ContainsKey(module)) return;
            CancelDelay(module);
            var delay = new CancellationTokenSource();
            _delays[module] = delay;
            _ = UploadAfterDelayAsync(module, delay);
        }
    }

    private void CancelDelay(string module)
    {
        if (_delays.Remove(module, out var delay)) delay.Cancel();
    }

    private async Task UploadAfterDelayAsync(string module, CancellationTokenSource delay)
    {
        try
        {
            await Task.Delay(module == SyncModules.ListeningStats ? StatsUploadDelay : UploadDelay, delay.Token).ConfigureAwait(false);
            lock (Gate)
            {
                if (_delays.GetValueOrDefault(module) != delay) return;
                _delays.Remove(module);
            }
            await SyncAsync(module).ConfigureAwait(false);
        }
        catch (OperationCanceledException) when (delay.IsCancellationRequested) { }
        finally { delay.Dispose(); }
    }

    public void StartIfPaired()
    {
        lock (Gate)
        {
            if (!IsPaired) return;
            StartWebSocketLoop();
        }
        _ = SyncAllAsync();
    }

    public Task SyncAllAsync() => SyncAsync(null);

    private async Task SyncAsync(string? dirtyModule)
    {
        string server, token;
        CancellationToken ct;
        lock (Gate)
        {
            if (!IsPaired) return;
            server = _serverUrl;
            token = _token;
            ct = _session.Token;
        }
        try { await _syncLock.WaitAsync(ct).ConfigureAwait(false); }
        catch (OperationCanceledException) { return; }
        try
        {
            lock (Gate)
            {
                if (ct.IsCancellationRequested || (dirtyModule != null && !_dirtyModules.Contains(dirtyModule))) return;
                _isSyncing = true;
                _lastError = null;
            }
            EmitState();
            var summary = await SendJsonAsync($"{server}/api/v1/sync/summary", HttpMethod.Get, token, null, false, ct).ConfigureAwait(false);
            var remoteMods = summary["modules"] as JsonObject ?? throw new JsonException("Missing sync module summary");
            bool statsRolledBack;
            lock (Gate)
            {
                ct.ThrowIfCancellationRequested();
                _deviceCount = summary["deviceCount"]?.GetValue<int>() ?? _deviceCount;
                _serverName = summary["serverName"]?.GetValue<string>() ?? _serverName;
                statsRolledBack = ObserveStatsEpoch(summary);
            }
            foreach (string module in SyncModules.All)
            {
                if (dirtyModule != null && module != dirtyModule
                    && !(statsRolledBack && module == SyncModules.ListeningStats)) continue;
                long remoteRev = remoteMods[module]?["revision"]?.GetValue<long>() ?? 0;
                await SyncModuleAsync(module, remoteRev, server, token, ct).ConfigureAwait(false);
            }

            lock (Gate)
            {
                ct.ThrowIfCancellationRequested();
                _lastSyncAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                SaveConfig();
            }
        }
        catch (Exception ex)
        {
            lock (Gate) { if (!ct.IsCancellationRequested) _lastError = ex.Message; }
        }
        finally
        {
            lock (Gate) { if (!ct.IsCancellationRequested) _isSyncing = false; }
            _syncLock.Release();
            if (!ct.IsCancellationRequested) EmitState();
        }
    }

    private async Task SyncModuleAsync(string module, long remoteRev, string server, string token, CancellationToken ct)
    {
        long before, baseRev, moduleVersion;
        JsonObject? request = null;
        lock (Gate)
        {
            ct.ThrowIfCancellationRequested();
            if (!_enabledModules.Contains(module)) return;
            // The old client persisted only the global aggregate. The server replaces
            // the entire device shard on POST and cannot return its previous value.
            if (module == SyncModules.ListeningStats && StatsRequirePairing) return;
            moduleVersion = _moduleChanges.GetValueOrDefault(module);
            before = _edits.GetValueOrDefault(module);
            baseRev = _revisions.GetValueOrDefault(module);
            // The server prefers existing values without a common settings base.
            // Pull once, then replay the keys edited since this device paired.
            bool firstSettingsPull = module == SyncModules.Settings && baseRev == 0 && remoteRev > 0;
            if (firstSettingsPull && (_initialSettings != null || !_dirtyModules.Contains(module)))
            {
                _initialSettings ??= ExportLocalModule(module);
            }
            else if (_dirtyModules.Contains(module) || (baseRev == 0 && remoteRev == 0))
            {
                request = new JsonObject { ["baseRevision"] = baseRev, ["payload"] = ExportLocalModule(module) };
            }
            else if (remoteRev <= baseRev) return;
        }

        bool push = request != null;
        var response = await SendJsonAsync($"{server}/api/v1/sync/modules/{module}", push ? HttpMethod.Post : HttpMethod.Get,
            token, request, push, ct).ConfigureAwait(false);
        long revision = response["revision"]?.GetValue<long>() ?? throw new JsonException("Missing module revision");
        bool merged = response["merged"]?.GetValue<bool>() == true;
        Action? afterLock;
        lock (Gate)
        {
            afterLock = CommitModuleResponseLocked(module, moduleVersion, before, baseRev, push, request, response, revision, merged, ct);
        }
        afterLock?.Invoke();
    }

    private Action? CommitModuleResponseLocked(
        string module,
        long moduleVersion,
        long before,
        long baseRev,
        bool push,
        JsonObject? request,
        JsonObject response,
        long revision,
        bool merged,
        CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        if (!_enabledModules.Contains(module) || moduleVersion != _moduleChanges.GetValueOrDefault(module)) return null;
        if (module == SyncModules.ListeningStats)
        {
            if (ObserveStatsEpoch(response) && push)
            {
                // The rollback raced the POST: refresh display now and replace the pre-rollback shard just accepted.
                Action? notify = response["payload"] is JsonObject rolledBackPayload
                    ? ApplyRemoteModule(module, rolledBackPayload)
                    : null;
                MarkModuleDirty(module);
                return notify;
            }
            if (push && response["payload"] is JsonObject) _stats.AcknowledgeUpload();
        }
        if (!push && revision <= baseRev) return null;
        if (!push && module == SyncModules.Settings && _initialSettings is not null && _dirtyModules.Contains(module))
        {
            var firstPull = response["payload"] as JsonObject ?? throw new JsonException("Missing settings");
            var notify = ApplySettings(firstPull, _initialSettings);
            _initialSettings = null;
            _revisions[module] = revision;
            SaveConfig();
            MarkModuleDirty(module);
            return notify;
        }
        if (_edits.GetValueOrDefault(module) != before)
        {
            Action? notify = null;
            if (push && _revisions.GetValueOrDefault(module) == baseRev)
            {
                if (module == SyncModules.ListeningStats)
                {
                    if (response["payload"] is JsonObject statsResult)
                    {
                        _stats.ApplyRemoteWithPending(statsResult);
                    }
                    _revisions[module] = revision;
                    SaveConfig();
                    return null;
                }
                if (merged)
                {
                    if (response["payload"] is not JsonObject result || request?["payload"] is not JsonObject sent) return null;
                    if (module == SyncModules.Playlists) _playlists.ApplyMergeWithPendingEdits(sent, result);
                    else if (module == SyncModules.Settings) notify = ApplySettings(result, sent);
                    else if (module == SyncModules.UserApis) notify = ApplySourceMerge(sent, result);
                    else return null; // Retry from the last applied base.
                }
                if (module == SyncModules.Settings) _initialSettings = null;
                _revisions[module] = revision;
                SaveConfig();
            }
            return notify;
        }

        Action? afterApply = null;
        if (!push || merged || module == SyncModules.ListeningStats)
        {
            if (response["payload"] is not JsonObject payload) throw new JsonException("Missing sync payload");
            afterApply = ApplyRemoteModule(module, payload);
        }
        if (module == SyncModules.Settings) _initialSettings = null;
        _revisions[module] = revision;
        _dirtyModules.Remove(module);
        CancelDelay(module);
        SaveConfig();
        return afterApply;
    }

    private static Dictionary<string, JsonObject> IndexApisById(JsonNode? node)
    {
        var map = new Dictionary<string, JsonObject>(StringComparer.Ordinal);
        if (node is not JsonArray arr) return map;
        foreach (var item in arr)
        {
            if (item is JsonObject obj && obj["id"] is JsonValue v && v.TryGetValue<string>(out var s) && !string.IsNullOrWhiteSpace(s))
            {
                map[s.Trim()] = obj;
            }
        }
        return map;
    }

    private Action? ApplySourceMerge(JsonObject sent, JsonObject result)
    {
        // Keep sources added by other devices, then replay only local edits made
        // after the request was sent. This includes removal of a just-uploaded source.
        var now = ExportLocalModule(SyncModules.UserApis);
        var old = IndexApisById(sent["apis"]);
        var merged = IndexApisById(result["apis"]);
        foreach (var (id, api) in IndexApisById(now["apis"]))
        {
            if (!old.Remove(id, out var previous) || !JsonNode.DeepEquals(previous, api)) merged[id] = api;
        }
        foreach (string removedId in old.Keys) merged.Remove(removedId);
        result["apis"] = new JsonArray(merged.Values.Select(a => a.DeepClone()).ToArray());
        if (!JsonNode.DeepEquals(now["activeApiId"], sent["activeApiId"]))
            result["activeApiId"] = now["activeApiId"]?.DeepClone();
        return ApplyRemoteModule(SyncModules.UserApis, result);
    }

    private bool ObserveStatsEpoch(JsonObject response)
    {
        if (response["statsEpoch"] is not JsonValue value || !value.TryGetValue<long>(out long epoch)) return false;
        if (_statsEpoch is { } previous && epoch <= previous) return false;
        bool rollback = _statsEpoch.HasValue;
        _statsEpoch = epoch;
        if (rollback)
        {
            _stats.ResetLocalShard(keepPending: false);
            _revisions.Remove(SyncModules.ListeningStats);
            _dirtyModules.Remove(SyncModules.ListeningStats);
            CancelDelay(SyncModules.ListeningStats);
        }
        SaveConfig();
        return rollback;
    }

    private JsonObject ExportLocalModule(string module) => module switch
    {
        SyncModules.Playlists => _playlists.ExportSyncPayload(),
        SyncModules.ListeningStats => _stats.BeginUpload(),
        SyncModules.Settings => SettingsCodec.ExportSyncableSettings(
            _storage.GetItem(SettingsCodec.KeySetting) ?? SettingsCodec.MergeSettingsJson(null, _getSettings()),
            includeApiSource: _enabledModules.Contains(SyncModules.UserApis)
        ),
        SyncModules.EqProfiles => EqPresets.ExportSyncableProfiles(_storage.GetItem(EqPresets.KeyEqProfiles)),
        SyncModules.DislikeRules => new JsonObject { ["rules"] = _storage.GetItem(KeyDislikeRules) ?? string.Empty },
        SyncModules.UserApis => _exportUserApis?.Invoke() ?? throw new InvalidOperationException("Source pool unavailable"),
        _ => new JsonObject(),
    };

    private Action? ApplyRemoteModule(string module, JsonObject payload)
    {
        switch (module)
        {
            case SyncModules.Playlists:
                _playlists.ApplyRemoteSyncPayload(payload);
                return null;
            case SyncModules.ListeningStats:
                _stats.ApplyRemotePayload(payload);
                return null;
            case SyncModules.Settings:
                return ApplySettings(payload);
            case SyncModules.EqProfiles:
                _storage.SetItem(EqPresets.KeyEqProfiles, payload.ToJsonString());
                return null;
            case SyncModules.DislikeRules:
                if (payload["rules"] is JsonValue rv && rv.TryGetValue<string>(out var rules))
                {
                    _storage.SetItem(KeyDislikeRules, rules);
                    return () => DislikeRulesReceived?.Invoke(rules);
                }
                return null;
            case SyncModules.UserApis:
                if (_applyUserApis is null) throw new InvalidOperationException("Source pool unavailable");
                _applyUserApis(payload);
                return null;
            default:
                return null;
        }
    }

    private Action ApplySettings(JsonObject payload, JsonObject? beforePull = null)
    {
        string existing = _storage.GetItem(SettingsCodec.KeySetting) ?? SettingsCodec.MergeSettingsJson(null, _getSettings());
        var merged = JsonNode.Parse(existing) as JsonObject ?? new JsonObject();
        foreach (var (key, value) in payload)
        {
            if (SettingsCodec.IsLocalOnlyKey(key)) continue;
            if (!_enabledModules.Contains(SyncModules.UserApis) && SettingsCodec.ApiSourceSettingKeys.Contains(key)) continue;
            if (beforePull is not null && !JsonNode.DeepEquals(beforePull[key], merged[key])) continue;
            merged[key] = value?.DeepClone();
        }
        string raw = merged.ToJsonString();
        _storage.SetItem(SettingsCodec.KeySetting, raw);
        var parsed = SettingsCodec.ParseSettingsJson(raw);
        return () => _applySettings(parsed, raw);
    }

    private void StartWebSocketLoop()
    {
        if (!IsPaired || !EnableWebSocket || _wsStarted) return;
        _wsStarted = true;
        var ct = _session.Token;
        string server = _serverUrl, token = _token;
        _ = Task.Run(() => WebSocketLoopAsync(server, token, ct));
    }

    private void EndSession()
    {
        _session.Cancel();
        _session.Dispose();
        if (!_disposed) _session = new CancellationTokenSource();
        foreach (string module in _delays.Keys.ToArray()) CancelDelay(module);
        _edits.Clear();
        _wsStarted = false;
        _isSyncing = false;
        _isConnected = false;
    }

    private async Task WebSocketLoopAsync(string server, string token, CancellationToken ct)
    {
        int[] delaysSec = [2, 4, 8, 15, 30];
        int attempt = 0;
        while (!ct.IsCancellationRequested && IsPaired)
        {
            using var ws = new ClientWebSocket();
            ws.Options.SetRequestHeader("Authorization", $"Bearer {token}");
            ws.Options.KeepAliveInterval = TimeSpan.FromSeconds(30);
            try
            {
                await ws.ConnectAsync(new Uri(ToWebSocketUrl(server)), ct).ConfigureAwait(false);
                bool reconnected = attempt > 0;
                attempt = 0;
                lock (Gate)
                {
                    ct.ThrowIfCancellationRequested();
                    _isConnected = true;
                }
                EmitState();
                if (reconnected) _ = SyncAllAsync();

                byte[] buf = new byte[8192];
                while (ws.State == WebSocketState.Open && !ct.IsCancellationRequested)
                {
                    var res = await ws.ReceiveAsync(buf, ct).ConfigureAwait(false);
                    if (res.MessageType == WebSocketMessageType.Close) break;
                    if (res.MessageType == WebSocketMessageType.Text && res.Count > 0)
                    {
                        string msg = Encoding.UTF8.GetString(buf, 0, res.Count);
                        if (!ct.IsCancellationRequested && msg.Contains("module_updated", StringComparison.OrdinalIgnoreCase))
                        {
                            _ = SyncAllAsync();
                        }
                    }
                }
            }
            catch (OperationCanceledException) when (ct.IsCancellationRequested)
            {
                break;
            }
            catch
            {
                // Reconnect with backoff
            }
            finally
            {
                lock (Gate) { if (!ct.IsCancellationRequested) _isConnected = false; }
                if (!ct.IsCancellationRequested) EmitState();
            }

            if (ct.IsCancellationRequested) break;
            int wait = delaysSec[Math.Min(attempt++, delaysSec.Length - 1)];
            try { await Task.Delay(TimeSpan.FromSeconds(wait), ct).ConfigureAwait(false); }
            catch (OperationCanceledException) { break; }
        }
    }

    private async Task<JsonObject> SendJsonAsync(string url, HttpMethod method, string? token, JsonObject? body, bool gzip, CancellationToken ct = default)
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

        using var resp = await Http.SendAsync(req, ct).ConfigureAwait(false);
        string text = await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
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
            if (obj["statsEpoch"] is JsonValue ep && ep.TryGetValue<long>(out var epoch)) _statsEpoch = epoch;
            _initialSettings = obj["initialSettings"] as JsonObject;
            if (obj["enabledModules"] is JsonArray modules)
            {
                _enabledModules.Clear();
                foreach (var item in modules)
                {
                    if (item is JsonValue value && value.TryGetValue<string>(out var id) && SyncModules.All.Contains(id))
                        _enabledModules.Add(id);
                }
            }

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
                    if (n is JsonValue dv && dv.TryGetValue<string>(out var s) && _enabledModules.Contains(s)) _dirtyModules.Add(s);
                }
            }
        }
        catch (Exception ex) when (ex is JsonException or InvalidOperationException)
        {
            _token = string.Empty;
            _enabledModules.Clear();
            _enabledModules.UnionWith(SyncModules.DefaultEnabled);
        }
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
            ["statsEpoch"] = _statsEpoch,
            ["initialSettings"] = _initialSettings?.DeepClone(),
        };
        _storage.SetItem(KeySyncConfig, obj.ToJsonString());
    }

    private void EmitState() => StateChanged?.Invoke(Snapshot);

    public void Dispose()
    {
        lock (Gate)
        {
            if (_disposed) return;
            _disposed = true;
            _playlists.LocalPlaylistMutated -= OnPlaylistsChanged;
            _stats.LocalStatsMutated -= OnLocalStatsChanged;
            EndSession();
            // An in-flight continuation may still release the managed semaphore.
        }
    }
}
