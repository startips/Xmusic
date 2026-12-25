import Foundation

/// A single word or syllable span inside a word-by-word lyric line (`lxlyric` `<offsetMs,durationMs>text`).
public struct LyricWordSpan: Equatable, Hashable, Sendable {
    /// Milliseconds relative to the owning line's `timeMs`.
    public let startOffsetMs: Int
    public let durationMs: Int
    public let text: String

    public init(startOffsetMs: Int, durationMs: Int, text: String) {
        self.startOffsetMs = max(0, startOffsetMs)
        self.durationMs = max(1, durationMs)
        self.text = text
    }
}

/// A parsed timed lyric line combining main text, optional translation (`tlyric`),
/// optional romanization (`rlyric`), and optional word-by-word timing (`lxlyric`).
public struct ParsedLyricLine: Identifiable, Equatable, Hashable, Sendable {
    public let id: Int
    public let timeMs: Int
    public let endTimeMs: Int
    public let text: String
    public let translation: String?
    public let roma: String?
    public let words: [LyricWordSpan]

    public init(
        id: Int,
        timeMs: Int,
        endTimeMs: Int,
        text: String,
        translation: String? = nil,
        roma: String? = nil,
        words: [LyricWordSpan] = []
    ) {
        self.id = id
        self.timeMs = timeMs
        self.endTimeMs = endTimeMs
        self.text = text
        self.translation = translation
        self.roma = roma
        self.words = words
    }
}

public struct ParsedLyrics: Equatable, Sendable {
    public let lines: [ParsedLyricLine]
    public let offsetMs: Int
    public let hasWordTiming: Bool

    public static let empty = ParsedLyrics(lines: [], offsetMs: 0, hasWordTiming: false)

    public init(lines: [ParsedLyricLine], offsetMs: Int = 0, hasWordTiming: Bool = false) {
        self.lines = lines
        self.offsetMs = offsetMs
        self.hasWordTiming = hasWordTiming
    }
}

/// Pure Swift lyric parser & real-time progress engine matching Android `LyricPlayer.kt`
/// and extending it with word-by-word `lxlyric` (`[mm:ss.xxx]<offset,dur>word`) timing for Apple Music-grade rendering.
public enum LyricEngine {
    private static let timeFieldRegex = try! NSRegularExpression(pattern: #"^(?:\[[\d:.]+\])+"#)
    private static let singleTimeRegex = try! NSRegularExpression(pattern: #"\d{1,3}(?::\d{1,3}){0,2}(?:\.\d{1,3})?"#)
    private static let tagRegex = try! NSRegularExpression(pattern: #"\[(ti|ar|al|offset|by):([^\]]*)\]"#)
    private static let wordTokenRegex = try! NSRegularExpression(pattern: #"<(\d+),(\d+)>"#)

    public static func parse(_ info: LyricInfo) -> ParsedLyrics {
        let baseRaw = !info.lyric.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? info.lyric
            : stripWordTags(info.lxlyric)
        let trimmedBase = baseRaw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedBase.isEmpty else { return .empty }

        let offsetMs = extractOffsetMs(from: trimmedBase)
        let mainEntries = parseTimedLinesWithInlineTranslation(trimmedBase)
        guard !mainEntries.isEmpty else { return .empty }

        let transEntries = parseTimedLines(info.tlyric)
        let romaEntries = parseTimedLines(info.rlyric)
        let wordEntries = parseWordTimedLines(info.lxlyric)

        var transMap: [Int: String] = [:]
        for (t, text) in transEntries { transMap[t] = text }
        var romaMap: [Int: String] = [:]
        for (t, text) in romaEntries { romaMap[t] = text }
        var wordMap: [Int: [LyricWordSpan]] = [:]
        for (t, spans) in wordEntries { wordMap[t] = spans }

        var result: [ParsedLyricLine] = []
        result.reserveCapacity(mainEntries.count)
        var anyWords = false

        for i in 0..<mainEntries.count {
            let (timeMs, text, inlineTrans) = mainEntries[i]
            let words = nearestValue(in: wordMap, for: timeMs, toleranceMs: 80) ?? []
            if !words.isEmpty { anyWords = true }

            let nextStartMs: Int
            if i + 1 < mainEntries.count {
                nextStartMs = max(timeMs + 200, mainEntries[i + 1].0)
            } else if let lastWord = words.last {
                nextStartMs = timeMs + max(1000, lastWord.startOffsetMs + lastWord.durationMs)
            } else {
                nextStartMs = timeMs + 5000
            }

            let translation = nearestValue(in: transMap, for: timeMs, toleranceMs: 80) ?? inlineTrans
            let roma = nearestValue(in: romaMap, for: timeMs, toleranceMs: 80)

            result.append(
                ParsedLyricLine(
                    id: i,
                    timeMs: timeMs,
                    endTimeMs: nextStartMs,
                    text: text,
                    translation: (translation?.isEmpty == false && translation != text) ? translation : nil,
                    roma: (roma?.isEmpty == false && roma != text) ? roma : nil,
                    words: words
                )
            )
        }

        return ParsedLyrics(lines: result, offsetMs: offsetMs, hasWordTiming: anyWords)
    }

    public static func parse(lrcText: String) -> ParsedLyrics {
        parse(LyricInfo(lyric: lrcText))
    }

    /// Binary-searches the active lyric line index for `positionMs` (adding `lyrics.offsetMs`).
    /// Returns `-1` if `lyrics.lines` is empty or playback is before the first line.
    public static func activeLineIndex(in lyrics: ParsedLyrics, positionMs: Int) -> Int {
        guard !lyrics.lines.isEmpty else { return -1 }
        let adjusted = positionMs + lyrics.offsetMs
        if adjusted < lyrics.lines[0].timeMs {
            return -1
        }
        var lo = 0
        var hi = lyrics.lines.count - 1
        while lo <= hi {
            let mid = (lo + hi) / 2
            if lyrics.lines[mid].timeMs <= adjusted {
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return max(0, hi)
    }

    /// Returns clamped `[0.0, 1.0]` sweep progress for a word span at `positionMs`.
    public static func wordProgress(
        for word: LyricWordSpan,
        lineStartMs: Int,
        offsetMs: Int = 0,
        positionMs: Int
    ) -> Double {
        let adjusted = positionMs + offsetMs
        let absStart = lineStartMs + word.startOffsetMs
        if adjusted <= absStart { return 0.0 }
        let absEnd = absStart + max(1, word.durationMs)
        if adjusted >= absEnd { return 1.0 }
        return Double(adjusted - absStart) / Double(absEnd - absStart)
    }

    /// Returns clamped `[0.0, 1.0]` sweep progress across an entire line when word-level spans are absent.
    public static func lineProgress(for line: ParsedLyricLine, offsetMs: Int = 0, positionMs: Int) -> Double {
        let adjusted = positionMs + offsetMs
        if adjusted <= line.timeMs { return 0.0 }
        let span = max(1, line.endTimeMs - line.timeMs)
        if adjusted >= line.endTimeMs { return 1.0 }
        return Double(adjusted - line.timeMs) / Double(span)
    }

    // MARK: - Internal Parsing Helpers

    public static func parseTimeLabelMs(_ rawLabel: String) -> Int? {
        let parts = rawLabel.split(separator: ":", omittingEmptySubsequences: false).map(String.init)
        let hoursStr: String
        let minutesStr: String
        var secondsPart: String
        switch parts.count {
        case 3:
            hoursStr = parts[0]
            minutesStr = parts[1]
            secondsPart = parts[2]
        case 2:
            hoursStr = "0"
            minutesStr = parts[0]
            secondsPart = parts[1]
        case 1:
            hoursStr = "0"
            minutesStr = "0"
            secondsPart = parts[0]
        default:
            return nil
        }

        var ms = 0
        if let dotIdx = secondsPart.firstIndex(of: ".") {
            let frac = String(secondsPart[secondsPart.index(after: dotIdx)...])
            secondsPart = String(secondsPart[..<dotIdx])
            if !frac.isEmpty {
                let clipped = String(frac.prefix(3))
                guard let rawNum = Int(clipped) else { return nil }
                switch clipped.count {
                case 1: ms = rawNum * 100
                case 2: ms = rawNum * 10
                default: ms = rawNum
                }
            }
        }

        guard let hours = Int(hoursStr),
              let minutes = Int(minutesStr),
              let seconds = Int(secondsPart) else {
            return nil
        }
        return hours * 3_600_000 + minutes * 60_000 + seconds * 1_000 + ms
    }

    private static func extractOffsetMs(from text: String) -> Int {
        let ns = text as NSString
        let matches = tagRegex.matches(in: text, range: NSRange(location: 0, length: ns.length))
        for m in matches {
            let key = ns.substring(with: m.range(at: 1))
            if key == "offset" {
                let val = ns.substring(with: m.range(at: 2)).trimmingCharacters(in: .whitespacesAndNewlines)
                return Int(val) ?? 0
            }
        }
        return 0
    }

    private static func parseTimedLinesWithInlineTranslation(_ raw: String) -> [(Int, String, String?)] {
        guard !raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return [] }
        var byTime: [Int: (text: String, translation: String?)] = [:]
        let lines = raw.components(separatedBy: CharacterSet.newlines)

        for rawLine in lines {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !line.isEmpty else { continue }
            let ns = line as NSString
            guard let fieldMatch = timeFieldRegex.firstMatch(in: line, range: NSRange(location: 0, length: ns.length)) else {
                continue
            }
            let timeField = ns.substring(with: fieldMatch.range)
            let text = ns.substring(from: fieldMatch.range.location + fieldMatch.range.length)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            guard !text.isEmpty else { continue }

            let fieldNS = timeField as NSString
            let timeMatches = singleTimeRegex.matches(in: timeField, range: NSRange(location: 0, length: fieldNS.length))
            for tm in timeMatches {
                let label = fieldNS.substring(with: tm.range)
                guard let ms = parseTimeLabelMs(label) else { continue }
                if let existing = byTime[ms] {
                    if existing.text != text, existing.translation == nil {
                        byTime[ms] = (existing.text, text)
                    }
                } else {
                    byTime[ms] = (text, nil)
                }
            }
        }

        return byTime.sorted { $0.key < $1.key }.map { ($0.key, $0.value.text, $0.value.translation) }
    }

    private static func parseTimedLines(_ raw: String) -> [(Int, String)] {
        parseTimedLinesWithInlineTranslation(raw).map { ($0.0, $0.1) }
    }

    private static func parseWordTimedLines(_ lxlyric: String) -> [(Int, [LyricWordSpan])] {
        guard !lxlyric.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return [] }
        var byTime: [Int: [LyricWordSpan]] = [:]
        let lines = lxlyric.components(separatedBy: CharacterSet.newlines)

        for rawLine in lines {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !line.isEmpty else { continue }
            let ns = line as NSString
            guard let fieldMatch = timeFieldRegex.firstMatch(in: line, range: NSRange(location: 0, length: ns.length)) else {
                continue
            }
            let timeField = ns.substring(with: fieldMatch.range)
            let body = ns.substring(from: fieldMatch.range.location + fieldMatch.range.length)
            let spans = parseWordSpans(body)
            guard !spans.isEmpty else { continue }

            let fieldNS = timeField as NSString
            let timeMatches = singleTimeRegex.matches(in: timeField, range: NSRange(location: 0, length: fieldNS.length))
            for tm in timeMatches {
                let label = fieldNS.substring(with: tm.range)
                guard let ms = parseTimeLabelMs(label) else { continue }
                byTime[ms] = spans
            }
        }

        return byTime.sorted { $0.key < $1.key }
    }

    public static func parseWordSpans(_ body: String) -> [LyricWordSpan] {
        let ns = body as NSString
        let matches = wordTokenRegex.matches(in: body, range: NSRange(location: 0, length: ns.length))
        guard !matches.isEmpty else { return [] }

        var spans: [LyricWordSpan] = []
        spans.reserveCapacity(matches.count)
        for i in 0..<matches.count {
            let m = matches[i]
            let offsetMs = Int(ns.substring(with: m.range(at: 1))) ?? 0
            let durMs = Int(ns.substring(with: m.range(at: 2))) ?? 1
            let textStart = m.range.location + m.range.length
            let textEnd = (i + 1 < matches.count) ? matches[i + 1].range.location : ns.length
            guard textEnd >= textStart else { continue }
            let wordText = ns.substring(with: NSRange(location: textStart, length: textEnd - textStart))
            if !wordText.isEmpty {
                spans.append(LyricWordSpan(startOffsetMs: offsetMs, durationMs: durMs, text: wordText))
            }
        }
        return spans
    }

    private static func stripWordTags(_ lxlyric: String) -> String {
        let ns = lxlyric as NSString
        return wordTokenRegex.stringByReplacingMatches(
            in: lxlyric,
            range: NSRange(location: 0, length: ns.length),
            withTemplate: ""
        )
    }

    private static func nearestValue<T>(in map: [Int: T], for timeMs: Int, toleranceMs: Int) -> T? {
        if let direct = map[timeMs] { return direct }
        var best: T?
        var bestDiff = toleranceMs + 1
        for (k, v) in map {
            let diff = abs(k - timeMs)
            if diff < bestDiff {
                bestDiff = diff
                best = v
            }
        }
        return best
    }
}
