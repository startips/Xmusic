using Xmusic.Core.Models;

namespace Xmusic.Core.Playback;

/// <summary>
/// Deterministic queue and smart-shuffle planner matching macOS PlaybackQueuePlanner
/// and Android PlaybackManager.
/// </summary>
public sealed class PlaybackQueuePlanner
{
    private readonly Random _rng;
    private List<string> _queueSignature = [];
    private List<string> _shuffleOrder = [];
    private List<string> _nextRoundOrder = [];

    public PlaybackQueuePlanner(int? seed = null)
    {
        _rng = seed is { } s ? new Random(s) : new Random();
    }

    public static PlayMode CyclePlayMode(PlayMode mode) => mode switch
    {
        PlayMode.ListLoop => PlayMode.Random,
        PlayMode.Random => PlayMode.ListOrder,
        PlayMode.ListOrder => PlayMode.SingleLoop,
        PlayMode.SingleLoop => PlayMode.ListLoop,
        _ => PlayMode.ListLoop,
    };

    public void SyncQueue(IReadOnlyList<MusicTrack> queue, string? anchorTrackId = null)
    {
        var ids = queue.Select(t => t.Id).ToList();
        if (_shuffleOrder.Count > 0 && ids.SequenceEqual(_queueSignature))
        {
            return;
        }
        RebuildShuffleOrder(ids, anchorTrackId);
    }

    public void InsertUpNext(string trackId, string? currentTrackId, IReadOnlyList<MusicTrack> queue)
    {
        var ids = queue.Select(t => t.Id).ToList();
        if (_shuffleOrder.Count == 0)
        {
            RebuildShuffleOrder(ids, currentTrackId);
        }
        else
        {
            _queueSignature = ids;
            var idSet = new HashSet<string>(ids, StringComparer.Ordinal);
            _shuffleOrder.RemoveAll(id => !idSet.Contains(id));
            var existing = new HashSet<string>(_shuffleOrder, StringComparer.Ordinal);
            foreach (var id in ids)
            {
                if (id != trackId && existing.Add(id))
                {
                    _shuffleOrder.Add(id);
                }
            }
            _nextRoundOrder.Clear();
        }

        if (trackId == currentTrackId) return;
        _shuffleOrder.RemoveAll(id => id == trackId);

        int curPos = currentTrackId is not null ? _shuffleOrder.IndexOf(currentTrackId) : -1;
        if (curPos >= 0)
        {
            _shuffleOrder.Insert(Math.Min(curPos + 1, _shuffleOrder.Count), trackId);
        }
        else
        {
            _shuffleOrder.Insert(0, trackId);
        }
    }

    public MusicTrack? PeekNextTrack(IReadOnlyList<MusicTrack> queue, string? currentTrackId, PlayMode mode, bool fromTrackEnd) =>
        ResolveNext(queue, currentTrackId, mode, fromTrackEnd, commitRound: false);

    public MusicTrack? AdvanceNextTrack(IReadOnlyList<MusicTrack> queue, string? currentTrackId, PlayMode mode, bool fromTrackEnd) =>
        ResolveNext(queue, currentTrackId, mode, fromTrackEnd, commitRound: true);

    public MusicTrack? PreviousTrack(IReadOnlyList<MusicTrack> queue, string? currentTrackId, PlayMode mode)
    {
        if (queue.Count == 0) return null;
        if (string.IsNullOrEmpty(currentTrackId)) return queue[0];

        if (mode == PlayMode.Random)
        {
            EnsureShuffleDeck(queue, currentTrackId);
            var byId = BuildLookup(queue);
            int pos = _shuffleOrder.IndexOf(currentTrackId);
            if (pos >= 0 && _shuffleOrder.Count > 0)
            {
                int prevPos = (pos - 1 + _shuffleOrder.Count) % _shuffleOrder.Count;
                return byId.GetValueOrDefault(_shuffleOrder[prevPos]) ?? queue[0];
            }
            return queue[0];
        }

        int curIdx = IndexOfTrack(queue, currentTrackId);
        if (curIdx < 0) return queue[0];
        return queue[(curIdx - 1 + queue.Count) % queue.Count];
    }

    private MusicTrack? ResolveNext(IReadOnlyList<MusicTrack> queue, string? currentTrackId, PlayMode mode, bool fromTrackEnd, bool commitRound)
    {
        if (queue.Count == 0) return null;
        int curIdx = currentTrackId is not null ? IndexOfTrack(queue, currentTrackId) : -1;
        if (curIdx < 0 || currentTrackId is null) return queue[0];

        if (mode == PlayMode.SingleLoop && fromTrackEnd)
        {
            return queue[curIdx];
        }

        if (mode == PlayMode.ListOrder)
        {
            if (curIdx + 1 < queue.Count) return queue[curIdx + 1];
            return fromTrackEnd ? null : queue[0];
        }

        if (mode == PlayMode.Random)
        {
            EnsureShuffleDeck(queue, currentTrackId);
            var byId = BuildLookup(queue);
            int pos = _shuffleOrder.IndexOf(currentTrackId);
            if (pos >= 0 && pos + 1 < _shuffleOrder.Count)
            {
                return byId.GetValueOrDefault(_shuffleOrder[pos + 1]);
            }

            if (_nextRoundOrder.Count == 0)
            {
                _nextRoundOrder = CreateShuffledIds(_queueSignature, avoidFirstId: currentTrackId);
            }
            string? nextId = _nextRoundOrder.Count > 0 ? _nextRoundOrder[0] : null;
            if (commitRound && _nextRoundOrder.Count > 0)
            {
                _shuffleOrder = new List<string>(_nextRoundOrder);
                _nextRoundOrder.Clear();
            }
            return nextId is not null ? byId.GetValueOrDefault(nextId) ?? queue[0] : queue[0];
        }

        // ListLoop (or manual next in SingleLoop)
        return queue[(curIdx + 1) % queue.Count];
    }

    private void EnsureShuffleDeck(IReadOnlyList<MusicTrack> queue, string? anchorTrackId)
    {
        var ids = queue.Select(t => t.Id).ToList();
        if (_shuffleOrder.Count == 0 || !ids.SequenceEqual(_queueSignature))
        {
            RebuildShuffleOrder(ids, anchorTrackId);
        }
    }

    private void RebuildShuffleOrder(List<string> ids, string? anchorTrackId)
    {
        _queueSignature = ids;
        _nextRoundOrder.Clear();
        if (ids.Count == 0)
        {
            _shuffleOrder = [];
            return;
        }
        var rest = ids.Where(id => id != anchorTrackId).ToList();
        ShuffleInPlace(rest);
        if (anchorTrackId is not null && ids.Contains(anchorTrackId))
        {
            rest.Insert(0, anchorTrackId);
        }
        _shuffleOrder = rest;
    }

    private List<string> CreateShuffledIds(List<string> ids, string? avoidFirstId)
    {
        var list = new List<string>(ids);
        ShuffleInPlace(list);
        if (list.Count > 1 && avoidFirstId is not null && list[0] == avoidFirstId)
        {
            int swapIdx = _rng.Next(1, list.Count);
            (list[0], list[swapIdx]) = (list[swapIdx], list[0]);
        }
        return list;
    }

    private void ShuffleInPlace(List<string> list)
    {
        for (int i = list.Count - 1; i > 0; i--)
        {
            int j = _rng.Next(i + 1);
            (list[i], list[j]) = (list[j], list[i]);
        }
    }

    private static int IndexOfTrack(IReadOnlyList<MusicTrack> queue, string id)
    {
        for (int i = 0; i < queue.Count; i++)
        {
            if (queue[i].Id == id) return i;
        }
        return -1;
    }

    private static Dictionary<string, MusicTrack> BuildLookup(IReadOnlyList<MusicTrack> queue)
    {
        var dict = new Dictionary<string, MusicTrack>(queue.Count, StringComparer.Ordinal);
        foreach (var t in queue) dict.TryAdd(t.Id, t);
        return dict;
    }
}
