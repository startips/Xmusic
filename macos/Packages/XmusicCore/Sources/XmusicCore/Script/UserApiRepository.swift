import Foundation

public struct UserApiInfo: Codable, Equatable, Identifiable, Sendable {
    public let id: String
    public let name: String
    public let description: String
    public let version: String
    public let author: String
    public let homepage: String
    public var allowShowUpdateAlert: Bool

    public init(
        id: String,
        name: String,
        description: String,
        version: String,
        author: String,
        homepage: String,
        allowShowUpdateAlert: Bool = true
    ) {
        self.id = id
        self.name = name
        self.description = description
        self.version = version
        self.author = author
        self.homepage = homepage
        self.allowShowUpdateAlert = allowShowUpdateAlert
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

/// Manages imported custom-source scripts, persists them in `XmusicStorageEngine`,
/// drives `JavaScriptCoreEngine`, and resolves track stream URLs with a 10-min TTL cache.
public final class UserApiRepository: @unchecked Sendable {
    public static let keyUserApiList = "@user_api__"
    public static let urlCacheTTLSec: TimeInterval = 600.0
    private static let qualityFallbackOrder = ["flac24bit", "flac", "320k", "128k"]
    private static let infoLimits: [String: Int] = [
        "name": 24,
        "description": 36,
        "author": 56,
        "homepage": 1024,
        "version": 36,
    ]
    private static let headerCommentRegex = try! NSRegularExpression(pattern: #"^/\*[\s\S]+?\*/"#)
    private static let tagLineRegex = try! NSRegularExpression(pattern: #"^\s?\*\s?@(\w+)\s(.+)$"#)

    private struct CachedURL {
        let resolved: ResolvedMusicUrl
        let cachedAt: Date
    }

    public var onStateChanged: (@Sendable ([UserApiInfo], UserApiStatus, String) -> Void)?
    public var onLog: (@Sendable (String, String) -> Void)?
    public var onLocalApisMutated: (@Sendable () -> Void)?

    private let storage: XmusicStorageEngine?
    public let engine: JavaScriptCoreEngine
    private let lock = NSLock()
    private var apis: [UserApiInfo] = []
    private var status: UserApiStatus = .idle
    private var activeApiId: String = ""
    private var activeLoadToken: Int64 = 0
    private var initWaiters: [CheckedContinuation<UserApiStatus, Error>] = []
    private var pendingRequests: [String: CheckedContinuation<[String: Any], Error>] = [:]
    private var urlCache: [String: CachedURL] = [:]

    public init(storage: XmusicStorageEngine? = nil, engine: JavaScriptCoreEngine = JavaScriptCoreEngine()) {
        self.storage = storage
        self.engine = engine
        self.engine.onEvent = { [weak self] event in
            self?.handleEngineEvent(event)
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
        let trimmed = script.drop(while: { $0.isWhitespace || $0.isNewline })
        let s = String(trimmed)
        guard let match = headerCommentRegex.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)),
              let range = Range(match.range, in: s) else {
            return nil
        }
        var values: [String: String] = [:]
        for line in s[range].components(separatedBy: CharacterSet.newlines) {
            guard let tm = tagLineRegex.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)),
                  let kR = Range(tm.range(at: 1), in: line),
                  let vR = Range(tm.range(at: 2), in: line) else {
                continue
            }
            let key = String(line[kR])
            guard let maxLen = infoLimits[key] else { continue }
            var val = line[vR].trimmingCharacters(in: .whitespacesAndNewlines)
            if val.count > maxLen {
                val = String(val.prefix(maxLen)) + "..."
            }
            values[key] = val
        }
        return ParsedUserApiMeta(
            name: values["name"] ?? "",
            description: values["description"] ?? "",
            version: values["version"] ?? "",
            author: values["author"] ?? "",
            homepage: values["homepage"] ?? ""
        )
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
            allowShowUpdateAlert: existing?.allowShowUpdateAlert ?? true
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

    public func activateApi(_ apiId: String, inMemoryScript: String? = nil) {
        lock.lock()
        guard let target = apis.first(where: { $0.id == apiId }) else {
            lock.unlock()
            return
        }
        activeLoadToken += 1
        let token = activeLoadToken
        activeApiId = target.id
        status = .initializing(apiId: target.id, name: target.name)
        urlCache.removeAll()
        let toCancel = Array(pendingRequests.values)
        pendingRequests.removeAll()
        let listCopy = apis
        let statusCopy = status
        lock.unlock()

        for cont in toCancel {
            cont.resume(throwing: UserApiError.failed("API source changed"))
        }
        onStateChanged?(listCopy, statusCopy, target.id)

        let scriptText = inMemoryScript ?? (try? storage?.getItem("\(Self.keyUserApiList)\(target.id)"))
        guard let scriptText, !scriptText.isEmpty else {
            completeInit(token: token, newStatus: .failed(apiId: target.id, name: target.name, error: "Script content not found"))
            return
        }
        engine.loadScript(
            info: UserApiScriptInfo(
                id: target.id,
                name: target.name,
                description: target.description,
                version: target.version,
                author: target.author,
                homepage: target.homepage,
                script: scriptText
            ),
            loadToken: token
        )
    }

    public func removeApi(_ apiId: String) {
        lock.lock()
        apis.removeAll { $0.id == apiId }
        let listCopy = apis
        let wasActive = activeApiId == apiId
        if wasActive {
            activeApiId = ""
            urlCache.removeAll()
        }
        let toCancel = wasActive ? Array(pendingRequests.values) : []
        if wasActive { pendingRequests.removeAll() }
        lock.unlock()

        for cont in toCancel {
            cont.resume(throwing: UserApiError.failed("API source removed"))
        }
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
                status = .idle
                let waiters = initWaiters
                initWaiters.removeAll()
                lock.unlock()
                waiters.forEach { $0.resume(returning: .idle) }
                engine.unloadScript()
                onStateChanged?(listCopy, .idle, "")
            }
        } else {
            let snap = snapshot()
            onStateChanged?(snap.apis, snap.status, snap.activeApiId)
        }
        onLocalApisMutated?()
    }

    /// Exports local custom sources in exact `sync-server` `user_apis` schema (`{"apis": [...]}`).
    public func exportSyncPayloadObject() -> [String: Any] {
        let list = snapshot().apis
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
                "updatedAt": nowMs,
            ])
        }
        return ["apis": arr]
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
                allowShowUpdateAlert: (item["allowShowUpdateAlert"] as? Bool) ?? true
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

        if let desired = desiredActiveId, !desired.isEmpty, newIds.contains(desired) {
            activateApi(desired, inMemoryScript: scripts[desired])
        } else if currentActive.isEmpty, let first = newList.first {
            activateApi(first.id, inMemoryScript: scripts[first.id])
        } else if !currentActive.isEmpty, !newIds.contains(currentActive) {
            if let first = newList.first {
                activateApi(first.id, inMemoryScript: scripts[first.id])
            } else {
                lock.withLock {
                    activeApiId = ""
                    activeLoadToken += 1
                    status = .idle
                }
                engine.unloadScript()
                onStateChanged?(newList, .idle, "")
            }
        } else {
            let snap = snapshot()
            onStateChanged?(snap.apis, snap.status, snap.activeApiId)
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
            currentStatus = try await waitForInit(timeoutSec: 12.0)
        }
        guard case .ready(let apiId, _, let sources) = currentStatus else {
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

        let quality = Self.selectQuality(preferred: preferredQuality, track: track, supportedByApi: cap.qualities)
        let cacheKey = "\(apiId)|\(track.id)|\(quality)"
        if forceRefresh {
            removeCachedURL(cacheKey)
        } else if let cached = lookupFreshCachedURL(cacheKey) {
            return cached
        }

        let reqKey = "req_\(UUID().uuidString.replacingOccurrences(of: "-", with: "").prefix(12))"
        let payloadObj: [String: Any] = [
            "requestKey": reqKey,
            "data": [
                "source": track.source,
                "action": "musicUrl",
                "info": [
                    "type": quality,
                    "musicInfo": track.toLegacyUserApiDictionary(),
                ],
            ],
        ]
        let payloadJSON = String(decoding: try JSONSerialization.data(withJSONObject: payloadObj), as: UTF8.self)

        let result: [String: Any] = try await withCheckedThrowingContinuation { cont in
            lock.withLock {
                pendingRequests[reqKey] = cont
            }

            engine.sendAction("request", dataJSON: payloadJSON)

            DispatchQueue.global().asyncAfter(deadline: .now() + timeoutSec) { [weak self] in
                guard let self else { return }
                let timedOut = self.lock.withLock {
                    self.pendingRequests.removeValue(forKey: reqKey)
                }
                if let timedOut {
                    self.engine.sendAction("cancelUserApiRequest", dataJSON: "\"\(reqKey)\"")
                    timedOut.resume(throwing: UserApiError.timeout)
                }
            }
        }

        let url = ((result["data"] as? [String: Any])?["url"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard url.hasPrefix("http://") || url.hasPrefix("https://") else {
            throw UserApiError.invalidResolvedURL
        }
        let resolved = ResolvedMusicUrl(url: url, actualQuality: quality)
        storeCachedURL(resolved, forKey: cacheKey)
        return resolved
    }

    private func removeCachedURL(_ key: String) {
        lock.withLock { _ = urlCache.removeValue(forKey: key) }
    }

    private func lookupFreshCachedURL(_ key: String) -> ResolvedMusicUrl? {
        lock.withLock {
            guard let cached = urlCache[key] else { return nil }
            if Date().timeIntervalSince(cached.cachedAt) < Self.urlCacheTTLSec {
                return cached.resolved
            }
            urlCache.removeValue(forKey: key)
            return nil
        }
    }

    private func storeCachedURL(_ resolved: ResolvedMusicUrl, forKey key: String) {
        lock.withLock {
            if urlCache.count > 120, let first = urlCache.keys.first {
                urlCache.removeValue(forKey: first)
            }
            urlCache[key] = CachedURL(resolved: resolved, cachedAt: Date())
        }
    }

    private func waitForInit(timeoutSec: TimeInterval) async throws -> UserApiStatus {
        try await withCheckedThrowingContinuation { cont in
            lock.lock()
            if case .initializing = status {
                initWaiters.append(cont)
                lock.unlock()
                DispatchQueue.global().asyncAfter(deadline: .now() + timeoutSec) { [weak self] in
                    guard let self else { return }
                    self.lock.lock()
                    let waiters = self.initWaiters
                    self.initWaiters.removeAll()
                    let cur = self.status
                    self.lock.unlock()
                    if case .initializing = cur {
                        waiters.forEach { $0.resume(throwing: UserApiError.timeout) }
                    }
                }
            } else {
                let cur = status
                lock.unlock()
                cont.resume(returning: cur)
            }
        }
    }

    private static func selectQuality(preferred: String, track: MusicTrack, supportedByApi: [String]) -> String {
        guard !supportedByApi.isEmpty else { return preferred }
        let trackTypes = Set(track.qualities.map(\.type))
        if supportedByApi.contains(preferred) && (trackTypes.isEmpty || trackTypes.contains(preferred)) {
            return preferred
        }
        let startIdx = qualityFallbackOrder.firstIndex(of: preferred) ?? 2
        for candidate in qualityFallbackOrder[startIdx...] {
            if supportedByApi.contains(candidate) && (trackTypes.isEmpty || trackTypes.contains(candidate)) {
                return candidate
            }
        }
        for candidate in qualityFallbackOrder.reversed() {
            if supportedByApi.contains(candidate) {
                return candidate
            }
        }
        return supportedByApi[0]
    }

    private func handleEngineEvent(_ event: UserApiEngineEvent) {
        switch event {
        case .action(let action, let dataJSON, let token):
            lock.lock()
            let currentToken = activeLoadToken
            lock.unlock()
            guard token == currentToken else { return }
            if action == "init" {
                handleInitPayload(dataJSON, token: token)
            } else if action == "response" {
                handleResponsePayload(dataJSON)
            }
        case .initFailed(let errorMessage, let token):
            lock.lock()
            let currentToken = activeLoadToken
            let apiId = activeApiId
            let name = apis.first(where: { $0.id == apiId })?.name ?? "UserApi"
            lock.unlock()
            guard token == currentToken else { return }
            completeInit(token: token, newStatus: .failed(apiId: apiId, name: name, error: errorMessage))
        case .log(let level, let msg):
            onLog?(level, msg)
        }
    }

    private func handleInitPayload(_ rawJSON: String?, token: Int64) {
        guard let rawJSON,
              let data = rawJSON.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return
        }
        lock.lock()
        let apiId = activeApiId
        let name = apis.first(where: { $0.id == apiId })?.name ?? "UserApi"
        lock.unlock()

        guard (obj["status"] as? Bool) == true else {
            let err = (obj["errorMessage"] as? String) ?? "Init failed"
            completeInit(token: token, newStatus: .failed(apiId: apiId, name: name, error: err))
            return
        }

        let sourcesObj = (obj["info"] as? [String: Any])?["sources"] as? [String: Any] ?? [:]
        var caps: [String: UserApiSourceCap] = [:]
        for (src, rawCap) in sourcesObj {
            guard let capObj = rawCap as? [String: Any], (capObj["type"] as? String) == "music" else { continue }
            let actions = (capObj["actions"] as? [String]) ?? []
            let quals = (capObj["qualitys"] as? [String]) ?? []
            caps[src] = UserApiSourceCap(actions: actions, qualities: quals)
        }
        completeInit(token: token, newStatus: .ready(apiId: apiId, name: name, sources: caps))
    }

    private func completeInit(token: Int64, newStatus: UserApiStatus) {
        lock.lock()
        guard token == activeLoadToken else {
            lock.unlock()
            return
        }
        status = newStatus
        let waiters = initWaiters
        initWaiters.removeAll()
        let listCopy = apis
        let apiId = activeApiId
        lock.unlock()

        waiters.forEach { $0.resume(returning: newStatus) }
        onStateChanged?(listCopy, newStatus, apiId)
    }

    private func handleResponsePayload(_ rawJSON: String?) {
        guard let rawJSON,
              let data = rawJSON.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let reqKey = obj["requestKey"] as? String else {
            return
        }
        lock.lock()
        let cont = pendingRequests.removeValue(forKey: reqKey)
        lock.unlock()
        guard let cont else { return }

        if (obj["status"] as? Bool) == true {
            let result = (obj["result"] as? [String: Any]) ?? [:]
            cont.resume(returning: result)
        } else {
            let msg = (obj["errorMessage"] as? String) ?? "Failed to resolve track URL"
            cont.resume(throwing: UserApiError.failed(msg))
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
