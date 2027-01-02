import Foundation
import Network
import XCTest
import XmusicSdk
@testable import XmusicCore

private final class MockNativeHttp: NativeHttpClient, @unchecked Sendable {
    private let handler: (NativeHttpRequest) throws -> NativeHttpResponse

    init(_ handler: @escaping (NativeHttpRequest) throws -> NativeHttpResponse) {
        self.handler = handler
    }

    func execute(request: NativeHttpRequest) throws -> NativeHttpResponse {
        try handler(request)
    }

    static func jsonOK(_ url: String, _ json: String) -> NativeHttpResponse {
        NativeHttpResponse(
            statusCode: 200,
            statusMessage: "OK",
            headers: [NativeHttpHeader(name: "Content-Type", value: "application/json")],
            body: Data(json.utf8),
            finalUrl: url
        )
    }

    static func registry(_ handler: @escaping (NativeHttpRequest) throws -> NativeHttpResponse) throws -> MusicSdkRegistry {
        let sdk = try NativeXmusicSdk(
            http: MockNativeHttp(handler),
            config: NativeSdkConfig(cacheDir: nil, hotUpdatePublicKeyB64: nil, hotUpdateManifestUrl: nil)
        )
        return MusicSdkRegistry(nativeSdk: sdk)
    }
}

/// Sync server stub that answers after 150 ms and records which uploads started, completed or were cancelled.
private final class SlowSyncURLProtocol: URLProtocol, @unchecked Sendable {
    private static let lock = NSLock()
    nonisolated(unsafe) private static var startedModules: [String: Int] = [:]
    nonisolated(unsafe) private static var completedModules: [String: Int] = [:]
    nonisolated(unsafe) private static var cancelled = 0
    nonisolated(unsafe) private static var revision = 0
    private var isDone = false

    static func reset() {
        lock.withLock {
            startedModules = [:]
            completedModules = [:]
            cancelled = 0
        }
    }

    static func started(_ module: String) -> Int { lock.withLock { startedModules[module] ?? 0 } }
    static func completed(_ module: String) -> Int { lock.withLock { completedModules[module] ?? 0 } }
    static var cancelledCount: Int { lock.withLock { cancelled } }

    override class func canInit(with request: URLRequest) -> Bool {
        guard let url = request.url, url.scheme == "https" || url.scheme == "http" else { return false }
        return !url.path.hasSuffix("/ws")
    }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        if request.httpMethod == "POST", let module = request.url?.lastPathComponent {
            Self.lock.withLock { Self.startedModules[module, default: 0] += 1 }
        }
        DispatchQueue.global().asyncAfter(deadline: .now() + 0.15) { [self] in
            guard let url = request.url else { return }
            let body: [String: Any]? = Self.lock.withLock {
                guard !isDone else { return nil }
                isDone = true
                if url.path.hasSuffix("/auth/pair") {
                    return ["deviceId": "dev_slow", "token": "tok", "serverName": "Slow"]
                }
                Self.revision += 1
                if request.httpMethod == "POST" {
                    Self.completedModules[url.lastPathComponent, default: 0] += 1
                }
                return ["revision": Self.revision, "deviceCount": 1, "modules": [String: Any]()]
            }
            guard let body,
                  let data = try? JSONSerialization.data(withJSONObject: body),
                  let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil) else { return }
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
        }
    }

    override func stopLoading() {
        Self.lock.withLock {
            guard !isDone else { return }
            isDone = true
            Self.cancelled += 1
        }
    }
}

/// Loopback WebSocket server that never sends a message and counts finished handshakes.
private final class SilentWebSocketServer: @unchecked Sendable {
    private let queue = DispatchQueue(label: "xmusic.tests.websocket")
    private let listener: NWListener
    private var connections: [NWConnection] = []
    private var handshakes = 0

    init() throws {
        let parameters = NWParameters.tcp
        parameters.requiredInterfaceType = .loopback
        let options = NWProtocolWebSocket.Options()
        options.autoReplyPing = true
        parameters.defaultProtocolStack.applicationProtocols.insert(options, at: 0)
        listener = try NWListener(using: parameters)
    }

    var handshakeCount: Int { queue.sync { handshakes } }

    func start() async throws -> UInt16 {
        listener.newConnectionHandler = { [weak self] connection in
            guard let self else { return }
            connections.append(connection)
            connection.stateUpdateHandler = { [weak self] state in
                if case .ready = state { self?.handshakes += 1 }
            }
            connection.start(queue: queue)
        }
        listener.start(queue: queue)
        for _ in 0..<100 {
            if let port = queue.sync(execute: { listener.port?.rawValue }), port != 0 { return port }
            try await Task.sleep(for: .milliseconds(20))
        }
        throw URLError(.cannotConnectToHost)
    }

    func stop() {
        queue.sync {
            listener.cancel()
            connections.forEach { $0.cancel() }
        }
    }
}

private struct GoldenFixtures: Decodable {
    struct AesVectors: Decodable {
        let keyUTF8: String
        let ivUTF8: String
        let plainUTF8: String
        let ecbPkcs7Base64: String
        let cbcEmptyIvBase64: String
        let cbcExplicitIvBase64: String
    }

    struct WyCryptoVectors: Decodable {
        let weapiJson: String
        let weapiSecretKey: String
        let weapiParams: String
        let weapiEncSecKey: String
        let eapiUrl: String
        let eapiJson: String
        let eapiParams: String
        let linuxapiJson: String
        let linuxapiEparams: String
    }

    struct RsaVectors: Decodable {
        let publicKeyBase64: String
        let plainReversedSecret: String
        let expectedCipherBase64: String
    }

    struct Md5Vectors: Decodable {
        let encodedHelloCN: String
        let expectedHelloCN: String
        let barePlusInput: String
        let expectedBarePlus: String
    }

    struct TxSignVector: Decodable {
        let input: String
        let expected: String
    }

    struct TxQrcVector: Decodable {
        let encryptedHex: String
        let expectedXml: String
    }

    let aes: AesVectors
    let wyCrypto: WyCryptoVectors
    let rsaNoPadding: RsaVectors
    let md5: Md5Vectors
    let txZzcSign: [TxSignVector]
    let txQrc: TxQrcVector
}

final class XmusicCoreTests: XCTestCase {
    private func loadFixtures() throws -> GoldenFixtures {
        let url = try XCTUnwrap(Bundle.module.url(forResource: "golden_vectors", withExtension: "json"))
        let data = try Data(contentsOf: url)
        return try JSONDecoder().decode(GoldenFixtures.self, from: data)
    }

    // MARK: - Rust xmusic-sdk Runtime & Gzip Utilities

    func testRustSdkLoadsBuiltinWasmBundleAndGzipGuardWorks() throws {
        let registry = try MockNativeHttp.registry { req in
            MockNativeHttp.jsonOK(req.url, "{}")
        }
        let info = registry.currentSourcesInfo()
        XCTAssertTrue(info.isBuiltin)
        XCTAssertEqual(info.abiVersion, 2)
        XCTAssertEqual(info.sha256.count, 64)
        XCTAssertEqual(registry.orderedSources, ["wy", "kw", "tx", "kg", "mg"])
        XCTAssertEqual(registry.extractMiguPlaylistId("https://music.migu.cn/v3/music/playlist/123456789?from=web"), "123456789")
        XCTAssertFalse(registry.wy.getLeaderboards().isEmpty)
        XCTAssertFalse(registry.tx.getLeaderboards().isEmpty)
        XCTAssertFalse(registry.kw.getLeaderboards().isEmpty)
        XCTAssertFalse(registry.kg.getLeaderboards().isEmpty)
        XCTAssertFalse(registry.mg.getLeaderboards().isEmpty)
    }

    func testGzipRoundTripAndMaxBytesGuard() throws {
        let sample = #"{"baseRevision":3,"payload":{"rules":"test-中文"}}"#
        let gz = try SdkCryptoUtils.gzipUTF8(sample)
        let restored = String(decoding: try SdkCryptoUtils.gunzip(gz), as: UTF8.self)
        XCTAssertEqual(restored, sample)

        let big = String(repeating: "A", count: 4096)
        let bigGz = try SdkCryptoUtils.gzipUTF8(big)
        XCTAssertThrowsError(try SdkCryptoUtils.gunzip(bigGz, maxBytes: 1024))
    }

    // MARK: - Models, Settings & DSP

    func testMusicTrackStorageAndLegacyRoundTripAllSources() throws {
        let kg = MusicTrack(
            id: "kg_HASH001",
            source: "kg",
            songId: "HASH001",
            name: "Mojito",
            singer: "周杰伦",
            albumName: "最伟大的作品",
            interval: "03:05",
            durationSec: 185,
            qualities: [QualityInfo(type: "flac", size: "30MB", hash: "HASHFLAC")],
            hash: "HASH001"
        )
        let kgBack = try XCTUnwrap(MusicTrack.fromStorageJSONString(kg.toStorageJSONString()))
        XCTAssertEqual(kgBack.hash, "HASH001")
        XCTAssertEqual(kgBack.qualities.first?.hash, "HASHFLAC")
        XCTAssertEqual(kgBack.bestQualityBadge(), QualityBadge(text: "SQ", tier: .secondary))
        XCTAssertEqual(kgBack.toLegacyUserApiDictionary()["hash"] as? String, "HASH001")

        let wy = MusicTrack(
            id: "wy_1868553",
            source: "wy",
            songId: "1868553",
            name: "晴天",
            singer: "周杰伦",
            albumName: "叶惠美",
            interval: "04:29",
            durationSec: 269,
            qualities: [QualityInfo(type: "flac24bit", size: "50MB")]
        )
        XCTAssertEqual(wy.toLegacyUserApiDictionary()["songmid"] as? Int64, 1_868_553)
        XCTAssertEqual(wy.bestQualityBadge(), QualityBadge(text: "HR", tier: .secondary))

        let mg = MusicTrack(
            id: "mg_600547",
            source: "mg",
            songId: "600547",
            name: "稻香",
            singer: "周杰伦",
            albumName: "魔杰座",
            interval: "03:43",
            durationSec: 223,
            qualities: [QualityInfo(type: "flac32bit", size: "60MB")],
            copyrightId: "6005470001",
            lrcUrl: "https://example.com/1.lrc",
            mrcUrl: "https://example.com/1.mrc",
            trcUrl: "https://example.com/1.trc"
        )
        let mgBack = try XCTUnwrap(MusicTrack.fromStorageJSONString(mg.toStorageJSONString()))
        XCTAssertEqual(mgBack.qualities.first?.type, "flac24bit")
        XCTAssertEqual(mgBack.copyrightId, "6005470001")
        XCTAssertEqual(mgBack.mrcUrl, "https://example.com/1.mrc")
    }

    func testSettingsSyncPreservesUnknownAndMatchesAndroidLocalOnlyKeys() throws {
        let localRaw = """
        {
          "common.themeMode": "light",
          "theme.id": "ocean",
          "player.playQuality": "320k",
          "desktopLyric.enable": true,
          "desktopLyric.isLock": true,
          "desktopLyric.textSize": 22,
          "player.cacheSize": "2048",
          "common.isEnableUserApiLog": true,
          "common.isEnableSyncLog": true,
          "car.mode": true,
          "car.uiScalePercent": 130,
          "car.keepScreenOn": false,
          "car.ignoreAudioFocus": true,
          "common.apiSource": "local_api_1",
          "macos.useSystemAccent": true,
          "macos.menuBarLyricEnabled": false,
          "androidFutureKey": "keep_me"
        }
        """

        let exportedNoApi = SettingsCodec.exportSyncableSettings(rawJSON: localRaw, includeApiSource: false)
        XCTAssertEqual(exportedNoApi["common.themeMode"] as? String, "light")
        XCTAssertEqual(exportedNoApi["desktopLyric.textSize"] as? Int, 22) // synced!
        XCTAssertEqual(exportedNoApi["androidFutureKey"] as? String, "keep_me")
        XCTAssertNil(exportedNoApi["desktopLyric.enable"])
        XCTAssertNil(exportedNoApi["desktopLyric.isLock"])
        XCTAssertNil(exportedNoApi["player.cacheSize"])
        XCTAssertNil(exportedNoApi["common.isEnableUserApiLog"])
        XCTAssertNil(exportedNoApi["common.isEnableSyncLog"])
        XCTAssertNil(exportedNoApi["car.mode"])
        XCTAssertNil(exportedNoApi["car.uiScalePercent"])
        XCTAssertNil(exportedNoApi["car.keepScreenOn"])
        XCTAssertNil(exportedNoApi["car.ignoreAudioFocus"])
        XCTAssertNil(exportedNoApi["common.apiSource"])
        XCTAssertNil(exportedNoApi["macos.useSystemAccent"])
        XCTAssertNil(exportedNoApi["macos.menuBarLyricEnabled"])

        let exportedWithApi = SettingsCodec.exportSyncableSettings(rawJSON: localRaw, includeApiSource: true)
        XCTAssertEqual(exportedWithApi["common.apiSource"] as? String, "local_api_1")

        let mergedJSON = try SettingsCodec.mergeRemoteSettingsPreservingLocal(
            currentRawJSON: localRaw,
            remoteObj: [
                "common.themeMode": "dark",
                "desktopLyric.enable": false,
                "desktopLyric.textSize": 24,
                "car.mode": false,
                "common.apiSource": "remote_api_2",
                "macos.useSystemAccent": false,
                "unknownFromAndroid": 42,
            ],
            includeApiSource: false
        )
        let mergedData = try XCTUnwrap(mergedJSON.data(using: .utf8))
        let merged = try XCTUnwrap(JSONSerialization.jsonObject(with: mergedData) as? [String: Any])
        XCTAssertEqual(merged["common.themeMode"] as? String, "dark")
        XCTAssertEqual(merged["desktopLyric.textSize"] as? Int, 24)
        XCTAssertEqual(merged["desktopLyric.enable"] as? Bool, true)
        XCTAssertEqual(merged["car.mode"] as? Bool, true)
        XCTAssertEqual(merged["common.apiSource"] as? String, "local_api_1")
        XCTAssertEqual(merged["macos.useSystemAccent"] as? Bool, true)
        XCTAssertEqual(merged["unknownFromAndroid"] as? Int, 42)

        // Ensure invalid macOS-only `system` seed ID never leaks into synced `theme.id`.
        var s = SettingsCodec.parseSettingsJSON(localRaw)
        s.themeSeedId = "system"
        s.macUseSystemAccent = true
        let saved = try SettingsCodec.mergeSettingsJSON(existingRawJSON: localRaw, settings: s)
        let savedObj = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(saved.utf8)) as? [String: Any])
        XCTAssertEqual(savedObj["theme.id"] as? String, "xmusic")
        XCTAssertEqual(savedObj["macos.useSystemAccent"] as? Bool, true)
        XCTAssertEqual(savedObj["androidFutureKey"] as? String, "keep_me")
    }

    func testMenuBarIconDefaultsToVisibleAndStaysLocal() throws {
        XCTAssertTrue(AppSettings().macMenuBarIconEnabled)
        var raw = #"{"macos.menuBarLyricEnabled":true,"macos.hideToMenuBarOnClose":false}"#
        var settings = SettingsCodec.parseSettingsJSON(raw)
        XCTAssertTrue(settings.macMenuBarIconEnabled)

        for visible in [false, true] {
            settings.macMenuBarIconEnabled = visible
            raw = try SettingsCodec.mergeSettingsJSON(existingRawJSON: raw, settings: settings)
            XCTAssertEqual(SettingsCodec.parseSettingsJSON(raw).macMenuBarIconEnabled, visible)
            XCTAssertNil(SettingsCodec.exportSyncableSettings(rawJSON: raw, includeApiSource: true)["macos.menuBarIconEnabled"])

            let merged = try SettingsCodec.mergeRemoteSettingsPreservingLocal(
                currentRawJSON: raw,
                remoteObj: ["macos.menuBarIconEnabled": !visible],
                includeApiSource: true
            )
            let restored = SettingsCodec.parseSettingsJSON(merged)
            XCTAssertEqual(restored.macMenuBarIconEnabled, visible)
            XCTAssertTrue(restored.macMenuBarLyricEnabled)
            XCTAssertFalse(restored.macHideToMenuBarOnClose)
        }
    }

    func testDspAndThemeTokens() throws {
        XCTAssertEqual(DspConfig.centerFreqsHz, [60, 230, 910, 3600, 14000])
        XCTAssertEqual(DspConfig.peakingCoeffs(centerFreqHz: 910, gainMillibels: 0, sampleRate: 48000), .identity)
        let boost = DspConfig.peakingCoeffs(centerFreqHz: 910, gainMillibels: 450, sampleRate: 48000)
        XCTAssertTrue(boost.active)
        XCTAssertGreaterThan(boost.b0, 1.0)
        XCTAssertTrue(DspConfig.lowShelfCoeffs(bassBoostPerMille: 500, sampleRate: 48000).active)

        let existing = #"{"deviceProfiles":{"bluetooth":"custom_1"},"customProfiles":[]}"#
        let serialized = try DspConfig.serializeProfilesJSON(
            existingRaw: existing,
            profiles: [EqCustomProfile(id: "c2", name: "Bright", bands: [0, 100, 200, 300, 400], bassBoost: 100, loudnessGain: 1500, updatedAt: 999)]
        )
        let root = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(serialized.utf8)) as? [String: Any])
        XCTAssertEqual((root["deviceProfiles"] as? [String: String])?["bluetooth"], "custom_1")
        let arr = try XCTUnwrap(root["customProfiles"] as? [[String: Any]])
        XCTAssertEqual(arr.first?["loudnessGain"] as? Int, 1200)

        let expectedHexes = ["#4DAF7C", "#3B82CE", "#7C5CCC", "#DA5C72", "#D4842A", "#5C7682"]
        XCTAssertEqual(XmusicThemeSeeds.options.map(\.hex), expectedHexes)
        XCTAssertEqual(XmusicThemeSeeds.find(id: "system").id, "xmusic")

        let dark = XmusicColorEngine.buildMacPalette(seed: XmusicThemeSeeds.defaultSeedColor, isDark: true)
        XCTAssertNotEqual(dark.canvasBackground.hexRGB, "#000000")
        XCTAssertEqual(dark.canvasBackground.hexRGB, "#151617")
        XCTAssertNotEqual(dark.textPrimary.hexRGB, "#FFFFFF")
        XCTAssertEqual(dark.textPrimary.hexRGB, "#E5E7EB")
        XCTAssertEqual(XmusicColorEngine.parseColor("rgb(59, 130, 206)").hexRGB, "#3B82CE")
        XCTAssertEqual(XmusicColorEngine.parseColor("#fff").hexRGB, "#FFFFFF")
    }

    // MARK: - Storage, Sync Contract & SSRF

    func testStorageWalOverflowAndPlaylistSearch() throws {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-core-test-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let engine = try XmusicStorageEngine(directoryURL: tempDir)
        try engine.setItem("small", value: "hello")
        XCTAssertEqual(try engine.getItem("small"), "hello")

        // > 262_144 characters overflows to blob file
        let bigValue = String(repeating: "音", count: XmusicStorageEngine.inlineMaxChars + 10)
        try engine.setItem("big", value: bigValue)
        XCTAssertEqual(try engine.getItem("big"), bigValue)
        let blobDir = tempDir.appendingPathComponent(XmusicStorageEngine.blobDirectoryName)
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: blobDir.path).count, 1)

        // Shrinking removes old blob
        try engine.setItem("big", value: "tiny")
        XCTAssertEqual(try engine.getItem("big"), "tiny")
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: blobDir.path).count, 0)

        let tracks = [
            MusicTrack(id: "wy_1", source: "wy", songId: "1", name: "100% Love", singer: "Artist_A", albumName: "Vol 1"),
            MusicTrack(id: "wy_2", source: "wy", songId: "2", name: "晴天", singer: "周杰伦", albumName: "叶惠美"),
        ]
        try engine.replacePlaylistTracks(listId: "default", tracks: tracks)
        XCTAssertEqual(try engine.loadPlaylistTracks(listId: "default").map(\.id), ["wy_1", "wy_2"])
        XCTAssertEqual(try engine.loadPlaylistTracks(listId: "default", searchQuery: "100%").map(\.id), ["wy_1"])
        XCTAssertEqual(try engine.loadPlaylistTracks(listId: "default", searchQuery: "artist_a").map(\.id), ["wy_1"])
        XCTAssertEqual(try engine.loadPlaylistTracks(listId: "default", searchQuery: "叶惠美").map(\.id), ["wy_2"])
    }

    func testSyncContractAndSSRFValidator() throws {
        XCTAssertEqual(try XmusicSyncContract.normalizeServerURL("sync.example.com/"), "https://sync.example.com")
        XCTAssertEqual(XmusicSyncContract.toWebSocketURL("https://sync.example.com"), "wss://sync.example.com/api/v1/ws")
        XCTAssertEqual(XmusicSyncContract.toWebSocketURL("http://127.0.0.1:8787"), "ws://127.0.0.1:8787/api/v1/ws")
        XCTAssertEqual(XmusicSyncContract.platformName, "macos")
        XCTAssertFalse(SyncModule.defaultEnabled.contains(.userApis))

        let cfg = StoredSyncConfig(
            serverUrl: "https://sync.example.com",
            serverName: "Home",
            deviceId: "dev_abc",
            deviceName: "MacBook Pro",
            token: "xms_token",
            revisions: ["playlists": 7],
            dirtyModules: ["settings"]
        )
        XCTAssertTrue(cfg.isPaired)
        let roundtrip = XmusicSyncContract.parseConfigJSON(try XmusicSyncContract.serializeConfigJSON(cfg))
        XCTAssertEqual(roundtrip, cfg)

        // Allowed public URLs
        XCTAssertTrue(ScriptURLValidator.isAllowed(try XCTUnwrap(URL(string: "https://example.com/script.js"))))
        XCTAssertTrue(ScriptURLValidator.isAllowed(try XCTUnwrap(URL(string: "https://1.1.1.1/test"))))

        // Blocked SSRF targets
        let blocked = [
            "file:///etc/passwd",
            "ftp://example.com/file",
            "http://localhost/admin",
            "http://foo.local/",
            "http://service.internal/",
            "http://127.0.0.1:8787/",
            "http://10.0.0.1/",
            "http://100.64.0.1/",
            "http://169.254.169.254/latest/meta-data/",
            "http://172.16.5.4/",
            "http://192.168.1.1/",
            "http://0.0.0.0/",
            "http://[::1]/",
            "http://[fc00::1]/",
            "http://[fe80::1]/",
            "http://[::ffff:127.0.0.1]/",
        ]
        for raw in blocked {
            XCTAssertFalse(ScriptURLValidator.isAllowed(try XCTUnwrap(URL(string: raw))), "Expected blocked: \(raw)")
        }
    }

    // MARK: - M1: Zero-JIT Rust QuickJS-NG Sandbox & 5-Platform WASM Parsers

    func testRustQuickJsRunsRealPreloadAndCryptoBridge() async throws {
        let f = try loadFixtures()
        let mockScript = """
        /**
         * @name Test QuickJS Source
         * @description Verifies real user-api-preload.js in Rust QuickJS-NG
         * @version 1.0.0
         * @author XmusicTest
         * @homepage https://example.com
         */
        const { EVENT_NAMES, on, send, utils } = globalThis.lx
        on(EVENT_NAMES.request, ({ source, action, info }) => {
          if (action !== 'musicUrl') return Promise.reject(new Error('unsupported'))
          const aesBytes = utils.crypto.aesEncrypt('\(f.aes.plainUTF8)', 'aes-128-ecb', '\(f.aes.keyUTF8)', '')
          const aesB64 = utils.buffer.bufToString(aesBytes, 'base64')
          const md5 = utils.crypto.md5('hello 中文+1')
          const rsaBytes = utils.crypto.rsaEncrypt('\(f.rsaNoPadding.plainReversedSecret)', '-----BEGIN PUBLIC KEY-----\\n\(f.rsaNoPadding.publicKeyBase64)\\n-----END PUBLIC KEY-----')
          const rsaB64 = utils.buffer.bufToString(rsaBytes, 'base64')
          return new Promise((resolve) => {
            setTimeout(() => {
              resolve('https://audio.example.com/' + source + '/' + info.musicInfo.songmid + '?aes=' + encodeURIComponent(aesB64) + '&md5=' + md5 + '&rsaLen=' + rsaB64.length)
            }, 15)
          })
        })
        send(EVENT_NAMES.inited, {
          status: true,
          sources: {
            wy: { type: 'music', actions: ['musicUrl'], qualitys: ['128k', '320k', 'flac'] },
            tx: { type: 'music', actions: ['musicUrl'], qualitys: ['128k', '320k', 'flac', 'flac24bit'] }
          }
        })
        """

        let meta = try XCTUnwrap(UserApiRepository.parseScriptHeader(mockScript))
        XCTAssertEqual(meta.name, "Test QuickJS Source")
        XCTAssertEqual(meta.version, "1.0.0")
        XCTAssertEqual(meta.author, "XmusicTest")

        let repo = UserApiRepository(storage: nil)
        _ = try repo.importFromScript(mockScript)
        let track = MusicTrack(
            id: "wy_1868553",
            source: "wy",
            songId: "1868553",
            name: "晴天",
            singer: "周杰伦",
            albumName: "叶惠美",
            qualities: [QualityInfo(type: "320k")]
        )
        let resolved = try await repo.resolveMusicUrl(track: track, preferredQuality: "320k")
        XCTAssertTrue(resolved.url.hasPrefix("https://audio.example.com/wy/1868553?"))
        XCTAssertTrue(resolved.url.contains("md5=\(f.md5.expectedHelloCN)"))
        XCTAssertTrue(resolved.url.contains("rsaLen=\(f.rsaNoPadding.expectedCipherBase64.count)"))
    }

    func testAll5SourcesViaRustWasmMatchAndroidFixtures() async throws {
        let f = try loadFixtures()
        let wySearchRaw = """
        {"code":200,"result":{"songCount":305,"songs":[{"id":327089,"name":"隐形的翅膀","dt":225000,"ar":[{"id":10562,"name":"张韶涵"}],"al":{"id":32333,"name":"潘朵拉","picUrl":"http://p1.music.126.net/test.jpg"},"sq":{"size":25165824},"h":{"size":9000000},"l":{"size":3600000},"privilege":{"id":327089,"maxBrLevel":"lossless","maxbr":999000}}]}}
        """
        let wySearchReg = try MockNativeHttp.registry { req in
            MockNativeHttp.jsonOK(req.url, wySearchRaw)
        }
        let wyRes = try await wySearchReg.wy.searchMusic(keyword: "隐形的翅膀", page: 1, limit: 20)
        XCTAssertEqual(wyRes.total, 305)
        XCTAssertEqual(wyRes.allPage, 16)
        XCTAssertEqual(wyRes.list.first?.id, "wy_327089")
        XCTAssertEqual(wyRes.list.first?.img, "https://p1.music.126.net/test.jpg")
        XCTAssertEqual(wyRes.list.first?.qualities.map(\.type), ["128k", "320k", "flac"])

        let wyLyricRaw = """
        {"code":200,"lrc":{"lyric":"[00:01:50]Fallback line"},"tlyric":{"lyric":"[00:01:50]翻译行"},"yrc":{"lyric":"{\\"t\\":0,\\"c\\":[{\\"tx\\":\\"作词 : 测试\\"}]}\\n[1500,2000](1500,500,0)Hel(2000,500,0)lo"},"ytlrc":{"lyric":"[00:01.50]你好"}}
        """
        let wyLyricReg = try MockNativeHttp.registry { req in MockNativeHttp.jsonOK(req.url, wyLyricRaw) }
        let wyTrack = MusicTrack(id: "wy_327089", source: "wy", songId: "327089", name: "隐形的翅膀", singer: "张韶涵", albumName: "潘朵拉")
        let wyLyric = try await wyLyricReg.wy.getLyric(track: wyTrack)
        XCTAssertTrue(wyLyric.lyric.contains("[00:00.000]作词 : 测试"))
        XCTAssertTrue(wyLyric.lyric.contains("[00:01.500]Hello"))
        XCTAssertTrue(wyLyric.lxlyric.contains("[00:01.500]<0,500>Hel<500,500>lo"))
        XCTAssertTrue(wyLyric.tlyric.contains("[00:01.500]你好"))

        let txLyricRaw = """
        {"code":0,"req":{"code":0,"data":{"lyric":"\(f.txQrc.encryptedHex)","trans":"","roma":""}}}
        """
        let txReg = try MockNativeHttp.registry { req in MockNativeHttp.jsonOK(req.url, txLyricRaw) }
        let txTrack = MusicTrack(id: "tx_1", source: "tx", songId: "001", name: "Hello", singer: "World", albumName: "Alb", txSongId: "123")
        let txLyric = try await txReg.tx.getLyric(track: txTrack)
        XCTAssertEqual(txLyric.lyric, "[00:00.000]Hello world")
        XCTAssertEqual(txLyric.lxlyric, "[00:00.000]<0,500>Hello<500,500> world")

        let kgReg = try MockNativeHttp.registry { req in
            if req.url.contains("search") {
                return MockNativeHttp.jsonOK(req.url, #"{"status":200,"candidates":[{"id":"11","accesskey":"abc","score":100}]}"#)
            }
            return MockNativeHttp.jsonOK(req.url, #"{"status":200,"fmt":"krc","content":"a3JjMTjb6kGOA0B3Yb6EHB7jW1mQdtGEFv+9juY3gAyyV56V4tt1d+aOfaI="}"#)
        }
        let kgTrack = MusicTrack(id: "kg_1", source: "kg", songId: "HASH", name: "Hello", singer: "KG", albumName: "Alb", durationSec: 180, hash: "HASH")
        let kgLyric = try await kgReg.kg.getLyric(track: kgTrack)
        XCTAssertEqual(kgLyric.lyric, "[00:00.000]Hello World")
        XCTAssertEqual(kgLyric.lxlyric, "[00:00.000]<0,500>Hello<500,500> World")

        let mgReg = try MockNativeHttp.registry { req in
            MockNativeHttp.jsonOK(req.url, "54df50a665a11162e9bdf146c8fc00f05f4fa45d3844ecca6a897d8d906dd96700a74406bc23ea9dd3b9583a12c501c1")
        }
        let mgTrack = MusicTrack(id: "mg_1", source: "mg", songId: "1", name: "Hello", singer: "MG", albumName: "Alb", copyrightId: "6001", mrcUrl: "https://cdn.example.test/1.mrc")
        let mgLyric = try await mgReg.mg.getLyric(track: mgTrack)
        XCTAssertTrue(mgLyric.lyric.contains("Hello"))
    }

    func testCrossSourceMatcherRankingAndFiltering() {
        let target = MusicTrack(id: "wy_1", source: "wy", songId: "1", name: "Mojito", singer: "周杰伦", albumName: "Mojito", interval: "03:05")
        let txLive = MusicTrack(id: "tx_live", source: "tx", songId: "2", name: "Mojito (Live)", singer: "周杰伦", albumName: "Live", interval: "03:05")
        let kwLong = MusicTrack(id: "kw_long", source: "kw", songId: "3", name: "Mojito", singer: "周杰伦", albumName: "Mojito", interval: "06:05")
        let kgLoose = MusicTrack(id: "kg_loose", source: "kg", songId: "4", name: "Mojito", singer: "周杰伦、方文山", albumName: "其他专辑", interval: "03:06")
        let txExact = MusicTrack(id: "tx_exact", source: "tx", songId: "5", name: "Mojito", singer: "周杰伦", albumName: "Mojito", interval: "03:05")

        let matched = CrossSourceMatcher.findMatchingTracks(
            target: target,
            sourceResults: [
                SearchMusicResult(source: "tx", list: [txLive, txExact], total: 2, page: 1, limit: 20, allPage: 1),
                SearchMusicResult(source: "kw", list: [kwLong], total: 1, page: 1, limit: 20, allPage: 1),
                SearchMusicResult(source: "kg", list: [kgLoose], total: 1, page: 1, limit: 20, allPage: 1),
            ]
        )
        XCTAssertEqual(matched.map(\.id), ["tx_exact", "kg_loose"])
    }

    func testPlaylistRepositoryStatsAndBackupRoundtrip() throws {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-m2-test-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let storage = try XmusicStorageEngine(directoryURL: tempDir)
        let playlists = PlaylistRepository(storage: storage)
        let stats = ListeningStatsRepository(storage: storage)

        let t1 = MusicTrack(id: "wy_100", source: "wy", songId: "100", name: "晴天", singer: "周杰伦", albumName: "叶惠美", interval: "04:29", durationSec: 269)
        let localTrack = MusicTrack(id: "local_abc", source: "local", songId: "abc", name: "Local Demo", singer: "Tester", albumName: "", localFilePath: "/tmp/demo.flac", localExt: "flac")

        XCTAssertTrue(playlists.toggleFavorite(t1))
        XCTAssertTrue(playlists.isFavorite(t1.id))
        playlists.recordRecentPlay(t1)
        playlists.addTracks([localTrack], to: PlaylistRepository.listIdLocal)
        let custom = playlists.createUserPlaylist(name: "Road Trip", initialTracks: [t1])
        XCTAssertEqual(playlists.tracks(for: custom.id).map(\.id), [t1.id])

        // Sync payload must exclude `local` and `download`
        let syncObj = playlists.exportSyncPayloadObject()
        XCTAssertNil(syncObj["localList"])
        XCTAssertEqual((syncObj["loveList"] as? [[String: Any]])?.count, 1)
        XCTAssertEqual((syncObj["userList"] as? [[String: Any]])?.count, 1)

        // Listening stats session tracker requires > 15 seconds
        let tracker = ListeningStatsSessionTracker()
        XCTAssertFalse(tracker.onPlaybackTick(trackId: t1.id, elapsedMs: 10_000).justQualified)
        let qualified = tracker.onPlaybackTick(trackId: t1.id, elapsedMs: 6_000)
        XCTAssertTrue(qualified.justQualified)
        XCTAssertEqual(qualified.secondsToRecord, 16)
        stats.recordQualifiedPlay(track: t1, incrementPlayCount: true, deltaSeconds: 16)
        XCTAssertEqual(stats.snapshot().totalPlays, 1)
        XCTAssertEqual(stats.snapshot().totalSeconds, 16)

        // Full backup export -> fresh storage restore preserves local list & restores everything
        let backupJSON = try BackupCodec.exportAllBackupJSON(storage: storage, playlists: playlists, currentSettings: AppSettings(themeMode: .dark))
        XCTAssertTrue(BackupCodec.isFullBackupData(Data(backupJSON.utf8)))

        let tempDir2 = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-m2-restore-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir2) }
        let storage2 = try XmusicStorageEngine(directoryURL: tempDir2)
        let playlists2 = PlaylistRepository(storage: storage2)
        let stats2 = ListeningStatsRepository(storage: storage2)
        playlists2.addTracks([localTrack], to: PlaylistRepository.listIdLocal)

        let summary = try BackupCodec.restoreAllBackupJSON(backupJSON, storage: storage2, playlists: playlists2, stats: stats2)
        XCTAssertEqual(summary.restoredPlaylistCount, 3)
        XCTAssertEqual(playlists2.tracks(for: PlaylistRepository.listIdLove).map(\.id), [t1.id])
        XCTAssertEqual(playlists2.userPlaylists().first?.name, "Road Trip")
        XCTAssertEqual(playlists2.tracks(for: PlaylistRepository.listIdLocal).map(\.id), [localTrack.id])
        XCTAssertEqual(stats2.snapshot().totalPlays, 1)

        // Single-playlist .lxmc (gzip) roundtrip
        let partJSON = try BackupCodec.exportSinglePlaylistJSON(listId: custom.id, name: "Gzip List", tracks: [t1])
        let gzBytes = try SdkCryptoUtils.gzipUTF8(partJSON)
        let parsedLxmc = try BackupCodec.parseSinglePlaylistData(gzBytes)
        XCTAssertEqual(parsedLxmc.name, "Gzip List")
        XCTAssertEqual(parsedLxmc.tracks.map(\.id), [t1.id])
        XCTAssertEqual(BackupCodec.detectSourceFromPlaylistInput("https://music.163.com/playlist?id=123"), "wy")
        XCTAssertEqual(BackupCodec.detectSourceFromPlaylistInput("https://y.qq.com/n/ryqq/playlist/99"), "tx")
    }

    func testCloudSyncClientPairGzipPushAndPull() async throws {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-sync-test-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let storage = try XmusicStorageEngine(directoryURL: tempDir)
        let playlists = PlaylistRepository(storage: storage)
        let stats = ListeningStatsRepository(storage: storage)
        let userApis = UserApiRepository(storage: storage)
        let track = MusicTrack(id: "tx_77", source: "tx", songId: "77", name: "稻香", singer: "周杰伦", albumName: "魔杰座")
        playlists.toggleFavorite(track)

        MockSyncURLProtocol.reset()
        let cfg = URLSessionConfiguration.ephemeral
        cfg.protocolClasses = [MockSyncURLProtocol.self]
        let mockSession = URLSession(configuration: cfg)

        let client = XmusicSyncClient(
            storage: storage,
            playlists: playlists,
            stats: stats,
            userApis: userApis,
            session: mockSession,
            tokenStore: InMemorySyncTokenStore(),
            getCurrentSettings: { AppSettings() },
            applyRestoredSettings: { _, _ in }
        )

        try await client.pair(serverUrl: "https://sync.test.local", secret: "pair-123", deviceName: "Test Mac")
        let st = await client.currentState()
        XCTAssertTrue(st.isPaired)
        XCTAssertEqual(st.serverName, "Mock Sync")
        XCTAssertEqual(st.deviceId, "dev_mac_1")
        XCTAssertEqual(MockSyncURLProtocol.capturedPlatform, "macos")
        XCTAssertTrue(MockSyncURLProtocol.capturedGzipPushedModules.contains("playlists"))
        XCTAssertFalse(MockSyncURLProtocol.capturedGzipPushedModules.contains("user_apis"))
        await client.unpair()
        let afterUnpair = await client.currentState()
        XCTAssertFalse(afterUnpair.isPaired)
    }

    func testSyncWebSocketStaysClosedDuringSystemSleep() async throws {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-sync-sleep-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let server = try SilentWebSocketServer()
        let port = try await server.start()
        defer { server.stop() }

        let storage = try XmusicStorageEngine(directoryURL: tempDir)
        let config = StoredSyncConfig(serverUrl: "http://127.0.0.1:\(port)", deviceId: "dev_sleep", token: "tok")
        try storage.setItem(XmusicSyncContract.keyConfig, value: XmusicSyncContract.serializeConfigJSON(config))
        let cfg = URLSessionConfiguration.ephemeral
        cfg.protocolClasses = [SlowSyncURLProtocol.self]
        let client = XmusicSyncClient(
            storage: storage,
            playlists: PlaylistRepository(storage: storage),
            stats: ListeningStatsRepository(storage: storage),
            userApis: UserApiRepository(storage: storage),
            session: URLSession(configuration: cfg),
            tokenStore: InMemorySyncTokenStore(),
            getCurrentSettings: { AppSettings() },
            applyRestoredSettings: { _, _ in }
        )

        func waitForConnection(_ expected: Bool) async throws -> Bool {
            for _ in 0..<100 {
                if await client.currentState().isConnected == expected { return true }
                try await Task.sleep(for: .milliseconds(50))
            }
            return false
        }

        // The server stays silent, so only the finished handshake can mark the client connected.
        await client.startIfPaired()
        let connected = try await waitForConnection(true)
        XCTAssertTrue(connected)
        XCTAssertEqual(server.handshakeCount, 1)

        await client.onSystemWillSleep()
        await client.syncNow()
        try await Task.sleep(for: .milliseconds(2_500))
        let asleep = await client.currentState()
        XCTAssertFalse(asleep.isConnected)
        XCTAssertFalse(asleep.isConnecting)
        XCTAssertEqual(server.handshakeCount, 1, "Nothing may reconnect while the system sleeps")

        await client.onSystemDidWake()
        let reconnected = try await waitForConnection(true)
        XCTAssertTrue(reconnected)
        XCTAssertEqual(server.handshakeCount, 2)
        await client.unpair()
    }

    func testSyncUploadsSurviveEditsArrivingMidRequest() async throws {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-sync-debounce-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let storage = try XmusicStorageEngine(directoryURL: tempDir)
        SlowSyncURLProtocol.reset()
        let cfg = URLSessionConfiguration.ephemeral
        cfg.protocolClasses = [SlowSyncURLProtocol.self]
        let client = XmusicSyncClient(
            storage: storage,
            playlists: PlaylistRepository(storage: storage),
            stats: ListeningStatsRepository(storage: storage),
            userApis: UserApiRepository(storage: storage),
            session: URLSession(configuration: cfg),
            tokenStore: InMemorySyncTokenStore(),
            debounceDelay: .milliseconds(200),
            statsDebounceDelay: .milliseconds(300),
            getCurrentSettings: { AppSettings() },
            applyRestoredSettings: { _, _ in }
        )
        try await client.pair(serverUrl: "https://sync.test.local", secret: "code", deviceName: "Test Mac")

        // Stats keep arriving faster than the delay, as they do during playback.
        SlowSyncURLProtocol.reset()
        for _ in 0..<20 {
            await client.markDirty(.listeningStats)
            try await Task.sleep(for: .milliseconds(100))
        }
        XCTAssertGreaterThanOrEqual(SlowSyncURLProtocol.completed("listening_stats"), 2, "Continuous edits must not starve uploads")

        // An edit landing while the previous upload is in flight must not abort it.
        await client.markDirty(.dislikeRules)
        for _ in 0..<1_000 where SlowSyncURLProtocol.started("dislike_rules") == 0 {
            try await Task.sleep(for: .milliseconds(5))
        }
        await client.markDirty(.dislikeRules)
        for _ in 0..<100 where SlowSyncURLProtocol.completed("dislike_rules") < 2 {
            try await Task.sleep(for: .milliseconds(50))
        }
        try await Task.sleep(for: .milliseconds(500))
        XCTAssertEqual(SlowSyncURLProtocol.completed("dislike_rules"), 2)
        XCTAssertEqual(SlowSyncURLProtocol.cancelledCount, 0)
        let dirty = await client.currentConfig().dirtyModules
        XCTAssertTrue(dirty.isEmpty)
        await client.unpair()
    }

    // MARK: - M3: Word-by-Word LyricEngine (LRC / QRC / KRC / YRC / MRC)

    func testLyricEngineWordTimingTranslationOffsetAndBinarySearch() {
        let info = LyricInfo(
            lyric: """
            [offset:100]
            [00:01.000]Hello World
            [00:05.500][00:12.000]Chorus Line
            """,
            tlyric: """
            [00:01.050]你好 世界
            [00:05.500]副歌第一遍
            """,
            rlyric: """
            [00:01.000]he lo wo ld
            """,
            lxlyric: """
            [00:01.000]<0,400>Hello<400,600> World
            """
        )

        let parsed = LyricEngine.parse(info)
        XCTAssertEqual(parsed.offsetMs, 100)
        XCTAssertTrue(parsed.hasWordTiming)
        XCTAssertEqual(parsed.lines.count, 3)

        let first = parsed.lines[0]
        XCTAssertEqual(first.timeMs, 1000)
        XCTAssertEqual(first.endTimeMs, 5500)
        XCTAssertEqual(first.text, "Hello World")
        XCTAssertEqual(first.translation, "你好 世界") // ±80ms tolerance match (1050 vs 1000)
        XCTAssertEqual(first.roma, "he lo wo ld")
        XCTAssertEqual(first.words.count, 2)
        XCTAssertEqual(first.words[0], LyricWordSpan(startOffsetMs: 0, durationMs: 400, text: "Hello"))
        XCTAssertEqual(first.words[1], LyricWordSpan(startOffsetMs: 400, durationMs: 600, text: " World"))

        // Multi-timestamp expansion sorted chronologically
        XCTAssertEqual(parsed.lines[1].timeMs, 5500)
        XCTAssertEqual(parsed.lines[1].translation, "副歌第一遍")
        XCTAssertEqual(parsed.lines[2].timeMs, 12000)
        XCTAssertEqual(parsed.lines[2].text, "Chorus Line")

        // Binary search with +100ms offset
        XCTAssertEqual(LyricEngine.activeLineIndex(in: parsed, positionMs: 500), -1)
        XCTAssertEqual(LyricEngine.activeLineIndex(in: parsed, positionMs: 900), 0)
        XCTAssertEqual(LyricEngine.activeLineIndex(in: parsed, positionMs: 5400), 1)
        XCTAssertEqual(LyricEngine.activeLineIndex(in: parsed, positionMs: 13000), 2)

        // Word-by-word luminance sweep progress
        let pMidWord0 = LyricEngine.wordProgress(for: first.words[0], lineStartMs: first.timeMs, offsetMs: parsed.offsetMs, positionMs: 1100)
        XCTAssertEqual(pMidWord0, 0.5, accuracy: 0.001)
        let pMidWord1 = LyricEngine.wordProgress(for: first.words[1], lineStartMs: first.timeMs, offsetMs: parsed.offsetMs, positionMs: 1600)
        XCTAssertEqual(pMidWord1, 0.5, accuracy: 0.001)

        // End-to-end word-timed LyricInfo -> LyricEngine
        let krcInfo = LyricInfo(lyric: "[00:00.000]Hello World", lxlyric: "[00:00.000]<0,500>Hello<500,500> World")
        let krcParsed = LyricEngine.parse(krcInfo)
        XCTAssertTrue(krcParsed.hasWordTiming)
        XCTAssertEqual(krcParsed.lines.first?.words.map(\.text), ["Hello", " World"])
    }

    // MARK: - M4: 64-bit DSP Processor, 1024-pt FFT Spectrum, LRU Audio Cache & Private Radio

    func testDspProcessorEqBoostLimiterAndFftSpectrum() {
        let spectrum = AudioSpectrumAnalyzer()
        let dsp = XmusicDspProcessor(spectrum: spectrum)
        let sr = 48000.0
        let frameCount = 4096

        // 1. Boost 910 Hz band by +10 dB and verify amplitude increase on 910 Hz sine wave
        dsp.updateParameters(XmusicDspParameters(enabled: true, bands: [0, 0, 1000, 0, 0], bassBoost: 0, loudnessGain: 0, volumeNorm: false))
        dsp.resetState(sampleRate: sr)

        var left = (0..<frameCount).map { i in Float(0.2 * sin(2.0 * .pi * 910.0 * Double(i) / sr)) }
        var right = left
        spectrum.registerConsumer()
        left.withUnsafeMutableBufferPointer { lBuf in
            right.withUnsafeMutableBufferPointer { rBuf in
                dsp.processNonInterleaved(channels: [lBuf.baseAddress!, rBuf.baseAddress!], frameCount: frameCount, sampleRate: sr)
            }
        }
        let tailPeak = left.suffix(1024).map { abs($0) }.max() ?? 0
        XCTAssertGreaterThan(tailPeak, 0.45, "Expected +10 dB 910 Hz boost to lift 0.2 sine wave peak well above 0.45")
        XCTAssertLessThanOrEqual(tailPeak, 0.97, "Stereo-linked limiter must keep output <= 0.96 ceiling")

        let fftSnap = spectrum.sampleSpectrum()
        XCTAssertEqual(fftSnap.bars.count, 32)
        XCTAssertGreaterThan(fftSnap.mid, fftSnap.bass)
        XCTAssertGreaterThan(fftSnap.mid, fftSnap.treble)
        spectrum.unregisterConsumer()

        // 2. Extreme loudness gain must be safely clamped by 0.96 envelope limiter without NaN/Inf
        dsp.updateParameters(XmusicDspParameters(enabled: true, bands: [1500, 1500, 1500, 1500, 1500], bassBoost: 1000, loudnessGain: 1200, volumeNorm: false))
        var hotL = (0..<2048).map { i in Float(0.9 * sin(2.0 * .pi * 230.0 * Double(i) / sr)) }
        var hotR = hotL
        hotL.withUnsafeMutableBufferPointer { lBuf in
            hotR.withUnsafeMutableBufferPointer { rBuf in
                dsp.processNonInterleaved(channels: [lBuf.baseAddress!, rBuf.baseAddress!], frameCount: 2048, sampleRate: sr)
            }
        }
        XCTAssertTrue(hotL.allSatisfy { $0.isFinite && abs($0) <= 1.0 })
        XCTAssertLessThanOrEqual(hotL.suffix(512).map { abs($0) }.max() ?? 1.0, 0.965)
    }

    func testSpectrumBassBarsDoNotMoveInLockstep() {
        for sr in [44_100.0, 48_000.0, 96_000.0, 192_000.0] {
            let analyzer = AudioSpectrumAnalyzer()
            analyzer.registerConsumer()
            // Tone on FFT bin 2: bars approaching it from below must rise gradually.
            let freq = 2.0 * sr / Double(AudioSpectrumAnalyzer.fftSize)
            let tone = (0..<AudioSpectrumAnalyzer.fftSize).map { i in
                Float(0.02 * sin(2.0 * .pi * freq * Double(i) / sr))
            }
            tone.withUnsafeBufferPointer { buf in
                analyzer.pushMonoSamples(buf.baseAddress!, count: buf.count, sampleRate: sr)
            }
            let bars = analyzer.sampleSpectrum().bars
            XCTAssertTrue(bars.allSatisfy { $0.isFinite && $0 >= 0 && $0 <= 1 })
            XCTAssertGreaterThanOrEqual(Set(bars[0..<5]).count, 4, "Bass bars collapsed onto one FFT bin at \(sr) Hz")
        }
    }

    func testTasteProfileStoreAndAudioStreamCacheEviction() async throws {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-m4-test-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let storage = try XmusicStorageEngine(directoryURL: tempDir)
        let playlists = PlaylistRepository(storage: storage)
        let stats = ListeningStatsRepository(storage: storage)
        let taste = TasteProfileStore(storage: storage, playlists: playlists, stats: stats)

        let jayTrack = MusicTrack(id: "wy_1", source: "wy", songId: "1", name: "晴天", singer: "周杰伦", albumName: "叶惠美")
        let blockedTrack = MusicTrack(id: "wy_2", source: "wy", songId: "2", name: "Noise Song", singer: "Bad Singer", albumName: "")
        playlists.toggleFavorite(jayTrack)
        taste.setSeedGenres(["mandopop", "rock"])
        taste.recordPositiveSignal(jayTrack, strong: true)
        taste.recordDislike(blockedTrack)

        try storage.setItem(BackupCodec.keyDislike, value: "# comment\nBad Rule@SomeArtist\nExact Ban\n")
        let rules = TasteProfileStore.parseDislikeRules(try storage.getItem(BackupCodec.keyDislike))
        XCTAssertEqual(rules.count, 2)
        XCTAssertTrue(rules[0].matches(name: "bad rule", singer: "Feat SomeArtist"))
        XCTAssertTrue(taste.isBlocked(blockedTrack))
        XCTAssertFalse(taste.isBlocked(jayTrack))

        let summary = taste.buildSummary()
        XCTAssertEqual(summary.topArtists.first?.displayName, "周杰伦")
        XCTAssertEqual(Set(summary.seedGenreIds), Set(["mandopop", "rock"]))

        // AudioStreamCache LRU eviction check
        let cacheDir = tempDir.appendingPathComponent("cache", isDirectory: true)
        try FileManager.default.createDirectory(at: cacheDir, withIntermediateDirectories: true)
        let oldFile = cacheDir.appendingPathComponent("old.mp3")
        let newFile = cacheDir.appendingPathComponent("new.mp3")
        try Data(repeating: 0x11, count: 600_000).write(to: oldFile)
        try FileManager.default.setAttributes([.modificationDate: Date(timeIntervalSinceNow: -3600)], ofItemAtPath: oldFile.path)
        try Data(repeating: 0x22, count: 600_000).write(to: newFile)

        let cache = AudioStreamCache(directoryURL: cacheDir, maxSizeMb: 1)
        await cache.evictIfNeeded()
        XCTAssertFalse(FileManager.default.fileExists(atPath: oldFile.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: newFile.path))

        // Magic-byte container detection & HTML/JSON rejection
        let flacFile = tempDir.appendingPathComponent("probe_flac")
        try Data([0x66, 0x4C, 0x61, 0x43, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]).write(to: flacFile)
        XCTAssertEqual(AudioStreamCache.detectAudioExtension(fileURL: flacFile, mimeType: nil, fallbackURL: flacFile), "flac")

        let m4aFile = tempDir.appendingPathComponent("probe_m4a")
        try Data([0, 0, 0, 0x20, 0x66, 0x74, 0x79, 0x70, 0x4D, 0x34, 0x41, 0x20, 0, 0, 0, 0]).write(to: m4aFile)
        XCTAssertEqual(AudioStreamCache.detectAudioExtension(fileURL: m4aFile, mimeType: nil, fallbackURL: m4aFile), "m4a")

        let htmlFile = tempDir.appendingPathComponent("probe_html")
        try Data("<!DOCTYPE html><html>403</html>".utf8).write(to: htmlFile)
        XCTAssertNil(AudioStreamCache.detectAudioExtension(fileURL: htmlFile, mimeType: "text/html", fallbackURL: htmlFile))
    }

    func testPlayModeQueuePlannerAndSettingsPersistence() throws {
        // 1. PlayMode cycle order matches Android
        XCTAssertEqual(PlayMode.listLoop.next, .random)
        XCTAssertEqual(PlayMode.random.next, .list)
        XCTAssertEqual(PlayMode.list.next, .singleLoop)
        XCTAssertEqual(PlayMode.singleLoop.next, .listLoop)
        XCTAssertEqual(PlayMode.fromSetting("SINGLE_LOOP"), .singleLoop)

        // 2. macos.playMode persists locally and never leaks into Cloud Sync
        var settings = AppSettings()
        settings.macPlayMode = .random
        let merged = try SettingsCodec.mergeSettingsJSON(existingRawJSON: nil, settings: settings)
        let parsed = SettingsCodec.parseSettingsJSON(merged)
        XCTAssertEqual(parsed.macPlayMode, .random)
        let exported = SettingsCodec.exportSyncableSettings(rawJSON: merged, includeApiSource: true)
        XCTAssertNil(exported["macos.playMode"])

        // macos.progressEffect defaults to wave (also for the retired "auto"), round-trips, and stays local as well
        XCTAssertEqual(AppSettings().macProgressEffect, .wave)
        XCTAssertEqual(ProgressEffect.fromSetting(nil), .wave)
        XCTAssertEqual(ProgressEffect.fromSetting("auto"), .wave)
        XCTAssertEqual(ProgressEffect.fromSetting("future_effect"), .wave)
        for effect in ProgressEffect.allCases {
            settings.macProgressEffect = effect
            let raw = try SettingsCodec.mergeSettingsJSON(existingRawJSON: merged, settings: settings)
            XCTAssertEqual(SettingsCodec.parseSettingsJSON(raw).macProgressEffect, effect)
            XCTAssertNil(SettingsCodec.exportSyncableSettings(rawJSON: raw, includeApiSource: true)["macos.progressEffect"])
        }

        // macos.interfaceMotion defaults to lively, round-trips, and stays local
        XCTAssertEqual(AppSettings().macInterfaceMotion, .lively)
        XCTAssertEqual(InterfaceMotion.fromSetting("future_motion"), .lively)
        settings.macInterfaceMotion = .calm
        let motionRaw = try SettingsCodec.mergeSettingsJSON(existingRawJSON: merged, settings: settings)
        XCTAssertEqual(SettingsCodec.parseSettingsJSON(motionRaw).macInterfaceMotion, .calm)
        XCTAssertNil(SettingsCodec.exportSyncableSettings(rawJSON: motionRaw, includeApiSource: true)["macos.interfaceMotion"])

        // macos.updateChannel defaults to nil (follows build channel), round-trips, and stays local
        XCTAssertNil(AppSettings().macUpdateChannel)
        XCTAssertNil(MacUpdateChannel.fromSetting(nil))
        XCTAssertNil(MacUpdateChannel.fromSetting("canary"))
        for channel in MacUpdateChannel.allCases {
            settings.macUpdateChannel = channel
            let channelRaw = try SettingsCodec.mergeSettingsJSON(existingRawJSON: merged, settings: settings)
            XCTAssertEqual(SettingsCodec.parseSettingsJSON(channelRaw).macUpdateChannel, channel)
            XCTAssertNil(SettingsCodec.exportSyncableSettings(rawJSON: channelRaw, includeApiSource: true)["macos.updateChannel"])
        }
        settings.macUpdateChannel = nil
        let clearedChannelRaw = try SettingsCodec.mergeSettingsJSON(existingRawJSON: merged, settings: settings)
        XCTAssertNil(SettingsCodec.parseSettingsJSON(clearedChannelRaw).macUpdateChannel)

        // 3. PlaybackQueuePlanner behavior across all 4 modes
        let tracks = (1...5).map { i in
            MusicTrack(id: "wy_\(i)", source: "wy", songId: "\(i)", name: "Song \(i)", singer: "Artist", albumName: "Album")
        }
        let planner = PlaybackQueuePlanner()
        planner.syncQueue(tracks, anchorTrackId: "wy_1")

        // listLoop wraps
        XCTAssertEqual(planner.peekNextTrack(queue: tracks, currentTrackId: "wy_5", mode: .listLoop, fromTrackEnd: true)?.id, "wy_1")
        // list stops at end on auto-end, wraps on manual next
        XCTAssertNil(planner.peekNextTrack(queue: tracks, currentTrackId: "wy_5", mode: .list, fromTrackEnd: true))
        XCTAssertEqual(planner.peekNextTrack(queue: tracks, currentTrackId: "wy_5", mode: .list, fromTrackEnd: false)?.id, "wy_1")
        // singleLoop replays current on auto-end, advances on manual next
        XCTAssertEqual(planner.peekNextTrack(queue: tracks, currentTrackId: "wy_2", mode: .singleLoop, fromTrackEnd: true)?.id, "wy_2")
        XCTAssertEqual(planner.peekNextTrack(queue: tracks, currentTrackId: "wy_2", mode: .singleLoop, fromTrackEnd: false)?.id, "wy_3")

        // random: peekNextTrack ALWAYS equals advanceNextTrack across full round + round rollover
        planner.resetShuffle(for: tracks, anchorTrackId: "wy_1")
        var curId = "wy_1"
        var visited: [String] = [curId]
        for _ in 0..<7 {
            let peeked = planner.peekNextTrack(queue: tracks, currentTrackId: curId, mode: .random, fromTrackEnd: true)
            let advanced = planner.advanceNextTrack(queue: tracks, currentTrackId: curId, mode: .random, fromTrackEnd: true)
            XCTAssertNotNil(peeked)
            XCTAssertEqual(peeked?.id, advanced?.id)
            curId = advanced!.id
            visited.append(curId)
        }
        XCTAssertEqual(Set(visited.prefix(5)).count, 5)
        // Next round must not immediately repeat the last track of the previous round
        XCTAssertNotEqual(visited[4], visited[5])

        // insertUpNext forces track next even in random mode
        planner.insertUpNext("wy_4", after: curId, in: tracks)
        if curId != "wy_4" {
            XCTAssertEqual(planner.peekNextTrack(queue: tracks, currentTrackId: curId, mode: .random, fromTrackEnd: true)?.id, "wy_4")
        }
    }

    func testBrowseCacheTwoTierPersistenceAndClear() throws {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-browse-cache-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let storage = try XmusicStorageEngine(directoryURL: tempDir)
        let cache = BrowseCacheRepository(storage: storage)

        let slItem = SongListItem(id: "pl_101", name: "Chill Vibes", author: "DJ", img: "https://example.com/a.jpg", playCount: "12万", source: "wy")
        let slPage = SongListPageResult(list: [slItem], total: 1, page: 1, limit: 30, source: "wy")
        cache.saveSongLists(slPage)

        let track = MusicTrack(id: "wy_9", source: "wy", songId: "9", name: "夜曲", singer: "周杰伦", albumName: "十一月的萧邦", interval: "03:46", durationSec: 226)
        let slDetail = SongListDetailResult(
            list: [track],
            page: 1,
            limit: 100,
            total: 1,
            source: "wy",
            info: SongListDetailInfo(name: "Chill Vibes", img: "https://example.com/a.jpg", author: "DJ")
        )
        cache.saveSongListDetail(slDetail, playlistId: "pl_101")

        let boardDetail = LeaderboardDetailResult(source: "tx", list: [track], total: 1, page: 1, limit: 100)
        cache.saveLeaderboardDetail(boardDetail, bangId: "26")

        cache.saveSearch(sourceFilter: "all", keyword: "周杰伦", tracks: [track])
        XCTAssertEqual(cache.peekSearch(sourceFilter: "all", keyword: " 周杰伦 ")?.data.first?.id, "wy_9")

        // Simulate app restart with fresh in-memory BrowseCacheRepository backed by same SQLite
        let coldCache = BrowseCacheRepository(storage: storage)
        XCTAssertNil(coldCache.peekSongLists(source: "wy"))
        let restoredLists = coldCache.loadSongListsFromDisk(source: "wy")
        XCTAssertEqual(restoredLists?.data.list.first?.id, "pl_101")
        XCTAssertEqual(restoredLists?.isStale, false)

        let restoredDetail = coldCache.loadSongListDetailFromDisk(source: "wy", playlistId: "pl_101")
        XCTAssertEqual(restoredDetail?.data.list.first?.name, "夜曲")

        let restoredBoard = coldCache.loadLeaderboardDetailFromDisk(source: "tx", bangId: "26")
        XCTAssertEqual(restoredBoard?.data.list.first?.id, "wy_9")

        // clearAll removes both memory and SQLite keys without touching unrelated settings
        try storage.setItem(SettingsCodec.keySetting, value: #"{"version":"2.1"}"#)
        coldCache.clearAll()
        XCTAssertNil(coldCache.peekSongLists(source: "wy"))
        XCTAssertNil(coldCache.loadSongListsFromDisk(source: "wy"))
        XCTAssertNil(coldCache.loadSongListDetailFromDisk(source: "wy", playlistId: "pl_101"))
        XCTAssertNil(coldCache.loadLeaderboardDetailFromDisk(source: "tx", bangId: "26"))
        XCTAssertEqual(try storage.getItem(SettingsCodec.keySetting), #"{"version":"2.1"}"#)
    }

    func testPlaylistRefreshPaginationDeduplicationAndStatsResolution() async throws {
        // 1. UserPlaylistInfo.isRefreshable
        let supported: Set<String> = ["wy", "tx", "kw", "kg", "mg"]
        XCTAssertTrue(UserPlaylistInfo(id: "u1", name: "WY", source: "wy", sourceListId: "123").isRefreshable(supportedOnlineSources: supported))
        XCTAssertTrue(UserPlaylistInfo(id: "u2", name: "Top", source: ListeningStatsRepository.sourceStats, sourceListId: "stats_top_20").isRefreshable(supportedOnlineSources: supported))
        XCTAssertTrue(UserPlaylistInfo(id: "u3", name: "Legacy", source: ListeningStatsRepository.sourceStats, sourceListId: "stats_top_50").isRefreshable(supportedOnlineSources: supported))
        XCTAssertTrue(UserPlaylistInfo(id: "u4", name: "Artist", source: ListeningStatsRepository.sourceStats, sourceListId: "stats_artist_周杰伦").isRefreshable(supportedOnlineSources: supported))
        XCTAssertFalse(UserPlaylistInfo(id: "u5", name: "BadArtist", source: ListeningStatsRepository.sourceStats, sourceListId: "stats_artist_   ").isRefreshable(supportedOnlineSources: supported))
        XCTAssertFalse(UserPlaylistInfo(id: "u6", name: "BadSrc", source: "unknown", sourceListId: "123").isRefreshable(supportedOnlineSources: supported))
        XCTAssertFalse(UserPlaylistInfo(id: "u7", name: "Manual", source: nil, sourceListId: nil).isRefreshable(supportedOnlineSources: supported))

        // 2. fetchOnlinePlaylistFull & fetchOnlinePlaylistTracks
        let t1 = MusicTrack(id: "wy_1", source: "wy", songId: "1", name: "S1", singer: "A", albumName: "")
        let t2 = MusicTrack(id: "wy_2", source: "wy", songId: "2", name: "S2", singer: "A", albumName: "")
        let t3 = MusicTrack(id: "wy_3", source: "wy", songId: "3", name: "S3", singer: "A", albumName: "")
        var calls = 0
        let fetched = try await PlaylistRepository.fetchOnlinePlaylistFull(fetchPage: { page in
            calls += 1
            if page == 1 {
                return SongListDetailResult(
                    list: [t1, t2],
                    page: 1,
                    limit: 2,
                    total: 3,
                    source: "wy",
                    info: SongListDetailInfo(name: "Page 1 Name", img: nil, desc: nil, author: "Me", playCount: "10")
                )
            }
            return SongListDetailResult(
                list: [t2, t3],
                page: 2,
                limit: 2,
                total: 3,
                source: "wy",
                info: SongListDetailInfo(name: "Page 2 Name", img: nil, desc: nil, author: "Me", playCount: "10")
            )
        })
        XCTAssertEqual(calls, 2)
        XCTAssertEqual(fetched.info?.name, "Page 1 Name")
        XCTAssertEqual(fetched.tracks.map(\.id), ["wy_1", "wy_2", "wy_3"])

        // 3. Reuse matching (source, sourceListId), updateOnlinePlaylistTracks, removeTracks sync guard
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-refresh-test-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let storage = try XmusicStorageEngine(directoryURL: tempDir)
        let playlists = PlaylistRepository(storage: storage)
        var mutatedCount = 0
        playlists.onLocalPlaylistMutated = { mutatedCount += 1 }

        let p1 = playlists.createUserPlaylist(name: "Fav Mix", source: "wy", sourceListId: "42", initialTracks: [t1])
        let p2 = playlists.createUserPlaylist(name: "Fav Mix Dup", source: "wy", sourceListId: "42", initialTracks: [t2])
        XCTAssertEqual(p1.id, p2.id)
        XCTAssertEqual(playlists.userPlaylists().count, 1)
        XCTAssertEqual(playlists.tracks(for: p1.id).map(\.id), ["wy_1", "wy_2"])

        let beforeMutations = mutatedCount
        playlists.updateOnlinePlaylistTracks(id: p1.id, tracks: [t2, t3, t3], updatedTimeMs: 1_700_000_123_456)
        XCTAssertEqual(playlists.tracks(for: p1.id).map(\.id), ["wy_2", "wy_3"])
        XCTAssertEqual(playlists.userPlaylists().first?.locationUpdateTime, 1_700_000_123_456)
        XCTAssertEqual(mutatedCount, beforeMutations + 1)

        let local1 = MusicTrack(id: "local_1", source: "local", songId: "1", name: "L1", singer: "X", albumName: "", localFilePath: "/tmp/l1.mp3")
        let local2 = MusicTrack(id: "local_2", source: "local", songId: "2", name: "L2", singer: "X", albumName: "", localFilePath: "/tmp/l2.mp3")
        playlists.addTracks([local1, local2], to: PlaylistRepository.listIdLocal)
        let mutationsBeforeLocalRemove = mutatedCount
        let removedLocal = playlists.removeTracks(trackIds: ["local_1", "local_2"], from: PlaylistRepository.listIdLocal)
        XCTAssertEqual(removedLocal, 2)
        XCTAssertEqual(mutatedCount, mutationsBeforeLocalRemove)

        // 4. ListeningStatsRepository.resolveTracksForStatsPlaylist avoids substring false positives
        let stats = ListeningStatsRepository(storage: storage)
        let vTrack = MusicTrack(id: "wy_v", source: "wy", songId: "v", name: "Slow Dancing", singer: "V", albumName: "")
        let avrilTrack = MusicTrack(id: "wy_avril", source: "wy", songId: "avril", name: "Complicated", singer: "Avril Lavigne", albumName: "")
        let collabTrack = MusicTrack(id: "wy_collab", source: "wy", songId: "c", name: "Duet", singer: "周杰伦 / V", albumName: "")
        stats.recordQualifiedPlay(track: avrilTrack, incrementPlayCount: true, deltaSeconds: 200)
        stats.recordQualifiedPlay(track: vTrack, incrementPlayCount: true, deltaSeconds: 180)
        stats.recordQualifiedPlay(track: collabTrack, incrementPlayCount: true, deltaSeconds: 120)

        XCTAssertEqual(stats.resolveTracksForStatsPlaylist(sourceListId: "stats_top_20").count, 3)
        XCTAssertEqual(stats.resolveTracksForStatsPlaylist(sourceListId: "stats_top_50").count, 3)
        XCTAssertEqual(
            Set(stats.resolveTracksForStatsPlaylist(sourceListId: "stats_artist_V").map(\.id)),
            Set(["wy_v", "wy_collab"])
        )
        XCTAssertTrue(stats.resolveTracksForStatsPlaylist(sourceListId: "invalid").isEmpty)
    }

    func testAutoRefreshPolicyAndTouchUpdateTime() throws {
        let t1 = MusicTrack(id: "wy_1", source: "wy", songId: "1", name: "S1", singer: "A", albumName: "")
        let t2 = MusicTrack(id: "wy_2", source: "wy", songId: "2", name: "S2", singer: "A", albumName: "")
        let t3 = MusicTrack(id: "wy_3", source: "wy", songId: "3", name: "S3", singer: "A", albumName: "")
        let extra = MusicTrack(id: "wy_extra", source: "wy", songId: "extra", name: "Extra", singer: "A", albumName: "")

        XCTAssertEqual(PlaylistAutoRefreshPolicy.evaluateRefreshDiff(existing: [t1, t2], fresh: [t1, t2]), .noChange)
        XCTAssertEqual(PlaylistAutoRefreshPolicy.evaluateRefreshDiff(existing: [t1, t2], fresh: [t1, t2, t3]), .applySilently)
        XCTAssertEqual(PlaylistAutoRefreshPolicy.evaluateRefreshDiff(existing: [t1, t2], fresh: [t2, t1]), .applySilently)
        XCTAssertEqual(PlaylistAutoRefreshPolicy.evaluateRefreshDiff(existing: [t1, extra], fresh: [t1, t2]), .needsConfirm)

        let nowMs: Int64 = 100 * 60 * 60 * 1000
        let ttl = PlaylistAutoRefreshPolicy.onlineRefreshTTLMs
        let backoff = PlaylistAutoRefreshPolicy.failureBackoffMs
        let supported: Set<String> = ["wy", "tx", "kw", "kg", "mg"]

        let fresh = UserPlaylistInfo(id: "fresh", name: "Fresh", source: "wy", sourceListId: "1", locationUpdateTime: nowMs - ttl + 1)
        let future = UserPlaylistInfo(id: "future", name: "Future", source: "wy", sourceListId: "2", locationUpdateTime: nowMs + 10_000)
        let statsPl = UserPlaylistInfo(id: "stats", name: "Stats", source: ListeningStatsRepository.sourceStats, sourceListId: "stats_top_20", locationUpdateTime: 1)
        let backedOff = UserPlaylistInfo(id: "backoff", name: "Backoff", source: "wy", sourceListId: "4", locationUpdateTime: 1)
        let nullTs = UserPlaylistInfo(id: "null_ts", name: "NullTs", source: "tx", sourceListId: "5", locationUpdateTime: nil)
        let o1 = UserPlaylistInfo(id: "o1", name: "O1", source: "kw", sourceListId: "6", locationUpdateTime: 100)
        let o2 = UserPlaylistInfo(id: "o2", name: "O2", source: "kg", sourceListId: "7", locationUpdateTime: 200)
        let o3 = UserPlaylistInfo(id: "o3", name: "O3", source: "mg", sourceListId: "8", locationUpdateTime: 300)
        let o4 = UserPlaylistInfo(id: "o4", name: "O4", source: "wy", sourceListId: "9", locationUpdateTime: 400)
        let o5 = UserPlaylistInfo(id: "o5", name: "O5", source: "wy", sourceListId: "10", locationUpdateTime: 500)

        let failures: [String: Int64] = ["backoff": nowMs - backoff + 1000]
        let selected = PlaylistAutoRefreshPolicy.selectDueOnlinePlaylists(
            from: [fresh, future, statsPl, backedOff, nullTs, o1, o2, o3, o4, o5],
            supportedOnlineSources: supported,
            nowMs: nowMs,
            lastFailedAtMs: failures
        )
        XCTAssertEqual(selected.map(\.id), ["null_ts", "o1", "o2", "o3", "o4"])

        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-touch-test-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let storage = try XmusicStorageEngine(directoryURL: tempDir)
        let playlists = PlaylistRepository(storage: storage)
        var mutatedCount = 0
        playlists.onLocalPlaylistMutated = { mutatedCount += 1 }
        let created = playlists.createUserPlaylist(name: "Test", source: "wy", sourceListId: "99", initialTracks: [t1])
        let beforeTouch = mutatedCount
        playlists.touchPlaylistUpdateTime(id: created.id, updatedTimeMs: 1_750_000_000_000)
        XCTAssertEqual(playlists.userPlaylists().first?.locationUpdateTime, 1_750_000_000_000)
        XCTAssertEqual(mutatedCount, beforeTouch)

        playlists.flushSync()
        let reloaded = PlaylistRepository(storage: storage)
        XCTAssertEqual(reloaded.userPlaylists().first?.locationUpdateTime, 1_750_000_000_000)
    }

    func testBatch1AuditFixes() async throws {
        // P0-10: ScriptURLValidator rejects hex/octal IPv4 and IPv6 zone-ID fail-closed
        for raw in [
            "http://0x7f000001/",
            "http://0177.0.0.1/",
            "http://127.1/",
            "http://[fe80::1%25en0]/",
            "http://[::1%25lo0]/",
            "http://198.18.0.1/",
        ] {
            if let u = URL(string: raw) {
                XCTAssertFalse(ScriptURLValidator.isAllowed(u), "Expected blocked: \(raw)")
            }
        }
        XCTAssertTrue(ScriptURLValidator.isAllowed(URL(string: "https://example.com/api")!))

        // P1-4: StoredSyncConfig statsEpoch round-trip & ListeningStatsRepository backup/rollback shard reset
        let cfg = StoredSyncConfig(serverUrl: "https://sync.example.com", deviceId: "dev_1", token: "tok", statsEpoch: 4)
        let cfgStr = try XmusicSyncContract.serializeConfigJSON(cfg)
        XCTAssertEqual(XmusicSyncContract.parseConfigJSON(cfgStr).statsEpoch, 4)

        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-batch1-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let storage = try XmusicStorageEngine(directoryURL: tempDir)
        let stats = ListeningStatsRepository(storage: storage)
        let t1 = MusicTrack(id: "wy_1", source: "wy", songId: "1", name: "Song", singer: "A", albumName: "")
        stats.recordQualifiedPlay(track: t1, incrementPlayCount: true, deltaSeconds: 120)
        XCTAssertEqual(stats.exportLocalShardObject()["totalSeconds"] as? Int64, 120)
        stats.resetLocalShard()
        XCTAssertEqual(stats.exportLocalShardObject()["totalSeconds"] as? Int64, 0)

        // Backup restore reloads display and resets local shard to restored stats
        let restoredStatsJSON = #"{"totalSeconds":500,"totalPlays":9,"dailySeconds":{},"hourlySeconds":[0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0],"tracks":{},"recentHistory":[]}"#
        try storage.setItem(ListeningStatsRepository.keyStats, value: restoredStatsJSON)
        stats.reloadFromStorage(resetLocalShard: true)
        XCTAssertEqual(stats.exportLocalShardObject()["totalSeconds"] as? Int64, 500)

        // P1-5: SettingsCodec preserves Android Material You "dynamic" theme seed
        var settings = AppSettings()
        settings.themeSeedId = XmusicThemeSeeds.androidDynamicSeedId
        let mergedSettingsStr = try SettingsCodec.mergeSettingsJSON(existingRawJSON: nil, settings: settings)
        let parsedSettings = SettingsCodec.parseSettingsJSON(mergedSettingsStr)
        XCTAssertEqual(parsedSettings.themeSeedId, XmusicThemeSeeds.androidDynamicSeedId)

        // P1-2: UserApiInfo decodes legacy JSON without updatedAt and preserves updatedAt when present
        let legacyApiJSON = #"{"id":"a1","name":"Src","description":"","version":"1.0","author":"Me","homepage":"","allowShowUpdateAlert":true}"#
        let decodedLegacy = try JSONDecoder().decode(UserApiInfo.self, from: Data(legacyApiJSON.utf8))
        XCTAssertEqual(decodedLegacy.updatedAt, 0)
        let modernApi = UserApiInfo(id: "a2", name: "Src2", description: "", version: "2.0", author: "Me", homepage: "", updatedAt: 123456)
        let modernData = try JSONEncoder().encode(modernApi)
        XCTAssertEqual(try JSONDecoder().decode(UserApiInfo.self, from: modernData).updatedAt, 123456)

        // P0-9: XmusicDspProcessor deferred resetState & NaN sanitization
        let dsp = XmusicDspProcessor()
        dsp.updateParameters(XmusicDspParameters(enabled: true, bands: [300, 0, 0, 0, 0], volumeNorm: true))
        dsp.resetState(sampleRate: 44100.0)
        var left: [Float] = [.nan, 0.5, -0.5, .infinity]
        var right: [Float] = [0.25, .nan, -0.25, -.infinity]
        left.withUnsafeMutableBufferPointer { lBuf in
            right.withUnsafeMutableBufferPointer { rBuf in
                dsp.processNonInterleaved(
                    channels: [lBuf.baseAddress!, rBuf.baseAddress!],
                    frameCount: 4,
                    sampleRate: 44100.0
                )
            }
        }
        XCTAssertTrue(left.allSatisfy { $0.isFinite && abs($0) <= 1.0 })
        XCTAssertTrue(right.allSatisfy { $0.isFinite && abs($0) <= 1.0 })

        // AudioStreamCache evictIfNeeded(protecting:) keeps active file even when maxSizeMb == 0
        let cacheDir = tempDir.appendingPathComponent("audio_cache", isDirectory: true)
        let cache = AudioStreamCache(directoryURL: cacheDir, maxSizeMb: 0)
        try FileManager.default.createDirectory(at: cacheDir, withIntermediateDirectories: true)
        let activeFile = cacheDir.appendingPathComponent("active.mp3")
        let staleFile = cacheDir.appendingPathComponent("stale.mp3")
        try Data(repeating: 0x11, count: 8192).write(to: activeFile)
        try Data(repeating: 0x22, count: 8192).write(to: staleFile)
        await cache.evictIfNeeded(protecting: activeFile)
        XCTAssertTrue(FileManager.default.fileExists(atPath: activeFile.path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: staleFile.path))
    }

    func testBatch2AuditFixes() async throws {
        // 1. P1-20: UserApiRepository empty synced list immediately wakes waitForInit with .idle
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-batch2-test-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let storage = try XmusicStorageEngine(directoryURL: tempDir)
        let userApis = UserApiRepository(storage: storage)
        userApis.applySyncedApisObject(["apis": []])
        let apiSnap = userApis.snapshot()
        XCTAssertTrue(apiSnap.apis.isEmpty)
        XCTAssertEqual(apiSnap.activeApiId, "")

        // 2. P1-23: PlaybackQueuePlanner.insertUpNext on fresh planner produces zero duplicates
        let tracks = (1...5).map { i in
            MusicTrack(id: "wy_\(i)", source: "wy", songId: "\(i)", name: "Song \(i)", singer: "Artist", albumName: "Album")
        }
        let planner = PlaybackQueuePlanner()
        planner.insertUpNext("wy_4", after: "wy_1", in: tracks)
        XCTAssertEqual(planner.peekNextTrack(queue: tracks, currentTrackId: "wy_1", mode: .random, fromTrackEnd: false)?.id, "wy_4")
        planner.insertUpNext("wy_1", after: "wy_1", in: tracks) // no-op when trackId == currentTrackId
        XCTAssertEqual(planner.peekNextTrack(queue: tracks, currentTrackId: "wy_1", mode: .random, fromTrackEnd: false)?.id, "wy_4")

        // 3. P1-24: XmusicStorageEngine.performTransaction atomic commit & rollback (including overflow blob cleanup)
        let bigValue = String(repeating: "测", count: XmusicStorageEngine.inlineMaxChars + 8)
        let blobDir = tempDir.appendingPathComponent(XmusicStorageEngine.blobDirectoryName)
        enum TestRollbackError: Error { case boom }
        XCTAssertThrowsError(try storage.performTransaction { tx in
            try tx.setItem("tx_key", value: bigValue)
            try tx.replacePlaylistTracks(listId: "tx_list", tracks: [tracks[0]])
            throw TestRollbackError.boom
        })
        XCTAssertNil(try storage.getItem("tx_key"))
        XCTAssertTrue(try storage.loadPlaylistTracks(listId: "tx_list").isEmpty)
        let remainingBlobs = (try? FileManager.default.contentsOfDirectory(atPath: blobDir.path)) ?? []
        XCTAssertEqual(remainingBlobs.count, 0)

        try storage.performTransaction { tx in
            try tx.setItem("tx_key", value: "committed")
            try tx.replacePlaylistTracks(listId: "tx_list", tracks: [tracks[0], tracks[1]])
        }
        XCTAssertEqual(try storage.getItem("tx_key"), "committed")
        XCTAssertEqual(try storage.loadPlaylistTracks(listId: "tx_list").map(\.id), ["wy_1", "wy_2"])

        // 4. P1-24: PlaylistRepository atomic restore filters builtin IDs & serializes concurrent writes
        let playlists = PlaylistRepository(storage: storage)
        let customInfo = UserPlaylistInfo(id: "userlist_test", name: "Test")
        let fakeBuiltin = UserPlaylistInfo(id: PlaylistRepository.listIdLocal, name: "FakeLocal")
        playlists.applyRestoredPlaylists(
            defaultTracks: [tracks[0]],
            loveTracks: [tracks[1]],
            userLists: [(customInfo, [tracks[2]]), (fakeBuiltin, [tracks[3]])]
        )
        XCTAssertEqual(playlists.userPlaylists().map(\.id), ["userlist_test"])
        XCTAssertTrue(playlists.tracks(for: PlaylistRepository.listIdLocal).isEmpty)

        await withTaskGroup(of: Void.self) { group in
            for t in tracks {
                group.addTask {
                    _ = playlists.toggleFavorite(t)
                    _ = playlists.addTracks([t], to: "userlist_test")
                }
            }
        }
        playlists.flushSync()
        let reloaded = PlaylistRepository(storage: storage)
        XCTAssertEqual(
            Set(reloaded.tracks(for: PlaylistRepository.listIdLove).map(\.id)),
            Set(playlists.tracks(for: PlaylistRepository.listIdLove).map(\.id))
        )
        XCTAssertEqual(
            Set(reloaded.tracks(for: "userlist_test").map(\.id)),
            Set(playlists.tracks(for: "userlist_test").map(\.id))
        )

        // 5. P1-24: ListeningStatsSessionTracker & ListeningStatsRepository & TasteProfileStore thread safety
        let tracker = ListeningStatsSessionTracker()
        let stats = ListeningStatsRepository(storage: storage)
        let taste = TasteProfileStore(storage: storage, playlists: playlists, stats: stats)
        await withTaskGroup(of: Void.self) { group in
            for i in 0..<20 {
                let t = tracks[i % tracks.count]
                group.addTask {
                    _ = tracker.onPlaybackTick(trackId: t.id, elapsedMs: 1_000)
                    stats.recordQualifiedPlay(track: t, incrementPlayCount: true, deltaSeconds: 20)
                    taste.recordPositiveSignal(t, strong: i % 2 == 0)
                }
            }
        }
        stats.flushSync()
        taste.flushSync()
        XCTAssertEqual(stats.snapshot().totalPlays, 20)
        XCTAssertEqual(stats.snapshot().totalSeconds, 400)
    }
}

private final class MockSyncURLProtocol: URLProtocol, @unchecked Sendable {
    private static let lock = NSLock()
    static var capturedPlatform: String = ""
    static var capturedGzipPushedModules: Set<String> = []

    static func reset() {
        lock.withLock {
            capturedPlatform = ""
            capturedGzipPushedModules = []
        }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let url = request.url!
        let path = url.path
        let bodyData = readBody(from: request)

        var statusCode = 200
        var respObj: [String: Any] = [:]

        if path == "/api/v1/auth/pair" {
            if let obj = try? JSONSerialization.jsonObject(with: bodyData) as? [String: Any],
               let platform = obj["platform"] as? String {
                Self.lock.withLock { Self.capturedPlatform = platform }
            }
            respObj = [
                "deviceId": "dev_mac_1",
                "deviceName": "Test Mac",
                "token": "tok_test_123",
                "serverName": "Mock Sync",
                "serverTime": 1700000000000,
            ]
        } else if path == "/api/v1/sync/summary" {
            respObj = [
                "deviceCount": 2,
                "serverName": "Mock Sync",
                "modules": [:] as [String: Any],
            ]
        } else if path.hasPrefix("/api/v1/sync/modules/"), request.httpMethod == "POST" {
            let mod = String(path.dropFirst("/api/v1/sync/modules/".count))
            let isGzip = request.value(forHTTPHeaderField: "Content-Encoding")?.lowercased() == "gzip"
            if isGzip,
               let unzipped = try? SdkCryptoUtils.gunzip(bodyData),
               let obj = try? JSONSerialization.jsonObject(with: unzipped) as? [String: Any],
               obj["payload"] != nil {
                Self.lock.withLock { _ = Self.capturedGzipPushedModules.insert(mod) }
            }
            respObj = ["module": mod, "revision": 1, "merged": false]
        } else if path.hasPrefix("/api/v1/devices") {
            respObj = ["devices": []]
        } else {
            statusCode = 404
        }

        let respData = (try? JSONSerialization.data(withJSONObject: respObj)) ?? Data("{}".utf8)
        let httpResp = HTTPURLResponse(url: url, statusCode: statusCode, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: httpResp, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: respData)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}

    private func readBody(from request: URLRequest) -> Data {
        if let body = request.httpBody { return body }
        guard let stream = request.httpBodyStream else { return Data() }
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buf = [UInt8](repeating: 0, count: 4096)
        while stream.hasBytesAvailable {
            let n = stream.read(&buf, maxLength: buf.count)
            if n > 0 { data.append(buf, count: n) } else { break }
        }
        return data
    }
}

extension XmusicCoreTests {
    func testBatch3CAuditFixes() async throws {
        // 1. SettingsCodec preserves local/unknown keys and writes NSNull for cleared customSeed
        let localRaw = ##"{"version":"2.1","common.themeMode":"dark","custom.futureFlag":"keep","macos.useSystemAccent":true,"theme.customSeed":"#ff0000"}"##
        let mergedRaw = try SettingsCodec.mergeRemoteSettingsPreservingLocal(
            currentRawJSON: localRaw,
            remoteObj: ["common.themeMode": "light", "macos.useSystemAccent": false],
            includeApiSource: false
        )
        let mergedObj = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(mergedRaw.utf8)) as? [String: Any])
        XCTAssertEqual(mergedObj["common.themeMode"] as? String, "light")
        XCTAssertEqual(mergedObj["custom.futureFlag"] as? String, "keep")
        XCTAssertEqual(mergedObj["macos.useSystemAccent"] as? Bool, true)

        let clearedSettings = AppSettings(customSeedColor: nil)
        let clearedRaw = try SettingsCodec.mergeSettingsJSON(existingRawJSON: localRaw, settings: clearedSettings)
        let clearedObj = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(clearedRaw.utf8)) as? [String: Any])
        XCTAssertTrue(clearedObj["theme.customSeed"] is NSNull)

        // 2. XmusicSyncContract.normalizeServerURL enforces HTTPS for public hosts
        XCTAssertEqual(try XmusicSyncContract.normalizeServerURL("sync.example.com/"), "https://sync.example.com")
        XCTAssertEqual(try XmusicSyncContract.normalizeServerURL("http://localhost:8080/"), "http://localhost:8080")
        XCTAssertEqual(try XmusicSyncContract.normalizeServerURL("http://nas.local:9000"), "http://nas.local:9000")
        XCTAssertEqual(try XmusicSyncContract.normalizeServerURL("http://192.168.1.10:8080"), "http://192.168.1.10:8080")
        XCTAssertEqual(try XmusicSyncContract.normalizeServerURL("http://10.0.0.5:8080"), "http://10.0.0.5:8080")
        XCTAssertEqual(try XmusicSyncContract.normalizeServerURL("http://127.0.0.1:8080"), "http://127.0.0.1:8080")
        XCTAssertThrowsError(try XmusicSyncContract.normalizeServerURL("http://sync.example.com"))
        XCTAssertThrowsError(try XmusicSyncContract.normalizeServerURL("https://user:pass@sync.example.com"))
        XCTAssertThrowsError(try XmusicSyncContract.normalizeServerURL("ftp://sync.example.com"))

        // 3. LyricEngine parses bilingual inline lines sharing the same timestamp
        let bilingual = LyricEngine.parse(lrcText: "[00:02.00]Hello\n[00:02.00]你好\n[00:05.00]World")
        XCTAssertEqual(bilingual.lines.count, 2)
        XCTAssertEqual(bilingual.lines[0].text, "Hello")
        XCTAssertEqual(bilingual.lines[0].translation, "你好")

        // 4. Legacy plaintext token migrates into SyncTokenStore and clears SQLite plaintext
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-batch3c-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let storage = try XmusicStorageEngine(directoryURL: tempDir)
        let playlists = PlaylistRepository(storage: storage)
        let stats = ListeningStatsRepository(storage: storage)
        let userApis = UserApiRepository(storage: storage)
        let legacyCfg = StoredSyncConfig(
            serverUrl: "https://sync.example.com",
            deviceId: "dev_legacy",
            token: "secret_legacy_tok"
        )
        try storage.setItem(XmusicSyncContract.keyConfig, value: try XmusicSyncContract.serializeConfigJSON(legacyCfg))
        let memStore = InMemorySyncTokenStore()
        let syncClient = XmusicSyncClient(
            storage: storage,
            playlists: playlists,
            stats: stats,
            userApis: userApis,
            tokenStore: memStore,
            getCurrentSettings: { AppSettings() },
            applyRestoredSettings: { _, _ in }
        )
        let migratedCfg = await syncClient.currentConfig()
        XCTAssertEqual(migratedCfg.token, "secret_legacy_tok")
        XCTAssertEqual(memStore.loadToken(account: "sync_token_dev_legacy"), "secret_legacy_tok")
        let persistedAfter = XmusicSyncContract.parseConfigJSON(try storage.getItem(XmusicSyncContract.keyConfig))
        XCTAssertEqual(persistedAfter.token, "")

        // 5. UserApiRepository exports & applies activeApiId
        let scriptA = "/**\n * @name SourceA\n * @version 1.0\n * @author Dev\n */\n"
        let scriptB = "/**\n * @name SourceB\n * @version 1.0\n * @author Dev\n */\n"
        let infoA = try userApis.importFromScript(scriptA)
        let infoB = try userApis.importFromScript(scriptB)
        let exported = userApis.exportSyncPayloadObject()
        XCTAssertEqual(exported["activeApiId"] as? String, infoB.id)
        var remoteObj = exported
        remoteObj["activeApiId"] = infoA.id
        userApis.applySyncedApisObject(remoteObj)
        XCTAssertEqual(userApis.snapshot().activeApiId, infoA.id)

        // 6. BrowseCacheRepository bounds disk entries
        let browse = BrowseCacheRepository(storage: storage, maxDiskEntries: 3)
        for i in 1...5 {
            let page = SongListPageResult(
                list: [SongListItem(id: "sl_\(i)", name: "List \(i)", author: "A", source: "wy")],
                total: 1,
                page: i,
                limit: 1,
                source: "wy"
            )
            browse.saveSongLists(page)
        }
        let diskKeys = try storage.listKeys(withPrefix: BrowseCacheRepository.keyPrefix)
            .filter { $0 != BrowseCacheRepository.diskIndexKey }
        XCTAssertLessThanOrEqual(diskKeys.count, 3)

        // 7. TasteProfileStore caps artistFeedback at 200 and handles partial JSON
        let taste = TasteProfileStore(storage: storage, playlists: playlists, stats: stats)
        for i in 0..<215 {
            let t = MusicTrack(id: "wy_t_\(i)", source: "wy", songId: "\(i)", name: "S\(i)", singer: "Artist\(i)", albumName: "")
            taste.recordPositiveSignal(t, strong: false)
        }
        taste.flushSync()
        let rawTaste = try XCTUnwrap(storage.getItem(TasteProfileStore.keyRadioProfile))
        let tasteObj = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(rawTaste.utf8)) as? [String: Any])
        let feedbackMap = try XCTUnwrap(tasteObj["artistFeedback"] as? [String: Any])
        XCTAssertLessThanOrEqual(feedbackMap.count, 200)

        try storage.setItem(TasteProfileStore.keyRadioProfile, value: #"{"seedGenreIds":["rock"]}"#)
        taste.reloadFromStorage()
        XCTAssertEqual(taste.buildSummary().seedGenreIds, ["rock"])

        // 8. SdkHttp rejects non-http(s) URLs
        do {
            _ = try await SdkHttp.getText(url: "file:///etc/hosts")
            XCTFail("Expected invalidURL error for file://")
        } catch SdkHttpError.invalidURL {
            // expected
        }
    }

    func testPlaybackSsrfFakeIpLogsAndTokenStore() async throws {
        // 1. Literal 198.18.0.0/15 remains blocked while DNS-resolved TUN Fake-IP 198.18.x.x is allowed
        XCTAssertFalse(ScriptURLValidator.isAllowed(URL(string: "http://198.18.0.1/api")!))
        XCTAssertTrue(ScriptURLValidator.isDisallowedResolvedIPv4String("198.18.3.193", allowBenchmarkFakeIP: false))
        XCTAssertFalse(ScriptURLValidator.isDisallowedResolvedIPv4String("198.18.3.193", allowBenchmarkFakeIP: true))
        XCTAssertFalse(ScriptURLValidator.isDisallowedResolvedIPv4String("198.19.255.1", allowBenchmarkFakeIP: true))
        // Private / loopback / link-local / CGNAT remain strictly blocked even when Fake-IP is allowed
        for privateIP in ["127.0.0.1", "10.0.0.1", "172.16.0.1", "192.168.1.1", "169.254.169.254", "100.64.0.1"] {
            XCTAssertTrue(
                ScriptURLValidator.isDisallowedResolvedIPv4String(privateIP, allowBenchmarkFakeIP: true),
                "Private IP must remain blocked: \(privateIP)"
            )
        }

        // 2. FileSyncTokenStore persists owner-only (0600) tokens across instances
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-token-log-test-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let fileStore = FileSyncTokenStore(directoryURL: tempDir)
        XCTAssertTrue(fileStore.saveToken("tok_adhoc_123", account: "sync_token_dev1"))
        let reloadedStore = FileSyncTokenStore(directoryURL: tempDir)
        XCTAssertEqual(reloadedStore.loadToken(account: "sync_token_dev1"), "tok_adhoc_123")
        let tokenFile = tempDir.appendingPathComponent("sync_tokens.json")
        let attrs = try FileManager.default.attributesOfItem(atPath: tokenFile.path)
        let perms = (attrs[.posixPermissions] as? NSNumber)?.intValue ?? 0
        XCTAssertEqual(perms & 0o777, 0o600)
        reloadedStore.deleteToken(account: "sync_token_dev1")
        XCTAssertNil(reloadedStore.loadToken(account: "sync_token_dev1"))

        // 3. AppLogRepository redaction, settings filtering, disk reload, and newline-safe rotation
        let redacted = AppLogRepository.redactSensitive(
            "GET https://u:pass123@example.com/api?token=abc123&vkey=xyz Authorization: Bearer secret_jwt {\"secret\":\"top\"}"
        )
        XCTAssertFalse(redacted.contains("pass123"))
        XCTAssertFalse(redacted.contains("abc123"))
        XCTAssertFalse(redacted.contains("xyz"))
        XCTAssertFalse(redacted.contains("secret_jwt"))
        XCTAssertFalse(redacted.contains("top"))

        let logDir = tempDir.appendingPathComponent("logs", isDirectory: true)
        var settings = AppSettings()
        settings.enableUserApiLog = false
        settings.enableSyncLog = false
        let settingsLock = NSLock()
        let logRepo = AppLogRepository(directoryURL: logDir) {
            settingsLock.withLock { settings }
        }
        logRepo.log(level: .info, category: .userApi, tag: "UserApi", message: "ignored info")
        logRepo.log(level: .error, category: .userApi, tag: "UserApi", message: "recorded error")
        logRepo.log(level: .info, category: .playback, tag: "Player", message: "play started")
        logRepo.flushSync()

        let snap = logRepo.snapshot()
        XCTAssertEqual(snap.entries.count, 2)
        XCTAssertEqual(snap.entries[0].message, "recorded error")
        XCTAssertEqual(snap.entries[1].message, "play started")
        XCTAssertGreaterThan(snap.fileSizeBytes, 0)

        let reloadedLogs = AppLogRepository(directoryURL: logDir) { AppSettings() }
        reloadedLogs.flushSync()
        XCTAssertEqual(reloadedLogs.snapshot().entries.count, 2)

        // Newline-safe trimming
        let sample = Data((0..<20).map { "line-\($0)-payload\n" }.joined().utf8)
        let trimmed = AppLogRepository.trimLogBytesIfNeeded(sample, maxBytes: 100, targetBytes: 60)
        XCTAssertLessThanOrEqual(trimmed.count, 100)
        XCTAssertTrue(String(decoding: trimmed, as: UTF8.self).hasPrefix("line-"))

        logRepo.clearLogs()
        logRepo.flushSync()
        XCTAssertTrue(logRepo.snapshot().entries.isEmpty)
        XCTAssertEqual(logRepo.snapshot().fileSizeBytes, 0)
    }

    func testUserApiAutoSwitchEngineStandbyQualityAndHealth() async throws {
        let apiA = UserApiInfo(id: "api_a", name: "Source A", description: "", version: "1.0", author: "T", homepage: "")
        let apiB = UserApiInfo(id: "api_b", name: "Source B", description: "", version: "1.0", author: "T", homepage: "")
        let apiC = UserApiInfo(id: "api_c", name: "Source C", description: "", version: "1.0", author: "T", homepage: "")

        let trackWy = MusicTrack(
            id: "wy_100",
            source: "wy",
            songId: "100",
            name: "晴天",
            singer: "周杰伦",
            albumName: "叶惠美",
            interval: "04:29",
            durationSec: 269
        )

        // 1. Standby script tried before cross-platform when primary fails
        let statuses1: [String: UserApiStatus] = [
            "api_a": .ready(apiId: "api_a", name: "Source A", sources: ["wy": UserApiSourceCap(actions: ["musicUrl"], qualities: ["128k", "320k"])]),
            "api_b": .ready(apiId: "api_b", name: "Source B", sources: ["wy": UserApiSourceCap(actions: ["musicUrl"], qualities: ["128k", "320k"])]),
        ]
        let health1 = UserApiHealthTracker()
        var crossPlatformCalled = false
        let res1 = try await UserApiAutoSwitchOrchestrator.resolve(
            track: trackWy,
            preferredQuality: "320k",
            forceRefresh: false,
            apis: [apiA, apiB],
            activeApiId: "api_a",
            priorityIds: ["api_a", "api_b"],
            disabledFallbackIds: [],
            autoSwitchApiSource: true,
            autoSwitchPlatform: true,
            autoSwitchQuality: true,
            sourceOrder: SettingsCodec.allSourceIds,
            healthTracker: health1,
            getCachedStatus: { statuses1[$0] ?? .idle },
            ensureApiReady: { statuses1[$0] ?? .idle },
            resolveOnApi: { apiId, _, _, _ in
                if apiId == "api_a" { throw UserApiError.failed("Primary failed") }
                return ResolvedMusicUrl(url: "https://cdn.example.com/b.mp3", actualQuality: "320k", apiId: apiId, apiName: "Source B")
            },
            findOtherSources: { _, _ in
                crossPlatformCalled = true
                return []
            }
        )
        XCTAssertFalse(crossPlatformCalled)
        XCTAssertEqual(res1.apiId, "api_b")
        XCTAssertEqual(res1.effectiveTrack.source, "wy")
        XCTAssertTrue(res1.switchedApi)
        XCTAssertFalse(res1.switchedPlatform)

        // 2. Quality-insufficient auto-switch upgrades from 128k to flac via standby script
        let statuses2: [String: UserApiStatus] = [
            "api_a": .ready(apiId: "api_a", name: "Source A", sources: ["wy": UserApiSourceCap(actions: ["musicUrl"], qualities: ["128k"])]),
            "api_b": .ready(apiId: "api_b", name: "Source B", sources: ["wy": UserApiSourceCap(actions: ["musicUrl"], qualities: ["128k"])]),
            "api_c": .ready(apiId: "api_c", name: "Source C", sources: ["wy": UserApiSourceCap(actions: ["musicUrl"], qualities: ["128k", "320k", "flac"])]),
        ]
        var calledApis: [String] = []
        let res2 = try await UserApiAutoSwitchOrchestrator.resolve(
            track: trackWy,
            preferredQuality: "flac",
            forceRefresh: false,
            apis: [apiA, apiB, apiC],
            activeApiId: "api_a",
            priorityIds: ["api_a", "api_b", "api_c"],
            disabledFallbackIds: [],
            autoSwitchApiSource: true,
            autoSwitchPlatform: true,
            autoSwitchQuality: true,
            sourceOrder: SettingsCodec.allSourceIds,
            healthTracker: UserApiHealthTracker(),
            getCachedStatus: { statuses2[$0] ?? .idle },
            ensureApiReady: { statuses2[$0] ?? .idle },
            resolveOnApi: { apiId, _, _, _ in
                calledApis.append(apiId)
                if apiId == "api_a" {
                    return ResolvedMusicUrl(url: "https://cdn.example.com/a128.mp3", actualQuality: "128k", apiId: apiId, apiName: "Source A")
                }
                return ResolvedMusicUrl(url: "https://cdn.example.com/c.flac", actualQuality: "flac", apiId: apiId, apiName: "Source C")
            },
            findOtherSources: { _, _ in [] }
        )
        XCTAssertEqual(calledApis, ["api_a", "api_c"])
        XCTAssertEqual(res2.apiId, "api_c")
        XCTAssertEqual(res2.resolved.actualQuality, "flac")
        XCTAssertTrue(res2.upgradedQuality)

        // 3. Health tracker platform vs global cooldown and auto-promotion
        final class FakeClock: @unchecked Sendable {
            var now: Int64 = 1_000_000
        }
        let clock = FakeClock()
        let tracker = UserApiHealthTracker(clockMs: { clock.now })
        XCTAssertFalse(tracker.recordFailure(apiId: "api_a", platform: "tx", kind: .resolveOrPlayError))
        XCTAssertFalse(tracker.recordFailure(apiId: "api_a", platform: "tx", kind: .resolveOrPlayError))
        XCTAssertFalse(tracker.isAvailable(apiId: "api_a", platform: "tx", nowMs: clock.now))
        XCTAssertTrue(tracker.isAvailable(apiId: "api_a", platform: "wy", nowMs: clock.now))
        XCTAssertTrue(tracker.recordFailure(apiId: "api_a", platform: "wy", kind: .resolveOrPlayError))
        XCTAssertTrue(tracker.isGloballyCooledDown(apiId: "api_a", nowMs: clock.now))

        let promoted = UserApiAutoSwitchOrchestrator.pickAutoPromotionTarget(
            apis: [apiA, apiB, apiC],
            failedApiId: "api_a",
            priorityIds: ["api_a", "api_b", "api_c"],
            disabledFallbackIds: ["api_b"],
            healthTracker: tracker,
            statusesById: statuses2,
            nowMs: clock.now
        )
        XCTAssertEqual(promoted?.id, "api_c")

        clock.now += 61_000
        XCTAssertFalse(tracker.isGloballyCooledDown(apiId: "api_a", nowMs: clock.now))

        // 4. SettingsCodec round-trip & includeApiSource sync gating
        var s = AppSettings()
        s.apiSource = "api_a"
        s.autoSwitchApiSource = false
        s.autoSwitchQuality = false
        s.autoSwitchPlatform = true
        s.apiSourcePriority = ["api_a", "api_c"]
        s.apiSourceDisabledFallbackIds = ["api_b"]
        let raw = try SettingsCodec.mergeSettingsJSON(existingRawJSON: nil, settings: s)
        let parsed = SettingsCodec.parseSettingsJSON(raw)
        XCTAssertFalse(parsed.autoSwitchApiSource)
        XCTAssertFalse(parsed.autoSwitchQuality)
        XCTAssertTrue(parsed.autoSwitchPlatform)
        XCTAssertEqual(parsed.apiSourcePriority, ["api_a", "api_c"])
        XCTAssertEqual(parsed.apiSourceDisabledFallbackIds, ["api_b"])

        let exportedNoApi = SettingsCodec.exportSyncableSettings(rawJSON: raw, includeApiSource: false)
        XCTAssertNil(exportedNoApi["common.apiSource"])
        XCTAssertNil(exportedNoApi["common.apiSourcePriority"])
        XCTAssertNil(exportedNoApi["common.apiSourceDisabledFallbackIds"])
        XCTAssertEqual(exportedNoApi["player.autoSwitchApiSource"] as? Bool, false)
        XCTAssertEqual(exportedNoApi["player.autoSwitchQuality"] as? Bool, false)
    }

    func testSongListSearchInterleavingDeduplicationAndCache() throws {
        let wy1 = SongListItem(id: "100", name: "WY Mix 1", author: "A", source: "wy")
        let wy2 = SongListItem(id: "200", name: "WY Mix 2", author: "A", source: "wy")
        let kw1 = SongListItem(id: "100", name: "KW Mix 1", author: "B", source: "kw")
        let tx1 = SongListItem(id: "300", name: "TX Mix 1", author: "C", source: "tx")
        let wy1Dup = SongListItem(id: "100", name: "WY Mix 1 Dup", author: "A", source: "wy")

        // Same numeric ID across different sources must both survive; duplicate source|id is dropped
        let interleaved = MusicSdkRegistry.interleaveUniqueSongLists([
            [wy1, wy2, wy1Dup],
            [kw1],
            [tx1],
        ])
        XCTAssertEqual(interleaved.map { "\($0.source)|\($0.id)" }, ["wy|100", "kw|100", "tx|300", "wy|200"])

        let merged = MusicSdkRegistry.mergeUniqueSongLists(
            existing: [wy1, kw1],
            incoming: [wy1Dup, tx1, wy2]
        )
        XCTAssertEqual(merged.addedCount, 2)
        XCTAssertEqual(merged.merged.map { "\($0.source)|\($0.id)" }, ["wy|100", "kw|100", "tx|300", "wy|200"])

        let cache = BrowseCacheRepository(storage: nil)
        cache.saveSearchSongLists(sourceFilter: "all", keyword: "  Chill ", list: interleaved, hasMore: true)
        let hit = cache.peekSearchSongLists(sourceFilter: "all", keyword: "chill")
        XCTAssertEqual(hit?.data.list.count, 4)
        XCTAssertEqual(hit?.data.hasMore, true)
        XCTAssertEqual(hit?.isStale, false)

        cache.clearAll()
        XCTAssertNil(cache.peekSearchSongLists(sourceFilter: "all", keyword: "chill"))

        var s = AppSettings()
        s.searchMode = "songlist"
        let raw = try SettingsCodec.mergeSettingsJSON(existingRawJSON: nil, settings: s)
        XCTAssertEqual(SettingsCodec.parseSettingsJSON(raw).searchMode, "songlist")
    }

    func testAudioOutputRouteTrackerDetectsRemovalOnly() {
        var tracker = AudioOutputRouteTracker()
        // First observation only seeds the tracker.
        XCTAssertFalse(tracker.update(activeUID: "headphones-uid", availableUIDs: ["headphones-uid", "speakers-uid"]))
        XCTAssertEqual(tracker.activeUID, "headphones-uid")

        // Still-present device switch (user or system reroute) is not a removal.
        XCTAssertFalse(tracker.update(activeUID: "speakers-uid", availableUIDs: ["headphones-uid", "speakers-uid"]))
        XCTAssertEqual(tracker.activeUID, "speakers-uid")

        // Previously active device disappearing is a removal even when another device is available.
        XCTAssertFalse(tracker.update(activeUID: "headphones-uid", availableUIDs: ["headphones-uid", "speakers-uid"]))
        XCTAssertTrue(tracker.update(activeUID: "speakers-uid", availableUIDs: ["speakers-uid"]))
        XCTAssertEqual(tracker.activeUID, "speakers-uid")

        // Subsequent callbacks with no further change do not re-trigger.
        XCTAssertFalse(tracker.update(activeUID: "speakers-uid", availableUIDs: ["speakers-uid"]))

        // Nil active device (no output available) still counts as removal of the previous device.
        XCTAssertTrue(tracker.update(activeUID: nil, availableUIDs: []))
        XCTAssertNil(tracker.activeUID)
        XCTAssertFalse(tracker.update(activeUID: "speakers-uid", availableUIDs: ["speakers-uid"]))
    }

    func testAudioOutputRouteTrackerTwoStepRemovalAndConfigResume() {
        var tracker = AudioOutputRouteTracker(removalGraceWindow: 3.0)
        // Seed active headphones.
        XCTAssertFalse(tracker.update(activeUID: "hp-uid", availableUIDs: ["hp-uid", "spk-uid"], now: 100.0))

        // Step 1: CoreAudio switches default output to speakers while headphones are still briefly listed.
        XCTAssertFalse(tracker.update(activeUID: "spk-uid", availableUIDs: ["hp-uid", "spk-uid"], now: 100.2))
        XCTAssertEqual(tracker.activeUID, "spk-uid")

        // Step 2: Headphones disappear from device list shortly after -> must still detect removal!
        XCTAssertTrue(tracker.update(activeUID: "spk-uid", availableUIDs: ["spk-uid"], now: 100.6))
        // Repeated callback with unchanged list must not re-trigger.
        XCTAssertFalse(tracker.update(activeUID: "spk-uid", availableUIDs: ["spk-uid"], now: 100.7))

        // System route switch whose old device disappears AFTER grace window must NOT false-trigger.
        XCTAssertFalse(tracker.update(activeUID: "hp-uid", availableUIDs: ["hp-uid", "spk-uid"], now: 200.0))
        XCTAssertFalse(tracker.update(activeUID: "spk-uid", availableUIDs: ["hp-uid", "spk-uid"], now: 200.5))
        XCTAssertFalse(tracker.update(activeUID: "spk-uid", availableUIDs: ["spk-uid"], now: 205.0))

        // User-initiated switch clears grace buffer immediately so unplugging old device does not pause.
        XCTAssertFalse(tracker.update(activeUID: "hp-uid", availableUIDs: ["hp-uid", "spk-uid"], now: 300.0))
        XCTAssertFalse(tracker.update(activeUID: "spk-uid", availableUIDs: ["hp-uid", "spk-uid"], now: 300.2, userInitiated: true))
        XCTAssertFalse(tracker.update(activeUID: "spk-uid", availableUIDs: ["spk-uid"], now: 300.5))

        // Configuration-change resume guard: never resume during soft-fade pause or device removal.
        XCTAssertTrue(AudioOutputRouteTracker.shouldResumeAfterConfigurationChange(
            isPlayingState: true,
            isEnginePlaying: true,
            isPausedByFade: false,
            deviceRemoved: false
        ))
        XCTAssertFalse(AudioOutputRouteTracker.shouldResumeAfterConfigurationChange(
            isPlayingState: false,
            isEnginePlaying: true,
            isPausedByFade: true,
            deviceRemoved: false
        ))
        XCTAssertFalse(AudioOutputRouteTracker.shouldResumeAfterConfigurationChange(
            isPlayingState: true,
            isEnginePlaying: true,
            isPausedByFade: false,
            deviceRemoved: true
        ))
        XCTAssertFalse(AudioOutputRouteTracker.shouldResumeAfterConfigurationChange(
            isPlayingState: false,
            isEnginePlaying: false,
            isPausedByFade: false,
            deviceRemoved: false
        ))
    }

    func testPlaybackRecoveryCodecStripsLyricsBoundsQueueAndToleratesLegacySchema() throws {
        let tracks: [MusicTrack] = (0..<320).map { i in
            MusicTrack(
                id: "local_\(i)",
                source: "local",
                songId: "\(i)",
                name: "Track \(i)",
                singer: "Artist",
                albumName: "Album",
                durationSec: 200,
                localFilePath: "/music/\(i).flac",
                localLyric: "[00:00.00] Very long embedded lyrics payload #\(i)"
            )
        }
        let anchor = tracks[210]
        let state = try XCTUnwrap(
            PlaybackRecoveryCodec.makeState(
                currentTrack: anchor,
                queue: tracks,
                positionSec: 45.0,
                durationSec: 200.0,
                now: 1_700_000_000
            )
        )
        XCTAssertEqual(state.schemaVersion, PlaybackRecoveryCodec.currentSchemaVersion)
        XCTAssertEqual(state.queue.count, PlaybackRecoveryCodec.maxPersistedQueueCount)
        XCTAssertTrue(state.queue.contains(where: { $0.id == anchor.id }))
        XCTAssertNil(state.currentTrack?.localLyric)
        XCTAssertTrue(state.queue.allSatisfy { $0.localLyric == nil })

        // Legacy/partial snapshot missing schemaVersion and several non-optional MusicTrack fields still decodes.
        let minimalLegacyJSON = """
        {
          "currentTrack": { "id": "wy_99", "source": "wy", "songId": "99", "name": "Legacy Track" },
          "positionSec": 33.5
        }
        """
        let decoded = try XCTUnwrap(PlaybackRecoveryCodec.decode(minimalLegacyJSON))
        XCTAssertEqual(decoded.schemaVersion, 1)
        XCTAssertEqual(decoded.currentTrack?.id, "wy_99")
        XCTAssertEqual(decoded.currentTrack?.name, "Legacy Track")
        XCTAssertEqual(decoded.currentTrack?.qualities, [])
        XCTAssertEqual(decoded.queue.map(\.id), ["wy_99"])
        XCTAssertEqual(decoded.positionSec, 33.5, accuracy: 0.001)
    }

    func testPlaybackRecoveryCodecRoundTripSanitizeAndCorruption() throws {
        let track = MusicTrack(
            id: "wy_1",
            source: "wy",
            songId: "1",
            name: "夜曲",
            singer: "周杰伦",
            albumName: "十一月的萧邦",
            durationSec: 226
        )
        let other = MusicTrack(
            id: "kw_2",
            source: "kw",
            songId: "2",
            name: "晴天",
            singer: "周杰伦",
            albumName: "叶惠美",
            durationSec: 269
        )

        // Mid-track position survives round-trip with queue and track metadata intact.
        let mid = PlaybackRecoveryCodec.makeState(
            currentTrack: track,
            queue: [track, other],
            positionSec: 92.5,
            durationSec: 226,
            now: 1_700_000_000
        )
        let midState = try XCTUnwrap(mid)
        let encoded = try XCTUnwrap(PlaybackRecoveryCodec.encode(midState))
        let decoded = try XCTUnwrap(PlaybackRecoveryCodec.decode(encoded))
        XCTAssertEqual(decoded.currentTrack?.id, "wy_1")
        XCTAssertEqual(decoded.currentTrack?.name, "夜曲")
        XCTAssertEqual(decoded.queue.map(\.id), ["wy_1", "kw_2"])
        XCTAssertEqual(decoded.positionSec, 92.5, accuracy: 0.001)
        XCTAssertEqual(decoded.durationSec, 226, accuracy: 0.001)
        XCTAssertEqual(decoded.updatedAt, 1_700_000_000, accuracy: 0.001)

        // Near-end, beyond-duration and negative positions reset to 0.
        XCTAssertEqual(PlaybackRecoveryCodec.sanitizedPosition(positionSec: 225.0, durationSec: 226), 0)
        XCTAssertEqual(PlaybackRecoveryCodec.sanitizedPosition(positionSec: 500.0, durationSec: 226), 0)
        XCTAssertEqual(PlaybackRecoveryCodec.sanitizedPosition(positionSec: -3, durationSec: 226), 0)
        XCTAssertEqual(PlaybackRecoveryCodec.sanitizedPosition(positionSec: 100, durationSec: 226), 100, accuracy: 0.001)

        // Decode re-sanitizes stale near-end positions and fills a missing queue.
        let stale = PlaybackRecoveryState(
            currentTrack: track,
            queue: [],
            positionSec: 225.5,
            durationSec: 226,
            updatedAt: 0
        )
        let staleRaw = try XCTUnwrap(PlaybackRecoveryCodec.encode(stale))
        let staleDecoded = try XCTUnwrap(PlaybackRecoveryCodec.decode(staleRaw))
        XCTAssertEqual(staleDecoded.positionSec, 0)
        XCTAssertEqual(staleDecoded.queue.map(\.id), ["wy_1"])

        // No current track clears state; malformed JSON returns nil.
        XCTAssertNil(PlaybackRecoveryCodec.makeState(currentTrack: nil, queue: [track], positionSec: 10, durationSec: 226))
        XCTAssertNil(PlaybackRecoveryCodec.decode("not-json"))
        XCTAssertNil(PlaybackRecoveryCodec.decode(nil))
        XCTAssertNil(PlaybackRecoveryCodec.decode("{\"currentTrack\":null}"))
    }

    func testUserApiManualSubscriptionRefreshAndSyncFallback() async throws {
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("xmusic-sub-refresh-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tempDir) }
        let storage = try XmusicStorageEngine(directoryURL: tempDir)
        let repo = UserApiRepository(storage: storage)

        let scriptV1 = """
        /**
         * @name SubSource
         * @description First version
         * @version 1.0.0
         * @author Tester
         */
        globalThis.lx.send(globalThis.lx.EVENT_NAMES.inited, { sources: { wy: { actions: ['musicUrl'], qualitys: ['128k'] } } });
        """
        let scriptV2 = """
        /**
         * @name SubSource
         * @description Second version
         * @version 1.1.0
         * @author Tester
         */
        globalThis.lx.send(globalThis.lx.EVENT_NAMES.inited, { sources: { wy: { actions: ['musicUrl'], qualitys: ['128k', '320k'] } } });
        """
        let localOnlyScript = """
        /**
         * @name LocalOnly
         * @description Imported from file
         * @version 1.0.0
         * @author Local
         */
        globalThis.lx.send(globalThis.lx.EVENT_NAMES.inited, { sources: { wy: { actions: ['musicUrl'], qualitys: ['128k'] } } });
        """

        let subUrl = "https://example.com/sub.js"
        let subInfo = try repo.importFromScript(scriptV1, sourceUrl: subUrl)
        _ = try repo.importFromScript(localOnlyScript, sourceUrl: nil)
        XCTAssertEqual(subInfo.sourceUrl, subUrl)

        final class Counter: @unchecked Sendable {
            private let lock = NSLock()
            private var value = 0
            func inc() { lock.withLock { value += 1 } }
            func get() -> Int { lock.withLock { value } }
        }
        let mutations = Counter()
        repo.onLocalApisMutated = { mutations.inc() }

        let logDir = tempDir.appendingPathComponent("logs", isDirectory: true)
        let logRepo = AppLogRepository(directoryURL: logDir) { AppSettings(enableUserApiLog: false) }
        repo.onLifecycleLog = { level, message in
            logRepo.log(level: LogLevel.fromToken(level), category: .userApi, tag: "UserApi", message: message, alwaysRecord: true)
        }

        // 1. Unchanged remote script -> upToDate, no mutation/sync triggered, lifecycle log recorded
        let resSame = await repo.refreshAllSubscriptions { url in
            XCTAssertEqual(url, subUrl)
            return (200, scriptV1)
        }
        XCTAssertEqual(resSame.updatedCount, 0)
        XCTAssertEqual(resSame.upToDateCount, 1)
        XCTAssertTrue(resSame.failed.isEmpty)
        XCTAssertEqual(mutations.get(), 0)
        XCTAssertTrue(logRepo.snapshot().entries.contains { $0.message.contains("up to date") })

        // 2. HTML error page / invalid header -> fails safely without clobbering stored v1 script
        let resInvalid = await repo.refreshAllSubscriptions { _ in
            (200, "<html><body>502 Bad Gateway</body></html>")
        }
        XCTAssertEqual(resInvalid.updatedCount, 0)
        XCTAssertEqual(resInvalid.failed.count, 1)
        XCTAssertEqual(mutations.get(), 0)
        XCTAssertEqual(try storage.getItem("\(UserApiRepository.keyUserApiList)\(subInfo.id)"), scriptV1)
        XCTAssertTrue(logRepo.snapshot().entries.contains { $0.level == .warn && $0.message.contains("refresh failed") })

        // 3. Valid v2 script -> updates metadata + script + triggers single sync mutation
        let resUpdated = await repo.refreshAllSubscriptions { _ in
            (200, scriptV2)
        }
        XCTAssertEqual(resUpdated.updatedCount, 1)
        XCTAssertEqual(resUpdated.upToDateCount, 0)
        XCTAssertTrue(resUpdated.failed.isEmpty)
        XCTAssertEqual(mutations.get(), 1)
        XCTAssertTrue(logRepo.snapshot().entries.contains { $0.message.contains("Updated custom source subscription") })
        let updatedItem = try XCTUnwrap(repo.snapshot().apis.first(where: { $0.id == subInfo.id }))
        XCTAssertEqual(updatedItem.version, "1.1.0")
        XCTAssertEqual(updatedItem.sourceUrl, subUrl)
        XCTAssertEqual(try storage.getItem("\(UserApiRepository.keyUserApiList)\(subInfo.id)"), scriptV2)

        // 4. Sync export includes sourceUrl; applying remote payload without sourceUrl preserves local sourceUrl
        let exported = repo.exportSyncPayloadObject()
        let exportedApis = try XCTUnwrap(exported["apis"] as? [[String: Any]])
        let exportedSub = try XCTUnwrap(exportedApis.first(where: { ($0["id"] as? String) == subInfo.id }))
        XCTAssertEqual(exportedSub["sourceUrl"] as? String, subUrl)

        let strippedApis = exportedApis.map { item -> [String: Any] in
            var copy = item
            copy.removeValue(forKey: "sourceUrl")
            return copy
        }
        repo.applySyncedApisObject(["apis": strippedApis, "activeApiId": subInfo.id])
        let preserved = try XCTUnwrap(repo.snapshot().apis.first(where: { $0.id == subInfo.id }))
        XCTAssertEqual(preserved.sourceUrl, subUrl)
    }
}
