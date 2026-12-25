import Darwin
import Foundation
import LocalAuthentication
import Security

public protocol SyncTokenStore: Sendable {
    func loadToken(account: String) -> String?
    @discardableResult
    func saveToken(_ token: String, account: String) -> Bool
    func deleteToken(account: String)
}

public final class InMemorySyncTokenStore: SyncTokenStore, @unchecked Sendable {
    private let lock = NSLock()
    private var tokens: [String: String] = [:]

    public init() {}

    public func loadToken(account: String) -> String? {
        lock.withLock { tokens[account] }
    }

    @discardableResult
    public func saveToken(_ token: String, account: String) -> Bool {
        lock.withLock { tokens[account] = token }
        return true
    }

    public func deleteToken(account: String) {
        lock.withLock { _ = tokens.removeValue(forKey: account) }
    }
}

/// Keychain-backed token store for macOS. Intentionally avoids `kSecUseDataProtectionKeychain`
/// (which requires provisioning entitlements on unsigned builds) and attaches a non-interactive
/// `LAContext` so locked CI keychains fail immediately (`errSecInteractionNotAllowed`) instead of hanging.
public final class KeychainSyncTokenStore: SyncTokenStore, @unchecked Sendable {
    private let service: String

    public init(service: String = "com.startips.xmusic.sync") {
        self.service = service
    }

    private func baseQuery(account: String) -> [String: Any] {
        let context = LAContext()
        context.interactionNotAllowed = true
        return [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecUseAuthenticationContext as String: context,
        ]
    }

    public func loadToken(account: String) -> String? {
        var query = baseQuery(account: account)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data else {
            return nil
        }
        let token = String(decoding: data, as: UTF8.self)
        return token.isEmpty ? nil : token
    }

    @discardableResult
    public func saveToken(_ token: String, account: String) -> Bool {
        let data = Data(token.utf8)
        let query = baseQuery(account: account)
        let attributes: [String: Any] = [kSecValueData as String: data]
        let updateStatus = SecItemUpdate(query as CFDictionary, attributes as CFDictionary)
        if updateStatus == errSecSuccess {
            return true
        }
        if updateStatus == errSecItemNotFound {
            var addQuery = query
            addQuery[kSecValueData as String] = data
            addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            return SecItemAdd(addQuery as CFDictionary, nil) == errSecSuccess
        }
        return false
    }

    public func deleteToken(account: String) {
        let query = baseQuery(account: account)
        _ = SecItemDelete(query as CFDictionary)
    }
}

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
    public var statsEpoch: Int64

    public init(
        serverUrl: String = "",
        serverName: String = "",
        deviceId: String = "",
        deviceName: String = "",
        token: String = "",
        enabledModules: Set<String> = Set(SyncModule.defaultEnabled.map(\.rawValue)),
        revisions: [String: Int64] = [:],
        dirtyModules: Set<String> = [],
        lastSyncAt: Int64 = 0,
        statsEpoch: Int64 = 0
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
        self.statsEpoch = statsEpoch
    }

    private enum CodingKeys: String, CodingKey {
        case serverUrl, serverName, deviceId, deviceName, token
        case enabledModules, revisions, dirtyModules, lastSyncAt, statsEpoch
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        serverUrl = try c.decodeIfPresent(String.self, forKey: .serverUrl) ?? ""
        serverName = try c.decodeIfPresent(String.self, forKey: .serverName) ?? ""
        deviceId = try c.decodeIfPresent(String.self, forKey: .deviceId) ?? ""
        deviceName = try c.decodeIfPresent(String.self, forKey: .deviceName) ?? ""
        token = try c.decodeIfPresent(String.self, forKey: .token) ?? ""
        enabledModules = try c.decodeIfPresent(Set<String>.self, forKey: .enabledModules)
            ?? Set(SyncModule.defaultEnabled.map(\.rawValue))
        revisions = try c.decodeIfPresent([String: Int64].self, forKey: .revisions) ?? [:]
        dirtyModules = try c.decodeIfPresent(Set<String>.self, forKey: .dirtyModules) ?? []
        lastSyncAt = try c.decodeIfPresent(Int64.self, forKey: .lastSyncAt) ?? 0
        statsEpoch = max(0, try c.decodeIfPresent(Int64.self, forKey: .statsEpoch) ?? 0)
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
        let withScheme: String
        if lower.hasPrefix("https://") || lower.hasPrefix("http://") {
            withScheme = trimmed
        } else if lower.contains("://") {
            throw URLError(.unsupportedURL)
        } else {
            withScheme = "https://\(trimmed)"
        }
        guard let components = URLComponents(string: withScheme),
              let scheme = components.scheme?.lowercased(),
              scheme == "https" || scheme == "http",
              components.user == nil,
              components.password == nil,
              let host = components.host?.trimmingCharacters(in: CharacterSet(charactersIn: " []")).lowercased(),
              !host.isEmpty else {
            throw URLError(.badURL)
        }
        if scheme == "http" && !isLocalOrLanHost(host) {
            throw URLError(.secureConnectionFailed)
        }
        var normalized = withScheme
        while normalized.hasSuffix("/") {
            normalized.removeLast()
        }
        return normalized
    }

    private static func isLocalOrLanHost(_ host: String) -> Bool {
        if host == "localhost" || host.hasSuffix(".localhost") || host.hasSuffix(".local") {
            return true
        }
        var v4 = in_addr()
        if host.withCString({ inet_pton(AF_INET, $0, &v4) }) == 1 {
            let h = UInt32(bigEndian: v4.s_addr)
            let b0 = (h >> 24) & 0xFF
            let b1 = (h >> 16) & 0xFF
            return b0 == 127 || b0 == 10 || (b0 == 172 && (16...31).contains(b1)) || (b0 == 192 && b1 == 168)
        }
        if host == "::1" {
            return true
        }
        return false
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
        let statsEpoch = max(0, (obj["statsEpoch"] as? NSNumber)?.int64Value ?? 0)
        return StoredSyncConfig(
            serverUrl: (obj["serverUrl"] as? String) ?? "",
            serverName: (obj["serverName"] as? String) ?? "",
            deviceId: (obj["deviceId"] as? String) ?? "",
            deviceName: (obj["deviceName"] as? String) ?? "",
            token: (obj["token"] as? String) ?? "",
            enabledModules: enabled,
            revisions: revs,
            dirtyModules: dirty,
            lastSyncAt: lastSync,
            statsEpoch: statsEpoch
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
            "statsEpoch": cfg.statsEpoch,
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
        guard let rawHost = url.host?.trimmingCharacters(in: CharacterSet(charactersIn: " []")).lowercased(),
              !rawHost.isEmpty else {
            return false
        }
        if rawHost == "localhost"
            || rawHost.hasSuffix(".localhost")
            || rawHost.hasSuffix(".local")
            || rawHost.hasSuffix(".internal") {
            return false
        }
        // Fail closed on non-canonical numeric IPv4 literals (leading-zero/octal, hex, short or
        // integer-only forms). Some Darwin inet_pton builds accept leading zeros as decimal
        // (0177.0.0.1 -> 177.0.0.1), so this must run before the inet_pton branch below.
        var numericHost = rawHost
        if numericHost.hasSuffix(".") { numericHost.removeLast() }
        if isNumericIPv4Literal(numericHost) && !isCanonicalIPv4Literal(numericHost) {
            return false
        }

        var v4 = in_addr()
        if rawHost.withCString({ inet_pton(AF_INET, $0, &v4) }) == 1 {
            return !isDisallowedIPv4(v4)
        }
        // Reject non-canonical IPv4 literals parsed by BSD inet_aton (hex 0x7f000001, octal 0177.0.0.1,
        // short 127.1, decimal 2130706433) and numeric-only forms.
        var legacyV4 = in_addr()
        if rawHost.withCString({ inet_aton($0, &legacyV4) }) != 0 {
            return false
        }
        if rawHost.allSatisfy({ $0.isNumber || $0 == "." }) {
            return false
        }
        // Fail closed on any IPv6 literal or scoped zone-ID host (e.g. fe80::1%en0 or ::1%25lo0).
        if rawHost.contains("%") {
            return false
        }
        if rawHost.contains(":") {
            var v6 = in6_addr()
            guard rawHost.withCString({ inet_pton(AF_INET6, $0, &v6) }) == 1 else {
                return false
            }
            return !isDisallowedIPv6(v6)
        }
        return true
    }

    /// Performs full SSRF validation including synchronous `getaddrinfo` DNS resolution,
    /// rejecting any hostname that resolves to loopback, link-local, RFC1918, CGNAT, ULA,
    /// multicast, or reserved IPv4/IPv6 addresses.
    public static func isAllowedResolvingDNS(_ url: URL) -> Bool {
        guard isAllowed(url),
              let rawHost = url.host?.trimmingCharacters(in: CharacterSet(charactersIn: " []")).lowercased(),
              !rawHost.isEmpty else {
            return false
        }
        var v4 = in_addr()
        if rawHost.withCString({ inet_pton(AF_INET, $0, &v4) }) == 1 {
            return !isDisallowedIPv4(v4)
        }
        if rawHost.contains(":") {
            let strippedZone = rawHost.split(separator: "%", maxSplits: 1).first.map(String.init) ?? rawHost
            var v6 = in6_addr()
            guard strippedZone.withCString({ inet_pton(AF_INET6, $0, &v6) }) == 1 else {
                return false
            }
            return !isDisallowedIPv6(v6)
        }

        var hints = addrinfo()
        hints.ai_family = AF_UNSPEC
        hints.ai_socktype = SOCK_STREAM
        var res: UnsafeMutablePointer<addrinfo>?
        let rc = rawHost.withCString { cHost in
            getaddrinfo(cHost, nil, &hints, &res)
        }
        guard rc == 0, let first = res else {
            return false
        }
        defer { freeaddrinfo(first) }

        var sawAddress = false
        var cur: UnsafeMutablePointer<addrinfo>? = first
        while let ptr = cur {
            let info = ptr.pointee
            if let sa = info.ai_addr {
                if info.ai_family == AF_INET {
                    let sin = sa.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { $0.pointee }
                    if isDisallowedIPv4(sin.sin_addr) { return false }
                    sawAddress = true
                } else if info.ai_family == AF_INET6 {
                    let sin6 = sa.withMemoryRebound(to: sockaddr_in6.self, capacity: 1) { $0.pointee }
                    if isDisallowedIPv6(sin6.sin6_addr) { return false }
                    sawAddress = true
                }
            }
            cur = info.ai_next
        }
        return sawAddress
    }

    /// Canonical dotted-quad IPv4: exactly 4 ASCII decimal octets, no leading zeros, each <= 255.
    private static func isCanonicalIPv4Literal(_ host: String) -> Bool {
        let parts = host.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4 else { return false }
        for part in parts {
            guard !part.isEmpty, part.allSatisfy({ $0.isASCII && $0.isNumber }) else { return false }
            if part.count > 1 && part.first == "0" { return false }
            guard let value = Int(part), value <= 255 else { return false }
        }
        return true
    }

    /// Any numeric IPv4 form accepted by legacy inet_aton: decimal/octal/hex numbers,
    /// 1–4 dot-separated parts (e.g. 2130706433, 0x7f000001, 0177.0.0.1, 127.1).
    private static func isNumericIPv4Literal(_ host: String) -> Bool {
        let parts = host.split(separator: ".", omittingEmptySubsequences: false)
        guard (1...4).contains(parts.count) else { return false }
        for part in parts {
            guard !part.isEmpty else { return false }
            let lower = part.lowercased()
            if lower.hasPrefix("0x") {
                let hex = lower.dropFirst(2)
                guard !hex.isEmpty, hex.allSatisfy({ $0.isASCII && $0.isHexDigit }) else { return false }
            } else {
                guard part.allSatisfy({ $0.isASCII && $0.isNumber }) else { return false }
            }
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
        if b0 == 198 && (b1 & 0xFE) == 18 { return true }                         // 198.18.0.0/15 benchmark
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
        // NAT64 well-known prefix 64:ff9b::/96
        if bytes[0] == 0x00 && bytes[1] == 0x64 && bytes[2] == 0xFF && bytes[3] == 0x9B
            && bytes[4..<12].allSatisfy({ $0 == 0 }) {
            let mapped = UInt32(bytes[12]) << 24 | UInt32(bytes[13]) << 16 | UInt32(bytes[14]) << 8 | UInt32(bytes[15])
            return isDisallowedIPv4(in_addr(s_addr: mapped.bigEndian))
        }
        if (bytes[0] & 0xFE) == 0xFC { return true }                              // fc00::/7 ULA
        if bytes[0] == 0xFE && (bytes[1] & 0xC0) == 0x80 { return true }          // fe80::/10 link-local
        if bytes[0] == 0xFF { return true }                                       // ff00::/8 multicast
        return false
    }
}
