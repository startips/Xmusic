import Foundation
import XmusicSdk

/// Host-injected `URLSession` implementation of `XmusicSdk.NativeHttpClient` for Apple platforms (macOS/iOS).
/// Uses a single shared ephemeral `URLSession` with Apple's native TLS stack & system proxy settings,
/// enforces a 16 MB streaming cap, restricts schemes to `http`/`https`, and applies SSRF URL + 3xx redirect
/// validation when `request.enforceSsrf == true`.
public final class AppleHostHttpClient: NativeHttpClient, @unchecked Sendable {
    public static let maxResponseBytes = ScriptURLValidator.maxDecompressedResponseBytes

    private static let loggerLock = NSLock()
    private static var _diagnosticLogger: (@Sendable (String, String, String) -> Void)?

    public static func setDiagnosticLogger(_ logger: (@Sendable (String, String, String) -> Void)?) {
        loggerLock.withLock { _diagnosticLogger = logger }
    }

    fileprivate static func emitLog(level: String, tag: String, message: String) {
        let logger = loggerLock.withLock { _diagnosticLogger }
        logger?(level, tag, message)
    }

    fileprivate static func redactedTarget(_ url: URL) -> String {
        let host = url.host ?? "unknown"
        let path = url.path.isEmpty ? "/" : url.path
        return "\(host)\(path)"
    }

    private final class TaskState {
        let enforceSsrf: Bool
        let allowLoopback: Bool
        let maxBytes: Int
        let semaphore = DispatchSemaphore(value: 0)
        var data = Data()
        var httpResponse: HTTPURLResponse?
        var ssrfError: String?
        var dnsError: String?
        var invalidSchemeError: String?
        var overflowed = false
        var transportError: Error?

        init(enforceSsrf: Bool, allowLoopback: Bool, maxBytes: Int) {
            self.enforceSsrf = enforceSsrf
            self.allowLoopback = allowLoopback
            self.maxBytes = maxBytes
        }
    }

    private final class SharedSessionDelegate: NSObject, URLSessionDataDelegate, URLSessionTaskDelegate, @unchecked Sendable {
        private let lock = NSLock()
        private var states: [Int: TaskState] = [:]

        func register(_ taskId: Int, state: TaskState) {
            lock.withLock { states[taskId] = state }
        }

        func remove(_ taskId: Int) -> TaskState? {
            lock.withLock { states.removeValue(forKey: taskId) }
        }

        func urlSession(
            _ session: URLSession,
            task: URLSessionTask,
            willPerformHTTPRedirection response: HTTPURLResponse,
            newRequest request: URLRequest,
            completionHandler: @escaping (URLRequest?) -> Void
        ) {
            let state: TaskState? = lock.withLock { states[task.taskIdentifier] }
            guard let state else {
                completionHandler(nil)
                return
            }
            guard let url = request.url,
                  let scheme = url.scheme?.lowercased(),
                  scheme == "http" || scheme == "https" else {
                lock.withLock { state.invalidSchemeError = "Blocked non-http(s) redirect" }
                completionHandler(nil)
                task.cancel()
                return
            }
            if state.enforceSsrf && !state.allowLoopback {
                switch ScriptURLValidator.validateResolvingDNS(url) {
                case .allowed:
                    break
                case .blocked(let reason):
                    AppleHostHttpClient.emitLog(level: "W", tag: "Http", message: "Redirect blocked [\(AppleHostHttpClient.redactedTarget(url))]: \(reason)")
                    lock.withLock { state.ssrfError = reason }
                    completionHandler(nil)
                    task.cancel()
                    return
                case .dnsResolutionFailed(_, let message):
                    AppleHostHttpClient.emitLog(level: "E", tag: "Http", message: "Redirect DNS failed [\(AppleHostHttpClient.redactedTarget(url))]: \(message)")
                    lock.withLock { state.dnsError = "DNS resolution failed: \(message)" }
                    completionHandler(nil)
                    task.cancel()
                    return
                }
            }
            completionHandler(request)
        }

        func urlSession(
            _ session: URLSession,
            dataTask: URLSessionDataTask,
            didReceive response: URLResponse,
            completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
        ) {
            let shouldCancel: Bool = lock.withLock {
                guard let state = states[dataTask.taskIdentifier] else { return true }
                state.httpResponse = response as? HTTPURLResponse
                if response.expectedContentLength > Int64(state.maxBytes) {
                    state.overflowed = true
                    return true
                }
                return false
            }
            completionHandler(shouldCancel ? .cancel : .allow)
        }

        func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive chunk: Data) {
            let shouldCancel: Bool = lock.withLock {
                guard let state = states[dataTask.taskIdentifier] else { return true }
                if state.data.count + chunk.count > state.maxBytes {
                    state.overflowed = true
                    return true
                }
                state.data.append(chunk)
                return false
            }
            if shouldCancel {
                dataTask.cancel()
            }
        }

        func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
            let state: TaskState? = lock.withLock {
                guard let st = states[task.taskIdentifier] else { return nil }
                st.transportError = error
                return st
            }
            state?.semaphore.signal()
        }
    }

    private let stateLock = NSLock()
    private var _allowLoopbackForTest = false
    private let delegate = SharedSessionDelegate()
    private let session: URLSession

    public var allowLoopbackForTest: Bool {
        get { stateLock.withLock { _allowLoopbackForTest } }
        set { stateLock.withLock { _allowLoopbackForTest = newValue } }
    }

    public init() {
        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.timeoutIntervalForRequest = 60.0
        config.timeoutIntervalForResource = 65.0
        self.session = URLSession(configuration: config, delegate: delegate, delegateQueue: nil)
    }

    deinit {
        session.invalidateAndCancel()
    }

    public func execute(request: NativeHttpRequest) throws -> NativeHttpResponse {
        guard let url = URL(string: request.url),
              let scheme = url.scheme?.lowercased(),
              scheme == "http" || scheme == "https" else {
            Self.emitLog(level: "W", tag: "Http", message: "Invalid request URL scheme")
            throw NativeSdkError.InvalidInput(reason: "Invalid URL: \(request.url)")
        }
        let target = Self.redactedTarget(url)
        let allowLoopback = allowLoopbackForTest
        if request.enforceSsrf && !allowLoopback {
            switch ScriptURLValidator.validateResolvingDNS(url) {
            case .allowed:
                break
            case .blocked(let reason):
                Self.emitLog(level: "W", tag: "Http", message: "SSRF blocked [\(target)]: \(reason)")
                throw NativeSdkError.SsrfBlocked(reason: reason)
            case .dnsResolutionFailed(_, let message):
                Self.emitLog(level: "E", tag: "Http", message: "DNS failed [\(target)]: \(message)")
                throw NativeSdkError.Network(reason: "DNS resolution failed for \(url.host ?? "host"): \(message)")
            }
        }

        let timeoutSec = min(max(Double(request.timeoutMs) / 1000.0, 2.0), 60.0)
        var urlRequest = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: timeoutSec)
        let methodStr: String
        switch request.method {
        case .get: methodStr = "GET"
        case .post: methodStr = "POST"
        case .put: methodStr = "PUT"
        case .delete: methodStr = "DELETE"
        case .patch: methodStr = "PATCH"
        case .head: methodStr = "HEAD"
        }
        urlRequest.httpMethod = methodStr
        for hdr in request.headers where !hdr.name.isEmpty {
            urlRequest.addValue(hdr.value, forHTTPHeaderField: hdr.name)
        }
        if let body = request.body {
            urlRequest.httpBody = body
        }

        let state = TaskState(
            enforceSsrf: request.enforceSsrf,
            allowLoopback: allowLoopback,
            maxBytes: Self.maxResponseBytes
        )
        let task = session.dataTask(with: urlRequest)
        let taskId = task.taskIdentifier
        delegate.register(taskId, state: state)
        defer { _ = delegate.remove(taskId) }
        task.resume()

        let waitResult = state.semaphore.wait(timeout: .now() + timeoutSec + 3.0)
        if waitResult == .timedOut {
            task.cancel()
            Self.emitLog(level: "W", tag: "Http", message: "Timeout [\(methodStr) \(target)] after \(Int(timeoutSec))s")
            throw NativeSdkError.Timeout(reason: "HTTP request timed out")
        }
        if let invalidScheme = state.invalidSchemeError {
            Self.emitLog(level: "W", tag: "Http", message: "Blocked redirect scheme [\(methodStr) \(target)]: \(invalidScheme)")
            throw NativeSdkError.InvalidInput(reason: invalidScheme)
        }
        if let ssrf = state.ssrfError {
            throw NativeSdkError.SsrfBlocked(reason: ssrf)
        }
        if let dns = state.dnsError {
            throw NativeSdkError.Network(reason: dns)
        }
        if state.overflowed {
            Self.emitLog(level: "W", tag: "Http", message: "Response exceeded 16 MB limit [\(methodStr) \(target)]")
            throw NativeSdkError.Network(reason: "Response body exceeds \(Self.maxResponseBytes) bytes")
        }
        if let err = state.transportError {
            Self.emitLog(level: "E", tag: "Http", message: "Transport error [\(methodStr) \(target)]: \(err.localizedDescription)")
            throw NativeSdkError.Network(reason: err.localizedDescription)
        }

        let status = state.httpResponse?.statusCode ?? 0
        if request.enforceSsrf && (status == 0 || status >= 400) {
            Self.emitLog(level: "W", tag: "Http", message: "HTTP \(status) [\(methodStr) \(target)]")
        }
        var respHeaders: [NativeHttpHeader] = []
        if let all = state.httpResponse?.allHeaderFields {
            for (k, v) in all {
                respHeaders.append(NativeHttpHeader(name: String(describing: k), value: String(describing: v)))
            }
        }
        return NativeHttpResponse(
            statusCode: UInt16(clamping: status),
            statusMessage: HTTPURLResponse.localizedString(forStatusCode: status),
            headers: respHeaders,
            body: state.data,
            finalUrl: state.httpResponse?.url?.absoluteString ?? request.url
        )
    }
}

// MARK: - Model Converters

extension QualityInfo {
    func toNative() -> NativeQualityInfo {
        NativeQualityInfo(qualityType: type, size: size, hash: hash)
    }
}

extension NativeQualityInfo {
    func toModel() -> QualityInfo {
        QualityInfo(type: qualityType, size: size, hash: hash)
    }
}

extension MusicTrack {
    func toNative() -> NativeMusicTrack {
        NativeMusicTrack(
            id: id,
            source: source,
            songId: songId,
            name: name,
            singer: singer,
            albumName: albumName,
            albumId: albumId,
            interval: interval,
            durationSec: durationSec,
            img: img,
            qualities: qualities.map { $0.toNative() },
            hash: hash,
            strMediaMid: strMediaMid,
            albumMid: albumMid,
            txSongId: txSongId,
            copyrightId: copyrightId,
            lrcUrl: lrcUrl,
            mrcUrl: mrcUrl,
            trcUrl: trcUrl
        )
    }
}

extension NativeMusicTrack {
    func toModel() -> MusicTrack {
        MusicTrack(
            id: id,
            source: source,
            songId: songId,
            name: name,
            singer: singer,
            albumName: albumName,
            albumId: albumId,
            interval: interval,
            durationSec: durationSec,
            img: img,
            qualities: qualities.map { $0.toModel() },
            hash: hash,
            strMediaMid: strMediaMid,
            albumMid: albumMid,
            txSongId: txSongId,
            copyrightId: copyrightId,
            lrcUrl: lrcUrl,
            mrcUrl: mrcUrl,
            trcUrl: trcUrl
        )
    }
}

extension SearchMusicResult {
    func toNative() -> NativeSearchMusicResult {
        NativeSearchMusicResult(
            source: source,
            list: list.map { $0.toNative() },
            total: Int32(total),
            page: Int32(page),
            limit: Int32(limit),
            allPage: Int32(allPage)
        )
    }
}

extension NativeSearchMusicResult {
    func toModel() -> SearchMusicResult {
        SearchMusicResult(
            source: source,
            list: list.map { $0.toModel() },
            total: Int(total),
            page: Int(page),
            limit: Int(limit),
            allPage: Int(allPage)
        )
    }
}

extension NativeLeaderboardItem {
    func toModel() -> LeaderboardItem {
        LeaderboardItem(id: id, name: name, bangId: bangId, source: source)
    }
}

extension NativeLeaderboardDetailResult {
    func toModel() -> LeaderboardDetailResult {
        LeaderboardDetailResult(
            source: source,
            list: list.map { $0.toModel() },
            total: Int(total),
            page: Int(page),
            limit: Int(limit)
        )
    }
}

extension NativeSongListTag {
    func toModel() -> SongListTag {
        SongListTag(id: id, name: name, parentId: parentId, parentName: parentName, source: source)
    }
}

extension NativeSongListTagGroup {
    func toModel() -> SongListTagGroup {
        SongListTagGroup(name: name, list: list.map { $0.toModel() }, source: source)
    }
}

extension NativeSongListTagsResult {
    func toModel() -> SongListTagsResult {
        SongListTagsResult(
            tags: tags.map { $0.toModel() },
            hotTags: hotTags.map { $0.toModel() },
            source: source
        )
    }
}

extension NativeSongListItem {
    func toModel() -> SongListItem {
        SongListItem(
            id: id,
            name: name,
            author: author,
            img: img,
            playCount: playCount,
            time: time,
            total: Int(total),
            desc: desc,
            source: source
        )
    }
}

extension NativeSongListPageResult {
    func toModel() -> SongListPageResult {
        SongListPageResult(
            list: list.map { $0.toModel() },
            total: Int(total),
            page: Int(page),
            limit: Int(limit),
            source: source
        )
    }
}

extension NativeSongListDetailInfo {
    func toModel() -> SongListDetailInfo {
        SongListDetailInfo(name: name, img: img, desc: desc, author: author, playCount: playCount)
    }
}

extension NativeSongListDetailResult {
    func toModel() -> SongListDetailResult {
        SongListDetailResult(
            list: list.map { $0.toModel() },
            page: Int(page),
            limit: Int(limit),
            total: Int(total),
            source: source,
            info: info.toModel()
        )
    }
}

extension NativeLyricInfo {
    func toModel() -> LyricInfo {
        LyricInfo(lyric: lyric, tlyric: tlyric, rlyric: rlyric, lxlyric: lxlyric)
    }
}

extension NativeCommentItem {
    func toModel() -> CommentItem {
        CommentItem(
            id: id,
            text: text,
            timeMs: timeMs,
            timeStr: timeStr,
            location: location,
            userName: userName,
            avatar: avatar,
            likedCount: likedCount.map { Int($0) },
            reply: reply.map { $0.toModel() }
        )
    }
}

extension NativeCommentPageResult {
    func toModel() -> CommentPageResult {
        CommentPageResult(
            source: source,
            comments: comments.map { $0.toModel() },
            total: Int(total),
            page: Int(page),
            limit: Int(limit),
            maxPage: Int(maxPage)
        )
    }
}

extension NativeTxTrackRelationResult {
    func toModel() -> TxTrackRelationResult {
        TxTrackRelationResult(
            similarSongs: similarSongs.map { $0.toModel() },
            relatedPlaylists: relatedPlaylists.map { $0.toModel() }
        )
    }
}

extension NativeSourcesBundleInfo {
    func toModel() -> SourcesBundleInfo {
        SourcesBundleInfo(
            version: version,
            abiVersion: abiVersion,
            sha256: sha256,
            isBuiltin: isBuiltin,
            loadedAtMs: loadedAtMs
        )
    }
}

extension NativeHotUpdateOutcome {
    func toModel() -> HotUpdateOutcome {
        let mapped: HotUpdateStatus
        switch status {
        case .upToDate: mapped = .upToDate
        case .updated: mapped = .updated
        case .rolledBack: mapped = .rolledBack
        case .disabled: mapped = .disabled
        }
        return HotUpdateOutcome(status: mapped, activeVersion: activeBundle.version, message: message)
    }
}

extension NativeParsedUserApiMeta {
    func toModel() -> ParsedUserApiMeta {
        ParsedUserApiMeta(
            name: name,
            description: description,
            version: version,
            author: author,
            homepage: homepage
        )
    }
}

extension NativeUserApiStatus {
    func toModel() -> UserApiStatus {
        switch self {
        case .idle:
            return .idle
        case .initializing(let apiId, let name):
            return .initializing(apiId: apiId, name: name)
        case .ready(let apiId, let name, let sources):
            var mapped: [String: UserApiSourceCap] = [:]
            for (k, v) in sources {
                mapped[k] = UserApiSourceCap(actions: v.actions, qualities: v.qualities)
            }
            return .ready(apiId: apiId, name: name, sources: mapped)
        case .failed(let apiId, let name, let error):
            return .failed(apiId: apiId, name: name, error: error)
        }
    }
}
