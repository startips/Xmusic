import Foundation

/// Pure-Swift Kuwo (`kw`) SDK matching Android `KwMusicSdk.kt`.
public final class KwMusicSdk: MusicPlatformSdk, Sendable {
    public let sourceId = "kw"

    private static let minfoRxp = try! NSRegularExpression(pattern: #"level:(\w+),bitrate:(\d+),format:(\w+),size:([\w.]+)"#)
    private static let timeLineRxp = try! NSRegularExpression(pattern: #"^\[([\d:.]*)]"#)
    private static let existTimeRxp = try! NSRegularExpression(pattern: #"\[\d{1,2}:.*\d{1,4}]"#)
    private static let lyricxTagRxp = try! NSRegularExpression(pattern: #"^<-?\d+,-?\d+>"#)

    public static let leaderboards: [LeaderboardItem] = [
        ("93", "飙升榜"), ("17", "新歌榜"), ("16", "热歌榜"), ("158", "抖音热歌榜"),
        ("284", "热评榜"), ("290", "ACG新歌榜"), ("278", "古风音乐榜"), ("242", "电音榜"),
        ("187", "流行趋势榜"), ("26", "经典怀旧榜"), ("104", "华语榜"), ("182", "粤语榜"),
        ("22", "欧美榜"), ("184", "韩语榜"), ("183", "日语榜"), ("64", "影视金曲榜"),
        ("12", "Billboard榜"), ("13", "英国UK榜"), ("15", "日本公信榜"),
    ].map { LeaderboardItem(id: "kw__\($0.0)", name: $0.1, bangId: $0.0, source: "kw") }

    public init() {}

    public func getLeaderboards() -> [LeaderboardItem] { Self.leaderboards }

    public func searchMusic(keyword: String, page: Int = 1, limit: Int = 30) async throws -> SearchMusicResult {
        let safePage = max(1, page)
        let safeLimit = min(max(1, limit), 50)
        var lastErr: Error?
        for _ in 0..<3 {
            try Task.checkCancellation()
            do {
                let url = "http://search.kuwo.cn/r.s?client=kt&all=\(SdkCryptoUtils.urlEncode(keyword))"
                    + "&pn=\(safePage - 1)&rn=\(safeLimit)&uid=794762570&ver=kwplayer_ar_9.2.2.1&vipver=1"
                    + "&show_copyright_off=1&newver=1&ft=music&cluster=0&strategy=2012&encoding=utf8"
                    + "&rformat=json&vermerge=1&mobi=1&issubtitle=1"
                let resp = try await SdkHttp.getText(url: url)
                guard let data = resp.body.data(using: .utf8),
                      let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { continue }
                if (obj["TOTAL"] as? String) != "0" && (obj["SHOW"] as? String) == "0" { continue }
                return Self.parseSearchResponse(obj, page: safePage, limit: safeLimit)
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                lastErr = error
            }
        }
        throw lastErr ?? MusicSdkError.requestFailed("Kuwo search failed")
    }

    public func getLeaderboardDetail(bangId: String, page: Int = 1) async throws -> LeaderboardDetailResult {
        let cleanId = bangId.hasPrefix("kw__") ? String(bangId.dropFirst(4)) : bangId
        let limit = 100
        var lastErr: Error?
        for _ in 0..<3 {
            try Task.checkCancellation()
            do {
                let reqObj: [String: Any] = [
                    "uid": "", "devId": "", "sFrom": "kuwo_sdk", "user_type": "AP",
                    "carSource": "kwplayercar_ar_6.0.1.0_apk_keluze.apk",
                    "id": cleanId, "pn": max(0, page - 1), "rn": limit,
                ]
                let reqStr = String(decoding: try JSONSerialization.data(withJSONObject: reqObj), as: UTF8.self)
                let url = "https://wbd.kuwo.cn/api/bd/bang/bang_info?\(try KwWbdCrypto.buildParam(jsonData: reqStr))"
                let resp = try await SdkHttp.getText(url: url)
                let raw = try KwWbdCrypto.decodeData(resp.body)
                guard resp.statusCode == 200,
                      (raw["code"] as? NSNumber)?.intValue == 200,
                      let data = raw["data"] as? [String: Any],
                      let listArr = data["musiclist"] as? [[String: Any]] else { continue }
                let tracks: [MusicTrack] = listArr.compactMap { item in
                    let sid = item["id"].map { String(describing: $0).trimmingCharacters(in: .whitespaces) } ?? ""
                    guard !sid.isEmpty else { return nil }
                    let durSec = Int(item["duration"].map { String(describing: $0) } ?? "") ?? 0
                    return MusicTrack(
                        id: "kw_\(sid)",
                        source: "kw",
                        songId: sid,
                        name: SdkCryptoUtils.decodeHtmlEntities((item["name"] as? String) ?? ""),
                        singer: Self.formatSinger((item["artist"] as? String) ?? ""),
                        albumName: SdkCryptoUtils.decodeHtmlEntities((item["album"] as? String) ?? ""),
                        albumId: item["albumId"].map { String(describing: $0) }.flatMap { $0.isEmpty ? nil : $0 },
                        interval: formatPlayTime(Double(durSec)),
                        durationSec: Double(durSec),
                        img: Self.resolveKuwoPic(item),
                        qualities: Self.parseMinfoQualities((item["n_minfo"] as? String) ?? "")
                    )
                }
                let total = Int(data["total"].map { String(describing: $0) } ?? "") ?? tracks.count
                return LeaderboardDetailResult(source: "kw", list: tracks, total: total, page: page, limit: limit)
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                lastErr = error
            }
        }
        throw lastErr ?? MusicSdkError.requestFailed("Kuwo leaderboard failed")
    }

    public func getSongLists(sortId: String = "hot", tagId: String = "", page: Int = 1) async throws -> SongListPageResult {
        let limit = 36
        let order = sortId == "new" ? "new" : "hot"
        let cleanTag = tagId.trimmingCharacters(in: .whitespaces)
        let url: String
        if cleanTag.isEmpty {
            url = "http://wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList?loginUid=0&loginSid=0&appUid=76039576&pn=\(page)&rn=\(limit)&order=\(order)"
        } else {
            let tid = cleanTag.split(separator: "-").first.map(String.init) ?? cleanTag
            url = "http://wapi.kuwo.cn/api/pc/classify/playlist/getTagPlayList?loginUid=0&loginSid=0&appUid=76039576&pn=\(page)&id=\(tid)&rn=\(limit)"
        }
        let resp = try await SdkHttp.getText(url: url)
        guard let d = resp.body.data(using: .utf8),
              let body = try JSONSerialization.jsonObject(with: d) as? [String: Any],
              (body["code"] as? NSNumber)?.intValue == 200,
              let data = body["data"] as? [String: Any] else {
            throw MusicSdkError.requestFailed("Failed to load kw songlists")
        }
        let arr = data["data"] as? [[String: Any]] ?? []
        let items: [SongListItem] = arr.map { it in
            let digest = it["digest"].map { String(describing: $0) } ?? "8"
            let idVal = it["id"].map { String(describing: $0) } ?? ""
            return SongListItem(
                id: "digest-\(digest)__\(idVal)",
                name: (it["name"] as? String) ?? "",
                author: (it["uname"] as? String) ?? "",
                img: (it["img"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                playCount: formatPlayCount((it["listencnt"] as? NSNumber)?.int64Value ?? 0),
                total: (it["total"] as? NSNumber)?.intValue ?? 0,
                desc: (it["desc"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                source: "kw"
            )
        }
        let total = (data["total"] as? NSNumber)?.intValue ?? items.count
        return SongListPageResult(list: items, total: total, page: page, limit: limit, source: "kw")
    }

    public func getSongListDetail(id: String, page: Int = 1) async throws -> SongListDetailResult {
        var cleanId = id.trimmingCharacters(in: .whitespacesAndNewlines)
        if cleanId.hasPrefix("digest-"), let range = cleanId.range(of: "__") {
            cleanId = String(cleanId[range.upperBound...])
        }
        let limit = 1000
        let url = "http://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid=\(cleanId)&pn=\(max(0, page - 1))&rn=\(limit)"
            + "&encode=utf8&keyset=pl2012&identity=kuwo&pcmp4=1&vipver=MUSIC_9.0.5.0_W1&newver=1"
        let resp = try await SdkHttp.getText(url: url)
        guard let d = resp.body.data(using: .utf8),
              let body = try JSONSerialization.jsonObject(with: d) as? [String: Any],
              (body["result"] as? String) == "ok" else {
            throw MusicSdkError.requestFailed("Failed to load kw playlist detail")
        }
        let arr = body["musiclist"] as? [[String: Any]] ?? []
        let tracks: [MusicTrack] = arr.compactMap { item in
            let sid = item["id"].map { String(describing: $0).trimmingCharacters(in: .whitespaces) } ?? ""
            guard !sid.isEmpty else { return nil }
            let durSec = Int(item["duration"].map { String(describing: $0) } ?? "") ?? 0
            return MusicTrack(
                id: "kw_\(sid)",
                source: "kw",
                songId: sid,
                name: SdkCryptoUtils.decodeHtmlEntities((item["name"] as? String) ?? ""),
                singer: Self.formatSinger((item["artist"] as? String) ?? ""),
                albumName: SdkCryptoUtils.decodeHtmlEntities((item["album"] as? String) ?? ""),
                albumId: item["albumid"].map { String(describing: $0) }.flatMap { $0.isEmpty ? nil : $0 },
                interval: formatPlayTime(Double(durSec)),
                durationSec: Double(durSec),
                img: Self.resolveKuwoPic(item),
                qualities: Self.parseMinfoQualities((item["N_MINFO"] as? String) ?? "")
            )
        }
        let pic = (body["pic"] as? String).flatMap { $0.hasPrefix("http") ? $0 : nil }
        return SongListDetailResult(
            list: tracks,
            page: page,
            limit: limit,
            total: (body["total"] as? NSNumber)?.intValue ?? tracks.count,
            source: "kw",
            info: SongListDetailInfo(
                name: SdkCryptoUtils.decodeHtmlEntities((body["title"] as? String) ?? ""),
                img: pic,
                desc: SdkCryptoUtils.decodeHtmlEntities((body["info"] as? String) ?? ""),
                author: (body["uname"] as? String) ?? "",
                playCount: formatPlayCount((body["playnum"] as? NSNumber)?.int64Value ?? 0)
            )
        )
    }

    public func getLyric(track: MusicTrack) async throws -> LyricInfo {
        let url = "http://mlyric.kuwo.cn/mobi.s?f=web&type=lyric&lrcx=1&rid=\(track.songId)&encode=utf8"
        let resp = try await SdkHttp.getBytes(url: url)
        guard resp.statusCode == 200 else {
            throw MusicSdkError.requestFailed("Get kw lyric failed (\(resp.statusCode))")
        }
        let lrcText = KwCrypto.decodeLyricBytes(resp.body, isGetLyricx: true)
        guard !lrcText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw MusicSdkError.emptyLyric
        }
        return try Self.parseLrcText(lrcText)
    }

    // MARK: - Helpers & Parsers

    private static func formatSinger(_ raw: String) -> String {
        SdkCryptoUtils.decodeHtmlEntities(raw).replacingOccurrences(of: "&", with: "、")
    }

    private static func parseMinfoQualities(_ nMinfo: String) -> [QualityInfo] {
        guard !nMinfo.isEmpty else { return [] }
        var seen: Set<String> = []
        var ranked: [(Int, QualityInfo)] = []
        for seg in nMinfo.components(separatedBy: ";") {
            guard let m = minfoRxp.firstMatch(in: seg, range: NSRange(seg.startIndex..., in: seg)),
                  let brR = Range(m.range(at: 2), in: seg),
                  let szR = Range(m.range(at: 4), in: seg) else { continue }
            let bitrate = String(seg[brR])
            guard seen.insert(bitrate).inserted else { continue }
            let size = seg[szR].uppercased()
            switch bitrate {
            case "4000": ranked.append((4, QualityInfo(type: "flac24bit", size: size)))
            case "2000": ranked.append((3, QualityInfo(type: "flac", size: size)))
            case "320": ranked.append((2, QualityInfo(type: "320k", size: size)))
            case "128": ranked.append((1, QualityInfo(type: "128k", size: size)))
            default: break
            }
        }
        return ranked.sorted { $0.0 < $1.0 }.map(\.1)
    }

    private static func normalizePicURL(_ raw: String) -> String? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://") else { return nil }
        return trimmed
            .replacingOccurrences(of: "/star/albumcover/120/", with: "/star/albumcover/500/")
            .replacingOccurrences(of: "/star/starheads/120/", with: "/star/starheads/300/")
            .replacingOccurrences(of: #"^http://(img\d+\.kuwo\.cn/)"#, with: "https://$1", options: .regularExpression)
    }

    private static func resolveKuwoPic(_ info: [String: Any]) -> String? {
        for key in ["pic", "albumpic", "musicPic"] {
            if let s = info[key] as? String, let u = normalizePicURL(s) { return u }
        }
        if let short = (info["web_albumpic_short"] as? String)?.trimmingCharacters(in: .whitespaces), !short.isEmpty {
            if let u = normalizePicURL(short) { return u }
            let norm = short.hasPrefix("120/") ? "500/\(short.dropFirst(4))" : short.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            return "https://img4.kuwo.cn/star/albumcover/\(norm)"
        }
        for key in ["hts_MVPIC", "artistPic"] {
            if let s = info[key] as? String, let u = normalizePicURL(s) { return u }
        }
        return nil
    }

    public static func parseSearchResponse(_ body: [String: Any], page: Int, limit: Int) -> SearchMusicResult {
        let arr = body["abslist"] as? [[String: Any]] ?? []
        var tracks: [MusicTrack] = []
        for info in arr {
            let nMinfo = (info["N_MINFO"] as? String) ?? ""
            guard !nMinfo.isEmpty else { continue }
            let rawRid = (info["MUSICRID"] as? String) ?? ""
            let songId = (rawRid.hasPrefix("MUSIC_") ? String(rawRid.dropFirst(6)) : rawRid).trimmingCharacters(in: .whitespaces)
            guard !songId.isEmpty else { continue }
            let durSec = Int((info["DURATION"] as? String) ?? "") ?? 0
            tracks.append(MusicTrack(
                id: "kw_\(songId)",
                source: "kw",
                songId: songId,
                name: SdkCryptoUtils.decodeHtmlEntities((info["SONGNAME"] as? String) ?? ""),
                singer: formatSinger((info["ARTIST"] as? String) ?? ""),
                albumName: SdkCryptoUtils.decodeHtmlEntities((info["ALBUM"] as? String) ?? ""),
                albumId: (info["ALBUMID"] as? String).flatMap { $0.isEmpty ? nil : SdkCryptoUtils.decodeHtmlEntities($0) },
                interval: durSec > 0 ? formatPlayTime(Double(durSec)) : "",
                durationSec: Double(durSec),
                img: resolveKuwoPic(info),
                qualities: parseMinfoQualities(nMinfo)
            ))
        }
        let total = Int((body["TOTAL"] as? String) ?? "") ?? tracks.count
        let allPage = max(1, Int(ceil(Double(total) / Double(max(1, limit)))))
        return SearchMusicResult(source: "kw", list: tracks, total: total, page: page, limit: limit, allPage: allPage)
    }

    public static func parseLrcText(_ rawLrc: String) throws -> LyricInfo {
        let normalized = rawLrc.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n")
        var tags: [String] = []
        var arr: [(time: String, text: String)] = []
        for raw in normalized.components(separatedBy: "\n") {
            let line = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            if let m = timeLineRxp.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)),
               let fullR = Range(m.range, in: line),
               let tR = Range(m.range(at: 1), in: line) {
                var time = String(line[tR])
                if time.range(of: #"\.\d\d$"#, options: .regularExpression) != nil { time += "0" }
                let text = line[fullR.upperBound...].trimmingCharacters(in: .whitespaces)
                arr.append((time, text))
            } else if KwLrcTools.tagLineRegex.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)) != nil {
                tags.append(line)
            }
        }
        var lrcSet: Set<String> = []
        var lrc: [(time: String, text: String)] = []
        var lrcT: [(time: String, text: String)] = []
        var isLyricx = false
        for item in arr {
            if lrcSet.contains(item.time) {
                if lrc.count < 2 { continue }
                var prev = lrc.removeLast()
                prev.time = lrc.last!.time
                lrcT.append(prev)
                lrc.append(item)
            } else {
                lrc.append(item)
                lrcSet.insert(item.time)
            }
            if !isLyricx && lyricxTagRxp.firstMatch(in: item.text, range: NSRange(item.text.startIndex..., in: item.text)) != nil {
                isLyricx = true
            }
        }
        func transform(_ entries: [(time: String, text: String)]) -> String {
            let prefix = tags.isEmpty ? "" : (tags.joined(separator: "\n") + "\n")
            let body = entries.isEmpty ? "暂无歌词" : entries.map { "[\($0.time)]\($0.text)" }.joined(separator: "\n")
            return SdkCryptoUtils.decodeHtmlEntities(prefix + body)
        }
        let rawMain = transform(lrc)
        let rawTrans = lrcT.isEmpty ? "" : KwLrcTools.wordTimeAllRegex.stringByReplacingMatches(
            in: transform(lrcT),
            range: NSRange(transform(lrcT).startIndex..., in: transform(lrcT)),
            withTemplate: ""
        )
        let lx = (try? KwLrcTools.parse(rawMain)) ?? ""
        let plain = KwLrcTools.wordTimeAllRegex.stringByReplacingMatches(
            in: rawMain,
            range: NSRange(rawMain.startIndex..., in: rawMain),
            withTemplate: ""
        )
        guard existTimeRxp.firstMatch(in: plain, range: NSRange(plain.startIndex..., in: plain)) != nil else {
            throw MusicSdkError.emptyLyric
        }
        return LyricInfo(lyric: plain, tlyric: rawTrans, lxlyric: lx)
    }
}
