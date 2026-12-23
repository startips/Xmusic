import CryptoKit
import Foundation
import zlib

public enum CryptoBridgeError: Error, Equatable, Sendable {
    case zlibFailed(Int32)
}

/// Lightweight Darwin utilities for local SQLite key hashing, audio cache keys, and backup/sync gzip.
/// Platform music SDK cryptography and UserApi script cryptography live in `startips/xmusic-sdk`.
public enum SdkCryptoUtils {
    public static func md5Hex(_ input: String) -> String {
        md5Hex(Data(input.utf8))
    }

    public static func md5Hex(_ data: Data) -> String {
        let digest = Insecure.MD5.hash(data: data)
        return digest.map { String(format: "%02x", $0) }.joined()
    }

    public static func gzipUTF8(_ text: String) throws -> Data {
        let input = Data(text.utf8)
        var stream = z_stream()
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
