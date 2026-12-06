package cn.toside.music.mobile.data.musicsdk.wy

import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure Kotlin port of NetEase Cloud Music (`wy`) cryptographic algorithms (`weapi`, `eapi`, `linuxapi`).
 * Uses `java.util.Base64` and `BigInteger` modPow so it runs identically on Android and JVM tests.
 */
object WyCrypto {
  private val IV = "0102030405060708".toByteArray(StandardCharsets.UTF_8)
  private val PRESET_KEY = "0CoJUm6Qyw8W8jud".toByteArray(StandardCharsets.UTF_8)
  private val LINUXAPI_KEY = "rFgB&h#%2?^eDg:Q".toByteArray(StandardCharsets.UTF_8)
  private val EAPI_KEY = "e82ckenh8dichen8".toByteArray(StandardCharsets.UTF_8)
  private const val BASE62 = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
  private const val PUBLIC_KEY_BASE64 =
    "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDgtQn2JZ34ZC28NWYpAUd98iZ37BUrX/aKzmFbt7clFSs6sXqHauqKWqdtLkF2KexO40H1YTX8z2lSgBBOAxLsvaklV8k4cBFK9snQXE9/DDaFt6Rr7iVZMldczhC0JNgTz+SHXT6CBHuX3e9SdB1Ua44oncaTWz7OBGLbCiK45wIDAQAB"

  private val random = SecureRandom()

  private val rsaPublicKey: RSAPublicKey by lazy {
    val keyBytes = Base64.getDecoder().decode(PUBLIC_KEY_BASE64)
    KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(keyBytes)) as RSAPublicKey
  }

  fun createSecretKey(size: Int = 16): String {
    val sb = StringBuilder(size)
    repeat(size) {
      sb.append(BASE62[random.nextInt(BASE62.length)])
    }
    return sb.toString()
  }

  fun weapi(jsonText: String, secretKey: String = createSecretKey(16)): Map<String, String> {
    val firstPassBase64 = aesCbcEncryptBase64(jsonText.toByteArray(StandardCharsets.UTF_8), PRESET_KEY, IV)
    val params = aesCbcEncryptBase64(
      firstPassBase64.toByteArray(StandardCharsets.UTF_8),
      secretKey.toByteArray(StandardCharsets.UTF_8),
      IV,
    )
    val reversedKey = secretKey.toByteArray(StandardCharsets.UTF_8).reversedArray()
    val encSecKey = rsaNoPaddingHex(reversedKey)
    return mapOf(
      "params" to params,
      "encSecKey" to encSecKey,
    )
  }

  fun linuxapi(jsonText: String): Map<String, String> {
    val encrypted = aesEcbEncryptBytes(jsonText.toByteArray(StandardCharsets.UTF_8), LINUXAPI_KEY)
    return mapOf("eparams" to toHex(encrypted, uppercase = true))
  }

  fun eapi(url: String, jsonText: String): Map<String, String> {
    val message = "nobody${url}use${jsonText}md5forencrypt"
    val digest = md5Hex(message)
    val data = "$url-36cd479b6b5-$jsonText-36cd479b6b5-$digest"
    val encrypted = aesEcbEncryptBytes(data.toByteArray(StandardCharsets.UTF_8), EAPI_KEY)
    return mapOf("params" to toHex(encrypted, uppercase = true))
  }

  fun eapiDecrypt(hexCipher: String): String {
    val bytes = fromHex(hexCipher)
    val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(EAPI_KEY, "AES"))
    return String(cipher.doFinal(bytes), StandardCharsets.UTF_8)
  }

  private fun aesCbcEncryptBase64(plain: ByteArray, key: ByteArray, iv: ByteArray): String {
    val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
    return Base64.getEncoder().encodeToString(cipher.doFinal(plain))
  }

  private fun aesEcbEncryptBytes(plain: ByteArray, key: ByteArray): ByteArray {
    val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
    return cipher.doFinal(plain)
  }

  private fun rsaNoPaddingHex(input: ByteArray): String {
    val padded = ByteArray(128)
    val offset = (128 - input.size).coerceAtLeast(0)
    val copyLen = input.size.coerceAtMost(128)
    System.arraycopy(input, 0, padded, offset, copyLen)

    val pub = rsaPublicKey
    val m = BigInteger(1, padded)
    val encrypted = m.modPow(pub.publicExponent, pub.modulus).toByteArray()

    // Strip leading sign byte if present, and left-pad to exact 128-byte RSA block size
    val normalized = ByteArray(128)
    val srcStart = if (encrypted.size > 128 && encrypted[0] == 0.toByte()) 1 else 0
    val srcLen = (encrypted.size - srcStart).coerceAtMost(128)
    System.arraycopy(encrypted, srcStart, normalized, 128 - srcLen, srcLen)
    return toHex(normalized, uppercase = false)
  }

  private fun md5Hex(input: String): String {
    val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(StandardCharsets.UTF_8))
    return toHex(bytes, uppercase = false)
  }

  private fun toHex(bytes: ByteArray, uppercase: Boolean): String {
    val fmt = if (uppercase) "%02X" else "%02x"
    val sb = StringBuilder(bytes.size * 2)
    for (b in bytes) {
      sb.append(String.format(Locale.US, fmt, b))
    }
    return sb.toString()
  }

  private fun fromHex(hex: String): ByteArray {
    val clean = hex.trim()
    val len = clean.length and -2
    val out = ByteArray(len / 2)
    var i = 0
    while (i < len) {
      val hi = Character.digit(clean[i], 16)
      val lo = Character.digit(clean[i + 1], 16)
      require(hi >= 0 && lo >= 0) { "Invalid hex character" }
      out[i / 2] = ((hi shl 4) or lo).toByte()
      i += 2
    }
    return out
  }
}
