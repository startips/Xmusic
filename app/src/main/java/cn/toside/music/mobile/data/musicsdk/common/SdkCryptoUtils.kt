package cn.toside.music.mobile.data.musicsdk.common

import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.zip.Inflater

/**
 * Pure-JVM helpers shared across built-in music platform SDKs.
 */
object SdkCryptoUtils {
  private val HEX_ENTITY_RXP = Regex("&#[xX]([0-9a-fA-F]+);")
  private val DEC_ENTITY_RXP = Regex("&#(\\d+);")

  fun md5Hex(input: String): String = digestHex("MD5", input)

  fun sha1Hex(input: String): String = digestHex("SHA-1", input)

  private fun digestHex(algo: String, input: String): String {
    val bytes = MessageDigest.getInstance(algo).digest(input.toByteArray(StandardCharsets.UTF_8))
    return buildString(bytes.size * 2) {
      for (b in bytes) {
        val v = b.toInt() and 0xFF
        append(Character.forDigit(v ushr 4, 16))
        append(Character.forDigit(v and 0x0F, 16))
      }
    }
  }

  fun zlibInflate(data: ByteArray): ByteArray {
    val inflater = Inflater()
    try {
      inflater.setInput(data)
      val out = ByteArrayOutputStream(data.size * 2)
      val buf = ByteArray(4096)
      while (!inflater.finished()) {
        val count = inflater.inflate(buf)
        if (count == 0) {
          if (inflater.needsInput() || inflater.needsDictionary()) break
        } else {
          out.write(buf, 0, count)
        }
      }
      return out.toByteArray()
    } finally {
      inflater.end()
    }
  }

  fun urlEncode(value: String): String =
    URLEncoder.encode(value, "UTF-8").replace("+", "%20")

  fun decodeHtmlEntities(raw: String): String {
    if (raw.isEmpty() || !raw.contains('&')) return raw
    var s = raw
      .replace("&amp;", "&")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .replace("&quot;", "\"")
      .replace("&#039;", "'")
      .replace("&apos;", "'")
      .replace("&nbsp;", " ")
    s = HEX_ENTITY_RXP.replace(s) { m ->
      val code = m.groupValues[1].toIntOrNull(16)
      if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else m.value
    }
    s = DEC_ENTITY_RXP.replace(s) { m ->
      val code = m.groupValues[1].toIntOrNull()
      if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else m.value
    }
    return s
  }
}
