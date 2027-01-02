using System.Text.Json;
using System.Text.Json.Nodes;
using Xmusic.Core.Models;
using Xmusic.Core.Storage;

namespace Xmusic.Core.Playback;

public sealed record PlaybackRecoveryState(
    MusicTrack CurrentTrack,
    IReadOnlyList<MusicTrack> Queue,
    double PositionSec,
    double DurationSec,
    long SavedAtMs
);

/// <summary>
/// AOT-safe local playback session persistence (`@win_playback_recovery_v1`) aligned with
/// macOS `PlaybackRecoveryCodec` and Android `PlaybackManager`.
/// Stores the active track, queue (up to 300 tracks), and playback position so reopening
/// Xmusic restores the exact track and timestamp ready to resume with one click.
/// </summary>
public static class PlaybackRecoveryCodec
{
    public const string StorageKey = "@win_playback_recovery_v1";
    public const int MaxPersistedQueueSize = 300;

    public static PlaybackRecoveryState? CreateState(
        MusicTrack? currentTrack,
        IReadOnlyList<MusicTrack> queue,
        double positionSec,
        double durationSec,
        bool savePosition = true,
        long? savedAtMs = null)
    {
        if (currentTrack is null || string.IsNullOrWhiteSpace(currentTrack.Id) || string.IsNullOrWhiteSpace(currentTrack.Name))
        {
            return null;
        }

        double safeDur = double.IsFinite(durationSec) && durationSec > 0
            ? durationSec
            : (double.IsFinite(currentTrack.DurationSec) && currentTrack.DurationSec > 0 ? currentTrack.DurationSec : 0.0);

        double safePos = savePosition && double.IsFinite(positionSec) && positionSec > 0.5 ? positionSec : 0.0;
        if (safeDur > 5.0 && safePos >= safeDur - 3.0)
        {
            // Near the end of a track: restart from 0 on next launch.
            safePos = 0.0;
        }
        else if (safeDur > 0.0 && safePos > safeDur)
        {
            safePos = Math.Max(0.0, safeDur - 1.0);
        }

        var trimmedQueue = TrimQueueAroundTrack(queue, currentTrack, MaxPersistedQueueSize);
        return new PlaybackRecoveryState(
            CurrentTrack: currentTrack,
            Queue: trimmedQueue,
            PositionSec: Math.Round(safePos, 2),
            DurationSec: Math.Round(safeDur, 2),
            SavedAtMs: savedAtMs ?? DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        );
    }

    public static string Encode(PlaybackRecoveryState state)
    {
        var qArr = new JsonArray();
        foreach (var t in state.Queue)
        {
            qArr.Add((JsonNode)TrackJsonCodec.ToJsonObject(t));
        }

        var root = new JsonObject
        {
            ["version"] = 1,
            ["savedAtMs"] = state.SavedAtMs,
            ["positionSec"] = state.PositionSec,
            ["durationSec"] = state.DurationSec,
            ["currentTrack"] = TrackJsonCodec.ToJsonObject(state.CurrentTrack),
            ["queue"] = qArr,
        };
        return root.ToJsonString();
    }

    public static PlaybackRecoveryState? Decode(string? rawJson)
    {
        if (string.IsNullOrWhiteSpace(rawJson)) return null;
        try
        {
            if (JsonNode.Parse(rawJson) is not JsonObject root) return null;
            if (root["currentTrack"] is not JsonObject trackObj) return null;
            var current = TrackJsonCodec.FromJsonObject(trackObj);
            if (current is null) return null;

            var queue = new List<MusicTrack>();
            var seen = new HashSet<string>(StringComparer.Ordinal);
            if (root["queue"] is JsonArray qArr)
            {
                foreach (var item in qArr)
                {
                    if (item is JsonObject qObj && TrackJsonCodec.FromJsonObject(qObj) is { } parsed && seen.Add(parsed.Id))
                    {
                        queue.Add(parsed);
                    }
                }
            }
            if (!seen.Contains(current.Id))
            {
                queue.Insert(0, current);
            }

            double pos = ReadDouble(root["positionSec"]);
            double dur = ReadDouble(root["durationSec"]);
            if (dur <= 0 && current.DurationSec > 0) dur = current.DurationSec;
            if (pos < 0 || !double.IsFinite(pos)) pos = 0;
            if (dur > 5.0 && pos >= dur - 2.0) pos = 0;

            long savedAt = root["savedAtMs"] is JsonValue sv && sv.TryGetValue<long>(out var ts) ? ts : 0L;
            return new PlaybackRecoveryState(current, queue, pos, dur, savedAt);
        }
        catch (JsonException)
        {
            return null;
        }
    }

    private static List<MusicTrack> TrimQueueAroundTrack(IReadOnlyList<MusicTrack> queue, MusicTrack currentTrack, int maxCount)
    {
        var deduped = new List<MusicTrack>(Math.Min(queue.Count + 1, maxCount));
        var seen = new HashSet<string>(StringComparer.Ordinal);
        int curIdx = -1;
        var all = new List<MusicTrack>(queue.Count + 1);
        foreach (var t in queue)
        {
            if (seen.Add(t.Id))
            {
                if (string.Equals(t.Id, currentTrack.Id, StringComparison.Ordinal)) curIdx = all.Count;
                all.Add(t);
            }
        }
        if (curIdx < 0)
        {
            all.Insert(0, currentTrack);
            curIdx = 0;
        }

        if (all.Count <= maxCount) return all;

        int half = maxCount / 2;
        int start = Math.Clamp(curIdx - half, 0, Math.Max(0, all.Count - maxCount));
        for (int i = start; i < start + maxCount && i < all.Count; i++)
        {
            deduped.Add(all[i]);
        }
        return deduped;
    }

    private static double ReadDouble(JsonNode? node)
    {
        if (node is JsonValue v)
        {
            if (v.TryGetValue<double>(out var d)) return double.IsFinite(d) ? d : 0;
            if (v.TryGetValue<long>(out var l)) return l;
        }
        return 0;
    }
}
