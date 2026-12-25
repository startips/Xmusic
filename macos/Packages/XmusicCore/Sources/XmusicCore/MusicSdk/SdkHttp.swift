import Foundation

public struct HttpResponseData: Sendable {
    public let statusCode: Int
    public let body: String
    public let finalUrl: String

    public init(statusCode: Int, body: String, finalUrl: String) {
        self.statusCode = statusCode
        self.body = body
        self.finalUrl = finalUrl
    }
}

public struct HttpBytesResponse: Sendable {
    public let statusCode: Int
    public let body: Data
    public let finalUrl: String

    public init(statusCode: Int, body: Data, finalUrl: String) {
        self.statusCode = statusCode
        self.body = body
        self.finalUrl = finalUrl
    }
}

public enum SdkHttpError: Error, LocalizedError, Sendable {
    case invalidURL(String)
    case responseTooLarge(Int)
    case badResponse

    public var errorDescription: String? {
        switch self {
        case .invalidURL(let raw): return "Invalid URL: \(raw)"
        case .responseTooLarge(let limit): return "Response body exceeds limit (\(limit) bytes)"
        case .badResponse: return "Invalid HTTP response"
        }
    }
}

/// Async/await `URLSession` helper mirroring Android `SdkHttp.kt` with a streaming 16 MB cap
/// and strict `http`/`https` scheme enforcement (including redirects).
public enum SdkHttp {
    public static let maxResponseBytes = 16 * 1024 * 1024

    private final class TaskState {
        let maxBytes: Int
        var data = Data()
        var response: HTTPURLResponse?
        var continuation: CheckedContinuation<HttpBytesResponse, Error>?
        var failed = false
        var task: URLSessionDataTask?

        init(maxBytes: Int, continuation: CheckedContinuation<HttpBytesResponse, Error>) {
            self.maxBytes = maxBytes
            self.continuation = continuation
        }
    }

    private final class StreamingDelegate: NSObject, URLSessionDataDelegate, URLSessionTaskDelegate, @unchecked Sendable {
        private let lock = NSLock()
        private var states: [Int: TaskState] = [:]

        func register(_ task: URLSessionDataTask, maxBytes: Int, continuation: CheckedContinuation<HttpBytesResponse, Error>) {
            let state = TaskState(maxBytes: maxBytes, continuation: continuation)
            state.task = task
            lock.withLock { states[task.taskIdentifier] = state }
        }

        func cancelTask(identifier: Int) {
            let task: URLSessionDataTask? = lock.withLock { states[identifier]?.task }
            task?.cancel()
        }

        private func finish(_ taskId: Int, result: Result<HttpBytesResponse, Error>) {
            let cont: CheckedContinuation<HttpBytesResponse, Error>? = lock.withLock {
                guard let st = states.removeValue(forKey: taskId) else { return nil }
                st.failed = true
                let c = st.continuation
                st.continuation = nil
                return c
            }
            cont?.resume(with: result)
        }

        func urlSession(
            _ session: URLSession,
            task: URLSessionTask,
            willPerformHTTPRedirection response: HTTPURLResponse,
            newRequest request: URLRequest,
            completionHandler: @escaping (URLRequest?) -> Void
        ) {
            guard let scheme = request.url?.scheme?.lowercased(), scheme == "http" || scheme == "https" else {
                completionHandler(nil)
                let raw = request.url?.absoluteString ?? ""
                finish(task.taskIdentifier, result: .failure(SdkHttpError.invalidURL(raw)))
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
            guard let http = response as? HTTPURLResponse else {
                completionHandler(.cancel)
                finish(dataTask.taskIdentifier, result: .failure(SdkHttpError.badResponse))
                return
            }
            let maxBytes: Int? = lock.withLock {
                guard let st = states[dataTask.taskIdentifier], !st.failed else { return nil }
                st.response = http
                return st.maxBytes
            }
            guard let maxBytes else {
                completionHandler(.cancel)
                return
            }
            if response.expectedContentLength > Int64(maxBytes) {
                completionHandler(.cancel)
                finish(dataTask.taskIdentifier, result: .failure(SdkHttpError.responseTooLarge(maxBytes)))
                return
            }
            completionHandler(.allow)
        }

        func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive chunk: Data) {
            let overflowLimit: Int? = lock.withLock {
                guard let st = states[dataTask.taskIdentifier], !st.failed else { return nil }
                if st.data.count + chunk.count > st.maxBytes {
                    st.failed = true
                    return st.maxBytes
                }
                st.data.append(chunk)
                return nil
            }
            if let limit = overflowLimit {
                dataTask.cancel()
                finish(dataTask.taskIdentifier, result: .failure(SdkHttpError.responseTooLarge(limit)))
            }
        }

        func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
            let snapshot: (cont: CheckedContinuation<HttpBytesResponse, Error>?, http: HTTPURLResponse?, data: Data)? = lock.withLock {
                guard let st = states.removeValue(forKey: task.taskIdentifier) else { return nil }
                let c = st.continuation
                st.continuation = nil
                return (c, st.response, st.data)
            }
            guard let snapshot, let cont = snapshot.cont else { return }
            if let error {
                cont.resume(throwing: error)
                return
            }
            guard let http = snapshot.http else {
                cont.resume(throwing: SdkHttpError.badResponse)
                return
            }
            let finalUrl = http.url?.absoluteString ?? task.originalRequest?.url?.absoluteString ?? ""
            cont.resume(returning: HttpBytesResponse(statusCode: http.statusCode, body: snapshot.data, finalUrl: finalUrl))
        }
    }

    private static let delegate = StreamingDelegate()
    private static let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 12.0
        config.timeoutIntervalForResource = 20.0
        return URLSession(configuration: config, delegate: delegate, delegateQueue: nil)
    }()

    private static func validateHttpURL(_ raw: String) throws -> URL {
        guard let targetURL = URL(string: raw),
              let scheme = targetURL.scheme?.lowercased(),
              scheme == "http" || scheme == "https" else {
            throw SdkHttpError.invalidURL(raw)
        }
        return targetURL
    }

    public static func getText(url: String, headers: [String: String] = [:]) async throws -> HttpResponseData {
        let targetURL = try validateHttpURL(url)
        var req = URLRequest(url: targetURL)
        req.httpMethod = "GET"
        for (k, v) in headers {
            req.setValue(v, forHTTPHeaderField: k)
        }
        return try await execute(req)
    }

    public static func getBytes(url: String, headers: [String: String] = [:]) async throws -> HttpBytesResponse {
        let targetURL = try validateHttpURL(url)
        var req = URLRequest(url: targetURL)
        req.httpMethod = "GET"
        for (k, v) in headers {
            req.setValue(v, forHTTPHeaderField: k)
        }
        return try await executeBytes(req)
    }

    public static func postJSON(
        url: String,
        jsonBody: String,
        headers: [String: String] = [:]
    ) async throws -> HttpResponseData {
        let targetURL = try validateHttpURL(url)
        var req = URLRequest(url: targetURL)
        req.httpMethod = "POST"
        req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        for (k, v) in headers {
            req.setValue(v, forHTTPHeaderField: k)
        }
        req.httpBody = Data(jsonBody.utf8)
        return try await execute(req)
    }

    public static func postForm(
        url: String,
        form: [String: String],
        headers: [String: String] = [:]
    ) async throws -> HttpResponseData {
        let targetURL = try validateHttpURL(url)
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~")
        let encoded = form.keys.sorted().map { k -> String in
            let v = form[k] ?? ""
            let ek = k.addingPercentEncoding(withAllowedCharacters: allowed) ?? k
            let ev = v.addingPercentEncoding(withAllowedCharacters: allowed) ?? v
            return "\(ek)=\(ev)"
        }.joined(separator: "&")

        var req = URLRequest(url: targetURL)
        req.httpMethod = "POST"
        req.setValue("application/x-www-form-urlencoded; charset=utf-8", forHTTPHeaderField: "Content-Type")
        for (k, v) in headers {
            req.setValue(v, forHTTPHeaderField: k)
        }
        req.httpBody = Data(encoded.utf8)
        return try await execute(req)
    }

    private static func execute(_ request: URLRequest) async throws -> HttpResponseData {
        let res = try await executeBytes(request)
        return HttpResponseData(
            statusCode: res.statusCode,
            body: String(decoding: res.body, as: UTF8.self),
            finalUrl: res.finalUrl
        )
    }

    private static func executeBytes(_ request: URLRequest) async throws -> HttpBytesResponse {
        guard let scheme = request.url?.scheme?.lowercased(), scheme == "http" || scheme == "https" else {
            throw SdkHttpError.invalidURL(request.url?.absoluteString ?? "")
        }
        let task = session.dataTask(with: request)
        let taskId = task.taskIdentifier
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { cont in
                delegate.register(task, maxBytes: maxResponseBytes, continuation: cont)
                if Task.isCancelled {
                    delegate.cancelTask(identifier: taskId)
                    return
                }
                task.resume()
            }
        } onCancel: {
            delegate.cancelTask(identifier: taskId)
        }
    }
}
