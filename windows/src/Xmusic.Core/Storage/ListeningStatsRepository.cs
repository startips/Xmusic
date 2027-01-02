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
    long LastPlayedAt,
    string? TrackJson = null
)
{
    public MusicTrack? ToMusicTrack()
    {
        if (!string.IsNullOrWhiteSpace(TrackJson) && TrackJsonCodec.Deserialize(TrackJson) is { } stored)
        {
            return stored;
        }
        if (string.IsNullOrWhiteSpace(Id) || string.IsNullOrWhiteSpace(Source)) return null;
        string prefix = Source + "_";
        string songId = Id.StartsWith(prefix, StringComparison.Ordinal) && Id.Length > prefix.Length
            ? Id[prefix.Length..]
            : Id;
        return new MusicTrack(
            Id: Id,
            Source: Source,
            SongId: songId,
            Name: Name,
            Singer: Singer,
            AlbumName: string.Empty,
            Img: Img
        );
    }
}

public sealed record RecentPlayEntry(
    string Id,
    string Name,
    string Singer,
    string Source,
    string? Img,
    long PlayedAt
)
{
    public MusicTrack? ToMusicTrack()
    {
        if (string.IsNullOrWhiteSpace(Id) || string.IsNullOrWhiteSpace(Source)) return null;
        string prefix = Source + "_";
        string songId = Id.StartsWith(prefix, StringComparison.Ordinal) && Id.Length > prefix.Length
            ? Id[prefix.Length..]
            : Id;
        return new MusicTrack(
            Id: Id,
            Source: Source,
            SongId: songId,
            Name: Name,
            Singer: Singer,
            AlbumName: string.Empty,
            Img: Img
        );
    }
}

public sealed record ArtistStat(string Singer, int PlayCount, long TotalSeconds);

public sealed record DailyTrendPoint(string DateKey, string Label, long Seconds);

public sealed record ListeningStatsSnapshot(
    long TotalSeconds,
    int TotalPlays,
    long TodaySeconds,
    long WeekSeconds,
    int StreakDays,
    IReadOnlyList<ArtistStat> TopArtists,
    IReadOnlyList<StatTrackEntry> TopTracks,
    IReadOnlyList<long>? PeriodSeconds = null,
    IReadOnlyDictionary<string, long>? DailySeconds = null,
    IReadOnlyList<long>? HourlySeconds = null,
    IReadOnlyList<RecentPlayEntry>? RecentHistory = null,
    int UniqueTrackCount = 0,
    int ActiveDaysCount = 0
)
{
    public IReadOnlyList<long> SafePeriodSeconds => PeriodSeconds is { Count: 4 } ? PeriodSeconds : [0, 0, 0, 0];
    public IReadOnlyDictionary<string, long> SafeDailySeconds => DailySeconds ?? EmptyDaily;
    public IReadOnlyList<long> SafeHourlySeconds => HourlySeconds is { Count: 24 } ? HourlySeconds : EmptyHourly;
    public IReadOnlyList<RecentPlayEntry> SafeRecentHistory => RecentHistory ?? Array.Empty<RecentPlayEntry>();

    private static readonly IReadOnlyDictionary<string, long> EmptyDaily = new Dictionary<string, long>(StringComparer.Ordinal);
    private static readonly IReadOnlyList<long> EmptyHourly = new long[24];
}

/// <summary>
/// Tracks qualified playback sessions (>15s) and persists `@xmusic_listening_stats_v1` /
/// `@xmusic_listening_stats_local_v1` with 100% wire parity to Android, macOS, and Go `sync-server`
/// (`totalSeconds`, `totalPlays`, `dailySeconds`, `hourlySeconds[24]`, `tracks` with `musicInfo`,
/// and `recentHistory`).
/// </summary>
public sealed class ListeningStatsRepository
{
    public const string KeyStats = "@xmusic_listening_stats_v1";
    public const string KeyLocalStatsShard = "@xmusic_listening_stats_local_v1";
    internal const string KeyLegacyStats = "@xmusic_listening_stats_legacy_v1";
    public const string SourceStats = "xmusic_stats";
    public const string SourceListIdTop20 = "stats_top_20";
    public const string SourceListIdTop50Legacy = "stats_top_50";
    public const string SourceListIdArtistPrefix = "stats_artist_";
    public const long MinQualifyMs = 15_000;

    private const int MaxTrackEntries = 500;
    private const int MaxRecentHistory = 120;
    private const int MaxDailyKeys = 365;
    private const int MaxTopArtists = 16;
    private const int MaxTopTracks = 20;
    private static readonly char[] ArtistSplitChars = ['、', '/', '&', ',', '，', ';', '；'];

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

    public static string ExtractPrimarySinger(string singer)
    {
        string trimmed = singer.Trim();
        if (trimmed.Length == 0) return string.Empty;
        int sepIdx = trimmed.IndexOfAny(ArtistSplitChars);
        if (sepIdx < 0) return trimmed;
        string first = trimmed[..sepIdx].Trim();
        return first.Length > 0 ? first : trimmed;
    }

    public static string NormalizeArtistKey(string artist) =>
        ExtractPrimarySinger(artist).ToLowerInvariant();

    public static IReadOnlyList<DailyTrendPoint> BuildTrendPoints(
        IReadOnlyDictionary<string, long> dailySeconds,
        int days,
        DateTime? todayOverride = null)
    {
        int count = Math.Clamp(days, 7, 30);
        var today = (todayOverride ?? DateTime.Now).Date;
        var points = new List<DailyTrendPoint>(count);
        for (int offset = count - 1; offset >= 0; offset--)
        {
            var d = today.AddDays(-offset);
            string key = d.ToString("yyyy-MM-dd");
            long sec = dailySeconds.TryGetValue(key, out long val) && val > 0 ? val : 0;
            points.Add(new DailyTrendPoint(key, $"{d.Month}/{d.Day}", sec));
        }
        return points;
    }

    public static IReadOnlyList<StatTrackEntry> FilterTopTracksForArtist(
        IEnumerable<StatTrackEntry> tracks,
        string? artistFilter,
        int limit = MaxTopTracks)
    {
        if (limit <= 0) return Array.Empty<StatTrackEntry>();
        IEnumerable<StatTrackEntry> query = tracks;
        if (!string.IsNullOrWhiteSpace(artistFilter))
        {
            string targetKey = NormalizeArtistKey(artistFilter);
            if (targetKey.Length == 0) return Array.Empty<StatTrackEntry>();
            query = query.Where(entry =>
                entry.Singer
                    .Split(ArtistSplitChars, StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
                    .Any(token => string.Equals(token.ToLowerInvariant(), targetKey, StringComparison.Ordinal))
                || string.Equals(NormalizeArtistKey(entry.Singer), targetKey, StringComparison.Ordinal));
        }
        return query
            .OrderByDescending(t => t.PlayCount)
            .ThenByDescending(t => t.TotalSeconds)
            .ThenByDescending(t => t.LastPlayedAt)
            .Take(limit)
            .ToList();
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
            string trackJson = TrackJsonCodec.Serialize(track);
            _local.Add(track, trackJson, now, secToAdd, qualifiedNow);
            _display.Add(track, trackJson, now, secToAdd, qualifiedNow);
            if (!ReferenceEquals(_pending, _local)) _pending.Add(track, trackJson, now, secToAdd, qualifiedNow);
            _duringUpload?.Add(track, trackJson, now, secToAdd, qualifiedNow);
            PersistLocal();
            _storage.SetItem(KeyStats, _display.ToJson().ToJsonString());
            LocalStatsMutated?.Invoke();
        }
        StatsChanged?.Invoke();
    }

    public ListeningStatsSnapshot GetSnapshot(DateTime? todayOverride = null)
    {
        lock (Gate)
        {
            var today = (todayOverride ?? DateTime.Now).Date;
            string todayKey = today.ToString("yyyy-MM-dd");
            long todaySec = _display.Daily.GetValueOrDefault(todayKey);

            long weekSec = 0;
            for (int d = 0; d < 7; d++)
            {
                weekSec += _display.Daily.GetValueOrDefault(today.AddDays(-d).ToString("yyyy-MM-dd"));
            }

            // Aligned with Android/macOS: if today is still 0s, preserve active streak from yesterday.
            int streak = 0;
            var cursor = todaySec > 0 ? today : today.AddDays(-1);
            while (streak < 365)
            {
                if (_display.Daily.GetValueOrDefault(cursor.ToString("yyyy-MM-dd")) <= 0) break;
                streak++;
                cursor = cursor.AddDays(-1);
            }

            // 4 listening periods aligned with macOS & Android:
            // 0: Morning (05-11), 1: Afternoon (12-17), 2: Evening (18-22), 3: Late Night (23, 00-04).
            long[] periods = new long[4];
            for (int hour = 0; hour < 24; hour++)
            {
                long val = Math.Max(0, _display.Hourly[hour]);
                if (hour is >= 5 and <= 11) periods[0] += val;
                else if (hour is >= 12 and <= 17) periods[1] += val;
                else if (hour is >= 18 and <= 22) periods[2] += val;
                else periods[3] += val;
            }

            var topTracks = _display.Tracks.Values
                .OrderByDescending(t => t.PlayCount)
                .ThenByDescending(t => t.TotalSeconds)
                .ThenByDescending(t => t.LastPlayedAt)
                .Take(MaxTopTracks)
                .ToList();

            var artistAgg = new Dictionary<string, (string Name, int Plays, long Sec)>(StringComparer.Ordinal);
            foreach (var t in _display.Tracks.Values)
            {
                string primary = ExtractPrimarySinger(t.Singer);
                if (primary.Length == 0) continue;
                string key = primary.ToLowerInvariant();
                if (artistAgg.TryGetValue(key, out var cur))
                {
                    artistAgg[key] = (cur.Name, cur.Plays + t.PlayCount, cur.Sec + t.TotalSeconds);
                }
                else
                {
                    artistAgg[key] = (primary, t.PlayCount, t.TotalSeconds);
                }
            }

            var topArtists = artistAgg.Values
                .Select(a => new ArtistStat(a.Name, a.Plays, a.Sec))
                .OrderByDescending(a => a.PlayCount)
                .ThenByDescending(a => a.TotalSeconds)
                .Take(MaxTopArtists)
                .ToList();

            int activeDays = _display.Daily.Values.Count(v => v > 0);
            int uniqueTracks = _display.Tracks.Count;

            return new ListeningStatsSnapshot(
                TotalSeconds: _display.Seconds,
                TotalPlays: _display.Plays,
                TodaySeconds: todaySec,
                WeekSeconds: weekSec,
                StreakDays: streak,
                TopArtists: topArtists,
                TopTracks: topTracks,
                PeriodSeconds: periods,
                DailySeconds: new Dictionary<string, long>(_display.Daily, StringComparer.Ordinal),
                HourlySeconds: (long[])_display.Hourly.Clone(),
                RecentHistory: _display.RecentHistory.ToList(),
                UniqueTrackCount: uniqueTracks,
                ActiveDaysCount: activeDays
            );
        }
    }

    public IReadOnlyList<StatTrackEntry> GetTopTracksForArtist(string? artistFilter, int limit = MaxTopTracks)
    {
        lock (Gate)
        {
            return FilterTopTracksForArtist(_display.Tracks.Values, artistFilter, limit);
        }
    }

    public MusicTrack? ResolveRecentTrack(RecentPlayEntry entry)
    {
        lock (Gate)
        {
            if (_display.Tracks.TryGetValue(entry.Id, out var stored) && stored.ToMusicTrack() is { } full)
            {
                return full;
            }
        }
        return entry.ToMusicTrack();
    }

    public int SyncTopPlaylist(PlaylistRepository playlists, string playlistName, string? artistFilter = null)
    {
        var entries = GetTopTracksForArtist(artistFilter, MaxTopTracks);
        var tracks = entries.Select(e => e.ToMusicTrack()).Where(t => t is not null).Cast<MusicTrack>().ToList();
        if (tracks.Count == 0) return 0;

        bool isGlobal = string.IsNullOrWhiteSpace(artistFilter);
        string sourceKey = isGlobal ? SourceListIdTop20 : SourceListIdArtistPrefix + artistFilter!.Trim();
        var existing = playlists.GetUserPlaylists().FirstOrDefault(p =>
            string.Equals(p.Source, SourceStats, StringComparison.Ordinal)
            && (string.Equals(p.SourceListId, sourceKey, StringComparison.Ordinal)
                || (isGlobal && string.Equals(p.SourceListId, SourceListIdTop50Legacy, StringComparison.Ordinal))));

        if (existing is not null)
        {
            playlists.ReplaceUserPlaylistTracks(existing.Id, tracks);
            if (!string.Equals(existing.Name, playlistName, StringComparison.Ordinal))
            {
                playlists.RenameUserPlaylist(existing.Id, playlistName);
            }
        }
        else
        {
            playlists.CreateUserPlaylist(playlistName, tracks, SourceStats, sourceKey);
        }
        return tracks.Count;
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
        public readonly List<RecentPlayEntry> RecentHistory = [];

        public void Add(MusicTrack track, string? trackJson, DateTimeOffset now, long seconds, bool newPlay)
        {
            string day = now.ToString("yyyy-MM-dd");
            long nowMs = now.ToUnixTimeMilliseconds();
            Seconds += seconds;
            if (newPlay) Plays++;
            if (seconds > 0)
            {
                Daily[day] = Daily.GetValueOrDefault(day) + seconds;
                Hourly[now.Hour] += seconds;
            }
            Tracks.TryGetValue(track.Id, out var prev);
            Tracks[track.Id] = new StatTrackEntry(
                track.Id,
                string.IsNullOrWhiteSpace(track.Name) ? (prev?.Name ?? string.Empty) : track.Name,
                string.IsNullOrWhiteSpace(track.Singer) ? (prev?.Singer ?? string.Empty) : track.Singer,
                string.IsNullOrWhiteSpace(track.Source) ? (prev?.Source ?? "wy") : track.Source,
                track.Img ?? prev?.Img,
                (prev?.PlayCount ?? 0) + (newPlay ? 1 : 0),
                (prev?.TotalSeconds ?? 0) + Math.Max(0, seconds),
                nowMs,
                trackJson ?? prev?.TrackJson
            );

            if (newPlay)
            {
                RecentHistory.RemoveAll(r => string.Equals(r.Id, track.Id, StringComparison.Ordinal));
                RecentHistory.Insert(0, new RecentPlayEntry(
                    track.Id,
                    track.Name,
                    track.Singer,
                    track.Source,
                    track.Img ?? prev?.Img,
                    nowMs
                ));
                if (RecentHistory.Count > MaxRecentHistory)
                {
                    RecentHistory.RemoveRange(MaxRecentHistory, RecentHistory.Count - MaxRecentHistory);
                }
            }
            TrimIfNeeded();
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
                        Math.Max(prev.LastPlayedAt, t.LastPlayedAt),
                        (newer ? t.TrackJson : prev.TrackJson) ?? prev.TrackJson ?? t.TrackJson
                    );
                }
                else
                {
                    Tracks[id] = t;
                }
            }

            if (other.RecentHistory.Count > 0)
            {
                var mergedById = new Dictionary<string, RecentPlayEntry>(StringComparer.Ordinal);
                foreach (var r in RecentHistory.Concat(other.RecentHistory))
                {
                    if (string.IsNullOrWhiteSpace(r.Id)) continue;
                    if (!mergedById.TryGetValue(r.Id, out var cur) || r.PlayedAt >= cur.PlayedAt)
                    {
                        mergedById[r.Id] = r;
                    }
                }
                RecentHistory.Clear();
                RecentHistory.AddRange(
                    mergedById.Values
                        .OrderByDescending(r => r.PlayedAt)
                        .Take(MaxRecentHistory)
                );
            }

            TrimIfNeeded();
        }

        private void TrimIfNeeded()
        {
            if (Daily.Count > MaxDailyKeys)
            {
                foreach (var oldKey in Daily.Keys.OrderBy(k => k, StringComparer.Ordinal).Take(Daily.Count - MaxDailyKeys).ToList())
                {
                    Daily.Remove(oldKey);
                }
            }
            if (Tracks.Count > MaxTrackEntries)
            {
                var keep = new HashSet<string>(
                    Tracks.Values
                        .OrderByDescending(t => t.PlayCount)
                        .ThenByDescending(t => t.TotalSeconds)
                        .ThenByDescending(t => t.LastPlayedAt)
                        .Take(MaxTrackEntries)
                        .Select(t => t.Id),
                    StringComparer.Ordinal
                );
                foreach (var id in Tracks.Keys.Where(k => !keep.Contains(k)).ToList())
                {
                    Tracks.Remove(id);
                }
            }
        }

        public JsonObject ToJson()
        {
            var daily = new JsonObject();
            foreach (var kv in Daily)
            {
                if (kv.Value > 0) daily[kv.Key] = kv.Value;
            }

            var hourly = new JsonArray();
            foreach (long seconds in Hourly) hourly.Add((JsonNode)JsonValue.Create(seconds));

            var tracks = new JsonObject();
            foreach (var kv in Tracks)
            {
                var t = kv.Value;
                var item = new JsonObject
                {
                    ["id"] = t.Id,
                    ["name"] = t.Name,
                    ["singer"] = t.Singer,
                    ["source"] = t.Source,
                    ["playCount"] = t.PlayCount,
                    ["totalSeconds"] = t.TotalSeconds,
                    ["lastPlayedAt"] = t.LastPlayedAt,
                };
                if (!string.IsNullOrWhiteSpace(t.Img)) item["img"] = t.Img;
                if (!string.IsNullOrWhiteSpace(t.TrackJson))
                {
                    try
                    {
                        if (JsonNode.Parse(t.TrackJson) is JsonObject mi) item["musicInfo"] = mi;
                    }
                    catch (JsonException) { }
                }
                tracks[kv.Key] = item;
            }

            var recentArr = new JsonArray();
            foreach (var r in RecentHistory)
            {
                var item = new JsonObject
                {
                    ["id"] = r.Id,
                    ["name"] = r.Name,
                    ["singer"] = r.Singer,
                    ["source"] = r.Source,
                    ["playedAt"] = r.PlayedAt,
                };
                if (!string.IsNullOrWhiteSpace(r.Img)) item["img"] = r.Img;
                recentArr.Add((JsonNode)item);
            }

            return new JsonObject
            {
                ["totalSeconds"] = Seconds,
                ["totalPlays"] = Plays,
                ["dailySeconds"] = daily,
                ["hourlySeconds"] = hourly,
                ["tracks"] = tracks,
                ["recentHistory"] = recentArr,
            };
        }

        public static Counters Read(JsonObject obj)
        {
            var stats = new Counters
            {
                Seconds = Math.Max(0, GetLong(obj["totalSeconds"])),
                Plays = (int)Math.Max(0, GetLong(obj["totalPlays"])),
            };

            if (obj["dailySeconds"] is JsonObject daily)
            {
                foreach (var kv in daily)
                {
                    long v = GetLong(kv.Value);
                    if (v > 0) stats.Daily[kv.Key] = v;
                }
            }
            if (obj["hourlySeconds"] is JsonArray hourly)
            {
                int n = Math.Min(24, hourly.Count);
                for (int i = 0; i < n; i++)
                {
                    stats.Hourly[i] = Math.Max(0, GetLong(hourly[i]));
                }
            }
            if (obj["tracks"] is JsonObject tracksObj)
            {
                foreach (var kv in tracksObj)
                {
                    if (kv.Value is not JsonObject tObj) continue;
                    string id = GetStr(tObj["id"]) ?? kv.Key;
                    var musicInfoObj = tObj["musicInfo"] as JsonObject;
                    string? img = GetStr(tObj["img"])
                        ?? GetStr((musicInfoObj?["meta"] as JsonObject)?["picUrl"]);
                    stats.Tracks[id] = new StatTrackEntry(
                        Id: id,
                        Name: GetStr(tObj["name"]) ?? GetStr(musicInfoObj?["name"]) ?? string.Empty,
                        Singer: GetStr(tObj["singer"]) ?? GetStr(musicInfoObj?["singer"]) ?? string.Empty,
                        Source: GetStr(tObj["source"]) ?? GetStr(musicInfoObj?["source"]) ?? "wy",
                        Img: img,
                        PlayCount: (int)Math.Max(0, GetLong(tObj["playCount"])),
                        TotalSeconds: Math.Max(0, GetLong(tObj["totalSeconds"])),
                        LastPlayedAt: Math.Max(0, GetLong(tObj["lastPlayedAt"])),
                        TrackJson: musicInfoObj?.ToJsonString()
                    );
                }
            }
            if (obj["recentHistory"] is JsonArray recentArr)
            {
                var seen = new HashSet<string>(StringComparer.Ordinal);
                foreach (var item in recentArr)
                {
                    if (item is not JsonObject rObj) continue;
                    string? id = GetStr(rObj["id"]);
                    if (string.IsNullOrEmpty(id) || !seen.Add(id)) continue;
                    stats.RecentHistory.Add(new RecentPlayEntry(
                        Id: id,
                        Name: GetStr(rObj["name"]) ?? string.Empty,
                        Singer: GetStr(rObj["singer"]) ?? string.Empty,
                        Source: GetStr(rObj["source"]) ?? "wy",
                        Img: GetStr(rObj["img"]),
                        PlayedAt: Math.Max(0, GetLong(rObj["playedAt"]))
                    ));
                    if (stats.RecentHistory.Count >= MaxRecentHistory) break;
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
