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

    public init(
        id: String,
        name: String,
        description: String,
        version: String,
        author: String,
        homepage: String,
        allowShowUpdateAlert: Bool = true,
        updatedAt: Int64 = 0
    ) {
        self.id = id
        self.name = name
        self.description = description
        self.version = version
        self.author = author
        self.homepage = homepage
        self.allowShowUpdateAlert = allowShowUpdateAlert
        self.updatedAt = updatedAt
    }

    private enum CodingKeys: String, CodingKey {
        case id, name, description, version, author, homepage, allowShowUpdateAlert, updatedAt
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

    public init(url: String, actualQuality: String) {
        self.url = url
        self.actualQuality = actualQuality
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
/// and delegates sandboxed JS execution + URL resolution + quality fallback + 10-min TTL caching
/// to the zero-JIT Rust QuickJS-NG engine inside `startips/xmusic-sdk`.
public final class UserApiRepository: @unchecked Sendable {
    public static let keyUserApiList = "@user_api__"
    public static let urlCacheTTLSec: TimeInterval = 600.0

    public var onStateChanged: (@Sendable ([UserApiInfo], UserApiStatus, String) -> Void)?
    public var onRemoteStateChanged: (@Sendable ([UserApiInfo], UserApiStatus, String) -> Void)?
    public var onLog: (@Sendable (String, String) -> Void)?
    public var onLocalApisMutated: (@Sendable () -> Void)?

    private let storage: XmusicStorageEngine?
    public let nativeSdk: NativeXmusicSdk
    private let runtimeQueue = DispatchQueue(label: "com.startips.xmusic.userapi.runtime", qos: .userInitiated)
    private let lock = NSLock()
    private var apis: [UserApiInfo] = []
    private var status: UserApiStatus = .idle
    private var activeApiId: String = ""
    private var activeLoadToken: Int64 = 0
    private var activeLoadFromRemoteSync = false
    private var initWaiters: [UUID: CheckedContinuation<UserApiStatus, Error>] = [:]

    private func isCurrentToken(_ token: Int64) -> Bool {
        lock.withLock { activeLoadToken == token }
    }

    private func emitState(_ list: [UserApiInfo], _ newStatus: UserApiStatus, _ apiId: String, fromRemoteSync: Bool) {
        if fromRemoteSync, let handler = onRemoteStateChanged {
            handler(list, newStatus, apiId)
        } else {
            onStateChanged?(list, newStatus, apiId)
        }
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
        return try importFromScript(resp.body)
    }

    @discardableResult
    public func importFromScript(_ script: String) throws -> UserApiInfo {
        guard let meta = Self.parseScriptHeader(script) else {
            throw UserApiError.invalidScriptHeader
        }
        let ts = Int64(Date().timeIntervalSince1970 * 1000)
        let name = meta.name.isEmpty ? "user_api_\(ts % 10_000)" : meta.name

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
            updatedAt: ts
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
        activateApi(info.id, inMemoryScript: script)
        onLocalApisMutated?()
        return info
    }

    public func activateApi(_ apiId: String, inMemoryScript: String? = nil, fromRemoteSync: Bool = false) {
        lock.lock()
        guard let target = apis.first(where: { $0.id == apiId }) else {
            lock.unlock()
            return
        }
        activeLoadToken += 1
        let token = activeLoadToken
        activeLoadFromRemoteSync = fromRemoteSync
        activeApiId = target.id
        status = .initializing(apiId: target.id, name: target.name)
        let listCopy = apis
        let statusCopy = status
        lock.unlock()

        emitState(listCopy, statusCopy, target.id, fromRemoteSync: fromRemoteSync)

        let scriptText = inMemoryScript ?? (try? storage?.getItem("\(Self.keyUserApiList)\(target.id)"))
        guard let scriptText, !scriptText.isEmpty else {
            completeInit(token: token, newStatus: .failed(apiId: target.id, name: target.name, error: "Script content not found"))
            return
        }

        let sdk = self.nativeSdk
        runtimeQueue.async { [weak self] in
            guard let self, self.isCurrentToken(token) else { return }
            let nativeStatus = sdk.userApiLoadScript(
                info: NativeUserApiScriptInfo(
                    id: target.id,
                    name: target.name,
                    description: target.description,
                    version: target.version,
                    author: target.author,
                    homepage: target.homepage,
                    script: scriptText
                ),
                timeoutMs: 15_000
            )
            self.drainNativeLogs()
            self.completeInit(token: token, newStatus: nativeStatus.toModel())
        }
    }

    public func removeApi(_ apiId: String) {
        lock.lock()
        apis.removeAll { $0.id == apiId }
        let listCopy = apis
        let wasActive = activeApiId == apiId
        if wasActive {
            activeApiId = ""
        }
        lock.unlock()

        if let storage, let data = try? JSONEncoder().encode(listCopy) {
            try? storage.setItem(Self.keyUserApiList, value: String(decoding: data, as: UTF8.self))
            try? storage.removeItem("\(Self.keyUserApiList)\(apiId)")
        }
        if wasActive {
            if let next = listCopy.first {
                activateApi(next.id)
            } else {
                lock.lock()
                activeLoadToken += 1
                let token = activeLoadToken
                status = .idle
                let waiters = Array(initWaiters.values)
                initWaiters.removeAll()
                lock.unlock()
                waiters.forEach { $0.resume(returning: .idle) }
                let sdk = self.nativeSdk
                runtimeQueue.async { [weak self] in
                    guard let self, self.isCurrentToken(token) else { return }
                    sdk.userApiUnloadScript()
                }
                onStateChanged?(listCopy, .idle, "")
            }
        } else {
            let snap = snapshot()
            onStateChanged?(snap.apis, snap.status, snap.activeApiId)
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
            arr.append([
                "id": info.id,
                "name": info.name,
                "description": info.description,
                "version": info.version,
                "author": info.author,
                "homepage": info.homepage,
                "allowShowUpdateAlert": info.allowShowUpdateAlert,
                "script": script,
                "updatedAt": info.updatedAt > 0 ? info.updatedAt : nowMs,
            ])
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
        var newList: [UserApiInfo] = []
        var scripts: [String: String] = [:]
        for item in arr {
            guard let id = (item["id"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !id.isEmpty,
                  let script = item["script"] as? String,
                  !script.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                continue
            }
            let info = UserApiInfo(
                id: id,
                name: (item["name"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? id,
                description: (item["description"] as? String) ?? "",
                version: (item["version"] as? String) ?? "",
                author: (item["author"] as? String) ?? "",
                homepage: (item["homepage"] as? String) ?? "",
                allowShowUpdateAlert: (item["allowShowUpdateAlert"] as? Bool) ?? true,
                updatedAt: max(0, (item["updatedAt"] as? NSNumber)?.int64Value ?? 0)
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

        let currentActive: String = lock.withLock {
            apis = newList
            return activeApiId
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
            activateApi(preferredActiveId, inMemoryScript: scripts[preferredActiveId], fromRemoteSync: true)
        } else if currentActive.isEmpty, let first = newList.first {
            activateApi(first.id, inMemoryScript: scripts[first.id], fromRemoteSync: true)
        } else if !currentActive.isEmpty, !newIds.contains(currentActive) {
            if let first = newList.first {
                activateApi(first.id, inMemoryScript: scripts[first.id], fromRemoteSync: true)
            } else {
                var token: Int64 = 0
                let waiters: [CheckedContinuation<UserApiStatus, Error>] = lock.withLock {
                    activeApiId = ""
                    activeLoadToken += 1
                    activeLoadFromRemoteSync = true
                    token = activeLoadToken
                    status = .idle
                    let pending = Array(initWaiters.values)
                    initWaiters.removeAll()
                    return pending
                }
                waiters.forEach { $0.resume(returning: .idle) }
                let sdk = self.nativeSdk
                runtimeQueue.async { [weak self] in
                    guard let self, self.isCurrentToken(token) else { return }
                    sdk.userApiUnloadScript()
                }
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
        var currentStatus = snapshot().status
        if case .initializing = currentStatus {
            currentStatus = try await waitForInit(timeoutSec: min(timeoutSec, 15.0))
        }
        guard case .ready(_, _, let sources) = currentStatus else {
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
                let r = try sdk.userApiResolveMusicUrl(
                    track: nativeTrack,
                    preferredQuality: preferredQuality,
                    forceRefresh: forceRefresh
                )
                return ResolvedMusicUrl(url: r.url, actualQuality: r.actualQuality)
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

    private func drainNativeLogs() {
        let entries = nativeSdk.userApiDrainLogs()
        for entry in entries {
            onLog?(entry.level, entry.message)
        }
    }

    private func waitForInit(timeoutSec: TimeInterval) async throws -> UserApiStatus {
        let waiterId = UUID()
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { cont in
                lock.lock()
                if Task.isCancelled {
                    lock.unlock()
                    cont.resume(throwing: CancellationError())
                    return
                }
                if case .initializing = status {
                    initWaiters[waiterId] = cont
                    lock.unlock()
                    DispatchQueue.global().asyncAfter(deadline: .now() + timeoutSec) { [weak self] in
                        guard let self else { return }
                        self.lock.lock()
                        let pending = self.initWaiters.removeValue(forKey: waiterId)
                        self.lock.unlock()
                        pending?.resume(throwing: UserApiError.timeout)
                    }
                } else {
                    let cur = status
                    lock.unlock()
                    cont.resume(returning: cur)
                }
            }
        } onCancel: { [weak self] in
            guard let self else { return }
            self.lock.lock()
            let pending = self.initWaiters.removeValue(forKey: waiterId)
            self.lock.unlock()
            pending?.resume(throwing: CancellationError())
        }
    }

    private func completeInit(token: Int64, newStatus: UserApiStatus) {
        lock.lock()
        guard token == activeLoadToken else {
            lock.unlock()
            return
        }
        status = newStatus
        let fromRemote = activeLoadFromRemoteSync
        let waiters = Array(initWaiters.values)
        initWaiters.removeAll()
        let listCopy = apis
        let apiId = activeApiId
        lock.unlock()

        waiters.forEach { $0.resume(returning: newStatus) }
        emitState(listCopy, newStatus, apiId, fromRemoteSync: fromRemote)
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
