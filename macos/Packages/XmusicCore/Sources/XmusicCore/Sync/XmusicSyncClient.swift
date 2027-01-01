import Foundation

public struct XmusicSyncDevice: Equatable, Identifiable, Sendable {
    public let id: String
    public let name: String
    public let platform: String
    public let createdAt: Int64
    public let lastSeenAt: Int64
    public let online: Bool
}

public struct XmusicSyncRevisionInfo: Equatable, Identifiable, Sendable {
    public var id: String { "\(module)_\(revision)" }
    public let module: String
    public let revision: Int64
    public let sha256: String
    public let createdAt: Int64
    public let deviceId: String
    public let sizeBytes: Int
}

public struct XmusicSyncState: Equatable, Sendable {
    public var isPaired: Bool = false
    public var serverUrl: String = ""
    public var serverName: String = ""
    public var deviceId: String = ""
    public var deviceName: String = ""
    public var enabledModules: Set<String> = Set(SyncModule.defaultEnabled.map(\.rawValue))
    public var isConnecting: Bool = false
    public var isConnected: Bool = false
    public var isSyncing: Bool = false
    public var lastSyncAt: Int64 = 0
    public var lastError: String? = nil
    public var statusMessage: String = ""
    public var deviceCount: Int = 0

    public init() {}
}

public enum XmusicSyncError: Error, LocalizedError, Sendable {
    case notPaired
    case unauthorized
    case invalidModule
    case httpError(String)

    public var errorDescription: String? {
        switch self {
        case .notPaired: return "Not paired with a sync server"
        case .unauthorized: return "Device token expired or revoked, please pair again"
        case .invalidModule: return "Invalid sync module"
        case .httpError(let msg): return msg
        }
    }
}

/// Reports a finished WebSocket handshake. Pinging before that point can crash inside CFNetwork
/// when the connection fails at the same moment, e.g. while the network is still down after sleep.
private final class WebSocketOpenObserver: NSObject, URLSessionWebSocketDelegate, @unchecked Sendable {
    private let onOpen: @Sendable (URLSessionWebSocketTask) -> Void

    init(onOpen: @escaping @Sendable (URLSessionWebSocketTask) -> Void) {
        self.onOpen = onOpen
    }

    func urlSession(
        _ session: URLSession,
        webSocketTask: URLSessionWebSocketTask,
        didOpenWithProtocol protocol: String?
    ) {
        onOpen(webSocketTask)
    }
}

/// Resumes its continuation once; the pong handler may fire again when the connection drops mid-ping.
private final class PongContinuation: @unchecked Sendable {
    private let lock = NSLock()
    private var continuation: CheckedContinuation<Bool, Never>?

    init(_ continuation: CheckedContinuation<Bool, Never>) {
        self.continuation = continuation
    }

    func resume(returning ok: Bool) {
        let pending = lock.withLock {
            defer { continuation = nil }
            return continuation
        }
        pending?.resume(returning: ok)
    }
}

/// Full 6-module self-hosted cloud sync client communicating with Go `sync-server`.
/// Mirrors Android `XmusicSyncClient.kt`:
/// - `POST /api/v1/auth/pair` with `platform = "macos"`
/// - `GET /api/v1/sync/summary`, `GET /api/v1/sync/modules/{mod}`, `POST /api/v1/sync/modules/{mod}` (GZIP)
/// - `GET /api/v1/devices`, `DELETE /api/v1/devices/{id}`, module history & rollback
/// - `URLSessionWebSocketTask` `/api/v1/ws` with `Authorization: Bearer <token>`, 30s ping heartbeat & backoff reconnect.
public actor XmusicSyncClient {
    private static let reconnectDelaysSec: [UInt64] = [2, 4, 8, 15, 30]
    private static let allModules: [String] = SyncModule.allCases.map(\.rawValue)

    private static let tokenAccountPrefix = "sync_token_"
    private let storage: XmusicStorageEngine
    private let playlists: PlaylistRepository
    private let stats: ListeningStatsRepository
    private let userApis: UserApiRepository
    private let tokenStore: any SyncTokenStore
    private let session: URLSession
    private let getCurrentSettings: @Sendable () -> AppSettings
    private let applyRestoredSettings: @Sendable (AppSettings, String) -> Void
    private let onEqProfilesRestored: (@Sendable () -> Void)?
    private let onStateChanged: (@Sendable (XmusicSyncState) -> Void)?
    private let onLog: (@Sendable (LogLevel, String, String) -> Void)?
    private let onLifecycleLog: (@Sendable (LogLevel, String, String) -> Void)?

    private var config: StoredSyncConfig
    private var tokenStoredInKeychain = false
    private var state = XmusicSyncState()
    private var applyingRemoteModule: String?
    private var inForeground = true
    private var isSystemAsleep = false

    private var isSyncLocked = false
    private var syncLockWaiters: [CheckedContinuation<Void, Never>] = []
    private var dirtyGenerations: [String: UInt64] = [:]

    private let debounceDelay: Duration
    private let statsDebounceDelay: Duration
    /// Modules still waiting to upload. Entries leave as soon as their upload starts.
    private var debounceTasks: [String: Task<Void, Never>] = [:]
    /// Debounced uploads in progress; only unpairing cancels these.
    private var uploadTasks: [String: Task<Void, Never>] = [:]
    private var wsTask: URLSessionWebSocketTask?
    private var wsReceiveTask: Task<Void, Never>?
    private var wsHeartbeatTask: Task<Void, Never>?
    private var reconnectTask: Task<Void, Never>?
    private var reconnectAttempt = 0

    public init(
        storage: XmusicStorageEngine,
        playlists: PlaylistRepository,
        stats: ListeningStatsRepository,
        userApis: UserApiRepository,
        session: URLSession? = nil,
        tokenStore: any SyncTokenStore = KeychainSyncTokenStore(),
        debounceDelay: Duration = .milliseconds(2_500),
        statsDebounceDelay: Duration = .seconds(15),
        getCurrentSettings: @escaping @Sendable () -> AppSettings,
        applyRestoredSettings: @escaping @Sendable (AppSettings, String) -> Void,
        onEqProfilesRestored: (@Sendable () -> Void)? = nil,
        onStateChanged: (@Sendable (XmusicSyncState) -> Void)? = nil,
        onLog: (@Sendable (LogLevel, String, String) -> Void)? = nil,
        onLifecycleLog: (@Sendable (LogLevel, String, String) -> Void)? = nil
    ) {
        self.storage = storage
        self.playlists = playlists
        self.stats = stats
        self.userApis = userApis
        self.tokenStore = tokenStore
        self.debounceDelay = debounceDelay
        self.statsDebounceDelay = statsDebounceDelay
        if let session {
            self.session = session
        } else {
            let cfg = URLSessionConfiguration.default
            cfg.timeoutIntervalForRequest = 30
            cfg.timeoutIntervalForResource = 60
            self.session = URLSession(configuration: cfg)
        }
        self.getCurrentSettings = getCurrentSettings
        self.applyRestoredSettings = applyRestoredSettings
        self.onEqProfilesRestored = onEqProfilesRestored
        self.onStateChanged = onStateChanged
        self.onLog = onLog
        self.onLifecycleLog = onLifecycleLog

        var loaded = XmusicSyncContract.parseConfigJSON(try? storage.getItem(XmusicSyncContract.keyConfig))
        var inKeychain = false
        if !loaded.deviceId.isEmpty {
            let acct = "\(Self.tokenAccountPrefix)\(loaded.deviceId)"
            if let kcToken = tokenStore.loadToken(account: acct), !kcToken.isEmpty {
                loaded.token = kcToken
                inKeychain = true
            } else if !loaded.token.isEmpty {
                if tokenStore.saveToken(loaded.token, account: acct) {
                    inKeychain = true
                    var persisted = loaded
                    persisted.token = ""
                    if let serialized = try? XmusicSyncContract.serializeConfigJSON(persisted) {
                        try? storage.setItem(XmusicSyncContract.keyConfig, value: serialized)
                    }
                }
            }
        }
        self.tokenStoredInKeychain = inKeychain
        self.config = loaded
        self.state.isPaired = loaded.isPaired
        self.state.serverUrl = loaded.serverUrl
        self.state.serverName = loaded.serverName
        self.state.deviceId = loaded.deviceId
        self.state.deviceName = loaded.deviceName
        self.state.enabledModules = loaded.enabledModules
        self.state.lastSyncAt = loaded.lastSyncAt
    }

    public func currentState() -> XmusicSyncState {
        state
    }

    public func currentConfig() -> StoredSyncConfig {
        config
    }

    public func startIfPaired() async {
        inForeground = true
        isSystemAsleep = false
        guard config.isPaired else { return }
        openWebSocketIfNeeded()
        await syncAllInternal(forceInitialPush: false)
    }

    public func onAppInactive() async {
        inForeground = false
        reconnectTask?.cancel()
        reconnectTask = nil
        closeWebSocket(reason: "Inactive")
        if config.isPaired && (!config.dirtyModules.isEmpty || !debounceTasks.isEmpty) {
            for t in debounceTasks.values { t.cancel() }
            debounceTasks.removeAll()
            await syncAllInternal(forceInitialPush: false)
        }
    }

    /// Drops the live connection so background wakes with the lid closed don't keep reconnecting.
    public func onSystemWillSleep() {
        isSystemAsleep = true
        closeWebSocket(reason: "Sleep")
    }

    public func onSystemDidWake() {
        isSystemAsleep = false
        guard wsTask == nil else { return }
        reconnectAttempt = 0
        scheduleReconnect()
    }

    public func pair(serverUrl rawUrl: String, secret: String, deviceName: String) async throws {
        let baseUrl = try XmusicSyncContract.normalizeServerURL(rawUrl)
        let cleanSecret = secret.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanSecret.isEmpty else {
            throw XmusicSyncError.httpError("Pair code or master key cannot be empty")
        }
        let cleanName = deviceName.trimmingCharacters(in: .whitespacesAndNewlines)
        let finalName = cleanName.isEmpty ? (Host.current().localizedName ?? "Mac") : cleanName

        state.isConnecting = true
        state.lastError = nil
        emitState()

        do {
            let reqBody: [String: Any] = [
                "secret": cleanSecret,
                "deviceName": finalName,
                "platform": XmusicSyncContract.platformName,
            ]
            let resp = try await executeJSONRequest(
                urlString: "\(baseUrl)/api/v1/auth/pair",
                method: "POST",
                token: nil,
                jsonObject: reqBody,
                gzip: false
            )
            guard let deviceId = resp["deviceId"] as? String, !deviceId.isEmpty,
                  let token = resp["token"] as? String, !token.isEmpty else {
                throw XmusicSyncError.httpError("Invalid pair response from server")
            }
            let serverName = (resp["serverName"] as? String) ?? ""
            let returnedDeviceName = (resp["deviceName"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? finalName

            let prevDeviceId = config.deviceId
            if !prevDeviceId.isEmpty && prevDeviceId != deviceId {
                tokenStore.deleteToken(account: "\(Self.tokenAccountPrefix)\(prevDeviceId)")
            }
            tokenStoredInKeychain = tokenStore.saveToken(token, account: "\(Self.tokenAccountPrefix)\(deviceId)")
            updateConfig { prev in
                var next = prev
                next.serverUrl = baseUrl
                next.serverName = serverName
                next.deviceId = deviceId
                next.deviceName = returnedDeviceName
                next.token = token
                next.revisions = [:]
                // Do not mark settings dirty on fresh pairing so existing server settings are pulled first.
                next.dirtyModules = prev.enabledModules.subtracting([SyncModule.settings.rawValue])
                next.statsEpoch = 0
                return next
            }
            state.isConnecting = false
            state.lastError = nil
            state.statusMessage = "Paired"
            emitState()
            emitLifecycleLog(.info, "Sync", "Paired device \(returnedDeviceName) (\(deviceId)) with \(baseUrl)")

            openWebSocketIfNeeded()
            await syncAllInternal(forceInitialPush: true)
        } catch {
            state.isConnecting = false
            state.lastError = error.localizedDescription
            emitState()
            onLog?(.error, "Sync", "Pair failed: \(error.localizedDescription)")
            throw error
        }
    }

    public func unpair() async {
        let old = config
        closeWebSocket(reason: "Unpaired")
        for t in debounceTasks.values { t.cancel() }
        debounceTasks.removeAll()
        for t in uploadTasks.values { t.cancel() }
        uploadTasks.removeAll()
        if !old.deviceId.isEmpty {
            tokenStore.deleteToken(account: "\(Self.tokenAccountPrefix)\(old.deviceId)")
        }
        tokenStoredInKeychain = false

        updateConfig { prev in
            var next = prev
            next.deviceId = ""
            next.token = ""
            next.revisions = [:]
            next.dirtyModules = []
            next.statsEpoch = 0
            return next
        }
        state.isConnected = false
        state.isConnecting = false
        state.isSyncing = false
        state.lastError = nil
        state.statusMessage = ""
        state.deviceCount = 0
        emitState()

        if old.isPaired {
            emitLifecycleLog(.info, "Sync", "Unpaired from \(old.serverUrl) (deviceId=\(old.deviceId))")
            _ = try? await executeJSONRequest(
                urlString: "\(old.serverUrl)/api/v1/devices/\(old.deviceId)",
                method: "DELETE",
                token: old.token,
                jsonObject: nil,
                gzip: false
            )
        }
    }

    public func setModuleEnabled(_ module: SyncModule, enabled: Bool) async {
        let id = module.rawValue
        updateConfig { prev in
            var next = prev
            if enabled {
                next.enabledModules.insert(id)
                next.dirtyModules.insert(id)
            } else {
                next.enabledModules.remove(id)
                next.dirtyModules.remove(id)
            }
            return next
        }
        if enabled && config.isPaired {
            await syncSingleModuleInternal(id)
        }
    }

    public func markDirty(_ module: SyncModule) {
        let id = module.rawValue
        guard applyingRemoteModule != id else { return }
        guard config.isPaired, config.enabledModules.contains(id) else { return }

        dirtyGenerations[id] = (dirtyGenerations[id] ?? 0) &+ 1
        updateConfig { prev in
            var next = prev
            next.dirtyModules.insert(id)
            return next
        }
        scheduleModuleDebounce(id)
    }

    private func scheduleModuleDebounce(_ moduleId: String) {
        let isStats = moduleId == SyncModule.listeningStats.rawValue
        // Playback records stats about as often as this delay, so restarting the wait would postpone the upload forever.
        if isStats && debounceTasks[moduleId] != nil { return }

        let delay = isStats ? statsDebounceDelay : debounceDelay
        debounceTasks[moduleId]?.cancel()
        debounceTasks[moduleId] = Task { [weak self] in
            try? await Task.sleep(for: delay)
            await self?.runDebouncedSync(moduleId)
        }
    }

    /// Moves the module from waiting to uploading in one step, so later edits schedule another upload
    /// instead of cancelling the request already on its way.
    private func runDebouncedSync(_ moduleId: String) async {
        guard !Task.isCancelled else { return }
        uploadTasks[moduleId] = debounceTasks.removeValue(forKey: moduleId)
        await syncSingleModuleInternal(moduleId)
        uploadTasks[moduleId] = nil
    }

    private func withSyncLock<T>(_ body: () async throws -> T) async rethrows -> T {
        if isSyncLocked {
            await withCheckedContinuation { cont in
                syncLockWaiters.append(cont)
            }
        }
        isSyncLocked = true
        defer {
            if !syncLockWaiters.isEmpty {
                let next = syncLockWaiters.removeFirst()
                next.resume()
            } else {
                isSyncLocked = false
            }
        }
        return try await body()
    }

    private func handleStatsEpochIfAdvanced(_ serverEpoch: Int64) {
        guard serverEpoch > 0, serverEpoch > config.statsEpoch else { return }
        stats.resetLocalShard()
        updateConfig { prev in
            var next = prev
            if serverEpoch > next.statsEpoch {
                next.statsEpoch = serverEpoch
            }
            return next
        }
    }

    public func syncNow() async {
        guard config.isPaired else { return }
        openWebSocketIfNeeded()
        await syncAllInternal(forceInitialPush: false)
    }

    public func listDevices() async throws -> [XmusicSyncDevice] {
        guard config.isPaired else { throw XmusicSyncError.notPaired }
        let obj = try await executeJSONRequest(
            urlString: "\(config.serverUrl)/api/v1/devices",
            method: "GET",
            token: config.token,
            jsonObject: nil,
            gzip: false
        )
        let arr = (obj["devices"] as? [[String: Any]]) ?? []
        let devices = arr.map { d in
            XmusicSyncDevice(
                id: (d["id"] as? String) ?? "",
                name: (d["name"] as? String) ?? "",
                platform: (d["platform"] as? String) ?? "",
                createdAt: (d["createdAt"] as? NSNumber)?.int64Value ?? 0,
                lastSeenAt: (d["lastSeenAt"] as? NSNumber)?.int64Value ?? 0,
                online: (d["online"] as? Bool) ?? false
            )
        }
        state.deviceCount = devices.count
        emitState()
        return devices
    }

    public func revokeDevice(_ targetDeviceId: String) async throws {
        guard config.isPaired else { throw XmusicSyncError.notPaired }
        _ = try await executeJSONRequest(
            urlString: "\(config.serverUrl)/api/v1/devices/\(targetDeviceId)",
            method: "DELETE",
            token: config.token,
            jsonObject: nil,
            gzip: false
        )
        if targetDeviceId == config.deviceId {
            await unpair()
        }
    }

    public func fetchModuleHistory(_ module: SyncModule) async throws -> [XmusicSyncRevisionInfo] {
        guard config.isPaired else { throw XmusicSyncError.notPaired }
        let obj = try await executeJSONRequest(
            urlString: "\(config.serverUrl)/api/v1/sync/modules/\(module.rawValue)/history",
            method: "GET",
            token: config.token,
            jsonObject: nil,
            gzip: false
        )
        let arr = (obj["history"] as? [[String: Any]]) ?? []
        return arr.map { r in
            XmusicSyncRevisionInfo(
                module: (r["module"] as? String) ?? module.rawValue,
                revision: (r["revision"] as? NSNumber)?.int64Value ?? 0,
                sha256: (r["sha256"] as? String) ?? "",
                createdAt: (r["createdAt"] as? NSNumber)?.int64Value ?? 0,
                deviceId: (r["deviceId"] as? String) ?? "",
                sizeBytes: (r["sizeBytes"] as? NSNumber)?.intValue ?? 0
            )
        }
    }

    public func rollbackModule(_ module: SyncModule, revision: Int64) async throws -> Int64 {
        try await withSyncLock {
            guard config.isPaired else { throw XmusicSyncError.notPaired }
            let activeToken = config.token
            let resp = try await executeJSONRequest(
                urlString: "\(config.serverUrl)/api/v1/sync/modules/\(module.rawValue)/rollback",
                method: "POST",
                token: activeToken,
                jsonObject: ["revision": revision],
                gzip: false
            )
            let newRev = (resp["revision"] as? NSNumber)?.int64Value ?? 0
            if module == .listeningStats {
                let serverEpoch = (resp["statsEpoch"] as? NSNumber)?.int64Value ?? 0
                stats.resetLocalShard()
                if serverEpoch > config.statsEpoch {
                    updateConfig { prev in
                        var next = prev
                        next.statsEpoch = serverEpoch
                        return next
                    }
                }
            }
            if let payload = resp["payload"] as? [String: Any] {
                applyRemoteModulePayload(module.rawValue, payload: payload)
            }
            updateConfig { prev in
                var next = prev
                next.revisions[module.rawValue] = newRev
                next.dirtyModules.remove(module.rawValue)
                next.lastSyncAt = Int64(Date().timeIntervalSince1970 * 1000)
                return next
            }
            return newRev
        }
    }

    // MARK: - Core Sync Engine

    private func syncAllInternal(forceInitialPush: Bool) async {
        await withSyncLock {
            guard config.isPaired else { return }
            let activeToken = config.token
            state.isSyncing = true
            state.lastError = nil
            emitState()

            do {
                let summary = try await executeJSONRequest(
                    urlString: "\(config.serverUrl)/api/v1/sync/summary",
                    method: "GET",
                    token: activeToken,
                    jsonObject: nil,
                    gzip: false
                )
                let deviceCount = (summary["deviceCount"] as? NSNumber)?.intValue ?? state.deviceCount
                let serverName = (summary["serverName"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? config.serverName
                let remoteModules = (summary["modules"] as? [String: Any]) ?? [:]
                let serverStatsEpoch = (summary["statsEpoch"] as? NSNumber)?.int64Value ?? 0
                handleStatsEpochIfAdvanced(serverStatsEpoch)
                state.deviceCount = deviceCount
                state.serverName = serverName
                emitState()

                for module in Self.allModules {
                    guard config.isPaired, config.token == activeToken else { break }
                    guard config.enabledModules.contains(module) else { continue }
                    let localRev = config.revisions[module] ?? 0
                    let remoteRev = ((remoteModules[module] as? [String: Any])?["revision"] as? NSNumber)?.int64Value ?? 0
                    let isDirty = config.dirtyModules.contains(module)

                    if module == SyncModule.settings.rawValue && localRev == 0 && remoteRev > 0 && !isDirty {
                        try await pullModule(module)
                    } else if isDirty || (forceInitialPush && localRev == 0) {
                        try await pushModule(module, baseRevision: localRev)
                    } else if remoteRev > localRev {
                        try await pullModule(module)
                    } else if localRev == 0 && remoteRev == 0 {
                        try await pushModule(module, baseRevision: 0)
                    }
                }

                updateConfig { prev in
                    var next = prev
                    next.serverName = serverName
                    next.lastSyncAt = Int64(Date().timeIntervalSince1970 * 1000)
                    return next
                }
                state.isSyncing = false
                state.lastError = nil
                state.statusMessage = "Synced"
                emitState()
                emitLifecycleLog(.info, "Sync", "Full sync completed (\(deviceCount) devices)")
            } catch XmusicSyncError.unauthorized {
                onLog?(.error, "Sync", "Full sync unauthorized (401)")
                handleUnauthorized(forToken: activeToken)
            } catch {
                state.isSyncing = false
                state.lastError = error.localizedDescription
                emitState()
                onLog?(.error, "Sync", "Full sync failed: \(error.localizedDescription)")
            }
        }
    }

    private func emitLifecycleLog(_ level: LogLevel, _ tag: String, _ message: String) {
        if let onLifecycleLog {
            onLifecycleLog(level, tag, message)
        } else {
            onLog?(level, tag, message)
        }
    }

    private func syncSingleModuleInternal(_ module: String) async {
        await withSyncLock {
            guard config.isPaired, config.enabledModules.contains(module) else { return }
            let activeToken = config.token
            state.isSyncing = true
            state.lastError = nil
            emitState()

            do {
                let localRev = config.revisions[module] ?? 0
                if config.dirtyModules.contains(module) {
                    try await pushModule(module, baseRevision: localRev)
                } else {
                    try await pullModule(module)
                }
                updateConfig { prev in
                    var next = prev
                    next.lastSyncAt = Int64(Date().timeIntervalSince1970 * 1000)
                    return next
                }
                state.isSyncing = false
                state.lastError = nil
                state.statusMessage = "Synced"
                emitState()
                onLog?(.info, "Sync", "Module synced: \(module)")
            } catch XmusicSyncError.unauthorized {
                onLog?(.error, "Sync", "Module sync [\(module)] unauthorized (401)")
                handleUnauthorized(forToken: activeToken)
            } catch {
                state.isSyncing = false
                state.lastError = error.localizedDescription
                emitState()
                onLog?(.error, "Sync", "Module sync [\(module)] failed: \(error.localizedDescription)")
            }
        }
    }

    private func pushModule(_ module: String, baseRevision: Int64) async throws {
        let genBeforePush = dirtyGenerations[module] ?? 0
        let payloadObj = exportLocalModulePayload(module)
        let reqBody: [String: Any] = [
            "baseRevision": baseRevision,
            "payload": payloadObj,
        ]
        let resp = try await executeJSONRequest(
            urlString: "\(config.serverUrl)/api/v1/sync/modules/\(module)",
            method: "POST",
            token: config.token,
            jsonObject: reqBody,
            gzip: true
        )
        let newRev = (resp["revision"] as? NSNumber)?.int64Value ?? baseRevision
        let merged = (resp["merged"] as? Bool) ?? false
        if module == SyncModule.listeningStats.rawValue {
            let serverEpoch = (resp["statsEpoch"] as? NSNumber)?.int64Value ?? 0
            handleStatsEpochIfAdvanced(serverEpoch)
        }
        let mutatedDuringPush = (dirtyGenerations[module] ?? 0) != genBeforePush
        if (merged && !mutatedDuringPush) || module == SyncModule.listeningStats.rawValue {
            if let serverPayload = resp["payload"] as? [String: Any] {
                applyRemoteModulePayload(module, payload: serverPayload)
            }
        }
        updateConfig { prev in
            var next = prev
            next.revisions[module] = newRev
            if mutatedDuringPush {
                next.dirtyModules.insert(module)
            } else {
                next.dirtyModules.remove(module)
            }
            return next
        }
        if mutatedDuringPush {
            scheduleModuleDebounce(module)
        }
    }

    private func pullModule(_ module: String) async throws {
        let localRev = config.revisions[module] ?? 0
        let genBeforePull = dirtyGenerations[module] ?? 0
        let resp = try await executeJSONRequest(
            urlString: "\(config.serverUrl)/api/v1/sync/modules/\(module)",
            method: "GET",
            token: config.token,
            jsonObject: nil,
            gzip: false
        )
        let rev = (resp["revision"] as? NSNumber)?.int64Value ?? 0
        if module == SyncModule.listeningStats.rawValue {
            let serverEpoch = (resp["statsEpoch"] as? NSNumber)?.int64Value ?? 0
            handleStatsEpochIfAdvanced(serverEpoch)
        }
        let mutatedDuringPull = (dirtyGenerations[module] ?? 0) != genBeforePull || config.dirtyModules.contains(module)
        if rev > localRev, !mutatedDuringPull, let payload = resp["payload"] as? [String: Any] {
            applyRemoteModulePayload(module, payload: payload)
            updateConfig { prev in
                var next = prev
                next.revisions[module] = rev
                next.dirtyModules.remove(module)
                return next
            }
        }
    }

    // MARK: - Module Payload Export / Apply

    private func exportLocalModulePayload(_ module: String) -> [String: Any] {
        switch module {
        case SyncModule.playlists.rawValue:
            return playlists.exportSyncPayloadObject()
        case SyncModule.listeningStats.rawValue:
            return stats.exportLocalShardObject()
        case SyncModule.settings.rawValue:
            let raw = (try? storage.getItem(SettingsCodec.keySetting))
                ?? (try? SettingsCodec.mergeSettingsJSON(existingRawJSON: nil, settings: getCurrentSettings()))
                ?? "{}"
            let includeApi = config.enabledModules.contains(SyncModule.userApis.rawValue)
            return SettingsCodec.exportSyncableSettings(rawJSON: raw, includeApiSource: includeApi)
        case SyncModule.eqProfiles.rawValue:
            let existingRaw = try? storage.getItem(DspConfig.keyProfiles)
            return DspConfig.exportSyncableProfilesObject(existingRaw: existingRaw)
        case SyncModule.dislikeRules.rawValue:
            let rules = (try? storage.getItem(BackupCodec.keyDislike)) ?? ""
            return ["rules": rules]
        case SyncModule.userApis.rawValue:
            return userApis.exportSyncPayloadObject()
        default:
            return [:]
        }
    }

    private func applyRemoteModulePayload(_ module: String, payload: [String: Any]) {
        applyingRemoteModule = module
        defer { applyingRemoteModule = nil }

        switch module {
        case SyncModule.playlists.rawValue:
            let (defList, loveList, userLists) = BackupCodec.parsePlaylistPayload(payload)
            let hasDefault = payload["defaultList"] != nil
            let hasLove = payload["loveList"] != nil
            let hasUserList = payload["userList"] != nil
            if hasDefault || hasLove || hasUserList {
                playlists.applyRestoredPlaylists(
                    defaultTracks: hasDefault ? defList : nil,
                    loveTracks: hasLove ? loveList : nil,
                    userLists: hasUserList ? userLists : nil
                )
            }
        case SyncModule.listeningStats.rawValue:
            stats.applySyncedAggregatedStats(payload)
        case SyncModule.settings.rawValue:
            let currentRaw = try? storage.getItem(SettingsCodec.keySetting)
            let includeApi = config.enabledModules.contains(SyncModule.userApis.rawValue)
            if let merged = try? SettingsCodec.mergeRemoteSettingsPreservingLocal(
                currentRawJSON: currentRaw,
                remoteObj: payload,
                includeApiSource: includeApi
            ) {
                try? storage.setItem(SettingsCodec.keySetting, value: merged)
                let parsed = SettingsCodec.parseSettingsJSON(merged)
                applyRestoredSettings(parsed, merged)
            }
        case SyncModule.eqProfiles.rawValue:
            let existingRaw = try? storage.getItem(DspConfig.keyProfiles)
            let profiles = DspConfig.parseCustomProfiles(from: payload)
            if let merged = try? DspConfig.serializeProfilesJSON(existingRaw: existingRaw, profiles: profiles) {
                try? storage.setItem(DspConfig.keyProfiles, value: merged)
                onEqProfilesRestored?()
            }
        case SyncModule.dislikeRules.rawValue:
            let rules = (payload["rules"] as? String) ?? ""
            try? storage.setItem(BackupCodec.keyDislike, value: rules)
        case SyncModule.userApis.rawValue:
            let desiredActive = getCurrentSettings().apiSource
            userApis.applySyncedApisObject(payload, desiredActiveId: desiredActive)
        default:
            break
        }
    }

    // MARK: - WebSocket Live Push & 30s Heartbeat

    private func openWebSocketIfNeeded() {
        guard inForeground, !isSystemAsleep, config.isPaired, wsTask == nil else { return }
        let wsUrlStr = XmusicSyncContract.toWebSocketURL(config.serverUrl)
        guard let url = URL(string: wsUrlStr) else { return }

        var req = URLRequest(url: url)
        req.setValue("Bearer \(config.token)", forHTTPHeaderField: "Authorization")

        state.isConnecting = true
        emitState()

        let task = session.webSocketTask(with: req)
        wsTask = task
        task.delegate = WebSocketOpenObserver { [weak self] openedTask in
            Task { await self?.handleWebSocketOpened(task: openedTask) }
        }
        task.resume()

        wsReceiveTask?.cancel()
        wsReceiveTask = Task { [weak self, weak task] in
            guard let task else { return }
            while !Task.isCancelled {
                do {
                    let message = try await task.receive()
                    await self?.markWebSocketConnected(task: task)
                    switch message {
                    case .string(let text):
                        await self?.handleWebSocketText(text)
                    case .data(let data):
                        await self?.handleWebSocketText(String(decoding: data, as: UTF8.self))
                    @unknown default:
                        break
                    }
                } catch {
                    let httpStatus = (task.response as? HTTPURLResponse)?.statusCode
                    let closeCode = task.closeCode
                    if closeCode == .policyViolation || httpStatus == 401 {
                        await self?.handleWebSocketFailure(task: task, statusCode: 401)
                    } else {
                        await self?.handleWebSocketFailure(task: task, statusCode: httpStatus)
                    }
                    break
                }
            }
        }
    }

    private func handleWebSocketOpened(task: URLSessionWebSocketTask) {
        guard wsTask === task else { return }
        markWebSocketConnected(task: task)
        wsHeartbeatTask?.cancel()
        wsHeartbeatTask = Task { [weak self, weak task] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 30_000_000_000)
                guard !Task.isCancelled, let task, task.state == .running else { break }
                let ok: Bool = await withCheckedContinuation { cont in
                    let pong = PongContinuation(cont)
                    task.sendPing { err in pong.resume(returning: err == nil) }
                }
                if !ok {
                    await self?.handleWebSocketFailure(task: task, statusCode: nil)
                    break
                }
            }
        }
    }

    private func markWebSocketConnected(task: URLSessionWebSocketTask) {
        guard wsTask === task else { return }
        reconnectAttempt = 0
        if !state.isConnected || state.isConnecting {
            state.isConnecting = false
            state.isConnected = true
            state.lastError = nil
            emitState()
        }
    }

    private func handleWebSocketText(_ text: String) async {
        guard let data = text.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return
        }
        guard (obj["type"] as? String) == "module_updated",
              let mod = obj["module"] as? String else {
            return
        }
        let rev = (obj["revision"] as? NSNumber)?.int64Value ?? 0
        let localRev = config.revisions[mod] ?? 0
        if config.enabledModules.contains(mod) && rev > localRev {
            await syncSingleModuleInternal(mod)
        }
    }

    private func handleWebSocketFailure(task: URLSessionWebSocketTask, statusCode: Int?) {
        guard wsTask === task else { return }
        let failedToken = config.token
        onLog?(.warn, "SyncWS", "WebSocket closed/failed (status=\(statusCode.map(String.init) ?? "none"))")
        closeWebSocket(reason: "Failure")
        if statusCode == 401 {
            handleUnauthorized(forToken: failedToken)
            return
        }
        scheduleReconnect()
    }

    private func scheduleReconnect() {
        guard inForeground, !isSystemAsleep, config.isPaired else { return }
        reconnectTask?.cancel()
        let idx = min(reconnectAttempt, Self.reconnectDelaysSec.count - 1)
        let delaySec = Self.reconnectDelaysSec[idx]
        reconnectAttempt += 1
        reconnectTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: delaySec * 1_000_000_000)
            guard !Task.isCancelled else { return }
            await self?.attemptReconnect()
        }
    }

    private func attemptReconnect() async {
        guard inForeground, !isSystemAsleep, config.isPaired else { return }
        openWebSocketIfNeeded()
        await syncAllInternal(forceInitialPush: false)
    }

    private func closeWebSocket(reason: String) {
        reconnectTask?.cancel()
        reconnectTask = nil
        wsHeartbeatTask?.cancel()
        wsHeartbeatTask = nil
        wsReceiveTask?.cancel()
        wsReceiveTask = nil
        wsTask?.cancel(with: .normalClosure, reason: Data(reason.utf8))
        wsTask = nil
        state.isConnecting = false
        state.isConnected = false
        emitState()
    }

    private func handleUnauthorized(forToken failedToken: String? = nil) {
        if let failedToken, !failedToken.isEmpty, failedToken != config.token {
            return
        }
        closeWebSocket(reason: "Unauthorized")
        if !config.deviceId.isEmpty {
            tokenStore.deleteToken(account: "\(Self.tokenAccountPrefix)\(config.deviceId)")
        }
        tokenStoredInKeychain = false
        updateConfig { prev in
            var next = prev
            next.token = ""
            next.deviceId = ""
            next.statsEpoch = 0
            return next
        }
        state.isConnecting = false
        state.isConnected = false
        state.isSyncing = false
        state.lastError = XmusicSyncError.unauthorized.localizedDescription
        emitState()
    }

    // MARK: - HTTP Helper

    private func executeJSONRequest(
        urlString: String,
        method: String,
        token: String?,
        jsonObject: [String: Any]?,
        gzip: Bool
    ) async throws -> [String: Any] {
        guard let url = URL(string: urlString) else {
            throw URLError(.badURL)
        }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        if let token, !token.isEmpty {
            req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        }
        if let jsonObject {
            let bodyData = try JSONSerialization.data(withJSONObject: jsonObject, options: [.sortedKeys])
            req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
            if gzip {
                let rawText = String(decoding: bodyData, as: UTF8.self)
                req.httpBody = try SdkCryptoUtils.gzipUTF8(rawText)
                req.setValue("gzip", forHTTPHeaderField: "Content-Encoding")
            } else {
                req.httpBody = bodyData
            }
        }

        let (data, response) = try await session.data(for: req)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        if status == 401 {
            throw XmusicSyncError.unauthorized
        }
        let parsedObj = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
        guard (200...299).contains(status) else {
            let errMsg = (parsedObj["error"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "HTTP \(status)"
            throw XmusicSyncError.httpError(errMsg)
        }
        return parsedObj
    }

    private func updateConfig(_ transform: (StoredSyncConfig) -> StoredSyncConfig) {
        config = transform(config)
        var toPersist = config
        if tokenStoredInKeychain && !toPersist.token.isEmpty {
            toPersist.token = ""
        }
        if let serialized = try? XmusicSyncContract.serializeConfigJSON(toPersist) {
            try? storage.setItem(XmusicSyncContract.keyConfig, value: serialized)
        }
        state.isPaired = config.isPaired
        state.serverUrl = config.serverUrl
        state.serverName = config.serverName
        state.deviceId = config.deviceId
        state.deviceName = config.deviceName
        state.enabledModules = config.enabledModules
        state.lastSyncAt = config.lastSyncAt
        emitState()
    }

    private func emitState() {
        onStateChanged?(state)
    }
}
