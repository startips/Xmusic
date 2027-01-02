using System.Security.Cryptography;
using System.Text;
using uniffi.xmusic_sdk_ffi;
using Xmusic.Core.Models;
using Xmusic.Core.Security;

namespace Xmusic.Core.MusicSdk;

/// <summary>
/// Thread-safe singleton bridge over startips/xmusic-sdk (xmusic_sdk_ffi.dll) providing
/// cross-platform search, song lists, leaderboards, lyrics, and QuickJS-NG custom source resolution.
/// </summary>
public sealed class MusicSdkService : IDisposable
{
    private readonly object _initLock = new();
    private NativeXmusicSdk? _sdk;
    private string? _initError;
    private bool _disposed;
    private readonly CustomSourceRuntime _sources;
    public string? ActiveCustomSourceId => _sources.ActiveId;
    public string[] LoadedCustomSourceIds => _sources.LoadedIds;

    public string CoreVersion { get; private set; } = "unknown";
    public bool IsAvailable => EnsureSdk() is not null;
    public string? InitError => _initError;

    private readonly string _cacheDir;

    public MusicSdkService(string? cacheDirectory = null)
    {
        _sources = new CustomSourceRuntime(
            (info, timeoutMs) => RequireSdk().UserApiLoadScriptById(info, timeoutMs, setActive: false),
            id => RequireSdk().UserApiStatusById(id),
            id => RequireSdk().UserApiSetActiveScript(id),
            id => RequireSdk().UserApiUnloadScriptById(id));
        _cacheDir = cacheDirectory ?? Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "Xmusic",
            "SdkCache"
        );
    }

    private NativeXmusicSdk? EnsureSdk()
    {
        if (_sdk is not null) return _sdk;
        lock (_initLock)
        {
            if (_sdk is not null) return _sdk;
            if (_disposed || _initError is not null) return null;
            try
            {
                Directory.CreateDirectory(_cacheDir);
                CoreVersion = XmusicSdkFfiMethods.SdkCoreVersion();
                var http = new WindowsHostHttpClient();
                var cfg = new NativeSdkConfig(
                    cacheDir: _cacheDir,
                    hotUpdatePublicKeyB64: null,
                    hotUpdateManifestUrl: null
                );
                _sdk = new NativeXmusicSdk(http, cfg);
                return _sdk;
            }
            catch (Exception ex)
            {
                _initError = ex.Message;
                return null;
            }
        }
    }

    public Task<SearchMusicResult> SearchMusicAsync(string source, string keyword, int page = 1, int limit = 30) =>
        Task.Run(() =>
        {
            var sdk = RequireSdk();
            var raw = string.Equals(source, "all", StringComparison.OrdinalIgnoreCase)
                ? sdk.SearchAggregated(keyword, page, limit)
                : sdk.SearchMusic(source, keyword, page, limit);
            return new SearchMusicResult(
                List: raw.list.Select(FromNativeTrack).ToList(),
                Total: raw.total,
                Page: raw.page,
                Limit: raw.limit,
                AllPage: raw.allPage
            );
        });

    public Task<SongListPageResult> SearchSongListsAsync(string source, string keyword, int page = 1, int limit = 24) =>
        Task.Run(() =>
        {
            var sdk = RequireSdk();
            if (!string.Equals(source, "all", StringComparison.OrdinalIgnoreCase))
            {
                var res = sdk.SearchSongLists(source, keyword, page, limit);
                var items = res.list.Select(x => new SongListItem(
                    Id: x.id, Name: x.name, Author: x.author, Img: x.img ?? string.Empty,
                    PlayCount: x.playCount ?? string.Empty, Total: x.total.ToString(),
                    Source: x.source, Description: x.desc ?? string.Empty
                )).ToList();
                return new SongListPageResult(items, res.total, res.page, res.limit, res.source);
            }

            var merged = new List<SongListItem>();
            foreach (string plat in PlatformSources.AllPlatforms)
            {
                try
                {
                    var res = sdk.SearchSongLists(plat, keyword, page, Math.Max(6, limit / 3));
                    foreach (var x in res.list)
                    {
                        merged.Add(new SongListItem(
                            Id: x.id, Name: x.name, Author: x.author, Img: x.img ?? string.Empty,
                            PlayCount: x.playCount ?? string.Empty, Total: x.total.ToString(),
                            Source: x.source, Description: x.desc ?? string.Empty
                        ));
                    }
                }
                catch { }
            }
            return new SongListPageResult(merged, merged.Count, page, limit, "all");
        });

    public Task<IReadOnlyList<string>> GetHotSearchAsync(string source = "wy") =>
        Task.Run<IReadOnlyList<string>>(() =>
        {
            string normalized = string.Equals(source, "all", StringComparison.OrdinalIgnoreCase) || string.IsNullOrWhiteSpace(source)
                ? "wy"
                : source.Trim().ToLowerInvariant();
            return RequireSdk().GetHotSearch(normalized);
        });

    public Task<IReadOnlyList<string>> GetSearchTipsAsync(string source, string keyword)
    {
        string clean = keyword?.Trim() ?? string.Empty;
        if (clean.Length == 0)
        {
            return Task.FromResult<IReadOnlyList<string>>(Array.Empty<string>());
        }

        return Task.Run<IReadOnlyList<string>>(() =>
        {
            var sdk = RequireSdk();
            List<string> raw = string.IsNullOrWhiteSpace(source)
                || string.Equals(source, "all", StringComparison.OrdinalIgnoreCase)
                ? sdk.GetSearchTips(clean)
                : sdk.GetSearchTipsForSource(source.Trim().ToLowerInvariant(), clean);

            var result = new List<string>(Math.Min(10, raw.Count));
            var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (string tip in raw)
            {
                string t = tip?.Trim() ?? string.Empty;
                if (t.Length > 0 && seen.Add(t))
                {
                    result.Add(t);
                    if (result.Count >= 10) break;
                }
            }
            return result;
        });
    }

    /// <summary>
    /// Parses a playlist URL, `source:id`, or raw playlist ID across supported platforms
    /// (wy, tx, kw, kg, mg) for one-click online playlist import.
    /// </summary>
    public static (string Source, string ListId)? ParsePlaylistImportInput(string? rawInput, string defaultSource = "wy")
    {
        if (string.IsNullOrWhiteSpace(rawInput)) return null;
        string text = rawInput.Trim();
        string fallback = PlatformSources.AllPlatforms.Contains(defaultSource, StringComparer.OrdinalIgnoreCase)
            ? defaultSource.ToLowerInvariant()
            : "wy";

        // Explicit "source:id" shorthand (e.g. "wy:3778678", "kg:gcid_3z...")
        var prefixMatch = System.Text.RegularExpressions.Regex.Match(
            text,
            @"^(wy|tx|kw|kg|mg)\s*[:：/]\s*([A-Za-z0-9_\-]+)$",
            System.Text.RegularExpressions.RegexOptions.IgnoreCase);
        if (prefixMatch.Success)
        {
            return (prefixMatch.Groups[1].Value.ToLowerInvariant(), prefixMatch.Groups[2].Value);
        }

        // Bare Kugou global_collection_id
        if (text.StartsWith("gcid_", StringComparison.OrdinalIgnoreCase))
        {
            return ("kg", text);
        }

        // Extract URL if user pasted share text containing a URL
        var urlMatch = System.Text.RegularExpressions.Regex.Match(text, @"https?://[^\s""'<>]+", System.Text.RegularExpressions.RegexOptions.IgnoreCase);
        string candidate = urlMatch.Success ? urlMatch.Value : text;
        string lower = candidate.ToLowerInvariant();

        if (lower.Contains("163.com") || lower.Contains("163cn"))
        {
            var m = System.Text.RegularExpressions.Regex.Match(candidate, @"(?:[?&]id=|/playlist/)(\d+)", System.Text.RegularExpressions.RegexOptions.IgnoreCase);
            if (m.Success) return ("wy", m.Groups[1].Value);
        }
        if (lower.Contains("qq.com"))
        {
            var m = System.Text.RegularExpressions.Regex.Match(candidate, @"(?:/playlist/|/details/|[?&](?:id|tid)=)(\d+)", System.Text.RegularExpressions.RegexOptions.IgnoreCase);
            if (m.Success) return ("tx", m.Groups[1].Value);
        }
        if (lower.Contains("kuwo.cn"))
        {
            var m = System.Text.RegularExpressions.Regex.Match(candidate, @"(?:playlist_detail/|[?&]pid=)(\d+)", System.Text.RegularExpressions.RegexOptions.IgnoreCase);
            if (m.Success) return ("kw", m.Groups[1].Value);
        }
        if (lower.Contains("kugou.com"))
        {
            var gcid = System.Text.RegularExpressions.Regex.Match(candidate, @"(gcid_[A-Za-z0-9_]+)", System.Text.RegularExpressions.RegexOptions.IgnoreCase);
            if (gcid.Success) return ("kg", gcid.Groups[1].Value);
            var m = System.Text.RegularExpressions.Regex.Match(candidate, @"(?:special/single/|[?&](?:specialid|global_collection_id)=)([A-Za-z0-9_]+)", System.Text.RegularExpressions.RegexOptions.IgnoreCase);
            if (m.Success) return ("kg", m.Groups[1].Value);
        }
        if (lower.Contains("migu.cn"))
        {
            var m = System.Text.RegularExpressions.Regex.Match(candidate, @"(?:/playlist/|[?&]id=)(\d+)", System.Text.RegularExpressions.RegexOptions.IgnoreCase);
            if (m.Success) return ("mg", m.Groups[1].Value);
        }

        // Plain numeric ID
        if (System.Text.RegularExpressions.Regex.IsMatch(text, @"^\d{4,20}$"))
        {
            return (fallback, text);
        }

        return null;
    }

    public Task<(IReadOnlyList<SongListTag> HotTags, IReadOnlyList<SongListTagGroup> Groups)> GetSongListTagsAsync(string source) =>
        Task.Run<(IReadOnlyList<SongListTag>, IReadOnlyList<SongListTagGroup>)>(() =>
        {
            var res = RequireSdk().GetSongListTags(source);
            var hot = res.hotTags.Select(t => new SongListTag(t.id, t.name, t.parentId, t.parentName, t.source)).ToList();
            var groups = res.tags.Select(g => new SongListTagGroup(
                g.name,
                g.list.Select(t => new SongListTag(t.id, t.name, t.parentId, t.parentName, t.source)).ToList()
            )).ToList();
            return (hot, groups);
        });

    public Task<SongListPageResult> GetSongListsAsync(string source, string sortId = "hot", string tagId = "", int page = 1) =>
        Task.Run(() =>
        {
            var res = RequireSdk().GetSongLists(source, sortId, tagId, page);
            var items = res.list.Select(x => new SongListItem(
                Id: x.id,
                Name: x.name,
                Author: x.author,
                Img: x.img ?? string.Empty,
                PlayCount: x.playCount ?? string.Empty,
                Total: x.total.ToString(),
                Source: x.source,
                Description: x.desc ?? string.Empty
            )).ToList();
            return new SongListPageResult(items, res.total, res.page, res.limit, res.source);
        });

    public Task<SongListDetailResult> GetSongListDetailAsync(string source, string id, int page = 1) =>
        Task.Run(() =>
        {
            var res = RequireSdk().GetSongListDetail(source, id, page);
            return new SongListDetailResult(
                Id: id,
                Name: res.info.name,
                Img: res.info.img ?? string.Empty,
                Description: res.info.desc ?? string.Empty,
                Author: res.info.author,
                PlayCount: res.info.playCount ?? string.Empty,
                Tracks: res.list.Select(FromNativeTrack).ToList(),
                Total: res.total,
                Page: res.page,
                Limit: res.limit,
                Source: res.source
            );
        });

    public Task<IReadOnlyList<LeaderboardItem>> GetLeaderboardsAsync(string source) =>
        Task.Run<IReadOnlyList<LeaderboardItem>>(() =>
            RequireSdk().GetLeaderboards(source)
                .Select(b => new LeaderboardItem(b.id, b.name, b.bangId, b.source))
                .ToList());

    public Task<LeaderboardDetailResult> GetLeaderboardDetailAsync(string source, string bangId, int page = 1) =>
        Task.Run(() =>
        {
            var res = RequireSdk().GetLeaderboardDetail(source, bangId, page);
            return new LeaderboardDetailResult(
                Tracks: res.list.Select(FromNativeTrack).ToList(),
                Total: res.total,
                Page: res.page,
                Limit: res.limit,
                Source: res.source
            );
        });

    public Task<LyricInfo> GetLyricAsync(MusicTrack track) =>
        Task.Run(() =>
        {
            var res = RequireSdk().GetLyric(track.Source, ToNativeTrack(track));
            return new LyricInfo(res.lyric, res.tlyric, res.rlyric, res.lxlyric);
        });

    public Task<string?> GetPicUrlAsync(MusicTrack track) =>
        Task.Run(() => RequireSdk().GetPicUrl(track.Source, ToNativeTrack(track)));

    public Task<CommentPageResult> GetCommentsAsync(MusicTrack track, bool hot = true, int page = 1, int limit = 25) =>
        Task.Run(() =>
        {
            var sdk = RequireSdk();
            var raw = hot
                ? sdk.GetHotComments(track.Source, ToNativeTrack(track), page, limit)
                : sdk.GetComments(track.Source, ToNativeTrack(track), page, limit);
            var list = raw.comments.Select(c => new CommentItem(
                Id: c.id,
                UserName: c.userName,
                Text: c.text,
                TimeStr: c.timeStr,
                LikedCount: c.likedCount ?? 0,
                Avatar: c.avatar,
                Location: c.location
            )).ToList();
            return new CommentPageResult(raw.source, list, raw.total, raw.page, raw.maxPage);
        });

    public async Task<StoredUserApiSource> FetchCustomSourceScriptAsync(string scriptUrl, CancellationToken ct = default)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(TimeSpan.FromSeconds(25));
        using var response = await PublicHttp.Scripts.GetAsync(scriptUrl, timeout.Token).ConfigureAwait(false);
        response.EnsureSuccessStatusCode();
        byte[] bytes = await PublicHttp.ReadBodyCappedAsync(response.Content, timeout.Token).ConfigureAwait(false);
        string script = Encoding.UTF8.GetString(bytes).TrimStart('\uFEFF');
        if (string.IsNullOrWhiteSpace(script)) throw new InvalidDataException("Empty custom source script");
        var meta = XmusicSdkFfiMethods.ParseUserApiScriptHeader(script);
        string name = string.IsNullOrWhiteSpace(meta?.name) ? "Custom Source" : meta.name;
        return new StoredUserApiSource(SourceId(scriptUrl), name, scriptUrl, script,
            Description: meta?.description ?? "", Version: meta?.version ?? "",
            Author: meta?.author ?? "", Homepage: meta?.homepage ?? "");
    }

    private static string SourceId(string key) =>
        "win_api_" + Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(key)))[..24];

    public string LoadCustomSourceById(string id, string fallbackName, string script, bool setActive, ulong timeoutMs = 15_000)
    {
        if (Encoding.UTF8.GetByteCount(script) > ScriptUrlValidator.MaxDecompressedResponseBytes)
            throw new InvalidDataException("Custom source exceeds 16 MiB");
        var meta = XmusicSdkFfiMethods.ParseUserApiScriptHeader(script);
        string name = string.IsNullOrWhiteSpace(meta?.name) ? fallbackName : meta.name;
        var info = new NativeUserApiScriptInfo(
            id: id,
            name: name,
            description: meta?.description ?? string.Empty,
            version: meta?.version ?? string.Empty,
            author: meta?.author ?? string.Empty,
            homepage: meta?.homepage ?? string.Empty,
            script: script
        );
        _sources.Load(info, timeoutMs, setActive);
        return name;
    }

    public void UnloadCustomSourceById(string id) => _sources.Unload(id);

    public Task<ResolvedMusicUrl> ResolveMusicUrlByIdAsync(string apiId, MusicTrack track, string preferredQuality = "320k", bool forceRefresh = false) =>
        Task.Run(() =>
        {
            var res = RequireSdk().UserApiResolveMusicUrlById(_sources.NativeId(apiId), ToNativeTrack(track), preferredQuality, forceRefresh);
            return new ResolvedMusicUrl(res.url, res.actualQuality, track.Source, apiId);
        });

    public async Task<string> LoadCustomSourceFromUrlAsync(string scriptUrl, ulong timeoutMs = 15_000)
    {
        var source = await FetchCustomSourceScriptAsync(scriptUrl).ConfigureAwait(false);
        return await Task.Run(() => LoadCustomSourceById(source.Id, source.Name, source.Script, true, timeoutMs)).ConfigureAwait(false);
    }

    public string LoadCustomSourceScript(string script, ulong timeoutMs = 15_000) =>
        LoadCustomSourceById(SourceId(script), "Custom Source", script, true, timeoutMs);

    public Task<ResolvedMusicUrl> ResolveMusicUrlAsync(MusicTrack track, string preferredQuality = "320k", bool forceRefresh = false) =>
        Task.Run(() =>
        {
            var res = RequireSdk().UserApiResolveMusicUrl(ToNativeTrack(track), preferredQuality, forceRefresh);
            return new ResolvedMusicUrl(res.url, res.actualQuality, track.Source);
        });

    private NativeXmusicSdk RequireSdk()
    {
        return EnsureSdk() ?? throw new InvalidOperationException(_initError ?? "xmusic_sdk_ffi.dll is unavailable");
    }

    internal static MusicTrack FromNativeTrack(NativeMusicTrack n) => new(
        Id: n.id,
        Source: n.source,
        SongId: n.songId,
        Name: n.name,
        Singer: n.singer,
        AlbumName: n.albumName,
        AlbumId: n.albumId,
        Interval: n.interval,
        DurationSec: n.durationSec,
        Img: n.img,
        Qualities: n.qualities.Select(q => new QualityInfo(q.qualityType, q.size, q.hash)).ToList(),
        Hash: n.hash,
        StrMediaMid: n.strMediaMid,
        CopyrightId: n.copyrightId,
        AlbumMid: n.albumMid,
        TxSongId: n.txSongId,
        LrcUrl: n.lrcUrl,
        MrcUrl: n.mrcUrl,
        TrcUrl: n.trcUrl
    );

    internal static NativeMusicTrack ToNativeTrack(MusicTrack t) => new(
        id: t.Id,
        source: t.Source,
        songId: t.SongId,
        name: t.Name,
        singer: t.Singer,
        albumName: t.AlbumName,
        albumId: t.AlbumId,
        interval: t.Interval,
        durationSec: t.DurationSec,
        img: t.Img,
        qualities: t.SafeQualities.Select(q => new NativeQualityInfo(q.Type, q.Size, q.Hash)).ToList(),
        hash: t.Hash,
        strMediaMid: t.StrMediaMid,
        albumMid: t.AlbumMid,
        txSongId: t.TxSongId,
        copyrightId: t.CopyrightId,
        lrcUrl: t.LrcUrl,
        mrcUrl: t.MrcUrl,
        trcUrl: t.TrcUrl
    );

    public void Dispose()
    {
        lock (_initLock)
        {
            _disposed = true;
            _sdk?.Dispose();
            _sdk = null;
        }
    }
}
