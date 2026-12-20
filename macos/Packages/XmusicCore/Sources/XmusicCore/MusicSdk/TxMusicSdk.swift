import Foundation

/// Pure-Swift QQ Music (`tx`) SDK matching Android `TxMusicSdk.kt`.
public actor TxMusicSdk: MusicPlatformSdk {
    public nonisolated let sourceId = "tx"

    private static let qqSignUA = "QQMusic 14090508(android 12)"
    private static let winUA = "Mozilla/5.0 (compatible; MSIE 9.0; Windows NT 6.1; WOW64; Trident/5.0)"
    private static let lineTimeRegex = try! NSRegularExpression(pattern: #"^\[(\d+),\d+]"#)
    private static let lineTime2Regex = try! NSRegularExpression(pattern: #"^\[([\d:.]+)]"#)
    private static let wordTimeRegex = try! NSRegularExpression(pattern: #"\(\d+,\d+\)"#)
    private static let wordTimeAllRegex = try! NSRegularExpression(pattern: #"\((\d+),(\d+)\)"#)

    public static let leaderboards: [LeaderboardItem] = [
        ("4", "流行指数榜"), ("26", "热歌榜"), ("27", "新歌榜"), ("62", "飙升榜"),
        ("58", "说唱榜"), ("57", "喜力电音榜"), ("28", "网络歌曲榜"), ("5", "内地榜"),
        ("3", "欧美榜"), ("59", "香港地区榜"), ("16", "韩国榜"), ("29", "影视金曲榜"),
        ("17", "日本榜"), ("52", "腾讯音乐人原创榜"), ("65", "国风热歌榜"), ("72", "动漫音乐榜"),
    ].map { LeaderboardItem(id: "tx__\($0.0)", name: $0.1, bangId: $0.0, source: "tx") }

    private var numericSongIdCache: [String: String] = [:]

    public init() {}

    public nonisolated func getLeaderboards() -> [LeaderboardItem] { Self.leaderboards }

    public func getLeaderboardDetail(bangId: String, page: Int = 1) async throws -> LeaderboardDetailResult {
        let cleanId = bangId.hasPrefix("tx__") ? String(bangId.dropFirst(4)) : bangId
        let topId = Int(cleanId) ?? 26
        let limit = 300
        let payloadObj: [String: Any] = [
            "toplist": [
                "module": "musicToplist.ToplistInfoServer",
                "method": "GetDetail",
                "param": ["topid": topId, "num": limit],
            ],
            "comm": ["uin": 0, "format": "json", "ct": 20, "cv": 1859],
        ]
        let payload = String(decoding: try JSONSerialization.data(withJSONObject: payloadObj), as: UTF8.self)
        let resp = try await SdkHttp.postJSON(url: "https://u.y.qq.com/cgi-bin/musicu.fcg", jsonBody: payload, headers: ["User-Agent": Self.winUA])
        guard let d = resp.body.data(using: .utf8),
              let body = try JSONSerialization.jsonObject(with: d) as? [String: Any],
              (body["code"] as? NSNumber)?.intValue == 0 else {
            throw MusicSdkError.requestFailed("QQ Music chart failed")
        }
        let arr = ((body["toplist"] as? [String: Any])?["data"] as? [String: Any])?["songInfoList"] as? [[String: Any]] ?? []
        let tracks = arr.compactMap { Self.parseTrackItem($0) }
        return LeaderboardDetailResult(source: "tx", list: tracks, total: tracks.count, page: 1, limit: limit)
    }

    public func getSongLists(sortId: String = "hot", tagId: String = "", page: Int = 1) async throws -> SongListPageResult {
        let limit = 36
        let cleanTag = tagId.trimmingCharacters(in: .whitespaces)
        if cleanTag.isEmpty && (sortId == "hot" || sortId == "recommend" || sortId == "-1") {
            let dataObj: [String: Any] = [
                "comm": ["cv": 1602, "ct": 20],
                "playlist": [
                    "module": "music.playlist.PlaylistSquare",
                    "method": "GetRecommendWhole",
                    "param": ["IsReqFeed": true, "FeedReq": ["From": max(0, page - 1) * limit, "Size": limit]],
                ],
            ]
            let dataStr = String(decoding: try JSONSerialization.data(withJSONObject: dataObj), as: UTF8.self)
            let url = "https://u.y.qq.com/cgi-bin/musicu.fcg?loginUin=0&hostUin=0&format=json&inCharset=utf-8&outCharset=utf-8&notice=0&platform=wk_v15.json&needNewCode=0&data=\(SdkCryptoUtils.urlEncode(dataStr))"
            let resp = try await SdkHttp.getText(url: url)
            guard let d = resp.body.data(using: .utf8),
                  let body = try JSONSerialization.jsonObject(with: d) as? [String: Any],
                  (body["code"] as? NSNumber)?.intValue == 0 else {
                throw MusicSdkError.requestFailed("Failed to load tx recommend lists")
            }
            let feed = ((body["playlist"] as? [String: Any])?["data"] as? [String: Any])?["FeedRsp"] as? [String: Any] ?? [:]
            let arr = feed["List"] as? [[String: Any]] ?? []
            let items: [SongListItem] = arr.compactMap { elem in
                guard let basic = (elem["Playlist"] as? [String: Any])?["basic"] as? [String: Any] else { return nil }
                let cover = basic["cover"] as? [String: Any]
                let img = (cover?["medium_url"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? (cover?["default_url"] as? String)
                return SongListItem(
                    id: basic["tid"].map { String(describing: $0) } ?? "",
                    name: SdkCryptoUtils.decodeHtmlEntities((basic["title"] as? String) ?? ""),
                    author: SdkCryptoUtils.decodeHtmlEntities(((basic["creator"] as? [String: Any])?["nick"] as? String) ?? ""),
                    img: img,
                    playCount: formatPlayCount((basic["play_cnt"] as? NSNumber)?.int64Value ?? 0),
                    total: (basic["song_cnt"] as? NSNumber)?.intValue ?? 0,
                    desc: SdkCryptoUtils.decodeHtmlEntities((basic["desc"] as? String) ?? "").replacingOccurrences(of: "<br>", with: "\n"),
                    source: "tx"
                )
            }
            return SongListPageResult(list: items, total: (feed["FromLimit"] as? NSNumber)?.intValue ?? items.count, page: page, limit: limit, source: "tx")
        }
        let catNum = Int(cleanTag) ?? (sortId == "new" ? 2 : 3)
        let dataObj: [String: Any] = [
            "comm": ["cv": 1602, "ct": 20],
            "playlist": [
                "method": "get_category_content",
                "module": "playlist.PlayListCategoryServer",
                "param": ["titleid": catNum, "caller": "0", "category_id": catNum, "size": limit, "page": max(0, page - 1), "use_page": 1],
            ],
        ]
        let dataStr = String(decoding: try JSONSerialization.data(withJSONObject: dataObj), as: UTF8.self)
        let url = "https://u.y.qq.com/cgi-bin/musicu.fcg?loginUin=0&hostUin=0&format=json&inCharset=utf-8&outCharset=utf-8&notice=0&platform=wk_v15.json&needNewCode=0&data=\(SdkCryptoUtils.urlEncode(dataStr))"
        let resp = try await SdkHttp.getText(url: url)
        guard let d = resp.body.data(using: .utf8),
              let body = try JSONSerialization.jsonObject(with: d) as? [String: Any],
              (body["code"] as? NSNumber)?.intValue == 0 else {
            throw MusicSdkError.requestFailed("Failed to load tx category lists")
        }
        let content = ((body["playlist"] as? [String: Any])?["data"] as? [String: Any])?["content"] as? [String: Any] ?? [:]
        let arr = content["v_item"] as? [[String: Any]] ?? []
        let items: [SongListItem] = arr.compactMap { elem in
            guard let basic = elem["basic"] as? [String: Any] else { return nil }
            let cover = basic["cover"] as? [String: Any]
            let img = (cover?["medium_url"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? (cover?["default_url"] as? String)
            return SongListItem(
                id: basic["tid"].map { String(describing: $0) } ?? "",
                name: SdkCryptoUtils.decodeHtmlEntities((basic["title"] as? String) ?? ""),
                author: SdkCryptoUtils.decodeHtmlEntities(((basic["creator"] as? [String: Any])?["nick"] as? String) ?? ""),
                img: img,
                playCount: formatPlayCount((basic["play_cnt"] as? NSNumber)?.int64Value ?? 0),
                desc: SdkCryptoUtils.decodeHtmlEntities((basic["desc"] as? String) ?? "").replacingOccurrences(of: "<br>", with: "\n"),
                source: "tx"
            )
        }
        return SongListPageResult(list: items, total: items.count, page: page, limit: limit, source: "tx")
    }

    public func getSongListDetail(id: String, page: Int = 1) async throws -> SongListDetailResult {
        let cleanId = id.trimmingCharacters(in: .whitespacesAndNewlines)
        let headers = ["Origin": "https://y.qq.com", "Referer": "https://y.qq.com/n/yqq/playsquare/\(cleanId).html"]
        let url = "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1&onlysong=0&new_format=1&disstid=\(cleanId)&loginUin=0&hostUin=0&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0"
        let resp = try await SdkHttp.getText(url: url, headers: headers)
        if let d = resp.body.data(using: .utf8),
           let body = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
           (body["code"] as? NSNumber)?.intValue == 0,
           (body["subcode"] as? NSNumber)?.intValue == 0,
           let cdlist = (body["cdlist"] as? [[String: Any]])?.first {
            let arr = cdlist["songlist"] as? [[String: Any]] ?? []
            let tracks = arr.compactMap { Self.parseTrackItem($0) }
            return SongListDetailResult(
                list: tracks,
                page: 1,
                limit: tracks.count + 1,
                total: tracks.count,
                source: "tx",
                info: SongListDetailInfo(
                    name: SdkCryptoUtils.decodeHtmlEntities((cdlist["dissname"] as? String) ?? ""),
                    img: (cdlist["logo"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                    desc: SdkCryptoUtils.decodeHtmlEntities((cdlist["desc"] as? String) ?? "").replacingOccurrences(of: "<br>", with: "\n"),
                    author: (cdlist["nickname"] as? String) ?? "",
                    playCount: formatPlayCount((cdlist["visitnum"] as? NSNumber)?.int64Value ?? 0)
                )
            )
        }
        throw MusicSdkError.requestFailed("Failed to load tx playlist detail")
    }

    public func searchMusic(keyword: String, page: Int = 1, limit: Int = 30) async throws -> SearchMusicResult {
        let safePage = max(1, page)
        let safeLimit = min(max(1, limit), 50)
        var lastErr: Error?

        for _ in 0..<4 {
            try Task.checkCancellation()
            do {
                let payloadObj: [String: Any] = [
                    "comm": [
                        "_channelid": "0",
                        "_os_version": "6.2.9200-2",
                        "ct": "19",
                        "cv": "2151",
                        "guid": "1F70E520B2EAA7D25E11760783C53CA9",
                        "patch": "118",
                        "psrf_access_token_expiresAt": 0,
                        "psrf_qqaccess_token": "",
                        "psrf_qqopenid": "",
                        "psrf_qqunionid": "",
                        "tmeAppID": "qqmusic",
                        "tmeLoginType": 0,
                        "uin": "0",
                        "wid": "7223299733393904640",
                    ],
                    "music.search.SearchCgiService": [
                        "module": "music.search.SearchCgiService",
                        "method": "DoSearchForQQMusicDesktop",
                        "param": [
                            "grp": 1,
                            "num_per_page": safeLimit,
                            "page_num": safePage,
                            "query": keyword,
                            "remoteplace": "txt.newclient.top",
                            "search_type": 0,
                            "searchid": Self.buildSearchId(),
                        ],
                    ],
                ]
                let data = try JSONSerialization.data(withJSONObject: payloadObj)
                let payload = String(decoding: data, as: UTF8.self)
                let root = try await signRequest(payload)
                let req = (root["music.search.SearchCgiService"] as? [String: Any]) ?? (root["req"] as? [String: Any])
                guard (root["code"] as? NSNumber)?.intValue == 0,
                      let req,
                      (req["code"] as? NSNumber)?.intValue == 0 else {
                    continue
                }
                let reqData = req["data"] as? [String: Any] ?? [:]
                let body = reqData["body"] as? [String: Any] ?? [:]
                let meta = reqData["meta"] as? [String: Any] ?? [:]
                let arr = (body["song"] as? [String: Any])?["list"] as? [[String: Any]] ?? []
                let tracks = arr.compactMap { Self.parseTrackItem($0) }
                let total = (meta["sum"] as? NSNumber)?.intValue ?? tracks.count
                let allPage = max(1, Int(ceil(Double(total) / Double(safeLimit))))
                return SearchMusicResult(source: "tx", list: tracks, total: total, page: safePage, limit: safeLimit, allPage: allPage)
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                lastErr = error
            }
        }
        throw lastErr ?? MusicSdkError.requestFailed("QQ Music search failed")
    }

    public func getLyric(track: MusicTrack) async throws -> LyricInfo {
        let idStr = try await resolveNumericSongId(track)
        guard let numSongId = Int64(idStr) else {
            throw MusicSdkError.requestFailed("Invalid tx songId")
        }
        let payloadObj: [String: Any] = [
            "comm": ["ct": "19", "cv": "1859", "uin": "0"],
            "req": [
                "method": "GetPlayLyricInfo",
                "module": "music.musichallSong.PlayLyricInfo",
                "param": [
                    "format": "json", "crypt": 1, "ct": 19, "cv": 1873,
                    "interval": 0, "lrc_t": 0, "qrc": 1, "qrc_t": 0,
                    "roma": 1, "roma_t": 0, "songID": numSongId,
                    "trans": 1, "trans_t": 0, "type": -1,
                ],
            ],
        ]
        let payload = String(decoding: try JSONSerialization.data(withJSONObject: payloadObj), as: UTF8.self)
        let resp = try await SdkHttp.postJSON(
            url: "https://u.y.qq.com/cgi-bin/musicu.fcg",
            jsonBody: payload,
            headers: [
                "Referer": "https://y.qq.com",
                "User-Agent": "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/86.0.4240.198 Safari/537.36",
            ]
        )
        guard let rootData = resp.body.data(using: .utf8),
              let body = try JSONSerialization.jsonObject(with: rootData) as? [String: Any],
              (body["code"] as? NSNumber)?.intValue == 0,
              let req = body["req"] as? [String: Any],
              (req["code"] as? NSNumber)?.intValue == 0,
              let data = req["data"] as? [String: Any] else {
            throw MusicSdkError.requestFailed("Get TX lyric failed")
        }
        let info = Self.parseQrcXmlLyric(
            rawLrc: QrcDecoder.decrypt(data["lyric"] as? String),
            rawTlrc: QrcDecoder.decrypt(data["trans"] as? String),
            rawRlrc: QrcDecoder.decrypt(data["roma"] as? String)
        )
        if info.lyric.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            throw MusicSdkError.emptyLyric
        }
        return info
    }

    private func signRequest(_ payloadJSON: String) async throws -> [String: Any] {
        let sign = TxCrypto.zzcSign(payloadJSON)
        let resp = try await SdkHttp.postJSON(
            url: "https://u.y.qq.com/cgi-bin/musics.fcg?sign=\(sign)",
            jsonBody: payloadJSON,
            headers: ["User-Agent": Self.qqSignUA]
        )
        guard let data = resp.body.data(using: .utf8),
              let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw MusicSdkError.requestFailed("Invalid JSON from QQ Music")
        }
        return obj
    }

    private func resolveNumericSongId(_ track: MusicTrack) async throws -> String {
        if let txSongId = track.txSongId, let n = Int64(txSongId), n > 0 {
            return txSongId
        }
        if let cached = numericSongIdCache[track.songId] {
            return cached
        }
        let payloadObj: [String: Any] = [
            "comm": ["ct": "19", "cv": "1859", "uin": "0"],
            "req": [
                "module": "music.pf_song_detail_svr",
                "method": "get_song_detail_yqq",
                "param": ["song_type": 0, "song_mid": track.songId],
            ],
        ]
        let payload = String(decoding: try JSONSerialization.data(withJSONObject: payloadObj), as: UTF8.self)
        let resp = try await SdkHttp.postJSON(
            url: "https://u.y.qq.com/cgi-bin/musicu.fcg",
            jsonBody: payload,
            headers: ["User-Agent": Self.winUA]
        )
        guard let data = resp.body.data(using: .utf8),
              let body = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let idVal = (((body["req"] as? [String: Any])?["data"] as? [String: Any])?["track_info"] as? [String: Any])?["id"] else {
            throw MusicSdkError.requestFailed("Failed to resolve QQ song numeric id")
        }
        let idStr = String(describing: idVal)
        guard let n = Int64(idStr), n > 0 else {
            throw MusicSdkError.requestFailed("Invalid QQ song numeric id")
        }
        numericSongIdCache[track.songId] = idStr
        return idStr
    }

    private static func buildSearchId() -> String {
        let hexChars = Array("0123456789ABCDEF")
        let hex = String((0..<32).map { _ in hexChars[Int.random(in: 0..<16)] })
        return hex + String(format: "%05d", Int.random(in: 0...99_999))
    }

    // MARK: - Parsers (tested directly against Android fixtures)

    public static func parseTrackItem(_ item: [String: Any]) -> MusicTrack? {
        guard let file = item["file"] as? [String: Any],
              let mediaMid = (file["media_mid"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !mediaMid.isEmpty,
              let mid = (item["mid"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !mid.isEmpty else {
            return nil
        }

        var quals: [QualityInfo] = []
        if let s128 = (file["size_128mp3"] as? NSNumber)?.int64Value, s128 > 0 {
            quals.append(QualityInfo(type: "128k", size: formatFileSize(s128)))
        }
        if let s320 = (file["size_320mp3"] as? NSNumber)?.int64Value, s320 > 0 {
            quals.append(QualityInfo(type: "320k", size: formatFileSize(s320)))
        }
        if let sFlac = (file["size_flac"] as? NSNumber)?.int64Value, sFlac > 0 {
            quals.append(QualityInfo(type: "flac", size: formatFileSize(sFlac)))
        }
        if let sHi = (file["size_hires"] as? NSNumber)?.int64Value, sHi > 0 {
            quals.append(QualityInfo(type: "flac24bit", size: formatFileSize(sHi)))
        }

        let album = item["album"] as? [String: Any]
        let albumName = SdkCryptoUtils.decodeHtmlEntities((album?["name"] as? String) ?? "")
        let albumMid = (album?["mid"] as? String) ?? ""
        let singersArr = item["singer"] as? [[String: Any]] ?? []
        let singer = singersArr.compactMap { ($0["name"] as? String)?.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
            .map { SdkCryptoUtils.decodeHtmlEntities($0) }
            .joined(separator: "、")
        let firstSingerMid = (singersArr.first?["mid"] as? String) ?? ""
        let imgUrl: String?
        if albumMid.isEmpty || albumMid == "空" {
            imgUrl = firstSingerMid.isEmpty ? nil : "https://y.gtimg.cn/music/photo_new/T001R500x500M000\(firstSingerMid).jpg"
        } else {
            imgUrl = "https://y.gtimg.cn/music/photo_new/T002R500x500M000\(albumMid).jpg"
        }
        let durSec = (item["interval"] as? NSNumber)?.intValue ?? 0
        let txSongId = item["id"].flatMap { val -> String? in
            if val is NSNull { return nil }
            let s = String(describing: val)
            return s.isEmpty ? nil : s
        }

        return MusicTrack(
            id: "tx_\(mid)",
            source: "tx",
            songId: mid,
            name: SdkCryptoUtils.decodeHtmlEntities((item["title"] as? String) ?? ""),
            singer: singer,
            albumName: albumName,
            albumId: albumMid.isEmpty ? nil : albumMid,
            interval: durSec > 0 ? formatPlayTime(Double(durSec)) : "",
            durationSec: Double(durSec),
            img: imgUrl,
            qualities: quals,
            strMediaMid: mediaMid,
            albumMid: albumMid,
            txSongId: txSongId
        )
    }

    public static func parseQrcXmlLyric(rawLrc: String?, rawTlrc: String?, rawRlrc: String?) -> LyricInfo {
        func msFormat(_ timeMs: Int64) -> String {
            let ms = timeMs % 1000
            let secTotal = timeMs / 1000
            return String(format: "[%02lld:%02lld.%03lld]", secTotal / 60, secTotal % 60, ms)
        }

        func removeTag(_ str: String) -> String {
            let strippedPrefix = str.replacingOccurrences(
                of: #"^[\S\s]*?LyricContent=""#,
                with: "",
                options: .regularExpression
            )
            return strippedPrefix.replacingOccurrences(
                of: #""\s*/>[\S\s]*?$"#,
                with: "",
                options: .regularExpression
            )
        }

        func parseMain(_ text: String) -> (String, String) {
            let clean = text.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "\r", with: "")
            guard !clean.isEmpty else { return ("", "") }
            var lrcLines: [String] = []
            var lxLines: [String] = []
            for rawLine in clean.components(separatedBy: "\n") {
                let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
                guard let m = lineTimeRegex.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)),
                      let startR = Range(m.range(at: 1), in: line),
                      let fullR = Range(m.range, in: line),
                      let startMs = Int64(line[startR]) else {
                    if line.hasPrefix("[offset") {
                        lrcLines.append(line)
                        lxLines.append(line)
                    } else if lineTime2Regex.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)) != nil {
                        lrcLines.append(line)
                    }
                    continue
                }
                let startTag = msFormat(startMs)
                let words = String(line[fullR.upperBound...])
                let plain = wordTimeRegex.stringByReplacingMatches(
                    in: words,
                    range: NSRange(words.startIndex..., in: words),
                    withTemplate: ""
                )
                lrcLines.append(startTag + plain)

                let matches = wordTimeAllRegex.matches(in: words, range: NSRange(words.startIndex..., in: words))
                guard !matches.isEmpty else { continue }
                var parts: [String] = []
                var cursor = words.startIndex
                for wm in matches {
                    guard let wr = Range(wm.range, in: words) else { continue }
                    parts.append(String(words[cursor..<wr.lowerBound]))
                    cursor = wr.upperBound
                }
                var sb = startTag
                for (i, wm) in matches.enumerated() {
                    guard let wStartR = Range(wm.range(at: 1), in: words),
                          let wDurR = Range(wm.range(at: 2), in: words) else { continue }
                    let offsetMs = max(0, (Int64(words[wStartR]) ?? startMs) - startMs)
                    let durMs = Int64(words[wDurR]) ?? 0
                    let word = i < parts.count ? parts[i] : ""
                    sb += "<\(offsetMs),\(durMs)>\(word)"
                }
                lxLines.append(sb)
            }
            return (lrcLines.joined(separator: "\n"), lxLines.joined(separator: "\n"))
        }

        let (lyric, lxlyric): (String, String)
        if let rawLrc, !rawLrc.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            (lyric, lxlyric) = parseMain(removeTag(rawLrc))
        } else {
            (lyric, lxlyric) = ("", "")
        }
        let tlyric = rawTlrc?.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "\r", with: "") ?? ""
        let rlyric = rawRlrc.map { removeTag($0) }.map { parseMain($0).0 } ?? ""
        return LyricInfo(lyric: lyric, tlyric: tlyric, rlyric: rlyric, lxlyric: lxlyric)
    }
}
