using System.Text.Json;
using System.Text.Json.Nodes;
using Xmusic.Core.Models;
using Xmusic.Core.Storage;
using Xmusic.Core.Sync;

namespace Xmusic.Core.MusicSdk;

public sealed record StoredUserApiSource(
    string Id,
    string Name,
    string SourceUrl,
    string Script,
    bool Enabled = true,
    long AddedAtMs = 0,
    string Description = "",
    string Version = "",
    string Author = "",
    string Homepage = "",
    bool AllowShowUpdateAlert = true
);

/// <summary>
/// Thread-safe circuit breaker &amp; health tracker for custom UserApi scripts aligned with macOS `UserApiHealthTracker`:
/// - 2 consecutive platform failures -> 120s platform cooldown
/// - 3 consecutive global failures -> 60s / 180s / 600s exponential global backoff
/// </summary>
public sealed class UserApiHealthTracker
{
    public const int PlatformFailThreshold = 2;
    public const long PlatformCooldownMs = 120_000;
    public const int GlobalFailThreshold = 3;
    public static readonly long[] GlobalBackoffMs = [60_000, 180_000, 600_000];

    private sealed class MutableHealth
    {
        public int ConsecutiveGlobalFailures;
        public int GlobalCooldownLevel;
        public long GlobalCooldownUntilMs;
        public readonly Dictionary<string, int> PlatformFailures = new(StringComparer.OrdinalIgnoreCase);
        public readonly Dictionary<string, long> PlatformCooldownUntilMs = new(StringComparer.OrdinalIgnoreCase);
    }

    private readonly object _lock = new();
    private readonly Dictionary<string, MutableHealth> _map = new(StringComparer.Ordinal);
    private readonly Func<long> _clockMs;

    public UserApiHealthTracker(Func<long>? clockMs = null)
    {
        _clockMs = clockMs ?? (() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds());
    }

    public void RecordSuccess(string apiId, string platform)
    {
        if (string.IsNullOrEmpty(apiId)) return;
        lock (_lock)
        {
            if (!_map.TryGetValue(apiId, out var h))
            {
                h = new MutableHealth();
                _map[apiId] = h;
            }
            h.ConsecutiveGlobalFailures = 0;
            h.GlobalCooldownLevel = 0;
            h.GlobalCooldownUntilMs = 0;
            if (!string.IsNullOrEmpty(platform))
            {
                h.PlatformFailures.Remove(platform);
                h.PlatformCooldownUntilMs.Remove(platform);
            }
        }
    }

    public bool RecordFailure(string apiId, string platform, bool isInitFailure = false)
    {
        if (string.IsNullOrEmpty(apiId)) return false;
        long now = _clockMs();
        lock (_lock)
        {
            if (!_map.TryGetValue(apiId, out var h))
            {
                h = new MutableHealth();
                _map[apiId] = h;
            }
            if (isInitFailure)
            {
                int idx = Math.Clamp(h.GlobalCooldownLevel, 0, GlobalBackoffMs.Length - 1);
                h.GlobalCooldownUntilMs = now + GlobalBackoffMs[idx];
                h.GlobalCooldownLevel = Math.Min(h.GlobalCooldownLevel + 1, GlobalBackoffMs.Length - 1);
                h.ConsecutiveGlobalFailures = Math.Max(h.ConsecutiveGlobalFailures + 1, GlobalFailThreshold);
                return true;
            }

            if (!string.IsNullOrEmpty(platform))
            {
                int pFails = h.PlatformFailures.GetValueOrDefault(platform) + 1;
                h.PlatformFailures[platform] = pFails;
                if (pFails >= PlatformFailThreshold)
                {
                    h.PlatformCooldownUntilMs[platform] = now + PlatformCooldownMs;
                }
            }

            h.ConsecutiveGlobalFailures++;
            if (h.ConsecutiveGlobalFailures >= GlobalFailThreshold)
            {
                int idx = Math.Clamp(h.GlobalCooldownLevel, 0, GlobalBackoffMs.Length - 1);
                h.GlobalCooldownUntilMs = now + GlobalBackoffMs[idx];
                h.GlobalCooldownLevel = Math.Min(h.GlobalCooldownLevel + 1, GlobalBackoffMs.Length - 1);
                return true;
            }
            return false;
        }
    }

    public bool IsCooledDown(string apiId, string? platform = null)
    {
        long now = _clockMs();
        lock (_lock)
        {
            if (!_map.TryGetValue(apiId, out var h)) return false;
            if (h.GlobalCooldownUntilMs > now) return true;
            if (!string.IsNullOrEmpty(platform)
                && h.PlatformCooldownUntilMs.TryGetValue(platform, out long pUntil)
                && pUntil > now)
            {
                return true;
            }
            return false;
        }
    }

    public void Reset(string apiId)
    {
        lock (_lock) { _map.Remove(apiId); }
    }
}

/// <summary>
/// Persisted multi-source UserApi repository with automatic failover, quality fallback,
/// and circuit breaker protection (`@user_api_list_v1`).
/// </summary>
public sealed class UserApiPoolRepository
{
    public const string KeyStore = XmusicSyncClient.KeyUserApis;
    private static readonly string[] QualityFallbackOrder = ["flac24bit", "flac", "320k", "128k"];

    private readonly XmusicStorageEngine _storage;
    private readonly UserApiHealthTracker _health;
    private object Gate => _storage.MutationLock;
    private List<StoredUserApiSource> _sources = [];
    private string _activeId = string.Empty;

    public UserApiHealthTracker Health => _health;
    public event Action? SourcesChanged;
    public event Action? LocalSourcesMutated;

    public UserApiPoolRepository(XmusicStorageEngine storage, UserApiHealthTracker? health = null)
    {
        _storage = storage;
        _health = health ?? new UserApiHealthTracker();
        LoadFromStorage();
    }

    public IReadOnlyList<StoredUserApiSource> GetSources()
    {
        lock (Gate) { return _sources.ToList(); }
    }

    public string ActiveId
    {
        get { lock (Gate) { return _activeId; } }
    }

    public StoredUserApiSource AddOrUpdate(string id, string name, string sourceUrl, string script, bool setActive = true) =>
        AddOrUpdate(new StoredUserApiSource(id, name, sourceUrl, script), setActive);

    public StoredUserApiSource AddOrUpdate(StoredUserApiSource source, bool setActive = true)
    {
        var item = source with
        {
            Name = string.IsNullOrWhiteSpace(source.Name) ? "Custom Source" : source.Name.Trim(),
            SourceUrl = source.SourceUrl.Trim(),
            AddedAtMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
        };
        lock (Gate)
        {
            int idx = _sources.FindIndex(s => s.Id == item.Id || (item.SourceUrl.Length > 0 && s.SourceUrl == item.SourceUrl));
            if (idx >= 0) _sources[idx] = item;
            else _sources.Add(item);
            if (setActive || string.IsNullOrEmpty(_activeId)) _activeId = item.Id;
            PersistLocalChange();
        }
        _health.Reset(item.Id);
        SourcesChanged?.Invoke();
        return item;
    }

    public bool SetActive(string apiId)
    {
        lock (Gate)
        {
            if (!_sources.Any(s => s.Enabled && s.Id == apiId)) return false;
            if (_activeId == apiId) return true;
            _activeId = apiId;
            PersistLocalChange();
        }
        SourcesChanged?.Invoke();
        return true;
    }

    public bool Remove(string apiId)
    {
        lock (Gate)
        {
            int removed = _sources.RemoveAll(s => s.Id == apiId);
            if (removed == 0) return false;
            if (_activeId == apiId)
            {
                _activeId = _sources.FirstOrDefault(s => s.Enabled)?.Id ?? string.Empty;
            }
            PersistLocalChange();
        }
        _health.Reset(apiId);
        SourcesChanged?.Invoke();
        return true;
    }

    /// <summary>
    /// Orders candidate sources for failover: active source first, then healthy enabled backups,
    /// with cooled-down sources deprioritized to the end as a last-resort fallback.
    /// </summary>
    public IReadOnlyList<StoredUserApiSource> GetOrderedCandidates(string platform, bool autoSwitch, string? runtimeActiveId = null)
    {
        lock (Gate)
        {
            var enabled = _sources.Where(s => s.Enabled).ToList();
            if (enabled.Count == 0) return Array.Empty<StoredUserApiSource>();
            // Startup or a remote refresh may have failed to initialize the preferred
            // script. Match the actual working source shown in the player.
            var active = enabled.FirstOrDefault(s => s.Id == runtimeActiveId)
                ?? enabled.FirstOrDefault(s => s.Id == _activeId) ?? enabled[0];
            if (!autoSwitch)
            {
                return [active];
            }

            return enabled
                .OrderBy(s => _health.IsCooledDown(s.Id, platform) ? 1 : 0)
                .ThenBy(s => s.Id == active.Id ? 0 : 1)
                .ToList();
        }
    }

    public async Task<ResolvedMusicUrl> ResolveWithFailoverAsync(
        MusicSdkService sdk,
        MusicTrack track,
        string preferredQuality = "320k",
        bool autoSwitchApi = true,
        bool autoSwitchQuality = true,
        CancellationToken ct = default)
    {
        var candidates = GetOrderedCandidates(track.Source, autoSwitchApi, sdk.ActiveCustomSourceId);
        if (candidates.Count == 0)
        {
            return await sdk.ResolveMusicUrlAsync(track, preferredQuality).ConfigureAwait(false);
        }

        var qualities = BuildQualitySequence(preferredQuality, autoSwitchQuality);
        Exception? lastErr = null;

        foreach (var src in candidates)
        {
            foreach (string q in qualities)
            {
                ct.ThrowIfCancellationRequested();
                try
                {
                    var res = await sdk.ResolveMusicUrlByIdAsync(src.Id, track, q, forceRefresh: false).ConfigureAwait(false);
                    ct.ThrowIfCancellationRequested();
                    if (!string.IsNullOrWhiteSpace(res.Url))
                    {
                        _health.RecordSuccess(src.Id, track.Source);
                        return res with { ApiId = src.Id, ApiName = src.Name };
                    }
                }
                catch (Exception ex) when (!ct.IsCancellationRequested)
                {
                    lastErr = ex;
                }
            }
            ct.ThrowIfCancellationRequested();
            _health.RecordFailure(src.Id, track.Source);
        }

        throw lastErr ?? new InvalidOperationException("All custom music sources failed to resolve track URL");
    }

    private static IReadOnlyList<string> BuildQualitySequence(string preferred, bool allowFallback)
    {
        if (!allowFallback) return [preferred];
        var seq = new List<string> { preferred };
        int startIdx = Array.FindIndex(QualityFallbackOrder, q => string.Equals(q, preferred, StringComparison.OrdinalIgnoreCase));
        if (startIdx < 0) startIdx = 2; // 320k
        for (int i = startIdx + 1; i < QualityFallbackOrder.Length; i++)
        {
            if (!seq.Contains(QualityFallbackOrder[i], StringComparer.OrdinalIgnoreCase))
            {
                seq.Add(QualityFallbackOrder[i]);
            }
        }
        return seq;
    }

    public JsonObject ExportSyncPayload()
    {
        lock (Gate) return Serialize(forSync: true);
    }

    private JsonObject Serialize(bool forSync)
    {
        var apis = new JsonArray();
        foreach (var source in _sources)
        {
            var entry = new JsonObject
            {
                ["id"] = source.Id,
                ["name"] = source.Name,
                ["script"] = source.Script,
                ["description"] = source.Description,
                ["version"] = source.Version,
                ["author"] = source.Author,
                ["homepage"] = source.Homepage,
                ["allowShowUpdateAlert"] = source.AllowShowUpdateAlert,
                [forSync ? "updatedAt" : "addedAtMs"] = source.AddedAtMs,
            };
            if (source.SourceUrl.Length > 0) entry["sourceUrl"] = source.SourceUrl;
            if (!forSync) entry["enabled"] = source.Enabled;
            apis.Add((JsonNode)entry);
        }
        return new JsonObject
        {
            [forSync ? "activeApiId" : "activeId"] = _activeId,
            [forSync ? "apis" : "scripts"] = apis,
        };
    }

    public void ApplyRemotePayload(JsonObject obj)
    {
        lock (Gate)
        {
            ReadSources(obj);
            Persist();
        }
        SourcesChanged?.Invoke();
    }

    private void ReadSources(JsonObject obj)
    {
        // Read both the Windows on-disk format and the server's user_apis payload.
        var arr = (obj["apis"] ?? obj["scripts"]) as JsonArray ?? throw new JsonException("Missing custom source list");
        var next = new List<StoredUserApiSource>();
        var seen = new HashSet<string>(StringComparer.Ordinal);
        foreach (var node in arr)
        {
            if (node is not JsonObject sObj) continue;
            string id = sObj["id"]?.GetValue<string>()?.Trim() ?? string.Empty;
            string script = sObj["script"]?.GetValue<string>() ?? string.Empty;
            if (id.Length == 0 || string.IsNullOrWhiteSpace(script) || !seen.Add(id)) continue;
            var existing = _sources.FirstOrDefault(s => s.Id == id);
            string? url = sObj["sourceUrl"]?.GetValue<string>()?.Trim();
            next.Add(new StoredUserApiSource(
                Id: id,
                Name: sObj["name"]?.GetValue<string>() ?? "Custom Source",
                SourceUrl: string.IsNullOrEmpty(url) ? existing?.SourceUrl ?? string.Empty : url,
                Script: script,
                Enabled: sObj["enabled"]?.GetValue<bool>() ?? existing?.Enabled ?? true,
                AddedAtMs: (sObj["updatedAt"] ?? sObj["addedAtMs"])?.GetValue<long>() ?? 0,
                Description: sObj["description"]?.GetValue<string>() ?? string.Empty,
                Version: sObj["version"]?.GetValue<string>() ?? string.Empty,
                Author: sObj["author"]?.GetValue<string>() ?? string.Empty,
                Homepage: sObj["homepage"]?.GetValue<string>() ?? string.Empty,
                AllowShowUpdateAlert: sObj["allowShowUpdateAlert"]?.GetValue<bool>() ?? true
            ));
        }
        if (arr.Count != 0 && next.Count == 0) throw new JsonException("Invalid custom source list");
        string? active = (obj["activeApiId"] ?? obj["activeId"])?.GetValue<string>();
        _activeId = next.FirstOrDefault(s => s.Enabled && s.Id == active)?.Id
            ?? next.FirstOrDefault(s => s.Enabled && s.Id == _activeId)?.Id
            ?? next.FirstOrDefault(s => s.Enabled)?.Id ?? string.Empty;
        _sources = next;
    }

    private void LoadFromStorage()
    {
        string? raw = _storage.GetItem(KeyStore);
        if (string.IsNullOrWhiteSpace(raw)) return;
        try
        {
            if (JsonNode.Parse(raw) is JsonObject obj) ReadSources(obj);
        }
        catch (JsonException) { }
        catch (InvalidOperationException) { }
    }

    private void Persist() => _storage.SetItem(KeyStore, Serialize(forSync: false).ToJsonString());

    private void PersistLocalChange()
    {
        Persist();
        LocalSourcesMutated?.Invoke();
    }
}
