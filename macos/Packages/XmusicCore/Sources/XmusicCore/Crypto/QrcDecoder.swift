import Foundation

/// 1:1 pure-Swift port of Android `QrcDecoder.kt`.
/// Uses QQ Music's non-standard DES S-box (`S2[23]=15`, `S4[53]=10`), so CommonCrypto 3DES cannot replace it.
public enum QrcDecoder {
    private static let desEncrypt = 1
    private static let desDecrypt = 0

    private static let sbox: [[Int]] = [
        [
            14, 4, 13, 1, 2, 15, 11, 8, 3, 10, 6, 12, 5, 9, 0, 7, 0, 15, 7, 4, 14, 2, 13, 1, 10, 6, 12, 11, 9, 5, 3, 8,
            4, 1, 14, 8, 13, 6, 2, 11, 15, 12, 9, 7, 3, 10, 5, 0, 15, 12, 8, 2, 4, 9, 1, 7, 5, 11, 3, 14, 10, 0, 6, 13,
        ],
        [
            15, 1, 8, 14, 6, 11, 3, 4, 9, 7, 2, 13, 12, 0, 5, 10, 3, 13, 4, 7, 15, 2, 8, 15, 12, 0, 1, 10, 6, 9, 11, 5,
            0, 14, 7, 11, 10, 4, 13, 1, 5, 8, 12, 6, 9, 3, 2, 15, 13, 8, 10, 1, 3, 15, 4, 2, 11, 6, 7, 12, 0, 5, 14, 9,
        ],
        [
            10, 0, 9, 14, 6, 3, 15, 5, 1, 13, 12, 7, 11, 4, 2, 8, 13, 7, 0, 9, 3, 4, 6, 10, 2, 8, 5, 14, 12, 11, 15, 1,
            13, 6, 4, 9, 8, 15, 3, 0, 11, 1, 2, 12, 5, 10, 14, 7, 1, 10, 13, 0, 6, 9, 8, 7, 4, 15, 14, 3, 11, 5, 2, 12,
        ],
        [
            7, 13, 14, 3, 0, 6, 9, 10, 1, 2, 8, 5, 11, 12, 4, 15, 13, 8, 11, 5, 6, 15, 0, 3, 4, 7, 2, 12, 1, 10, 14, 9,
            10, 6, 9, 0, 12, 11, 7, 13, 15, 1, 3, 14, 5, 2, 8, 4, 3, 15, 0, 6, 10, 10, 13, 8, 9, 4, 5, 11, 12, 7, 2, 14,
        ],
        [
            2, 12, 4, 1, 7, 10, 11, 6, 8, 5, 3, 15, 13, 0, 14, 9, 14, 11, 2, 12, 4, 7, 13, 1, 5, 0, 15, 10, 3, 9, 8, 6,
            4, 2, 1, 11, 10, 13, 7, 8, 15, 9, 12, 5, 6, 3, 0, 14, 11, 8, 12, 7, 1, 14, 2, 13, 6, 15, 0, 9, 10, 4, 5, 3,
        ],
        [
            12, 1, 10, 15, 9, 2, 6, 8, 0, 13, 3, 4, 14, 7, 5, 11, 10, 15, 4, 2, 7, 12, 9, 5, 6, 1, 13, 14, 0, 11, 3, 8,
            9, 14, 15, 5, 2, 8, 12, 3, 7, 0, 4, 10, 1, 13, 11, 6, 4, 3, 2, 12, 9, 5, 15, 10, 11, 14, 1, 7, 6, 0, 8, 13,
        ],
        [
            4, 11, 2, 14, 15, 0, 8, 13, 3, 12, 9, 7, 5, 10, 6, 1, 13, 0, 11, 7, 4, 9, 1, 10, 14, 3, 5, 12, 2, 15, 8, 6,
            1, 4, 11, 13, 12, 3, 7, 14, 10, 15, 6, 8, 0, 5, 9, 2, 6, 11, 13, 8, 1, 4, 10, 7, 9, 5, 0, 15, 14, 2, 3, 12,
        ],
        [
            13, 2, 8, 4, 6, 15, 11, 1, 10, 9, 3, 14, 5, 0, 12, 7, 1, 15, 13, 8, 10, 3, 7, 4, 12, 5, 6, 11, 0, 14, 9, 2,
            7, 11, 4, 1, 9, 12, 14, 2, 0, 6, 10, 13, 15, 3, 5, 8, 2, 1, 14, 7, 4, 10, 8, 13, 15, 12, 9, 0, 3, 5, 6, 11,
        ],
    ]

    private static let keyRndShift = [1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1]
    private static let keyPermC = [
        56, 48, 40, 32, 24, 16, 8, 0, 57, 49, 41, 33, 25, 17, 9, 1, 58, 50, 42, 34, 26, 18, 10, 2, 59, 51, 43, 35,
    ]
    private static let keyPermD = [
        62, 54, 46, 38, 30, 22, 14, 6, 61, 53, 45, 37, 29, 21, 13, 5, 60, 52, 44, 36, 28, 20, 12, 4, 27, 19, 11, 3,
    ]
    private static let keyCompression = [
        13, 16, 10, 23, 0, 4, 2, 27, 14, 5, 20, 9, 22, 18, 11, 3, 25, 7, 15, 6, 26, 19, 12, 1,
        40, 51, 30, 36, 46, 54, 29, 39, 50, 44, 32, 47, 43, 48, 38, 55, 33, 52, 45, 41, 49, 35, 28, 31,
    ]
    private static let qrcKey: [UInt8] = [
        0x21, 0x40, 0x23, 0x29, 0x28, 0x2A, 0x24, 0x25, 0x31, 0x32, 0x33, 0x5A,
        0x58, 0x43, 0x21, 0x40, 0x21, 0x40, 0x23, 0x29, 0x28, 0x4E, 0x48, 0x4C,
    ]

    private static func bitnum(_ a: [UInt8], _ off: Int, _ b: Int, _ c: Int) -> UInt32 {
        let byteIdx = off + (b / 32) * 4 + 3 - ((b % 32) / 8)
        let bit = (UInt32(a[byteIdx]) >> UInt32(7 - (b % 8))) & 1
        return bit << UInt32(c)
    }

    private static func bitnumIntR(_ a: UInt32, _ b: Int, _ c: Int) -> UInt32 {
        ((a >> UInt32(31 - b)) & 1) << UInt32(c)
    }

    private static func bitnumIntL(_ a: UInt32, _ b: Int, _ c: Int) -> UInt32 {
        ((a << UInt32(b)) & 0x8000_0000) >> UInt32(c)
    }

    private static func sboxBit(_ a: UInt32) -> Int {
        Int((a & 32) | ((a & 31) >> 1) | ((a & 1) << 4))
    }

    private static func initialPermutation(_ input: [UInt8], _ off: Int) -> (UInt32, UInt32) {
        let s0: UInt32 =
            bitnum(input, off, 57, 31) | bitnum(input, off, 49, 30) | bitnum(input, off, 41, 29) | bitnum(input, off, 33, 28) |
            bitnum(input, off, 25, 27) | bitnum(input, off, 17, 26) | bitnum(input, off, 9, 25) | bitnum(input, off, 1, 24) |
            bitnum(input, off, 59, 23) | bitnum(input, off, 51, 22) | bitnum(input, off, 43, 21) | bitnum(input, off, 35, 20) |
            bitnum(input, off, 27, 19) | bitnum(input, off, 19, 18) | bitnum(input, off, 11, 17) | bitnum(input, off, 3, 16) |
            bitnum(input, off, 61, 15) | bitnum(input, off, 53, 14) | bitnum(input, off, 45, 13) | bitnum(input, off, 37, 12) |
            bitnum(input, off, 29, 11) | bitnum(input, off, 21, 10) | bitnum(input, off, 13, 9) | bitnum(input, off, 5, 8) |
            bitnum(input, off, 63, 7) | bitnum(input, off, 55, 6) | bitnum(input, off, 47, 5) | bitnum(input, off, 39, 4) |
            bitnum(input, off, 31, 3) | bitnum(input, off, 23, 2) | bitnum(input, off, 15, 1) | bitnum(input, off, 7, 0)

        let s1: UInt32 =
            bitnum(input, off, 56, 31) | bitnum(input, off, 48, 30) | bitnum(input, off, 40, 29) | bitnum(input, off, 32, 28) |
            bitnum(input, off, 24, 27) | bitnum(input, off, 16, 26) | bitnum(input, off, 8, 25) | bitnum(input, off, 0, 24) |
            bitnum(input, off, 58, 23) | bitnum(input, off, 50, 22) | bitnum(input, off, 42, 21) | bitnum(input, off, 34, 20) |
            bitnum(input, off, 26, 19) | bitnum(input, off, 18, 18) | bitnum(input, off, 10, 17) | bitnum(input, off, 2, 16) |
            bitnum(input, off, 60, 15) | bitnum(input, off, 52, 14) | bitnum(input, off, 44, 13) | bitnum(input, off, 36, 12) |
            bitnum(input, off, 28, 11) | bitnum(input, off, 20, 10) | bitnum(input, off, 12, 9) | bitnum(input, off, 4, 8) |
            bitnum(input, off, 62, 7) | bitnum(input, off, 54, 6) | bitnum(input, off, 46, 5) | bitnum(input, off, 38, 4) |
            bitnum(input, off, 30, 3) | bitnum(input, off, 22, 2) | bitnum(input, off, 14, 1) | bitnum(input, off, 6, 0)
        return (s0, s1)
    }

    private static func inversePermutation(_ s0: UInt32, _ s1: UInt32, _ output: inout [UInt8], _ outOff: Int) {
        output[outOff + 3] = UInt8(
            bitnumIntR(s1, 7, 7) | bitnumIntR(s0, 7, 6) | bitnumIntR(s1, 15, 5) | bitnumIntR(s0, 15, 4) |
            bitnumIntR(s1, 23, 3) | bitnumIntR(s0, 23, 2) | bitnumIntR(s1, 31, 1) | bitnumIntR(s0, 31, 0)
        )
        output[outOff + 2] = UInt8(
            bitnumIntR(s1, 6, 7) | bitnumIntR(s0, 6, 6) | bitnumIntR(s1, 14, 5) | bitnumIntR(s0, 14, 4) |
            bitnumIntR(s1, 22, 3) | bitnumIntR(s0, 22, 2) | bitnumIntR(s1, 30, 1) | bitnumIntR(s0, 30, 0)
        )
        output[outOff + 1] = UInt8(
            bitnumIntR(s1, 5, 7) | bitnumIntR(s0, 5, 6) | bitnumIntR(s1, 13, 5) | bitnumIntR(s0, 13, 4) |
            bitnumIntR(s1, 21, 3) | bitnumIntR(s0, 21, 2) | bitnumIntR(s1, 29, 1) | bitnumIntR(s0, 29, 0)
        )
        output[outOff + 0] = UInt8(
            bitnumIntR(s1, 4, 7) | bitnumIntR(s0, 4, 6) | bitnumIntR(s1, 12, 5) | bitnumIntR(s0, 12, 4) |
            bitnumIntR(s1, 20, 3) | bitnumIntR(s0, 20, 2) | bitnumIntR(s1, 28, 1) | bitnumIntR(s0, 28, 0)
        )
        output[outOff + 7] = UInt8(
            bitnumIntR(s1, 3, 7) | bitnumIntR(s0, 3, 6) | bitnumIntR(s1, 11, 5) | bitnumIntR(s0, 11, 4) |
            bitnumIntR(s1, 19, 3) | bitnumIntR(s0, 19, 2) | bitnumIntR(s1, 27, 1) | bitnumIntR(s0, 27, 0)
        )
        output[outOff + 6] = UInt8(
            bitnumIntR(s1, 2, 7) | bitnumIntR(s0, 2, 6) | bitnumIntR(s1, 10, 5) | bitnumIntR(s0, 10, 4) |
            bitnumIntR(s1, 18, 3) | bitnumIntR(s0, 18, 2) | bitnumIntR(s1, 26, 1) | bitnumIntR(s0, 26, 0)
        )
        output[outOff + 5] = UInt8(
            bitnumIntR(s1, 1, 7) | bitnumIntR(s0, 1, 6) | bitnumIntR(s1, 9, 5) | bitnumIntR(s0, 9, 4) |
            bitnumIntR(s1, 17, 3) | bitnumIntR(s0, 17, 2) | bitnumIntR(s1, 25, 1) | bitnumIntR(s0, 25, 0)
        )
        output[outOff + 4] = UInt8(
            bitnumIntR(s1, 0, 7) | bitnumIntR(s0, 0, 6) | bitnumIntR(s1, 8, 5) | bitnumIntR(s0, 8, 4) |
            bitnumIntR(s1, 16, 3) | bitnumIntR(s0, 16, 2) | bitnumIntR(s1, 24, 1) | bitnumIntR(s0, 24, 0)
        )
    }

    private static func desF(_ state: UInt32, _ key: [UInt32]) -> UInt32 {
        let t1 =
            bitnumIntL(state, 31, 0) | ((state & 0xF000_0000) >> 1) | bitnumIntL(state, 4, 5) |
            bitnumIntL(state, 3, 6) | ((state & 0x0F00_0000) >> 3) | bitnumIntL(state, 8, 11) |
            bitnumIntL(state, 7, 12) | ((state & 0x00F0_0000) >> 5) | bitnumIntL(state, 12, 17) |
            bitnumIntL(state, 11, 18) | ((state & 0x000F_0000) >> 7) | bitnumIntL(state, 16, 23)

        let t2 =
            bitnumIntL(state, 15, 0) | ((state & 0x0000_F000) << 15) | bitnumIntL(state, 20, 5) |
            bitnumIntL(state, 19, 6) | ((state & 0x0000_0F00) << 13) | bitnumIntL(state, 24, 11) |
            bitnumIntL(state, 23, 12) | ((state & 0x0000_00F0) << 11) | bitnumIntL(state, 28, 17) |
            bitnumIntL(state, 27, 18) | ((state & 0x0000_000F) << 9) | bitnumIntL(state, 0, 23)

        let lrg0 = ((t1 >> 24) & 0xFF) ^ key[0]
        let lrg1 = ((t1 >> 16) & 0xFF) ^ key[1]
        let lrg2 = ((t1 >> 8) & 0xFF) ^ key[2]
        let lrg3 = ((t2 >> 24) & 0xFF) ^ key[3]
        let lrg4 = ((t2 >> 16) & 0xFF) ^ key[4]
        let lrg5 = ((t2 >> 8) & 0xFF) ^ key[5]

        let s =
            UInt32(sbox[0][sboxBit(lrg0 >> 2)]) << 28 |
            UInt32(sbox[1][sboxBit(((lrg0 & 0x03) << 4) | (lrg1 >> 4))]) << 24 |
            UInt32(sbox[2][sboxBit(((lrg1 & 0x0F) << 2) | (lrg2 >> 6))]) << 20 |
            UInt32(sbox[3][sboxBit(lrg2 & 0x3F)]) << 16 |
            UInt32(sbox[4][sboxBit(lrg3 >> 2)]) << 12 |
            UInt32(sbox[5][sboxBit(((lrg3 & 0x03) << 4) | (lrg4 >> 4))]) << 8 |
            UInt32(sbox[6][sboxBit(((lrg4 & 0x0F) << 2) | (lrg5 >> 6))]) << 4 |
            UInt32(sbox[7][sboxBit(lrg5 & 0x3F)])

        return
            bitnumIntL(s, 15, 0) | bitnumIntL(s, 6, 1) | bitnumIntL(s, 19, 2) | bitnumIntL(s, 20, 3) |
            bitnumIntL(s, 28, 4) | bitnumIntL(s, 11, 5) | bitnumIntL(s, 27, 6) | bitnumIntL(s, 16, 7) |
            bitnumIntL(s, 0, 8) | bitnumIntL(s, 14, 9) | bitnumIntL(s, 22, 10) | bitnumIntL(s, 25, 11) |
            bitnumIntL(s, 4, 12) | bitnumIntL(s, 17, 13) | bitnumIntL(s, 30, 14) | bitnumIntL(s, 9, 15) |
            bitnumIntL(s, 1, 16) | bitnumIntL(s, 7, 17) | bitnumIntL(s, 23, 18) | bitnumIntL(s, 13, 19) |
            bitnumIntL(s, 31, 20) | bitnumIntL(s, 26, 21) | bitnumIntL(s, 2, 22) | bitnumIntL(s, 8, 23) |
            bitnumIntL(s, 18, 24) | bitnumIntL(s, 12, 25) | bitnumIntL(s, 29, 26) | bitnumIntL(s, 5, 27) |
            bitnumIntL(s, 21, 28) | bitnumIntL(s, 10, 29) | bitnumIntL(s, 3, 30) | bitnumIntL(s, 24, 31)
    }

    private static func keySchedule(_ key: [UInt8], _ keyOff: Int, _ mode: Int) -> [[UInt32]] {
        var schedule = Array(repeating: Array(repeating: UInt32(0), count: 6), count: 16)
        var c: UInt32 = 0
        var d: UInt32 = 0
        for i in 0..<28 {
            c |= bitnum(key, keyOff, keyPermC[i], 31 - i)
            d |= bitnum(key, keyOff, keyPermD[i], 31 - i)
        }
        for i in 0..<16 {
            let s = UInt32(keyRndShift[i])
            c = ((c << s) | (c >> (28 - s))) & 0xFFFF_FFF0
            d = ((d << s) | (d >> (28 - s))) & 0xFFFF_FFF0
            let idx = mode == desDecrypt ? 15 - i : i
            for j in 0..<24 {
                schedule[idx][j / 8] |= bitnumIntR(c, keyCompression[j], 7 - (j % 8))
            }
            for j in 24..<48 {
                schedule[idx][j / 8] |= bitnumIntR(d, keyCompression[j] - 27, 7 - (j % 8))
            }
        }
        return schedule
    }

    private static func desCrypt(_ input: [UInt8], _ inOff: Int, _ output: inout [UInt8], _ outOff: Int, _ schedule: [[UInt32]]) {
        var (s0, s1) = initialPermutation(input, inOff)
        for i in 0..<15 {
            let prev = s1
            s1 = desF(s1, schedule[i]) ^ s0
            s0 = prev
        }
        s0 = desF(s1, schedule[15]) ^ s0
        inversePermutation(s0, s1, &output, outOff)
    }

    private static func des3KeySetup(_ key: [UInt8], _ mode: Int) -> [[[UInt32]]] {
        if mode == desEncrypt {
            return [
                keySchedule(key, 0, desEncrypt),
                keySchedule(key, 8, desDecrypt),
                keySchedule(key, 16, desEncrypt),
            ]
        } else {
            return [
                keySchedule(key, 16, desDecrypt),
                keySchedule(key, 8, desEncrypt),
                keySchedule(key, 0, desDecrypt),
            ]
        }
    }

    public static func decrypt(_ hexStr: String?) -> String {
        guard let hexStr = hexStr?.trimmingCharacters(in: .whitespacesAndNewlines),
              !hexStr.isEmpty,
              let raw = SdkCryptoUtils.dataFromHex(hexStr),
              !raw.isEmpty else {
            return ""
        }
        var encrypted = [UInt8](raw)
        let schedules = des3KeySetup(qrcKey, desDecrypt)
        var block = [UInt8](repeating: 0, count: 8)
        var i = 0
        while i + 8 <= encrypted.count {
            desCrypt(encrypted, i, &block, 0, schedules[0])
            desCrypt(block, 0, &block, 0, schedules[1])
            desCrypt(block, 0, &block, 0, schedules[2])
            encrypted.replaceSubrange(i..<(i + 8), with: block)
            i += 8
        }
        guard let inflated = try? SdkCryptoUtils.zlibInflate(Data(encrypted)) else {
            return ""
        }
        return String(decoding: inflated, as: UTF8.self)
    }
}
