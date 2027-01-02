using System.ComponentModel;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.UI;
using Xmusic.App.Localization;
using Xmusic.Core.Lyric;
using Xmusic.Core.Models;

namespace Xmusic.App.Models;

public sealed class TrackRowVm
{
    public int Index { get; }
    public string IndexText => Index.ToString();
    public MusicTrack Track { get; }
    public string Name => Track.Name;
    public string Singer => Track.Singer;
    public string AlbumName => Track.AlbumName;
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

    public TrackRowVm(int index, MusicTrack track)
    {
        Index = index;
        Track = track;
        if (!string.IsNullOrWhiteSpace(track.Img) && Uri.TryCreate(track.Img, UriKind.Absolute, out var uri))
        {
            CoverImage = new BitmapImage(uri) { DecodePixelWidth = 64 };
        }
    }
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
            CoverImage = new BitmapImage(uri) { DecodePixelWidth = 220 };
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

public sealed class ArtistStatRowVm
{
    public string RankText { get; }
    public string Singer { get; }
    public string DetailText { get; }
    public ArtistStatRowVm(int rank, string singer, int plays, long seconds)
    {
        RankText = rank.ToString();
        Singer = singer;
        long mins = Math.Max(1, seconds / 60);
        DetailText = AppStrings.T($"{plays} plays · {mins} min", $"{plays} 次播放 · {mins} 分钟");
    }
}

public sealed class CustomSourceRowVm
{
    public string Id { get; }
    public string Name { get; }
    public string StatusText { get; }
    public CustomSourceRowVm(string id, string name, bool isActive, bool cooledDown, bool loadFailed)
    {
        Id = id;
        Name = name;
        StatusText = isActive
            ? (loadFailed
                ? AppStrings.T("Active (Update failed, keeping previous)", "当前主源（更新失败，沿用旧版）")
                : (cooledDown ? AppStrings.T("Active (Cooldown)", "当前主源（冷却中）") : AppStrings.T("Active", "当前主源")))
            : (loadFailed
                ? AppStrings.T("Load failed", "加载失败")
                : (cooledDown ? AppStrings.T("Backup (Cooldown)", "备用（冷却中）") : AppStrings.T("Backup", "备用")));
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
            CoverImage = new BitmapImage(uri) { DecodePixelWidth = 64 };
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

public sealed class LyricLineVm : INotifyPropertyChanged
{
    private static readonly SolidColorBrush ActiveBrush = new(Color.FromArgb(255, 255, 255, 255));
    private static readonly SolidColorBrush InactiveBrush = new(Color.FromArgb(110, 255, 255, 255));
    private static readonly SolidColorBrush SubActiveBrush = new(Color.FromArgb(190, 255, 255, 255));
    private static readonly SolidColorBrush SubInactiveBrush = new(Color.FromArgb(80, 255, 255, 255));

    private bool _isActive;

    public ParsedLyricLine Line { get; }
    public string Text => Line.Text;
    public string Translation => Line.Translation ?? string.Empty;
    public Visibility TranslationVisibility => string.IsNullOrWhiteSpace(Line.Translation) ? Visibility.Collapsed : Visibility.Visible;

    public bool IsActive
    {
        get => _isActive;
        set
        {
            if (_isActive == value) return;
            _isActive = value;
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(IsActive)));
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(MainFontSize)));
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(MainForeground)));
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(SubForeground)));
        }
    }

    public double MainFontSize => _isActive ? 26 : 19;
    public Brush MainForeground => _isActive ? ActiveBrush : InactiveBrush;
    public Brush SubForeground => _isActive ? SubActiveBrush : SubInactiveBrush;

    public event PropertyChangedEventHandler? PropertyChanged;

    public LyricLineVm(ParsedLyricLine line) => Line = line;
}
