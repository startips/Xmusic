using Xmusic.Core.Models;

namespace Xmusic.Core.Playback;

/// <summary>Owns the UI selection from the first click through resolution and playback.
/// Callbacks carry its token all the way back to the UI dispatcher, even for repeats.</summary>
public sealed class PlaybackSession : IDisposable
{
    private CancellationTokenSource? _selection;
    private bool _started;
    public MusicTrack? Track { get; private set; }

    public CancellationToken Select(MusicTrack track)
    {
        Cancel();
        Track = track;
        _selection = new CancellationTokenSource();
        return _selection.Token;
    }

    public bool IsCurrent(CancellationToken request) => _selection?.Token == request && !request.IsCancellationRequested;

    public bool TryStart(CancellationToken request)
    {
        if (!IsCurrent(request) || _started) return false;
        _started = true;
        return true;
    }

    public bool TryEnd(CancellationToken request)
    {
        if (!IsCurrent(request) || !_started) return false;
        _started = false;
        return true;
    }

    private void Cancel()
    {
        var old = _selection;
        _selection = null;
        _started = false;
        old?.Cancel();
    }

    public void Dispose() => Cancel();
}
