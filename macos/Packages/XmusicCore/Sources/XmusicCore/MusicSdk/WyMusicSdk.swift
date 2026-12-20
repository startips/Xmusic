import Foundation

public enum MusicSdkError: Error, LocalizedError, Sendable {
    case requestFailed(String)
    case emptyLyric

    public var errorDescription: String? {
        switch self {
        case .requestFailed(let msg): return msg
        case .emptyLyric: return "Lyric unavailable"
        }
    }
}

/// Pure-Swift NetEase Cloud Music (`wy`) SDK matching Android `WyMusicSdk.kt`.
public final class WyMusicSdk: MusicPlatformSdk, Sendable {
    public let sourceId = "wy"

    private static let eapiBatchURL = "https://interface.music.163.com/eapi/batch"
    private static let eapiCloudSearchURL = "https://interface.music.163.com/eapi/cloudsearch/pc"
    private static let eapiLyricURL = "https://interface3.music.163.com/eapi/song/lyric/v1"
    private static let weapiBase = "https://music.163.com/weapi"
    private static let eapiHeaders: [String: String] = [
        "User-Agent": "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/60.0.3112.90 Safari/537.36",
        "Origin": "https://music.163.com",
    ]
    private static let weapiHeaders: [String: String] = [
        "User-Agent": "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/69.0.3497.100 Safari/537.36",
        "Referer": "https://music.163.com",
        "Origin": "https://music.163.com",
    ]

    public static let leaderboards: [LeaderboardItem] = [
        ("19723756", "飙升榜"), ("3779629", "新歌榜"), ("2884035", "原创榜"), ("3778678", "热歌榜"),
        ("991319590", "说唱榜"), ("71384707", "古典榜"), ("1978921795", "电音榜"), ("71385702", "ACG榜"),
        ("745956260", "韩语榜"), ("180106", "UK排行榜周榜"), ("60198", "美国Billboard榜"),
        ("60131", "日本Oricon榜"), ("2809513713", "欧美热歌榜"), ("5059644681", "日语榜"),
        ("5059633707", "摇滚榜"), ("5059642708", "国风榜"), ("5059661515", "民谣榜"),
    ].map { LeaderboardItem(id: "wy__\($0.0)", name: $0.1, bangId: $0.0, source: "wy") }

    public init() {}

    public func getLeaderboards() -> [LeaderboardItem] { Self.leaderboards }

    public func getLeaderboardDetail(bangId: String, page: Int = 1) async throws -> LeaderboardDetailResult {
        let cleanId = bangId.hasPrefix("wy__") ? String(bangId.dropFirst(4)) : bangId
        let detail = try await getSongListDetail(id: cleanId, page: page)
        return LeaderboardDetailResult(source: "wy", list: detail.list, total: detail.total, page: page, limit: detail.limit)
    }

    public func getSongLists(sortId: String = "hot", tagId: String = "", page: Int = 1) async throws -> SongListPageResult {
        let limit = 30
        let payload = try jsonString([
            "cat": tagId.isEmpty ? "全部" : tagId,
            "order": sortId.isEmpty ? "hot" : sortId,
            "limit": limit,
            "offset": limit * max(0, page - 1),
            "total": true,
        ])
        let resp = try await SdkHttp.postForm(url: "\(Self.weapiBase)/playlist/list", form: try WyCrypto.weapi(payload), headers: Self.weapiHeaders)
        guard resp.statusCode == 200,
              let body = try parseJSONObject(resp.body),
              (body["code"] as? NSNumber)?.intValue == 200 else {
            throw MusicSdkError.requestFailed("wy getSongLists failed")
        }
        let playlists = body["playlists"] as? [[String: Any]] ?? []
        let items: [SongListItem] = playlists.map { item in
            let rawImg = (item["coverImgUrl"] as? String)?.replacingOccurrences(of: "http://", with: "https://")
            return SongListItem(
                id: item["id"].map { String(describing: $0) } ?? "",
                name: (item["name"] as? String) ?? "",
                author: ((item["creator"] as? [String: Any])?["nickname"] as? String) ?? "",
                img: rawImg.flatMap { $0.isEmpty ? nil : $0 },
                playCount: formatPlayCount((item["playCount"] as? NSNumber)?.int64Value ?? 0),
                total: (item["trackCount"] as? NSNumber)?.intValue ?? 0,
                desc: item["description"] as? String,
                source: "wy"
            )
        }
        return SongListPageResult(list: items, total: (body["total"] as? NSNumber)?.intValue ?? items.count, page: page, limit: limit, source: "wy")
    }

    public func getSongListDetail(id: String, page: Int = 1) async throws -> SongListDetailResult {
        let cleanId = id.components(separatedBy: "###").first?.trimmingCharacters(in: .whitespacesAndNewlines) ?? id
        let payload = try jsonString(["id": cleanId, "n": 100000, "s": 8])
        let resp = try await SdkHttp.postForm(url: "\(Self.weapiBase)/v3/playlist/detail", form: try WyCrypto.weapi(payload), headers: Self.weapiHeaders)
        guard resp.statusCode == 200,
              let body = try parseJSONObject(resp.body),
              (body["code"] as? NSNumber)?.intValue == 200,
              let playlist = body["playlist"] as? [String: Any] else {
            throw MusicSdkError.requestFailed("wy getSongListDetail failed")
        }
        let trackIds = playlist["trackIds"] as? [[String: Any]] ?? []
        let tracksArr = playlist["tracks"] as? [[String: Any]] ?? []
        let privileges = body["privileges"] as? [[String: Any]] ?? []
        let limit = 1000
        let list: [MusicTrack]
        if tracksArr.count == trackIds.count && trackIds.count == privileges.count && page == 1 && trackIds.count <= limit {
            list = Self.parseTrackListWithPrivileges(songs: tracksArr, privileges: privileges)
        } else {
            let start = max(0, page - 1) * limit
            let end = min(trackIds.count, start + limit)
            let ids: [Int64] = start < end ? trackIds[start..<end].compactMap { ($0["id"] as? NSNumber)?.int64Value }.filter { $0 > 0 } : []
            list = try await getMusicDetails(ids: ids)
        }
        let rawImg = (playlist["coverImgUrl"] as? String)?.replacingOccurrences(of: "http://", with: "https://")
        return SongListDetailResult(
            list: list,
            page: page,
            limit: limit,
            total: trackIds.count,
            source: "wy",
            info: SongListDetailInfo(
                name: (playlist["name"] as? String) ?? "",
                img: rawImg.flatMap { $0.isEmpty ? nil : $0 },
                desc: playlist["description"] as? String,
                author: ((playlist["creator"] as? [String: Any])?["nickname"] as? String) ?? "",
                playCount: formatPlayCount((playlist["playCount"] as? NSNumber)?.int64Value ?? 0)
            )
        )
    }

    private func getMusicDetails(ids: [Int64]) async throws -> [MusicTrack] {
        guard !ids.isEmpty else { return [] }
        var all: [MusicTrack] = []
        var offset = 0
        while offset < ids.count {
            let chunk = Array(ids[offset..<min(offset + 500, ids.count)])
            offset += 500
            let cArr = "[" + chunk.map { "{\"id\":\($0)}" }.joined(separator: ",") + "]"
            let idsArr = "[" + chunk.map(String.init).joined(separator: ",") + "]"
            let payload = try jsonString(["c": cArr, "ids": idsArr])
            let resp = try await SdkHttp.postForm(url: "\(Self.weapiBase)/v3/song/detail", form: try WyCrypto.weapi(payload), headers: Self.weapiHeaders)
            guard resp.statusCode == 200,
                  let body = try parseJSONObject(resp.body),
                  (body["code"] as? NSNumber)?.intValue == 200 else {
                throw MusicSdkError.requestFailed("wy getMusicDetails failed")
            }
            let songs = body["songs"] as? [[String: Any]] ?? []
            let privs = body["privileges"] as? [[String: Any]] ?? []
            all.append(contentsOf: Self.parseTrackListWithPrivileges(songs: songs, privileges: privs))
        }
        return all
    }

    private static func parseTrackListWithPrivileges(songs: [[String: Any]], privileges: [[String: Any]]) -> [MusicTrack] {
        var privById: [Int64: [String: Any]] = [:]
        for p in privileges {
            if let pid = (p["id"] as? NSNumber)?.int64Value, pid >= 0 { privById[pid] = p }
        }
        return songs.enumerated().compactMap { idx, song in
            let sid = (song["id"] as? NSNumber)?.int64Value ?? -1
            let pIdx = idx < privileges.count ? privileges[idx] : nil
            let priv = (pIdx != nil && (pIdx?["id"] as? NSNumber)?.int64Value == sid) ? pIdx : privById[sid]
            return parseSongObject(song, privilege: priv)
        }
    }

    public func searchMusic(keyword: String, page: Int = 1, limit: Int = 30) async throws -> SearchMusicResult {
        let safePage = max(1, page)
        let safeLimit = min(max(1, limit), 50)
        let cloudPayloadObj: [String: Any] = [
            "s": keyword,
            "type": 1,
            "limit": safeLimit,
            "offset": safeLimit * (safePage - 1),
            "total": true,
        ]
        let cloudPayload = try jsonString(cloudPayloadObj)

        var lastError: Error?
        for _ in 0..<2 {
            try Task.checkCancellation()
            do {
                let form = try WyCrypto.eapi(url: "/api/cloudsearch/pc", jsonText: cloudPayload)
                let resp = try await SdkHttp.postForm(url: Self.eapiCloudSearchURL, form: form, headers: Self.eapiHeaders)
                if resp.statusCode == 200,
                   let json = try parseJSONObject(resp.body),
                   (json["code"] as? NSNumber)?.intValue == 200 {
                    return Self.parseCloudSearchResponse(json, page: safePage, limit: safeLimit)
                }
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                lastError = error
            }
        }

        // Fallback to legacy /api/search/song/list/page
        let legacyPayloadObj: [String: Any] = [
            "keyword": keyword,
            "needCorrect": "1",
            "channel": "typing",
            "offset": safeLimit * (safePage - 1),
            "scene": "normal",
            "total": safePage == 1,
            "limit": safeLimit,
        ]
        let legacyPayload = try jsonString(legacyPayloadObj)
        let form = try WyCrypto.eapi(url: "/api/search/song/list/page", jsonText: legacyPayload)
        let resp = try await SdkHttp.postForm(url: Self.eapiBatchURL, form: form, headers: Self.eapiHeaders)
        if resp.statusCode == 200,
           let json = try parseJSONObject(resp.body),
           (json["code"] as? NSNumber)?.intValue == 200 {
            return Self.parseSearchResponse(json, page: safePage, limit: safeLimit)
        }
        throw lastError ?? MusicSdkError.requestFailed("NetEase search failed")
    }

    public func getLyric(track: MusicTrack) async throws -> LyricInfo {
        try await getLyric(songId: track.songId)
    }

    public func getLyric(songId: String) async throws -> LyricInfo {
        let idVal: Any = Int64(songId) ?? songId
        let payload = try jsonString([
            "id": idVal,
            "cp": false,
            "tv": 0,
            "lv": 0,
            "rv": 0,
            "kv": 0,
            "yv": 0,
            "ytv": 0,
            "yrv": 0,
        ])
        let form = try WyCrypto.eapi(url: "/api/song/lyric/v1", jsonText: payload)
        let resp = try await SdkHttp.postForm(url: Self.eapiLyricURL, form: form, headers: Self.eapiHeaders)
        guard resp.statusCode == 200,
              let json = try parseJSONObject(resp.body),
              (json["code"] as? NSNumber)?.intValue == 200 else {
            throw MusicSdkError.requestFailed("Get WY lyric failed")
        }
        let info = Self.parseLyricResponse(json)
        if info.lyric.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            throw MusicSdkError.emptyLyric
        }
        return info
    }

    // MARK: - Parsers (tested directly against Android fixtures)

    public static func parseSearchResponse(_ body: [String: Any], page: Int, limit: Int) -> SearchMusicResult {
        let data = body["data"] as? [String: Any] ?? [:]
        let resources = data["resources"] as? [[String: Any]] ?? []
        var list: [MusicTrack] = []
        list.reserveCapacity(resources.count)
        for res in resources {
            guard let baseInfo = res["baseInfo"] as? [String: Any],
                  let songObj = baseInfo["simpleSongData"] as? [String: Any] else { continue }
            let priv = songObj["privilege"] as? [String: Any]
            if let track = parseSongObject(songObj, privilege: priv) {
                list.append(track)
            }
        }
        let total = (data["totalCount"] as? NSNumber)?.intValue ?? list.count
        let allPage = max(1, Int(ceil(Double(total) / Double(max(1, limit)))))
        return SearchMusicResult(source: "wy", list: list, total: total, page: page, limit: limit, allPage: allPage)
    }

    public static func parseCloudSearchResponse(_ body: [String: Any], page: Int, limit: Int) -> SearchMusicResult {
        let result = body["result"] as? [String: Any] ?? [:]
        let songs = result["songs"] as? [[String: Any]] ?? []
        var list: [MusicTrack] = []
        list.reserveCapacity(songs.count)
        for song in songs {
            let priv = song["privilege"] as? [String: Any]
            if let track = parseSongObject(song, privilege: priv) {
                list.append(track)
            }
        }
        let total = (result["songCount"] as? NSNumber)?.intValue ?? list.count
        let allPage = max(1, Int(ceil(Double(total) / Double(max(1, limit)))))
        return SearchMusicResult(source: "wy", list: list, total: total, page: page, limit: limit, allPage: allPage)
    }

    private static func parseSongObject(_ item: [String: Any], privilege: [String: Any]?) -> MusicTrack? {
        guard let idNum = (item["id"] as? NSNumber)?.int64Value, idNum > 0 else { return nil }
        let songId = String(idNum)

        var qualities: [QualityInfo] = []
        if let privilege {
            if (privilege["maxBrLevel"] as? String) == "hires" {
                let hrSize = ((item["hr"] as? [String: Any])?["size"] as? NSNumber)?.int64Value
                qualities.append(QualityInfo(type: "flac24bit", size: formatFileSize(hrSize)))
            }
            let maxBr = (privilege["maxbr"] as? NSNumber)?.intValue ?? 0
            if maxBr >= 999_000 {
                let sqSize = ((item["sq"] as? [String: Any])?["size"] as? NSNumber)?.int64Value
                qualities.append(QualityInfo(type: "flac", size: formatFileSize(sqSize)))
            }
            if maxBr >= 320_000 {
                let hSize = ((item["h"] as? [String: Any])?["size"] as? NSNumber)?.int64Value
                qualities.append(QualityInfo(type: "320k", size: formatFileSize(hSize)))
            }
            if maxBr >= 128_000 {
                let lSize = ((item["l"] as? [String: Any])?["size"] as? NSNumber)?.int64Value
                qualities.append(QualityInfo(type: "128k", size: formatFileSize(lSize)))
            }
        }
        qualities.reverse()

        let pc = item["pc"] as? [String: Any]
        let al = item["al"] as? [String: Any]
        let durationSec = ((item["dt"] as? NSNumber)?.doubleValue ?? 0.0) / 1000.0

        let name: String
        let singer: String
        let albumName: String
        if let pc {
            name = (pc["sn"] as? String) ?? (item["name"] as? String) ?? ""
            singer = (pc["ar"] as? String) ?? ""
            albumName = (pc["alb"] as? String) ?? ""
        } else {
            name = (item["name"] as? String) ?? ""
            let ar = item["ar"] as? [[String: Any]] ?? []
            singer = ar.compactMap { $0["name"] as? String }.filter { !$0.isEmpty }.joined(separator: "、")
            albumName = (al?["name"] as? String) ?? ""
        }

        let albumId: String? = (al?["id"]).flatMap { val -> String? in
            if val is NSNull { return nil }
            let s = String(describing: val)
            return (s.isEmpty || s == "0") ? nil : s
        }
        let picUrl: String? = (al?["picUrl"] as? String).flatMap { raw in
            let https = raw.replacingOccurrences(of: "http://", with: "https://")
            return https.isEmpty ? nil : https
        }

        return MusicTrack(
            id: "wy_\(songId)",
            source: "wy",
            songId: songId,
            name: name,
            singer: singer,
            albumName: albumName,
            albumId: albumId,
            interval: formatPlayTime(durationSec),
            durationSec: durationSec,
            img: picUrl,
            qualities: qualities
        )
    }

    public static func parseLyricResponse(_ body: [String: Any]) -> LyricInfo {
        let rawLrc = (body["lrc"] as? [String: Any])?["lyric"] as? String
        let rawTlrc = (body["tlyric"] as? [String: Any])?["lyric"] as? String
        let rawRomalrc = (body["romalrc"] as? [String: Any])?["lyric"] as? String
        let rawYrc = (body["yrc"] as? [String: Any])?["lyric"] as? String
        let rawYtlrc = (body["ytlrc"] as? [String: Any])?["lyric"] as? String
        let rawYromalrc = (body["yromalrc"] as? [String: Any])?["lyric"] as? String

        let fixed = fixTimeLabel(lrc: rawLrc, tlrc: rawTlrc, romalrc: rawRomalrc)
        return WyLyricParser.parse(
            ylrc: rawYrc,
            ytlrc: rawYtlrc,
            yrlrc: rawYromalrc,
            lrc: fixed.lrc,
            tlrc: fixed.tlrc,
            rlrc: fixed.romalrc
        )
    }

    private static func fixTimeLabel(lrc: String?, tlrc: String?, romalrc: String?) -> (lrc: String?, tlrc: String?, romalrc: String?) {
        guard let lrc, !lrc.isEmpty else { return (lrc, tlrc, romalrc) }
        let colonRxp = #"\[(\d{2}:\d{2}):(\d{2})]"#
        let newLrc = lrc.replacingOccurrences(of: colonRxp, with: "[$1.$2]", options: .regularExpression)
        let newTlrc = tlrc?.replacingOccurrences(of: colonRxp, with: "[$1.$2]", options: .regularExpression)
        let newRoma: String?
        if newLrc != lrc || newTlrc != tlrc {
            newRoma = romalrc?
                .replacingOccurrences(of: #"\[(\d{2}:\d{2}):(\d{2,3})]"#, with: "[$1.$2]", options: .regularExpression)
                .replacingOccurrences(of: #"\[(\d{2}:\d{2}\.\d{2})0]"#, with: "[$1]", options: .regularExpression)
        } else {
            newRoma = romalrc
        }
        return (newLrc, newTlrc, newRoma)
    }

    private func jsonString(_ obj: [String: Any]) throws -> String {
        let data = try JSONSerialization.data(withJSONObject: obj)
        return String(decoding: data, as: UTF8.self)
    }

    private func parseJSONObject(_ raw: String) throws -> [String: Any]? {
        guard let data = raw.data(using: .utf8) else { return nil }
        return try JSONSerialization.jsonObject(with: data) as? [String: Any]
    }
}

private enum WyLyricParser {
    private static let lineTimeRegex = try! NSRegularExpression(pattern: #"^\[(\d+),\d+]"#)
    private static let wordTimeRegex = try! NSRegularExpression(pattern: #"\((\d+),(\d+),\d+\)"#)
    private static let timeMS2Regex = try! NSRegularExpression(pattern: #"\[\d+:\d+\.\d{2}]"#)
    private static let timeMS3Regex = try! NSRegularExpression(pattern: #"\[\d+:\d+\.\d{3}]"#)
    private static let timePrefixRegex = try! NSRegularExpression(pattern: #"^\[([\d:.]+)]"#)

    static func parse(
        ylrc: String?,
        ytlrc: String?,
        yrlrc: String?,
        lrc: String?,
        tlrc: String?,
        rlrc: String?
    ) -> LyricInfo {
        if let ylrc, !ylrc.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
           let lines = parseHeaderInfo(ylrc), !lines.isEmpty {
            let parsed = parseYrcLines(lines)
            let rawTrans = ytlrc.flatMap { $0.isEmpty ? nil : $0 } ?? tlrc.flatMap { $0.isEmpty ? nil : $0 }
            let rawRoma = yrlrc.flatMap { $0.isEmpty ? nil : $0 } ?? rlrc.flatMap { $0.isEmpty ? nil : $0 }
            let parsedT = rawTrans.flatMap { parseHeaderInfo($0) }.map { fixTimeTag(parsed.lyric, targetLrc: $0.joined(separator: "\n")) } ?? ""
            let parsedR = rawRoma.flatMap { parseHeaderInfo($0) }.map { fixTimeTag(parsed.lyric, targetLrc: $0.joined(separator: "\n")) } ?? ""
            let headers = lines.filter { firstMatch(timePrefixRegex, in: $0) != nil }.joined(separator: "\n")
            let fullLyric: String
            if !headers.isEmpty && !parsed.lyric.isEmpty {
                fullLyric = "\(headers)\n\(parsed.lyric)"
            } else {
                fullLyric = parsed.lyric
            }
            return LyricInfo(lyric: fullLyric, tlyric: parsedT, rlyric: parsedR, lxlyric: parsed.lxlyric)
        }
        return LyricInfo(
            lyric: lrc.flatMap { parseHeaderInfo($0) }?.joined(separator: "\n") ?? "",
            tlyric: tlrc.flatMap { parseHeaderInfo($0) }?.joined(separator: "\n") ?? "",
            rlyric: rlrc.flatMap { parseHeaderInfo($0) }?.joined(separator: "\n") ?? "",
            lxlyric: ""
        )
    }

    private static func parseYrcLines(_ lines: [String]) -> (lyric: String, lxlyric: String) {
        var lrcLines: [String] = []
        var lxLines: [String] = []
        for rawLine in lines {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let lm = firstMatch(lineTimeRegex, in: line),
                  let startRange = Range(lm.range(at: 1), in: line),
                  let fullRange = Range(lm.range, in: line),
                  let startMs = Int64(line[startRange]) else {
                if line.hasPrefix("[offset") {
                    lrcLines.append(line)
                    lxLines.append(line)
                }
                continue
            }
            let startTag = msFormat(startMs, pad3: true)
            let words = String(line[fullRange.upperBound...])
            let stripped = wordTimeRegex.stringByReplacingMatches(
                in: words,
                range: NSRange(words.startIndex..., in: words),
                withTemplate: ""
            )
            lrcLines.append(startTag + stripped)

            let matches = wordTimeRegex.matches(in: words, range: NSRange(words.startIndex..., in: words))
            guard !matches.isEmpty else { continue }
            var sb = startTag
            for idx in matches.indices {
                let m = matches[idx]
                guard let wStartR = Range(m.range(at: 1), in: words),
                      let wDurR = Range(m.range(at: 2), in: words),
                      let fullWR = Range(m.range, in: words) else { continue }
                let wStart = Int64(words[wStartR]) ?? startMs
                let wDur = words[wDurR]
                let textStart = fullWR.upperBound
                let textEnd: String.Index
                if idx + 1 < matches.count, let nextR = Range(matches[idx + 1].range, in: words) {
                    textEnd = nextR.lowerBound
                } else {
                    textEnd = words.endIndex
                }
                let wordText = words[textStart..<textEnd]
                sb += "<\(max(0, wStart - startMs)),\(wDur)>\(wordText)"
            }
            lxLines.append(sb)
        }
        return (lrcLines.joined(separator: "\n"), lxLines.joined(separator: "\n"))
    }

    private static func parseHeaderInfo(_ raw: String) -> [String]? {
        let str = raw.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "\r", with: "")
        guard !str.isEmpty else { return nil }
        let isPad3 = firstMatch(timeMS3Regex, in: str) != nil || firstMatch(timeMS2Regex, in: str) == nil
        return str.components(separatedBy: "\n").map { line in
            guard line.hasPrefix("{\"") else { return line }
            guard let data = line.data(using: .utf8),
                  let info = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let t = (info["t"] as? NSNumber)?.int64Value, t >= 0,
                  let cArr = info["c"] as? [[String: Any]] else {
                return ""
            }
            let tag = msFormat(t, pad3: isPad3)
            let text = cArr.compactMap { $0["tx"] as? String }.joined()
            return tag.isEmpty ? "" : (tag + text)
        }
    }

    private static func msFormat(_ timeMs: Int64, pad3: Bool) -> String {
        guard timeMs >= 0 else { return "" }
        let ms3 = String(format: "%03lld", timeMs % 1000)
        let msStr = pad3 ? ms3 : String(ms3.prefix(2))
        let totalSec = timeMs / 1000
        return String(format: "[%02lld:%02lld.%@]", totalSec / 60, totalSec % 60, msStr)
    }

    private static func getIntv(_ interval: String) -> Int64 {
        guard !interval.isEmpty else { return 0 }
        let norm = interval.contains(".") ? interval : "\(interval).0"
        var parts = norm.split(whereSeparator: { $0 == ":" || $0 == "." }).map(String.init)
        while parts.count < 3 { parts.insert("0", at: 0) }
        let m = Int64(parts[0]) ?? 0
        let s = Int64(parts[1]) ?? 0
        let msRaw = parts[2].prefix(3)
        let msPadded = msRaw + String(repeating: "0", count: max(0, 3 - msRaw.count))
        let ms = Int64(msPadded) ?? 0
        return m * 60_000 + s * 1_000 + ms
    }

    private static func fixTimeTag(_ lrc: String, targetLrc: String) -> String {
        var lrcLines = lrc.components(separatedBy: "\n")
        let targetLines = targetLrc.components(separatedBy: "\n")
        var temp: [String] = []
        var out: [String] = []
        for line in targetLines {
            guard let m = firstMatch(timePrefixRegex, in: line),
                  let tagR = Range(m.range, in: line),
                  let innerR = Range(m.range(at: 1), in: line) else { continue }
            let words = line[tagR.upperBound...]
            if words.trimmingCharacters(in: .whitespaces).isEmpty { continue }
            let t1 = getIntv(String(line[innerR]))
            while !lrcLines.isEmpty {
                let lrcLine = lrcLines.removeFirst()
                guard let lm = firstMatch(timePrefixRegex, in: lrcLine),
                      let lTagR = Range(lm.range, in: lrcLine),
                      let lInnerR = Range(lm.range(at: 1), in: lrcLine) else { continue }
                let t2 = getIntv(String(lrcLine[lInnerR]))
                if abs(t1 - t2) < 100 {
                    let fixed = (String(lrcLine[lTagR]) + words).trimmingCharacters(in: .whitespaces)
                    if !fixed.isEmpty { out.append(fixed) }
                    break
                }
                temp.append(lrcLine)
            }
            if !temp.isEmpty {
                lrcLines.insert(contentsOf: temp, at: 0)
                temp.removeAll()
            }
        }
        return out.joined(separator: "\n")
    }

    private static func firstMatch(_ regex: NSRegularExpression, in text: String) -> NSTextCheckingResult? {
        regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text))
    }
}
