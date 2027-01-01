using System.Text.Json;
using System.Text.Json.Nodes;
using Xmusic.Core.Models;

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
    public const long MinQualifyMs = 15_000;

    private readonly XmusicStorageEngine _storage;
    private readonly object _lock = new();

    private long _totalSeconds;
    private int _totalPlays;
    private readonly Dictionary<string, long> _dailySeconds = new(StringComparer.Ordinal);
    private readonly long[] _hourlySeconds = new long[24];
    private readonly Dictionary<string, StatTrackEntry> _tracks = new(StringComparer.Ordinal);

    // Session qualification tracker
    private string? _sessionTrackId;
    private long _sessionAccumMs;
    private bool _sessionQualified;
    private long _pendingSubSecMs;

    public event Action? StatsChanged;

    public ListeningStatsRepository(XmusicStorageEngine storage)
    {
        _storage = storage;
        LoadFromStorage();
    }

    public void OnTrackSessionStarted(string trackId)
    {
        lock (_lock)
        {
            if (_sessionTrackId == trackId) return;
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

        lock (_lock)
        {
            if (_sessionTrackId != track.Id)
            {
                _sessionTrackId = track.Id;
                _sessionAccumMs = 0;
                _sessionQualified = false;
                _pendingSubSecMs = 0;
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
            string dayKey = now.ToString("yyyy-MM-dd");
            _totalSeconds += secToAdd;
            if (qualifiedNow) _totalPlays++;
            _dailySeconds[dayKey] = _dailySeconds.GetValueOrDefault(dayKey) + secToAdd;
            _hourlySeconds[now.Hour] += secToAdd;

            if (_tracks.TryGetValue(track.Id, out var prev))
            {
                _tracks[track.Id] = prev with
                {
                    PlayCount = prev.PlayCount + (qualifiedNow ? 1 : 0),
                    TotalSeconds = prev.TotalSeconds + secToAdd,
                    LastPlayedAt = now.ToUnixTimeMilliseconds(),
                };
            }
            else
            {
                _tracks[track.Id] = new StatTrackEntry(
                    track.Id, track.Name, track.Singer, track.Source, track.Img,
                    PlayCount: qualifiedNow ? 1 : 0,
                    TotalSeconds: secToAdd,
                    LastPlayedAt: now.ToUnixTimeMilliseconds()
                );
            }
        }

        Persist();
        StatsChanged?.Invoke();
    }

    public ListeningStatsSnapshot GetSnapshot()
    {
        lock (_lock)
        {
            var today = DateTimeOffset.Now.Date;
            string todayKey = today.ToString("yyyy-MM-dd");
            long todaySec = _dailySeconds.GetValueOrDefault(todayKey);

            long weekSec = 0;
            for (int d = 0; d < 7; d++)
            {
                weekSec += _dailySeconds.GetValueOrDefault(today.AddDays(-d).ToString("yyyy-MM-dd"));
            }

            int streak = 0;
            for (int d = 0; d < 365; d++)
            {
                if (_dailySeconds.GetValueOrDefault(today.AddDays(-d).ToString("yyyy-MM-dd")) > 0) streak++;
                else if (d > 0) break;
            }

            var topTracks = _tracks.Values
                .OrderByDescending(t => t.PlayCount)
                .ThenByDescending(t => t.TotalSeconds)
                .Take(20)
                .ToList();

            var topArtists = _tracks.Values
                .Where(t => !string.IsNullOrWhiteSpace(t.Singer))
                .GroupBy(t => t.Singer, StringComparer.OrdinalIgnoreCase)
                .Select(g => new ArtistStat(g.First().Singer, g.Sum(x => x.PlayCount), g.Sum(x => x.TotalSeconds)))
                .OrderByDescending(a => a.TotalSeconds)
                .Take(10)
                .ToList();

            return new ListeningStatsSnapshot(_totalSeconds, _totalPlays, todaySec, weekSec, streak, topArtists, topTracks);
        }
    }

    public JsonObject ExportSyncShard()
    {
        lock (_lock)
        {
            var daily = new JsonObject();
            foreach (var kv in _dailySeconds) daily[kv.Key] = kv.Value;

            var hourly = new JsonArray();
            for (int i = 0; i < 24; i++) hourly.Add((JsonNode)JsonValue.Create(_hourlySeconds[i]));

            var tracks = new JsonObject();
            foreach (var kv in _tracks)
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
                ["totalSeconds"] = _totalSeconds,
                ["totalPlays"] = _totalPlays,
                ["dailySeconds"] = daily,
                ["hourlySeconds"] = hourly,
                ["tracks"] = tracks,
            };
        }
    }

    public void ApplyRemotePayload(JsonObject obj)
    {
        lock (_lock)
        {
            _totalSeconds = Math.Max(_totalSeconds, GetLong(obj["totalSeconds"]));
            _totalPlays = Math.Max(_totalPlays, (int)GetLong(obj["totalPlays"]));

            if (obj["dailySeconds"] is JsonObject daily)
            {
                foreach (var kv in daily)
                {
                    long v = GetLong(kv.Value);
                    if (v > _dailySeconds.GetValueOrDefault(kv.Key)) _dailySeconds[kv.Key] = v;
                }
            }
            if (obj["hourlySeconds"] is JsonArray hourly && hourly.Count == 24)
            {
                for (int i = 0; i < 24; i++)
                {
                    _hourlySeconds[i] = Math.Max(_hourlySeconds[i], GetLong(hourly[i]));
                }
            }
            if (obj["tracks"] is JsonObject tracksObj)
            {
                foreach (var kv in tracksObj)
                {
                    if (kv.Value is not JsonObject tObj) continue;
                    string id = GetStr(tObj["id"]) ?? kv.Key;
                    var remote = new StatTrackEntry(
                        Id: id,
                        Name: GetStr(tObj["name"]) ?? string.Empty,
                        Singer: GetStr(tObj["singer"]) ?? string.Empty,
                        Source: GetStr(tObj["source"]) ?? "wy",
                        Img: GetStr(tObj["img"]),
                        PlayCount: (int)GetLong(tObj["playCount"]),
                        TotalSeconds: GetLong(tObj["totalSeconds"]),
                        LastPlayedAt: GetLong(tObj["lastPlayedAt"])
                    );
                    if (_tracks.TryGetValue(id, out var local))
                    {
                        _tracks[id] = local with
                        {
                            PlayCount = Math.Max(local.PlayCount, remote.PlayCount),
                            TotalSeconds = Math.Max(local.TotalSeconds, remote.TotalSeconds),
                            LastPlayedAt = Math.Max(local.LastPlayedAt, remote.LastPlayedAt),
                        };
                    }
                    else if (!string.IsNullOrEmpty(remote.Name))
                    {
                        _tracks[id] = remote;
                    }
                }
            }
        }
        Persist();
        StatsChanged?.Invoke();
    }

    private void LoadFromStorage()
    {
        string? raw = _storage.GetItem(KeyStats);
        if (string.IsNullOrWhiteSpace(raw)) return;
        try
        {
            if (JsonNode.Parse(raw) is JsonObject obj)
            {
                ApplyRemotePayload(obj);
            }
        }
        catch (JsonException) { }
    }

    private void Persist()
    {
        _storage.SetItem(KeyStats, ExportSyncShard().ToJsonString());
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
