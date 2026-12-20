import Foundation

/// Native `URLSession` HTTP executor for JavaScriptCore UserApi scripts.
/// Mirrors Android `QuickJsHttpClient.kt`:
/// - SSRF URL validation on initial request AND every 3xx redirect
/// - Streaming 16 MB decompressed response byte limit (gzip bomb protection)
/// - Immediate native `URLSessionTask.cancel()` per requestKey
///
/// Platform trade-off vs OkHttp NetworkInterceptor: `URLSession` high-level API does not
/// expose the resolved direct TCP peer IP prior to TLS handshake, so host/literal checks are
/// enforced on both initial and redirect URLs while keeping system/local proxies working.
public final class ScriptHttpClient: @unchecked Sendable {
    public static let defaultTimeoutSec: TimeInterval = 18.0
    public static let maxTimeoutSec: TimeInterval = 60.0
    public static let maxResponseBytes = ScriptURLValidator.maxDecompressedResponseBytes
    public static let defaultUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/69.0.3497.100 Safari/537.36"

    private final class TaskState: @unchecked Sendable {
        let requestKey: String
        let isBinary: Bool
        var data = Data()
        var response: HTTPURLResponse?
        var overflowed = false
        let onComplete: (String, String?, [String: Any]?) -> Void
        var completed = false

        init(requestKey: String, isBinary: Bool, onComplete: @escaping (String, String?, [String: Any]?) -> Void) {
            self.requestKey = requestKey
            self.isBinary = isBinary
            self.onComplete = onComplete
        }
    }

    private final class DelegateProxy: NSObject, URLSessionDataDelegate, URLSessionTaskDelegate {
        weak var owner: ScriptHttpClient?

        func urlSession(
            _ session: URLSession,
            task: URLSessionTask,
            willPerformHTTPRedirection response: HTTPURLResponse,
            newRequest request: URLRequest,
            completionHandler: @escaping (URLRequest?) -> Void
        ) {
            guard let owner else {
                completionHandler(nil)
                return
            }
            if !owner.allowLoopbackForTest, let url = request.url, !ScriptURLValidator.isAllowed(url) {
                completionHandler(nil)
                owner.failTask(task, error: "Blocked local/private network redirect")
                task.cancel()
                return
            }
            completionHandler(request)
        }

        func urlSession(
            _ session: URLSession,
            dataTask: URLSessionDataTask,
            didReceive response: URLResponse,
            completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
        ) {
            guard let owner else {
                completionHandler(.cancel)
                return
            }
            owner.setResponse(response as? HTTPURLResponse, for: dataTask)
            completionHandler(.allow)
        }

        func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
            owner?.appendData(data, for: dataTask)
        }

        func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
            owner?.finishTask(task, error: error)
        }
    }

    public var allowLoopbackForTest = false

    private let lock = NSLock()
    private var activeTasks: [String: URLSessionDataTask] = [:]
    private var statesByTaskId: [Int: TaskState] = [:]
    private var cancelledKeys: Set<String> = []
    private let delegateProxy = DelegateProxy()
    private lazy var session: URLSession = {
        let config = URLSessionConfiguration.default
        config.httpCookieStorage = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.timeoutIntervalForRequest = Self.defaultTimeoutSec
        config.timeoutIntervalForResource = Self.maxTimeoutSec
        return URLSession(configuration: config, delegate: delegateProxy, delegateQueue: nil)
    }()

    public init() {
        delegateProxy.owner = self
    }

    deinit {
        cancelAll()
        session.invalidateAndCancel()
    }

    public func execute(
        requestKey: String,
        urlString: String,
        options: [String: Any]?,
        onComplete: @escaping (String, String?, [String: Any]?) -> Void
    ) {
        guard let url = URL(string: urlString) else {
            onComplete(requestKey, "Invalid HTTP(S) URL", nil)
            return
        }
        if !allowLoopbackForTest && !ScriptURLValidator.isAllowed(url) {
            onComplete(requestKey, "Blocked local/private network request", nil)
            return
        }

        let rawMethod = (options?["method"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "GET"
        let method = rawMethod.isEmpty ? "GET" : rawMethod.uppercased()
        let timeoutMs = (options?["timeout"] as? NSNumber)?.doubleValue ?? (Self.defaultTimeoutSec * 1000.0)
        let timeoutSec = min(max(timeoutMs / 1000.0, 1.0), Self.maxTimeoutSec)
        let isBinary = (options?["binary"] as? Bool) == true

        var userHeaders: [String: String] = [:]
        if let headersObj = options?["headers"] as? [String: Any] {
            for (k, v) in headersObj where !(v is NSNull) {
                userHeaders[k] = String(describing: v)
            }
        }
        var mergedHeaders = Self.mergeHeadersCaseInsensitive(userHeaders)
        let bodyData = Self.buildRequestBody(method: method, options: options, mergedHeaders: &mergedHeaders)

        var req = URLRequest(url: url, timeoutInterval: timeoutSec)
        req.httpMethod = method
        for (k, v) in mergedHeaders {
            req.setValue(v, forHTTPHeaderField: k)
        }
        req.httpBody = bodyData

        let task = session.dataTask(with: req)
        let state = TaskState(requestKey: requestKey, isBinary: isBinary, onComplete: onComplete)

        lock.lock()
        if cancelledKeys.remove(requestKey) != nil {
            lock.unlock()
            onComplete(requestKey, "Canceled", nil)
            return
        }
        activeTasks[requestKey] = task
        statesByTaskId[task.taskIdentifier] = state
        lock.unlock()

        task.resume()
    }

    public func cancel(requestKey: String) {
        lock.lock()
        cancelledKeys.insert(requestKey)
        let task = activeTasks.removeValue(forKey: requestKey)
        lock.unlock()
        task?.cancel()
    }

    public func cancelAll() {
        lock.lock()
        let tasks = Array(activeTasks.values)
        for key in activeTasks.keys {
            cancelledKeys.insert(key)
        }
        activeTasks.removeAll()
        lock.unlock()
        for task in tasks {
            task.cancel()
        }
    }

    private func setResponse(_ response: HTTPURLResponse?, for task: URLSessionDataTask) {
        lock.lock()
        statesByTaskId[task.taskIdentifier]?.response = response
        lock.unlock()
    }

    private func appendData(_ chunk: Data, for task: URLSessionDataTask) {
        var shouldCancel = false
        lock.lock()
        if let state = statesByTaskId[task.taskIdentifier] {
            if state.data.count + chunk.count > Self.maxResponseBytes {
                state.overflowed = true
                shouldCancel = true
            } else {
                state.data.append(chunk)
            }
        }
        lock.unlock()
        if shouldCancel {
            task.cancel()
        }
    }

    private func failTask(_ task: URLSessionTask, error: String) {
        lock.lock()
        guard let state = statesByTaskId.removeValue(forKey: task.taskIdentifier), !state.completed else {
            lock.unlock()
            return
        }
        state.completed = true
        activeTasks.removeValue(forKey: state.requestKey)
        cancelledKeys.remove(state.requestKey)
        lock.unlock()
        state.onComplete(state.requestKey, error, nil)
    }

    private func finishTask(_ task: URLSessionTask, error: Error?) {
        lock.lock()
        guard let state = statesByTaskId.removeValue(forKey: task.taskIdentifier), !state.completed else {
            lock.unlock()
            return
        }
        state.completed = true
        activeTasks.removeValue(forKey: state.requestKey)
        let wasCancelled = cancelledKeys.remove(state.requestKey) != nil
        lock.unlock()

        if state.overflowed {
            state.onComplete(state.requestKey, "Response body exceeds limit (\(Self.maxResponseBytes) bytes)", nil)
            return
        }
        if wasCancelled {
            state.onComplete(state.requestKey, "Canceled", nil)
            return
        }
        if let error {
            let nsErr = error as NSError
            let msg = nsErr.code == NSURLErrorCancelled ? "Canceled" : error.localizedDescription
            state.onComplete(state.requestKey, msg, nil)
            return
        }

        let httpResp = state.response
        let statusCode = httpResp?.statusCode ?? 200
        var respHeaders: [String: String] = [:]
        if let allHeaders = httpResp?.allHeaderFields {
            for (k, v) in allHeaders {
                respHeaders[String(describing: k).lowercased()] = String(describing: v)
            }
        }
        let bodyValue: Any
        if state.isBinary {
            bodyValue = state.data.base64EncodedString()
        } else {
            let text = String(decoding: state.data, as: UTF8.self)
            bodyValue = Self.parseJSONOrRawString(text)
        }
        var respObj: [String: Any] = [
            "headers": respHeaders,
            "statusCode": statusCode,
            "statusMessage": HTTPURLResponse.localizedString(forStatusCode: statusCode),
            "url": httpResp?.url?.absoluteString ?? task.currentRequest?.url?.absoluteString ?? "",
            "ok": (200...299).contains(statusCode),
            "body": bodyValue,
        ]
        if state.isBinary {
            respObj["isBinary"] = true
        }
        state.onComplete(state.requestKey, nil, respObj)
    }

    static func mergeHeadersCaseInsensitive(_ userHeaders: [String: String]) -> [String: String] {
        var result: [String: String] = [:]
        var lowerToKey: [String: String] = [:]
        func putCI(_ key: String, _ value: String) {
            let lower = key.lowercased()
            if let existing = lowerToKey[lower], existing != key {
                result.removeValue(forKey: existing)
            }
            lowerToKey[lower] = key
            result[key] = value
        }
        putCI("Accept", "application/json")
        putCI("User-Agent", defaultUserAgent)
        for (k, v) in userHeaders {
            putCI(k, v)
        }
        return result
    }

    private static func findHeaderCI(_ headers: [String: String], _ target: String) -> String? {
        let lower = target.lowercased()
        return headers.first(where: { $0.key.lowercased() == lower })?.value
    }

    static func parseJSONOrRawString(_ raw: String) -> Any {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let first = trimmed.first, let last = trimmed.last,
              (first == "{" && last == "}") || (first == "[" && last == "]"),
              let data = trimmed.data(using: .utf8),
              let parsed = try? JSONSerialization.jsonObject(with: data) else {
            return raw
        }
        if parsed is [String: Any] || parsed is [Any] {
            return parsed
        }
        return raw
    }

    private static func encodeFormURLEncoded(_ form: [String: Any]) -> String {
        var allowed = CharacterSet.urlQueryAllowed
        allowed.remove(charactersIn: "+&=?/")
        return form.keys.sorted().map { key in
            let rawVal = form[key]
            let val = (rawVal == nil || rawVal is NSNull) ? "" : String(describing: rawVal!)
            let ek = key.addingPercentEncoding(withAllowedCharacters: allowed) ?? key
            let ev = val.addingPercentEncoding(withAllowedCharacters: allowed) ?? val
            return "\(ek)=\(ev)"
        }.joined(separator: "&")
    }

    private static func buildRequestBody(
        method: String,
        options: [String: Any]?,
        mergedHeaders: inout [String: String]
    ) -> Data? {
        if method == "GET" || method == "HEAD" { return nil }

        if let form = options?["form"] as? [String: Any] {
            if findHeaderCI(mergedHeaders, "content-type") == nil {
                mergedHeaders["Content-Type"] = "application/x-www-form-urlencoded; charset=utf-8"
            }
            return Data(encodeFormURLEncoded(form).utf8)
        }

        if let formData = options?["formData"] as? [String: Any] {
            let boundary = "----XmusicBoundary\(UUID().uuidString.replacingOccurrences(of: "-", with: ""))"
            mergedHeaders["Content-Type"] = "multipart/form-data; boundary=\(boundary)"
            var data = Data()
            for (k, v) in formData {
                let value = (v is NSNull) ? "" : String(describing: v)
                data.append(Data("--\(boundary)\r\n".utf8))
                data.append(Data("Content-Disposition: form-data; name=\"\(k)\"\r\n\r\n".utf8))
                data.append(Data("\(value)\r\n".utf8))
            }
            data.append(Data("--\(boundary)--\r\n".utf8))
            return data
        }

        if let rawBody = options?["body"], !(rawBody is NSNull) {
            if rawBody is [String: Any] || rawBody is [Any] {
                if findHeaderCI(mergedHeaders, "content-type") == nil {
                    mergedHeaders["Content-Type"] = "application/json"
                }
                return try? JSONSerialization.data(withJSONObject: rawBody)
            }
            if findHeaderCI(mergedHeaders, "content-type") == nil && method == "POST" {
                mergedHeaders["Content-Type"] = "application/json"
            }
            return Data(String(describing: rawBody).utf8)
        }

        if method == "POST" || method == "PUT" || method == "PATCH" {
            return Data()
        }
        return nil
    }
}
