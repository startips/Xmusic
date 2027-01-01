import Foundation
import XmusicSdk

public struct UserApiInfo: Codable, Equatable, Identifiable, Sendable {
    public let id: String
    public let name: String
    public let description: String
    public let version: String
    public let author: String
    public let homepage: String
    public var allowShowUpdateAlert: Bool
    public var updatedAt: Int64
    public var sourceUrl: String

    public init(
        id: String,
        name: String,
        description: String,
        version: String,
        author: String,
        homepage: String,
        allowShowUpdateAlert: Bool = true,
        updatedAt: Int64 = 0,
        sourceUrl: String = ""
    ) {
        self.id = id
        self.name = name
        self.description = description
        self.version = version
        self.author = author
        self.homepage = homepage
        self.allowShowUpdateAlert = allowShowUpdateAlert
        self.updatedAt = updatedAt
        self.sourceUrl = sourceUrl
    }

    private enum CodingKeys: String, CodingKey {
        case id, name, description, version, author, homepage, allowShowUpdateAlert, updatedAt, sourceUrl
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? id
        description = try c.decodeIfPresent(String.self, forKey: .description) ?? ""
        version = try c.decodeIfPresent(String.self, forKey: .version) ?? ""
        author = try c.decodeIfPresent(String.self, forKey: .author) ?? ""
        homepage = try c.decodeIfPresent(String.self, forKey: .homepage) ?? ""
        allowShowUpdateAlert = try c.decodeIfPresent(Bool.self, forKey: .allowShowUpdateAlert) ?? true
        updatedAt = max(0, try c.decodeIfPresent(Int64.self, forKey: .updatedAt) ?? 0)
        sourceUrl = (try c.decodeIfPresent(String.self, forKey: .sourceUrl) ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

public struct UserApiSubscriptionRefreshFailure: Equatable, Sendable {
    public let name: String
    public let reason: String

    public init(name: String, reason: String) {
        self.name = name
        self.reason = reason
    }
}

public struct UserApiSubscriptionRefreshResult: Equatable, Sendable {
    public let updatedCount: Int
    public let upToDateCount: Int
    public let failed: [UserApiSubscriptionRefreshFailure]

    public var totalCount: Int {
        updatedCount + upToDateCount + failed.count
    }

    public init(updatedCount: Int, upToDateCount: Int, failed: [UserApiSubscriptionRefreshFailure]) {
        self.updatedCount = updatedCount
        self.upToDateCount = upToDateCount
        self.failed = failed
    }
}

public struct ParsedUserApiMeta: Equatable, Sendable {
    public let name: String
    public let description: String
    public let version: String
    public let author: String
    public let homepage: String
}

public struct UserApiSourceCap: Equatable, Sendable {
    public let actions: [String]
    public let qualities: [String]

    public init(actions: [String], qualities: [String]) {
        self.actions = actions
        self.qualities = qualities
    }
}

public enum UserApiStatus: Equatable, Sendable {
    case idle
    case initializing(apiId: String, name: String)
    case ready(apiId: String, name: String, sources: [String: UserApiSourceCap])
    case failed(apiId: String, name: String, error: String)
}

public struct ResolvedMusicUrl: Equatable, Sendable {
    public let url: String
    public let actualQuality: String
    public let apiId: String
    public let apiName: String

    public init(url: String, actualQuality: String, apiId: String = "", apiName: String = "") {
        self.url = url
        self.actualQuality = actualQuality
        self.apiId = apiId
        self.apiName = apiName
    }
}

public enum UserApiError: Error, LocalizedError, Sendable {
    case invalidURL
    case invalidScriptHeader
    case notReady(String)
    case unsupportedPlatform(String)
    case invalidResolvedURL
    case timeout
    case failed(String)

    public var errorDescription: String? {
        switch self {
        case .invalidURL: return "Invalid script URL"
        case .invalidScriptHeader: return "Invalid custom source script header"
        case .notReady(let msg): return msg
        case .unsupportedPlatform(let src): return "Active custom source does not support \(src)"
        case .invalidResolvedURL: return "Custom source returned an invalid stream URL"
        case .timeout: return "Custom source request timed out"
        case .failed(let msg): return msg
        }
    }
}

/// Manages imported custom-source scripts (`@user_api__` in SQLite), sync export/import,
/// multi-script QuickJS-NG pooling, health circuit-breaking, and quality-aware automatic failover
/// backed by `startips/xmusic-sdk` >= 0.3.0.
public final class UserApiRepository: @unchecked Sendable {
    public static let keyUserApiList = "@user_api__"
    public static let urlCacheTTLSec: TimeInterval = 600.0
    public static let maxScriptBytes = 2 * 1024 * 1024

    public var onStateChanged: (@Sendable ([UserApiInfo], UserApiStatus, String) -> Void)?
    public var onRemoteStateChanged: (@Sendable ([UserApiInfo], UserApiStatus, String) -> Void)?
    public var onPoolStateChanged: (@Sendable ([String: UserApiStatus], [String: UserApiHealthSnapshot]) -> Void)?
    public var onAutoPromotedPrimary: (@Sendable (String?, String) -> Void)?
    public var onAutoSwitchLog: (@Sendable (String, String) -> Void)?
    public var onLog: (@Sendable (String, String) -> Void)?
    public var onLifecycleLog: (@Sendable (String, String) -> Void)?
    public var onLocalApisMutated: (@Sendable () -> Void)?

    public let healthTracker = UserApiHealthTracker()

    private let storage: XmusicStorageEngine?
    public let nativeSdk: NativeXmusicSdk
    private let runtimeQueue = DispatchQueue(label: "com.startips.xmusic.userapi.runtime", qos: .userInitiated, attributes: .concurrent)
    private let lock = NSLock()
    private var apis: [UserApiInfo] = []
    private var status: UserApiStatus = .idle
    private var statusesById: [String: UserApiStatus] = [:]
    private var activeApiId: String = ""
    private var loadTokenSeq: Int64 = 0
    private var slotTokens: [String: Int64] = [:]
    private var slotFromRemoteSync: [String: Bool] = [:]
    private var slotInitWaiters: [String: [UUID: CheckedContinuation<UserApiStatus, Error>]] = [:]

    private func isCurrentSlotToken(apiId: String, token: Int64) -> Bool {
        lock.withLock { slotTokens[apiId] == token }
    }

    private func emitState(_ list: [UserApiInfo], _ newStatus: UserApiStatus, _ apiId: String, fromRemoteSync: Bool) {
        if fromRemoteSync, let handler = onRemoteStateChanged {
            handler(list, newStatus, apiId)
        } else {
            onStateChanged?(list, newStatus, apiId)
        }
        emitPoolState()
    }

    private func emitLifecycleLog(_ level: String, _ message: String) {
        if let onLifecycleLog {
            onLifecycleLog(level, message)
        } else {
            onLog?(level, message)
        }
    }

    private func emitPoolState() {
        let (stMap, ids): ([String: UserApiStatus], [String]) = lock.withLock {
            (statusesById, apis.map(\.id))
        }
        let health = healthTracker.snapshots(for: ids)
        onPoolStateChanged?(stMap, health)
    }

    public init(storage: XmusicStorageEngine? = nil, nativeSdk: NativeXmusicSdk? = nil) {
        self.storage = storage
        if let provided = nativeSdk {
            self.nativeSdk = provided
        } else if let shared = SharedNativeSdkBox.shared.currentRegistered() {
            self.nativeSdk = shared
        } else if let created = SharedNativeSdkBox.makeSdk(cacheDir: nil) {
            self.nativeSdk = created
        } else {
            preconditionFailure("Failed to initialize NativeXmusicSdk")
        }
        if let stored = loadStoredApiList(), !stored.isEmpty {
            lock.lock()
            apis = stored
            lock.unlock()
        }
    }

    public func snapshot() -> (apis: [UserApiInfo], status: UserApiStatus, activeApiId: String) {
        lock.lock()
        defer { lock.unlock() }
        return (apis, status, activeApiId)
    }

    public func statusFor(_ apiId: String) -> UserApiStatus {
        lock.withLock { statusesById[apiId] ?? .idle }
    }

    public func statusesSnapshot() -> [String: UserApiStatus] {
        lock.withLock { statusesById }
    }

    public func healthSnapshots() -> [String: UserApiHealthSnapshot] {
        let ids = lock.withLock { apis.map(\.id) }
        return healthTracker.snapshots(for: ids)
    }

    public func buildMultiSourceDiagnosticSummary(settings: AppSettings) -> String {
        let snap = snapshot()
        let ordered = UserApiAutoSwitchOrchestrator.orderApisByPriority(snap.apis, priorityIds: settings.apiSourcePriority)
        guard !ordered.isEmpty else { return "none" }
        let disabled = Set(settings.apiSourceDisabledFallbackIds)
        let byId = statusesSnapshot()
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let active = snap.activeApiId.isEmpty ? settings.apiSource : snap.activeApiId
        return ordered.enumerated().map { idx, api in
            let role = (api.id == active) ? "Primary" : (disabled.contains(api.id) ? "Disabled" : "Standby")
            let statusStr: String
            switch byId[api.id] {
            case .ready(_, _, let sources):
                statusStr = "Ready(\(sources.keys.sorted().joined(separator: ",")))"
            case .failed:
                statusStr = "Failed"
            case .initializing:
                statusStr = "Init"
            default:
                statusStr = "Idle"
            }
            let coolUntil = healthTracker.cooldownUntilMs(apiId: api.id, platform: nil, nowMs: nowMs)
            let coolStr = coolUntil > nowMs ? ",Cooldown(\((coolUntil - nowMs) / 1000)s)" : ""
            return "#\(idx + 1) \(api.name)[\(role),\(statusStr)\(coolStr)]"
        }.joined(separator: " | ")
    }

    public static func parseScriptHeader(_ script: String) -> ParsedUserApiMeta? {
        parseUserApiScriptHeader(script: script)?.toModel()
    }

    public func importFromURL(_ urlString: String) async throws -> UserApiInfo {
        let clean = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard clean.hasPrefix("http://") || clean.hasPrefix("https://") else {
            throw UserApiError.invalidURL
        }
        let resp = try await SdkHttp.getText(url: clean)
        guard (200...299).contains(resp.statusCode), !resp.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw UserApiError.failed("Failed to fetch script (HTTP \(resp.statusCode))")
        }
        return try importFromScript(resp.body, sourceUrl: clean)
    }

    @discardableResult
    public func importFromScript(_ script: String, sourceUrl: String? = nil) throws -> UserApiInfo {
        guard script.utf8.count <= Self.maxScriptBytes else {
            throw UserApiError.failed("Script exceeds maximum size (2 MB)")
        }
        guard let meta = Self.parseScriptHeader(script) else {
            throw UserApiError.invalidScriptHeader
        }
        let ts = Int64(Date().timeIntervalSince1970 * 1000)
        let name = meta.name.isEmpty ? "user_api_\(ts % 10_000)" : meta.name
        let cleanSourceUrl = sourceUrl?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""

        lock.lock()
        let existing = apis.first {
            $0.name.caseInsensitiveCompare(name) == .orderedSame
                && $0.author.caseInsensitiveCompare(meta.author) == .orderedSame
        }
        let info = UserApiInfo(
            id: existing?.id ?? "user_api_\(Int.random(in: 100...999))_\(ts)",
            name: name,
            description: meta.description,
            version: meta.version,
            author: meta.author,
            homepage: meta.homepage,
            allowShowUpdateAlert: existing?.allowShowUpdateAlert ?? true,
            updatedAt: ts,
            sourceUrl: cleanSourceUrl
        )
        if existing != nil {
            apis = apis.map { $0.id == info.id ? info : $0 }
        } else {
            apis.append(info)
        }
        let snapshotList = apis
        lock.unlock()

        if let storage {
            let listData = try JSONEncoder().encode(snapshotList)
            try storage.setItem(Self.keyUserApiList, value: String(decoding: listData, as: UTF8.self))
            try storage.setItem("\(Self.keyUserApiList)\(info.id)", value: script)
        }
        healthTracker.reset(apiId: info.id)
        activateApi(info.id, inMemoryScript: script, forceReload: true)
        onLocalApisMutated?()
        return info
    }

    /// Manually refreshes all custom sources imported from a URL (`sourceUrl` non-empty).
    /// Unchanged scripts are skipped without disk writes, sandbox reloads, or sync mutations;
    /// invalid responses (non-2xx / HTML error pages / missing script header) never overwrite existing scripts.
    public func refreshAllSubscriptions(
        fetcher: (@Sendable (String) async throws -> (Int, String))? = nil
    ) async -> UserApiSubscriptionRefreshResult {
        let targets: [UserApiInfo] = lock.withLock {
            apis.filter { !$0.sourceUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        }
        guard !targets.isEmpty else {
            return UserApiSubscriptionRefreshResult(updatedCount: 0, upToDateCount: 0, failed: [])
        }
        emitLifecycleLog("I", "Checking \(targets.count) subscribed custom source(s) for updates")

        let doFetch: @Sendable (String) async throws -> (Int, String) = fetcher ?? { url in
            let resp = try await SdkHttp.getText(url: url)
            return (resp.statusCode, resp.body)
        }

        var updatedCount = 0
        var upToDateCount = 0
        var failed: [UserApiSubscriptionRefreshFailure] = []

        for api in targets {
            let cleanUrl = api.sourceUrl.trimmingCharacters(in: .whitespacesAndNewlines)
            do {
                guard cleanUrl.hasPrefix("http://") || cleanUrl.hasPrefix("https://") else {
                    throw UserApiError.invalidURL
                }
                let (statusCode, body) = try await doFetch(cleanUrl)
                guard (200...299).contains(statusCode),
                      !body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                    throw UserApiError.failed("HTTP \(statusCode)")
                }
                guard body.utf8.count <= Self.maxScriptBytes else {
                    throw UserApiError.failed("Script exceeds maximum size (2 MB)")
                }
                guard let meta = Self.parseScriptHeader(body) else {
                    throw UserApiError.invalidScriptHeader
                }
                let existingScript = (try? storage?.getItem("\(Self.keyUserApiList)\(api.id)")) ?? ""
                if body == existingScript {
                    upToDateCount += 1
                    emitLifecycleLog("I", "Custom source subscription is up to date (\(api.name), v\(api.version.isEmpty ? "?" : api.version))")
                    continue
                }

                let ts = Int64(Date().timeIntervalSince1970 * 1000)
                let updateTuple: (UserApiInfo, [UserApiInfo], Bool)? = lock.withLock {
                    guard let current = apis.first(where: { $0.id == api.id }) else { return nil }
                    let nextInfo = UserApiInfo(
                        id: current.id,
                        name: meta.name.isEmpty ? current.name : meta.name,
                        description: meta.description,
                        version: meta.version,
                        author: meta.author,
                        homepage: meta.homepage,
                        allowShowUpdateAlert: current.allowShowUpdateAlert,
                        updatedAt: ts,
                        sourceUrl: cleanUrl
                    )
                    apis = apis.map { $0.id == current.id ? nextInfo : $0 }
                    return (nextInfo, apis, activeApiId == current.id)
                }
                guard let (updatedInfo, snapshotList, wasActive) = updateTuple else { continue }

                if let storage {
                    let listData = try JSONEncoder().encode(snapshotList)
                    try storage.setItem(Self.keyUserApiList, value: String(decoding: listData, as: UTF8.self))
                    try storage.setItem("\(Self.keyUserApiList)\(updatedInfo.id)", value: body)
                }
                healthTracker.reset(apiId: updatedInfo.id)
                if wasActive {
                    activateApi(updatedInfo.id, inMemoryScript: body, forceReload: true)
                } else {
                    let sdk = self.nativeSdk
                    lock.withLock {
                        _ = statusesById.removeValue(forKey: updatedInfo.id)
                    }
                    runtimeQueue.async { sdk.userApiUnloadScriptById(apiId: updatedInfo.id) }
                    let snap = snapshot()
                    emitState(snap.apis, snap.status, snap.activeApiId, fromRemoteSync: false)
                }
                updatedCount += 1
                emitLifecycleLog("I", "Updated custom source subscription: \(updatedInfo.name) -> v\(updatedInfo.version.isEmpty ? "?" : updatedInfo.version)")
            } catch {
                let reason = error.localizedDescription.isEmpty ? String(describing: error) : error.localizedDescription
                failed.append(UserApiSubscriptionRefreshFailure(name: api.name, reason: reason))
                emitLifecycleLog("W", "Custom source subscription refresh failed (\(api.name)): \(reason)")
            }
        }

        if updatedCount > 0 {
            onLocalApisMutated?()
        }
        emitLifecycleLog(
            failed.isEmpty ? "I" : "W",
            "Subscription refresh finished: updated=\(updatedCount), upToDate=\(upToDateCount), failed=\(failed.count)"
        )
        return UserApiSubscriptionRefreshResult(
            updatedCount: updatedCount,
            upToDateCount: upToDateCount,
            failed: failed
        )
    }

    public func activateApi(
        _ apiId: String,
        inMemoryScript: String? = nil,
        fromRemoteSync: Bool = false,
        forceReload: Bool = false
    ) {
        if !fromRemoteSync {
            healthTracker.reset(apiId: apiId)
        }

        // Zero-reload fast path when script is already Ready inside the native multi-script pool
        if !forceReload, inMemoryScript == nil {
            let cachedReady: (UserApiStatus, [UserApiInfo])? = lock.withLock {
                guard apis.contains(where: { $0.id == apiId }),
                      case .ready = statusesById[apiId] else {
                    return nil
                }
                return (statusesById[apiId]!, apis)
            }
            if let (readyStatus, listCopy) = cachedReady, nativeSdk.userApiSetActiveScript(apiId: apiId) {
                lock.withLock {
                    activeApiId = apiId
                    status = readyStatus
                }
                emitState(listCopy, readyStatus, apiId, fromRemoteSync: fromRemoteSync)
                return
            }
        }

        startLoadingSlot(
            apiId: apiId,
            setActive: true,
            inMemoryScript: inMemoryScript,
            fromRemoteSync: fromRemoteSync,
            forceReload: forceReload
        )
    }

    @discardableResult
    private func startLoadingSlot(
        apiId: String,
        setActive: Bool,
        inMemoryScript: String? = nil,
        fromRemoteSync: Bool = false,
        forceReload: Bool = false
    ) -> Bool {
        let target: UserApiInfo
        let token: Int64
        let listCopy: [UserApiInfo]
        let initStatus: UserApiStatus

        lock.lock()
        guard let found = apis.first(where: { $0.id == apiId }) else {
            lock.unlock()
            return false
        }
        if !forceReload, case .initializing = statusesById[apiId] {
            if setActive {
                activeApiId = apiId
                status = statusesById[apiId]!
                let st = status
                let copy = apis
                lock.unlock()
                emitState(copy, st, apiId, fromRemoteSync: fromRemoteSync)
            } else {
                lock.unlock()
            }
            return true
        }
        target = found
        loadTokenSeq += 1
        token = loadTokenSeq
        slotTokens[apiId] = token
        slotFromRemoteSync[apiId] = fromRemoteSync
        initStatus = .initializing(apiId: target.id, name: target.name)
        statusesById[apiId] = initStatus
        if setActive {
            activeApiId = target.id
            status = initStatus
        }
        listCopy = apis
        lock.unlock()

        if setActive {
            emitState(listCopy, initStatus, target.id, fromRemoteSync: fromRemoteSync)
        } else {
            emitPoolState()
        }

        let scriptText = inMemoryScript ?? (try? storage?.getItem("\(Self.keyUserApiList)\(target.id)"))
        guard let scriptText, !scriptText.isEmpty else {
            completeSlotInit(
                apiId: target.id,
                token: token,
                newStatus: .failed(apiId: target.id, name: target.name, error: "Script content not found")
            )
            return true
        }

        let sdk = self.nativeSdk
        runtimeQueue.async { [weak self] in
            guard let self, self.isCurrentSlotToken(apiId: target.id, token: token) else { return }
            let nativeStatus = sdk.userApiLoadScriptById(
                info: NativeUserApiScriptInfo(
                    id: target.id,
                    name: target.name,
                    description: target.description,
                    version: target.version,
                    author: target.author,
                    homepage: target.homepage,
                    script: scriptText
                ),
                timeoutMs: 15_000,
                setActive: setActive
            )
            self.drainNativeLogs()
            self.completeSlotInit(apiId: target.id, token: token, newStatus: nativeStatus.toModel())
        }
        return true
    }

    public func ensureApiReady(
        _ apiId: String,
        setActive: Bool = false,
        forceReload: Bool = false,
        timeoutSec: TimeInterval = 18.0
    ) async throws -> UserApiStatus {
        if !forceReload {
            let cached = statusFor(apiId)
            if case .ready = cached {
                let nativeLive = nativeSdk.userApiStatusById(apiId: apiId).toModel()
                if case .ready = nativeLive {
                    if setActive {
                        _ = nativeSdk.userApiSetActiveScript(apiId: apiId)
                        let listCopy: [UserApiInfo] = lock.withLock {
                            activeApiId = apiId
                            status = nativeLive
                            return apis
                        }
                        emitState(listCopy, nativeLive, apiId, fromRemoteSync: false)
                    }
                    return nativeLive
                }
            }
            if case .initializing = cached {
                return try await waitForSlotInit(apiId: apiId, timeoutSec: timeoutSec)
            }
        }

        guard startLoadingSlot(apiId: apiId, setActive: setActive, forceReload: forceReload) else {
            return .failed(apiId: apiId, name: apiId, error: "Custom source not found")
        }
        return try await waitForSlotInit(apiId: apiId, timeoutSec: timeoutSec)
    }

    public func removeApi(_ apiId: String) {
        let (listCopy, wasActive, waitersToResume, removedName): ([UserApiInfo], Bool, [CheckedContinuation<UserApiStatus, Error>], String) = lock.withLock {
            let removed = apis.first(where: { $0.id == apiId })
            apis.removeAll { $0.id == apiId }
            statusesById.removeValue(forKey: apiId)
            slotTokens.removeValue(forKey: apiId)
            slotFromRemoteSync.removeValue(forKey: apiId)
            let pending = Array((slotInitWaiters.removeValue(forKey: apiId) ?? [:]).values)
            let wasAct = activeApiId == apiId
            if wasAct { activeApiId = "" }
            let name = (removed?.name.isEmpty == false ? removed?.name : nil) ?? apiId
            return (apis, wasAct, pending, name)
        }
        healthTracker.reset(apiId: apiId)
        waitersToResume.forEach { $0.resume(returning: .idle) }
        emitLifecycleLog("I", "Removed custom source '\(removedName)' (id=\(apiId))")

        if let storage, let data = try? JSONEncoder().encode(listCopy) {
            try? storage.setItem(Self.keyUserApiList, value: String(decoding: data, as: UTF8.self))
            try? storage.removeItem("\(Self.keyUserApiList)\(apiId)")
        }

        let sdk = self.nativeSdk
        runtimeQueue.async {
            sdk.userApiUnloadScriptById(apiId: apiId)
        }

        if wasActive {
            if let next = listCopy.first {
                activateApi(next.id)
            } else {
                lock.withLock { status = .idle }
                runtimeQueue.async {
                    sdk.userApiUnloadScript()
                }
                emitState(listCopy, .idle, "", fromRemoteSync: false)
            }
        } else {
            let snap = snapshot()
            emitState(snap.apis, snap.status, snap.activeApiId, fromRemoteSync: false)
        }
        onLocalApisMutated?()
    }

    /// Exports local custom sources in exact `sync-server` `user_apis` schema (`{"apis": [...], "activeApiId": "..."}`).
    public func exportSyncPayloadObject() -> [String: Any] {
        let snap = snapshot()
        let list = snap.apis
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        var arr: [[String: Any]] = []
        for info in list {
            guard let script = try? storage?.getItem("\(Self.keyUserApiList)\(info.id)"),
                  !script.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                continue
            }
            var entry: [String: Any] = [
                "id": info.id,
                "name": info.name,
                "description": info.description,
                "version": info.version,
                "author": info.author,
                "homepage": info.homepage,
                "allowShowUpdateAlert": info.allowShowUpdateAlert,
                "script": script,
                "updatedAt": info.updatedAt > 0 ? info.updatedAt : nowMs,
            ]
            if !info.sourceUrl.isEmpty {
                entry["sourceUrl"] = info.sourceUrl
            }
            arr.append(entry)
        }
        var out: [String: Any] = ["apis": arr]
        if !snap.activeApiId.isEmpty {
            out["activeApiId"] = snap.activeApiId
        }
        return out
    }

    /// Applies remote synced `user_apis` payload (`{"apis": [...]}`) without re-triggering `onLocalApisMutated`.
    public func applySyncedApisObject(_ remoteObj: [String: Any], desiredActiveId: String? = nil) {
        guard let arr = remoteObj["apis"] as? [[String: Any]] else { return }
        let existingSourceUrls: [String: String] = lock.withLock {
            Dictionary(uniqueKeysWithValues: apis.map { ($0.id, $0.sourceUrl) })
        }
        var newList: [UserApiInfo] = []
        var scripts: [String: String] = [:]
        for item in arr {
            guard let id = (item["id"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !id.isEmpty,
                  let script = item["script"] as? String,
                  !script.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                continue
            }
            let remoteSourceUrl = ((item["sourceUrl"] as? String) ?? "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            let info = UserApiInfo(
                id: id,
                name: (item["name"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? id,
                description: (item["description"] as? String) ?? "",
                version: (item["version"] as? String) ?? "",
                author: (item["author"] as? String) ?? "",
                homepage: (item["homepage"] as? String) ?? "",
                allowShowUpdateAlert: (item["allowShowUpdateAlert"] as? Bool) ?? true,
                updatedAt: max(0, (item["updatedAt"] as? NSNumber)?.int64Value ?? 0),
                sourceUrl: remoteSourceUrl.isEmpty ? (existingSourceUrls[id] ?? "") : remoteSourceUrl
            )
            newList.append(info)
            scripts[id] = script
        }

        let oldIds = Set(snapshot().apis.map(\.id))
        let newIds = Set(newList.map(\.id))
        let removedIds = oldIds.subtracting(newIds)

        if let storage, let listData = try? JSONEncoder().encode(newList) {
            try? storage.setItem(Self.keyUserApiList, value: String(decoding: listData, as: UTF8.self))
            for (id, script) in scripts {
                try? storage.setItem("\(Self.keyUserApiList)\(id)", value: script)
            }
            for rmId in removedIds {
                try? storage.removeItem("\(Self.keyUserApiList)\(rmId)")
            }
        }

        let sdk = self.nativeSdk
        let currentActive: String = lock.withLock {
            apis = newList
            for rmId in removedIds {
                statusesById.removeValue(forKey: rmId)
                slotTokens.removeValue(forKey: rmId)
            }
            return activeApiId
        }
        for rmId in removedIds {
            healthTracker.reset(apiId: rmId)
            runtimeQueue.async { sdk.userApiUnloadScriptById(apiId: rmId) }
        }

        let remoteActiveId = (remoteObj["activeApiId"] as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let preferredActiveId: String?
        if let remoteActiveId, !remoteActiveId.isEmpty, newIds.contains(remoteActiveId) {
            preferredActiveId = remoteActiveId
        } else if let desiredActiveId, !desiredActiveId.isEmpty, newIds.contains(desiredActiveId) {
            preferredActiveId = desiredActiveId
        } else {
            preferredActiveId = nil
        }

        if let preferredActiveId {
            activateApi(preferredActiveId, inMemoryScript: scripts[preferredActiveId], fromRemoteSync: true, forceReload: true)
        } else if currentActive.isEmpty, let first = newList.first {
            activateApi(first.id, inMemoryScript: scripts[first.id], fromRemoteSync: true, forceReload: true)
        } else if !currentActive.isEmpty, !newIds.contains(currentActive) {
            if let first = newList.first {
                activateApi(first.id, inMemoryScript: scripts[first.id], fromRemoteSync: true, forceReload: true)
            } else {
                let waiters: [CheckedContinuation<UserApiStatus, Error>] = lock.withLock {
                    activeApiId = ""
                    status = .idle
                    statusesById.removeAll()
                    let all = slotInitWaiters.values.flatMap(\.values)
                    slotInitWaiters.removeAll()
                    return Array(all)
                }
                waiters.forEach { $0.resume(returning: .idle) }
                runtimeQueue.async { sdk.userApiUnloadScript() }
                emitState(newList, .idle, "", fromRemoteSync: true)
            }
        } else {
            let snap = snapshot()
            emitState(snap.apis, snap.status, snap.activeApiId, fromRemoteSync: true)
        }
    }

    public func resolveMusicUrl(
        track: MusicTrack,
        preferredQuality: String,
        forceRefresh: Bool = false,
        timeoutSec: TimeInterval = 22.0
    ) async throws -> ResolvedMusicUrl {
        let active = snapshot().activeApiId
        guard !active.isEmpty else {
            throw UserApiError.notReady("Please import and enable a custom source script in Settings")
        }
        return try await resolveMusicUrlForApi(
            active,
            track: track,
            preferredQuality: preferredQuality,
            forceRefresh: forceRefresh,
            timeoutSec: timeoutSec
        )
    }

    public func resolveMusicUrlForApi(
        _ apiId: String,
        track: MusicTrack,
        preferredQuality: String,
        forceRefresh: Bool = false,
        timeoutSec: TimeInterval = 22.0
    ) async throws -> ResolvedMusicUrl {
        let currentStatus = try await ensureApiReady(apiId, setActive: (apiId == snapshot().activeApiId), timeoutSec: min(timeoutSec, 18.0))
        guard case .ready(_, let apiName, let sources) = currentStatus else {
            switch currentStatus {
            case .failed(_, _, let err): throw UserApiError.notReady(err)
            case .idle: throw UserApiError.notReady("Please import and enable a custom source script in Settings")
            case .initializing: throw UserApiError.notReady("Custom source is initializing")
            case .ready: fatalError("Unreachable")
            }
        }
        guard let cap = sources[track.source], cap.actions.contains("musicUrl") else {
            throw UserApiError.unsupportedPlatform(track.source)
        }

        let sdk = self.nativeSdk
        let nativeTrack = track.toNative()
        do {
            let res = try await runBlocking {
                let r = try sdk.userApiResolveMusicUrlById(
                    apiId: apiId,
                    track: nativeTrack,
                    preferredQuality: preferredQuality,
                    forceRefresh: forceRefresh
                )
                return ResolvedMusicUrl(url: r.url, actualQuality: r.actualQuality, apiId: apiId, apiName: apiName)
            }
            drainNativeLogs()
            return res
        } catch let err as NativeSdkError {
            drainNativeLogs()
            switch err {
            case .Timeout:
                throw UserApiError.timeout
            case .UserApiNotReady(let reason):
                throw UserApiError.notReady(reason)
            case .UserApiFailed(let reason):
                throw UserApiError.failed(reason)
            case .SsrfBlocked(let reason):
                throw UserApiError.failed(reason)
            case .Network(let reason):
                throw UserApiError.failed(reason)
            case .InvalidInput(let reason):
                throw UserApiError.failed(reason)
            default:
                throw UserApiError.failed(err.localizedDescription)
            }
        }
    }

    public func resolveMusicUrlWithAutoSwitch(
        track: MusicTrack,
        preferredQuality: String,
        sdkRegistry: MusicSdkRegistry,
        settings: AppSettings,
        forceRefresh: Bool = false,
        excludedPairs: Set<ApiPlatformPair> = [],
        reasonTag: String = "play"
    ) async throws -> ResolvedTrackStream {
        let snap = snapshot()
        let active = snap.activeApiId.isEmpty ? settings.apiSource : snap.activeApiId
        defer { emitPoolState() }
        return try await UserApiAutoSwitchOrchestrator.resolve(
            track: track,
            preferredQuality: preferredQuality,
            forceRefresh: forceRefresh,
            apis: snap.apis,
            activeApiId: active,
            priorityIds: settings.apiSourcePriority,
            disabledFallbackIds: Set(settings.apiSourceDisabledFallbackIds),
            autoSwitchApiSource: settings.autoSwitchApiSource,
            autoSwitchPlatform: settings.autoSwitchPlatform,
            autoSwitchQuality: settings.autoSwitchQuality,
            sourceOrder: settings.sourceOrder,
            healthTracker: healthTracker,
            excludedPairs: excludedPairs,
            reasonTag: reasonTag,
            getCachedStatus: { [weak self] id in
                self?.statusFor(id) ?? .idle
            },
            ensureApiReady: { [weak self] id in
                guard let self else { return .idle }
                return try await self.ensureApiReady(id, setActive: (id == self.snapshot().activeApiId))
            },
            resolveOnApi: { [weak self] id, target, quality, refresh in
                guard let self else { throw UserApiError.notReady("Repository deallocated") }
                return try await self.resolveMusicUrlForApi(id, track: target, preferredQuality: quality, forceRefresh: refresh)
            },
            findOtherSources: { target, allowed in
                await sdkRegistry.findOtherSources(for: target, allowedSources: Set(allowed), limit: 12)
            },
            onApiEnteredGlobalCooldown: { [weak self] cooledId in
                self?.tryPromoteStandbyPrimary(failedApiId: cooledId, settings: settings)
            },
            onDiagnosticLog: { [weak self] level, msg in
                if let handler = self?.onAutoSwitchLog {
                    handler(level, msg)
                } else {
                    self?.onLog?(level, msg)
                }
            }
        )
    }

    public func recordPlaybackError(apiId: String?, platform: String?, settings: AppSettings) {
        guard let apiId, !apiId.isEmpty else { return }
        let cooled = healthTracker.recordFailure(apiId: apiId, platform: platform ?? "", kind: .resolveOrPlayError)
        emitPoolState()
        if cooled {
            tryPromoteStandbyPrimary(failedApiId: apiId, settings: settings)
        }
    }

    public func tryPromoteStandbyPrimary(failedApiId: String, settings: AppSettings) {
        guard settings.autoSwitchApiSource else { return }
        let snap = snapshot()
        guard snap.activeApiId == failedApiId else { return }
        let failedName = snap.apis.first(where: { $0.id == failedApiId })?.name
        guard let next = UserApiAutoSwitchOrchestrator.pickAutoPromotionTarget(
            apis: snap.apis,
            failedApiId: failedApiId,
            priorityIds: settings.apiSourcePriority,
            disabledFallbackIds: Set(settings.apiSourceDisabledFallbackIds),
            healthTracker: healthTracker,
            statusesById: statusesSnapshot()
        ) else {
            return
        }
        onLog?("warn", "Primary custom source '\(failedName ?? failedApiId)' entered cooldown/failed; promoting standby '\(next.name)'")
        activateApi(next.id, fromRemoteSync: false)
        onAutoPromotedPrimary?(failedName, next.name)
    }

    private func drainNativeLogs() {
        let entries = nativeSdk.userApiDrainLogs()
        for entry in entries {
            onLog?(entry.level, entry.message)
        }
    }

    private func waitForSlotInit(apiId: String, timeoutSec: TimeInterval) async throws -> UserApiStatus {
        let waiterId = UUID()
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { cont in
                lock.lock()
                if Task.isCancelled {
                    lock.unlock()
                    cont.resume(throwing: CancellationError())
                    return
                }
                let cur = statusesById[apiId] ?? .idle
                if case .initializing = cur {
                    var slotMap = slotInitWaiters[apiId] ?? [:]
                    slotMap[waiterId] = cont
                    slotInitWaiters[apiId] = slotMap
                    lock.unlock()
                    DispatchQueue.global().asyncAfter(deadline: .now() + timeoutSec) { [weak self] in
                        guard let self else { return }
                        self.lock.lock()
                        var slotMap = self.slotInitWaiters[apiId] ?? [:]
                        let pending = slotMap.removeValue(forKey: waiterId)
                        self.slotInitWaiters[apiId] = slotMap
                        self.lock.unlock()
                        pending?.resume(throwing: UserApiError.timeout)
                    }
                } else {
                    lock.unlock()
                    cont.resume(returning: cur)
                }
            }
        } onCancel: { [weak self] in
            guard let self else { return }
            self.lock.lock()
            var slotMap = self.slotInitWaiters[apiId] ?? [:]
            let pending = slotMap.removeValue(forKey: waiterId)
            self.slotInitWaiters[apiId] = slotMap
            self.lock.unlock()
            pending?.resume(throwing: CancellationError())
        }
    }

    private func completeSlotInit(apiId: String, token: Int64, newStatus: UserApiStatus) {
        let result: (waiters: [CheckedContinuation<UserApiStatus, Error>], shouldEmitPrimary: Bool, fromRemote: Bool, listCopy: [UserApiInfo], activeId: String)? = lock.withLock {
            guard slotTokens[apiId] == token else { return nil }
            statusesById[apiId] = newStatus
            let isPrimary = (activeApiId == apiId)
            if isPrimary {
                status = newStatus
            }
            let fromRemote = slotFromRemoteSync[apiId] ?? false
            let pending = Array((slotInitWaiters.removeValue(forKey: apiId) ?? [:]).values)
            return (pending, isPrimary, fromRemote, apis, activeApiId)
        }
        guard let result else { return }
        result.waiters.forEach { $0.resume(returning: newStatus) }
        if result.shouldEmitPrimary {
            emitState(result.listCopy, newStatus, result.activeId, fromRemoteSync: result.fromRemote)
        } else {
            emitPoolState()
        }
    }

    private func loadStoredApiList() -> [UserApiInfo]? {
        guard let raw = try? storage?.getItem(Self.keyUserApiList),
              let data = raw.data(using: .utf8),
              let list = try? JSONDecoder().decode([UserApiInfo].self, from: data) else {
            return nil
        }
        return list
    }
}
