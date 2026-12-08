package cn.toside.music.mobile.data.musicsdk.kg

import cn.toside.music.mobile.data.musicsdk.common.LyricInfo
import cn.toside.music.mobile.data.musicsdk.common.SdkCryptoUtils
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale

/**
 * Pure-JVM signing and KRC lyric decryption helpers for Kugou (`kg`).
 */
object KgCrypto {
  private val KRC_ENC_KEY = intArrayOf(
    0x40, 0x47, 0x61, 0x77, 0x5E, 0x32, 0x74, 0x47,
    0x51, 0x36, 0x31, 0x2D, 0xCE, 0xD2, 0x6E, 0x69,
  )
  private val HEAD_EXP = Regex("""^.*\[id:\$\w+]\n""")
  private val LANG_EXP = Regex("""\[language:([\w=\\/+]+)]\n?""")
  private val LINE_MS_EXP = Regex("""\[((\d+),\d+)]""")
  private val WORD_TIME3_RXP = Regex("""<(\d+,\d+),\d+>""")
  private val WORD_TIME2_RXP = Regex("""<\d+,\d+>""")

  fun decodeKrcLyric(base64Str: String): String {
    if (base64Str.isBlank()) return ""
    return try {
      val raw = Base64.getMimeDecoder().decode(base64Str.trim())
      if (raw.size <= 4) return ""
      val payload = ByteArray(raw.size - 4)
      for (i in payload.indices) {
        payload[i] = ((raw[i + 4].toInt() and 0xFF) xor KRC_ENC_KEY[i % 16]).toByte()
      }
      String(SdkCryptoUtils.zlibInflate(payload), StandardCharsets.UTF_8)
    } catch (_: Exception) {
      ""
    }
  }

  fun parseKrcLyric(rawKrc: String): LyricInfo {
    var str = rawKrc.replace("\r", "")
    str = HEAD_EXP.replace(str, "")
    var rLines: MutableList<String>? = null
    var tLines: MutableList<String>? = null
    val langMatch = LANG_EXP.find(str)
    if (langMatch != null) {
      str = LANG_EXP.replaceFirst(str, "")
      try {
        val decoded = String(Base64.getMimeDecoder().decode(langMatch.groupValues[1]), StandardCharsets.UTF_8)
        val content = JSONObject(decoded).optJSONArray("content")
        if (content != null) {
          for (i in 0 until content.length()) {
            val item = content.optJSONObject(i) ?: continue
            val lyricContent = item.optJSONArray("lyricContent") ?: continue
            val extracted = MutableList(lyricContent.length()) { idx ->
              val segs = lyricContent.optJSONArray(idx) ?: return@MutableList ""
              buildString {
                for (j in 0 until segs.length()) append(segs.optString(j))
              }
            }
            when (item.optInt("type", -1)) {
              0 -> rLines = extracted
              1 -> tLines = extracted
            }
          }
        }
      } catch (_: Exception) {
        // Ignore malformed [language:...] metadata and keep main KRC lyrics
      }
    }

    var lineIdx = 0
    val formattedLines = str.split('\n').map { line ->
      val m = LINE_MS_EXP.find(line)
      if (m != null) {
        val msTotal = m.groupValues[2].toLongOrNull() ?: 0L
        val ms = msTotal % 1000L
        val secTotal = msTotal / 1000L
        val min = secTotal / 60L
        val sec = secTotal % 60L
        val timeTag = String.format(Locale.US, "%02d:%02d.%03d", min, sec, ms)
        if (rLines != null && lineIdx < rLines.size) {
          rLines[lineIdx] = "[$timeTag]${rLines[lineIdx]}"
        }
        if (tLines != null && lineIdx < tLines.size) {
          tLines[lineIdx] = "[$timeTag]${tLines[lineIdx]}"
        }
        lineIdx++
        line.replaceFirst(m.groupValues[1], timeTag)
      } else {
        line
      }
    }

    var lxlyric = WORD_TIME3_RXP.replace(formattedLines.joinToString("\n")) { "<${it.groupValues[1]}>" }
    lxlyric = SdkCryptoUtils.decodeHtmlEntities(lxlyric)
    val lyric = WORD_TIME2_RXP.replace(lxlyric, "")
    val rlyric = SdkCryptoUtils.decodeHtmlEntities(rLines?.joinToString("\n").orEmpty())
    val tlyric = SdkCryptoUtils.decodeHtmlEntities(tLines?.joinToString("\n").orEmpty())
    return LyricInfo(lyric = lyric, tlyric = tlyric, rlyric = rlyric, lxlyric = lxlyric)
  }

  fun signatureParams(params: String, platform: String = "android", body: String = ""): String {
    val keyParam = if (platform == "web") "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt" else "OIlwieks28dk2k092lksi2UIkp"
    val list = params.split('&').sorted()
    val raw = "$keyParam${list.joinToString("")}$body$keyParam"
    return SdkCryptoUtils.md5Hex(raw)
  }

  fun infSignCdn(params: Map<String, String>): String {
    val merged = LinkedHashMap<String, String>()
    merged["srcappid"] = "2919"
    merged["clientver"] = "20000"
    merged.putAll(params)
    val sortedJoin = merged.keys.sorted().joinToString("") { k -> "$k=${merged[k]}" }
    val key = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt"
    return SdkCryptoUtils.md5Hex("$key$sortedJoin$key")
  }
}
