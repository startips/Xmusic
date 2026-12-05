package cn.toside.music.mobile.data.musicsdk.mg

import cn.toside.music.mobile.data.musicsdk.common.SdkCryptoUtils
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Pure-JVM signing and XXTEA MRC lyric decryption helpers for Migu (`mg`).
 */
object MgCrypto {
  private const val DEVICE_ID = "963B7AA0D21511ED807EE5846EC87D20"
  private const val SIGNATURE_MD5 = "6cdc72a439cef99a3418d2a78aa28c73"

  private const val DELTA: Long = 2654435769L
  private const val MIN_LENGTH = 32
  private val KEY_ARR = longArrayOf(
    27303562373562475L,
    18014862372307051L,
    22799692160172081L,
    34058940340699235L,
    30962724186095721L,
    27303523720101991L,
    27303523720101998L,
    31244139033526382L,
    28992395054481524L,
  )

  private val LINE_TIME_RXP = Regex("""^\s*\[(\d+),\d+]""")
  private val WORD_TIME_RXP = Regex("""\(\d+,\d+\)""")
  private val WORD_TIME_ALL_RXP = Regex("""\((\d+),(\d+)\)""")

  fun createSearchSignature(timestamp: String, queryText: String): Pair<String, String> {
    val sign = SdkCryptoUtils.md5Hex(
      "$queryText${SIGNATURE_MD5}yyapp2d16148780a1dcc7408e06336b98cfd50$DEVICE_ID$timestamp",
    )
    return sign to DEVICE_ID
  }

  /**
   * Exact 1:1 port of `dev:src/utils/musicSdk/mg/utils/mrc.js` 64-bit signed XXTEA decryption.
   */
  fun decryptMrc(hexData: String?): String {
    if (hexData == null || hexData.length < MIN_LENGTH) return hexData.orEmpty()
    val len = hexData.length / 16
    if (len < 1) return hexData
    val data = LongArray(len) { i ->
      java.lang.Long.parseUnsignedLong(hexData.substring(i * 16, i * 16 + 16), 16)
    }

    var j2 = data[0]
    var j3 = (6L + (52L / len.toLong())) * DELTA
    while (j3 != 0L) {
      val j4 = j3
      val j5 = (3L and (j4 shr 2)).toInt()
      var j6 = len - 1
      while (j6 > 0) {
        val j7 = data[j6 - 1]
        val partA = (j2 xor j4) + (j7 xor KEY_ARR[(3 and j6) xor j5])
        val partB = ((j7 shr 5) xor (j2 shl 2)) + ((j2 shr 3) xor (j7 shl 4))
        j2 = data[j6] - (partA xor partB)
        data[j6] = j2
        j6--
      }
      val j8 = data[len - 1]
      val partA0 = (KEY_ARR[j5] xor j8) + (j2 xor j4)
      val partB0 = ((j8 shr 5) xor (j2 shl 2)) + ((j2 shr 3) xor (j8 shl 4))
      j2 = data[0] - (partA0 xor partB0)
      data[0] = j2
      j3 = j4 - DELTA
    }

    val bytes = ByteArray(len * 8)
    for (idx in data.indices) {
      var v = data[idx]
      for (b in 0 until 8) {
        bytes[idx * 8 + b] = (v and 0xFFL).toByte()
        v = v shr 8
      }
    }
    return String(bytes, StandardCharsets.UTF_16LE)
  }

  fun parseMrcLyric(raw: String): Pair<String, String> {
    val clean = raw.replace("\r", "")
    val lrcLines = ArrayList<String>()
    val lxlrcLines = ArrayList<String>()
    for (line in clean.split('\n')) {
      if (line.length < 6) continue
      val m = LINE_TIME_RXP.find(line) ?: continue
      val startTime = m.groupValues[1].toLongOrNull() ?: continue
      val ms = startTime % 1000L
      val secTotal = startTime / 1000L
      val timeTag = String.format(Locale.US, "[%02d:%02d.%03d]", secTotal / 60L, secTotal % 60L, ms)
      val words = line.substring(m.range.last + 1)
      lrcLines.add(timeTag + words.replace(WORD_TIME_RXP, ""))

      val matches = WORD_TIME_ALL_RXP.findAll(words).toList()
      if (matches.isEmpty()) continue
      val parts = words.split(WORD_TIME_RXP)
      val sb = StringBuilder(timeTag)
      for (i in matches.indices) {
        val wt = matches[i]
        val offset = (wt.groupValues[1].toLongOrNull() ?: startTime) - startTime
        val dur = wt.groupValues[2].toLongOrNull() ?: 0L
        sb.append('<').append(offset).append(',').append(dur).append('>')
        sb.append(parts.getOrElse(i) { "" })
      }
      lxlrcLines.add(sb.toString())
    }
    return lrcLines.joinToString("\n") to lxlrcLines.joinToString("\n")
  }
}
