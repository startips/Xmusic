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

/// Async/await `URLSession` helper mirroring Android `SdkHttp.kt` with a 16 MB cap.
public enum SdkHttp {
    public static let maxResponseBytes = 16 * 1024 * 1024

    private static let session: URLSession = {
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 12.0
        config.timeoutIntervalForResource = 20.0
        return URLSession(configuration: config)
    }()

    public static func getText(url: String, headers: [String: String] = [:]) async throws -> HttpResponseData {
        guard let targetURL = URL(string: url) else {
            throw SdkHttpError.invalidURL(url)
        }
        var req = URLRequest(url: targetURL)
        req.httpMethod = "GET"
        for (k, v) in headers {
            req.setValue(v, forHTTPHeaderField: k)
        }
        return try await execute(req)
    }

    public static func getBytes(url: String, headers: [String: String] = [:]) async throws -> HttpBytesResponse {
        guard let targetURL = URL(string: url) else {
            throw SdkHttpError.invalidURL(url)
        }
        var req = URLRequest(url: targetURL)
        req.httpMethod = "GET"
        for (k, v) in headers {
            req.setValue(v, forHTTPHeaderField: k)
        }
        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse else {
            throw SdkHttpError.badResponse
        }
        if data.count > maxResponseBytes {
            throw SdkHttpError.responseTooLarge(maxResponseBytes)
        }
        return HttpBytesResponse(
            statusCode: http.statusCode,
            body: data,
            finalUrl: http.url?.absoluteString ?? req.url?.absoluteString ?? ""
        )
    }

    public static func postJSON(
        url: String,
        jsonBody: String,
        headers: [String: String] = [:]
    ) async throws -> HttpResponseData {
        guard let targetURL = URL(string: url) else {
            throw SdkHttpError.invalidURL(url)
        }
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
        guard let targetURL = URL(string: url) else {
            throw SdkHttpError.invalidURL(url)
        }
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
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw SdkHttpError.badResponse
        }
        if data.count > maxResponseBytes {
            throw SdkHttpError.responseTooLarge(maxResponseBytes)
        }
        let body = String(decoding: data, as: UTF8.self)
        return HttpResponseData(
            statusCode: http.statusCode,
            body: body,
            finalUrl: http.url?.absoluteString ?? request.url?.absoluteString ?? ""
        )
    }
}
