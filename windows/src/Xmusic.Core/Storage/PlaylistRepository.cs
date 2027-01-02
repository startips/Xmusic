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
    private object _lock => _storage.MutationLock;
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
            _storage.ReplacePlaylistTracks(ListIdLove, list);
            LocalPlaylistMutated?.Invoke();
        }
        PlaylistsChanged?.Invoke();
        return isNowFav;
    }

    public void RecordRecentPlay(MusicTrack track)
    {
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
            _storage.ReplacePlaylistTracks(ListIdDefault, list);
            LocalPlaylistMutated?.Invoke();
        }
        PlaylistsChanged?.Invoke();
    }

    public UserPlaylistInfo CreateUserPlaylist(
        string name,
        IReadOnlyList<MusicTrack>? initialTracks = null,
        string? source = null,
        string? sourceListId = null)
    {
        string clean = string.IsNullOrWhiteSpace(name) ? "Playlist" : name.Trim();
        var info = new UserPlaylistInfo(
            Id: "userlist_" + Guid.NewGuid().ToString("N")[..12],
            Name: clean,
            Source: string.IsNullOrWhiteSpace(source) ? null : source.Trim(),
            SourceListId: string.IsNullOrWhiteSpace(sourceListId) ? null : sourceListId.Trim(),
            LocationUpdateTime: DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        );
        var deduped = Deduplicate(initialTracks ?? Array.Empty<MusicTrack>());
        lock (_lock)
        {
            _userPlaylists.Add(info);
            _tracksCache[info.Id] = deduped;
            _storage.SetItem(KeyUserList, SerializeUserListJson(_userPlaylists));
            _storage.ReplacePlaylistTracks(info.Id, deduped);
            LocalPlaylistMutated?.Invoke();
        }
        PlaylistsChanged?.Invoke();
        return info;
    }

    public bool ReplaceUserPlaylistTracks(string listId, IReadOnlyList<MusicTrack> tracks)
    {
        var deduped = Deduplicate(tracks);
        lock (_lock)
        {
            int idx = _userPlaylists.FindIndex(p => p.Id == listId);
            if (idx < 0) return false;
            _tracksCache[listId] = deduped;
            _userPlaylists[idx] = _userPlaylists[idx] with
            {
                LocationUpdateTime = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
            };
            _storage.SetItem(KeyUserList, SerializeUserListJson(_userPlaylists));
            _storage.ReplacePlaylistTracks(listId, deduped);
            LocalPlaylistMutated?.Invoke();
        }
        PlaylistsChanged?.Invoke();
        return true;
    }

    public bool RenameUserPlaylist(string listId, string newName)
    {
        string clean = newName.Trim();
        if (clean.Length == 0) return false;
        lock (_lock)
        {
            int idx = _userPlaylists.FindIndex(p => p.Id == listId);
            if (idx < 0) return false;
            _userPlaylists[idx] = _userPlaylists[idx] with
            {
                Name = clean,
                LocationUpdateTime = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
            };
            _storage.SetItem(KeyUserList, SerializeUserListJson(_userPlaylists));
            LocalPlaylistMutated?.Invoke();
        }
        PlaylistsChanged?.Invoke();
        return true;
    }

    public bool DeleteUserPlaylist(string listId)
    {
        lock (_lock)
        {
            int removed = _userPlaylists.RemoveAll(p => p.Id == listId);
            if (removed == 0) return false;
            _tracksCache.Remove(listId);
            _storage.SetItem(KeyUserList, SerializeUserListJson(_userPlaylists));
            _storage.DeletePlaylistTracks(listId);
            LocalPlaylistMutated?.Invoke();
        }
        PlaylistsChanged?.Invoke();
        return true;
    }

    public int AddTracks(string listId, IEnumerable<MusicTrack> tracks, bool prepend = true)
    {
        int added = 0;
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
            SaveTrackList(listId, list);
        }
        PlaylistsChanged?.Invoke();
        return added;
    }

    public bool RemoveTrack(string listId, string trackId)
    {
        lock (_lock)
        {
            if (!_tracksCache.TryGetValue(listId, out var list)) return false;
            int removed = list.RemoveAll(t => t.Id == trackId);
            if (removed == 0) return false;
            SaveTrackList(listId, list);
        }
        PlaylistsChanged?.Invoke();
        return true;
    }

    private void SaveTrackList(string listId, List<MusicTrack> list)
    {
        _storage.ReplacePlaylistTracks(listId, list);
        if (listId != ListIdLocal && listId != ListIdDownload)
        {
            LocalPlaylistMutated?.Invoke();
        }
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

    public JsonObject ExportSyncPayload() => ExportSnapshot(includeLocalPaths: false);

    internal JsonObject ExportSnapshot(bool includeLocalPaths)
    {
        lock (_lock)
        {
            JsonArray Tracks(string listId)
            {
                var arr = new JsonArray();
                if (!_tracksCache.TryGetValue(listId, out var list)) return arr;
                foreach (var track in list)
                {
                    var obj = TrackJsonCodec.ToJsonObject(track);
                    if (!includeLocalPaths) obj.Remove("localPath");
                    arr.Add((JsonNode)obj);
                }
                return arr;
            }

            var userArr = new JsonArray();
            foreach (var pl in _userPlaylists)
            {
                var plObj = new JsonObject
                {
                    ["id"] = pl.Id,
                    ["name"] = pl.Name,
                    ["locationUpdateTime"] = pl.LocationUpdateTime,
                    ["list"] = Tracks(pl.Id),
                };
                if (!string.IsNullOrEmpty(pl.Source)) plObj["source"] = pl.Source;
                if (!string.IsNullOrEmpty(pl.SourceListId)) plObj["sourceListId"] = pl.SourceListId;
                userArr.Add((JsonNode)plObj);
            }

            return new JsonObject
            {
                ["defaultList"] = Tracks(ListIdDefault),
                ["loveList"] = Tracks(ListIdLove),
                ["userList"] = userArr,
            };
        }
    }

    public void ApplyRemoteSyncPayload(JsonObject payload, bool fromBackup = false)
    {
        lock (_lock)
        {
            ApplySnapshot(payload, fromBackup);
            if (fromBackup) LocalPlaylistMutated?.Invoke();
        }
        PlaylistsChanged?.Invoke();
    }

    // A POST can add an item to the server while the user is already removing it.
    // A second push from the old base would treat that item as a remote addition.
    // Reapply only edits made since the POST on top of the returned union.
    internal void ApplyMergeWithPendingEdits(JsonObject sent, JsonObject merged)
    {
        lock (_lock)
        {
            var current = ExportSyncPayload();
            foreach (string key in new[] { "defaultList", "loveList", "userList" })
            {
                if (sent[key] is JsonArray before && current[key] is JsonArray after && merged[key] is JsonArray result)
                    ReplayListEdits(before, after, result, key == "userList");
            }
            ApplyRemoteSyncPayload(merged);
        }
    }

    // Mirrors sameLogicalPlaylist in sync-server. A union can retain another
    // device's id for an imported list or for a manually created list of the same name.
    private static bool SamePlaylist(JsonObject a, JsonObject b)
    {
        var left = ParseUserPlaylistInfo(a);
        var right = ParseUserPlaylistInfo(b);
        if (left is null || right is null) return false;
        bool online = left.Source is not null && left.SourceListId is not null;
        if (online != (right.Source is not null && right.SourceListId is not null)) return false;
        return online
            ? string.Equals(left.Source, right.Source, StringComparison.OrdinalIgnoreCase) && left.SourceListId == right.SourceListId
            : string.Equals(left.Name, right.Name, StringComparison.OrdinalIgnoreCase);
    }

    private static bool TryGetNodeId(JsonObject? obj, out string id)
    {
        id = string.Empty;
        if (obj?["id"] is not JsonValue v) return false;
        if (v.TryGetValue<string>(out var s) && !string.IsNullOrWhiteSpace(s))
        {
            id = s.Trim();
            return true;
        }
        if (v.GetValueKind() == JsonValueKind.Number)
        {
            id = v.ToJsonString();
            return id.Length > 0;
        }
        return false;
    }

    private static Dictionary<string, JsonObject> IndexItemsById(JsonArray items)
    {
        var map = new Dictionary<string, JsonObject>(StringComparer.Ordinal);
        foreach (var node in items)
        {
            if (node is JsonObject obj && TryGetNodeId(obj, out string id))
            {
                map[id] = obj;
            }
        }
        return map;
    }

    private static void ReplayListEdits(JsonArray before, JsonArray after, JsonArray result, bool userLists)
    {
        if (JsonNode.DeepEquals(before, after)) return;
        var sent = IndexItemsById(before);
        var current = IndexItemsById(after);
        var present = new HashSet<string>(StringComparer.Ordinal);
        for (int i = result.Count - 1; i >= 0; --i)
        {
            if (result[i] is not JsonObject remote || !TryGetNodeId(remote, out string id)) continue;
            present.Add(id);
            if (!sent.TryGetValue(id, out var previous))
            {
                if (!userLists) continue;
                previous = sent.Values.FirstOrDefault(item => SamePlaylist(item, remote));
                if (previous is null || !TryGetNodeId(previous, out _)) continue;
            }
            TryGetNodeId(previous, out string originalId);
            present.Add(originalId);
            if (!current.TryGetValue(originalId, out var local))
            {
                result.RemoveAt(i);
                continue;
            }
            if (JsonNode.DeepEquals(previous, local)) continue;
            foreach (var (key, value) in local)
            {
                if (userLists && key == "list" && previous[key] is JsonArray oldList
                    && value is JsonArray newList && remote[key] is JsonArray remoteList)
                    ReplayListEdits(oldList, newList, remoteList, false);
                else if (!JsonNode.DeepEquals(previous[key], value))
                    remote[key] = value?.DeepClone();
            }
        }
        int insertAt = 0;
        foreach (var item in after.OfType<JsonObject>())
        {
            if (!TryGetNodeId(item, out string id)) continue;
            if (present.Contains(id) || (sent.TryGetValue(id, out var old) && JsonNode.DeepEquals(old, item))) continue;
            if (userLists) result.Add(item.DeepClone());
            else result.Insert(insertAt++, item.DeepClone());
        }
    }

    private void ApplySnapshot(JsonObject payload, bool fromBackup)
    {
        var root = (payload["playList"] as JsonObject) ?? payload;
        // A cloud track may refer to a file already on this PC. Resolve its location
        // from the local library, never from another device's absolute path.
        var paths = new Dictionary<string, string>(StringComparer.Ordinal);
        if (!fromBackup)
        {
            foreach (var tracks in _tracksCache.Values)
                foreach (var track in tracks)
                    if (track.LocalPath is { Length: > 0 } path) paths[track.Id] = path;
        }
        List<MusicTrack> ReadTracks(JsonArray items)
        {
            var tracks = ParseTrackArray(items);
            if (fromBackup) return tracks;
            for (int i = 0; i < tracks.Count; i++)
            {
                var track = tracks[i];
                string? local = paths.GetValueOrDefault(track.Id);
                if (local != track.LocalPath) tracks[i] = track with { LocalPath = local };
            }
            return tracks;
        }

        if (root["defaultList"] is JsonArray defArr)
        {
            var list = ReadTracks(defArr);
            if (list.Count > MaxDefaultHistory) list.RemoveRange(MaxDefaultHistory, list.Count - MaxDefaultHistory);
            _tracksCache[ListIdDefault] = list;
            _storage.ReplacePlaylistTracks(ListIdDefault, list);
        }

        if (root["loveList"] is JsonArray loveArr)
        {
            var list = ReadTracks(loveArr);
            _tracksCache[ListIdLove] = list;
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
                if (info is null || nextTracks.ContainsKey(info.Id)) continue;
                nextLists.Add(info);
                nextTracks[info.Id] = uObj["list"] is JsonArray arr ? ReadTracks(arr) : [];
            }

            var removedIds = _userPlaylists.Where(p => !nextTracks.ContainsKey(p.Id)).Select(p => p.Id).ToList();
            _userPlaylists = nextLists;
            foreach (var oldId in removedIds) _tracksCache.Remove(oldId);
            foreach (var kv in nextTracks) _tracksCache[kv.Key] = kv.Value;
            _storage.SetItem(KeyUserList, SerializeUserListJson(nextLists));
            foreach (var oldId in removedIds) _storage.DeletePlaylistTracks(oldId);
            foreach (var kv in nextTracks) _storage.ReplacePlaylistTracks(kv.Key, kv.Value);
        }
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
        if (id is ListIdLove or ListIdDefault or ListIdLocal or ListIdDownload) return null;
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
