import Foundation

// MARK: - Kuwo (`kw`) Crypto & Lyric Tools

public enum KwCrypto {
    private static let yeelionKey = [UInt8]("yeelion".utf8)

    public static func objStr2JSON(_ raw: String) throws -> [String: Any] {
        var out = ""
        out.reserveCapacity(raw.count + 16)
        var inDouble = false
        var inSingle = false
        let chars = Array(raw)
        var i = 0
        while i < chars.count {
            let c = chars[i]
            if inDouble {
                out.append(c)
                if c == "\\" && i + 1 < chars.count {
                    i += 1
                    out.append(chars[i])
                } else if c == "\"" {
                    inDouble = false
                }
            } else if inSingle {
                switch c {
                case "\\":
                    if i + 1 < chars.count {
                        let next = chars[i + 1]
                        if next == "'" {
                            out.append("'")
                        } else {
                            out.append("\\")
                            out.append(next)
                        }
                        i += 1
                    } else {
                        out.append("\\")
                    }
                case "\"":
                    out.append("\\\"")
                case "'":
                    var k = i + 1
                    while k < chars.count && chars[k].isWhitespace { k += 1 }
                    let nextNonWs: Character = k < chars.count ? chars[k] : "\0"
                    if nextNonWs == "," || nextNonWs == ":" || nextNonWs == "}" || nextNonWs == "]" || nextNonWs == "\0" {
                        out.append("\"")
                        inSingle = false
                    } else {
                        out.append("'")
                    }
                default:
                    out.append(c)
                }
            } else {
                switch c {
                case "\"":
                    inDouble = true
                    out.append("\"")
                case "'":
                    inSingle = true
                    out.append("\"")
                default:
                    out.append(c)
                }
            }
            i += 1
        }
        guard let data = out.data(using: .utf8),
              let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw MusicSdkError.requestFailed("Invalid kw pseudo-JSON")
        }
        return obj
    }

    public static func decodeLyricBytes(_ rawData: Data, isGetLyricx: Bool) -> String {
        guard rawData.count >= 10 else { return "" }
        let header = String(decoding: rawData.prefix(10), as: UTF8.self)
        guard header.lowercased() == "tp=content" else { return "" }
        let bytes = [UInt8](rawData)
        var sepIdx = -1
        if bytes.count >= 4 {
            for i in 0...(bytes.count - 4) {
                if bytes[i] == 0x0D && bytes[i + 1] == 0x0A && bytes[i + 2] == 0x0D && bytes[i + 3] == 0x0A {
                    sepIdx = i
                    break
                }
            }
        }
        guard sepIdx >= 0, sepIdx + 4 < bytes.count else { return "" }
        let compressed = Data(bytes[(sepIdx + 4)...])
        guard let inflated = try? SdkCryptoUtils.zlibInflate(compressed) else { return "" }
        let text = String(decoding: inflated, as: UTF8.self)
        if !isGetLyricx { return text }

        guard let bufData = SdkCryptoUtils.decodeBase64Tolerant(text.trimmingCharacters(in: .whitespacesAndNewlines)) else {
            return ""
        }
        let buf = [UInt8](bufData)
        var output = [UInt8](repeating: 0, count: buf.count)
        var i = 0
        while i < buf.count {
            var j = 0
            while j < yeelionKey.count && i < buf.count {
                output[i] = buf[i] ^ yeelionKey[j]
                i += 1
                j += 1
            }
        }
        return String(decoding: output, as: UTF8.self)
    }
}

public enum KwWbdCrypto {
    private static let aesKey = Data(base64Encoded: "cFcnPcf6Kb85RC1y3V6M5A==")!
    private static let appId = "y67sprxhhpws"

    public static func createSign(data: String, time: Int64) -> String {
        SdkCryptoUtils.md5Hex("\(appId)\(data)\(time)").uppercased()
    }

    public static func buildParam(jsonData: String, time: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) throws -> String {
        let encrypted = try SdkCryptoUtils.aesEncrypt(
            data: Data(jsonData.utf8),
            key: aesKey,
            ecb: true,
            pkcs7Padding: true
        )
        let encoded = encrypted.base64EncodedString()
        let sign = createSign(data: encoded, time: time)
        return "data=\(SdkCryptoUtils.urlEncode(encoded))&time=\(time)&appId=\(appId)&sign=\(sign)"
    }

    public static func decodeData(_ base64Result: String) throws -> [String: Any] {
        let preserved = base64Result.replacingOccurrences(of: "+", with: "%2B")
        let unescaped = preserved.removingPercentEncoding ?? base64Result
        guard let cipherBytes = SdkCryptoUtils.decodeBase64Tolerant(unescaped.trimmingCharacters(in: .whitespacesAndNewlines)) else {
            throw CryptoBridgeError.invalidBase64
        }
        let plain = try SdkCryptoUtils.aesDecrypt(data: cipherBytes, key: aesKey, ecb: true, pkcs7Padding: true)
        guard let obj = try JSONSerialization.jsonObject(with: plain) as? [String: Any] else {
            throw MusicSdkError.requestFailed("Invalid kw wbd payload")
        }
        return obj
    }
}

public enum KwLrcTools {
    private static let wordLineRegex = try! NSRegularExpression(pattern: #"^(\[\d{1,2}:.*\d{1,4}])\s*(\S+(?:\s+\S+)*)?\s*$"#)
    static let tagLineRegex = try! NSRegularExpression(pattern: #"\[(ver|ti|ar|al|offset|by|kuwo):\s*(\S+(?:\s+\S+)*)\s*]"#)
    static let wordTimeAllRegex = try! NSRegularExpression(pattern: #"<(-?\d+),(-?\d+)(?:,-?\d+)?>"#)

    private struct WordInfo {
        var startTime: Int
        var endTime: Int
        var timeStr: String
        var newTimeStr: String?
    }

    public static func parse(_ lrc: String) throws -> String {
        let normalized = lrc.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n")
        let rawLines = normalized.components(separatedBy: "\n")
        var offset = 1
        var offset2 = 1
        var isOk = true
        var lines: [String] = []
        var tags: [String] = []

        func getWordInfo(_ s1: Int, _ s2: Int, _ prevWord: inout WordInfo?) -> WordInfo {
            let start = abs((s1 + s2) / (offset * 2))
            let end = abs((s1 - s2) / (offset2 * 2)) + start
            if var prev = prevWord, start < prev.endTime {
                prev.endTime = start
                if prev.startTime > prev.endTime { prev.startTime = prev.endTime }
                prev.newTimeStr = "<\(prev.startTime),\(prev.endTime - prev.startTime)>"
                prevWord = prev
            }
            return WordInfo(startTime: start, endTime: end, timeStr: "<\(start),\(end - start)>", newTimeStr: nil)
        }

        for line in rawLines {
            if !isOk { throw MusicSdkError.requestFailed("Invalid kuwo lyric offset") }
            if line.count < 6 { continue }
            if let wm = wordLineRegex.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)),
               let timeR = Range(wm.range(at: 1), in: line) {
                let time = String(line[timeR])
                var words = wm.range(at: 2).location != NSNotFound ? String(line[Range(wm.range(at: 2), in: line)!]) : ""
                let matches = wordTimeAllRegex.matches(in: words, range: NSRange(words.startIndex..., in: words))
                if matches.isEmpty { continue }
                var prevInfo: WordInfo?
                for m in matches {
                    guard let fullR = Range(m.range, in: words),
                          let aR = Range(m.range(at: 1), in: words),
                          let bR = Range(m.range(at: 2), in: words),
                          let a = Int(words[aR]),
                          let b = Int(words[bR]) else { continue }
                    let token = String(words[fullR])
                    let info = getWordInfo(a, b, &prevInfo)
                    if let r = words.range(of: token) {
                        words.replaceSubrange(r, with: info.timeStr)
                    }
                    if let prev = prevInfo, let updated = prev.newTimeStr, let pr = words.range(of: prev.timeStr) {
                        words.replaceSubrange(pr, with: updated)
                    }
                    prevInfo = info
                }
                lines.append(time + words)
                continue
            }
            guard let tm = tagLineRegex.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)),
                  let kR = Range(tm.range(at: 1), in: line),
                  let vR = Range(tm.range(at: 2), in: line) else { continue }
            if line[kR] == "kuwo" {
                var content = String(line[vR])
                if let br = content.range(of: "][") {
                    content = String(content[..<br.lowerBound])
                }
                guard let octalVal = Int(content, radix: 8) else {
                    isOk = false
                    continue
                }
                offset = octalVal / 10
                offset2 = octalVal % 10
                if offset == 0 || offset2 == 0 { isOk = false }
            } else {
                tags.append(line)
            }
        }
        guard !lines.isEmpty else { return "" }
        let body = lines.joined(separator: "\n")
        return tags.isEmpty ? body : "\(tags.joined(separator: "\n"))\n\(body)"
    }
}

// MARK: - Kugou (`kg`) Crypto

public enum KgCrypto {
    private static let krcEncKey: [UInt8] = [
        0x40, 0x47, 0x61, 0x77, 0x5E, 0x32, 0x74, 0x47,
        0x51, 0x36, 0x31, 0x2D, 0xCE, 0xD2, 0x6E, 0x69,
    ]
    private static let headExp = try! NSRegularExpression(pattern: #"^.*\[id:\$\w+]\n"#)
    private static let langExp = try! NSRegularExpression(pattern: #"\[language:([\w=\\/+]+)]\n?"#)
    private static let lineMsExp = try! NSRegularExpression(pattern: #"\[((\d+),\d+)]"#)
    private static let wordTime3Rxp = try! NSRegularExpression(pattern: #"<(\d+,\d+),\d+>"#)
    private static let wordTime2Rxp = try! NSRegularExpression(pattern: #"<\d+,\d+>"#)

    public static func decodeKrcLyric(_ base64Str: String) -> String {
        let trimmed = base64Str.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let raw = SdkCryptoUtils.decodeBase64Tolerant(trimmed), raw.count > 4 else {
            return ""
        }
        let bytes = [UInt8](raw)
        var payload = [UInt8](repeating: 0, count: bytes.count - 4)
        for i in payload.indices {
            payload[i] = bytes[i + 4] ^ krcEncKey[i % 16]
        }
        guard let inflated = try? SdkCryptoUtils.zlibInflate(Data(payload)) else { return "" }
        return String(decoding: inflated, as: UTF8.self)
    }

    public static func parseKrcLyric(_ rawKrc: String) -> LyricInfo {
        var str = rawKrc.replacingOccurrences(of: "\r", with: "")
        str = headExp.stringByReplacingMatches(in: str, range: NSRange(str.startIndex..., in: str), withTemplate: "")
        var rLines: [String]?
        var tLines: [String]?

        if let langMatch = langExp.firstMatch(in: str, range: NSRange(str.startIndex..., in: str)),
           let fullR = Range(langMatch.range, in: str),
           let b64R = Range(langMatch.range(at: 1), in: str) {
            let b64 = String(str[b64R])
            str.removeSubrange(fullR)
            if let decoded = SdkCryptoUtils.decodeBase64Tolerant(b64),
               let obj = try? JSONSerialization.jsonObject(with: decoded) as? [String: Any],
               let content = obj["content"] as? [[String: Any]] {
                for item in content {
                    guard let lc = item["lyricContent"] as? [[Any]] else { continue }
                    let extracted = lc.map { segs in segs.map { String(describing: $0) }.joined() }
                    switch (item["type"] as? NSNumber)?.intValue {
                    case 0: rLines = extracted
                    case 1: tLines = extracted
                    default: break
                    }
                }
            }
        }

        var lineIdx = 0
        let formattedLines = str.components(separatedBy: "\n").map { line -> String in
            guard let m = lineMsExp.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)),
                  let innerR = Range(m.range(at: 1), in: line),
                  let msR = Range(m.range(at: 2), in: line) else {
                return line
            }
            let msTotal = Int64(line[msR]) ?? 0
            let secTotal = msTotal / 1000
            let timeTag = String(format: "%02lld:%02lld.%03lld", secTotal / 60, secTotal % 60, msTotal % 1000)
            if rLines != nil, lineIdx < rLines!.count {
                rLines![lineIdx] = "[\(timeTag)]\(rLines![lineIdx])"
            }
            if tLines != nil, lineIdx < tLines!.count {
                tLines![lineIdx] = "[\(timeTag)]\(tLines![lineIdx])"
            }
            lineIdx += 1
            var replaced = line
            replaced.replaceSubrange(innerR, with: timeTag)
            return replaced
        }

        let joined = formattedLines.joined(separator: "\n")
        var lxlyric = wordTime3Rxp.stringByReplacingMatches(
            in: joined,
            range: NSRange(joined.startIndex..., in: joined),
            withTemplate: "<$1>"
        )
        lxlyric = SdkCryptoUtils.decodeHtmlEntities(lxlyric)
        let lyric = wordTime2Rxp.stringByReplacingMatches(
            in: lxlyric,
            range: NSRange(lxlyric.startIndex..., in: lxlyric),
            withTemplate: ""
        )
        let rlyric = SdkCryptoUtils.decodeHtmlEntities(rLines?.joined(separator: "\n") ?? "")
        let tlyric = SdkCryptoUtils.decodeHtmlEntities(tLines?.joined(separator: "\n") ?? "")
        return LyricInfo(lyric: lyric, tlyric: tlyric, rlyric: rlyric, lxlyric: lxlyric)
    }

    public static func signatureParams(_ params: String, platform: String = "android", body: String = "") -> String {
        let keyParam = platform == "web" ? "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt" : "OIlwieks28dk2k092lksi2UIkp"
        let sorted = params.components(separatedBy: "&").sorted().joined()
        return SdkCryptoUtils.md5Hex("\(keyParam)\(sorted)\(body)\(keyParam)")
    }

    public static func infSignCdn(_ params: [String: String]) -> String {
        var merged: [String: String] = ["srcappid": "2919", "clientver": "20000"]
        for (k, v) in params { merged[k] = v }
        let sortedJoin = merged.keys.sorted().map { "\($0)=\(merged[$0]!)" }.joined()
        let key = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt"
        return SdkCryptoUtils.md5Hex("\(key)\(sortedJoin)\(key)")
    }
}

// MARK: - Migu (`mg`) Crypto

public enum MgCrypto {
    private static let deviceId = "963B7AA0D21511ED807EE5846EC87D20"
    private static let signatureMd5 = "6cdc72a439cef99a3418d2a78aa28c73"
    private static let delta: Int64 = 2_654_435_769
    private static let minLength = 32
    private static let keyArr: [Int64] = [
        27_303_562_373_562_475,
        18_014_862_372_307_051,
        22_799_692_160_172_081,
        34_058_940_340_699_235,
        30_962_724_186_095_721,
        27_303_523_720_101_991,
        27_303_523_720_101_998,
        31_244_139_033_526_382,
        28_992_395_054_481_524,
    ]
    private static let lineTimeRxp = try! NSRegularExpression(pattern: #"^\s*\[(\d+),\d+]"#)
    private static let wordTimeRxp = try! NSRegularExpression(pattern: #"\(\d+,\d+\)"#)
    private static let wordTimeAllRxp = try! NSRegularExpression(pattern: #"\((\d+),(\d+)\)"#)

    public static func createSearchSignature(timestamp: String, queryText: String) -> (sign: String, deviceId: String) {
        let sign = SdkCryptoUtils.md5Hex("\(queryText)\(signatureMd5)yyapp2d16148780a1dcc7408e06336b98cfd50\(deviceId)\(timestamp)")
        return (sign, deviceId)
    }

    /// Exact 1:1 port of Android `MgCrypto.decryptMrc` (64-bit signed arithmetic XXTEA).
    public static func decryptMrc(_ hexData: String?) -> String {
        guard let hexData, hexData.count >= minLength else { return hexData ?? "" }
        let len = hexData.count / 16
        guard len >= 1 else { return hexData }

        var data = [Int64](repeating: 0, count: len)
        let chars = Array(hexData)
        for i in 0..<len {
            let sub = String(chars[(i * 16)..<(i * 16 + 16)])
            guard let u = UInt64(sub, radix: 16) else { return hexData }
            data[i] = Int64(bitPattern: u)
        }

        var j2 = data[0]
        var j3 = (6 &+ (52 / Int64(len))) &* delta
        while j3 != 0 {
            let j4 = j3
            let j5 = Int(3 & (j4 >> 2))
            var j6 = len - 1
            while j6 > 0 {
                let j7 = data[j6 - 1]
                let partA = (j2 ^ j4) &+ (j7 ^ keyArr[(3 & j6) ^ j5])
                let partB = ((j7 >> 5) ^ (j2 << 2)) &+ ((j2 >> 3) ^ (j7 << 4))
                j2 = data[j6] &- (partA ^ partB)
                data[j6] = j2
                j6 -= 1
            }
            let j8 = data[len - 1]
            let partA0 = (keyArr[j5] ^ j8) &+ (j2 ^ j4)
            let partB0 = ((j8 >> 5) ^ (j2 << 2)) &+ ((j2 >> 3) ^ (j8 << 4))
            j2 = data[0] &- (partA0 ^ partB0)
            data[0] = j2
            j3 = j4 &- delta
        }

        var bytes = [UInt8](repeating: 0, count: len * 8)
        for idx in data.indices {
            var v = UInt64(bitPattern: data[idx])
            for b in 0..<8 {
                bytes[idx * 8 + b] = UInt8(v & 0xFF)
                v >>= 8
            }
        }
        return String(bytes: bytes, encoding: .utf16LittleEndian) ?? ""
    }

    public static func parseMrcLyric(_ raw: String) -> (lyric: String, lxlyric: String) {
        let clean = raw.replacingOccurrences(of: "\r", with: "")
        var lrcLines: [String] = []
        var lxLines: [String] = []
        for line in clean.components(separatedBy: "\n") {
            if line.count < 6 { continue }
            guard let m = lineTimeRxp.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)),
                  let startR = Range(m.range(at: 1), in: line),
                  let fullR = Range(m.range, in: line),
                  let startTime = Int64(line[startR]) else { continue }
            let secTotal = startTime / 1000
            let timeTag = String(format: "[%02lld:%02lld.%03lld]", secTotal / 60, secTotal % 60, startTime % 1000)
            let words = String(line[fullR.upperBound...])
            let plain = wordTimeRxp.stringByReplacingMatches(in: words, range: NSRange(words.startIndex..., in: words), withTemplate: "")
            lrcLines.append(timeTag + plain)

            let matches = wordTimeAllRxp.matches(in: words, range: NSRange(words.startIndex..., in: words))
            if matches.isEmpty { continue }
            var parts: [String] = []
            var cursor = words.startIndex
            for wt in matches {
                guard let wr = Range(wt.range, in: words) else { continue }
                parts.append(String(words[cursor..<wr.lowerBound]))
                cursor = wr.upperBound
            }
            var sb = timeTag
            for (i, wt) in matches.enumerated() {
                guard let wStartR = Range(wt.range(at: 1), in: words),
                      let wDurR = Range(wt.range(at: 2), in: words) else { continue }
                let offset = (Int64(words[wStartR]) ?? startTime) - startTime
                let dur = Int64(words[wDurR]) ?? 0
                let word = i < parts.count ? parts[i] : ""
                sb += "<\(offset),\(dur)>\(word)"
            }
            lxLines.append(sb)
        }
        return (lrcLines.joined(separator: "\n"), lxLines.joined(separator: "\n"))
    }
}
