import Foundation

public struct QualityInfo: Codable, Hashable, Sendable {
    public var type: String
    public var size: String?
    public var hash: String?

    public init(type: String, size: String? = nil, hash: String? = nil) {
        self.type = type
        self.size = size
        self.hash = hash
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.type = try c.decodeIfPresent(String.self, forKey: .type) ?? ""
        self.size = try c.decodeIfPresent(String.self, forKey: .size)
        self.hash = try c.decodeIfPresent(String.self, forKey: .hash)
    }
}

public struct QualityBadge: Equatable, Sendable {
    public enum Tier: String, Sendable {
        case secondary
        case tertiary
    }

    public let text: String
    public let tier: Tier

    public init(text: String, tier: Tier) {
        self.text = text
        self.tier = tier
    }

    /// Unified quality badge mapping across all macOS UI surfaces:
    /// `128k` -> `SD`, `320k` -> `HQ`, `flac`/`ape`/`wav`/`alac` -> `SQ`, `flac24bit`/`flac32bit` -> `HR`.
    public static func from(rawType: String) -> QualityBadge? {
        let key = rawType.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !key.isEmpty else { return nil }
        switch key {
        case "flac24bit", "flac32bit", "hires", "hi-res", "hr", "master", "atmos", "dolby":
            return QualityBadge(text: "HR", tier: .secondary)
        case "flac", "ape", "wav", "alac", "aiff", "aif", "sq", "lossless":
            return QualityBadge(text: "SQ", tier: .secondary)
        case "320k", "aac", "hq", "high":
            return QualityBadge(text: "HQ", tier: .tertiary)
        case "128k", "mp3", "ogg", "opus", "m4a", "caf", "sd", "standard":
            return QualityBadge(text: "SD", tier: .tertiary)
        default:
            if key.contains("24bit") || key.contains("32bit") || key.contains("hires") {
                return QualityBadge(text: "HR", tier: .secondary)
            }
            if key.contains("flac") || key.contains("ape") || key.contains("wav") || key.contains("alac") {
                return QualityBadge(text: "SQ", tier: .secondary)
            }
            if key.contains("320") {
                return QualityBadge(text: "HQ", tier: .tertiary)
            }
            if key.contains("128") {
                return QualityBadge(text: "SD", tier: .tertiary)
            }
            return nil
        }
    }
}

public struct MusicTrack: Identifiable, Hashable, Codable, Sendable {
    public var id: String
    public var source: String
    public var songId: String
    public var name: String
    public var singer: String
    public var albumName: String
    public var albumId: String?
    public var interval: String
    public var durationSec: Double
    public var img: String?
    public var qualities: [QualityInfo]
    public var hash: String?
    public var strMediaMid: String?
    public var albumMid: String?
    public var txSongId: String?
    public var copyrightId: String?
    public var lrcUrl: String?
    public var mrcUrl: String?
    public var trcUrl: String?
    public var localFilePath: String?
    public var localExt: String?
    public var localLyric: String?

    public init(
        id: String,
        source: String,
        songId: String,
        name: String,
        singer: String,
        albumName: String,
        albumId: String? = nil,
        interval: String = "",
        durationSec: Double = 0.0,
        img: String? = nil,
        qualities: [QualityInfo] = [],
        hash: String? = nil,
        strMediaMid: String? = nil,
        albumMid: String? = nil,
        txSongId: String? = nil,
        copyrightId: String? = nil,
        lrcUrl: String? = nil,
        mrcUrl: String? = nil,
        trcUrl: String? = nil,
        localFilePath: String? = nil,
        localExt: String? = nil,
        localLyric: String? = nil
    ) {
        self.id = id
        self.source = source
        self.songId = songId
        self.name = name
        self.singer = singer
        self.albumName = albumName
        self.albumId = albumId
        self.interval = interval
        self.durationSec = durationSec
        self.img = img
        self.qualities = qualities
        self.hash = hash
        self.strMediaMid = strMediaMid
        self.albumMid = albumMid
        self.txSongId = txSongId
        self.copyrightId = copyrightId
        self.lrcUrl = lrcUrl
        self.mrcUrl = mrcUrl
        self.trcUrl = trcUrl
        self.localFilePath = localFilePath
        self.localExt = localExt
        self.localLyric = localLyric
    }

    /// Resilient decoder with safe field defaults so adding new properties in future releases
    /// never invalidates previously persisted playback recovery snapshots.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let decodedId = try c.decodeIfPresent(String.self, forKey: .id) ?? ""
        let decodedSource = try c.decodeIfPresent(String.self, forKey: .source) ?? ""
        let decodedSongId = try c.decodeIfPresent(String.self, forKey: .songId) ?? ""
        guard !decodedId.isEmpty || !decodedSongId.isEmpty else {
            throw DecodingError.dataCorruptedError(
                forKey: .id,
                in: c,
                debugDescription: "MusicTrack requires a non-empty id or songId"
            )
        }
        self.id = decodedId.isEmpty ? "\(decodedSource)_\(decodedSongId)" : decodedId
        self.source = decodedSource
        self.songId = decodedSongId
        self.name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        self.singer = try c.decodeIfPresent(String.self, forKey: .singer) ?? ""
        self.albumName = try c.decodeIfPresent(String.self, forKey: .albumName) ?? ""
        self.albumId = try c.decodeIfPresent(String.self, forKey: .albumId)
        self.interval = try c.decodeIfPresent(String.self, forKey: .interval) ?? ""
        self.durationSec = try c.decodeIfPresent(Double.self, forKey: .durationSec) ?? 0.0
        self.img = try c.decodeIfPresent(String.self, forKey: .img)
        self.qualities = try c.decodeIfPresent([QualityInfo].self, forKey: .qualities) ?? []
        self.hash = try c.decodeIfPresent(String.self, forKey: .hash)
        self.strMediaMid = try c.decodeIfPresent(String.self, forKey: .strMediaMid)
        self.albumMid = try c.decodeIfPresent(String.self, forKey: .albumMid)
        self.txSongId = try c.decodeIfPresent(String.self, forKey: .txSongId)
        self.copyrightId = try c.decodeIfPresent(String.self, forKey: .copyrightId)
        self.lrcUrl = try c.decodeIfPresent(String.self, forKey: .lrcUrl)
        self.mrcUrl = try c.decodeIfPresent(String.self, forKey: .mrcUrl)
        self.trcUrl = try c.decodeIfPresent(String.self, forKey: .trcUrl)
        self.localFilePath = try c.decodeIfPresent(String.self, forKey: .localFilePath)
        self.localExt = try c.decodeIfPresent(String.self, forKey: .localExt)
        self.localLyric = try c.decodeIfPresent(String.self, forKey: .localLyric)
    }

    public var isLocal: Bool {
        source == "local" || !(localFilePath?.isEmpty ?? true)
    }

    public func bestQualityBadge() -> QualityBadge? {
        let types = Set(qualities.map { $0.type.lowercased() })
        if types.contains("flac24bit") || types.contains("flac32bit") {
            return QualityBadge(text: "HR", tier: .secondary)
        } else if types.contains("flac") || types.contains("ape") || types.contains("wav") || types.contains("alac") {
            return QualityBadge(text: "SQ", tier: .secondary)
        } else if types.contains("320k") || types.contains("aac") {
            return QualityBadge(text: "HQ", tier: .tertiary)
        } else if types.contains("128k") || types.contains("mp3") || !types.isEmpty {
            return QualityBadge(text: "SD", tier: .tertiary)
        }
        return nil
    }

    /// Matches `toOldMusicInfo` schema expected by LX / Xmusic UserApi custom scripts.
    public func toLegacyUserApiDictionary() -> [String: Any] {
        var typesArr: [[String: Any]] = []
        var typesMap: [String: [String: Any]] = [:]
        for q in qualities {
            var entry: [String: Any] = [
                "type": q.type,
                "size": q.size ?? NSNull(),
            ]
            var mapEntry: [String: Any] = [
                "size": q.size ?? NSNull(),
            ]
            if let hash = q.hash, !hash.isEmpty {
                entry["hash"] = hash
                mapEntry["hash"] = hash
            }
            typesArr.append(entry)
            typesMap[q.type] = mapEntry
        }

        let songmidValue: Any
        if (source == "wy" || source == "kw"), let num = Int64(songId) {
            songmidValue = num
        } else {
            songmidValue = songId
        }

        var dict: [String: Any] = [
            "name": name,
            "singer": singer,
            "source": source,
            "songmid": songmidValue,
            "interval": interval,
            "albumName": albumName,
            "albumId": albumId ?? "",
            "img": img ?? "",
            "types": typesArr,
            "_types": typesMap,
            "typeUrl": [String: Any](),
        ]

        switch source {
        case "kg":
            dict["hash"] = hash ?? ""
        case "tx":
            dict["strMediaMid"] = strMediaMid ?? ""
            dict["albumMid"] = albumMid ?? ""
            if let txSongId, let txNum = Int64(txSongId) {
                dict["songId"] = txNum
            } else {
                dict["songId"] = txSongId ?? ""
            }
        case "mg":
            dict["copyrightId"] = copyrightId ?? ""
            dict["lrcUrl"] = lrcUrl ?? ""
            dict["mrcUrl"] = mrcUrl ?? ""
            dict["trcUrl"] = trcUrl ?? ""
        default:
            break
        }
        return dict
    }

    /// Matches Android v3 `playlist_tracks` JSON schema in `XmusicStorageEngine`.
    public func toStorageDictionary() -> [String: Any] {
        var qualitysArr: [[String: Any]] = []
        var qualitysMap: [String: [String: Any]] = [:]
        for q in qualities {
            var entry: [String: Any] = [
                "type": q.type,
                "size": q.size ?? NSNull(),
            ]
            var mapEntry: [String: Any] = [
                "size": q.size ?? NSNull(),
            ]
            if let hash = q.hash, !hash.isEmpty {
                entry["hash"] = hash
                mapEntry["hash"] = hash
            }
            qualitysArr.append(entry)
            qualitysMap[q.type] = mapEntry
        }

        var meta: [String: Any] = [
            "songId": songId,
            "albumName": albumName,
            "picUrl": img ?? NSNull(),
            "albumId": albumId ?? NSNull(),
            "qualitys": qualitysArr,
            "_qualitys": qualitysMap,
        ]

        switch source {
        case "kg":
            if let hash, !hash.isEmpty { meta["hash"] = hash }
        case "tx":
            if let strMediaMid, !strMediaMid.isEmpty { meta["strMediaMid"] = strMediaMid }
            if let albumMid, !albumMid.isEmpty { meta["albumMid"] = albumMid }
            if let txSongId, !txSongId.isEmpty { meta["id"] = txSongId }
        case "mg":
            if let copyrightId, !copyrightId.isEmpty { meta["copyrightId"] = copyrightId }
            if let lrcUrl, !lrcUrl.isEmpty { meta["lrcUrl"] = lrcUrl }
            if let mrcUrl, !mrcUrl.isEmpty { meta["mrcUrl"] = mrcUrl }
            if let trcUrl, !trcUrl.isEmpty { meta["trcUrl"] = trcUrl }
        default:
            break
        }

        if let localFilePath, !localFilePath.isEmpty { meta["filePath"] = localFilePath }
        if let localExt, !localExt.isEmpty { meta["ext"] = localExt }
        if let localLyric, !localLyric.isEmpty { meta["localLyric"] = localLyric }

        return [
            "id": id,
            "name": name,
            "singer": singer,
            "source": source,
            "interval": interval,
            "meta": meta,
        ]
    }

    public func toStorageJSONString() throws -> String {
        let data = try JSONSerialization.data(
            withJSONObject: toStorageDictionary(),
            options: [.sortedKeys]
        )
        return String(decoding: data, as: UTF8.self)
    }

    public static func fromStorageDictionary(_ obj: [String: Any]) -> MusicTrack? {
        guard let rawId = nonEmptyString(obj["id"]),
              let source = nonEmptyString(obj["source"]) else {
            return nil
        }
        let name = stringValue(obj["name"]) ?? ""
        let singer = stringValue(obj["singer"]) ?? ""
        let interval = stringValue(obj["interval"]) ?? ""
        let meta = obj["meta"] as? [String: Any]

        let prefix = "\(source)_"
        let fallbackSongId = rawId.hasPrefix(prefix) ? String(rawId.dropFirst(prefix.count)) : rawId
        let songId = nonEmptyString(meta?["songId"]) ?? fallbackSongId
        let albumName = stringValue(meta?["albumName"]) ?? ""
        let albumId = nonEmptyString(meta?["albumId"])
        let picUrl = nonEmptyString(meta?["picUrl"])

        var qualities: [QualityInfo] = []
        if let qArr = meta?["qualitys"] as? [[String: Any]] {
            for qObj in qArr {
                guard var qType = nonEmptyString(qObj["type"]) else { continue }
                if qType == "flac32bit" { qType = "flac24bit" }
                qualities.append(QualityInfo(
                    type: qType,
                    size: nonEmptyString(qObj["size"]),
                    hash: nonEmptyString(qObj["hash"])
                ))
            }
        } else if let qMap = meta?["_qualitys"] as? [String: [String: Any]] {
            for rawType in qMap.keys.sorted() {
                let qType = rawType == "flac32bit" ? "flac24bit" : rawType
                let qObj = qMap[rawType]
                qualities.append(QualityInfo(
                    type: qType,
                    size: nonEmptyString(qObj?["size"]),
                    hash: nonEmptyString(qObj?["hash"])
                ))
            }
        }

        return MusicTrack(
            id: rawId,
            source: source,
            songId: songId,
            name: name,
            singer: singer,
            albumName: albumName,
            albumId: albumId,
            interval: interval,
            durationSec: parseIntervalToSeconds(interval),
            img: picUrl,
            qualities: qualities,
            hash: nonEmptyString(meta?["hash"]),
            strMediaMid: nonEmptyString(meta?["strMediaMid"]),
            albumMid: nonEmptyString(meta?["albumMid"]),
            txSongId: nonEmptyString(meta?["id"]),
            copyrightId: nonEmptyString(meta?["copyrightId"]),
            lrcUrl: nonEmptyString(meta?["lrcUrl"]),
            mrcUrl: nonEmptyString(meta?["mrcUrl"]),
            trcUrl: nonEmptyString(meta?["trcUrl"]),
            localFilePath: nonEmptyString(meta?["filePath"]),
            localExt: nonEmptyString(meta?["ext"]),
            localLyric: nonEmptyString(meta?["localLyric"])
        )
    }

    public static func fromStorageJSONString(_ json: String) -> MusicTrack? {
        guard let data = json.data(using: .utf8),
              let dict = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return nil
        }
        return fromStorageDictionary(dict)
    }

    private static func stringValue(_ value: Any?) -> String? {
        guard let value, !(value is NSNull) else { return nil }
        if let str = value as? String { return str }
        if let num = value as? NSNumber {
            if CFGetTypeID(num) == CFBooleanGetTypeID() {
                return num.boolValue ? "true" : "false"
            }
            return num.stringValue
        }
        return String(describing: value)
    }

    private static func nonEmptyString(_ value: Any?) -> String? {
        guard let str = stringValue(value)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !str.isEmpty else {
            return nil
        }
        return str
    }
}

public struct LyricInfo: Equatable, Codable, Sendable {
    public var lyric: String
    public var tlyric: String
    public var rlyric: String
    public var lxlyric: String

    public init(lyric: String, tlyric: String = "", rlyric: String = "", lxlyric: String = "") {
        self.lyric = lyric
        self.tlyric = tlyric
        self.rlyric = rlyric
        self.lxlyric = lxlyric
    }
}

public struct SearchMusicResult: Equatable, Sendable {
    public let source: String
    public let list: [MusicTrack]
    public let total: Int
    public let page: Int
    public let limit: Int
    public let allPage: Int

    public init(source: String, list: [MusicTrack], total: Int, page: Int, limit: Int, allPage: Int) {
        self.source = source
        self.list = list
        self.total = total
        self.page = page
        self.limit = limit
        self.allPage = allPage
    }
}

public struct LeaderboardItem: Identifiable, Equatable, Sendable {
    public let id: String
    public let name: String
    public let bangId: String
    public let source: String

    public init(id: String, name: String, bangId: String, source: String) {
        self.id = id
        self.name = name
        self.bangId = bangId
        self.source = source
    }
}

public struct SongListItem: Identifiable, Equatable, Sendable {
    public let id: String
    public let name: String
    public let author: String
    public let img: String?
    public let playCount: String?
    public let time: String
    public let total: Int
    public let desc: String?
    public let source: String

    public init(
        id: String,
        name: String,
        author: String,
        img: String? = nil,
        playCount: String? = nil,
        time: String = "",
        total: Int = 0,
        desc: String? = nil,
        source: String
    ) {
        self.id = id
        self.name = name
        self.author = author
        self.img = img
        self.playCount = playCount
        self.time = time
        self.total = total
        self.desc = desc
        self.source = source
    }
}

public struct LeaderboardDetailResult: Equatable, Sendable {
    public let source: String
    public let list: [MusicTrack]
    public let total: Int
    public let page: Int
    public let limit: Int

    public init(source: String, list: [MusicTrack], total: Int, page: Int, limit: Int) {
        self.source = source
        self.list = list
        self.total = total
        self.page = page
        self.limit = limit
    }
}

public struct SongListPageResult: Equatable, Sendable {
    public let list: [SongListItem]
    public let total: Int
    public let page: Int
    public let limit: Int
    public let source: String

    public init(list: [SongListItem], total: Int, page: Int, limit: Int, source: String) {
        self.list = list
        self.total = total
        self.page = page
        self.limit = limit
        self.source = source
    }
}

public struct SongListDetailInfo: Equatable, Sendable {
    public let name: String
    public let img: String?
    public let desc: String?
    public let author: String
    public let playCount: String?

    public init(name: String, img: String? = nil, desc: String? = nil, author: String = "", playCount: String? = nil) {
        self.name = name
        self.img = img
        self.desc = desc
        self.author = author
        self.playCount = playCount
    }
}

public struct SongListDetailResult: Equatable, Sendable {
    public let list: [MusicTrack]
    public let page: Int
    public let limit: Int
    public let total: Int
    public let source: String
    public let info: SongListDetailInfo

    public init(list: [MusicTrack], page: Int, limit: Int, total: Int, source: String, info: SongListDetailInfo) {
        self.list = list
        self.page = page
        self.limit = limit
        self.total = total
        self.source = source
        self.info = info
    }
}

public struct SongListTag: Identifiable, Equatable, Sendable {
    public let id: String
    public let name: String
    public let parentId: String
    public let parentName: String
    public let source: String

    public init(id: String, name: String, parentId: String = "", parentName: String = "", source: String) {
        self.id = id
        self.name = name
        self.parentId = parentId
        self.parentName = parentName
        self.source = source
    }
}

public struct SongListTagGroup: Equatable, Sendable {
    public let name: String
    public let list: [SongListTag]
    public let source: String

    public init(name: String, list: [SongListTag], source: String) {
        self.name = name
        self.list = list
        self.source = source
    }
}

public struct SongListTagsResult: Equatable, Sendable {
    public let tags: [SongListTagGroup]
    public let hotTags: [SongListTag]
    public let source: String

    public init(tags: [SongListTagGroup], hotTags: [SongListTag], source: String) {
        self.tags = tags
        self.hotTags = hotTags
        self.source = source
    }
}

public struct CommentItem: Identifiable, Equatable, Sendable {
    public let id: String
    public let text: String
    public let timeMs: Int64
    public let timeStr: String
    public let location: String?
    public let userName: String
    public let avatar: String?
    public let likedCount: Int?
    public let reply: [CommentItem]

    public init(
        id: String,
        text: String,
        timeMs: Int64,
        timeStr: String,
        location: String? = nil,
        userName: String,
        avatar: String? = nil,
        likedCount: Int? = nil,
        reply: [CommentItem] = []
    ) {
        self.id = id
        self.text = text
        self.timeMs = timeMs
        self.timeStr = timeStr
        self.location = location
        self.userName = userName
        self.avatar = avatar
        self.likedCount = likedCount
        self.reply = reply
    }
}

public struct CommentPageResult: Equatable, Sendable {
    public let source: String
    public let comments: [CommentItem]
    public let total: Int
    public let page: Int
    public let limit: Int
    public let maxPage: Int

    public init(source: String, comments: [CommentItem], total: Int, page: Int, limit: Int, maxPage: Int) {
        self.source = source
        self.comments = comments
        self.total = total
        self.page = page
        self.limit = limit
        self.maxPage = maxPage
    }
}

public struct TxTrackRelationResult: Equatable, Sendable {
    public let similarSongs: [MusicTrack]
    public let relatedPlaylists: [SongListItem]

    public init(similarSongs: [MusicTrack], relatedPlaylists: [SongListItem]) {
        self.similarSongs = similarSongs
        self.relatedPlaylists = relatedPlaylists
    }
}

public struct SourcesBundleInfo: Equatable, Sendable {
    public let version: String
    public let abiVersion: UInt32
    public let sha256: String
    public let isBuiltin: Bool
    public let loadedAtMs: Int64

    public init(version: String, abiVersion: UInt32, sha256: String, isBuiltin: Bool, loadedAtMs: Int64) {
        self.version = version
        self.abiVersion = abiVersion
        self.sha256 = sha256
        self.isBuiltin = isBuiltin
        self.loadedAtMs = loadedAtMs
    }
}

public enum HotUpdateStatus: Equatable, Sendable {
    case upToDate
    case updated
    case rolledBack
    case disabled
}

public struct HotUpdateOutcome: Equatable, Sendable {
    public let status: HotUpdateStatus
    public let activeVersion: String
    public let message: String

    public init(status: HotUpdateStatus, activeVersion: String, message: String) {
        self.status = status
        self.activeVersion = activeVersion
        self.message = message
    }
}

public protocol MusicPlatformSdk: Sendable {
    var sourceId: String { get }
    func searchMusic(keyword: String, page: Int, limit: Int) async throws -> SearchMusicResult
    func getHotSearch() async throws -> [String]
    func getSearchTips(keyword: String) async throws -> [String]
    func getLeaderboards() -> [LeaderboardItem]
    func getLeaderboardDetail(bangId: String, page: Int) async throws -> LeaderboardDetailResult
    func getSongListTags() async throws -> SongListTagsResult
    func getSongLists(sortId: String, tagId: String, page: Int) async throws -> SongListPageResult
    func getSongListDetail(id: String, page: Int) async throws -> SongListDetailResult
    func searchSongLists(keyword: String, page: Int, limit: Int) async throws -> SongListPageResult
    func getLyric(track: MusicTrack) async throws -> LyricInfo
    func getComments(track: MusicTrack, page: Int, limit: Int) async throws -> CommentPageResult
    func getHotComments(track: MusicTrack, page: Int, limit: Int) async throws -> CommentPageResult
    func getPicUrl(track: MusicTrack) async throws -> String?
}

public func formatPlayTime(_ seconds: Double) -> String {
    guard seconds.isFinite, seconds > 0.0 else { return "00:00" }
    let totalSec = Int(seconds)
    let mins = totalSec / 60
    let secs = totalSec % 60
    return String(format: "%02d:%02d", mins, secs)
}

public func parseIntervalToSeconds(_ interval: String) -> Double {
    let trimmed = interval.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !trimmed.isEmpty else { return 0.0 }
    let parts = trimmed.split(separator: ":")
    switch parts.count {
    case 2:
        return (Double(parts[0]) ?? 0.0) * 60.0 + (Double(parts[1]) ?? 0.0)
    case 3:
        return (Double(parts[0]) ?? 0.0) * 3600.0
            + (Double(parts[1]) ?? 0.0) * 60.0
            + (Double(parts[2]) ?? 0.0)
    default:
        return Double(trimmed) ?? 0.0
    }
}

public func formatFileSize(_ bytes: Int64?) -> String? {
    guard let bytes, bytes > 0 else { return nil }
    let d = Double(bytes)
    if bytes >= 1024 * 1024 * 1024 {
        return String(format: "%.2fGB", d / (1024.0 * 1024.0 * 1024.0))
    } else if bytes >= 1024 * 1024 {
        return String(format: "%.1fMB", d / (1024.0 * 1024.0))
    } else if bytes >= 1024 {
        return String(format: "%.0fKB", d / 1024.0)
    }
    return "\(bytes)B"
}

public func formatPlayCount(_ count: Int64) -> String {
    if count >= 100_000_000 {
        return String(format: "%.1f亿", Double(count) / 100_000_000.0)
    } else if count >= 10_000 {
        return String(format: "%.1f万", Double(count) / 10_000.0)
    }
    return String(count)
}
