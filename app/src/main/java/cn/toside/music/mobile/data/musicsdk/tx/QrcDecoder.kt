package cn.toside.music.mobile.data.musicsdk.tx

import cn.toside.music.mobile.data.musicsdk.common.SdkCryptoUtils
import java.nio.charset.StandardCharsets

/**
 * 1:1 pure-JVM port of `dev:src/utils/musicSdk/tx/qrcDecode.js`.
 * Uses QQ Music's non-standard DES S-box (`S2[23]=15`, `S4[53]=10`), so JCE `DESede` cannot replace this.
 */
object QrcDecoder {
  private const val DES_ENCRYPT = 1
  private const val DES_DECRYPT = 0

  private val SBOX = arrayOf(
    intArrayOf(
      14, 4, 13, 1, 2, 15, 11, 8, 3, 10, 6, 12, 5, 9, 0, 7, 0, 15, 7, 4, 14, 2, 13, 1, 10, 6, 12, 11, 9, 5, 3, 8,
      4, 1, 14, 8, 13, 6, 2, 11, 15, 12, 9, 7, 3, 10, 5, 0, 15, 12, 8, 2, 4, 9, 1, 7, 5, 11, 3, 14, 10, 0, 6, 13,
    ),
    intArrayOf(
      15, 1, 8, 14, 6, 11, 3, 4, 9, 7, 2, 13, 12, 0, 5, 10, 3, 13, 4, 7, 15, 2, 8, 15, 12, 0, 1, 10, 6, 9, 11, 5,
      0, 14, 7, 11, 10, 4, 13, 1, 5, 8, 12, 6, 9, 3, 2, 15, 13, 8, 10, 1, 3, 15, 4, 2, 11, 6, 7, 12, 0, 5, 14, 9,
    ),
    intArrayOf(
      10, 0, 9, 14, 6, 3, 15, 5, 1, 13, 12, 7, 11, 4, 2, 8, 13, 7, 0, 9, 3, 4, 6, 10, 2, 8, 5, 14, 12, 11, 15, 1,
      13, 6, 4, 9, 8, 15, 3, 0, 11, 1, 2, 12, 5, 10, 14, 7, 1, 10, 13, 0, 6, 9, 8, 7, 4, 15, 14, 3, 11, 5, 2, 12,
    ),
    intArrayOf(
      7, 13, 14, 3, 0, 6, 9, 10, 1, 2, 8, 5, 11, 12, 4, 15, 13, 8, 11, 5, 6, 15, 0, 3, 4, 7, 2, 12, 1, 10, 14, 9,
      10, 6, 9, 0, 12, 11, 7, 13, 15, 1, 3, 14, 5, 2, 8, 4, 3, 15, 0, 6, 10, 10, 13, 8, 9, 4, 5, 11, 12, 7, 2, 14,
    ),
    intArrayOf(
      2, 12, 4, 1, 7, 10, 11, 6, 8, 5, 3, 15, 13, 0, 14, 9, 14, 11, 2, 12, 4, 7, 13, 1, 5, 0, 15, 10, 3, 9, 8, 6,
      4, 2, 1, 11, 10, 13, 7, 8, 15, 9, 12, 5, 6, 3, 0, 14, 11, 8, 12, 7, 1, 14, 2, 13, 6, 15, 0, 9, 10, 4, 5, 3,
    ),
    intArrayOf(
      12, 1, 10, 15, 9, 2, 6, 8, 0, 13, 3, 4, 14, 7, 5, 11, 10, 15, 4, 2, 7, 12, 9, 5, 6, 1, 13, 14, 0, 11, 3, 8,
      9, 14, 15, 5, 2, 8, 12, 3, 7, 0, 4, 10, 1, 13, 11, 6, 4, 3, 2, 12, 9, 5, 15, 10, 11, 14, 1, 7, 6, 0, 8, 13,
    ),
    intArrayOf(
      4, 11, 2, 14, 15, 0, 8, 13, 3, 12, 9, 7, 5, 10, 6, 1, 13, 0, 11, 7, 4, 9, 1, 10, 14, 3, 5, 12, 2, 15, 8, 6,
      1, 4, 11, 13, 12, 3, 7, 14, 10, 15, 6, 8, 0, 5, 9, 2, 6, 11, 13, 8, 1, 4, 10, 7, 9, 5, 0, 15, 14, 2, 3, 12,
    ),
    intArrayOf(
      13, 2, 8, 4, 6, 15, 11, 1, 10, 9, 3, 14, 5, 0, 12, 7, 1, 15, 13, 8, 10, 3, 7, 4, 12, 5, 6, 11, 0, 14, 9, 2,
      7, 11, 4, 1, 9, 12, 14, 2, 0, 6, 10, 13, 15, 3, 5, 8, 2, 1, 14, 7, 4, 10, 8, 13, 15, 12, 9, 0, 3, 5, 6, 11,
    ),
  )

  private val KEY_RND_SHIFT = intArrayOf(1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1)
  private val KEY_PERM_C = intArrayOf(
    56, 48, 40, 32, 24, 16, 8, 0, 57, 49, 41, 33, 25, 17, 9, 1, 58, 50, 42, 34, 26, 18, 10, 2, 59, 51, 43, 35,
  )
  private val KEY_PERM_D = intArrayOf(
    62, 54, 46, 38, 30, 22, 14, 6, 61, 53, 45, 37, 29, 21, 13, 5, 60, 52, 44, 36, 28, 20, 12, 4, 27, 19, 11, 3,
  )
  private val KEY_COMPRESSION = intArrayOf(
    13, 16, 10, 23, 0, 4, 2, 27, 14, 5, 20, 9, 22, 18, 11, 3, 25, 7, 15, 6, 26, 19, 12, 1,
    40, 51, 30, 36, 46, 54, 29, 39, 50, 44, 32, 47, 43, 48, 38, 55, 33, 52, 45, 41, 49, 35, 28, 31,
  )
  private val QRC_KEY = byteArrayOf(
    0x21, 0x40, 0x23, 0x29, 0x28, 0x2a, 0x24, 0x25, 0x31, 0x32, 0x33, 0x5a,
    0x58, 0x43, 0x21, 0x40, 0x21, 0x40, 0x23, 0x29, 0x28, 0x4e, 0x48, 0x4c,
  )

  private fun bitnum(a: ByteArray, off: Int, b: Int, c: Int): Int {
    val byteIdx = off + (b / 32) * 4 + 3 - ((b % 32) / 8)
    val bit = ((a[byteIdx].toInt() and 0xFF) ushr (7 - (b % 8))) and 1
    return bit shl c
  }

  private fun bitnumIntR(a: Int, b: Int, c: Int): Int = ((a ushr (31 - b)) and 1) shl c

  private fun bitnumIntL(a: Int, b: Int, c: Int): Int = ((a shl b) and 0x80000000.toInt()) ushr c

  private fun sboxBit(a: Int): Int = (a and 32) or ((a and 31) ushr 1) or ((a and 1) shl 4)

  private fun initialPermutation(input: ByteArray, off: Int): Pair<Int, Int> {
    val s0 =
      bitnum(input, off, 57, 31) or bitnum(input, off, 49, 30) or bitnum(input, off, 41, 29) or bitnum(input, off, 33, 28) or
        bitnum(input, off, 25, 27) or bitnum(input, off, 17, 26) or bitnum(input, off, 9, 25) or bitnum(input, off, 1, 24) or
        bitnum(input, off, 59, 23) or bitnum(input, off, 51, 22) or bitnum(input, off, 43, 21) or bitnum(input, off, 35, 20) or
        bitnum(input, off, 27, 19) or bitnum(input, off, 19, 18) or bitnum(input, off, 11, 17) or bitnum(input, off, 3, 16) or
        bitnum(input, off, 61, 15) or bitnum(input, off, 53, 14) or bitnum(input, off, 45, 13) or bitnum(input, off, 37, 12) or
        bitnum(input, off, 29, 11) or bitnum(input, off, 21, 10) or bitnum(input, off, 13, 9) or bitnum(input, off, 5, 8) or
        bitnum(input, off, 63, 7) or bitnum(input, off, 55, 6) or bitnum(input, off, 47, 5) or bitnum(input, off, 39, 4) or
        bitnum(input, off, 31, 3) or bitnum(input, off, 23, 2) or bitnum(input, off, 15, 1) or bitnum(input, off, 7, 0)

    val s1 =
      bitnum(input, off, 56, 31) or bitnum(input, off, 48, 30) or bitnum(input, off, 40, 29) or bitnum(input, off, 32, 28) or
        bitnum(input, off, 24, 27) or bitnum(input, off, 16, 26) or bitnum(input, off, 8, 25) or bitnum(input, off, 0, 24) or
        bitnum(input, off, 58, 23) or bitnum(input, off, 50, 22) or bitnum(input, off, 42, 21) or bitnum(input, off, 34, 20) or
        bitnum(input, off, 26, 19) or bitnum(input, off, 18, 18) or bitnum(input, off, 10, 17) or bitnum(input, off, 2, 16) or
        bitnum(input, off, 60, 15) or bitnum(input, off, 52, 14) or bitnum(input, off, 44, 13) or bitnum(input, off, 36, 12) or
        bitnum(input, off, 28, 11) or bitnum(input, off, 20, 10) or bitnum(input, off, 12, 9) or bitnum(input, off, 4, 8) or
        bitnum(input, off, 62, 7) or bitnum(input, off, 54, 6) or bitnum(input, off, 46, 5) or bitnum(input, off, 38, 4) or
        bitnum(input, off, 30, 3) or bitnum(input, off, 22, 2) or bitnum(input, off, 14, 1) or bitnum(input, off, 6, 0)
    return s0 to s1
  }

  private fun inversePermutation(s0: Int, s1: Int, output: ByteArray, outOff: Int) {
    output[outOff + 3] = (
      bitnumIntR(s1, 7, 7) or bitnumIntR(s0, 7, 6) or bitnumIntR(s1, 15, 5) or bitnumIntR(s0, 15, 4) or
        bitnumIntR(s1, 23, 3) or bitnumIntR(s0, 23, 2) or bitnumIntR(s1, 31, 1) or bitnumIntR(s0, 31, 0)
      ).toByte()
    output[outOff + 2] = (
      bitnumIntR(s1, 6, 7) or bitnumIntR(s0, 6, 6) or bitnumIntR(s1, 14, 5) or bitnumIntR(s0, 14, 4) or
        bitnumIntR(s1, 22, 3) or bitnumIntR(s0, 22, 2) or bitnumIntR(s1, 30, 1) or bitnumIntR(s0, 30, 0)
      ).toByte()
    output[outOff + 1] = (
      bitnumIntR(s1, 5, 7) or bitnumIntR(s0, 5, 6) or bitnumIntR(s1, 13, 5) or bitnumIntR(s0, 13, 4) or
        bitnumIntR(s1, 21, 3) or bitnumIntR(s0, 21, 2) or bitnumIntR(s1, 29, 1) or bitnumIntR(s0, 29, 0)
      ).toByte()
    output[outOff + 0] = (
      bitnumIntR(s1, 4, 7) or bitnumIntR(s0, 4, 6) or bitnumIntR(s1, 12, 5) or bitnumIntR(s0, 12, 4) or
        bitnumIntR(s1, 20, 3) or bitnumIntR(s0, 20, 2) or bitnumIntR(s1, 28, 1) or bitnumIntR(s0, 28, 0)
      ).toByte()
    output[outOff + 7] = (
      bitnumIntR(s1, 3, 7) or bitnumIntR(s0, 3, 6) or bitnumIntR(s1, 11, 5) or bitnumIntR(s0, 11, 4) or
        bitnumIntR(s1, 19, 3) or bitnumIntR(s0, 19, 2) or bitnumIntR(s1, 27, 1) or bitnumIntR(s0, 27, 0)
      ).toByte()
    output[outOff + 6] = (
      bitnumIntR(s1, 2, 7) or bitnumIntR(s0, 2, 6) or bitnumIntR(s1, 10, 5) or bitnumIntR(s0, 10, 4) or
        bitnumIntR(s1, 18, 3) or bitnumIntR(s0, 18, 2) or bitnumIntR(s1, 26, 1) or bitnumIntR(s0, 26, 0)
      ).toByte()
    output[outOff + 5] = (
      bitnumIntR(s1, 1, 7) or bitnumIntR(s0, 1, 6) or bitnumIntR(s1, 9, 5) or bitnumIntR(s0, 9, 4) or
        bitnumIntR(s1, 17, 3) or bitnumIntR(s0, 17, 2) or bitnumIntR(s1, 25, 1) or bitnumIntR(s0, 25, 0)
      ).toByte()
    output[outOff + 4] = (
      bitnumIntR(s1, 0, 7) or bitnumIntR(s0, 0, 6) or bitnumIntR(s1, 8, 5) or bitnumIntR(s0, 8, 4) or
        bitnumIntR(s1, 16, 3) or bitnumIntR(s0, 16, 2) or bitnumIntR(s1, 24, 1) or bitnumIntR(s0, 24, 0)
      ).toByte()
  }

  private fun desF(state: Int, key: IntArray): Int {
    val t1 =
      bitnumIntL(state, 31, 0) or ((state and 0xF0000000.toInt()) ushr 1) or bitnumIntL(state, 4, 5) or
        bitnumIntL(state, 3, 6) or ((state and 0x0F000000) ushr 3) or bitnumIntL(state, 8, 11) or
        bitnumIntL(state, 7, 12) or ((state and 0x00F00000) ushr 5) or bitnumIntL(state, 12, 17) or
        bitnumIntL(state, 11, 18) or ((state and 0x000F0000) ushr 7) or bitnumIntL(state, 16, 23)

    val t2 =
      bitnumIntL(state, 15, 0) or ((state and 0x0000F000) shl 15) or bitnumIntL(state, 20, 5) or
        bitnumIntL(state, 19, 6) or ((state and 0x00000F00) shl 13) or bitnumIntL(state, 24, 11) or
        bitnumIntL(state, 23, 12) or ((state and 0x000000F0) shl 11) or bitnumIntL(state, 28, 17) or
        bitnumIntL(state, 27, 18) or ((state and 0x0000000F) shl 9) or bitnumIntL(state, 0, 23)

    val lrg0 = ((t1 ushr 24) and 0xFF) xor key[0]
    val lrg1 = ((t1 ushr 16) and 0xFF) xor key[1]
    val lrg2 = ((t1 ushr 8) and 0xFF) xor key[2]
    val lrg3 = ((t2 ushr 24) and 0xFF) xor key[3]
    val lrg4 = ((t2 ushr 16) and 0xFF) xor key[4]
    val lrg5 = ((t2 ushr 8) and 0xFF) xor key[5]

    val s =
      (SBOX[0][sboxBit(lrg0 ushr 2)] shl 28) or
        (SBOX[1][sboxBit(((lrg0 and 0x03) shl 4) or (lrg1 ushr 4))] shl 24) or
        (SBOX[2][sboxBit(((lrg1 and 0x0F) shl 2) or (lrg2 ushr 6))] shl 20) or
        (SBOX[3][sboxBit(lrg2 and 0x3F)] shl 16) or
        (SBOX[4][sboxBit(lrg3 ushr 2)] shl 12) or
        (SBOX[5][sboxBit(((lrg3 and 0x03) shl 4) or (lrg4 ushr 4))] shl 8) or
        (SBOX[6][sboxBit(((lrg4 and 0x0F) shl 2) or (lrg5 ushr 6))] shl 4) or
        SBOX[7][sboxBit(lrg5 and 0x3F)]

    return bitnumIntL(s, 15, 0) or bitnumIntL(s, 6, 1) or bitnumIntL(s, 19, 2) or bitnumIntL(s, 20, 3) or
      bitnumIntL(s, 28, 4) or bitnumIntL(s, 11, 5) or bitnumIntL(s, 27, 6) or bitnumIntL(s, 16, 7) or
      bitnumIntL(s, 0, 8) or bitnumIntL(s, 14, 9) or bitnumIntL(s, 22, 10) or bitnumIntL(s, 25, 11) or
      bitnumIntL(s, 4, 12) or bitnumIntL(s, 17, 13) or bitnumIntL(s, 30, 14) or bitnumIntL(s, 9, 15) or
      bitnumIntL(s, 1, 16) or bitnumIntL(s, 7, 17) or bitnumIntL(s, 23, 18) or bitnumIntL(s, 13, 19) or
      bitnumIntL(s, 31, 20) or bitnumIntL(s, 26, 21) or bitnumIntL(s, 2, 22) or bitnumIntL(s, 8, 23) or
      bitnumIntL(s, 18, 24) or bitnumIntL(s, 12, 25) or bitnumIntL(s, 29, 26) or bitnumIntL(s, 5, 27) or
      bitnumIntL(s, 21, 28) or bitnumIntL(s, 10, 29) or bitnumIntL(s, 3, 30) or bitnumIntL(s, 24, 31)
  }

  private fun keySchedule(key: ByteArray, keyOff: Int, mode: Int): Array<IntArray> {
    val schedule = Array(16) { IntArray(6) }
    var c = 0
    var d = 0
    for (i in 0 until 28) {
      c = c or bitnum(key, keyOff, KEY_PERM_C[i], 31 - i)
      d = d or bitnum(key, keyOff, KEY_PERM_D[i], 31 - i)
    }
    for (i in 0 until 16) {
      val s = KEY_RND_SHIFT[i]
      c = ((c shl s) or (c ushr (28 - s))) and 0xFFFFFFF0.toInt()
      d = ((d shl s) or (d ushr (28 - s))) and 0xFFFFFFF0.toInt()
      val idx = if (mode == DES_DECRYPT) 15 - i else i
      for (j in 0 until 24) {
        schedule[idx][j / 8] = schedule[idx][j / 8] or bitnumIntR(c, KEY_COMPRESSION[j], 7 - (j % 8))
      }
      for (j in 24 until 48) {
        schedule[idx][j / 8] = schedule[idx][j / 8] or bitnumIntR(d, KEY_COMPRESSION[j] - 27, 7 - (j % 8))
      }
    }
    return schedule
  }

  private fun desCrypt(input: ByteArray, inOff: Int, output: ByteArray, outOff: Int, schedule: Array<IntArray>) {
    var (s0, s1) = initialPermutation(input, inOff)
    for (i in 0 until 15) {
      val prev = s1
      s1 = desF(s1, schedule[i]) xor s0
      s0 = prev
    }
    s0 = desF(s1, schedule[15]) xor s0
    inversePermutation(s0, s1, output, outOff)
  }

  private fun des3KeySetup(key: ByteArray, mode: Int): Array<Array<IntArray>> {
    return if (mode == DES_ENCRYPT) {
      arrayOf(
        keySchedule(key, 0, DES_ENCRYPT),
        keySchedule(key, 8, DES_DECRYPT),
        keySchedule(key, 16, DES_ENCRYPT),
      )
    } else {
      arrayOf(
        keySchedule(key, 16, DES_DECRYPT),
        keySchedule(key, 8, DES_ENCRYPT),
        keySchedule(key, 0, DES_DECRYPT),
      )
    }
  }

  private fun des3CryptBlock(data: ByteArray, offset: Int, schedules: Array<Array<IntArray>>, outBlock: ByteArray) {
    desCrypt(data, offset, outBlock, 0, schedules[0])
    desCrypt(outBlock, 0, outBlock, 0, schedules[1])
    desCrypt(outBlock, 0, outBlock, 0, schedules[2])
  }

  fun decrypt(hexStr: String?): String {
    if (hexStr.isNullOrBlank()) return ""
    val cleanHex = hexStr.trim()
    val byteLen = cleanHex.length / 2
    if (byteLen == 0) return ""
    return try {
      val encrypted = ByteArray(byteLen) { i ->
        cleanHex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
      }
      val schedules = des3KeySetup(QRC_KEY, DES_DECRYPT)
      val block = ByteArray(8)
      var i = 0
      while (i + 8 <= encrypted.size) {
        des3CryptBlock(encrypted, i, schedules, block)
        System.arraycopy(block, 0, encrypted, i, 8)
        i += 8
      }
      String(SdkCryptoUtils.zlibInflate(encrypted), StandardCharsets.UTF_8)
    } catch (_: Exception) {
      ""
    }
  }
}
