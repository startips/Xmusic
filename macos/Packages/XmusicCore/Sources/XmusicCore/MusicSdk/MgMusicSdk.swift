import Foundation

/// Pure-Swift Migu (`mg`) SDK matching Android `MgMusicSdk.kt`.
public final class MgMusicSdk: MusicPlatformSdk, Sendable {
    public let sourceId = "mg"

    private static let androidSearchUA =
        "Mozilla/5.0 (Linux; U; Android 11.0.0; zh-cn; MI 11 Build/OPR1.170623.032) AppleWebKit/534.30 (KHTML, like Gecko) Version/4.0 Mobile Safari/534.30"
    private static let iosUA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 13_2_3 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/13.0.3 Mobile/15E148 Safari/604.1"
    private static let playlistHeaders: [String: String] = [
        "User-Agent": iosUA,
        "Referer": "https://m.music.migu.cn/",
    ]
    private static let lyricHeaders: [String: String] = [
        "Referer": "https://app.c.nf.migu.cn/",
        "User-Agent": "Mozilla/5.0 (Linux; Android 5.1.1; Nexus 6 Build/LYZ28E) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/59.0.3071.115 Mobile Safari/537.36",
        "channel": "0146921",
    ]
    private static let lengthTailRxp = try! NSRegularExpression(pattern: #"(\d\d:\d\d)$"#)

    public static let leaderboards: [LeaderboardItem] = [
        ("27553319", "新歌榜"), ("27186466", "热歌榜"), ("27553408", "原创榜"),
        ("75959118", "音乐风向榜"), ("76557036", "彩铃分贝榜"), ("76557745", "会员臻爱榜"),
        ("23189800", "港台榜"), ("23189399", "内地榜"), ("19190036", "欧美榜"), ("83176390", "国风金曲榜"),
    ].map { LeaderboardItem(id: "mg__\($0.0)", name: $0.1, bangId: $0.0, source: "mg") }

    public init() {}

    public func getLeaderboards() -> [LeaderboardItem] { Self.leaderboards }

    public func searchMusic(keyword: String, page: Int = 1, limit: Int = 30) async throws -> SearchMusicResult {
        let ts = String(Int64(Date().timeIntervalSince1970 * 1000))
        let (sign, deviceId) = MgCrypto.createSearchSignature(timestamp: ts, queryText: keyword)
        let url = "https://jadeite.migu.cn/music_search/v3/search/searchAll?isCorrect=0&isCopyright=1"
            + "&searchSwitch=%7B%22song%22%3A1%2C%22album%22%3A0%2C%22singer%22%3A0%2C%22tagSong%22%3A1"
            + "%2C%22mvSong%22%3A0%2C%22bestShow%22%3A1%2C%22songlist%22%3A0%2C%22lyricSong%22%3A0%7D"
            + "&pageSize=\(limit)&text=\(SdkCryptoUtils.urlEncode(keyword))&pageNo=\(page)&sort=0&sid=USS"
        let headers: [String: String] = [
            "uiVersion": "A_music_3.6.1", "deviceId": deviceId, "timestamp": ts,
            "sign": sign, "channel": "0146921", "User-Agent": Self.androidSearchUA,
        ]
        let resp = try await SdkHttp.getText(url: url, headers: headers)
        guard let d = resp.body.data(using: .utf8),
              let body = try JSONSerialization.jsonObject(with: d) as? [String: Any],
              (body["code"] as? String) == "000000" else {
            throw MusicSdkError.requestFailed("Migu search failed")
        }
        let songResult = body["songResultData"] as? [String: Any] ?? [:]
        let resultList = songResult["resultList"] as? [[[String: Any]]] ?? []
        var seen: Set<String> = []
        var tracks: [MusicTrack] = []
        for group in resultList {
            for data in group {
                let cid = (data["copyrightId"] as? String) ?? ""
                guard !cid.isEmpty, seen.insert(cid).inserted else { continue }
                if let t = Self.parseSearchTrack(data) { tracks.append(t) }
            }
        }
        let total = Int(songResult["totalCount"].map { String(describing: $0) } ?? "") ?? tracks.count
        return SearchMusicResult(
            source: "mg",
            list: tracks,
            total: total,
            page: page,
            limit: limit,
            allPage: max(1, Int(ceil(Double(total) / Double(max(1, limit)))))
        )
    }

    public func getLeaderboardDetail(bangId: String, page: Int = 1) async throws -> LeaderboardDetailResult {
        let cleanId = bangId.hasPrefix("mg__") ? String(bangId.dropFirst(4)) : bangId
        let url = "https://app.c.nf.migu.cn/MIGUM2.0/v1.0/content/querycontentbyId.do?columnId=\(cleanId)&needAll=0"
        let resp = try await SdkHttp.getText(url: url)
        guard let d = resp.body.data(using: .utf8),
              let body = try JSONSerialization.jsonObject(with: d) as? [String: Any],
              (body["code"] as? String) == "000000" else {
            throw MusicSdkError.requestFailed("Migu chart failed")
        }
        let contents = (body["columnInfo"] as? [String: Any])?["contents"] as? [[String: Any]] ?? []
        let rawObjs = contents.compactMap { $0["objectInfo"] as? [String: Any] }
        let tracks = Self.parseResourceInfoList(rawObjs)
        return LeaderboardDetailResult(source: "mg", list: tracks, total: tracks.count, page: page, limit: 200)
    }

    public func getSongLists(sortId: String = "hot", tagId: String = "", page: Int = 1) async throws -> SongListPageResult {
        let url = tagId.trimmingCharacters(in: .whitespaces).isEmpty
            ? "https://app.c.nf.migu.cn/pc/bmw/page-data/playlist-square-recommend/v1.0?templateVersion=2&pageNo=\(page)"
            : "https://app.c.nf.migu.cn/pc/v1.0/template/musiclistplaza-listbytag/release?pageNumber=\(page)&templateVersion=2&tagId=\(tagId)"
        let resp = try await SdkHttp.getText(url: url, headers: Self.playlistHeaders)
        guard let d = resp.body.data(using: .utf8),
              let body = try JSONSerialization.jsonObject(with: d) as? [String: Any],
              (body["code"] as? String) == "000000" else {
            throw MusicSdkError.requestFailed("Failed to load mg songlists")
        }
        let data = body["data"] as? [String: Any] ?? [:]
        var items: [SongListItem] = []
        var seen: Set<String> = []
        func collect(_ arr: [[String: Any]]) {
            for item in arr {
                if let nested = item["contents"] as? [[String: Any]] {
                    collect(nested)
                } else if (item["resType"] as? String) == "2021" {
                    let rid = item["resId"].map { String(describing: $0) } ?? ""
                    if !rid.isEmpty && seen.insert(rid).inserted {
                        items.append(SongListItem(
                            id: rid,
                            name: (item["txt"] as? String) ?? "",
                            author: "",
                            img: (item["img"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                            desc: (item["txt2"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                            source: "mg"
                        ))
                    }
                }
            }
        }
        if let contents = data["contents"] as? [[String: Any]] {
            collect(contents)
        } else if let cil = data["contentItemList"] as? [[String: Any]], cil.count > 1,
                  let listArr = cil[1]["itemList"] as? [[String: Any]] {
            for it in listArr {
                let cid = (it["logEvent"] as? [String: Any])?["contentId"].map { String(describing: $0) } ?? ""
                guard !cid.isEmpty else { continue }
                let pc = ((it["barList"] as? [[String: Any]])?.first?["title"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                items.append(SongListItem(
                    id: cid,
                    name: (it["title"] as? String) ?? "",
                    author: "",
                    img: (it["imageUrl"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                    playCount: pc,
                    source: "mg"
                ))
            }
        }
        return SongListPageResult(list: items, total: 99999, page: page, limit: 10, source: "mg")
    }

    public func getSongListDetail(id: String, page: Int = 1) async throws -> SongListDetailResult {
        let cleanId = id.trimmingCharacters(in: .whitespacesAndNewlines)
        let limit = 1000
        let url = "https://app.c.nf.migu.cn/MIGUM3.0/resource/playlist/song/v2.0?pageNo=\(page)&pageSize=\(limit)&playlistId=\(cleanId)"
        let resp = try await SdkHttp.getText(url: url, headers: Self.playlistHeaders)
        guard let d = resp.body.data(using: .utf8),
              let body = try JSONSerialization.jsonObject(with: d) as? [String: Any],
              (body["code"] as? String) == "000000",
              let data = body["data"] as? [String: Any] else {
            throw MusicSdkError.requestFailed("Failed to load mg playlist tracks")
        }
        let tracks = Self.parseV5SongListTracks(data["songList"] as? [[String: Any]] ?? [])
        let total = (data["totalCount"] as? NSNumber)?.intValue ?? tracks.count
        return SongListDetailResult(list: tracks, page: page, limit: limit, total: total, source: "mg", info: SongListDetailInfo(name: ""))
    }

    public func getLyric(track: MusicTrack) async throws -> LyricInfo {
        if let mrcUrl = track.mrcUrl, !mrcUrl.isEmpty,
           let resp = try? await SdkHttp.getText(url: mrcUrl, headers: Self.lyricHeaders),
           resp.statusCode == 200, !resp.body.isEmpty {
            let (lrc, lx) = MgCrypto.parseMrcLyric(MgCrypto.decryptMrc(resp.body))
            if !lrc.isEmpty {
                var tlyric = ""
                if let trcUrl = track.trcUrl, !trcUrl.isEmpty,
                   let tResp = try? await SdkHttp.getText(url: trcUrl, headers: Self.lyricHeaders),
                   tResp.statusCode == 200 {
                    tlyric = tResp.body
                }
                return LyricInfo(lyric: lrc, tlyric: tlyric, lxlyric: lx)
            }
        }
        if let lrcUrl = track.lrcUrl, !lrcUrl.isEmpty {
            let resp = try await SdkHttp.getText(url: lrcUrl, headers: Self.lyricHeaders)
            if resp.statusCode == 200, !resp.body.isEmpty {
                return LyricInfo(lyric: resp.body)
            }
        }
        throw MusicSdkError.emptyLyric
    }

    // MARK: - Helpers

    private static func joinNames(_ arr: [[String: Any]]?) -> String {
        guard let arr else { return "" }
        return arr.compactMap { ($0["name"] as? String)?.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
            .map { SdkCryptoUtils.decodeHtmlEntities($0) }
            .joined(separator: "、")
    }

    private static func mapFormats(_ arr: [[String: Any]]?, isSearchFormat: Bool) -> [QualityInfo] {
        guard let arr else { return [] }
        var quals: [QualityInfo] = []
        for f in arr {
            let fmt = (f["formatType"] as? String) ?? ""
            let keys = isSearchFormat ? ["asize", "isize", "size", "androidSize"] : ["size", "androidSize", "asize", "isize"]
            var bytes: Int64?
            for k in keys {
                if let v = f[k], let n = Int64(String(describing: v)), n > 0 { bytes = n; break }
            }
            let sz = formatFileSize(bytes)
            switch fmt {
            case "PQ": quals.append(QualityInfo(type: "128k", size: sz))
            case "HQ": quals.append(QualityInfo(type: "320k", size: sz))
            case "SQ": quals.append(QualityInfo(type: "flac", size: sz))
            case "ZQ", "ZQ24": quals.append(QualityInfo(type: "flac24bit", size: sz))
            default: break
            }
        }
        return quals
    }

    private static func normalizeImg(_ raw: String?) -> String? {
        guard let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else { return nil }
        if trimmed.hasPrefix("https://") { return trimmed }
        if trimmed.hasPrefix("http://d.musicapp.migu.cn") { return trimmed.replacingOccurrences(of: "http://", with: "https://") }
        if trimmed.hasPrefix("http://") { return trimmed }
        if trimmed.hasPrefix("/") { return "https://d.musicapp.migu.cn\(trimmed)" }
        return nil
    }

    public static func parseSearchTrack(_ data: [String: Any]) -> MusicTrack? {
        let songId = ((data["songId"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
        let cid = ((data["copyrightId"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
        guard !songId.isEmpty, !cid.isEmpty else { return nil }
        let img = normalizeImg(
            (data["img3"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                ?? (data["img2"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                ?? (data["img1"] as? String)
        )
        let durSec = (data["duration"] as? NSNumber)?.intValue ?? 0
        return MusicTrack(
            id: "mg_\(songId)",
            source: "mg",
            songId: songId,
            name: SdkCryptoUtils.decodeHtmlEntities((data["name"] as? String) ?? ""),
            singer: joinNames(data["singerList"] as? [[String: Any]]),
            albumName: SdkCryptoUtils.decodeHtmlEntities((data["album"] as? String) ?? ""),
            albumId: (data["albumId"] as? String).flatMap { $0.isEmpty ? nil : $0 },
            interval: durSec > 0 ? formatPlayTime(Double(durSec)) : "",
            durationSec: Double(durSec),
            img: img,
            qualities: mapFormats(data["audioFormats"] as? [[String: Any]], isSearchFormat: true),
            copyrightId: cid,
            lrcUrl: (data["lrcUrl"] as? String).flatMap { $0.isEmpty ? nil : $0 },
            mrcUrl: (data["mrcurl"] as? String).flatMap { $0.isEmpty ? nil : $0 },
            trcUrl: (data["trcUrl"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        )
    }

    private static func parseResourceInfoList(_ arr: [[String: Any]]) -> [MusicTrack] {
        var seen: Set<String> = []
        var tracks: [MusicTrack] = []
        for item in arr {
            let songId = ((item["songId"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
            guard !songId.isEmpty, seen.insert(songId).inserted else { continue }
            let lenStr = (item["length"] as? String) ?? ""
            var interval = ""
            if let m = lengthTailRxp.firstMatch(in: lenStr, range: NSRange(lenStr.startIndex..., in: lenStr)),
               let r = Range(m.range(at: 1), in: lenStr) {
                interval = String(lenStr[r])
            }
            let img = normalizeImg((item["albumImgs"] as? [[String: Any]])?.first?["img"] as? String)
            tracks.append(MusicTrack(
                id: "mg_\(songId)",
                source: "mg",
                songId: songId,
                name: SdkCryptoUtils.decodeHtmlEntities((item["songName"] as? String) ?? ""),
                singer: joinNames(item["artists"] as? [[String: Any]]),
                albumName: SdkCryptoUtils.decodeHtmlEntities((item["album"] as? String) ?? ""),
                albumId: (item["albumId"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                interval: interval,
                durationSec: parseIntervalToSeconds(interval),
                img: img,
                qualities: mapFormats(item["newRateFormats"] as? [[String: Any]], isSearchFormat: false),
                copyrightId: (item["copyrightId"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                lrcUrl: (item["lrcUrl"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                mrcUrl: (item["mrcUrl"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                trcUrl: (item["trcUrl"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            ))
        }
        return tracks
    }

    private static func parseV5SongListTracks(_ arr: [[String: Any]]) -> [MusicTrack] {
        var seen: Set<String> = []
        var tracks: [MusicTrack] = []
        for item in arr {
            let songId = ((item["songId"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
            guard !songId.isEmpty, seen.insert(songId).inserted else { continue }
            let durSec = (item["duration"] as? NSNumber)?.intValue ?? 0
            let img = normalizeImg(
                (item["img3"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                    ?? (item["img2"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                    ?? (item["img1"] as? String)
            )
            tracks.append(MusicTrack(
                id: "mg_\(songId)",
                source: "mg",
                songId: songId,
                name: SdkCryptoUtils.decodeHtmlEntities((item["songName"] as? String) ?? ""),
                singer: joinNames(item["singerList"] as? [[String: Any]]),
                albumName: SdkCryptoUtils.decodeHtmlEntities((item["album"] as? String) ?? ""),
                albumId: (item["albumId"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                interval: durSec > 0 ? formatPlayTime(Double(durSec)) : "",
                durationSec: Double(durSec),
                img: img,
                qualities: mapFormats(item["audioFormats"] as? [[String: Any]], isSearchFormat: true),
                copyrightId: (item["copyrightId"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                lrcUrl: (item["lrcUrl"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                mrcUrl: (item["mrcUrl"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                trcUrl: (item["trcUrl"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            ))
        }
        return tracks
    }
}
