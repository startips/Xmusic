using System.ComponentModel;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using Windows.UI;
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
    public string SourceBadge => Track.Source.ToUpperInvariant();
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
    public string Author => string.IsNullOrWhiteSpace(Item.Author) ? Item.Source.ToUpperInvariant() : Item.Author;
    public string PlayCount => Item.PlayCount;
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
        DetailText = $"{plays} plays · {Math.Max(1, seconds / 60)} min";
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
