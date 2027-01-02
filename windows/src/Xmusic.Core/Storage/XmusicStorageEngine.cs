using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using Microsoft.Data.Sqlite;
using Xmusic.Core.Models;

namespace Xmusic.Core.Storage;

/// <summary>
/// AOT-safe JSON serializer/deserializer for <see cref="MusicTrack"/> aligned with Android &amp; macOS
/// storage and cloud sync (`playlists`) wire schemas.
/// </summary>
public static class TrackJsonCodec
{
    public static JsonObject ToJsonObject(MusicTrack track)
    {
        var obj = new JsonObject
        {
            ["id"] = track.Id,
            ["source"] = track.Source,
            ["songmid"] = track.SongId,
            ["songId"] = track.SongId,
            ["name"] = track.Name,
            ["singer"] = track.Singer,
            ["albumName"] = track.AlbumName,
            ["interval"] = track.Interval,
            ["duration"] = track.DurationSec,
        };
        if (!string.IsNullOrEmpty(track.AlbumId)) obj["albumId"] = track.AlbumId;
        if (!string.IsNullOrEmpty(track.Img)) obj["img"] = track.Img;
        if (!string.IsNullOrEmpty(track.Hash)) obj["hash"] = track.Hash;
        if (!string.IsNullOrEmpty(track.StrMediaMid)) obj["strMediaMid"] = track.StrMediaMid;
        if (!string.IsNullOrEmpty(track.CopyrightId)) obj["copyrightId"] = track.CopyrightId;
        if (!string.IsNullOrEmpty(track.LocalPath)) obj["localPath"] = track.LocalPath;

        // Android and macOS read these from meta. Keep the flat fields for older Windows clients.
        var meta = new JsonObject { ["songId"] = track.SongId };
        if (!string.IsNullOrEmpty(track.Img)) meta["picUrl"] = track.Img;
        if (!string.IsNullOrEmpty(track.AlbumName)) meta["albumName"] = track.AlbumName;
        if (!string.IsNullOrEmpty(track.AlbumId)) meta["albumId"] = track.AlbumId;
        if (!string.IsNullOrEmpty(track.Hash)) meta["hash"] = track.Hash;
        if (!string.IsNullOrEmpty(track.StrMediaMid)) meta["strMediaMid"] = track.StrMediaMid;
        if (!string.IsNullOrEmpty(track.AlbumMid)) meta["albumMid"] = track.AlbumMid;
        if (!string.IsNullOrEmpty(track.TxSongId)) meta["id"] = track.TxSongId;
        if (!string.IsNullOrEmpty(track.CopyrightId)) meta["copyrightId"] = track.CopyrightId;
        if (!string.IsNullOrEmpty(track.LrcUrl)) meta["lrcUrl"] = track.LrcUrl;
        if (!string.IsNullOrEmpty(track.MrcUrl)) meta["mrcUrl"] = track.MrcUrl;
        if (!string.IsNullOrEmpty(track.TrcUrl)) meta["trcUrl"] = track.TrcUrl;
        if (track.SafeQualities.Count > 0)
        {
            var qArr = new JsonArray();
            var qMap = new JsonObject();
            foreach (var q in track.SafeQualities)
            {
                var qObj = new JsonObject();
                if (!string.IsNullOrEmpty(q.Size)) qObj["size"] = q.Size;
                if (!string.IsNullOrEmpty(q.Hash)) qObj["hash"] = q.Hash;
                qMap[q.Type] = qObj.DeepClone();
                qObj["type"] = q.Type;
                qArr.Add((JsonNode)qObj);
            }
            meta["qualitys"] = qArr;
            meta["_qualitys"] = qMap;
            obj["qualities"] = qArr.DeepClone();
        }
        obj["meta"] = meta;
        return obj;
    }

    public static string Serialize(MusicTrack track) => ToJsonObject(track).ToJsonString();

    public static MusicTrack? Deserialize(string? json)
    {
        if (string.IsNullOrWhiteSpace(json)) return null;
        try
        {
            if (JsonNode.Parse(json) is JsonObject obj) return FromJsonObject(obj);
        }
        catch (JsonException) { }
        return null;
    }

    public static MusicTrack? FromJsonObject(JsonObject obj)
    {
        string id = GetStr(obj["id"]) ?? string.Empty;
        string name = GetStr(obj["name"]) ?? string.Empty;
        if (id.Length == 0 || name.Length == 0) return null;

        string source = GetStr(obj["source"]) ?? "wy";
        string singer = GetStr(obj["singer"]) ?? string.Empty;
        var meta = obj["meta"] as JsonObject;
        string prefix = source + "_";
        string? songId = GetStr(meta?["songId"]);
        // Earlier Windows imports sometimes persisted the full prefixed id as songId.
        if (songId is null)
        {
            songId = GetStr(obj["songId"]) ?? GetStr(obj["songmid"]) ?? id;
            if (songId == id && id.StartsWith(prefix, StringComparison.Ordinal) && id.Length > prefix.Length)
                songId = id[prefix.Length..];
        }
        string albumName = GetStr(meta?["albumName"]) ?? GetStr(obj["albumName"]) ?? string.Empty;
        string? albumId = GetStr(meta?["albumId"]) ?? GetStr(obj["albumId"]);
        string interval = GetStr(obj["interval"]) ?? "00:00";
        double duration = GetDouble(obj["duration"], 0);
        if (!double.IsFinite(duration) || duration <= 0)
        {
            duration = 0;
            var parts = interval.Split(':');
            if (parts.Length is 2 or 3)
            {
                foreach (string part in parts)
                {
                    if (!int.TryParse(part, out int n) || n < 0) { duration = 0; break; }
                    duration = duration * 60 + n;
                }
            }
        }
        string? img = GetStr(meta?["picUrl"]) ?? GetStr(obj["img"]);
        string? hash = GetStr(meta?["hash"]) ?? GetStr(obj["hash"]);
        string? strMediaMid = GetStr(meta?["strMediaMid"]) ?? GetStr(obj["strMediaMid"]);
        string? copyrightId = GetStr(meta?["copyrightId"]) ?? GetStr(obj["copyrightId"]);
        string? localPath = GetStr(obj["localPath"]);

        List<QualityInfo>? qualities = null;
        var qArr = (meta?["qualitys"] as JsonArray) ?? (obj["qualities"] as JsonArray);
        if (qArr is { Count: > 0 })
        {
            qualities = new List<QualityInfo>(qArr.Count);
            foreach (var item in qArr)
            {
                if (item is JsonObject qObj)
                {
                    string? qType = GetStr(qObj["type"]);
                    if (!string.IsNullOrEmpty(qType))
                    {
                        qualities.Add(ReadQuality(qType, qObj));
                    }
                }
            }
        }
        else if (meta?["_qualitys"] is JsonObject qMap)
        {
            qualities = [];
            foreach (var (type, value) in qMap)
            {
                if (value is JsonObject q && type.Length > 0) qualities.Add(ReadQuality(type, q));
            }
        }

        return new MusicTrack(
            Id: id,
            Source: source,
            SongId: songId,
            Name: name,
            Singer: singer,
            AlbumName: albumName,
            AlbumId: albumId,
            Interval: interval,
            DurationSec: duration,
            Img: img,
            Qualities: qualities,
            Hash: hash,
            StrMediaMid: strMediaMid,
            CopyrightId: copyrightId,
            LocalPath: localPath,
            AlbumMid: GetStr(meta?["albumMid"]) ?? GetStr(obj["albumMid"]),
            TxSongId: GetStr(meta?["id"]) ?? GetStr(obj["txSongId"]),
            LrcUrl: GetStr(meta?["lrcUrl"]) ?? GetStr(obj["lrcUrl"]),
            MrcUrl: GetStr(meta?["mrcUrl"]) ?? GetStr(obj["mrcUrl"]),
            TrcUrl: GetStr(meta?["trcUrl"]) ?? GetStr(obj["trcUrl"])
        );
    }

    private static QualityInfo ReadQuality(string type, JsonObject obj) =>
        new(type == "flac32bit" ? "flac24bit" : type, GetStr(obj["size"]), GetStr(obj["hash"]));

    private static string? GetStr(JsonNode? node)
    {
        if (node is not JsonValue v) return null;
        if (v.TryGetValue<string>(out var s)) return string.IsNullOrWhiteSpace(s) ? null : s.Trim();
        return v.GetValueKind() == JsonValueKind.Number ? v.ToJsonString() : null;
    }

    private static double GetDouble(JsonNode? node, double fallback)
    {
        if (node is JsonValue v)
        {
            if (v.TryGetValue<double>(out var d)) return d;
            if (v.TryGetValue<long>(out var l)) return l;
            if (v.TryGetValue<string>(out var s) && double.TryParse(s, out var p)) return p;
        }
        return fallback;
    }
}

/// <summary>
/// SQLite WAL storage engine mirroring Android &amp; macOS `XmusicStorageEngine`:
/// - `kv_store` with file overflow into `xmusic_kv_blobs/` when value length > 262,144 characters
/// - `kv_meta`
/// - Relational `playlist_tracks` table with search columns &amp; order index.
/// </summary>
public sealed class XmusicStorageEngine : IDisposable
{
    public const string DatabaseFileName = "xmusic_kv.db";
    public const string BlobDirectoryName = "xmusic_kv_blobs";
    public const int InlineMaxChars = 262_144;

    private readonly object _lock = new();
    // Serialize a repository mutation and its change notification with sync snapshot/commit.
    // Network operations must never hold this lock.
    internal object MutationLock { get; } = new();
    private readonly SqliteConnection _conn;
    private readonly string _blobDir;
    private long _blobSeq;
    private bool _disposed;

    public string DirectoryPath { get; }
    public string DatabasePath { get; }

    public XmusicStorageEngine(string directoryPath, string fileName = DatabaseFileName)
    {
        DirectoryPath = directoryPath;
        Directory.CreateDirectory(directoryPath);
        _blobDir = Path.Combine(directoryPath, BlobDirectoryName);
        Directory.CreateDirectory(_blobDir);
        DatabasePath = Path.Combine(directoryPath, fileName);

        var csb = new SqliteConnectionStringBuilder
        {
            DataSource = DatabasePath,
            Mode = SqliteOpenMode.ReadWriteCreate,
            Cache = SqliteCacheMode.Shared,
        };
        _conn = new SqliteConnection(csb.ToString());
        _conn.Open();
        ConfigureAndMigrate();
    }

    private void ConfigureAndMigrate()
    {
        ExecNonQuery("PRAGMA journal_mode = WAL;");
        ExecNonQuery("PRAGMA synchronous = NORMAL;");
        ExecNonQuery("PRAGMA busy_timeout = 5000;");
        ExecNonQuery("""
            CREATE TABLE IF NOT EXISTS kv_store (
                k TEXT PRIMARY KEY NOT NULL,
                v TEXT,
                blob_file TEXT
            );
            CREATE TABLE IF NOT EXISTS kv_meta (
                k TEXT PRIMARY KEY NOT NULL,
                v TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS playlist_tracks (
                list_id TEXT NOT NULL,
                track_id TEXT NOT NULL,
                pos INTEGER NOT NULL,
                payload TEXT NOT NULL,
                search_name TEXT NOT NULL DEFAULT '',
                search_singer TEXT NOT NULL DEFAULT '',
                search_album TEXT NOT NULL DEFAULT '',
                PRIMARY KEY (list_id, track_id)
            );
            CREATE INDEX IF NOT EXISTS idx_playlist_tracks_order
                ON playlist_tracks (list_id, pos);
            CREATE INDEX IF NOT EXISTS idx_playlist_tracks_search
                ON playlist_tracks (list_id, search_name);
            """);
    }

    private void ExecNonQuery(string sql)
    {
        using var cmd = _conn.CreateCommand();
        cmd.CommandText = sql;
        cmd.ExecuteNonQuery();
    }

    public static string EscapeLikeTerm(string term)
    {
        if (!term.Contains('\\') && !term.Contains('%') && !term.Contains('_')) return term;
        var sb = new StringBuilder(term.Length + 4);
        foreach (char c in term)
        {
            if (c is '\\' or '%' or '_') sb.Append('\\');
            sb.Append(c);
        }
        return sb.ToString();
    }

    public void SetItem(string key, string value)
    {
        string? oldBlobToDelete;
        lock (_lock)
        {
            oldBlobToDelete = FetchBlobFileLocked(key);
            if (value.Length <= InlineMaxChars)
            {
                UpsertKvLocked(key, value, blobFile: null);
            }
            else
            {
                long seq = Interlocked.Increment(ref _blobSeq);
                string hash = Convert.ToHexStringLower(MD5.HashData(Encoding.UTF8.GetBytes(key)));
                string fileName = $"{hash}_{DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()}_{seq}.blob";
                string targetPath = Path.Combine(_blobDir, fileName);
                string tempPath = targetPath + ".tmp";
                File.WriteAllText(tempPath, value, Encoding.UTF8);
                File.Move(tempPath, targetPath, overwrite: true);
                try
                {
                    UpsertKvLocked(key, value: null, blobFile: fileName);
                }
                catch
                {
                    try { File.Delete(targetPath); } catch { }
                    throw;
                }
            }
        }
        if (!string.IsNullOrEmpty(oldBlobToDelete))
        {
            try { File.Delete(Path.Combine(_blobDir, oldBlobToDelete)); } catch { }
        }
    }

    public string? GetItem(string key)
    {
        lock (_lock)
        {
            using var cmd = _conn.CreateCommand();
            cmd.CommandText = "SELECT v, blob_file FROM kv_store WHERE k = $k;";
            cmd.Parameters.AddWithValue("$k", key);
            using var reader = cmd.ExecuteReader();
            if (!reader.Read()) return null;

            if (!reader.IsDBNull(1))
            {
                string blobFile = reader.GetString(1);
                string blobPath = Path.Combine(_blobDir, blobFile);
                return File.Exists(blobPath) ? File.ReadAllText(blobPath, Encoding.UTF8) : null;
            }
            return reader.IsDBNull(0) ? null : reader.GetString(0);
        }
    }

    public void RemoveItem(string key)
    {
        string? oldBlob;
        lock (_lock)
        {
            oldBlob = FetchBlobFileLocked(key);
            using var cmd = _conn.CreateCommand();
            cmd.CommandText = "DELETE FROM kv_store WHERE k = $k;";
            cmd.Parameters.AddWithValue("$k", key);
            cmd.ExecuteNonQuery();
        }
        if (!string.IsNullOrEmpty(oldBlob))
        {
            try { File.Delete(Path.Combine(_blobDir, oldBlob)); } catch { }
        }
    }

    public IReadOnlyList<string> ListKeys(string prefix)
    {
        if (string.IsNullOrEmpty(prefix)) return Array.Empty<string>();
        lock (_lock)
        {
            var keys = new List<string>();
            using var cmd = _conn.CreateCommand();
            cmd.CommandText = "SELECT k FROM kv_store WHERE k LIKE $p ESCAPE '\\';";
            cmd.Parameters.AddWithValue("$p", EscapeLikeTerm(prefix) + "%");
            using var reader = cmd.ExecuteReader();
            while (reader.Read()) keys.Add(reader.GetString(0));
            return keys;
        }
    }

    public void ReplacePlaylistTracks(string listId, IReadOnlyList<MusicTrack> tracks)
    {
        lock (_lock)
        {
            using var tx = _conn.BeginTransaction();
            using (var del = _conn.CreateCommand())
            {
                del.Transaction = tx;
                del.CommandText = "DELETE FROM playlist_tracks WHERE list_id = $lid;";
                del.Parameters.AddWithValue("$lid", listId);
                del.ExecuteNonQuery();
            }

            using var ins = _conn.CreateCommand();
            ins.Transaction = tx;
            ins.CommandText = """
                INSERT OR REPLACE INTO playlist_tracks
                (list_id, track_id, pos, payload, search_name, search_singer, search_album)
                VALUES ($lid, $tid, $pos, $payload, $sname, $ssinger, $salbum);
                """;
            var pLid = ins.Parameters.Add("$lid", SqliteType.Text);
            var pTid = ins.Parameters.Add("$tid", SqliteType.Text);
            var pPos = ins.Parameters.Add("$pos", SqliteType.Integer);
            var pPayload = ins.Parameters.Add("$payload", SqliteType.Text);
            var pName = ins.Parameters.Add("$sname", SqliteType.Text);
            var pSinger = ins.Parameters.Add("$ssinger", SqliteType.Text);
            var pAlbum = ins.Parameters.Add("$salbum", SqliteType.Text);

            var seen = new HashSet<string>(StringComparer.Ordinal);
            int pos = 0;
            foreach (var track in tracks)
            {
                if (!seen.Add(track.Id)) continue;
                pLid.Value = listId;
                pTid.Value = track.Id;
                pPos.Value = pos++;
                pPayload.Value = TrackJsonCodec.Serialize(track);
                pName.Value = track.Name.ToLowerInvariant();
                pSinger.Value = track.Singer.ToLowerInvariant();
                pAlbum.Value = track.AlbumName.ToLowerInvariant();
                ins.ExecuteNonQuery();
            }
            tx.Commit();
        }
    }

    public List<MusicTrack> LoadPlaylistTracks(string listId)
    {
        lock (_lock)
        {
            var tracks = new List<MusicTrack>();
            using var cmd = _conn.CreateCommand();
            cmd.CommandText = "SELECT payload FROM playlist_tracks WHERE list_id = $lid ORDER BY pos ASC;";
            cmd.Parameters.AddWithValue("$lid", listId);
            using var reader = cmd.ExecuteReader();
            while (reader.Read())
            {
                if (TrackJsonCodec.Deserialize(reader.GetString(0)) is { } track)
                {
                    tracks.Add(track);
                }
            }
            return tracks;
        }
    }

    public void DeletePlaylistTracks(string listId)
    {
        lock (_lock)
        {
            using var cmd = _conn.CreateCommand();
            cmd.CommandText = "DELETE FROM playlist_tracks WHERE list_id = $lid;";
            cmd.Parameters.AddWithValue("$lid", listId);
            cmd.ExecuteNonQuery();
        }
    }

    private string? FetchBlobFileLocked(string key)
    {
        using var cmd = _conn.CreateCommand();
        cmd.CommandText = "SELECT blob_file FROM kv_store WHERE k = $k;";
        cmd.Parameters.AddWithValue("$k", key);
        var obj = cmd.ExecuteScalar();
        return obj is string s && !string.IsNullOrEmpty(s) ? s : null;
    }

    private void UpsertKvLocked(string key, string? value, string? blobFile)
    {
        using var cmd = _conn.CreateCommand();
        cmd.CommandText = """
            INSERT INTO kv_store (k, v, blob_file) VALUES ($k, $v, $b)
            ON CONFLICT(k) DO UPDATE SET v = excluded.v, blob_file = excluded.blob_file;
            """;
        cmd.Parameters.AddWithValue("$k", key);
        cmd.Parameters.AddWithValue("$v", (object?)value ?? DBNull.Value);
        cmd.Parameters.AddWithValue("$b", (object?)blobFile ?? DBNull.Value);
        cmd.ExecuteNonQuery();
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        lock (_lock)
        {
            _conn.Dispose();
        }
    }
}
