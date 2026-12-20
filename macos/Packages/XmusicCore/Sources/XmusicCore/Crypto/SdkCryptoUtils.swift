import CommonCrypto
import CryptoKit
import Foundation
import Security
import zlib

public enum CryptoBridgeError: Error, Equatable, Sendable {
    case invalidBase64
    case invalidKey
    case invalidBlockSize
    case commonCryptoFailed(CCCryptorStatus)
    case rsaFailed(String)
    case zlibFailed(Int32)
}

/// Pure-Darwin crypto & encoding utilities matching Android `SdkCryptoUtils`,
/// `AES.kt`, `RSA.kt`, and `QuickJsEngine.kt`'s `__lx_native_call__utils_*` bridge.
public enum SdkCryptoUtils {
    public static func md5Hex(_ input: String) -> String {
        md5Hex(Data(input.utf8))
    }

    public static func md5Hex(_ data: Data) -> String {
        let digest = Insecure.MD5.hash(data: data)
        return digest.map { String(format: "%02x", $0) }.joined()
    }

    public static func sha1Hex(_ input: String) -> String {
        let digest = Insecure.SHA1.hash(data: Data(input.utf8))
        return digest.map { String(format: "%02x", $0) }.joined()
    }

    /// Java `URLEncoder.encode(value, "UTF-8").replace("+", "%20")` equivalent.
    public static func urlEncode(_ value: String) -> String {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._*")
        return value.addingPercentEncoding(withAllowedCharacters: allowed) ?? value
    }

    public static func decodeHtmlEntities(_ raw: String) -> String {
        guard !raw.isEmpty, raw.contains("&") else { return raw }
        var s = raw
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#039;", with: "'")
            .replacingOccurrences(of: "&apos;", with: "'")
            .replacingOccurrences(of: "&nbsp;", with: " ")
        s = replaceNumericEntities(s, pattern: #"&#[xX]([0-9a-fA-F]+);"#, radix: 16)
        s = replaceNumericEntities(s, pattern: #"&#(\d+);"#, radix: 10)
        return s
    }

    private static func replaceNumericEntities(_ input: String, pattern: String, radix: Int) -> String {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return input }
        let ns = input as NSString
        let matches = regex.matches(in: input, range: NSRange(location: 0, length: ns.length))
        guard !matches.isEmpty else { return input }
        var result = input
        for match in matches.reversed() {
            guard let fullRange = Range(match.range, in: result),
                  let codeRange = Range(match.range(at: 1), in: result),
                  let code = UInt32(result[codeRange], radix: radix),
                  let scalar = Unicode.Scalar(code) else {
                continue
            }
            result.replaceSubrange(fullRange, with: String(scalar))
        }
        return result
    }

    public static func toHex(_ data: Data, uppercase: Bool = false) -> String {
        let fmt = uppercase ? "%02X" : "%02x"
        return data.map { String(format: fmt, $0) }.joined()
    }

    public static func dataFromHex(_ hex: String) -> Data? {
        let clean = hex.trimmingCharacters(in: .whitespacesAndNewlines)
        let len = clean.count & ~1
        guard len >= 0 else { return nil }
        var out = Data(capacity: len / 2)
        let chars = Array(clean.utf8)
        var i = 0
        while i < len {
            guard let hi = hexNibble(chars[i]), let lo = hexNibble(chars[i + 1]) else {
                return nil
            }
            out.append((hi << 4) | lo)
            i += 2
        }
        return out
    }

    private static func hexNibble(_ byte: UInt8) -> UInt8? {
        switch byte {
        case 0x30...0x39: return byte - 0x30
        case 0x41...0x46: return byte - 0x41 + 10
        case 0x61...0x66: return byte - 0x61 + 10
        default: return nil
        }
    }

    /// Java `Base64.getMimeDecoder()`-compatible decoding (ignores whitespace/line breaks).
    public static func decodeBase64Tolerant(_ input: String) -> Data? {
        Data(base64Encoded: input, options: [.ignoreUnknownCharacters])
    }

    public static func str2b64(_ input: String) -> String {
        Data(input.utf8).base64EncodedString()
    }

    public static func hex2b64(_ hex: String) -> String {
        guard !hex.isEmpty, let bytes = dataFromHex(hex) else { return "" }
        return bytes.base64EncodedString()
    }

    public static func b642bufJSON(_ base64: String) -> String {
        guard let bytes = decodeBase64Tolerant(base64) else { return "" }
        return "[" + bytes.map { String($0) }.joined(separator: ",") + "]"
    }

    /// Matches Android `QuickJsEngine.kt`: runs `URLDecoder.decode` (`+` -> space) before MD5.
    public static func userApiStr2MD5(_ urlEncoded: String) -> String {
        let plusAsSpace = urlEncoded.replacingOccurrences(of: "+", with: " ")
        let decoded = plusAsSpace.removingPercentEncoding ?? plusAsSpace
        return md5Hex(decoded)
    }

    public static func aesEncrypt(
        data: Data,
        key: Data,
        iv: Data? = nil,
        ecb: Bool,
        pkcs7Padding: Bool = true
    ) throws -> Data {
        guard [kCCKeySizeAES128, kCCKeySizeAES192, kCCKeySizeAES256].contains(key.count) else {
            throw CryptoBridgeError.invalidKey
        }
        if !pkcs7Padding && data.count % kCCBlockSizeAES128 != 0 {
            throw CryptoBridgeError.invalidBlockSize
        }

        var options: CCOptions = 0
        if pkcs7Padding { options |= CCOptions(kCCOptionPKCS7Padding) }
        if ecb { options |= CCOptions(kCCOptionECBMode) }

        var ivBytes = [UInt8](repeating: 0, count: kCCBlockSizeAES128)
        if !ecb, let iv, !iv.isEmpty {
            let copyCount = min(iv.count, kCCBlockSizeAES128)
            iv.copyBytes(to: &ivBytes, count: copyCount)
        }

        let outCapacity = data.count + kCCBlockSizeAES128
        var outBytes = [UInt8](repeating: 0, count: outCapacity)
        var outMoved = 0

        let status = key.withUnsafeBytes { keyBuf in
            data.withUnsafeBytes { dataBuf in
                CCCrypt(
                    CCOperation(kCCEncrypt),
                    CCAlgorithm(kCCAlgorithmAES),
                    options,
                    keyBuf.baseAddress,
                    key.count,
                    ecb ? nil : ivBytes,
                    dataBuf.baseAddress,
                    data.count,
                    &outBytes,
                    outCapacity,
                    &outMoved
                )
            }
        }
        guard status == kCCSuccess else {
            throw CryptoBridgeError.commonCryptoFailed(status)
        }
        return Data(outBytes.prefix(outMoved))
    }

    public static func aesDecrypt(
        data: Data,
        key: Data,
        iv: Data? = nil,
        ecb: Bool,
        pkcs7Padding: Bool = true
    ) throws -> Data {
        guard [kCCKeySizeAES128, kCCKeySizeAES192, kCCKeySizeAES256].contains(key.count) else {
            throw CryptoBridgeError.invalidKey
        }
        var options: CCOptions = 0
        if pkcs7Padding { options |= CCOptions(kCCOptionPKCS7Padding) }
        if ecb { options |= CCOptions(kCCOptionECBMode) }

        var ivBytes = [UInt8](repeating: 0, count: kCCBlockSizeAES128)
        if !ecb, let iv, !iv.isEmpty {
            let copyCount = min(iv.count, kCCBlockSizeAES128)
            iv.copyBytes(to: &ivBytes, count: copyCount)
        }

        let outCapacity = data.count + kCCBlockSizeAES128
        var outBytes = [UInt8](repeating: 0, count: outCapacity)
        var outMoved = 0

        let status = key.withUnsafeBytes { keyBuf in
            data.withUnsafeBytes { dataBuf in
                CCCrypt(
                    CCOperation(kCCDecrypt),
                    CCAlgorithm(kCCAlgorithmAES),
                    options,
                    keyBuf.baseAddress,
                    key.count,
                    ecb ? nil : ivBytes,
                    dataBuf.baseAddress,
                    data.count,
                    &outBytes,
                    outCapacity,
                    &outMoved
                )
            }
        }
        guard status == kCCSuccess else {
            throw CryptoBridgeError.commonCryptoFailed(status)
        }
        return Data(outBytes.prefix(outMoved))
    }

    /// Matches Android `AES.encrypt(dataB64, keyB64, ivB64, mode)` used by `user-api-preload.js`.
    /// IMPORTANT: `user-api-preload.js` passes mode `"AES"` for `aes-128-ecb`, which in Java JCE
    /// executes **`AES/ECB/PKCS5Padding` (PKCS7)**, NOT NoPadding!
    public static func userApiAesEncrypt(
        dataBase64: String,
        keyBase64: String,
        ivBase64: String,
        mode: String
    ) throws -> String {
        guard let plain = decodeBase64Tolerant(dataBase64),
              let key = decodeBase64Tolerant(keyBase64) else {
            throw CryptoBridgeError.invalidBase64
        }
        let upper = mode.uppercased()
        let isCBC = upper.contains("/CBC/")
        let isECB = !isCBC // "AES" and "AES/ECB/..." default to ECB
        let pkcs7 = !upper.contains("NOPADDING")
        let iv: Data?
        if isCBC {
            iv = ivBase64.isEmpty ? Data(repeating: 0, count: kCCBlockSizeAES128) : (decodeBase64Tolerant(ivBase64) ?? Data())
        } else {
            iv = nil
        }
        let encrypted = try aesEncrypt(data: plain, key: key, iv: iv, ecb: isECB, pkcs7Padding: pkcs7)
        return encrypted.base64EncodedString()
    }

    /// Creates a `SecKey` from either PKCS#1 `RSAPublicKey` DER or X.509 `SubjectPublicKeyInfo` DER (or PEM).
    public static func makeRSAPublicKey(fromBase64OrPEM input: String) throws -> SecKey {
        let cleaned = input
            .replacingOccurrences(of: "-----BEGIN PUBLIC KEY-----", with: "")
            .replacingOccurrences(of: "-----END PUBLIC KEY-----", with: "")
            .replacingOccurrences(of: "-----BEGIN RSA PUBLIC KEY-----", with: "")
            .replacingOccurrences(of: "-----END RSA PUBLIC KEY-----", with: "")
        guard let der = decodeBase64Tolerant(cleaned), !der.isEmpty else {
            throw CryptoBridgeError.invalidKey
        }
        let pkcs1DER = stripX509SPKIHeaderIfPresent(der)
        let attrs: [String: Any] = [
            kSecAttrKeyType as String: kSecAttrKeyTypeRSA,
            kSecAttrKeyClass as String: kSecAttrKeyClassPublic,
        ]
        var error: Unmanaged<CFError>?
        if let key = SecKeyCreateWithData(pkcs1DER as CFData, attrs as CFDictionary, &error) {
            return key
        }
        // Retry with original DER in case platform accepts SPKI directly
        error = nil
        if let key = SecKeyCreateWithData(der as CFData, attrs as CFDictionary, &error) {
            return key
        }
        let msg = error?.takeRetainedValue().localizedDescription ?? "SecKeyCreateWithData failed"
        throw CryptoBridgeError.rsaFailed(msg)
    }

    /// Matches Android `RSA.encryptRSAToString(decryptedB64, publicKey, padding)` with
    /// left zero-padding for `RSA/ECB/NoPadding` (`SecKeyAlgorithm.rsaEncryptionRaw`).
    public static func rsaEncrypt(
        data: Data,
        publicKey: SecKey,
        padding: String = "RSA/ECB/NoPadding"
    ) throws -> Data {
        let algorithm: SecKeyAlgorithm
        let payload: Data
        if padding.uppercased().contains("OAEPWITHSHA1") {
            algorithm = .rsaEncryptionOAEPSHA1
            payload = data
        } else if padding.uppercased().contains("PKCS1") {
            algorithm = .rsaEncryptionPKCS1
            payload = data
        } else {
            algorithm = .rsaEncryptionRaw
            let blockSize = SecKeyGetBlockSize(publicKey)
            if data.count > blockSize {
                throw CryptoBridgeError.invalidBlockSize
            } else if data.count < blockSize {
                var padded = Data(repeating: 0, count: blockSize)
                padded.replaceSubrange((blockSize - data.count)..<blockSize, with: data)
                payload = padded
            } else {
                payload = data
            }
        }
        var error: Unmanaged<CFError>?
        guard let encrypted = SecKeyCreateEncryptedData(publicKey, algorithm, payload as CFData, &error) else {
            let msg = error?.takeRetainedValue().localizedDescription ?? "SecKeyCreateEncryptedData failed"
            throw CryptoBridgeError.rsaFailed(msg)
        }
        return encrypted as Data
    }

    public static func userApiRsaEncrypt(
        dataBase64: String,
        publicKeyBase64: String,
        padding: String
    ) throws -> String {
        guard let plain = decodeBase64Tolerant(dataBase64) else {
            throw CryptoBridgeError.invalidBase64
        }
        let key = try makeRSAPublicKey(fromBase64OrPEM: publicKeyBase64)
        let encrypted = try rsaEncrypt(data: plain, publicKey: key, padding: padding)
        return encrypted.base64EncodedString()
    }

    /// Strips ASN.1 X.509 `SubjectPublicKeyInfo` wrapper around RSA PKCS#1 public key bytes.
    static func stripX509SPKIHeaderIfPresent(_ der: Data) -> Data {
        let bytes = [UInt8](der)
        // Expected prefix: SEQUENCE { SEQUENCE { OID 1.2.840.113549.1.1.1, NULL }, BIT STRING (0x00 unused bits) ... }
        let rsaOID: [UInt8] = [0x06, 0x09, 0x2A, 0x86, 0x48, 0x86, 0xF7, 0x0D, 0x01, 0x01, 0x01]
        var idx = 0
        guard idx < bytes.count, bytes[idx] == 0x30 else { return der }
        idx += 1
        guard let (_, seqLenEnd) = readASN1Length(bytes, at: idx) else { return der }
        idx = seqLenEnd

        guard idx < bytes.count, bytes[idx] == 0x30 else { return der }
        idx += 1
        guard let (algLen, algStart) = readASN1Length(bytes, at: idx) else { return der }
        let algEnd = algStart + algLen
        guard algEnd <= bytes.count, algLen >= rsaOID.count,
              Array(bytes[algStart..<(algStart + rsaOID.count)]) == rsaOID else {
            return der
        }
        idx = algEnd

        guard idx < bytes.count, bytes[idx] == 0x03 else { return der }
        idx += 1
        guard let (bitStrLen, bitStrStart) = readASN1Length(bytes, at: idx),
              bitStrLen > 1,
              bitStrStart + bitStrLen <= bytes.count,
              bytes[bitStrStart] == 0x00 else {
            return der
        }
        return Data(bytes[(bitStrStart + 1)..<(bitStrStart + bitStrLen)])
    }

    private static func readASN1Length(_ bytes: [UInt8], at index: Int) -> (length: Int, nextIndex: Int)? {
        guard index < bytes.count else { return nil }
        let first = Int(bytes[index])
        if first & 0x80 == 0 {
            return (first, index + 1)
        }
        let byteCount = first & 0x7F
        guard byteCount > 0, byteCount <= 4, index + 1 + byteCount <= bytes.count else { return nil }
        var len = 0
        for i in 0..<byteCount {
            len = (len << 8) | Int(bytes[index + 1 + i])
        }
        return (len, index + 1 + byteCount)
    }

    public static func zlibInflate(_ data: Data) throws -> Data {
        guard !data.isEmpty else { return Data() }
        var stream = z_stream()
        let initRet = inflateInit_(&stream, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size))
        guard initRet == Z_OK else { throw CryptoBridgeError.zlibFailed(initRet) }
        defer { inflateEnd(&stream) }

        var output = Data(capacity: data.count * 2)
        let chunkSize = 4096
        var buffer = [UInt8](repeating: 0, count: chunkSize)

        let ret: Int32 = data.withUnsafeBytes { rawIn in
            guard let base = rawIn.bindMemory(to: Bytef.self).baseAddress else { return Z_OK }
            stream.next_in = UnsafeMutablePointer<Bytef>(mutating: base)
            stream.avail_in = uInt(data.count)
            while true {
                let status: Int32 = buffer.withUnsafeMutableBufferPointer { rawOut in
                    stream.next_out = rawOut.baseAddress
                    stream.avail_out = uInt(chunkSize)
                    return inflate(&stream, Z_NO_FLUSH)
                }
                let produced = chunkSize - Int(stream.avail_out)
                if produced > 0 {
                    output.append(contentsOf: buffer.prefix(produced))
                }
                if status == Z_STREAM_END {
                    return Z_OK
                }
                if status != Z_OK {
                    return status
                }
                if stream.avail_in == 0 && produced == 0 {
                    return Z_OK
                }
            }
        }
        guard ret == Z_OK else { throw CryptoBridgeError.zlibFailed(ret) }
        return output
    }

    public static func gzipUTF8(_ text: String) throws -> Data {
        let input = Data(text.utf8)
        var stream = z_stream()
        // MAX_WBITS + 16 enables gzip header/trailer (matches Java GZIPOutputStream).
        let initRet = deflateInit2_(
            &stream,
            Z_DEFAULT_COMPRESSION,
            Z_DEFLATED,
            MAX_WBITS + 16,
            8,
            Z_DEFAULT_STRATEGY,
            ZLIB_VERSION,
            Int32(MemoryLayout<z_stream>.size)
        )
        guard initRet == Z_OK else { throw CryptoBridgeError.zlibFailed(initRet) }
        defer { deflateEnd(&stream) }

        var output = Data(capacity: max(64, input.count / 2))
        let chunkSize = 4096
        var buffer = [UInt8](repeating: 0, count: chunkSize)

        let ret: Int32 = input.withUnsafeBytes { rawIn in
            stream.next_in = UnsafeMutablePointer<Bytef>(mutating: rawIn.bindMemory(to: Bytef.self).baseAddress)
            stream.avail_in = uInt(input.count)
            while true {
                let status: Int32 = buffer.withUnsafeMutableBufferPointer { rawOut in
                    stream.next_out = rawOut.baseAddress
                    stream.avail_out = uInt(chunkSize)
                    return deflate(&stream, Z_FINISH)
                }
                let produced = chunkSize - Int(stream.avail_out)
                if produced > 0 {
                    output.append(contentsOf: buffer.prefix(produced))
                }
                if status == Z_STREAM_END {
                    return Z_OK
                }
                if status != Z_OK {
                    return status
                }
            }
        }
        guard ret == Z_OK else { throw CryptoBridgeError.zlibFailed(ret) }
        return output
    }

    public static func gunzip(_ data: Data, maxBytes: Int = 16 * 1024 * 1024) throws -> Data {
        guard !data.isEmpty else { return Data() }
        var stream = z_stream()
        let initRet = inflateInit2_(&stream, MAX_WBITS + 16, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size))
        guard initRet == Z_OK else { throw CryptoBridgeError.zlibFailed(initRet) }
        defer { inflateEnd(&stream) }

        var output = Data()
        let chunkSize = 8192
        var buffer = [UInt8](repeating: 0, count: chunkSize)

        let ret: Int32 = data.withUnsafeBytes { rawIn in
            guard let base = rawIn.bindMemory(to: Bytef.self).baseAddress else { return Z_OK }
            stream.next_in = UnsafeMutablePointer<Bytef>(mutating: base)
            stream.avail_in = uInt(data.count)
            while true {
                let status: Int32 = buffer.withUnsafeMutableBufferPointer { rawOut in
                    stream.next_out = rawOut.baseAddress
                    stream.avail_out = uInt(chunkSize)
                    return inflate(&stream, Z_NO_FLUSH)
                }
                let produced = chunkSize - Int(stream.avail_out)
                if output.count + produced > maxBytes {
                    return Z_MEM_ERROR
                }
                if produced > 0 {
                    output.append(contentsOf: buffer.prefix(produced))
                }
                if status == Z_STREAM_END {
                    return Z_OK
                }
                if status != Z_OK {
                    return status
                }
            }
        }
        guard ret == Z_OK else { throw CryptoBridgeError.zlibFailed(ret) }
        return output
    }
}
