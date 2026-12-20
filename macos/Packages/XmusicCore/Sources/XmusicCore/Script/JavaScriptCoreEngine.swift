import Foundation
import JavaScriptCore

public struct UserApiScriptInfo: Sendable {
    public let id: String
    public let name: String
    public let description: String
    public let version: String
    public let author: String
    public let homepage: String
    public let script: String

    public init(
        id: String,
        name: String,
        description: String,
        version: String,
        author: String,
        homepage: String,
        script: String
    ) {
        self.id = id
        self.name = name
        self.description = description
        self.version = version
        self.author = author
        self.homepage = homepage
        self.script = script
    }
}

public enum UserApiEngineEvent: Sendable {
    case action(action: String, dataJSON: String?, loadToken: Int64)
    case initFailed(errorMessage: String, loadToken: Int64)
    case log(level: String, message: String)
}

/// Single-serial-queue `JavaScriptCore` sandbox hosting `user-api-preload.js`.
/// Exact bridge parity with Android `QuickJsEngine.kt`:
/// - JS -> native: `__lx_native_call__(key, action, jsonData)` with actions `init`,
///   `showUpdateAlert`, `request`, `cancelRequest`, `response`
/// - Native helpers: `__lx_native_call__set_timeout`, `__lx_native_call__utils_str2b64`,
///   `__lx_native_call__utils_hex2b64`, `__lx_native_call__utils_b642buf`,
///   `__lx_native_call__utils_str2md5`, `__lx_native_call__utils_aes_encrypt`,
///   `__lx_native_call__utils_rsa_encrypt`
/// - Native -> JS: `__lx_native__(key, action, jsonData)` with actions `__run_error__`,
///   `__set_timeout__`, `request`, `cancelUserApiRequest`, `response`
public final class JavaScriptCoreEngine: @unchecked Sendable {
    public let httpClient: ScriptHttpClient
    public var onEvent: (@Sendable (UserApiEngineEvent) -> Void)?

    private let jsQueue = DispatchQueue(label: "com.startips.xmusic.jsc")
    private var context: JSContext?
    private var activeKey: String = ""
    private var activeLoadToken: Int64 = 0
    private var inited = false
    private var timeoutItems: [String: DispatchWorkItem] = [:]

    public init(httpClient: ScriptHttpClient = ScriptHttpClient()) {
        self.httpClient = httpClient
    }

    deinit {
        unloadScript()
    }

    public static func loadPreloadScript() -> String? {
        guard let url = Bundle.module.url(forResource: "user-api-preload", withExtension: "js"),
              let data = try? Data(contentsOf: url) else {
            return nil
        }
        return String(decoding: data, as: UTF8.self)
    }

    public func loadScript(info: UserApiScriptInfo, loadToken: Int64, preloadOverride: String? = nil) {
        jsQueue.async { [weak self] in
            guard let self else { return }
            self.loadScriptOnQueue(info: info, loadToken: loadToken, preloadOverride: preloadOverride)
        }
    }

    public func unloadScript() {
        jsQueue.async { [weak self] in
            guard let self else { return }
            self.cancelAllTimeoutsOnQueue()
            self.httpClient.cancelAll()
            self.context = nil
            self.activeKey = ""
            self.inited = false
        }
    }

    public func sendAction(_ action: String, dataJSON: String?) {
        jsQueue.async { [weak self] in
            self?.callJSOnQueue(action: action, dataJSON: dataJSON)
        }
    }

    private func loadScriptOnQueue(info: UserApiScriptInfo, loadToken: Int64, preloadOverride: String?) {
        cancelAllTimeoutsOnQueue()
        httpClient.cancelAll()
        let key = UUID().uuidString
        activeKey = key
        activeLoadToken = loadToken
        inited = false

        guard let preload = preloadOverride ?? Self.loadPreloadScript() else {
            emit(.initFailed(errorMessage: "Missing user-api-preload.js resource", loadToken: loadToken))
            return
        }

        guard let vm = JSVirtualMachine(), let ctx = JSContext(virtualMachine: vm) else {
            emit(.initFailed(errorMessage: "Failed to create JavaScriptCore context", loadToken: loadToken))
            return
        }
        self.context = ctx

        var lastException: String?
        ctx.exceptionHandler = { [weak self] _, exception in
            guard let self else { return }
            let msg = exception?.toString() ?? "Unknown JavaScript error"
            lastException = msg
            self.emit(.log(level: "error", message: msg))
        }

        bindConsole(on: ctx)
        bindNativeBridge(on: ctx, key: key, loadToken: loadToken)

        lastException = nil
        ctx.evaluateScript(preload)
        if let err = lastException {
            emit(.initFailed(errorMessage: "Preload error: \(err)", loadToken: loadToken))
            return
        }

        guard let setupFn = ctx.objectForKeyedSubscript("lx_setup"), setupFn.isObject else {
            emit(.initFailed(errorMessage: "lx_setup missing after preload", loadToken: loadToken))
            return
        }
        setupFn.call(withArguments: [
            key,
            info.id,
            info.name,
            info.description,
            info.version,
            info.author,
            info.homepage,
            info.script,
        ])
        if let err = lastException {
            emit(.initFailed(errorMessage: "lx_setup error: \(err)", loadToken: loadToken))
            return
        }

        ctx.evaluateScript(info.script)
        if let err = lastException {
            callJSOnQueue(action: "__run_error__", dataJSON: nil)
            if !inited {
                inited = true
                emit(.initFailed(errorMessage: err, loadToken: loadToken))
            }
        }
    }

    private func bindConsole(on ctx: JSContext) {
        let makeLogger: @convention(block) (String) -> Any = { [weak self] level in
            let fn: @convention(block) () -> Void = { [weak self] in
                guard let args = JSContext.currentArguments() as? [JSValue] else { return }
                let msg = args.map { $0.toString() ?? "" }.joined(separator: " ")
                self?.emit(.log(level: level, message: msg))
            }
            return fn
        }
        let consoleObj = JSValue(newObjectIn: ctx)
        consoleObj?.setObject(makeLogger("info"), forKeyedSubscript: "log" as NSString)
        consoleObj?.setObject(makeLogger("info"), forKeyedSubscript: "info" as NSString)
        consoleObj?.setObject(makeLogger("warn"), forKeyedSubscript: "warn" as NSString)
        consoleObj?.setObject(makeLogger("error"), forKeyedSubscript: "error" as NSString)
        ctx.setObject(consoleObj, forKeyedSubscript: "console" as NSString)
    }

    private func bindNativeBridge(on ctx: JSContext, key: String, loadToken: Int64) {
        let nativeCall: @convention(block) (String, String, String?) -> Void = { [weak self] callKey, action, data in
            guard let self, callKey == self.activeKey else { return }
            switch action {
            case "request":
                if let data { self.handleNativeHTTPRequest(data, key: callKey) }
            case "cancelRequest":
                if let data { self.handleNativeCancelRequest(data) }
            case "init":
                guard !self.inited else { return }
                self.inited = true
                self.emit(.action(action: action, dataJSON: data, loadToken: loadToken))
            default:
                self.emit(.action(action: action, dataJSON: data, loadToken: loadToken))
            }
        }
        ctx.setObject(nativeCall, forKeyedSubscript: "__lx_native_call__" as NSString)

        let str2b64: @convention(block) (String) -> String = { input in
            SdkCryptoUtils.str2b64(input)
        }
        ctx.setObject(str2b64, forKeyedSubscript: "__lx_native_call__utils_str2b64" as NSString)

        let hex2b64: @convention(block) (String) -> String = { hex in
            SdkCryptoUtils.hex2b64(hex)
        }
        ctx.setObject(hex2b64, forKeyedSubscript: "__lx_native_call__utils_hex2b64" as NSString)

        let b642buf: @convention(block) (String) -> String = { input in
            SdkCryptoUtils.b642bufJSON(input)
        }
        ctx.setObject(b642buf, forKeyedSubscript: "__lx_native_call__utils_b642buf" as NSString)

        let str2md5: @convention(block) (String) -> String = { raw in
            SdkCryptoUtils.userApiStr2MD5(raw)
        }
        ctx.setObject(str2md5, forKeyedSubscript: "__lx_native_call__utils_str2md5" as NSString)

        let aesEncrypt: @convention(block) (String, String, String, String) -> String = { [weak self] data, k, iv, mode in
            do {
                return try SdkCryptoUtils.userApiAesEncrypt(dataBase64: data, keyBase64: k, ivBase64: iv, mode: mode)
            } catch {
                self?.emit(.log(level: "error", message: "utils_aes_encrypt error: \(error)"))
                return ""
            }
        }
        ctx.setObject(aesEncrypt, forKeyedSubscript: "__lx_native_call__utils_aes_encrypt" as NSString)

        let rsaEncrypt: @convention(block) (String, String, String) -> String = { [weak self] data, pubKey, padding in
            do {
                return try SdkCryptoUtils.userApiRsaEncrypt(dataBase64: data, publicKeyBase64: pubKey, padding: padding)
            } catch {
                self?.emit(.log(level: "error", message: "utils_rsa_encrypt error: \(error)"))
                return ""
            }
        }
        ctx.setObject(rsaEncrypt, forKeyedSubscript: "__lx_native_call__utils_rsa_encrypt" as NSString)

        let setTimeoutBlock: @convention(block) (Int64, Double) -> Void = { [weak self] timeoutId, rawDelayMs in
            guard let self else { return }
            let delayMs = max(0.0, rawDelayMs)
            let jobId = "\(key)_\(timeoutId)_\(UUID().uuidString)"
            let item = DispatchWorkItem { [weak self] in
                guard let self else { return }
                self.timeoutItems.removeValue(forKey: jobId)
                guard self.context != nil, self.activeKey == key else { return }
                self.callJSOnQueue(action: "__set_timeout__", dataJSON: String(timeoutId))
            }
            self.timeoutItems[jobId] = item
            self.jsQueue.asyncAfter(deadline: .now() + delayMs / 1000.0, execute: item)
        }
        ctx.setObject(setTimeoutBlock, forKeyedSubscript: "__lx_native_call__set_timeout" as NSString)
    }

    private func handleNativeHTTPRequest(_ rawData: String, key: String) {
        guard let data = rawData.data(using: .utf8),
              let payload = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let requestKey = payload["requestKey"] as? String, !requestKey.isEmpty else {
            return
        }
        let urlString = (payload["url"] as? String) ?? ""
        let options = payload["options"] as? [String: Any]
        if urlString.isEmpty {
            let errObj: [String: Any] = ["requestKey": requestKey, "error": "Invalid request URL", "response": NSNull()]
            if let json = Self.toJSONString(errObj) {
                jsQueue.async { [weak self] in
                    guard let self, self.activeKey == key else { return }
                    self.callJSOnQueue(action: "response", dataJSON: json)
                }
            }
            return
        }

        httpClient.execute(requestKey: requestKey, urlString: urlString, options: options) { [weak self] reqKey, error, respObj in
            guard let self else { return }
            let envelope: [String: Any] = [
                "requestKey": reqKey,
                "error": error ?? NSNull(),
                "response": respObj ?? NSNull(),
            ]
            guard let json = Self.toJSONString(envelope) else { return }
            self.jsQueue.async { [weak self] in
                guard let self, self.activeKey == key else { return }
                self.callJSOnQueue(action: "response", dataJSON: json)
            }
        }
    }

    private func handleNativeCancelRequest(_ rawData: String) {
        let reqKey: String
        if let data = rawData.data(using: .utf8),
           let parsed = try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed]) as? String {
            reqKey = parsed
        } else {
            reqKey = rawData.trimmingCharacters(in: CharacterSet(charactersIn: "\""))
        }
        if !reqKey.isEmpty {
            httpClient.cancel(requestKey: reqKey)
        }
    }

    private func callJSOnQueue(action: String, dataJSON: String?) {
        guard let ctx = context,
              let bridge = ctx.objectForKeyedSubscript("__lx_native__"),
              bridge.isObject else {
            return
        }
        if let dataJSON {
            bridge.call(withArguments: [activeKey, action, dataJSON])
        } else {
            bridge.call(withArguments: [activeKey, action])
        }
    }

    private func cancelAllTimeoutsOnQueue() {
        for item in timeoutItems.values {
            item.cancel()
        }
        timeoutItems.removeAll()
    }

    private func emit(_ event: UserApiEngineEvent) {
        onEvent?(event)
    }

    private static func toJSONString(_ obj: Any) -> String? {
        guard JSONSerialization.isValidJSONObject(obj),
              let data = try? JSONSerialization.data(withJSONObject: obj) else {
            return nil
        }
        return String(decoding: data, as: UTF8.self)
    }
}
