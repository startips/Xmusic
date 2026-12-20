import Foundation

/// Pure-Swift Kugou (`kg`) SDK matching Android `KgMusicSdk.kt`.
public final class KgMusicSdk: MusicPlatformSdk, Sendable {
    public let sourceId = "kg"

    private static let listDataRxp = try! NSRegularExpression(pattern: #"global\.data\s*=\s*(\[.+\]);"#)
    private static let listInfoRxp = try! NSRegularExpression(pattern: #"global\s*=\s*\{[\s\S]+?name:\s*"(.+?)"[\s\S]+?pic:\s*"(.+?)"[\s\S]+?\};"#)
    private static let lyricHeaders: [String: String] = [
        "KG-RC": "1",
        "KG-THash": "expand_search_manager.cpp:852736169:451",
        "User-Agent": "KuGou2012-9020-ExpandSearchManager",
    ]

    public static let leaderboards: [LeaderboardItem] = [
        ("8888", "TOP500"), ("6666", "飙升榜"), ("52144", "抖音热歌榜"), ("23784", "网络红歌榜"),
        ("44412", "说唱先锋榜"), ("31308", "内地榜"), ("33160", "电音榜"), ("31313", "香港地区榜"),
        ("51341", "民谣榜"), ("54848", "台湾地区榜"), ("31310", "欧美榜"), ("33162", "ACG新歌榜"),
        ("31311", "韩国榜"), ("31312", "日本榜"), ("33165", "粤语金曲榜"), ("33163", "影视金曲榜"),
        ("4681", "美国BillBoard榜"), ("33161", "古风新歌榜"),
    ].map { LeaderboardItem(id: "kg__\($0.0)", name: $0.1, bangId: $0.0, source: "kg") }

    public init() {}

    public func getLeaderboards() -> [LeaderboardItem] { Self.leaderboards }

    public func searchMusic(keyword: String, page: Int = 1, limit: Int = 30) async throws -> SearchMusicResult {
        let safePage = max(1, page)
        let safeLimit = min(max(1, limit), 50)
        var lastErr: Error?
        for _ in 0..<3 {
            try Task.checkCancellation()
            do {
                let url = "https://songsearch.kugou.com/song_search_v2?keyword=\(SdkCryptoUtils.urlEncode(keyword))"
                    + "&page=\(safePage)&pagesize=\(safeLimit)&userid=0&clientver=11451&platform=AndroidFilter&filter=2"
                    + "&iscorrection=1&privilege_filter=0&area_code=1"
                let resp = try await SdkHttp.getText(url: url)
                guard let d = resp.body.data(using: .utf8),
                      let body = try JSONSerialization.jsonObject(with: d) as? [String: Any],
                      (body["error_code"] as? NSNumber)?.intValue == 0 else { continue }
                let data = body["data"] as? [String: Any] ?? [:]
                let rawLists = data["lists"] as? [[String: Any]] ?? []
                var seen: Set<String> = []
                var tracks: [MusicTrack] = []
                for item in rawLists {
                    if let t = Self.parseSearchTrack(item), seen.insert(t.id).inserted { tracks.append(t) }
                    for child in (item["Grp"] as? [[String: Any]] ?? []) {
                        if let ct = Self.parseSearchTrack(child), seen.insert(ct.id).inserted { tracks.append(ct) }
                    }
                }
                if tracks.isEmpty && safePage == 1,
                   let fb = await searchMusicMobileFallback(keyword: keyword, page: safePage, limit: safeLimit),
                   !fb.list.isEmpty {
                    return fb
                }
                let total = (data["total"] as? NSNumber)?.intValue ?? tracks.count
                return SearchMusicResult(
                    source: "kg",
                    list: tracks,
                    total: total,
                    page: safePage,
                    limit: safeLimit,
                    allPage: max(1, Int(ceil(Double(total) / Double(safeLimit))))
                )
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                lastErr = error
            }
        }
        if let fb = await searchMusicMobileFallback(keyword: keyword, page: safePage, limit: safeLimit) {
            return fb
        }
        throw lastErr ?? MusicSdkError.requestFailed("Kugou search failed")
    }

    private func searchMusicMobileFallback(keyword: String, page: Int, limit: Int) async -> SearchMusicResult? {
        let url = "http://mobilecdn.kugou.com/api/v3/search/song?format=json&keyword=\(SdkCryptoUtils.urlEncode(keyword))&page=\(page)&pagesize=\(limit)&showtype=1"
        guard let resp = try? await SdkHttp.getText(url: url),
              let d = resp.body.data(using: .utf8),
              let body = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              (body["errcode"] as? NSNumber)?.intValue == 0 else { return nil }
        let data = body["data"] as? [String: Any] ?? [:]
        let info = data["info"] as? [[String: Any]] ?? []
        var seen: Set<String> = []
        var tracks: [MusicTrack] = []
        for item in info {
            if let t = Self.parseMobileSearchTrack(item), seen.insert(t.id).inserted { tracks.append(t) }
            for child in (item["group"] as? [[String: Any]] ?? []) {
                if let ct = Self.parseMobileSearchTrack(child), seen.insert(ct.id).inserted { tracks.append(ct) }
            }
        }
        let total = (data["total"] as? NSNumber)?.intValue ?? tracks.count
        return SearchMusicResult(
            source: "kg",
            list: tracks,
            total: total,
            page: page,
            limit: limit,
            allPage: max(1, Int(ceil(Double(total) / Double(max(1, limit)))))
        )
    }

    public func getLeaderboardDetail(bangId: String, page: Int = 1) async throws -> LeaderboardDetailResult {
        let cleanId = bangId.hasPrefix("kg__") ? String(bangId.dropFirst(4)) : bangId
        let limit = 100
        let url = "http://mobilecdnbj.kugou.com/api/v3/rank/song?version=9108&ranktype=1&plat=0"
            + "&pagesize=\(limit)&area_code=1&page=\(page)&rankid=\(cleanId)&with_res_tag=0&show_portrait_mv=1"
        let resp = try await SdkHttp.getText(url: url)
        guard let d = resp.body.data(using: .utf8),
              let body = try JSONSerialization.jsonObject(with: d) as? [String: Any],
              (body["errcode"] as? NSNumber)?.intValue == 0 else {
            throw MusicSdkError.requestFailed("Kugou chart failed")
        }
        let data = body["data"] as? [String: Any] ?? [:]
        let info = data["info"] as? [[String: Any]] ?? []
        let tracks: [MusicTrack] = info.compactMap { item in
            let hash = ((item["hash"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
            let audioId = item["audio_id"].map { String(describing: $0).trimmingCharacters(in: .whitespaces) } ?? ""
            guard !hash.isEmpty, !audioId.isEmpty else { return nil }
            var quals: [QualityInfo] = []
            if let f = (item["filesize"] as? NSNumber)?.int64Value, f > 0 { quals.append(QualityInfo(type: "128k", size: formatFileSize(f), hash: hash)) }
            if let f = (item["320filesize"] as? NSNumber)?.int64Value, f > 0, let h = item["320hash"] as? String, !h.isEmpty { quals.append(QualityInfo(type: "320k", size: formatFileSize(f), hash: h)) }
            if let f = (item["sqfilesize"] as? NSNumber)?.int64Value, f > 0, let h = item["sqhash"] as? String, !h.isEmpty { quals.append(QualityInfo(type: "flac", size: formatFileSize(f), hash: h)) }
            if let f = (item["filesize_high"] as? NSNumber)?.int64Value, f > 0, let h = item["hash_high"] as? String, !h.isEmpty { quals.append(QualityInfo(type: "flac24bit", size: formatFileSize(f), hash: h)) }
            let durSec = (item["duration"] as? NSNumber)?.intValue ?? 0
            return MusicTrack(
                id: "\(audioId)_\(hash)",
                source: "kg",
                songId: audioId,
                name: SdkCryptoUtils.decodeHtmlEntities((item["songname"] as? String) ?? ""),
                singer: Self.joinKey(item["authors"] as? [[String: Any]], key: "author_name"),
                albumName: SdkCryptoUtils.decodeHtmlEntities((item["remark"] as? String) ?? ""),
                albumId: item["album_id"].map { String(describing: $0) }.flatMap { ($0.isEmpty || $0 == "0") ? nil : $0 },
                interval: durSec > 0 ? formatPlayTime(Double(durSec)) : "",
                durationSec: Double(durSec),
                img: Self.extractKgCover(item),
                qualities: quals,
                hash: hash
            )
        }
        return LeaderboardDetailResult(source: "kg", list: tracks, total: (data["total"] as? NSNumber)?.intValue ?? tracks.count, page: page, limit: limit)
    }

    public func getSongLists(sortId: String = "hot", tagId: String = "", page: Int = 1) async throws -> SongListPageResult {
        let sortCode: String
        switch sortId {
        case "recommend": sortCode = "5"
        case "hot": sortCode = "6"
        case "new": sortCode = "7"
        case "hot_collect": sortCode = "3"
        case "rise": sortCode = "8"
        default: sortCode = "6"
        }
        let url = "http://www2.kugou.kugou.com/yueku/v9/special/getSpecial?is_ajax=1&cdn=cdn&t=\(sortCode)&c=\(tagId)&p=\(page)"
        let resp = try await SdkHttp.getText(url: url)
        guard let d = resp.body.data(using: .utf8),
              let body = try JSONSerialization.jsonObject(with: d) as? [String: Any],
              (body["status"] as? NSNumber)?.intValue == 1 else {
            throw MusicSdkError.requestFailed("Failed to load kg songlists")
        }
        let arr = body["special_db"] as? [[String: Any]] ?? []
        let items: [SongListItem] = arr.map { it in
            let sid = it["specialid"].map { String(describing: $0) } ?? ""
            let pc = formatPlayCount((it["play_count"] as? NSNumber)?.int64Value ?? 0)
            return SongListItem(
                id: "id_\(sid)",
                name: SdkCryptoUtils.decodeHtmlEntities((it["specialname"] as? String) ?? ""),
                author: (it["nickname"] as? String) ?? "",
                img: Self.normalizeKgCover((it["img"] as? String) ?? (it["imgurl"] as? String)),
                playCount: pc,
                time: (it["publish_time"] as? String) ?? (it["publishtime"] as? String) ?? "",
                total: (it["songcount"] as? NSNumber)?.intValue ?? 0,
                desc: (it["intro"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                source: "kg"
            )
        }
        return SongListPageResult(list: items, total: 9999, page: page, limit: 30, source: "kg")
    }

    public func getSongListDetail(id: String, page: Int = 1) async throws -> SongListDetailResult {
        var specialId = id.trimmingCharacters(in: .whitespacesAndNewlines)
        if specialId.hasPrefix("id_") { specialId = String(specialId.dropFirst(3)) }
        let html = try await SdkHttp.getText(url: "http://www2.kugou.kugou.com/yueku/v9/special/single/\(specialId)-5-9999.html").body
        guard let m = Self.listDataRxp.firstMatch(in: html, range: NSRange(html.startIndex..., in: html)),
              let arrR = Range(m.range(at: 1), in: html),
              let arrData = String(html[arrR]).data(using: .utf8),
              let rawArr = try JSONSerialization.jsonObject(with: arrData) as? [[String: Any]] else {
            throw MusicSdkError.requestFailed("Failed to parse kg playlist")
        }
        let hashes = rawArr.compactMap { $0["hash"] as? String }.filter { !$0.isEmpty }
        let tracks = try await fetchMusicInfosByHashes(hashes)
        var name = ""
        var pic: String?
        if let im = Self.listInfoRxp.firstMatch(in: html, range: NSRange(html.startIndex..., in: html)) {
            if let nr = Range(im.range(at: 1), in: html) { name = SdkCryptoUtils.decodeHtmlEntities(String(html[nr])) }
            if let pr = Range(im.range(at: 2), in: html) { pic = Self.normalizeKgCover(String(html[pr])) }
        }
        return SongListDetailResult(
            list: tracks,
            page: 1,
            limit: 10000,
            total: tracks.count,
            source: "kg",
            info: SongListDetailInfo(name: name, img: pic)
        )
    }

    private func fetchMusicInfosByHashes(_ hashes: [String]) async throws -> [MusicTrack] {
        var seenH: Set<String> = []
        let dedup = hashes.filter { seenH.insert($0).inserted }
        let url = "http://gateway.kugou.com/v2/album_audio/audio"
        let headers: [String: String] = [
            "KG-THash": "13a3164", "KG-RC": "1", "KG-Fake": "0", "KG-RF": "00869891",
            "User-Agent": "Android712-AndroidPhone-11451-376-0-FeeCacheUpdate-wifi",
            "x-router": "kmr.service.kugou.com",
        ]
        var seenIds: Set<String> = []
        var tracks: [MusicTrack] = []
        var offset = 0
        while offset < dedup.count {
            let chunk = Array(dedup[offset..<min(offset + 100, dedup.count)])
            offset += 100
            let payloadObj: [String: Any] = [
                "area_code": "1", "show_privilege": 1, "show_album_info": "1", "is_publish": "",
                "appid": 1005, "clientver": 11451, "mid": "1", "dfid": "-",
                "clienttime": Int64(Date().timeIntervalSince1970 * 1000),
                "key": "OIlwieks28dk2k092lksi2UIkp",
                "fields": "album_info,author_name,audio_info,ori_audio_name,base,songname,trans_param",
                "data": chunk.map { ["hash": $0] },
            ]
            let payload = String(decoding: try JSONSerialization.data(withJSONObject: payloadObj), as: UTF8.self)
            let resp = try await SdkHttp.postJSON(url: url, jsonBody: payload, headers: headers)
            guard let d = resp.body.data(using: .utf8),
                  let body = try JSONSerialization.jsonObject(with: d) as? [String: Any],
                  let batch = body["data"] as? [Any] else { continue }
            for rawElem in batch {
                let item: [String: Any]?
                if let sub = rawElem as? [[String: Any]] { item = sub.first }
                else { item = rawElem as? [String: Any] }
                guard let item, let audioInfo = item["audio_info"] as? [String: Any] else { continue }
                let audioId = audioInfo["audio_id"].map { String(describing: $0).trimmingCharacters(in: .whitespaces) } ?? ""
                let hash = ((audioInfo["hash"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
                guard !audioId.isEmpty, !hash.isEmpty, seenIds.insert(audioId).inserted else { continue }
                var quals: [QualityInfo] = []
                if let s = Int64((audioInfo["filesize"] as? String) ?? ""), s > 0 { quals.append(QualityInfo(type: "128k", size: formatFileSize(s), hash: hash)) }
                if let s = Int64((audioInfo["filesize_320"] as? String) ?? ""), s > 0, let h = audioInfo["hash_320"] as? String, !h.isEmpty { quals.append(QualityInfo(type: "320k", size: formatFileSize(s), hash: h)) }
                if let s = Int64((audioInfo["filesize_flac"] as? String) ?? ""), s > 0, let h = audioInfo["hash_flac"] as? String, !h.isEmpty { quals.append(QualityInfo(type: "flac", size: formatFileSize(s), hash: h)) }
                if let s = Int64((audioInfo["filesize_high"] as? String) ?? ""), s > 0, let h = audioInfo["hash_high"] as? String, !h.isEmpty { quals.append(QualityInfo(type: "flac24bit", size: formatFileSize(s), hash: h)) }
                let durMs = Int64((audioInfo["timelength"] as? String) ?? "") ?? 0
                let albumInfo = item["album_info"] as? [String: Any]
                tracks.append(MusicTrack(
                    id: "\(audioId)_\(hash)",
                    source: "kg",
                    songId: audioId,
                    name: SdkCryptoUtils.decodeHtmlEntities((item["songname"] as? String) ?? ""),
                    singer: SdkCryptoUtils.decodeHtmlEntities((item["author_name"] as? String) ?? ""),
                    albumName: SdkCryptoUtils.decodeHtmlEntities((albumInfo?["album_name"] as? String) ?? ""),
                    albumId: albumInfo?["album_id"].map { String(describing: $0) }.flatMap { ($0.isEmpty || $0 == "0") ? nil : $0 },
                    interval: durMs > 0 ? formatPlayTime(Double(durMs) / 1000.0) : "",
                    durationSec: Double(durMs) / 1000.0,
                    img: Self.extractKgCover(item),
                    qualities: quals,
                    hash: hash
                ))
            }
        }
        return tracks
    }

    public func getLyric(track: MusicTrack) async throws -> LyricInfo {
        guard let hash = track.hash ?? track.qualities.first(where: { !($0.hash?.isEmpty ?? true) })?.hash else {
            throw MusicSdkError.requestFailed("Missing kg hash")
        }
        let timeMs = max(0, Int64((track.durationSec > 0 ? track.durationSec : parseIntervalToSeconds(track.interval)) * 1000.0))
        let searchURL = "http://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=\(SdkCryptoUtils.urlEncode(track.name))&hash=\(hash)&timelength=\(timeMs)&lrctxt=1"
        let searchResp = try await SdkHttp.getText(url: searchURL, headers: Self.lyricHeaders)
        guard let sd = searchResp.body.data(using: .utf8),
              let sObj = try JSONSerialization.jsonObject(with: sd) as? [String: Any],
              let cand = (sObj["candidates"] as? [[String: Any]])?.first,
              let lid = cand["id"] as? String,
              let accessKey = cand["accesskey"] as? String else {
            throw MusicSdkError.emptyLyric
        }
        let isKrc = (cand["krctype"] as? NSNumber)?.intValue == 1 && (cand["contenttype"] as? NSNumber)?.intValue != 1
        let fmt = isKrc ? "krc" : "lrc"
        let dlURL = "http://lyrics.kugou.com/download?ver=1&client=pc&id=\(lid)&accesskey=\(accessKey)&fmt=\(fmt)&charset=utf8"
        let dlResp = try await SdkHttp.getText(url: dlURL, headers: Self.lyricHeaders)
        guard let dd = dlResp.body.data(using: .utf8),
              let dlObj = try JSONSerialization.jsonObject(with: dd) as? [String: Any],
              let content = dlObj["content"] as? String, !content.isEmpty else {
            throw MusicSdkError.emptyLyric
        }
        if (dlObj["fmt"] as? String) == "krc" {
            let decoded = KgCrypto.decodeKrcLyric(content)
            return KgCrypto.parseKrcLyric(decoded)
        }
        guard let raw = SdkCryptoUtils.decodeBase64Tolerant(content) else { throw MusicSdkError.emptyLyric }
        return LyricInfo(lyric: String(decoding: raw, as: UTF8.self))
    }

    // MARK: - Helpers

    private static func joinKey(_ arr: [[String: Any]]?, key: String) -> String {
        guard let arr else { return "" }
        return arr.compactMap { ($0[key] as? String)?.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
            .map { SdkCryptoUtils.decodeHtmlEntities($0) }
            .joined(separator: "、")
    }

    private static func normalizeKgCover(_ raw: String?, size: Int = 400) -> String? {
        guard let trimmed = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
              trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://") else { return nil }
        return trimmed
            .replacingOccurrences(of: "{size}", with: String(size))
            .replacingOccurrences(of: "http://imge.kugou.com/", with: "https://imge.kugou.com/")
            .replacingOccurrences(of: "http://singerimg.kugou.com/", with: "https://singerimg.kugou.com/")
    }

    private static func extractKgCover(_ obj: [String: Any], size: Int = 400) -> String? {
        let candidates: [String?] = [
            obj["Image"] as? String,
            obj["album_sizable_cover"] as? String,
            (obj["album_info"] as? [String: Any])?["sizable_cover"] as? String,
            (obj["trans_param"] as? [String: Any])?["union_cover"] as? String,
            obj["img"] as? String,
            obj["imgurl"] as? String,
        ]
        for c in candidates {
            if let url = normalizeKgCover(c, size: size) { return url }
        }
        return nil
    }

    public static func parseSearchTrack(_ raw: [String: Any]) -> MusicTrack? {
        let hash = ((raw["FileHash"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
        let audioId = raw["Audioid"].map { String(describing: $0).trimmingCharacters(in: .whitespaces) } ?? ""
        guard !hash.isEmpty, !audioId.isEmpty else { return nil }
        var quals: [QualityInfo] = []
        if let f = (raw["FileSize"] as? NSNumber)?.int64Value, f > 0 { quals.append(QualityInfo(type: "128k", size: formatFileSize(f), hash: hash)) }
        if let f = (raw["HQFileSize"] as? NSNumber)?.int64Value, f > 0, let h = raw["HQFileHash"] as? String, !h.isEmpty { quals.append(QualityInfo(type: "320k", size: formatFileSize(f), hash: h)) }
        if let f = (raw["SQFileSize"] as? NSNumber)?.int64Value, f > 0, let h = raw["SQFileHash"] as? String, !h.isEmpty { quals.append(QualityInfo(type: "flac", size: formatFileSize(f), hash: h)) }
        if let f = (raw["ResFileSize"] as? NSNumber)?.int64Value, f > 0, let h = raw["ResFileHash"] as? String, !h.isEmpty { quals.append(QualityInfo(type: "flac24bit", size: formatFileSize(f), hash: h)) }
        let oriName = (raw["OriSongName"] as? String) ?? ""
        let suffix = (raw["Suffix"] as? String) ?? ""
        let fullName = suffix.isEmpty ? oriName : "\(oriName) \(suffix)"
        let durSec = (raw["Duration"] as? NSNumber)?.intValue ?? 0
        return MusicTrack(
            id: "\(audioId)_\(hash)",
            source: "kg",
            songId: audioId,
            name: SdkCryptoUtils.decodeHtmlEntities(fullName),
            singer: joinKey(raw["Singers"] as? [[String: Any]], key: "name"),
            albumName: SdkCryptoUtils.decodeHtmlEntities((raw["AlbumName"] as? String) ?? ""),
            albumId: raw["AlbumID"].map { String(describing: $0) }.flatMap { ($0.isEmpty || $0 == "0") ? nil : $0 },
            interval: durSec > 0 ? formatPlayTime(Double(durSec)) : "",
            durationSec: Double(durSec),
            img: extractKgCover(raw),
            qualities: quals,
            hash: hash
        )
    }

    public static func parseMobileSearchTrack(_ raw: [String: Any]) -> MusicTrack? {
        let hash = ((raw["hash"] as? String) ?? "").trimmingCharacters(in: .whitespaces)
        let aaId = raw["album_audio_id"].map { String(describing: $0).trimmingCharacters(in: .whitespaces) }
        let audioId = (aaId.flatMap { ($0.isEmpty || $0 == "0") ? nil : $0 })
            ?? (raw["audio_id"].map { String(describing: $0).trimmingCharacters(in: .whitespaces) } ?? "")
        guard !hash.isEmpty, !audioId.isEmpty else { return nil }
        var quals: [QualityInfo] = []
        if let f = (raw["filesize"] as? NSNumber)?.int64Value, f > 0 { quals.append(QualityInfo(type: "128k", size: formatFileSize(f), hash: hash)) }
        if let f = (raw["320filesize"] as? NSNumber)?.int64Value, f > 0, let h = raw["320hash"] as? String, !h.isEmpty { quals.append(QualityInfo(type: "320k", size: formatFileSize(f), hash: h)) }
        if let f = (raw["sqfilesize"] as? NSNumber)?.int64Value, f > 0, let h = raw["sqhash"] as? String, !h.isEmpty { quals.append(QualityInfo(type: "flac", size: formatFileSize(f), hash: h)) }
        if let f = (raw["filesize_high"] as? NSNumber)?.int64Value, f > 0, let h = raw["hash_high"] as? String, !h.isEmpty { quals.append(QualityInfo(type: "flac24bit", size: formatFileSize(f), hash: h)) }
        let durSec = (raw["duration"] as? NSNumber)?.intValue ?? 0
        let rawName = ((raw["songname_original"] as? String).flatMap { $0.isEmpty ? nil : $0 }) ?? ((raw["songname"] as? String) ?? "")
        return MusicTrack(
            id: "\(audioId)_\(hash)",
            source: "kg",
            songId: audioId,
            name: SdkCryptoUtils.decodeHtmlEntities(rawName),
            singer: SdkCryptoUtils.decodeHtmlEntities((raw["singername"] as? String) ?? ""),
            albumName: SdkCryptoUtils.decodeHtmlEntities((raw["album_name"] as? String) ?? ""),
            albumId: raw["album_id"].map { String(describing: $0) }.flatMap { ($0.isEmpty || $0 == "0") ? nil : $0 },
            interval: durSec > 0 ? formatPlayTime(Double(durSec)) : "",
            durationSec: Double(durSec),
            img: extractKgCover(raw),
            qualities: quals,
            hash: hash
        )
    }
}
