using System.ComponentModel;
using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.UI;
using Windows.UI.Text;
using Xmusic.App.Localization;
using Xmusic.Core.Lyric;
using Xmusic.Core.Models;
using Xmusic.Core.Storage;

namespace Xmusic.App.Models;

public sealed class TrackRowVm : INotifyPropertyChanged
{
    private static readonly SolidColorBrush FavActiveBrush = new(Color.FromArgb(255, 0xE5, 0x48, 0x4D));
    private static readonly SolidColorBrush FavIdleBrush = new(Color.FromArgb(145, 160, 170, 165));

    private bool _isCurrent;
    private bool _isFavorite;

    public int Index { get; }
    public string IndexText => Index.ToString();
    public MusicTrack Track { get; }
    public string Name => Track.Name;
    public string Singer => Track.Singer;
    public string AlbumName => string.IsNullOrWhiteSpace(Track.AlbumName) ? "—" : Track.AlbumName;
    public string Interval => Track.Interval;
    public string SourceBadge => Track.Source.ToLowerInvariant() switch
    {
        "local" => AppStrings.T("LOCAL", "本地"),
        "wy" => AppStrings.T("WY", "小芸"),
        "kw" => AppStrings.T("KW", "小蜗"),
        "tx" => AppStrings.T("TX", "小秋"),
        "kg" => AppStrings.T("KG", "小枸"),
        "mg" => AppStrings.T("MG", "小蜜"),
        _ => Track.Source.ToUpperInvariant(),
    };
    public string QualityBadgeText => Track.BestQualityBadge?.Text ?? string.Empty;
    public Visibility QualityBadgeVisibility => string.IsNullOrEmpty(QualityBadgeText) ? Visibility.Collapsed : Visibility.Visible;
    public ImageSource? CoverImage { get; }

    public bool IsCurrent
    {
        get => _isCurrent;
        set
        {
            if (_isCurrent == value) return;
            _isCurrent = value;
            Notify(nameof(IsCurrent));
            Notify(nameof(IndexVisibility));
            Notify(nameof(PlayingGlyphVisibility));
            Notify(nameof(TitleFontWeight));
        }
    }

    public bool IsFavorite
    {
        get => _isFavorite;
        set
        {
            if (_isFavorite == value) return;
            _isFavorite = value;
            Notify(nameof(IsFavorite));
            Notify(nameof(FavoriteGlyph));
            Notify(nameof(FavoriteBrush));
        }
    }

    public Visibility IndexVisibility => _isCurrent ? Visibility.Collapsed : Visibility.Visible;
    public Visibility PlayingGlyphVisibility => _isCurrent ? Visibility.Visible : Visibility.Collapsed;
    public FontWeight TitleFontWeight => _isCurrent
        ? Microsoft.UI.Text.FontWeights.SemiBold
        : Microsoft.UI.Text.FontWeights.Medium;
    public string FavoriteGlyph => _isFavorite ? "\uEB52" : "\uEB51";
    public Brush FavoriteBrush => _isFavorite ? FavActiveBrush : FavIdleBrush;

    public event PropertyChangedEventHandler? PropertyChanged;

    public TrackRowVm(int index, MusicTrack track, bool isCurrent = false, bool isFavorite = false)
    {
        Index = index;
        Track = track;
        _isCurrent = isCurrent;
        _isFavorite = isFavorite;
        if (!string.IsNullOrWhiteSpace(track.Img) && Uri.TryCreate(track.Img, UriKind.Absolute, out var uri))
        {
            CoverImage = new BitmapImage(uri) { DecodePixelWidth = 72 };
        }
    }

    private void Notify(string prop) => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(prop));
}

public sealed class SongListCardVm
{
    public SongListItem Item { get; }
    public string Name => Item.Name;
    public string Author => string.IsNullOrWhiteSpace(Item.Author)
        ? PlatformSources.DisplayName(Item.Source, AppStrings.IsChinese)
        : Item.Author;
    public string PlayCount => Item.PlayCount;
    public Visibility PlayCountVisibility => string.IsNullOrWhiteSpace(Item.PlayCount) ? Visibility.Collapsed : Visibility.Visible;
    public ImageSource? CoverImage { get; }

    public SongListCardVm(SongListItem item)
    {
        Item = item;
        if (!string.IsNullOrWhiteSpace(item.Img) && Uri.TryCreate(item.Img, UriKind.Absolute, out var uri))
        {
            CoverImage = new BitmapImage(uri) { DecodePixelWidth = 240 };
        }
    }
}

public sealed class LeaderboardRowVm
{
    public LeaderboardItem Item { get; }
    public string Name => Item.Name;
    public LeaderboardRowVm(LeaderboardItem item) => Item = item;
}

public sealed class UserPlaylistRowVm
{
    public string Id { get; }
    public string Name { get; }
    public string CountText { get; }
    public UserPlaylistRowVm(string id, string name, int count)
    {
        Id = id;
        Name = name;
        CountText = count.ToString();
    }
}

public static class StatsFormatHelper
{
    public static string FormatDuration(long totalSeconds)
    {
        long totalMin = Math.Max(0, totalSeconds / 60);
        long hrs = totalMin / 60;
        long mins = totalMin % 60;
        if (hrs > 0)
        {
            return AppStrings.T($"{hrs} hr {mins} min", $"{hrs} 小时 {mins} 分钟");
        }
        if (totalMin > 0)
        {
            return AppStrings.T($"{totalMin} min", $"{totalMin} 分钟");
        }
        if (totalSeconds > 0)
        {
            return AppStrings.T($"{totalSeconds} sec", $"{totalSeconds} 秒");
        }
        return AppStrings.T("0 min", "0 分钟");
    }

    public static string FormatRelativeTime(long epochMs)
    {
        if (epochMs <= 0) return string.Empty;
        var dt = DateTimeOffset.FromUnixTimeMilliseconds(epochMs).ToLocalTime();
        var now = DateTimeOffset.Now;
        var diff = now - dt;
        if (diff.TotalMinutes < 1) return AppStrings.T("Just now", "刚刚");
        if (diff.TotalMinutes < 60)
        {
            int mins = Math.Max(1, (int)diff.TotalMinutes);
            return AppStrings.T($"{mins}m ago", $"{mins} 分钟前");
        }
        if (dt.Date == now.Date) return dt.ToString("HH:mm");
        if (dt.Date == now.Date.AddDays(-1)) return AppStrings.T($"Yesterday {dt:HH:mm}", $"昨天 {dt:HH:mm}");
        return dt.Year == now.Year ? dt.ToString("MM-dd HH:mm") : dt.ToString("yyyy-MM-dd");
    }

    public static string FormatSourceBadge(string source) => source.ToLowerInvariant() switch
    {
        "local" => AppStrings.T("LOCAL", "本地"),
        "wy" => AppStrings.T("WY", "小芸"),
        "kw" => AppStrings.T("KW", "小蜗"),
        "tx" => AppStrings.T("TX", "小秋"),
        "kg" => AppStrings.T("KG", "小枸"),
        "mg" => AppStrings.T("MG", "小蜜"),
        _ => source.ToUpperInvariant(),
    };
}

public sealed class ArtistStatRowVm
{
    public string RankText { get; }
    public string Singer { get; }
    public string DetailText { get; }
    public ArtistStatRowVm(int rank, string singer, int plays, long seconds)
    {
        RankText = rank.ToString();
        Singer = singer;
        DetailText = AppStrings.T(
            $"{plays} plays · {StatsFormatHelper.FormatDuration(seconds)}",
            $"{plays} 次播放 · {StatsFormatHelper.FormatDuration(seconds)}"
        );
    }
}

public sealed class StatsTopTrackRowVm
{
    public int Rank { get; }
    public string RankText => Rank.ToString();
    public StatTrackEntry Entry { get; }
    public string Name => Entry.Name;
    public string Singer => Entry.Singer;
    public string SourceBadge => StatsFormatHelper.FormatSourceBadge(Entry.Source);
    public string MetricText { get; }
    public ImageSource? CoverImage { get; }

    public StatsTopTrackRowVm(int rank, StatTrackEntry entry)
    {
        Rank = rank;
        Entry = entry;
        MetricText = AppStrings.T(
            $"{entry.PlayCount} plays · {StatsFormatHelper.FormatDuration(entry.TotalSeconds)}",
            $"{entry.PlayCount} 次 · {StatsFormatHelper.FormatDuration(entry.TotalSeconds)}"
        );
        if (!string.IsNullOrWhiteSpace(entry.Img) && Uri.TryCreate(entry.Img, UriKind.Absolute, out var uri))
        {
            CoverImage = new BitmapImage(uri) { DecodePixelWidth = 72 };
        }
    }
}

public sealed class StatsRecentRowVm
{
    public RecentPlayEntry Entry { get; }
    public MusicTrack? FallbackTrack { get; }
    public string Name => Entry.Name;
    public string Singer => Entry.Singer;
    public string SourceBadge => StatsFormatHelper.FormatSourceBadge(Entry.Source);
    public string TimeText { get; }
    public ImageSource? CoverImage { get; }

    public StatsRecentRowVm(RecentPlayEntry entry, MusicTrack? fallbackTrack = null)
    {
        Entry = entry;
        FallbackTrack = fallbackTrack;
        TimeText = StatsFormatHelper.FormatRelativeTime(entry.PlayedAt);
        if (!string.IsNullOrWhiteSpace(entry.Img) && Uri.TryCreate(entry.Img, UriKind.Absolute, out var uri))
        {
            CoverImage = new BitmapImage(uri) { DecodePixelWidth = 72 };
        }
    }
}

public sealed class CustomSourceRowVm
{
    public string Id { get; }
    public string Name { get; }
    public string DetailText { get; }
    public string StatusText { get; }
    public CustomSourceRowVm(string id, string name, bool isActive, bool cooledDown, bool loadFailed, string version = "", string sourceUrl = "")
    {
        Id = id;
        Name = string.IsNullOrWhiteSpace(version) ? name : $"{name}  v{version.TrimStart('v', 'V')}";
        DetailText = string.IsNullOrWhiteSpace(sourceUrl)
            ? AppStrings.T("Local script", "本地导入脚本")
            : sourceUrl;
        StatusText = isActive
            ? (loadFailed
                ? AppStrings.T("Active (Update failed, keeping previous)", "当前主源（更新失败，沿用旧版）")
                : (cooledDown ? AppStrings.T("Active (Cooldown)", "当前主源（冷却中）") : AppStrings.T("Active", "当前主源")))
            : (loadFailed
                ? AppStrings.T("Load failed", "加载失败")
                : (cooledDown ? AppStrings.T("Backup (Cooldown)", "备用（冷却中）") : AppStrings.T("Backup", "备用")));
    }
}

public sealed class OutputDeviceOptionVm
{
    public string Id { get; }
    public string DisplayName { get; }
    public OutputDeviceOptionVm(string id, string displayName)
    {
        Id = id;
        DisplayName = displayName;
    }
    public override string ToString() => DisplayName;
}

public sealed class LogRowVm
{
    private static readonly SolidColorBrush ErrorBrush = new(Color.FromArgb(255, 0xE5, 0x48, 0x4D));
    private static readonly SolidColorBrush WarnBrush = new(Color.FromArgb(255, 0xE8, 0x9B, 0x2D));
    private static readonly SolidColorBrush InfoBrush = new(Color.FromArgb(180, 140, 150, 146));

    public string Level { get; }
    public string Category { get; }
    public string TimeText { get; }
    public string Message { get; }
    public Brush LevelBrush { get; }

    public LogRowVm(AppLogEntry entry)
    {
        Level = entry.Level;
        Category = entry.Category;
        TimeText = entry.Timestamp.ToLocalTime().ToString("HH:mm:ss.fff");
        Message = entry.Message;
        LevelBrush = entry.Level switch
        {
            "ERROR" => ErrorBrush,
            "WARN" => WarnBrush,
            _ => InfoBrush,
        };
    }
}

public sealed class RadioTrackRowVm
{
    public int Index { get; }
    public string IndexText => Index.ToString();
    public MusicTrack Track { get; }
    public string Name => Track.Name;
    public string Singer => Track.Singer;
    public string ReasonText { get; }
    public ImageSource? CoverImage { get; }

    public RadioTrackRowVm(int index, MusicTrack track, string reasonText)
    {
        Index = index;
        Track = track;
        ReasonText = reasonText;
        if (!string.IsNullOrWhiteSpace(track.Img) && Uri.TryCreate(track.Img, UriKind.Absolute, out var uri))
        {
            CoverImage = new BitmapImage(uri) { DecodePixelWidth = 72 };
        }
    }
}

public sealed class CommentRowVm
{
    public string UserName { get; }
    public string Text { get; }
    public string MetaText { get; }
    public CommentRowVm(CommentItem item)
    {
        UserName = string.IsNullOrWhiteSpace(item.UserName) ? AppStrings.T("Listener", "乐迷") : item.UserName;
        Text = item.Text;
        string loc = string.IsNullOrWhiteSpace(item.Location) ? string.Empty : $" · {item.Location}";
        MetaText = $"{item.TimeStr}{loc} · ♥ {item.LikedCount}";
    }
}

public sealed class CommandPaletteItemVm
{
    public string Id { get; }
    public string Title { get; }
    public string Shortcut { get; }
    public CommandPaletteItemVm(string id, string title, string shortcut = "")
    {
        Id = id;
        Title = title;
        Shortcut = shortcut;
    }
}

public sealed class SearchTipVm
{
    public string Text { get; }
    public SearchTipVm(string text) => Text = text;
}

/// <summary>
/// Spatial distance-faded lyric line ViewModel with zero-allocation static brush tiers
/// and smooth word-timed (<c>Lxlyric</c>) karaoke progress bar support.
/// </summary>
public sealed class LyricLineVm : INotifyPropertyChanged
{
    // Pre-allocated distance tiers (0 = active, 1..4 = progressively receding edge fade)
    private static readonly SolidColorBrush[] MainBrushes =
    [
        new(Color.FromArgb(255, 255, 255, 255)),
        new(Color.FromArgb(156, 255, 255, 255)),
        new(Color.FromArgb(106, 255, 255, 255)),
        new(Color.FromArgb(68,  255, 255, 255)),
        new(Color.FromArgb(36,  255, 255, 255)),
    ];

    private static readonly SolidColorBrush[] SubBrushes =
    [
        new(Color.FromArgb(205, 255, 255, 255)),
        new(Color.FromArgb(116, 255, 255, 255)),
        new(Color.FromArgb(78,  255, 255, 255)),
        new(Color.FromArgb(50,  255, 255, 255)),
        new(Color.FromArgb(26,  255, 255, 255)),
    ];

    private static readonly double[] MainSizes = [26.0, 19.5, 18.5, 18.0, 17.5];

    private int _distanceTier = 2;
    private bool _showTranslation = true;
    private double _karaokeProgress01;

    public ParsedLyricLine Line { get; }
    public string Text => Line.Text;
    public string Translation => Line.Translation ?? string.Empty;
    public bool HasWords => Line.SafeWords.Count > 0;

    public Visibility TranslationVisibility =>
        _showTranslation && !string.IsNullOrWhiteSpace(Line.Translation)
            ? Visibility.Visible
            : Visibility.Collapsed;

    public bool IsActive
    {
        get => _distanceTier == 0;
        set => SetDistanceTier(value ? 0 : 2);
    }

    public double MainFontSize => MainSizes[_distanceTier];
    public FontWeight MainWeight => _distanceTier == 0
        ? Microsoft.UI.Text.FontWeights.Bold
        : Microsoft.UI.Text.FontWeights.SemiBold;
    public Brush MainForeground => MainBrushes[_distanceTier];
    public Brush SubForeground => SubBrushes[_distanceTier];
    public Visibility ActiveAccentVisibility => _distanceTier == 0 ? Visibility.Visible : Visibility.Collapsed;
    public Visibility KaraokeBarVisibility => _distanceTier == 0 && HasWords ? Visibility.Visible : Visibility.Collapsed;
    public double KaraokeBarWidth => Math.Round(180.0 * Math.Clamp(_karaokeProgress01, 0.0, 1.0), 1);

    public event PropertyChangedEventHandler? PropertyChanged;

    public LyricLineVm(ParsedLyricLine line, bool showTranslation = true)
    {
        Line = line;
        _showTranslation = showTranslation;
    }

    public void SetShowTranslation(bool show)
    {
        if (_showTranslation == show) return;
        _showTranslation = show;
        Notify(nameof(TranslationVisibility));
    }

    public void SetDistanceTier(int distance)
    {
        int clamped = Math.Clamp(distance, 0, 4);
        if (_distanceTier == clamped) return;
        bool wasActive = _distanceTier == 0;
        _distanceTier = clamped;
        if (clamped != 0) _karaokeProgress01 = 0;

        if (wasActive != (clamped == 0))
        {
            Notify(nameof(IsActive));
            Notify(nameof(MainWeight));
            Notify(nameof(ActiveAccentVisibility));
            Notify(nameof(KaraokeBarVisibility));
            Notify(nameof(KaraokeBarWidth));
        }
        Notify(nameof(MainFontSize));
        Notify(nameof(MainForeground));
        Notify(nameof(SubForeground));
    }

    public void UpdateWordProgress(int currentTimeMs, int offsetMs)
    {
        if (_distanceTier != 0 || !HasWords) return;
        var words = Line.SafeWords;
        int count = words.Count;
        double completed = 0.0;
        for (int i = 0; i < count; i++)
        {
            completed += LyricEngine.WordProgress(words[i], Line.TimeMs, offsetMs, currentTimeMs);
        }
        double next01 = count > 0 ? Math.Clamp(completed / count, 0.0, 1.0) : 0.0;
        if (Math.Abs(next01 - _karaokeProgress01) >= 0.015)
        {
            _karaokeProgress01 = next01;
            Notify(nameof(KaraokeBarWidth));
        }
    }

    private void Notify(string prop) => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(prop));
}
