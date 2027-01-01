using Windows.Media;
using Windows.Media.Playback;
using Windows.Storage.Streams;
using Xmusic.Core.Models;

namespace Xmusic.App.Playback;

/// <summary>
/// Integrates with Windows System Media Transport Controls (SMTC) for hardware media keys,
/// volume flyout metadata/artwork, and lock-screen playback controls without requiring MSIX packaging.
/// </summary>
public sealed class SmtcController : IDisposable
{
    private readonly MediaPlayer _hostPlayer;
    private readonly SystemMediaTransportControls _smtc;

    public event Action? PlayRequested;
    public event Action? PauseRequested;
    public event Action? NextRequested;
    public event Action? PreviousRequested;

    public SmtcController()
    {
        _hostPlayer = new MediaPlayer();
        _hostPlayer.CommandManager.IsEnabled = false;
        _smtc = _hostPlayer.SystemMediaTransportControls;
        _smtc.IsEnabled = true;
        _smtc.IsPlayEnabled = true;
        _smtc.IsPauseEnabled = true;
        _smtc.IsNextEnabled = true;
        _smtc.IsPreviousEnabled = true;
        _smtc.ButtonPressed += OnButtonPressed;
    }

    public void UpdatePlaybackState(bool isPlaying)
    {
        _smtc.PlaybackStatus = isPlaying ? MediaPlaybackStatus.Playing : MediaPlaybackStatus.Paused;
    }

    public void UpdateMetadata(MusicTrack track)
    {
        var updater = _smtc.DisplayUpdater;
        updater.Type = MediaPlaybackType.Music;
        updater.MusicProperties.Title = track.Name;
        updater.MusicProperties.Artist = track.Singer;
        updater.MusicProperties.AlbumTitle = track.AlbumName;

        if (!string.IsNullOrWhiteSpace(track.Img) && Uri.TryCreate(track.Img, UriKind.Absolute, out var artUri))
        {
            updater.Thumbnail = RandomAccessStreamReference.CreateFromUri(artUri);
        }
        else
        {
            updater.Thumbnail = null;
        }
        updater.Update();
    }

    public void UpdateTimeline(double positionSec, double durationSec)
    {
        if (durationSec <= 0) return;
        var timeline = new SystemMediaTransportControlsTimelineProperties
        {
            StartTime = TimeSpan.Zero,
            MinSeekTime = TimeSpan.Zero,
            Position = TimeSpan.FromSeconds(Math.Clamp(positionSec, 0, durationSec)),
            EndTime = TimeSpan.FromSeconds(durationSec),
            MaxSeekTime = TimeSpan.FromSeconds(durationSec),
        };
        _smtc.UpdateTimelineProperties(timeline);
    }

    private void OnButtonPressed(SystemMediaTransportControls sender, SystemMediaTransportControlsButtonPressedEventArgs args)
    {
        switch (args.Button)
        {
            case SystemMediaTransportControlsButton.Play:
                PlayRequested?.Invoke();
                break;
            case SystemMediaTransportControlsButton.Pause:
                PauseRequested?.Invoke();
                break;
            case SystemMediaTransportControlsButton.Next:
                NextRequested?.Invoke();
                break;
            case SystemMediaTransportControlsButton.Previous:
                PreviousRequested?.Invoke();
                break;
        }
    }

    public void Dispose()
    {
        _smtc.ButtonPressed -= OnButtonPressed;
        _smtc.IsEnabled = false;
        _hostPlayer.Dispose();
    }
}
