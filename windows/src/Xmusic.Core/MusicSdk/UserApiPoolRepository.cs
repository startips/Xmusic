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
    long AddedAtMs = 0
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
    private readonly object _lock = new();
    private List<StoredUserApiSource> _sources = [];
    private string _activeId = string.Empty;

    public UserApiHealthTracker Health => _health;
    public event Action? SourcesChanged;

    public UserApiPoolRepository(XmusicStorageEngine storage, UserApiHealthTracker? health = null)
    {
        _storage = storage;
        _health = health ?? new UserApiHealthTracker();
        LoadFromStorage();
    }

    public IReadOnlyList<StoredUserApiSource> GetSources()
    {
        lock (_lock) { return _sources.ToList(); }
    }

    public string ActiveId
    {
        get { lock (_lock) { return _activeId; } }
    }

    public StoredUserApiSource AddOrUpdate(string id, string name, string sourceUrl, string script, bool setActive = true)
    {
        var item = new StoredUserApiSource(
            Id: id,
            Name: string.IsNullOrWhiteSpace(name) ? "Custom Source" : name.Trim(),
            SourceUrl: sourceUrl.Trim(),
            Script: script,
            Enabled: true,
            AddedAtMs: DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        );
        lock (_lock)
        {
            int idx = _sources.FindIndex(s => s.Id == id || (!string.IsNullOrEmpty(sourceUrl) && s.SourceUrl == sourceUrl));
            if (idx >= 0) _sources[idx] = item;
            else _sources.Add(item);
            if (setActive || string.IsNullOrEmpty(_activeId)) _activeId = item.Id;
        }
        _health.Reset(item.Id);
        Persist();
        SourcesChanged?.Invoke();
        return item;
    }

    public bool SetActive(string apiId)
    {
        lock (_lock)
        {
            if (!_sources.Any(s => s.Id == apiId)) return false;
            _activeId = apiId;
        }
        Persist();
        SourcesChanged?.Invoke();
        return true;
    }

    public bool Remove(string apiId)
    {
        lock (_lock)
        {
            int removed = _sources.RemoveAll(s => s.Id == apiId);
            if (removed == 0) return false;
            if (_activeId == apiId)
            {
                _activeId = _sources.FirstOrDefault()?.Id ?? string.Empty;
            }
        }
        _health.Reset(apiId);
        Persist();
        SourcesChanged?.Invoke();
        return true;
    }

    /// <summary>
    /// Orders candidate sources for failover: active source first, then healthy enabled backups,
    /// with cooled-down sources deprioritized to the end as a last-resort fallback.
    /// </summary>
    public IReadOnlyList<StoredUserApiSource> GetOrderedCandidates(string platform, bool autoSwitch)
    {
        lock (_lock)
        {
            var enabled = _sources.Where(s => s.Enabled).ToList();
            if (enabled.Count == 0) return Array.Empty<StoredUserApiSource>();
            if (!autoSwitch)
            {
                var activeOnly = enabled.FirstOrDefault(s => s.Id == _activeId) ?? enabled[0];
                return [activeOnly];
            }

            return enabled
                .OrderBy(s => s.Id == _activeId ? 0 : 1)
                .ThenBy(s => _health.IsCooledDown(s.Id, platform) ? 1 : 0)
                .ToList();
        }
    }

    public async Task<ResolvedMusicUrl> ResolveWithFailoverAsync(
        MusicSdkService sdk,
        MusicTrack track,
        string preferredQuality = "320k",
        bool autoSwitchApi = true,
        bool autoSwitchQuality = true)
    {
        var candidates = GetOrderedCandidates(track.Source, autoSwitchApi);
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
                try
                {
                    var res = await sdk.ResolveMusicUrlByIdAsync(src.Id, track, q, forceRefresh: false).ConfigureAwait(false);
                    if (!string.IsNullOrWhiteSpace(res.Url))
                    {
                        _health.RecordSuccess(src.Id, track.Source);
                        return res with { ApiId = src.Id, ApiName = src.Name };
                    }
                }
                catch (Exception ex)
                {
                    lastErr = ex;
                }
            }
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
        lock (_lock)
        {
            var arr = new JsonArray();
            foreach (var s in _sources)
            {
                arr.Add((JsonNode)new JsonObject
                {
                    ["id"] = s.Id,
                    ["name"] = s.Name,
                    ["sourceUrl"] = s.SourceUrl,
                    ["script"] = s.Script,
                    ["enabled"] = s.Enabled,
                    ["addedAtMs"] = s.AddedAtMs,
                });
            }
            return new JsonObject
            {
                ["activeId"] = _activeId,
                ["scripts"] = arr,
            };
        }
    }

    public void ApplyRemotePayload(JsonObject obj)
    {
        if (obj["scripts"] is not JsonArray arr) return;
        var next = new List<StoredUserApiSource>();
        foreach (var node in arr)
        {
            if (node is not JsonObject sObj) continue;
            string id = sObj["id"]?.GetValue<string>() ?? string.Empty;
            string script = sObj["script"]?.GetValue<string>() ?? string.Empty;
            if (string.IsNullOrEmpty(id) || string.IsNullOrEmpty(script)) continue;
            next.Add(new StoredUserApiSource(
                Id: id,
                Name: sObj["name"]?.GetValue<string>() ?? "Custom Source",
                SourceUrl: sObj["sourceUrl"]?.GetValue<string>() ?? string.Empty,
                Script: script,
                Enabled: sObj["enabled"] is JsonValue ev && ev.TryGetValue<bool>(out var b) ? b : true,
                AddedAtMs: sObj["addedAtMs"] is JsonValue av && av.TryGetValue<long>(out var ts) ? ts : 0
            ));
        }
        string active = obj["activeId"]?.GetValue<string>() ?? next.FirstOrDefault()?.Id ?? string.Empty;
        lock (_lock)
        {
            _sources = next;
            _activeId = active;
        }
        Persist();
        SourcesChanged?.Invoke();
    }

    private void LoadFromStorage()
    {
        string? raw = _storage.GetItem(KeyStore);
        if (string.IsNullOrWhiteSpace(raw)) return;
        try
        {
            if (JsonNode.Parse(raw) is JsonObject obj) ApplyRemotePayload(obj);
        }
        catch (JsonException) { }
    }

    private void Persist()
    {
        _storage.SetItem(KeyStore, ExportSyncPayload().ToJsonString());
    }
}
