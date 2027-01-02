using System.Text.Json;
using System.Text.Json.Nodes;
using Xmusic.Core.Models;
using Xmusic.Core.MusicSdk;
using Xmusic.Core.Storage;
using Xmusic.Core.Sync;

namespace Xmusic.Core.Radio;

public sealed record RadioGenreSpec(string Id, string LabelEn, string LabelZh, string SearchKeyword, string WyBangId);

public sealed record RadioCandidate(MusicTrack Track, string ReasonEn, string ReasonZh, double Score);

public static class RadioGenres
{
    public static readonly IReadOnlyList<RadioGenreSpec> All =
    [
        new("mandopop", "Mandopop", "华语流行", "华语流行精选", "3778678"),
        new("cantopop", "Cantopop", "粤语经典", "粤语经典港乐", "2884035"),
        new("western",  "Western",  "欧美流行", "欧美流行精选", "2809513713"),
        new("folk",     "Folk",     "华语民谣", "华语民谣吉他", "5059661515"),
        new("rock",     "Rock",     "摇滚乐队", "华语摇滚乐队", "5059633707"),
        new("rap",      "Hip-Hop",  "说唱 R&B", "中文说唱 R&B", "991319590"),
        new("acg",      "ACG",      "ACG 动漫", "ACG 动漫精选", "71385702"),
        new("light",    "Chill",    "轻音乐",   "轻音乐助眠",   "71384707"),
    ];

    public static RadioGenreSpec Find(string? id) =>
        All.FirstOrDefault(g => string.Equals(g.Id, id, StringComparison.OrdinalIgnoreCase)) ?? All[0];
}

/// <summary>
/// On-device taste profile &amp; dislike rule store (`@xmusic_private_radio_profile_v1` + `@dislike_list`).
/// </summary>
public sealed class TasteProfileStore
{
    public const string KeyProfile = "@xmusic_private_radio_profile_v1";
    public const string KeyDislike = XmusicSyncClient.KeyDislikeRules;

    private readonly XmusicStorageEngine _storage;
    private object Gate => _storage.MutationLock;
    private readonly HashSet<string> _dislikedTrackIds = new(StringComparer.Ordinal);
    private readonly HashSet<string> _dislikedRules = new(StringComparer.OrdinalIgnoreCase);
    private readonly List<string> _seedGenres = ["mandopop", "western"];
    public event Action? LocalRulesMutated;

    public TasteProfileStore(XmusicStorageEngine storage)
    {
        _storage = storage;
        Load();
    }

    public IReadOnlyList<string> SeedGenres
    {
        get { lock (Gate) { return _seedGenres.ToList(); } }
    }

    public void SetSeedGenres(IEnumerable<string> genreIds)
    {
        lock (Gate)
        {
            _seedGenres.Clear();
            foreach (string id in genreIds.Distinct(StringComparer.OrdinalIgnoreCase))
            {
                if (RadioGenres.All.Any(g => g.Id == id)) _seedGenres.Add(id);
            }
            if (_seedGenres.Count == 0) _seedGenres.Add("mandopop");
            PersistProfile();
        }
    }

    public void DislikeTrack(MusicTrack track)
    {
        lock (Gate)
        {
            _dislikedTrackIds.Add(track.Id);
            string rule = $"{track.Name}@{track.Singer}".Trim();
            if (!string.IsNullOrEmpty(rule)) _dislikedRules.Add(rule);
            PersistProfile();
            _storage.SetItem(KeyDislike, string.Join("\n", _dislikedRules.OrderBy(x => x, StringComparer.OrdinalIgnoreCase)));
            LocalRulesMutated?.Invoke();
        }
    }

    public bool IsDisliked(MusicTrack track)
    {
        lock (Gate)
        {
            if (_dislikedTrackIds.Contains(track.Id)) return true;
            string rule = $"{track.Name}@{track.Singer}".Trim();
            return _dislikedRules.Contains(rule);
        }
    }

    public void ApplyRules(string rawRules)
    {
        lock (Gate)
        {
            _dislikedRules.Clear();
            foreach (string line in rawRules.Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
            {
                if (!line.StartsWith('#')) _dislikedRules.Add(line);
            }
        }
    }

    private void Load()
    {
        ApplyRules(_storage.GetItem(KeyDislike) ?? string.Empty);
        string? rawProfile = _storage.GetItem(KeyProfile);
        if (!string.IsNullOrWhiteSpace(rawProfile))
        {
            try
            {
                if (JsonNode.Parse(rawProfile) is JsonObject obj)
                {
                    if (obj["seedGenres"] is JsonArray ga && ga.Count > 0)
                    {
                        _seedGenres.Clear();
                        foreach (var n in ga)
                        {
                            if (n is JsonValue v && v.TryGetValue<string>(out var s)) _seedGenres.Add(s);
                        }
                    }
                    if (obj["dislikedIds"] is JsonArray da)
                    {
                        foreach (var n in da)
                        {
                            if (n is JsonValue v && v.TryGetValue<string>(out var s)) _dislikedTrackIds.Add(s);
                        }
                    }
                }
            }
            catch (JsonException) { }
        }
    }

    private void PersistProfile()
    {
        var ga = new JsonArray();
        foreach (var g in _seedGenres) ga.Add((JsonNode)JsonValue.Create(g));
        var da = new JsonArray();
        foreach (var id in _dislikedTrackIds.Take(300)) da.Add((JsonNode)JsonValue.Create(id));
        var profile = new JsonObject
        {
            ["seedGenres"] = ga,
            ["dislikedIds"] = da,
        };
        _storage.SetItem(KeyProfile, profile.ToJsonString());
    }
}

/// <summary>
/// Local multi-channel Private Radio recommendation &amp; diversity reranker.
/// </summary>
public sealed class PrivateRadioEngine
{
    private readonly TasteProfileStore _profile;
    private readonly PlaylistRepository _playlists;
    private readonly ListeningStatsRepository _stats;

    public PrivateRadioEngine(TasteProfileStore profile, PlaylistRepository playlists, ListeningStatsRepository stats)
    {
        _profile = profile;
        _playlists = playlists;
        _stats = stats;
    }

    public async Task<IReadOnlyList<RadioCandidate>> GenerateBatchAsync(
        MusicSdkService sdk,
        string? explicitGenreId = null,
        int targetCount = 24)
    {
        var candidates = new List<RadioCandidate>();
        var rng = new Random();

        // Channel 1: Favorite / Top Artists search recall
        var topArtists = _stats.GetSnapshot().TopArtists.Select(a => a.Singer)
            .Concat(_playlists.GetTracks(PlaylistRepository.ListIdLove).Select(t => t.Singer))
            .Where(s => !string.IsNullOrWhiteSpace(s) && s != "Local Audio")
            .Distinct(StringComparer.OrdinalIgnoreCase)
            .Take(2)
            .ToList();

        foreach (string artist in topArtists)
        {
            try
            {
                var res = await sdk.SearchMusicAsync("wy", artist, page: 1, limit: 12).ConfigureAwait(false);
                foreach (var t in res.List)
                {
                    candidates.Add(new RadioCandidate(t, $"Because you like {artist}", $"因为你常听 {artist}", 1.2 + rng.NextDouble() * 0.3));
                }
            }
            catch { }
        }

        // Channel 2: Genre chart / keyword recall
        string genreId = explicitGenreId ?? _profile.SeedGenres[rng.Next(_profile.SeedGenres.Count)];
        var genre = RadioGenres.Find(genreId);
        try
        {
            var board = await sdk.GetLeaderboardDetailAsync("wy", genre.WyBangId, page: 1).ConfigureAwait(false);
            foreach (var t in board.Tracks.Take(20))
            {
                candidates.Add(new RadioCandidate(t, $"{genre.LabelEn} Explore", $"{genre.LabelZh}探索", 0.9 + rng.NextDouble() * 0.4));
            }
        }
        catch
        {
            try
            {
                var sr = await sdk.SearchMusicAsync("wy", genre.SearchKeyword, page: 1, limit: 18).ConfigureAwait(false);
                foreach (var t in sr.List)
                {
                    candidates.Add(new RadioCandidate(t, $"{genre.LabelEn} Explore", $"{genre.LabelZh}探索", 0.85 + rng.NextDouble() * 0.4));
                }
            }
            catch { }
        }

        // Channel 3: Nostalgic favorites mixing (up to 4 tracks)
        var favs = _playlists.GetTracks(PlaylistRepository.ListIdLove);
        foreach (var f in favs.OrderBy(_ => rng.Next()).Take(4))
        {
            candidates.Add(new RadioCandidate(f, "From your Favorites", "重温你的红心收藏", 1.0 + rng.NextDouble() * 0.25));
        }

        return RerankAndFilter(candidates, targetCount);
    }

    public IReadOnlyList<RadioCandidate> RerankAndFilter(IEnumerable<RadioCandidate> raw, int limit = 24)
    {
        var seenIds = new HashSet<string>(StringComparer.Ordinal);
        var seenTitleKeys = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var artistCounts = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);
        var result = new List<RadioCandidate>();

        foreach (var c in raw.OrderByDescending(x => x.Score))
        {
            if (result.Count >= limit) break;
            if (_profile.IsDisliked(c.Track)) continue;
            if (!seenIds.Add(c.Track.Id)) continue;
            string titleKey = $"{c.Track.Name.Trim()}|{c.Track.Singer.Trim()}";
            if (!seenTitleKeys.Add(titleKey)) continue;

            string singer = c.Track.Singer.Trim();
            if (!string.IsNullOrEmpty(singer))
            {
                int cnt = artistCounts.GetValueOrDefault(singer);
                if (cnt >= 2) continue; // Artist diversity cap per batch
                artistCounts[singer] = cnt + 1;
            }
            result.Add(c);
        }
        return result;
    }
}
