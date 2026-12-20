import Foundation
import Security

/// Pure-Swift port of Android `WyCrypto.kt` (`weapi`, `eapi`, `linuxapi`).
public enum WyCrypto {
    private static let iv = Data("0102030405060708".utf8)
    private static let presetKey = Data("0CoJUm6Qyw8W8jud".utf8)
    private static let linuxapiKey = Data("rFgB&h#%2?^eDg:Q".utf8)
    private static let eapiKey = Data("e82ckenh8dichen8".utf8)
    private static let base62 = Array("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789")
    private static let publicKeyBase64 =
        "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDgtQn2JZ34ZC28NWYpAUd98iZ37BUrX/aKzmFbt7clFSs6sXqHauqKWqdtLkF2KexO40H1YTX8z2lSgBBOAxLsvaklV8k4cBFK9snQXE9/DDaFt6Rr7iVZMldczhC0JNgTz+SHXT6CBHuX3e9SdB1Ua44oncaTWz7OBGLbCiK45wIDAQAB"

    public static func createSecretKey(size: Int = 16) -> String {
        var bytes = [UInt8](repeating: 0, count: size)
        _ = SecRandomCopyBytes(kSecRandomDefault, size, &bytes)
        return String(bytes.map { base62[Int($0) % base62.count] })
    }

    public static func weapi(_ jsonText: String, secretKey: String = createSecretKey(size: 16)) throws -> [String: String] {
        let firstPass = try SdkCryptoUtils.aesEncrypt(
            data: Data(jsonText.utf8),
            key: presetKey,
            iv: iv,
            ecb: false,
            pkcs7Padding: true
        ).base64EncodedString()

        let params = try SdkCryptoUtils.aesEncrypt(
            data: Data(firstPass.utf8),
            key: Data(secretKey.utf8),
            iv: iv,
            ecb: false,
            pkcs7Padding: true
        ).base64EncodedString()

        let reversedKey = Data(Data(secretKey.utf8).reversed())
        let pubKey = try SdkCryptoUtils.makeRSAPublicKey(fromBase64OrPEM: publicKeyBase64)
        let encrypted = try SdkCryptoUtils.rsaEncrypt(data: reversedKey, publicKey: pubKey, padding: "RSA/ECB/NoPadding")
        return [
            "params": params,
            "encSecKey": SdkCryptoUtils.toHex(encrypted, uppercase: false),
        ]
    }

    public static func linuxapi(_ jsonText: String) throws -> [String: String] {
        let encrypted = try SdkCryptoUtils.aesEncrypt(
            data: Data(jsonText.utf8),
            key: linuxapiKey,
            ecb: true,
            pkcs7Padding: true
        )
        return ["eparams": SdkCryptoUtils.toHex(encrypted, uppercase: true)]
    }

    public static func eapi(url: String, jsonText: String) throws -> [String: String] {
        let message = "nobody\(url)use\(jsonText)md5forencrypt"
        let digest = SdkCryptoUtils.md5Hex(message)
        let data = "\(url)-36cd479b6b5-\(jsonText)-36cd479b6b5-\(digest)"
        let encrypted = try SdkCryptoUtils.aesEncrypt(
            data: Data(data.utf8),
            key: eapiKey,
            ecb: true,
            pkcs7Padding: true
        )
        return ["params": SdkCryptoUtils.toHex(encrypted, uppercase: true)]
    }

    public static func eapiDecrypt(_ hexCipher: String) throws -> String {
        guard let bytes = SdkCryptoUtils.dataFromHex(hexCipher) else {
            throw CryptoBridgeError.invalidBase64
        }
        let plain = try SdkCryptoUtils.aesDecrypt(data: bytes, key: eapiKey, ecb: true, pkcs7Padding: true)
        return String(decoding: plain, as: UTF8.self)
    }
}

/// Pure-Swift port of Android `TxCrypto.kt` (`zzcSign`).
public enum TxCrypto {
    private static let part1Indexes = [23, 14, 6, 36, 16, 40, 7, 19]
    private static let part2Indexes = [16, 1, 32, 12, 19, 27, 8, 5]
    private static let scrambleValues: [UInt8] = [
        89, 39, 179, 150, 218, 82, 58, 252, 177, 52,
        186, 123, 120, 64, 242, 133, 143, 161, 121, 179,
    ]

    public static func zzcSign(_ text: String) -> String {
        let hashHex = SdkCryptoUtils.sha1Hex(text)
        let chars = Array(hashHex)
        let part1 = String(part1Indexes.compactMap { $0 < chars.count ? chars[$0] : nil })
        let part2 = String(part2Indexes.compactMap { $0 < chars.count ? chars[$0] : nil })
        guard let hashBytes = SdkCryptoUtils.dataFromHex(hashHex) else { return "" }
        let part3 = Data((0..<scrambleValues.count).map { i in
            scrambleValues[i] ^ hashBytes[i]
        })
        let b64Part = part3.base64EncodedString()
            .replacingOccurrences(of: "\\", with: "")
            .replacingOccurrences(of: "/", with: "")
            .replacingOccurrences(of: "+", with: "")
            .replacingOccurrences(of: "=", with: "")
        return "zzc\(part1)\(b64Part)\(part2)".lowercased()
    }
}
