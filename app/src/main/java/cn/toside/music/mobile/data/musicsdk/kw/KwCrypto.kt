package cn.toside.music.mobile.data.musicsdk.kw

import cn.toside.music.mobile.data.musicsdk.common.SdkCryptoUtils
import org.json.JSONObject
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-JVM cryptography and lyric decryption helpers for Kuwo (`kw`).
 */
object KwCrypto {
  private val YEELION_KEY = "yeelion".toByteArray(StandardCharsets.UTF_8)

  fun objStr2JSON(raw: String): JSONObject {
    val sb = StringBuilder(raw.length + 16)
    var inDouble = false
    var inSingle = false
    var i = 0
    while (i < raw.length) {
      val c = raw[i]
      if (inDouble) {
        sb.append(c)
        if (c == '\\' && i + 1 < raw.length) {
          i++
          sb.append(raw[i])
        } else if (c == '"') {
          inDouble = false
        }
      } else if (inSingle) {
        when (c) {
          '\\' -> {
            if (i + 1 < raw.length) {
              val next = raw[i + 1]
              if (next == '\'') {
                sb.append('\'')
              } else {
                sb.append('\\').append(next)
              }
              i++
            } else {
              sb.append('\\')
            }
          }
          '"' -> sb.append("\\\"")
          '\'' -> {
            var k = i + 1
            while (k < raw.length && raw[k].isWhitespace()) k++
            val nextNonWs = if (k < raw.length) raw[k] else '\u0000'
            if (nextNonWs == ',' || nextNonWs == ':' || nextNonWs == '}' || nextNonWs == ']' || nextNonWs == '\u0000') {
              sb.append('"')
              inSingle = false
            } else {
              sb.append('\'')
            }
          }
          else -> sb.append(c)
        }
      } else {
        when (c) {
          '"' -> {
            inDouble = true
            sb.append('"')
          }
          '\'' -> {
            inSingle = true
            sb.append('"')
          }
          else -> sb.append(c)
        }
      }
      i++
    }
    return JSONObject(sb.toString())
  }

  fun decodeLyricBytes(rawData: ByteArray, isGetLyricx: Boolean): String {
    if (rawData.size < 10) return ""
    val header = String(rawData, 0, 10, StandardCharsets.US_ASCII)
    if (!header.equals("tp=content", ignoreCase = true)) return ""
    var sepIdx = -1
    for (i in 0..rawData.size - 4) {
      if (rawData[i] == 0x0D.toByte() && rawData[i + 1] == 0x0A.toByte() &&
        rawData[i + 2] == 0x0D.toByte() && rawData[i + 3] == 0x0A.toByte()
      ) {
        sepIdx = i
        break
      }
    }
    if (sepIdx < 0) return ""
    val compressed = rawData.copyOfRange(sepIdx + 4, rawData.size)
    val lrcData = SdkCryptoUtils.zlibInflate(compressed)
    val text = String(lrcData, StandardCharsets.UTF_8)
    if (!isGetLyricx) return text

    val bufStr = Base64.getDecoder().decode(text.trim())
    val output = ByteArray(bufStr.size)
    var i = 0
    while (i < bufStr.size) {
      var j = 0
      while (j < YEELION_KEY.size && i < bufStr.size) {
        output[i] = (bufStr[i].toInt() xor YEELION_KEY[j].toInt()).toByte()
        i++
        j++
      }
    }
    return String(output, StandardCharsets.UTF_8)
  }
}

object KwWbdCrypto {
  private val AES_KEY = Base64.getDecoder().decode("cFcnPcf6Kb85RC1y3V6M5A==")
  private const val APP_ID = "y67sprxhhpws"

  fun createSign(data: String, time: Long): String {
    return SdkCryptoUtils.md5Hex("$APP_ID$data$time").uppercase(Locale.US)
  }

  fun buildParam(jsonData: String, time: Long = System.currentTimeMillis()): String {
    val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(AES_KEY, "AES"))
    val encoded = Base64.getEncoder().encodeToString(cipher.doFinal(jsonData.toByteArray(StandardCharsets.UTF_8)))
    val sign = createSign(encoded, time)
    return "data=${SdkCryptoUtils.urlEncode(encoded)}&time=$time&appId=$APP_ID&sign=$sign"
  }

  fun decodeData(base64Result: String): JSONObject {
    // Preserve literal '+' while decoding percent-encoded characters like decodeURIComponent.
    val unescaped = URLDecoder.decode(base64Result.replace("+", "%2B"), "UTF-8")
    val cipherBytes = Base64.getDecoder().decode(unescaped.trim())
    val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(AES_KEY, "AES"))
    val plain = String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
    return JSONObject(plain)
  }
}

object KwLrcTools {
  private val WORD_LINE_RXP = Regex("""^(\[\d{1,2}:.*\d{1,4}])\s*(\S+(?:\s+\S+)*)?\s*$""")
  val TAG_LINE_RXP = Regex("""\[(ver|ti|ar|al|offset|by|kuwo):\s*(\S+(?:\s+\S+)*)\s*]""")
  val WORD_TIME_ALL_RXP = Regex("""<(-?\d+),(-?\d+)(?:,-?\d+)?>""")

  private data class WordInfo(
    var startTime: Int,
    var endTime: Int,
    var timeStr: String,
    var newTimeStr: String? = null,
  )

  fun parse(lrc: String): String {
    val rawLines = lrc.split(Regex("\r\n|\r|\n"))
    var offset = 1
    var offset2 = 1
    var isOk = true
    val lines = ArrayList<String>()
    val tags = ArrayList<String>()

    fun getWordInfo(s1: Int, s2: Int, prevWord: WordInfo?): WordInfo {
      val start = kotlin.math.abs((s1 + s2) / (offset * 2))
      val end = kotlin.math.abs((s1 - s2) / (offset2 * 2)) + start
      if (prevWord != null && start < prevWord.endTime) {
        prevWord.endTime = start
        if (prevWord.startTime > prevWord.endTime) {
          prevWord.startTime = prevWord.endTime
        }
        prevWord.newTimeStr = "<${prevWord.startTime},${prevWord.endTime - prevWord.startTime}>"
      }
      return WordInfo(
        startTime = start,
        endTime = end,
        timeStr = "<$start,${end - start}>",
      )
    }

    for (line in rawLines) {
      if (!isOk) throw IllegalStateException("Invalid kuwo lyric offset")
      if (line.length < 6) continue
      val wm = WORD_LINE_RXP.find(line)
      if (wm != null) {
        val time = wm.groupValues[1]
        var words = wm.groupValues.getOrNull(2).orEmpty()
        val wordMatches = WORD_TIME_ALL_RXP.findAll(words).toList()
        if (wordMatches.isEmpty()) continue
        var prevInfo: WordInfo? = null
        for (m in wordMatches) {
          val a = m.groupValues[1].toIntOrNull() ?: continue
          val b = m.groupValues[2].toIntOrNull() ?: continue
          val info = getWordInfo(a, b, prevInfo)
          words = words.replaceFirst(m.value, info.timeStr)
          prevInfo?.newTimeStr?.let { updated ->
            words = words.replaceFirst(prevInfo!!.timeStr, updated)
          }
          prevInfo = info
        }
        lines.add(time + words)
        continue
      }
      val tm = TAG_LINE_RXP.find(line) ?: continue
      if (tm.groupValues[1] == "kuwo") {
        var content = tm.groupValues[2]
        val bracketIdx = content.indexOf("][")
        if (bracketIdx >= 0) content = content.substring(0, bracketIdx)
        val octalVal = content.toIntOrNull(8)
        if (octalVal == null) {
          isOk = false
          continue
        }
        offset = octalVal / 10
        offset2 = octalVal % 10
        if (offset == 0 || offset2 == 0) isOk = false
      } else {
        tags.add(line)
      }
    }
    if (lines.isEmpty()) return ""
    val body = lines.joinToString("\n")
    return if (tags.isNotEmpty()) "${tags.joinToString("\n")}\n$body" else body
  }
}
