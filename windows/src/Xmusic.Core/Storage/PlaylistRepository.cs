using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using Xmusic.Core.Models;

namespace Xmusic.Core.Storage;

public sealed record UserPlaylistInfo(
    string Id,
    string Name,
    string? Source = null,
    string? SourceListId = null,
    long? LocationUpdateTime = null
);

/// <summary>
/// Persistent playlist &amp; local library repository mirroring Android &amp; macOS `PlaylistRepository`:
/// - `love`: Favorites (synced)
/// - `default`: Recent playback history, capped at 200 (synced)
/// - `local`: Local scanned / drag-dropped audio files (local-only, NOT synced)
/// - User playlists in `@user_list` + `playlist_tracks` table (synced).
/// </summary>
public sealed class PlaylistRepository
{
    public const string KeyUserList = "@user_list";
    public const string ListIdLove = "love";
    public const string ListIdDefault = "default";
    public const string ListIdLocal = "local";
    public const string ListIdDownload = "download";
    public const int MaxDefaultHistory = 200;

    private static readonly HashSet<string> SupportedAudioExtensions = new(StringComparer.OrdinalIgnoreCase)
    {
        ".mp3", ".flac", ".wav", ".m4a", ".aac", ".ogg", ".wma", ".alac",
    };

    private readonly XmusicStorageEngine _storage;
    private readonly object _lock = new();
    private List<UserPlaylistInfo> _userPlaylists = [];
    private Dictionary<string, List<MusicTrack>> _tracksCache = new(StringComparer.Ordinal);

    public event Action? PlaylistsChanged;
    public event Action? LocalPlaylistMutated;

    public PlaylistRepository(XmusicStorageEngine storage)
    {
        _storage = storage;
        ReloadFromStorage();
    }

    public void ReloadFromStorage()
    {
        var parsedUser = ParseUserListJson(_storage.GetItem(KeyUserList));
        var map = new Dictionary<string, List<MusicTrack>>(StringComparer.Ordinal);
        foreach (string bid in new[] { ListIdLove, ListIdDefault, ListIdLocal, ListIdDownload })
        {
            map[bid] = _storage.LoadPlaylistTracks(bid);
        }
        foreach (var pl in parsedUser)
        {
            map[pl.Id] = _storage.LoadPlaylistTracks(pl.Id);
        }

        lock (_lock)
        {
            _userPlaylists = parsedUser;
            _tracksCache = map;
        }
        PlaylistsChanged?.Invoke();
    }

    public IReadOnlyList<UserPlaylistInfo> GetUserPlaylists()
    {
        lock (_lock) { return _userPlaylists.ToList(); }
    }

    public IReadOnlyList<MusicTrack> GetTracks(string listId)
    {
        lock (_lock)
        {
            return _tracksCache.TryGetValue(listId, out var list) ? list.ToList() : Array.Empty<MusicTrack>();
        }
    }

    public int GetTrackCount(string listId)
    {
        lock (_lock)
        {
            return _tracksCache.TryGetValue(listId, out var list) ? list.Count : 0;
        }
    }

    public bool IsFavorite(string trackId)
    {
        lock (_lock)
        {
            return _tracksCache.TryGetValue(ListIdLove, out var list) && list.Any(t => t.Id == trackId);
        }
    }

    public bool ToggleFavorite(MusicTrack track)
    {
        bool isNowFav;
        List<MusicTrack> snapshot;
        lock (_lock)
        {
            if (!_tracksCache.TryGetValue(ListIdLove, out var list))
            {
                list = [];
                _tracksCache[ListIdLove] = list;
            }
            int idx = list.FindIndex(t => t.Id == track.Id);
            if (idx >= 0)
            {
                list.RemoveAt(idx);
                isNowFav = false;
            }
            else
            {
                list.Insert(0, track);
                isNowFav = true;
            }
            snapshot = list.ToList();
        }
        _storage.ReplacePlaylistTracks(ListIdLove, snapshot);
        PlaylistsChanged?.Invoke();
        LocalPlaylistMutated?.Invoke();
        return isNowFav;
    }

    public void RecordRecentPlay(MusicTrack track)
    {
        List<MusicTrack> snapshot;
        lock (_lock)
        {
            if (!_tracksCache.TryGetValue(ListIdDefault, out var list))
            {
                list = [];
                _tracksCache[ListIdDefault] = list;
            }
            list.RemoveAll(t => t.Id == track.Id);
            list.Insert(0, track);
            if (list.Count > MaxDefaultHistory)
            {
                list.RemoveRange(MaxDefaultHistory, list.Count - MaxDefaultHistory);
            }
            snapshot = list.ToList();
        }
        _storage.ReplacePlaylistTracks(ListIdDefault, snapshot);
        PlaylistsChanged?.Invoke();
        LocalPlaylistMutated?.Invoke();
    }

    public UserPlaylistInfo CreateUserPlaylist(string name, IReadOnlyList<MusicTrack>? initialTracks = null)
    {
        string clean = string.IsNullOrWhiteSpace(name) ? "Playlist" : name.Trim();
        var info = new UserPlaylistInfo(
            Id: "userlist_" + Guid.NewGuid().ToString("N")[..12],
            Name: clean,
            LocationUpdateTime: DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        );
        var deduped = Deduplicate(initialTracks ?? Array.Empty<MusicTrack>());
        List<UserPlaylistInfo> metaSnap;
        lock (_lock)
        {
            _userPlaylists.Add(info);
            _tracksCache[info.Id] = deduped;
            metaSnap = _userPlaylists.ToList();
        }
        _storage.SetItem(KeyUserList, SerializeUserListJson(metaSnap));
        _storage.ReplacePlaylistTracks(info.Id, deduped);
        PlaylistsChanged?.Invoke();
        LocalPlaylistMutated?.Invoke();
        return info;
    }

    public bool RenameUserPlaylist(string listId, string newName)
    {
        string clean = newName.Trim();
        if (clean.Length == 0) return false;
        List<UserPlaylistInfo>? metaSnap = null;
        lock (_lock)
        {
            int idx = _userPlaylists.FindIndex(p => p.Id == listId);
            if (idx < 0) return false;
            _userPlaylists[idx] = _userPlaylists[idx] with
            {
                Name = clean,
                LocationUpdateTime = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
            };
            metaSnap = _userPlaylists.ToList();
        }
        _storage.SetItem(KeyUserList, SerializeUserListJson(metaSnap));
        PlaylistsChanged?.Invoke();
        LocalPlaylistMutated?.Invoke();
        return true;
    }

    public bool DeleteUserPlaylist(string listId)
    {
        List<UserPlaylistInfo>? metaSnap = null;
        lock (_lock)
        {
            int removed = _userPlaylists.RemoveAll(p => p.Id == listId);
            if (removed == 0) return false;
            _tracksCache.Remove(listId);
            metaSnap = _userPlaylists.ToList();
        }
        _storage.SetItem(KeyUserList, SerializeUserListJson(metaSnap));
        _storage.DeletePlaylistTracks(listId);
        PlaylistsChanged?.Invoke();
        LocalPlaylistMutated?.Invoke();
        return true;
    }

    public int AddTracks(string listId, IEnumerable<MusicTrack> tracks, bool prepend = true)
    {
        int added = 0;
        List<MusicTrack> snapshot;
        lock (_lock)
        {
            if (!_tracksCache.TryGetValue(listId, out var list))
            {
                list = [];
                _tracksCache[listId] = list;
            }
            var existing = new HashSet<string>(list.Select(t => t.Id), StringComparer.Ordinal);
            var incoming = new List<MusicTrack>();
            foreach (var t in tracks)
            {
                if (existing.Add(t.Id))
                {
                    incoming.Add(t);
                    added++;
                }
            }
            if (added == 0) return 0;
            if (prepend) list.InsertRange(0, incoming);
            else list.AddRange(incoming);
            snapshot = list.ToList();
        }
        _storage.ReplacePlaylistTracks(listId, snapshot);
        PlaylistsChanged?.Invoke();
        if (listId != ListIdLocal && listId != ListIdDownload)
        {
            LocalPlaylistMutated?.Invoke();
        }
        return added;
    }

    public bool RemoveTrack(string listId, string trackId)
    {
        List<MusicTrack> snapshot;
        lock (_lock)
        {
            if (!_tracksCache.TryGetValue(listId, out var list)) return false;
            int removed = list.RemoveAll(t => t.Id == trackId);
            if (removed == 0) return false;
            snapshot = list.ToList();
        }
        _storage.ReplacePlaylistTracks(listId, snapshot);
        PlaylistsChanged?.Invoke();
        if (listId != ListIdLocal && listId != ListIdDownload)
        {
            LocalPlaylistMutated?.Invoke();
        }
        return true;
    }

    public int ImportLocalPaths(IEnumerable<string> paths)
    {
        var tracks = new List<MusicTrack>();
        foreach (string rawPath in paths)
        {
            if (string.IsNullOrWhiteSpace(rawPath)) continue;
            if (Directory.Exists(rawPath))
            {
                try
                {
                    foreach (string file in Directory.EnumerateFiles(rawPath, "*.*", SearchOption.AllDirectories))
                    {
                        if (SupportedAudioExtensions.Contains(Path.GetExtension(file)))
                        {
                            tracks.Add(CreateLocalTrackFromFile(file));
                        }
                    }
                }
                catch { }
            }
            else if (File.Exists(rawPath) && SupportedAudioExtensions.Contains(Path.GetExtension(rawPath)))
            {
                tracks.Add(CreateLocalTrackFromFile(rawPath));
            }
        }
        return tracks.Count > 0 ? AddTracks(ListIdLocal, tracks, prepend: true) : 0;
    }

    public static MusicTrack CreateLocalTrackFromFile(string filePath)
    {
        string fullPath = Path.GetFullPath(filePath);
        string hash = Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(fullPath.ToLowerInvariant())))[..16];
        string stem = Path.GetFileNameWithoutExtension(fullPath);
        string singer = "Local Audio";
        string title = stem;

        int sep = stem.IndexOf(" - ", StringComparison.Ordinal);
        if (sep > 0 && sep + 3 < stem.Length)
        {
            singer = stem[..sep].Trim();
            title = stem[(sep + 3)..].Trim();
        }

        string ext = Path.GetExtension(fullPath).TrimStart('.').ToLowerInvariant();
        string quality = ext is "flac" or "wav" or "alac" ? ext : "320k";
        return new MusicTrack(
            Id: $"local_{hash}",
            Source: "local",
            SongId: hash,
            Name: string.IsNullOrWhiteSpace(title) ? stem : title,
            Singer: string.IsNullOrWhiteSpace(singer) ? "Local Audio" : singer,
            AlbumName: Path.GetFileName(Path.GetDirectoryName(fullPath) ?? string.Empty),
            Qualities: [new QualityInfo(quality)],
            LocalPath: fullPath
        );
    }

    // MARK: - Sync payload export / restore (100% compatible with sync-server & Android/macOS)

    public JsonObject ExportSyncPayload()
    {
        var defArr = new JsonArray();
        foreach (var t in GetTracks(ListIdDefault)) defArr.Add((JsonNode)TrackJsonCodec.ToJsonObject(t));

        var loveArr = new JsonArray();
        foreach (var t in GetTracks(ListIdLove)) loveArr.Add((JsonNode)TrackJsonCodec.ToJsonObject(t));

        var userArr = new JsonArray();
        foreach (var pl in GetUserPlaylists())
        {
            var plObj = new JsonObject
            {
                ["id"] = pl.Id,
                ["name"] = pl.Name,
                ["locationUpdateTime"] = pl.LocationUpdateTime is { } ts ? JsonValue.Create(ts) : null,
            };
            if (!string.IsNullOrEmpty(pl.Source)) plObj["source"] = pl.Source;
            if (!string.IsNullOrEmpty(pl.SourceListId)) plObj["sourceListId"] = pl.SourceListId;
            var listArr = new JsonArray();
            foreach (var t in GetTracks(pl.Id)) listArr.Add((JsonNode)TrackJsonCodec.ToJsonObject(t));
            plObj["list"] = listArr;
            userArr.Add((JsonNode)plObj);
        }

        return new JsonObject
        {
            ["defaultList"] = defArr,
            ["loveList"] = loveArr,
            ["userList"] = userArr,
        };
    }

    public void ApplyRemoteSyncPayload(JsonObject payload)
    {
        var root = (payload["playList"] as JsonObject) ?? payload;

        if (root["defaultList"] is JsonArray defArr)
        {
            var list = ParseTrackArray(defArr);
            if (list.Count > MaxDefaultHistory) list.RemoveRange(MaxDefaultHistory, list.Count - MaxDefaultHistory);
            lock (_lock) { _tracksCache[ListIdDefault] = list; }
            _storage.ReplacePlaylistTracks(ListIdDefault, list);
        }

        if (root["loveList"] is JsonArray loveArr)
        {
            var list = ParseTrackArray(loveArr);
            lock (_lock) { _tracksCache[ListIdLove] = list; }
            _storage.ReplacePlaylistTracks(ListIdLove, list);
        }

        if (root["userList"] is JsonArray userArr)
        {
            var nextLists = new List<UserPlaylistInfo>();
            var nextTracks = new Dictionary<string, List<MusicTrack>>(StringComparer.Ordinal);
            foreach (var node in userArr)
            {
                if (node is not JsonObject uObj) continue;
                var info = ParseUserPlaylistInfo(uObj);
                if (info is null) continue;
                nextLists.Add(info);
                nextTracks[info.Id] = uObj["list"] is JsonArray arr ? ParseTrackArray(arr) : [];
            }

            List<string> removedIds;
            lock (_lock)
            {
                var nextIdSet = new HashSet<string>(nextLists.Select(p => p.Id), StringComparer.Ordinal);
                removedIds = _userPlaylists.Where(p => !nextIdSet.Contains(p.Id)).Select(p => p.Id).ToList();
                _userPlaylists = nextLists;
                foreach (var oldId in removedIds) _tracksCache.Remove(oldId);
                foreach (var kv in nextTracks) _tracksCache[kv.Key] = kv.Value;
            }
            _storage.SetItem(KeyUserList, SerializeUserListJson(nextLists));
            foreach (var oldId in removedIds) _storage.DeletePlaylistTracks(oldId);
            foreach (var kv in nextTracks) _storage.ReplacePlaylistTracks(kv.Key, kv.Value);
        }

        PlaylistsChanged?.Invoke();
    }

    public static List<MusicTrack> ParseTrackArray(JsonArray arr)
    {
        var outList = new List<MusicTrack>(arr.Count);
        var seen = new HashSet<string>(StringComparer.Ordinal);
        foreach (var node in arr)
        {
            if (node is JsonObject obj && TrackJsonCodec.FromJsonObject(obj) is { } track && seen.Add(track.Id))
            {
                outList.Add(track);
            }
        }
        return outList;
    }

    private static List<MusicTrack> Deduplicate(IEnumerable<MusicTrack> tracks)
    {
        var res = new List<MusicTrack>();
        var seen = new HashSet<string>(StringComparer.Ordinal);
        foreach (var t in tracks)
        {
            if (seen.Add(t.Id)) res.Add(t);
        }
        return res;
    }

    private static List<UserPlaylistInfo> ParseUserListJson(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return [];
        try
        {
            if (JsonNode.Parse(raw) is JsonArray arr)
            {
                var list = new List<UserPlaylistInfo>(arr.Count);
                foreach (var node in arr)
                {
                    if (node is JsonObject obj && ParseUserPlaylistInfo(obj) is { } info) list.Add(info);
                }
                return list;
            }
        }
        catch (JsonException) { }
        return [];
    }

    private static UserPlaylistInfo? ParseUserPlaylistInfo(JsonObject obj)
    {
        string? id = obj["id"] is JsonValue iv && iv.TryGetValue<string>(out var s1) ? s1.Trim() : null;
        string? name = obj["name"] is JsonValue nv && nv.TryGetValue<string>(out var s2) ? s2.Trim() : null;
        if (string.IsNullOrEmpty(id) || string.IsNullOrEmpty(name)) return null;
        string? src = obj["source"] is JsonValue sv && sv.TryGetValue<string>(out var s3) && !string.IsNullOrWhiteSpace(s3) ? s3.Trim() : null;
        string? srcId = obj["sourceListId"] is JsonValue slv && slv.TryGetValue<string>(out var s4) && !string.IsNullOrWhiteSpace(s4) ? s4.Trim() : null;
        long? ts = obj["locationUpdateTime"] is JsonValue tv && tv.TryGetValue<long>(out var l) && l > 0 ? l : null;
        return new UserPlaylistInfo(id, name, src, srcId, ts);
    }

    private static string SerializeUserListJson(List<UserPlaylistInfo> lists)
    {
        var arr = new JsonArray();
        foreach (var pl in lists)
        {
            var obj = new JsonObject
            {
                ["id"] = pl.Id,
                ["name"] = pl.Name,
                ["locationUpdateTime"] = pl.LocationUpdateTime is { } ts ? JsonValue.Create(ts) : null,
            };
            if (!string.IsNullOrEmpty(pl.Source)) obj["source"] = pl.Source;
            if (!string.IsNullOrEmpty(pl.SourceListId)) obj["sourceListId"] = pl.SourceListId;
            arr.Add((JsonNode)obj);
        }
        return arr.ToJsonString();
    }
}
