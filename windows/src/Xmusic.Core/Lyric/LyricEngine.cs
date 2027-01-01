using System.Text.RegularExpressions;
using Xmusic.Core.Models;

namespace Xmusic.Core.Lyric;

public sealed record LyricWordSpan(int StartOffsetMs, int DurationMs, string Text)
{
    public int SafeStartOffsetMs => Math.Max(0, StartOffsetMs);
    public int SafeDurationMs => Math.Max(1, DurationMs);
}

public sealed record ParsedLyricLine(
    int Id,
    int TimeMs,
    int EndTimeMs,
    string Text,
    string? Translation = null,
    string? Roma = null,
    IReadOnlyList<LyricWordSpan>? Words = null
)
{
    public IReadOnlyList<LyricWordSpan> SafeWords => Words ?? Array.Empty<LyricWordSpan>();
}

public sealed record ParsedLyrics(
    IReadOnlyList<ParsedLyricLine> Lines,
    int OffsetMs = 0,
    bool HasWordTiming = false
)
{
    public static ParsedLyrics Empty { get; } = new(Array.Empty<ParsedLyricLine>(), 0, false);
}

/// <summary>
/// Pure .NET LRC / word-by-word lxlyric / bilingual translation &amp; romanization parser
/// aligned 1:1 with Android LyricPlayer.kt and macOS LyricEngine.swift.
/// </summary>
public static partial class LyricEngine
{
    [GeneratedRegex(@"^(?:\[[\d:.]+\])+")]
    private static partial Regex TimeFieldRegex();

    [GeneratedRegex(@"\d{1,3}(?::\d{1,3}){0,2}(?:\.\d{1,3})?")]
    private static partial Regex SingleTimeRegex();

    [GeneratedRegex(@"\[(ti|ar|al|offset|by):([^\]]*)\]")]
    private static partial Regex TagRegex();

    [GeneratedRegex(@"<(\d+),(\d+)>")]
    private static partial Regex WordTokenRegex();

    public static ParsedLyrics Parse(LyricInfo info)
    {
        string baseRaw = !string.IsNullOrWhiteSpace(info.Lyric)
            ? info.Lyric
            : StripWordTags(info.Lxlyric);
        string trimmedBase = baseRaw.Trim();
        if (trimmedBase.Length == 0) return ParsedLyrics.Empty;

        int offsetMs = ExtractOffsetMs(trimmedBase);
        var mainEntries = ParseTimedLinesWithInlineTranslation(trimmedBase);
        if (mainEntries.Count == 0) return ParsedLyrics.Empty;

        var transMap = ParseTimedLines(info.Tlyric);
        var romaMap = ParseTimedLines(info.Rlyric);
        var wordMap = ParseWordTimedLines(info.Lxlyric);

        var result = new List<ParsedLyricLine>(mainEntries.Count);
        bool anyWords = false;

        for (int i = 0; i < mainEntries.Count; i++)
        {
            var (timeMs, text, inlineTrans) = mainEntries[i];
            var words = NearestValue(wordMap, timeMs, toleranceMs: 80);
            if (words is { Count: > 0 }) anyWords = true;

            int nextStartMs;
            if (i + 1 < mainEntries.Count)
            {
                nextStartMs = Math.Max(timeMs + 200, mainEntries[i + 1].TimeMs);
            }
            else if (words is { Count: > 0 })
            {
                var lastWord = words[^1];
                nextStartMs = timeMs + Math.Max(1000, lastWord.SafeStartOffsetMs + lastWord.SafeDurationMs);
            }
            else
            {
                nextStartMs = timeMs + 5000;
            }

            string? translation = NearestValue(transMap, timeMs, toleranceMs: 80) ?? inlineTrans;
            string? roma = NearestValue(romaMap, timeMs, toleranceMs: 80);

            result.Add(new ParsedLyricLine(
                Id: i,
                TimeMs: timeMs,
                EndTimeMs: nextStartMs,
                Text: text,
                Translation: (!string.IsNullOrEmpty(translation) && translation != text) ? translation : null,
                Roma: (!string.IsNullOrEmpty(roma) && roma != text) ? roma : null,
                Words: words ?? Array.Empty<LyricWordSpan>()
            ));
        }

        return new ParsedLyrics(result, offsetMs, anyWords);
    }

    public static ParsedLyrics Parse(string lrcText) => Parse(new LyricInfo(Lyric: lrcText));

    public static int ActiveLineIndex(ParsedLyrics lyrics, int positionMs)
    {
        if (lyrics.Lines.Count == 0) return -1;
        int adjusted = positionMs + lyrics.OffsetMs;
        if (adjusted < lyrics.Lines[0].TimeMs) return -1;

        int lo = 0;
        int hi = lyrics.Lines.Count - 1;
        while (lo <= hi)
        {
            int mid = (lo + hi) / 2;
            if (lyrics.Lines[mid].TimeMs <= adjusted) lo = mid + 1;
            else hi = mid - 1;
        }
        return Math.Max(0, hi);
    }

    public static double WordProgress(LyricWordSpan word, int lineStartMs, int offsetMs, int positionMs)
    {
        int adjusted = positionMs + offsetMs;
        int absStart = lineStartMs + word.SafeStartOffsetMs;
        if (adjusted <= absStart) return 0.0;
        int absEnd = absStart + word.SafeDurationMs;
        if (adjusted >= absEnd) return 1.0;
        return (double)(adjusted - absStart) / (absEnd - absStart);
    }

    public static double LineProgress(ParsedLyricLine line, int offsetMs, int positionMs)
    {
        int adjusted = positionMs + offsetMs;
        if (adjusted <= line.TimeMs) return 0.0;
        int span = Math.Max(1, line.EndTimeMs - line.TimeMs);
        if (adjusted >= line.EndTimeMs) return 1.0;
        return (double)(adjusted - line.TimeMs) / span;
    }

    public static int? ParseTimeLabelMs(string rawLabel)
    {
        var parts = rawLabel.Split(':');
        string hoursStr, minutesStr, secondsPart;
        switch (parts.Length)
        {
            case 3:
                hoursStr = parts[0]; minutesStr = parts[1]; secondsPart = parts[2];
                break;
            case 2:
                hoursStr = "0"; minutesStr = parts[0]; secondsPart = parts[1];
                break;
            case 1:
                hoursStr = "0"; minutesStr = "0"; secondsPart = parts[0];
                break;
            default:
                return null;
        }

        int ms = 0;
        int dot = secondsPart.IndexOf('.');
        if (dot >= 0)
        {
            string frac = secondsPart[(dot + 1)..];
            secondsPart = secondsPart[..dot];
            if (frac.Length > 0)
            {
                string clipped = frac.Length > 3 ? frac[..3] : frac;
                if (!int.TryParse(clipped, out int rawNum)) return null;
                ms = clipped.Length switch
                {
                    1 => rawNum * 100,
                    2 => rawNum * 10,
                    _ => rawNum,
                };
            }
        }

        if (!int.TryParse(hoursStr, out int hours)
            || !int.TryParse(minutesStr, out int minutes)
            || !int.TryParse(secondsPart, out int seconds))
        {
            return null;
        }
        return hours * 3_600_000 + minutes * 60_000 + seconds * 1_000 + ms;
    }

    private static int ExtractOffsetMs(string text)
    {
        foreach (Match m in TagRegex().Matches(text))
        {
            if (m.Groups[1].Value == "offset" && int.TryParse(m.Groups[2].Value.Trim(), out int val))
            {
                return val;
            }
        }
        return 0;
    }

    private static List<(int TimeMs, string Text, string? InlineTranslation)> ParseTimedLinesWithInlineTranslation(string raw)
    {
        var byTime = new Dictionary<int, (string Text, string? Trans)>();
        foreach (var rawLine in raw.Split('\n'))
        {
            string line = rawLine.Trim();
            if (line.Length == 0) continue;
            var fieldMatch = TimeFieldRegex().Match(line);
            if (!fieldMatch.Success) continue;

            string text = line[fieldMatch.Length..].Trim();
            if (text.Length == 0) continue;

            foreach (Match tm in SingleTimeRegex().Matches(fieldMatch.Value))
            {
                int? ms = ParseTimeLabelMs(tm.Value);
                if (ms is null) continue;
                if (byTime.TryGetValue(ms.Value, out var existing))
                {
                    if (existing.Text != text && existing.Trans is null)
                    {
                        byTime[ms.Value] = (existing.Text, text);
                    }
                }
                else
                {
                    byTime[ms.Value] = (text, null);
                }
            }
        }

        return byTime
            .OrderBy(kv => kv.Key)
            .Select(kv => (kv.Key, kv.Value.Text, kv.Value.Trans))
            .ToList();
    }

    private static Dictionary<int, string> ParseTimedLines(string raw)
    {
        var map = new Dictionary<int, string>();
        if (string.IsNullOrWhiteSpace(raw)) return map;
        foreach (var rawLine in raw.Split('\n'))
        {
            string line = rawLine.Trim();
            if (line.Length == 0) continue;
            var fieldMatch = TimeFieldRegex().Match(line);
            if (!fieldMatch.Success) continue;

            string text = line[fieldMatch.Length..].Trim();
            if (text.Length == 0) continue;

            foreach (Match tm in SingleTimeRegex().Matches(fieldMatch.Value))
            {
                int? ms = ParseTimeLabelMs(tm.Value);
                if (ms is not null) map[ms.Value] = text;
            }
        }
        return map;
    }

    private static Dictionary<int, IReadOnlyList<LyricWordSpan>> ParseWordTimedLines(string raw)
    {
        var map = new Dictionary<int, IReadOnlyList<LyricWordSpan>>();
        if (string.IsNullOrWhiteSpace(raw)) return map;
        foreach (var rawLine in raw.Split('\n'))
        {
            string line = rawLine.Trim();
            if (line.Length == 0) continue;
            var fieldMatch = TimeFieldRegex().Match(line);
            if (!fieldMatch.Success) continue;

            string body = line[fieldMatch.Length..];
            var tokenMatches = WordTokenRegex().Matches(body);
            if (tokenMatches.Count == 0) continue;

            var spans = new List<LyricWordSpan>(tokenMatches.Count);
            for (int i = 0; i < tokenMatches.Count; i++)
            {
                var cur = tokenMatches[i];
                int textStart = cur.Index + cur.Length;
                int textEnd = (i + 1 < tokenMatches.Count) ? tokenMatches[i + 1].Index : body.Length;
                string wordText = body[textStart..textEnd];
                if (wordText.Length == 0) continue;
                int offset = int.TryParse(cur.Groups[1].Value, out int o) ? o : 0;
                int dur = int.TryParse(cur.Groups[2].Value, out int d) ? d : 1;
                spans.Add(new LyricWordSpan(offset, dur, wordText));
            }
            if (spans.Count == 0) continue;

            foreach (Match tm in SingleTimeRegex().Matches(fieldMatch.Value))
            {
                int? ms = ParseTimeLabelMs(tm.Value);
                if (ms is not null) map[ms.Value] = spans;
            }
        }
        return map;
    }

    private static string StripWordTags(string raw) =>
        string.IsNullOrWhiteSpace(raw) ? string.Empty : WordTokenRegex().Replace(raw, string.Empty);

    private static T? NearestValue<T>(Dictionary<int, T> map, int targetMs, int toleranceMs)
    {
        if (map.Count == 0) return default;
        if (map.TryGetValue(targetMs, out var exact)) return exact;
        int bestDelta = toleranceMs + 1;
        T? bestVal = default;
        foreach (var kv in map)
        {
            int delta = Math.Abs(kv.Key - targetMs);
            if (delta < bestDelta)
            {
                bestDelta = delta;
                bestVal = kv.Value;
            }
        }
        return bestDelta <= toleranceMs ? bestVal : default;
    }
}
