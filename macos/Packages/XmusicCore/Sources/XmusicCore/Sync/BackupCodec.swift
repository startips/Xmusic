import Foundation

public struct BackupRestoreSummary: Equatable, Sendable {
    public let restoredPlaylistCount: Int
    public let restoredTrackCount: Int
    public let restoredSettings: Bool
}

public enum BackupCodecError: Error, LocalizedError, Sendable {
    case emptyFile
    case invalidJSON
    case unsupportedFormat(String)

    public var errorDescription: String? {
        switch self {
        case .emptyFile: return "Backup file is empty"
        case .invalidJSON: return "Invalid backup JSON format"
        case .unsupportedFormat(let fmt): return "Unsupported backup format: \(fmt)"
        }
    }
}

/// Full-data JSON backup/restore (`xmusic_all_v1`) + Desktop `playList` & `.lxmc` (GZIP) compatibility.
/// Mirrors Android `BackupRepository.kt`.
public enum BackupCodec {
    public static let typeAll = "xmusic_all_v1"
    public static let keyDislike = "@dislike_list"
    public static let keyRadioProfile = "@xmusic_private_radio_profile_v1"

    public static func detectSourceFromPlaylistInput(_ input: String, fallbackSource: String = "wy") -> String {
        let lower = input.lowercased()
        if lower.contains("163.com") || lower.contains("163cn.tv") { return "wy" }
        if lower.contains("qq.com") { return "tx" }
        if lower.contains("kuwo.cn") { return "kw" }
        if lower.contains("kugou.com") || lower.contains("kugou") { return "kg" }
        if lower.contains("migu.cn") { return "mg" }
        return fallbackSource.isEmpty ? "wy" : fallbackSource
    }

    public static func parsePlaylistPayload(
        _ root: [String: Any]
    ) -> (defaultList: [MusicTrack], loveList: [MusicTrack], userLists: [(UserPlaylistInfo, [MusicTrack])]) {
        let playObj: [String: Any]?
        if let nested = root["playList"] as? [String: Any] {
            playObj = nested
        } else if root["defaultList"] != nil || root["loveList"] != nil || root["userList"] != nil {
            playObj = root
        } else {
            playObj = nil
        }
        guard let playObj else { return ([], [], []) }

        let defaultList = parseTrackArray(playObj["defaultList"] as? [[String: Any]])
        let loveList = parseTrackArray(playObj["loveList"] as? [[String: Any]])
        var userLists: [(UserPlaylistInfo, [MusicTrack])] = []
        if let arr = playObj["userList"] as? [[String: Any]] {
            for uObj in arr {
                guard let info = UserPlaylistInfo.fromJSONObject(uObj) else { continue }
                let tracks = parseTrackArray(uObj["list"] as? [[String: Any]])
                userLists.append((info, tracks))
            }
        }
        return (defaultList, loveList, userLists)
    }

    public static func buildAllBackupObject(
        defaultTracks: [MusicTrack],
        loveTracks: [MusicTrack],
        userLists: [UserPlaylistInfo],
        userListTracks: [String: [MusicTrack]],
        rawSettingsJSON: String?,
        rawDislike: String?,
        rawStatsJSON: String?,
        rawEqProfilesJSON: String?,
        rawRadioProfileJSON: String? = nil,
        exportedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> [String: Any] {
        let userArr: [[String: Any]] = userLists.map { list in
            var obj = list.toJSONObject()
            let tracks = userListTracks[list.id] ?? []
            obj["list"] = tracks.map { $0.toStorageDictionary() }
            return obj
        }
        let playListObj: [String: Any] = [
            "defaultList": defaultTracks.map { $0.toStorageDictionary() },
            "loveList": loveTracks.map { $0.toStorageDictionary() },
            "userList": userArr,
        ]
        var root: [String: Any] = [
            "type": typeAll,
            "version": 1,
            "exportedAt": exportedAtMs,
            "playList": playListObj,
            "setting": parseJSONObject(rawSettingsJSON) ?? [:],
            "dislikeRules": rawDislike ?? "",
        ]
        if let statsObj = parseJSONObject(rawStatsJSON) {
            root["listeningStats"] = statsObj
        }
        if let eqObj = parseJSONObject(rawEqProfilesJSON) {
            root["eqProfiles"] = eqObj
        }
        if let radioObj = parseJSONObject(rawRadioProfileJSON) {
            root["privateRadioProfile"] = radioObj
        }
        return root
    }

    public static func exportAllBackupJSON(
        storage: XmusicStorageEngine,
        playlists: PlaylistRepository,
        currentSettings: AppSettings
    ) throws -> String {
        let defaultTracks = playlists.tracks(for: PlaylistRepository.listIdDefault)
        let loveTracks = playlists.tracks(for: PlaylistRepository.listIdLove)
        let userLists = playlists.userPlaylists()
        var userMap: [String: [MusicTrack]] = [:]
        for list in userLists {
            userMap[list.id] = playlists.tracks(for: list.id)
        }
        let rawSettings = (try? storage.getItem(SettingsCodec.keySetting))
            ?? (try? SettingsCodec.mergeSettingsJSON(existingRawJSON: nil, settings: currentSettings))
        let rawDislike = try? storage.getItem(keyDislike)
        let rawStats = try? storage.getItem(ListeningStatsRepository.keyStats)
        let rawEq = try? storage.getItem(DspConfig.keyProfiles)
        let rawRadio = try? storage.getItem(keyRadioProfile)

        let obj = buildAllBackupObject(
            defaultTracks: defaultTracks,
            loveTracks: loveTracks,
            userLists: userLists,
            userListTracks: userMap,
            rawSettingsJSON: rawSettings,
            rawDislike: rawDislike,
            rawStatsJSON: rawStats,
            rawEqProfilesJSON: rawEq,
            rawRadioProfileJSON: rawRadio
        )
        let data = try JSONSerialization.data(withJSONObject: obj, options: [.prettyPrinted, .sortedKeys])
        return String(decoding: data, as: UTF8.self)
    }

    public static func exportSinglePlaylistJSON(listId: String, name: String, tracks: [MusicTrack]) throws -> String {
        let payload: [String: Any] = [
            "type": "playListPart_v2",
            "data": [
                "id": listId,
                "name": name,
                "list": tracks.map { $0.toStorageDictionary() },
            ],
        ]
        let data = try JSONSerialization.data(withJSONObject: payload, options: [.prettyPrinted, .sortedKeys])
        return String(decoding: data, as: UTF8.self)
    }

    /// Parses single-playlist backup files in either GZIP-compressed `.lxmc` format
    /// or plain UTF-8 `.json` (`playListPart`, `playListPart_v2`, or generic `{name, list/tracks}`).
    public static func parseSinglePlaylistData(_ rawBytes: Data) throws -> (name: String, tracks: [MusicTrack]) {
        guard !rawBytes.isEmpty else { throw BackupCodecError.emptyFile }
        let jsonText: String
        if rawBytes.count >= 2 && rawBytes[rawBytes.startIndex] == 0x1F && rawBytes[rawBytes.startIndex + 1] == 0x8B {
            let inflated = try SdkCryptoUtils.gunzip(rawBytes, maxBytes: 32 * 1024 * 1024)
            jsonText = String(decoding: inflated, as: UTF8.self)
        } else {
            jsonText = String(decoding: rawBytes, as: UTF8.self)
        }
        let cleaned = jsonText.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "\u{FEFF}", with: "")
        guard let data = cleaned.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw BackupCodecError.invalidJSON
        }
        let type = (root["type"] as? String) ?? ""
        if type == "playListPart" || type == "playListPart_v2" {
            guard let part = root["data"] as? [String: Any] else {
                throw BackupCodecError.unsupportedFormat(type)
            }
            let name = ((part["name"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let tracks = parseTrackArray(part["list"] as? [[String: Any]])
            return (name.isEmpty ? "Imported Playlist" : name, tracks)
        }
        if root["list"] != nil || root["tracks"] != nil {
            let name = ((root["name"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let arr = (root["list"] as? [[String: Any]]) ?? (root["tracks"] as? [[String: Any]])
            return (name.isEmpty ? "Imported Playlist" : name, parseTrackArray(arr))
        }
        let (defaultList, loveList, userLists) = parsePlaylistPayload(root)
        if let firstUser = userLists.first {
            return (firstUser.0.name, firstUser.1)
        }
        if !loveList.isEmpty {
            return ("Imported Favorites", loveList)
        }
        if !defaultList.isEmpty {
            return ("Imported List", defaultList)
        }
        throw BackupCodecError.unsupportedFormat(type.isEmpty ? "unknown" : type)
    }

    /// Detects whether raw file bytes represent a full `xmusic_all_v1` / `playList` backup vs a single playlist.
    public static func isFullBackupData(_ rawBytes: Data) -> Bool {
        guard !rawBytes.isEmpty else { return false }
        let isGzip = rawBytes.count >= 2 && rawBytes[rawBytes.startIndex] == 0x1F && rawBytes[rawBytes.startIndex + 1] == 0x8B
        guard !isGzip else { return false }
        let cleaned = String(decoding: rawBytes, as: UTF8.self)
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "\u{FEFF}", with: "")
        guard let data = cleaned.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return false
        }
        let type = (root["type"] as? String) ?? ""
        if type == typeAll || type == "playList" { return true }
        return root["playList"] is [String: Any] || root["setting"] is [String: Any]
    }

    @discardableResult
    public static func restoreAllBackupJSON(
        _ rawJSON: String,
        storage: XmusicStorageEngine,
        playlists: PlaylistRepository,
        stats: ListeningStatsRepository?,
        onSettingsRestored: ((AppSettings, String) -> Void)? = nil
    ) throws -> BackupRestoreSummary {
        let cleaned = rawJSON.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "\u{FEFF}", with: "")
        guard let data = cleaned.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw BackupCodecError.invalidJSON
        }
        let type = (root["type"] as? String) ?? ""
        let hasPlayList = root["playList"] != nil || root["defaultList"] != nil || root["loveList"] != nil
        if !type.isEmpty && type != typeAll && type != "playList" && !hasPlayList {
            throw BackupCodecError.unsupportedFormat(type)
        }

        let (defaultList, loveList, userLists) = parsePlaylistPayload(root)
        let playObj = (root["playList"] as? [String: Any])
            ?? ((root["defaultList"] != nil || root["loveList"] != nil || root["userList"] != nil) ? root : nil)
        let hasDefault = !defaultList.isEmpty || playObj?["defaultList"] != nil
        let hasLove = !loveList.isEmpty || playObj?["loveList"] != nil
        let hasUserList = !userLists.isEmpty || playObj?["userList"] != nil

        var trackCount = 0
        if hasDefault { trackCount += defaultList.count }
        if hasLove { trackCount += loveList.count }
        if hasUserList { trackCount += userLists.reduce(0) { $0 + $1.1.count } }

        if hasDefault || hasLove || hasUserList {
            playlists.applyRestoredPlaylists(
                defaultTracks: hasDefault ? defaultList : nil,
                loveTracks: hasLove ? loveList : nil,
                userLists: hasUserList ? userLists : nil
            )
        }

        var restoredSettings = false
        if let sObj = root["setting"] as? [String: Any],
           let sData = try? JSONSerialization.data(withJSONObject: sObj, options: [.sortedKeys]) {
            let sRaw = String(decoding: sData, as: UTF8.self)
            try? storage.setItem(SettingsCodec.keySetting, value: sRaw)
            let parsed = SettingsCodec.parseSettingsJSON(sRaw)
            onSettingsRestored?(parsed, sRaw)
            restoredSettings = true
        }
        if let dislike = root["dislikeRules"] as? String {
            try? storage.setItem(keyDislike, value: dislike)
        }
        if let statsObj = root["listeningStats"] as? [String: Any],
           let stData = try? JSONSerialization.data(withJSONObject: statsObj, options: [.sortedKeys]) {
            try? storage.setItem(ListeningStatsRepository.keyStats, value: String(decoding: stData, as: UTF8.self))
            stats?.reloadFromStorage(resetLocalShard: true)
        }
        if let eqObj = root["eqProfiles"] as? [String: Any],
           let eqData = try? JSONSerialization.data(withJSONObject: eqObj, options: [.sortedKeys]) {
            try? storage.setItem(DspConfig.keyProfiles, value: String(decoding: eqData, as: UTF8.self))
        }
        if let radioObj = root["privateRadioProfile"] as? [String: Any],
           let rData = try? JSONSerialization.data(withJSONObject: radioObj, options: [.sortedKeys]) {
            try? storage.setItem(keyRadioProfile, value: String(decoding: rData, as: UTF8.self))
        }

        let restoredPlaylistCount = (hasDefault ? 1 : 0) + (hasLove ? 1 : 0) + (hasUserList ? userLists.count : 0)
        return BackupRestoreSummary(
            restoredPlaylistCount: restoredPlaylistCount,
            restoredTrackCount: trackCount,
            restoredSettings: restoredSettings
        )
    }

    private static func parseTrackArray(_ arr: [[String: Any]]?) -> [MusicTrack] {
        guard let arr else { return [] }
        return arr.compactMap { MusicTrack.fromStorageDictionary($0) }
    }

    private static func parseJSONObject(_ raw: String?) -> [String: Any]? {
        guard let raw, let data = raw.data(using: .utf8) else { return nil }
        return try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    }
}
