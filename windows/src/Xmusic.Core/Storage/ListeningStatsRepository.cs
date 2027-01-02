using System.Text.Json;
using System.Text.Json.Nodes;
using Xmusic.Core.Models;
using Xmusic.Core.Sync;

namespace Xmusic.Core.Storage;

public sealed record StatTrackEntry(
    string Id,
    string Name,
    string Singer,
    string Source,
    string? Img,
    int PlayCount,
    long TotalSeconds,
    long LastPlayedAt
);

public sealed record ArtistStat(string Singer, int PlayCount, long TotalSeconds);

public sealed record ListeningStatsSnapshot(
    long TotalSeconds,
    int TotalPlays,
    long TodaySeconds,
    long WeekSeconds,
    int StreakDays,
    IReadOnlyList<ArtistStat> TopArtists,
    IReadOnlyList<StatTrackEntry> TopTracks
);

/// <summary>
/// Tracks qualified playback sessions (>15s) and persists `@xmusic_listening_stats_v1`,
/// aligned with Android &amp; macOS ListeningStatsRepository and `sync-server` `listening_stats`.
/// </summary>
public sealed class ListeningStatsRepository
{
    public const string KeyStats = "@xmusic_listening_stats_v1";
    public const string KeyLocalStatsShard = "@xmusic_listening_stats_local_v1";
    internal const string KeyLegacyStats = "@xmusic_listening_stats_legacy_v1";
    public const long MinQualifyMs = 15_000;

    private readonly XmusicStorageEngine _storage;
    private object Gate => _storage.MutationLock;
    private Counters _display;
    private Counters _local;
    // Only unacknowledged plays follow the user to a new device registration.
    private Counters _pending;
    private Counters? _duringUpload;
    internal string? LegacyDeviceId { get; private set; }

    // Session qualification tracker
    private string? _sessionTrackId;
    private long _sessionAccumMs;
    private bool _sessionQualified;
    private long _pendingSubSecMs;

    public event Action? StatsChanged;
    public event Action? LocalStatsMutated;

    public ListeningStatsRepository(XmusicStorageEngine storage)
    {
        _storage = storage;
        string? raw = storage.GetItem(KeyStats);
        string? shard = storage.GetItem(KeyLocalStatsShard);
        _display = Counters.Read(Parse(raw));
        // A legacy synced total may already contain plays from other devices. Never
        // claim it as this device's contribution. Preserve it for display and backup.
        if (shard is null)
        {
            var config = Parse(storage.GetItem(XmusicSyncClient.KeySyncConfig));
            bool previouslySynced = GetLong(config["lastSyncAt"]) > 0
                || config["revisions"] is JsonObject revs && GetLong(revs[SyncModules.ListeningStats]) > 0;
            if (previouslySynced)
            {
                if (raw is not null) storage.SetItem(KeyLegacyStats, raw);
                LegacyDeviceId = GetStr(config["deviceId"]);
            }
            _local = previouslySynced ? new Counters() : Counters.Read(Parse(raw));
            _pending = _local;
            PersistLocal();
        }
        else
        {
            var saved = Parse(shard);
            _local = Counters.Read(saved);
            _pending = saved["pending"] is JsonObject pending ? Counters.Read(pending) : _local;
            LegacyDeviceId = GetStr(saved["legacyDeviceId"]);
        }
    }

    private void PersistLocal()
    {
        var saved = _local.ToJson();
        if (!ReferenceEquals(_pending, _local)) saved["pending"] = _pending.ToJson();
        if (LegacyDeviceId is not null) saved["legacyDeviceId"] = LegacyDeviceId;
        _storage.SetItem(KeyLocalStatsShard, saved.ToJsonString());
    }

    public void OnTrackSessionStarted(string trackId)
    {
        lock (Gate)
        {
            _sessionTrackId = trackId;
            _sessionAccumMs = 0;
            _sessionQualified = false;
            _pendingSubSecMs = 0;
        }
    }

    public void OnPlaybackTick(MusicTrack track, long elapsedMs)
    {
        if (elapsedMs <= 0) return;
        bool qualifiedNow = false;
        long secToAdd = 0;

        lock (Gate)
        {
            if (_sessionTrackId != track.Id)
            {
                OnTrackSessionStarted(track.Id);
            }

            if (!_sessionQualified)
            {
                _sessionAccumMs += elapsedMs;
                if (_sessionAccumMs >= MinQualifyMs)
                {
                    _sessionQualified = true;
                    qualifiedNow = true;
                    secToAdd = _sessionAccumMs / 1000;
                    _pendingSubSecMs = _sessionAccumMs % 1000;
                }
            }
            else
            {
                _pendingSubSecMs += elapsedMs;
                if (_pendingSubSecMs >= 5000) // batch persist every 5s
                {
                    secToAdd = _pendingSubSecMs / 1000;
                    _pendingSubSecMs %= 1000;
                }
            }

            if (secToAdd <= 0 && !qualifiedNow) return;

            var now = DateTimeOffset.Now;
            _local.Add(track, now, secToAdd, qualifiedNow);
            _display.Add(track, now, secToAdd, qualifiedNow);
            if (!ReferenceEquals(_pending, _local)) _pending.Add(track, now, secToAdd, qualifiedNow);
            _duringUpload?.Add(track, now, secToAdd, qualifiedNow);
            PersistLocal();
            _storage.SetItem(KeyStats, _display.ToJson().ToJsonString());
            LocalStatsMutated?.Invoke();
        }
        StatsChanged?.Invoke();
    }

    public ListeningStatsSnapshot GetSnapshot()
    {
        lock (Gate)
        {
            var today = DateTimeOffset.Now.Date;
            string todayKey = today.ToString("yyyy-MM-dd");
            long todaySec = _display.Daily.GetValueOrDefault(todayKey);

            long weekSec = 0;
            for (int d = 0; d < 7; d++)
            {
                weekSec += _display.Daily.GetValueOrDefault(today.AddDays(-d).ToString("yyyy-MM-dd"));
            }

            int streak = 0;
            for (int d = 0; d < 365; d++)
            {
                if (_display.Daily.GetValueOrDefault(today.AddDays(-d).ToString("yyyy-MM-dd")) > 0) streak++;
                else if (d > 0) break;
            }

            var topTracks = _display.Tracks.Values
                .OrderByDescending(t => t.PlayCount)
                .ThenByDescending(t => t.TotalSeconds)
                .Take(20)
                .ToList();

            var topArtists = _display.Tracks.Values
                .Where(t => !string.IsNullOrWhiteSpace(t.Singer))
                .GroupBy(t => t.Singer, StringComparer.OrdinalIgnoreCase)
                .Select(g => new ArtistStat(g.First().Singer, g.Sum(x => x.PlayCount), g.Sum(x => x.TotalSeconds)))
                .OrderByDescending(a => a.TotalSeconds)
                .Take(10)
                .ToList();

            return new ListeningStatsSnapshot(_display.Seconds, _display.Plays, todaySec, weekSec, streak, topArtists, topTracks);
        }
    }

    public JsonObject ExportSyncShard()
    {
        lock (Gate) { return _local.ToJson(); }
    }

    public JsonObject ExportDisplayStats()
    {
        lock (Gate) { return _display.ToJson(); }
    }

    public void ApplyRemotePayload(JsonObject obj)
    {
        lock (Gate)
        {
            _display = Counters.Read(obj);
            _storage.SetItem(KeyStats, _display.ToJson().ToJsonString());
        }
        StatsChanged?.Invoke();
    }

    internal void ApplyRemoteWithPending(JsonObject obj)
    {
        lock (Gate)
        {
            var next = Counters.Read(obj);
            next.MergeFrom(_pending);
            _display = next;
            _storage.SetItem(KeyStats, _display.ToJson().ToJsonString());
        }
        StatsChanged?.Invoke();
    }

    public void RestoreFromBackup(JsonObject obj, bool seedLocalShard)
    {
        lock (Gate)
        {
            _display = Counters.Read(obj);
            _storage.SetItem(KeyStats, _display.ToJson().ToJsonString());
            if (seedLocalShard)
            {
                LegacyDeviceId = null;
                _local = Counters.Read(obj);
                _pending = _local;
                _duringUpload = null;
                PersistLocal();
                LocalStatsMutated?.Invoke();
            }
        }
        StatsChanged?.Invoke();
    }

    // The sync client serializes uploads and calls these under MutationLock. Keep
    // recording plays during the HTTP request, including on failed uploads.
    internal JsonObject BeginUpload()
    {
        _duringUpload = new Counters();
        return _local.ToJson();
    }

    internal void AcknowledgeUpload()
    {
        if (_duringUpload is null) return;
        _pending = _duringUpload;
        _duringUpload = null;
        PersistLocal();
    }

    internal void ResetLocalShard(bool keepPending)
    {
        LegacyDeviceId = null;
        _local = keepPending ? _pending : new Counters();
        _pending = _local;
        _duringUpload = null;
        PersistLocal();
    }

    private sealed class Counters
    {
        public long Seconds;
        public int Plays;
        public readonly Dictionary<string, long> Daily = new(StringComparer.Ordinal);
        public readonly long[] Hourly = new long[24];
        public readonly Dictionary<string, StatTrackEntry> Tracks = new(StringComparer.Ordinal);

        public void Add(MusicTrack track, DateTimeOffset now, long seconds, bool newPlay)
        {
            string day = now.ToString("yyyy-MM-dd");
            Seconds += seconds;
            if (newPlay) Plays++;
            Daily[day] = Daily.GetValueOrDefault(day) + seconds;
            Hourly[now.Hour] += seconds;
            Tracks.TryGetValue(track.Id, out var prev);
            Tracks[track.Id] = new StatTrackEntry(
                track.Id, track.Name, track.Singer, track.Source, track.Img ?? prev?.Img,
                (prev?.PlayCount ?? 0) + (newPlay ? 1 : 0), (prev?.TotalSeconds ?? 0) + seconds,
                now.ToUnixTimeMilliseconds());
        }

        public void MergeFrom(Counters other)
        {
            Seconds += other.Seconds;
            Plays += other.Plays;
            foreach (var (day, sec) in other.Daily)
            {
                Daily[day] = Daily.GetValueOrDefault(day) + sec;
            }
            for (int i = 0; i < 24; i++)
            {
                Hourly[i] += other.Hourly[i];
            }
            foreach (var (id, t) in other.Tracks)
            {
                if (Tracks.TryGetValue(id, out var prev))
                {
                    bool newer = t.LastPlayedAt >= prev.LastPlayedAt;
                    Tracks[id] = new StatTrackEntry(
                        id,
                        newer && !string.IsNullOrEmpty(t.Name) ? t.Name : prev.Name,
                        newer && !string.IsNullOrEmpty(t.Singer) ? t.Singer : prev.Singer,
                        newer && !string.IsNullOrEmpty(t.Source) ? t.Source : prev.Source,
                        (newer ? t.Img : prev.Img) ?? prev.Img ?? t.Img,
                        prev.PlayCount + t.PlayCount,
                        prev.TotalSeconds + t.TotalSeconds,
                        Math.Max(prev.LastPlayedAt, t.LastPlayedAt)
                    );
                }
                else
                {
                    Tracks[id] = t;
                }
            }
        }

        public JsonObject ToJson()
        {
            var daily = new JsonObject();
            foreach (var kv in Daily) daily[kv.Key] = kv.Value;

            var hourly = new JsonArray();
            foreach (long seconds in Hourly) hourly.Add((JsonNode)JsonValue.Create(seconds));

            var tracks = new JsonObject();
            foreach (var kv in Tracks)
            {
                var t = kv.Value;
                tracks[kv.Key] = new JsonObject
                {
                    ["id"] = t.Id,
                    ["name"] = t.Name,
                    ["singer"] = t.Singer,
                    ["source"] = t.Source,
                    ["img"] = t.Img,
                    ["playCount"] = t.PlayCount,
                    ["totalSeconds"] = t.TotalSeconds,
                    ["lastPlayedAt"] = t.LastPlayedAt,
                };
            }

            return new JsonObject
            {
                ["totalSeconds"] = Seconds,
                ["totalPlays"] = Plays,
                ["dailySeconds"] = daily,
                ["hourlySeconds"] = hourly,
                ["tracks"] = tracks,
            };
        }

        public static Counters Read(JsonObject obj)
        {
            var stats = new Counters
            {
                Seconds = GetLong(obj["totalSeconds"]),
                Plays = (int)GetLong(obj["totalPlays"]),
            };

            if (obj["dailySeconds"] is JsonObject daily)
            {
                foreach (var kv in daily)
                {
                    stats.Daily[kv.Key] = GetLong(kv.Value);
                }
            }
            if (obj["hourlySeconds"] is JsonArray hourly && hourly.Count == 24)
            {
                for (int i = 0; i < 24; i++)
                {
                    stats.Hourly[i] = GetLong(hourly[i]);
                }
            }
            if (obj["tracks"] is JsonObject tracksObj)
            {
                foreach (var kv in tracksObj)
                {
                    if (kv.Value is not JsonObject tObj) continue;
                    string id = GetStr(tObj["id"]) ?? kv.Key;
                    stats.Tracks[id] = new StatTrackEntry(
                        Id: id,
                        Name: GetStr(tObj["name"]) ?? string.Empty,
                        Singer: GetStr(tObj["singer"]) ?? string.Empty,
                        Source: GetStr(tObj["source"]) ?? "wy",
                        Img: GetStr(tObj["img"]),
                        PlayCount: (int)GetLong(tObj["playCount"]),
                        TotalSeconds: GetLong(tObj["totalSeconds"]),
                        LastPlayedAt: GetLong(tObj["lastPlayedAt"])
                    );
                }
            }
            return stats;
        }
    }

    private static JsonObject Parse(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return new JsonObject();
        try { return JsonNode.Parse(raw) as JsonObject ?? new JsonObject(); }
        catch (JsonException) { return new JsonObject(); }
    }

    private static long GetLong(JsonNode? node)
    {
        if (node is JsonValue v)
        {
            if (v.TryGetValue<long>(out var l)) return l;
            if (v.TryGetValue<int>(out var i)) return i;
            if (v.TryGetValue<double>(out var d)) return (long)d;
        }
        return 0;
    }

    private static string? GetStr(JsonNode? node) =>
        node is JsonValue v && v.TryGetValue<string>(out var s) && !string.IsNullOrWhiteSpace(s) ? s.Trim() : null;
}
