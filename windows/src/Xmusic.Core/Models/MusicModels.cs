namespace Xmusic.Core.Models;

public sealed record QualityInfo(string Type, string? Size = null, string? Hash = null);

public enum QualityBadgeTier { Secondary, Tertiary }

public readonly record struct QualityBadge(string Text, QualityBadgeTier Tier)
{
    public static QualityBadge? FromRawType(string? rawType)
    {
        if (string.IsNullOrWhiteSpace(rawType)) return null;
        string key = rawType.Trim().ToLowerInvariant();
        return key switch
        {
            "flac24bit" or "flac32bit" or "hires" or "hi-res" or "hr" or "master" or "atmos" or "dolby"
                => new QualityBadge("HR", QualityBadgeTier.Secondary),
            "flac" or "ape" or "wav" or "alac" or "aiff" or "aif" or "sq" or "lossless"
                => new QualityBadge("SQ", QualityBadgeTier.Secondary),
            "320k" or "aac" or "hq" or "high"
                => new QualityBadge("HQ", QualityBadgeTier.Tertiary),
            "128k" or "mp3" or "ogg" or "opus" or "m4a" or "caf" or "sd" or "standard"
                => new QualityBadge("SD", QualityBadgeTier.Tertiary),
            _ when key.Contains("24bit") || key.Contains("32bit") || key.Contains("hires")
                => new QualityBadge("HR", QualityBadgeTier.Secondary),
            _ when key.Contains("flac") || key.Contains("ape") || key.Contains("wav") || key.Contains("alac")
                => new QualityBadge("SQ", QualityBadgeTier.Secondary),
            _ when key.Contains("320")
                => new QualityBadge("HQ", QualityBadgeTier.Tertiary),
            _ when key.Contains("128")
                => new QualityBadge("SD", QualityBadgeTier.Tertiary),
            _ => null,
        };
    }
}

public sealed record MusicTrack(
    string Id,
    string Source,
    string SongId,
    string Name,
    string Singer,
    string AlbumName = "",
    string? AlbumId = null,
    string Interval = "00:00",
    double DurationSec = 0,
    string? Img = null,
    IReadOnlyList<QualityInfo>? Qualities = null,
    string? Hash = null,
    string? StrMediaMid = null,
    string? CopyrightId = null,
    string? LocalPath = null,
    string? AlbumMid = null,
    string? TxSongId = null,
    string? LrcUrl = null,
    string? MrcUrl = null,
    string? TrcUrl = null
)
{
    public IReadOnlyList<QualityInfo> SafeQualities => Qualities ?? Array.Empty<QualityInfo>();

    public QualityBadge? BestQualityBadge
    {
        get
        {
            QualityBadge? best = null;
            int bestRank = -1;
            foreach (var q in SafeQualities)
            {
                var badge = QualityBadge.FromRawType(q.Type);
                if (badge is null) continue;
                int rank = badge.Value.Text switch
                {
                    "HR" => 4,
                    "SQ" => 3,
                    "HQ" => 2,
                    "SD" => 1,
                    _ => 0,
                };
                if (rank > bestRank)
                {
                    bestRank = rank;
                    best = badge;
                }
            }
            return best;
        }
    }
}

public sealed record LyricInfo(
    string Lyric = "",
    string Tlyric = "",
    string Rlyric = "",
    string Lxlyric = ""
);

public sealed record SearchMusicResult(
    IReadOnlyList<MusicTrack> List,
    int Total,
    int Page,
    int Limit,
    int AllPage
);

public sealed record SongListTag(string Id, string Name, string ParentId = "", string ParentName = "", string Source = "");

public sealed record SongListTagGroup(string Name, IReadOnlyList<SongListTag> List);

public sealed record SongListItem(
    string Id,
    string Name,
    string Author,
    string Img,
    string PlayCount,
    string Total,
    string Source,
    string Description = ""
);

public sealed record SongListPageResult(
    IReadOnlyList<SongListItem> List,
    int Total,
    int Page,
    int Limit,
    string Source
);

public sealed record SongListDetailResult(
    string Id,
    string Name,
    string Img,
    string Description,
    string Author,
    string PlayCount,
    IReadOnlyList<MusicTrack> Tracks,
    int Total,
    int Page,
    int Limit,
    string Source
);

public sealed record LeaderboardItem(
    string Id,
    string Name,
    string BangId,
    string Source,
    string? CoverImg = null
);

public sealed record LeaderboardDetailResult(
    IReadOnlyList<MusicTrack> Tracks,
    int Total,
    int Page,
    int Limit,
    string Source
);

public sealed record ResolvedMusicUrl(
    string Url,
    string Quality,
    string Source,
    string? ApiId = null,
    string? ApiName = null
);

public sealed record CommentItem(
    string Id,
    string UserName,
    string Text,
    string TimeStr,
    int LikedCount,
    string? Avatar = null,
    string? Location = null
);

public sealed record CommentPageResult(
    string Source,
    IReadOnlyList<CommentItem> Comments,
    int Total,
    int Page,
    int MaxPage
);

public static class PlatformSources
{
    public static readonly IReadOnlyList<string> AllPlatforms = ["wy", "kw", "tx", "kg", "mg"];
    public static readonly IReadOnlyList<string> SearchFilters = ["all", "wy", "kw", "tx", "kg", "mg"];

    public static string DisplayName(string sourceId, bool chinese) => sourceId.ToLowerInvariant() switch
    {
        "all" => chinese ? "聚合" : "All",
        "wy" => chinese ? "小芸音乐" : "WY Music",
        "kw" => chinese ? "小蜗音乐" : "KW Music",
        "tx" => chinese ? "小秋音乐" : "TX Music",
        "kg" => chinese ? "小枸音乐" : "KG Music",
        "mg" => chinese ? "小蜜音乐" : "MG Music",
        _ => sourceId.ToUpperInvariant(),
    };
}
