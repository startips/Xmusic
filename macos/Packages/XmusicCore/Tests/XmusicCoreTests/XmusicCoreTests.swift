import Foundation
import XCTest
@testable import XmusicCore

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

    // MARK: - Crypto & Golden Vectors

    func testAesAndPreloadBridgeMatchAndroidJCE() throws {
        let f = try loadFixtures()
        let plainB64 = SdkCryptoUtils.str2b64(f.aes.plainUTF8)
        let keyB64 = SdkCryptoUtils.str2b64(f.aes.keyUTF8)
        let ivB64 = SdkCryptoUtils.str2b64(f.aes.ivUTF8)

        // preload maps `aes-128-ecb` to mode `"AES"` -> AES/ECB/PKCS5Padding (NOT NoPadding)
        let ecbOut = try SdkCryptoUtils.userApiAesEncrypt(
            dataBase64: plainB64,
            keyBase64: keyB64,
            ivBase64: "",
            mode: "AES"
        )
        XCTAssertEqual(ecbOut, f.aes.ecbPkcs7Base64)

        let cbcEmptyIvOut = try SdkCryptoUtils.userApiAesEncrypt(
            dataBase64: plainB64,
            keyBase64: keyB64,
            ivBase64: "",
            mode: "AES/CBC/PKCS7Padding"
        )
        XCTAssertEqual(cbcEmptyIvOut, f.aes.cbcEmptyIvBase64)

        let cbcIvOut = try SdkCryptoUtils.userApiAesEncrypt(
            dataBase64: plainB64,
            keyBase64: keyB64,
            ivBase64: ivB64,
            mode: "AES/CBC/PKCS7Padding"
        )
        XCTAssertEqual(cbcIvOut, f.aes.cbcExplicitIvBase64)
    }

    func testRsaNoPaddingMatchesAndroidJCE() throws {
        let f = try loadFixtures()
        let out = try SdkCryptoUtils.userApiRsaEncrypt(
            dataBase64: SdkCryptoUtils.str2b64(f.rsaNoPadding.plainReversedSecret),
            publicKeyBase64: f.rsaNoPadding.publicKeyBase64,
            padding: "RSA/ECB/NoPadding"
        )
        XCTAssertEqual(out, f.rsaNoPadding.expectedCipherBase64)
    }

    func testUserApiStr2MD5MatchesAndroidURLDecoderBehavior() throws {
        let f = try loadFixtures()
        XCTAssertEqual(SdkCryptoUtils.userApiStr2MD5(f.md5.encodedHelloCN), f.md5.expectedHelloCN)
        XCTAssertEqual(SdkCryptoUtils.userApiStr2MD5(f.md5.barePlusInput), f.md5.expectedBarePlus)
    }

    func testWyCryptoAndTxCryptoAndQrcMatchGoldenVectors() throws {
        let f = try loadFixtures()

        let weapi = try WyCrypto.weapi(f.wyCrypto.weapiJson, secretKey: f.wyCrypto.weapiSecretKey)
        XCTAssertEqual(weapi["params"], f.wyCrypto.weapiParams)
        XCTAssertEqual(weapi["encSecKey"], f.wyCrypto.weapiEncSecKey)

        let eapi = try WyCrypto.eapi(url: f.wyCrypto.eapiUrl, jsonText: f.wyCrypto.eapiJson)
        XCTAssertEqual(eapi["params"], f.wyCrypto.eapiParams)
        let decryptedEapi = try WyCrypto.eapiDecrypt(XCTUnwrap(eapi["params"]))
        let parts = decryptedEapi.components(separatedBy: "-36cd479b6b5-")
        XCTAssertEqual(parts.count, 3)
        XCTAssertEqual(parts[0], f.wyCrypto.eapiUrl)
        XCTAssertEqual(parts[1], f.wyCrypto.eapiJson)

        let linux = try WyCrypto.linuxapi(f.wyCrypto.linuxapiJson)
        XCTAssertEqual(linux["eparams"], f.wyCrypto.linuxapiEparams)

        for vec in f.txZzcSign {
            XCTAssertEqual(TxCrypto.zzcSign(vec.input), vec.expected)
        }

        XCTAssertEqual(QrcDecoder.decrypt(f.txQrc.encryptedHex), f.txQrc.expectedXml)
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
        XCTAssertTrue(ScriptURLValidator.isAllowed(try XCTUnwrap(URL(string: "https://m-api.ceseet.me/script"))))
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

    // MARK: - M1: JavaScriptCore Sandbox & wy/tx Parsers

    func testJavaScriptCoreRunsRealPreloadAndCryptoBridge() throws {
        let f = try loadFixtures()
        let preload = try XCTUnwrap(JavaScriptCoreEngine.loadPreloadScript())
        XCTAssertTrue(preload.contains("globalThis.lx_setup"))

        let mockScript = """
        /**
         * @name Test JSC Source
         * @description Verifies real user-api-preload.js in JavaScriptCore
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
        XCTAssertEqual(meta.name, "Test JSC Source")
        XCTAssertEqual(meta.version, "1.0.0")
        XCTAssertEqual(meta.author, "XmusicTest")

        let engine = JavaScriptCoreEngine()
        let exp = expectation(description: "JSC resolves musicUrl")
        var resolvedURL: String?
        engine.onEvent = { event in
            if case .action(let action, let dataJSON, _) = event {
                if action == "init" {
                    let req = #"{"requestKey":"rk1","data":{"source":"wy","action":"musicUrl","info":{"type":"320k","musicInfo":{"songmid":1868553}}}}"#
                    engine.sendAction("request", dataJSON: req)
                } else if action == "response", let dataJSON,
                          let obj = try? JSONSerialization.jsonObject(with: Data(dataJSON.utf8)) as? [String: Any],
                          let url = ((obj["result"] as? [String: Any])?["data"] as? [String: Any])?["url"] as? String {
                    resolvedURL = url
                    exp.fulfill()
                }
            }
        }
        engine.loadScript(
            info: UserApiScriptInfo(id: "api_1", name: meta.name, description: meta.description, version: meta.version, author: meta.author, homepage: meta.homepage, script: mockScript),
            loadToken: 1
        )
        wait(for: [exp], timeout: 5.0)
        let url = try XCTUnwrap(resolvedURL)
        XCTAssertTrue(url.hasPrefix("https://audio.example.com/wy/1868553?"))
        XCTAssertTrue(url.contains("md5=\(f.md5.expectedHelloCN)"))
        XCTAssertTrue(url.contains("rsaLen=\(f.rsaNoPadding.expectedCipherBase64.count)"))
    }

    func testWyAndTxParsersMatchAndroidFixtures() throws {
        let wySearchRaw = """
        {"code":200,"result":{"songCount":305,"songs":[{"id":327089,"name":"隐形的翅膀","dt":225000,"ar":[{"id":10562,"name":"张韶涵"}],"al":{"id":32333,"name":"潘朵拉","picUrl":"http://p1.music.126.net/test.jpg"},"sq":{"size":25165824},"h":{"size":9000000},"l":{"size":3600000},"privilege":{"id":327089,"maxBrLevel":"lossless","maxbr":999000}}]}}
        """
        let wySearchObj = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(wySearchRaw.utf8)) as? [String: Any])
        let wyRes = WyMusicSdk.parseCloudSearchResponse(wySearchObj, page: 1, limit: 20)
        XCTAssertEqual(wyRes.total, 305)
        XCTAssertEqual(wyRes.allPage, 16)
        XCTAssertEqual(wyRes.list.first?.id, "wy_327089")
        XCTAssertEqual(wyRes.list.first?.img, "https://p1.music.126.net/test.jpg")
        XCTAssertEqual(wyRes.list.first?.qualities.map(\.type), ["128k", "320k", "flac"])

        let wyLyricRaw = """
        {"code":200,"lrc":{"lyric":"[00:01:50]Fallback line"},"tlyric":{"lyric":"[00:01:50]翻译行"},"yrc":{"lyric":"{\\"t\\":0,\\"c\\":[{\\"tx\\":\\"作词 : 测试\\"}]}\\n[1500,2000](1500,500,0)Hel(2000,500,0)lo"},"ytlrc":{"lyric":"[00:01.50]你好"}}
        """
        let wyLyricObj = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(wyLyricRaw.utf8)) as? [String: Any])
        let wyLyric = WyMusicSdk.parseLyricResponse(wyLyricObj)
        XCTAssertTrue(wyLyric.lyric.contains("[00:00.000]作词 : 测试"))
        XCTAssertTrue(wyLyric.lyric.contains("[00:01.500]Hello"))
        XCTAssertTrue(wyLyric.lxlyric.contains("[00:01.500]<0,500>Hel<500,500>lo"))
        XCTAssertTrue(wyLyric.tlyric.contains("[00:01.500]你好"))

        let f = try loadFixtures()
        let txLyric = TxMusicSdk.parseQrcXmlLyric(rawLrc: f.txQrc.expectedXml, rawTlrc: nil, rawRlrc: nil)
        XCTAssertEqual(txLyric.lyric, "[00:00.000]Hello world")
        XCTAssertEqual(txLyric.lxlyric, "[00:00.000]<0,500>Hello<500,500> world")
    }
}
