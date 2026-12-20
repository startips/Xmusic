import Foundation

/// 1:1 port of Android `CrossSourceMatcher` (version filter, ±5s duration filter, confidence ranking).
public enum CrossSourceMatcher {
    private static let versionChars: [String] = [
        "instrumental", "inst", "karaoke", "backing track", "minus one", "minus vocal",
        "no vocal", "off vocal", "vocal removed", "伴奏", "伴唱", "卡拉ok", "纯音乐",
        "无人声", "去人声", "消音", "オフボーカル", "インスト", "반주", "노래방",
        "live", "concert", "tour", "festival", "stage", "session",
        "现场", "演唱会", "巡演", "音乐会", "ライブ", "공연", "라이브",
        "cover", "tribute", "rendition", "remake", "翻唱", "致敬", "改编", "カバー", "커버",
        "remix", "mix", "club", "dance", "extended", "house", "edm", "dj", "dub", "trap",
        "混音", "重混", "电音", "リミックス", "리믹스",
        "acoustic", "unplugged", "stripped", "原声", "不插电", "アコースティック", "어쿠스틱",
        "demo", "小样", "试听", "デモ", "데모",
        "slowed", "slowed reverb", "sped up", "speed up", "nightcore",
        "慢速", "加速", "变速", "ナイトコア",
        "piano", "guitar", "orchestra", "symphony", "violin",
        "钢琴", "吉他", "管弦乐", "小提琴", "ピアノ", "ギター", "피아노", "기타",
    ]
    private static let singersSplitSet = CharacterSet(charactersIn: "、&;；/,，|")
    private static let filterCharsRegex = try! NSRegularExpression(pattern: #"[\s'.,，&"、()（）`~\-<>|/\]\[!！]"#)
    private static let normalizedVersionChars: [String] = {
        var seen: Set<String> = []
        return versionChars.map { filterStr($0).lowercased() }
            .filter { !$0.isEmpty && seen.insert($0).inserted }
    }()

    private struct NormalizedCandidate {
        let track: MusicTrack
        let fSinger: String
        let fMusicName: String
        let fAlbumName: String
        let fInterval: Int
    }

    private static func filterStr(_ raw: String) -> String {
        filterCharsRegex.stringByReplacingMatches(
            in: raw,
            range: NSRange(raw.startIndex..., in: raw),
            withTemplate: ""
        )
    }

    private static func sortSingle(_ singer: String) -> String {
        let parts = singer.components(separatedBy: singersSplitSet)
            .map { filterStr($0).lowercased() }
            .filter { !$0.isEmpty }
        if parts.count <= 1 { return parts.first ?? "" }
        return parts.sorted().joined(separator: "、")
    }

    private static func intervalSeconds(_ interval: String) -> Int {
        let trimmed = interval.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return 0 }
        let parts = trimmed.components(separatedBy: ":")
        var total = 0
        var unit = 1
        for part in parts.reversed() {
            guard let v = Int(part) else { return 0 }
            total += v * unit
            unit *= 60
        }
        return total
    }

    public static func findMatchingTracks(target: MusicTrack, sourceResults: [SearchMusicResult]) -> [MusicTrack] {
        let fMusicName = filterStr(target.name).lowercased()
        let fSinger = filterStr(sortSingle(target.singer)).lowercased()
        let fAlbumName = filterStr(target.albumName).lowercased()
        let fInterval = intervalSeconds(target.interval)

        func isEqualsInterval(_ intv: Int) -> Bool {
            let a = fInterval != 0 ? fInterval : intv
            let b = intv != 0 ? intv : fInterval
            return abs(a - b) <= 5
        }

        func isEqualsVersion(_ candidateName: String) -> Bool {
            for vc in normalizedVersionChars {
                if candidateName.contains(vc) != fMusicName.contains(vc) { return false }
            }
            return true
        }

        func isIncludesName(_ candidateName: String) -> Bool {
            guard !candidateName.isEmpty, !fMusicName.isEmpty else { return false }
            return (fMusicName.contains(candidateName) || candidateName.contains(fMusicName)) && isEqualsVersion(candidateName)
        }

        func isIncludesSinger(_ candidateSinger: String) -> Bool {
            if fSinger.isEmpty { return true }
            if candidateSinger.isEmpty { return false }
            return fSinger.contains(candidateSinger) || candidateSinger.contains(fSinger)
        }

        func isEqualsAlbum(_ candidateAlbum: String) -> Bool {
            fAlbumName.isEmpty || fAlbumName == candidateAlbum
        }

        var perSourceHits: [NormalizedCandidate] = []
        for srcRes in sourceResults where !srcRes.list.isEmpty {
            var valid: [NormalizedCandidate] = []
            var matched: NormalizedCandidate?
            for rawItem in srcRes.list {
                var clean = rawItem
                clean.name = rawItem.name.trimmingCharacters(in: .whitespacesAndNewlines)
                clean.singer = rawItem.singer.trimmingCharacters(in: .whitespacesAndNewlines)
                let cand = NormalizedCandidate(
                    track: clean,
                    fSinger: filterStr(sortSingle(clean.singer).lowercased()),
                    fMusicName: filterStr(clean.name.lowercased()),
                    fAlbumName: filterStr(clean.albumName.lowercased()),
                    fInterval: intervalSeconds(clean.interval)
                )
                if !isEqualsInterval(cand.fInterval) { continue }
                valid.append(cand)
                if matched == nil && cand.fMusicName == fMusicName && isIncludesSinger(cand.fSinger) {
                    matched = cand
                }
            }
            if matched == nil {
                matched = valid.first { $0.fSinger == fSinger && isIncludesName($0.fMusicName) }
            }
            if matched == nil {
                matched = valid.first { isEqualsAlbum($0.fAlbumName) && isIncludesSinger($0.fSinger) && isIncludesName($0.fMusicName) }
            }
            if let matched { perSourceHits.append(matched) }
        }

        guard !perSourceHits.isEmpty else { return [] }
        var remaining = perSourceHits
        var ordered: [MusicTrack] = []

        func extract(_ predicate: (NormalizedCandidate) -> Bool) {
            var kept: [NormalizedCandidate] = []
            for item in remaining {
                if predicate(item) {
                    ordered.append(item.track)
                } else {
                    kept.append(item)
                }
            }
            remaining = kept
        }

        extract { $0.fSinger == fSinger && $0.fMusicName == fMusicName && $0.track.interval == target.interval }
        extract { $0.fMusicName == fMusicName && $0.fSinger == fSinger && $0.fAlbumName == fAlbumName }
        extract { $0.fSinger == fSinger && $0.fMusicName == fMusicName }
        extract { $0.fMusicName == fMusicName && $0.track.interval == target.interval }
        extract { $0.fSinger == fSinger && $0.track.interval == target.interval }
        extract { $0.track.interval == target.interval }
        extract { $0.fMusicName == fMusicName }
        extract { $0.fSinger == fSinger }
        extract { $0.fAlbumName == fAlbumName }
        ordered.append(contentsOf: remaining.map(\.track))
        return ordered
    }
}
