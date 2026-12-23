import Darwin
import Foundation

public enum SyncModule: String, CaseIterable, Codable, Sendable {
    case playlists = "playlists"
    case listeningStats = "listening_stats"
    case settings = "settings"
    case eqProfiles = "eq_profiles"
    case dislikeRules = "dislike_rules"
    case userApis = "user_apis"

    /// Exact parity with Android `XmusicSyncClient.DEFAULT_ENABLED_MODULES` (`user_apis` off by default).
    public static let defaultEnabled: Set<SyncModule> = [
        .playlists,
        .listeningStats,
        .settings,
        .eqProfiles,
        .dislikeRules,
    ]
}

public struct StoredSyncConfig: Codable, Equatable, Sendable {
    public var serverUrl: String
    public var serverName: String
    public var deviceId: String
    public var deviceName: String
    public var token: String
    public var enabledModules: Set<String>
    public var revisions: [String: Int64]
    public var dirtyModules: Set<String>
    public var lastSyncAt: Int64

    public init(
        serverUrl: String = "",
        serverName: String = "",
        deviceId: String = "",
        deviceName: String = "",
        token: String = "",
        enabledModules: Set<String> = Set(SyncModule.defaultEnabled.map(\.rawValue)),
        revisions: [String: Int64] = [:],
        dirtyModules: Set<String> = [],
        lastSyncAt: Int64 = 0
    ) {
        self.serverUrl = serverUrl
        self.serverName = serverName
        self.deviceId = deviceId
        self.deviceName = deviceName
        self.token = token
        self.enabledModules = enabledModules
        self.revisions = revisions
        self.dirtyModules = dirtyModules
        self.lastSyncAt = lastSyncAt
    }

    public var isPaired: Bool {
        !serverUrl.trimmingCharacters(in: .whitespaces).isEmpty
            && !deviceId.trimmingCharacters(in: .whitespaces).isEmpty
            && !token.trimmingCharacters(in: .whitespaces).isEmpty
    }
}

public enum XmusicSyncContract {
    public static let keyConfig = "@xmusic_cloud_sync_v1"
    public static let platformName = "macos"

    public static func normalizeServerURL(_ raw: String) throws -> String {
        var trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        while trimmed.hasSuffix("/") {
            trimmed.removeLast()
        }
        guard !trimmed.isEmpty else {
            throw URLError(.badURL)
        }
        let lower = trimmed.lowercased()
        if lower.hasPrefix("https://") || lower.hasPrefix("http://") {
            return trimmed
        }
        return "https://\(trimmed)"
    }

    public static func toWebSocketURL(_ httpBase: String) -> String {
        let lower = httpBase.lowercased()
        if lower.hasPrefix("https://") {
            return "wss://" + httpBase.dropFirst(8) + "/api/v1/ws"
        } else if lower.hasPrefix("http://") {
            return "ws://" + httpBase.dropFirst(7) + "/api/v1/ws"
        }
        return "wss://\(httpBase)/api/v1/ws"
    }

    public static func parseConfigJSON(_ raw: String?) -> StoredSyncConfig {
        guard let raw,
              let data = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return StoredSyncConfig()
        }
        let allIds = Set(SyncModule.allCases.map(\.rawValue))
        let enabled: Set<String>
        if let arr = obj["enabledModules"] as? [String] {
            enabled = Set(arr.filter { allIds.contains($0) })
        } else {
            enabled = Set(SyncModule.defaultEnabled.map(\.rawValue))
        }
        let dirty: Set<String>
        if let arr = obj["dirtyModules"] as? [String] {
            dirty = Set(arr.filter { allIds.contains($0) })
        } else {
            dirty = []
        }
        var revs: [String: Int64] = [:]
        if let revObj = obj["revisions"] as? [String: Any] {
            for (k, v) in revObj {
                if let n = v as? NSNumber {
                    revs[k] = max(0, n.int64Value)
                }
            }
        }
        let lastSync = (obj["lastSyncAt"] as? NSNumber)?.int64Value ?? 0
        return StoredSyncConfig(
            serverUrl: (obj["serverUrl"] as? String) ?? "",
            serverName: (obj["serverName"] as? String) ?? "",
            deviceId: (obj["deviceId"] as? String) ?? "",
            deviceName: (obj["deviceName"] as? String) ?? "",
            token: (obj["token"] as? String) ?? "",
            enabledModules: enabled,
            revisions: revs,
            dirtyModules: dirty,
            lastSyncAt: lastSync
        )
    }

    public static func serializeConfigJSON(_ cfg: StoredSyncConfig) throws -> String {
        let obj: [String: Any] = [
            "serverUrl": cfg.serverUrl,
            "serverName": cfg.serverName,
            "deviceId": cfg.deviceId,
            "deviceName": cfg.deviceName,
            "token": cfg.token,
            "enabledModules": cfg.enabledModules.sorted(),
            "revisions": cfg.revisions,
            "dirtyModules": cfg.dirtyModules.sorted(),
            "lastSyncAt": cfg.lastSyncAt,
        ]
        let data = try JSONSerialization.data(withJSONObject: obj, options: [.sortedKeys])
        return String(decoding: data, as: UTF8.self)
    }
}

/// SSRF validation helper aligned with Android `AndroidHostHttpClient.kt` and Rust `xmusic-user-api`.
public enum ScriptURLValidator {
    public static let maxDecompressedResponseBytes = 16 * 1024 * 1024

    public static func isAllowed(_ url: URL) -> Bool {
        guard let scheme = url.scheme?.lowercased(), scheme == "http" || scheme == "https" else {
            return false
        }
        guard let host = url.host?.trimmingCharacters(in: CharacterSet(charactersIn: " []")).lowercased(),
              !host.isEmpty else {
            return false
        }
        if host == "localhost"
            || host.hasSuffix(".localhost")
            || host.hasSuffix(".local")
            || host.hasSuffix(".internal") {
            return false
        }

        var v4 = in_addr()
        if host.withCString({ inet_pton(AF_INET, $0, &v4) }) == 1 {
            return !isDisallowedIPv4(v4)
        }
        var v6 = in6_addr()
        if host.withCString({ inet_pton(AF_INET6, $0, &v6) }) == 1 {
            return !isDisallowedIPv6(v6)
        }
        // Reject unusual numeric-only IPv4 literals (e.g. decimal/octal/short forms)
        if host.allSatisfy({ $0.isNumber || $0 == "." }) {
            return false
        }
        return true
    }

    private static func isDisallowedIPv4(_ addr: in_addr) -> Bool {
        let hostOrder = UInt32(bigEndian: addr.s_addr)
        let b0 = (hostOrder >> 24) & 0xFF
        let b1 = (hostOrder >> 16) & 0xFF
        if b0 == 0 || b0 == 10 || b0 == 127 { return true }                       // 0/8, 10/8, 127/8
        if b0 == 100 && (b1 & 0xC0) == 64 { return true }                         // 100.64.0.0/10 CGNAT
        if b0 == 169 && b1 == 254 { return true }                                 // 169.254.0.0/16 link-local
        if b0 == 172 && (16...31).contains(b1) { return true }                    // 172.16.0.0/12
        if b0 == 192 && b1 == 168 { return true }                                 // 192.168.0.0/16
        if b0 >= 224 { return true }                                              // multicast / reserved
        return false
    }

    private static func isDisallowedIPv6(_ addr: in6_addr) -> Bool {
        var bytes = [UInt8](repeating: 0, count: 16)
        var copy = addr
        withUnsafeBytes(of: &copy) { raw in
            bytes.replaceSubrange(0..<16, with: raw.prefix(16))
        }
        // :: (unspecified) or ::1 (loopback)
        if bytes.prefix(15).allSatisfy({ $0 == 0 }) && (bytes[15] == 0 || bytes[15] == 1) {
            return true
        }
        // IPv4-mapped IPv6 ::ffff:a.b.c.d
        if bytes.prefix(10).allSatisfy({ $0 == 0 }) && bytes[10] == 0xFF && bytes[11] == 0xFF {
            let mapped = UInt32(bytes[12]) << 24 | UInt32(bytes[13]) << 16 | UInt32(bytes[14]) << 8 | UInt32(bytes[15])
            return isDisallowedIPv4(in_addr(s_addr: mapped.bigEndian))
        }
        if (bytes[0] & 0xFE) == 0xFC { return true }                              // fc00::/7 ULA
        if bytes[0] == 0xFE && (bytes[1] & 0xC0) == 0x80 { return true }          // fe80::/10 link-local
        if bytes[0] == 0xFF { return true }                                       // ff00::/8 multicast
        return false
    }
}
