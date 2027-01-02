import Foundation

public enum ThemeMode: String, Codable, CaseIterable, Sendable {
    case system
    case light
    case dark

    public static func fromSetting(_ value: String?) -> ThemeMode {
        switch value?.lowercased() {
        case "light": return .light
        case "dark": return .dark
        default: return .system
        }
    }
}

/// Playback progress bar animation, shared by the floating dock and Now Playing (macOS-local, never synced).
public enum ProgressEffect: String, Codable, CaseIterable, Sendable {
    case wave
    case bars
    case off

    public static func fromSetting(_ value: String?) -> ProgressEffect {
        value.flatMap { ProgressEffect(rawValue: $0.lowercased()) } ?? .wave
    }
}

/// How springy interface animations feel (macOS-local, never synced).
public enum InterfaceMotion: String, Codable, CaseIterable, Sendable {
    case lively
    case calm

    public static func fromSetting(_ value: String?) -> InterfaceMotion {
        value.flatMap { InterfaceMotion(rawValue: $0.lowercased()) } ?? .lively
    }
}

/// macOS Sparkle update channel override (macOS-local, never synced).
/// `nil` follows the build's embedded `XmusicReleaseChannel` (`dev` on dev previews, `stable` on releases).
public enum MacUpdateChannel: String, Codable, CaseIterable, Sendable {
    case stable
    case dev

    public static func fromSetting(_ value: String?) -> MacUpdateChannel? {
        guard let raw = value?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(), !raw.isEmpty else {
            return nil
        }
        return MacUpdateChannel(rawValue: raw)
    }
}

public struct AppSettings: Equatable, Sendable {
    public var themeMode: ThemeMode
    /// Synced cross-platform theme seed ID (`xmusic`, `ocean`, `iris`, `coral`, `amber`, `slate`).
    /// Never write macOS-only `system` here — use `macUseSystemAccent` instead.
    public var themeSeedId: String
    public var customSeedColor: String?
    public var dynamicBg: Bool
    public var dynamicCoverColor: Bool
    public var langId: String?
    public var apiSource: String
    public var autoSwitchApiSource: Bool
    public var autoSwitchPlatform: Bool
    public var autoSwitchQuality: Bool
    public var apiSourcePriority: [String]
    public var apiSourceDisabledFallbackIds: [String]
    public var playQuality: String
    public var showLyricTranslation: Bool
    public var showLyricRoma: Bool
    public var showAlbumName: Bool
    public var cacheMaxSizeMb: Int
    public var eqEnabled: Bool
    public var eqPreset: String
    public var eqBands: [Int]
    public var bassBoost: Int
    public var loudnessGain: Int
    public var volumeNorm: Bool
    public var softPlayPause: Bool
    public var savePlayTime: Bool
    public var crossfadeDurationSec: Int
    public var desktopLyricEnabled: Bool
    public var desktopLyricLocked: Bool
    public var desktopLyricFontSize: Int
    public var updateChannel: String
    public var searchSource: String
    public var searchMode: String
    public var songListSource: String
    public var songListTagBySource: [String: String]
    public var leaderboardSource: String
    public var sourceOrder: [String]
    public var enableUserApiLog: Bool
    public var enableSyncLog: Bool

    // macOS-local settings (`macos.*` prefix — strictly excluded from cloud sync)
    public var macUseSystemAccent: Bool
    public var macMenuBarIconEnabled: Bool
    public var macMenuBarLyricEnabled: Bool
    public var macHideToMenuBarOnClose: Bool
    public var macOutputDeviceUID: String?
    public var macPlayMode: PlayMode
    public var macProgressEffect: ProgressEffect
    public var macInterfaceMotion: InterfaceMotion
    public var macUpdateChannel: MacUpdateChannel?

    public init(
        themeMode: ThemeMode = .system,
        themeSeedId: String = XmusicThemeSeeds.defaultSeedId,
        customSeedColor: String? = nil,
        dynamicBg: Bool = true,
        dynamicCoverColor: Bool = true,
        langId: String? = nil,
        apiSource: String = "",
        autoSwitchApiSource: Bool = true,
        autoSwitchPlatform: Bool = true,
        autoSwitchQuality: Bool = true,
        apiSourcePriority: [String] = [],
        apiSourceDisabledFallbackIds: [String] = [],
        playQuality: String = "320k",
        showLyricTranslation: Bool = true,
        showLyricRoma: Bool = false,
        showAlbumName: Bool = false,
        cacheMaxSizeMb: Int = 1024,
        eqEnabled: Bool = false,
        eqPreset: String = "flat",
        eqBands: [Int] = [0, 0, 0, 0, 0],
        bassBoost: Int = 0,
        loudnessGain: Int = 0,
        volumeNorm: Bool = false,
        softPlayPause: Bool = true,
        savePlayTime: Bool = true,
        crossfadeDurationSec: Int = 2,
        desktopLyricEnabled: Bool = false,
        desktopLyricLocked: Bool = false,
        desktopLyricFontSize: Int = 18,
        updateChannel: String = "stable",
        searchSource: String = "all",
        searchMode: String = "music",
        songListSource: String = "wy",
        songListTagBySource: [String: String] = [:],
        leaderboardSource: String = "wy",
        sourceOrder: [String] = SettingsCodec.allSourceIds,
        enableUserApiLog: Bool = false,
        enableSyncLog: Bool = false,
        macUseSystemAccent: Bool = false,
        macMenuBarIconEnabled: Bool = true,
        macMenuBarLyricEnabled: Bool = true,
        macHideToMenuBarOnClose: Bool = true,
        macOutputDeviceUID: String? = nil,
        macPlayMode: PlayMode = .listLoop,
        macProgressEffect: ProgressEffect = .wave,
        macInterfaceMotion: InterfaceMotion = .lively,
        macUpdateChannel: MacUpdateChannel? = nil
    ) {
        self.themeMode = themeMode
        self.themeSeedId = themeSeedId
        self.customSeedColor = customSeedColor
        self.dynamicBg = dynamicBg
        self.dynamicCoverColor = dynamicCoverColor
        self.langId = langId
        self.apiSource = apiSource
        self.autoSwitchApiSource = autoSwitchApiSource
        self.autoSwitchPlatform = autoSwitchPlatform
        self.autoSwitchQuality = autoSwitchQuality
        self.apiSourcePriority = apiSourcePriority
        self.apiSourceDisabledFallbackIds = apiSourceDisabledFallbackIds
        self.playQuality = playQuality
        self.showLyricTranslation = showLyricTranslation
        self.showLyricRoma = showLyricRoma
        self.showAlbumName = showAlbumName
        self.cacheMaxSizeMb = cacheMaxSizeMb
        self.eqEnabled = eqEnabled
        self.eqPreset = eqPreset
        self.eqBands = eqBands
        self.bassBoost = bassBoost
        self.loudnessGain = loudnessGain
        self.volumeNorm = volumeNorm
        self.softPlayPause = softPlayPause
        self.savePlayTime = savePlayTime
        self.crossfadeDurationSec = crossfadeDurationSec
        self.desktopLyricEnabled = desktopLyricEnabled
        self.desktopLyricLocked = desktopLyricLocked
        self.desktopLyricFontSize = desktopLyricFontSize
        self.updateChannel = updateChannel
        self.searchSource = searchSource
        self.searchMode = searchMode
        self.songListSource = songListSource
        self.songListTagBySource = songListTagBySource
        self.leaderboardSource = leaderboardSource
        self.sourceOrder = sourceOrder
        self.enableUserApiLog = enableUserApiLog
        self.enableSyncLog = enableSyncLog
        self.macUseSystemAccent = macUseSystemAccent
        self.macMenuBarIconEnabled = macMenuBarIconEnabled
        self.macMenuBarLyricEnabled = macMenuBarLyricEnabled
        self.macHideToMenuBarOnClose = macHideToMenuBarOnClose
        self.macOutputDeviceUID = macOutputDeviceUID
        self.macPlayMode = macPlayMode
        self.macProgressEffect = macProgressEffect
        self.macInterfaceMotion = macInterfaceMotion
        self.macUpdateChannel = macUpdateChannel
    }
}

/// Reads, writes, exports, and merges `@setting_v1` JSON while preserving unknown
/// cross-platform fields verbatim and strictly honoring Android's `LOCAL_ONLY_SETTING_KEYS`.
public enum SettingsCodec {
    public static let keySetting = "@setting_v1"
    public static let platformSourceIds: [String] = ["wy", "kw", "tx", "kg", "mg"]
    public static let allSourceIds: [String] = ["all"] + platformSourceIds
    public static let macLocalPrefix = "macos."

    /// Exact parity with Android `SettingsRepository.LOCAL_ONLY_SETTING_KEYS`.
    /// Note: `desktopLyric.textSize` IS synced and intentionally omitted here.
    public static let localOnlySettingKeys: Set<String> = [
        "desktopLyric.enable",
        "desktopLyric.isLock",
        "player.cacheSize",
        "common.isEnableUserApiLog",
        "common.isEnableSyncLog",
        "car.mode",
        "car.uiScalePercent",
        "car.keepScreenOn",
        "car.ignoreAudioFocus",
    ]

    public static let apiSourceSettingKeys: Set<String> = [
        "common.apiSource",
        "common.apiSourcePriority",
        "common.apiSourceDisabledFallbackIds",
    ]

    public static func isLocalOnlyKey(_ key: String) -> Bool {
        localOnlySettingKeys.contains(key) || key.hasPrefix(macLocalPrefix)
    }

    public static func normalizeSourceOrder(_ raw: [String]) -> [String] {
        let valid = Set(allSourceIds)
        var seen: Set<String> = []
        var out: [String] = []
        for id in raw where valid.contains(id) && seen.insert(id).inserted {
            out.append(id)
        }
        for id in allSourceIds where seen.insert(id).inserted {
            out.append(id)
        }
        return out
    }

    public static func parseSettingsJSON(_ rawJSON: String?) -> AppSettings {
        guard let rawJSON,
              let data = rawJSON.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return AppSettings()
        }
        return parseSettingsDictionary(obj)
    }

    public static func parseSettingsDictionary(_ obj: [String: Any]) -> AppSettings {
        let eqBandsArr = (obj["player.eqBands"] as? [Any]) ?? []
        let eqBands: [Int]
        if eqBandsArr.count == 5 {
            eqBands = eqBandsArr.map { clamp(intValue($0) ?? 0, -1500, 1500) }
        } else {
            eqBands = [0, 0, 0, 0, 0]
        }
        let searchSrc = nonEmptyString(obj["browse.searchSource"]).flatMap {
            allSourceIds.contains($0) ? $0 : nil
        } ?? "all"
        let songListSrc = nonEmptyString(obj["browse.songListSource"]).flatMap {
            platformSourceIds.contains($0) ? $0 : nil
        } ?? "wy"
        var songListTags: [String: String] = [:]
        if let rawTagsMap = obj["browse.songListTagBySource"] as? [String: Any] {
            for (k, v) in rawTagsMap where platformSourceIds.contains(k) {
                if let tagStr = stringValue(v)?.trimmingCharacters(in: .whitespacesAndNewlines) {
                    songListTags[k] = tagStr
                }
            }
        }
        let leaderboardSrc = nonEmptyString(obj["browse.leaderboardSource"]).flatMap {
            platformSourceIds.contains($0) ? $0 : nil
        } ?? "wy"
        let rawSourceOrder = (obj["browse.sourceOrder"] as? [String]) ?? []
        let rawApiPriority = ((obj["common.apiSourcePriority"] as? [Any]) ?? [])
            .compactMap { nonEmptyString($0) }
        let rawApiDisabledFallback = ((obj["common.apiSourceDisabledFallbackIds"] as? [Any]) ?? [])
            .compactMap { nonEmptyString($0) }

        return AppSettings(
            themeMode: ThemeMode.fromSetting(nonEmptyString(obj["common.themeMode"])),
            themeSeedId: nonEmptyString(obj["theme.id"]) ?? XmusicThemeSeeds.defaultSeedId,
            customSeedColor: nonEmptyString(obj["theme.customSeed"]),
            dynamicBg: boolValue(obj["theme.dynamicBg"]) ?? true,
            dynamicCoverColor: boolValue(obj["theme.dynamicCoverColor"]) ?? true,
            langId: nonEmptyString(obj["common.langId"]),
            apiSource: stringValue(obj["common.apiSource"]) ?? "",
            autoSwitchApiSource: boolValue(obj["player.autoSwitchApiSource"]) ?? true,
            autoSwitchPlatform: boolValue(obj["player.autoSwitchPlatform"]) ?? true,
            autoSwitchQuality: boolValue(obj["player.autoSwitchQuality"]) ?? true,
            apiSourcePriority: rawApiPriority,
            apiSourceDisabledFallbackIds: rawApiDisabledFallback,
            playQuality: nonEmptyString(obj["player.playQuality"]) ?? "320k",
            showLyricTranslation: boolValue(obj["player.isShowLyricTranslation"]) ?? true,
            showLyricRoma: boolValue(obj["player.isShowLyricRoma"]) ?? false,
            showAlbumName: boolValue(obj["list.isShowAlbumName"]) ?? false,
            cacheMaxSizeMb: clamp(intValue(obj["player.cacheSize"]) ?? 1024, 0, 65_536),
            eqEnabled: boolValue(obj["player.eqEnabled"]) ?? false,
            eqPreset: nonEmptyString(obj["player.eqPreset"]) ?? "flat",
            eqBands: eqBands,
            bassBoost: clamp(intValue(obj["player.bassBoost"]) ?? 0, 0, 1000),
            loudnessGain: clamp(intValue(obj["player.loudnessGain"]) ?? 0, 0, 1500),
            volumeNorm: boolValue(obj["player.volumeNorm"]) ?? false,
            softPlayPause: boolValue(obj["player.isSoftPlayPause"]) ?? true,
            savePlayTime: boolValue(obj["player.isSavePlayTime"]) ?? true,
            crossfadeDurationSec: clamp(intValue(obj["player.crossfadeDuration"]) ?? 2, 0, 12),
            desktopLyricEnabled: boolValue(obj["desktopLyric.enable"]) ?? false,
            desktopLyricLocked: boolValue(obj["desktopLyric.isLock"]) ?? false,
            desktopLyricFontSize: clamp(intValue(obj["desktopLyric.textSize"]) ?? 18, 12, 32),
            updateChannel: (nonEmptyString(obj["common.updateChannel"]) == "dev") ? "dev" : "stable",
            searchSource: searchSrc,
            searchMode: (nonEmptyString(obj["browse.searchMode"]) == "songlist") ? "songlist" : "music",
            songListSource: songListSrc,
            songListTagBySource: songListTags,
            leaderboardSource: leaderboardSrc,
            sourceOrder: normalizeSourceOrder(rawSourceOrder),
            enableUserApiLog: boolValue(obj["common.isEnableUserApiLog"]) ?? false,
            enableSyncLog: boolValue(obj["common.isEnableSyncLog"]) ?? false,
            macUseSystemAccent: boolValue(obj["macos.useSystemAccent"]) ?? false,
            macMenuBarIconEnabled: boolValue(obj["macos.menuBarIconEnabled"]) ?? true,
            macMenuBarLyricEnabled: boolValue(obj["macos.menuBarLyricEnabled"]) ?? true,
            macHideToMenuBarOnClose: boolValue(obj["macos.hideToMenuBarOnClose"]) ?? true,
            macOutputDeviceUID: nonEmptyString(obj["macos.outputDeviceUID"]),
            macPlayMode: PlayMode.fromSetting(nonEmptyString(obj["macos.playMode"])),
            macProgressEffect: ProgressEffect.fromSetting(nonEmptyString(obj["macos.progressEffect"])),
            macInterfaceMotion: InterfaceMotion.fromSetting(nonEmptyString(obj["macos.interfaceMotion"])),
            macUpdateChannel: MacUpdateChannel.fromSetting(nonEmptyString(obj["macos.updateChannel"]))
        )
    }

    /// Merges updated `AppSettings` into existing JSON while keeping any unknown keys intact.
    public static func mergeSettingsJSON(existingRawJSON: String?, settings: AppSettings) throws -> String {
        var obj = parseJSONObject(existingRawJSON)
        if obj["version"] == nil {
            obj["version"] = "2.1"
        }
        obj["common.themeMode"] = settings.themeMode.rawValue
        // Guard against macOS-only IDs ever leaking into synced `theme.id`,
        // while preserving Android's valid Material You `"dynamic"` seed ID.
        let isValidSyncedSeed = settings.themeSeedId == XmusicThemeSeeds.androidDynamicSeedId
            || XmusicThemeSeeds.options.contains(where: { $0.id == settings.themeSeedId })
        obj["theme.id"] = isValidSyncedSeed
            ? settings.themeSeedId
            : XmusicThemeSeeds.defaultSeedId
        if let custom = settings.customSeedColor, !custom.isEmpty {
            obj["theme.customSeed"] = custom
        } else {
            obj["theme.customSeed"] = NSNull()
        }
        obj["theme.dynamicBg"] = settings.dynamicBg
        obj["theme.dynamicCoverColor"] = settings.dynamicCoverColor
        obj["common.langId"] = settings.langId.flatMap { $0.isEmpty ? nil : $0 } ?? NSNull()
        obj["common.apiSource"] = settings.apiSource
        obj["player.autoSwitchApiSource"] = settings.autoSwitchApiSource
        obj["player.autoSwitchPlatform"] = settings.autoSwitchPlatform
        obj["player.autoSwitchQuality"] = settings.autoSwitchQuality
        obj["common.apiSourcePriority"] = deduplicated(settings.apiSourcePriority)
        obj["common.apiSourceDisabledFallbackIds"] = deduplicated(settings.apiSourceDisabledFallbackIds)
        obj["player.playQuality"] = settings.playQuality
        obj["player.isShowLyricTranslation"] = settings.showLyricTranslation
        obj["player.isShowLyricRoma"] = settings.showLyricRoma
        obj["list.isShowAlbumName"] = settings.showAlbumName
        obj["player.cacheSize"] = String(clamp(settings.cacheMaxSizeMb, 0, 65_536))
        obj["player.eqEnabled"] = settings.eqEnabled
        obj["player.eqPreset"] = settings.eqPreset
        let normalizedBands = settings.eqBands.count == 5 ? settings.eqBands : [0, 0, 0, 0, 0]
        obj["player.eqBands"] = normalizedBands.map { clamp($0, -1500, 1500) }
        obj["player.bassBoost"] = clamp(settings.bassBoost, 0, 1000)
        obj["player.loudnessGain"] = clamp(settings.loudnessGain, 0, 1500)
        obj["player.volumeNorm"] = settings.volumeNorm
        obj["player.isSoftPlayPause"] = settings.softPlayPause
        obj["player.isSavePlayTime"] = settings.savePlayTime
        obj["player.crossfadeDuration"] = String(clamp(settings.crossfadeDurationSec, 0, 12))
        obj["desktopLyric.enable"] = settings.desktopLyricEnabled
        obj["desktopLyric.isLock"] = settings.desktopLyricLocked
        obj["desktopLyric.textSize"] = clamp(settings.desktopLyricFontSize, 12, 32)
        obj["common.updateChannel"] = settings.updateChannel == "dev" ? "dev" : "stable"
        obj["browse.searchSource"] = allSourceIds.contains(settings.searchSource) ? settings.searchSource : "all"
        obj["browse.searchMode"] = settings.searchMode == "songlist" ? "songlist" : "music"
        obj["browse.songListSource"] = platformSourceIds.contains(settings.songListSource) ? settings.songListSource : "wy"
        var normalizedTagMap: [String: String] = [:]
        for (k, v) in settings.songListTagBySource where platformSourceIds.contains(k) {
            normalizedTagMap[k] = v
        }
        obj["browse.songListTagBySource"] = normalizedTagMap
        obj["browse.leaderboardSource"] = platformSourceIds.contains(settings.leaderboardSource) ? settings.leaderboardSource : "wy"
        obj["browse.sourceOrder"] = normalizeSourceOrder(settings.sourceOrder)
        obj["common.isEnableUserApiLog"] = settings.enableUserApiLog
        obj["common.isEnableSyncLog"] = settings.enableSyncLog
        obj["macos.useSystemAccent"] = settings.macUseSystemAccent
        obj["macos.menuBarIconEnabled"] = settings.macMenuBarIconEnabled
        obj["macos.menuBarLyricEnabled"] = settings.macMenuBarLyricEnabled
        obj["macos.hideToMenuBarOnClose"] = settings.macHideToMenuBarOnClose
        if let uid = settings.macOutputDeviceUID, !uid.isEmpty {
            obj["macos.outputDeviceUID"] = uid
        } else {
            obj.removeValue(forKey: "macos.outputDeviceUID")
        }
        obj["macos.playMode"] = settings.macPlayMode.rawValue
        obj["macos.progressEffect"] = settings.macProgressEffect.rawValue
        obj["macos.interfaceMotion"] = settings.macInterfaceMotion.rawValue
        if let channel = settings.macUpdateChannel {
            obj["macos.updateChannel"] = channel.rawValue
        } else {
            obj.removeValue(forKey: "macos.updateChannel")
        }

        let data = try JSONSerialization.data(withJSONObject: obj, options: [.sortedKeys])
        return String(decoding: data, as: UTF8.self)
    }

    public static func exportSyncableSettings(rawJSON: String?, includeApiSource: Bool) -> [String: Any] {
        let src = parseJSONObject(rawJSON)
        var out: [String: Any] = [:]
        for (key, value) in src {
            if isLocalOnlyKey(key) { continue }
            if !includeApiSource && apiSourceSettingKeys.contains(key) { continue }
            out[key] = value
        }
        return out
    }

    public static func mergeRemoteSettingsPreservingLocal(
        currentRawJSON: String?,
        remoteObj: [String: Any],
        includeApiSource: Bool
    ) throws -> String {
        let current = parseJSONObject(currentRawJSON)
        // Start from all local keys so keys omitted by older clients/servers are preserved.
        var merged = current
        for (key, value) in remoteObj {
            if isLocalOnlyKey(key) { continue }
            if !includeApiSource && apiSourceSettingKeys.contains(key) { continue }
            merged[key] = value
        }
        if merged["version"] == nil {
            merged["version"] = "2.1"
        }
        let data = try JSONSerialization.data(withJSONObject: merged, options: [.sortedKeys])
        return String(decoding: data, as: UTF8.self)
    }

    private static func parseJSONObject(_ rawJSON: String?) -> [String: Any] {
        guard let rawJSON,
              let data = rawJSON.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return [:]
        }
        return obj
    }

    private static func clamp(_ v: Int, _ minV: Int, _ maxV: Int) -> Int {
        min(max(v, minV), maxV)
    }

    private static func deduplicated(_ items: [String]) -> [String] {
        var seen: Set<String> = []
        var out: [String] = []
        for item in items {
            let trimmed = item.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty && seen.insert(trimmed).inserted {
                out.append(trimmed)
            }
        }
        return out
    }

    private static func stringValue(_ value: Any?) -> String? {
        guard let value, !(value is NSNull) else { return nil }
        if let str = value as? String { return str }
        if let num = value as? NSNumber {
            if CFGetTypeID(num) == CFBooleanGetTypeID() { return num.boolValue ? "true" : "false" }
            return num.stringValue
        }
        return String(describing: value)
    }

    private static func nonEmptyString(_ value: Any?) -> String? {
        guard let str = stringValue(value)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !str.isEmpty else { return nil }
        return str
    }

    private static func intValue(_ value: Any?) -> Int? {
        guard let value, !(value is NSNull) else { return nil }
        if let i = value as? Int { return i }
        if let num = value as? NSNumber, CFGetTypeID(num) != CFBooleanGetTypeID() {
            return num.intValue
        }
        if let str = value as? String {
            return Int(str.trimmingCharacters(in: .whitespacesAndNewlines))
        }
        return nil
    }

    private static func boolValue(_ value: Any?) -> Bool? {
        guard let value, !(value is NSNull) else { return nil }
        if let b = value as? Bool { return b }
        if let num = value as? NSNumber, CFGetTypeID(num) == CFBooleanGetTypeID() {
            return num.boolValue
        }
        return nil
    }
}
