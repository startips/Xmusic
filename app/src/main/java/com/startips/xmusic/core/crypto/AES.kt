package com.startips.xmusic.core.crypto

import java.nio.charset.StandardCharsets
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.min

object AES {
  private fun decodeBase64(data: String): ByteArray =
    Base64.getMimeDecoder().decode(data)

  private fun encodeBase64(data: ByteArray): String =
    Base64.getEncoder().encodeToString(data)

  private fun getCipher(mode: String): Cipher {
    return try {
      Cipher.getInstance(mode)
    } catch (e: java.security.GeneralSecurityException) {
      if (mode.endsWith("PKCS7Padding", ignoreCase = true)) {
        Cipher.getInstance(mode.replace("PKCS7Padding", "PKCS5Padding", ignoreCase = true))
      } else {
        throw e
      }
    }
  }

  fun encrypt(data: ByteArray, key: ByteArray, iv: ByteArray, mode: String): String {
    return try {
      val cipher = getCipher(mode)
      val secretKeySpec = SecretKeySpec(key, "AES")
      val finalIvs = ByteArray(16)
      val len = min(iv.size, 16)
      System.arraycopy(iv, 0, finalIvs, 0, len)
      cipher.init(Cipher.ENCRYPT_MODE, secretKeySpec, IvParameterSpec(finalIvs))
      encodeBase64(cipher.doFinal(data))
    } catch (e: Exception) {
      e.printStackTrace()
      ""
    }
  }

  fun encrypt(data: ByteArray, key: ByteArray, mode: String): String {
    return try {
      val cipher = getCipher(mode)
      val secretKeySpec = SecretKeySpec(key, "AES")
      cipher.init(Cipher.ENCRYPT_MODE, secretKeySpec)
      encodeBase64(cipher.doFinal(data))
    } catch (e: Exception) {
      e.printStackTrace()
      ""
    }
  }

  @JvmStatic
  fun encrypt(data: String, key: String, iv: String, mode: String): String {
    return if (iv.isEmpty()) {
      if (mode.contains("/CBC/", ignoreCase = true)) {
        encrypt(decodeBase64(data), decodeBase64(key), ByteArray(16), mode)
      } else {
        encrypt(decodeBase64(data), decodeBase64(key), mode)
      }
    } else {
      encrypt(decodeBase64(data), decodeBase64(key), decodeBase64(iv), mode)
    }
  }

  fun decrypt(data: ByteArray, key: ByteArray, iv: ByteArray, mode: String): String {
    return try {
      val cipher = getCipher(mode)
      val secretKeySpec = SecretKeySpec(key, "AES")
      val finalIvs = ByteArray(16)
      val len = min(iv.size, 16)
      System.arraycopy(iv, 0, finalIvs, 0, len)
      cipher.init(Cipher.DECRYPT_MODE, secretKeySpec, IvParameterSpec(finalIvs))
      String(cipher.doFinal(data), StandardCharsets.UTF_8)
    } catch (e: Exception) {
      e.printStackTrace()
      ""
    }
  }

  fun decrypt(data: ByteArray, key: ByteArray, mode: String): String {
    return try {
      val cipher = getCipher(mode)
      val secretKeySpec = SecretKeySpec(key, "AES")
      cipher.init(Cipher.DECRYPT_MODE, secretKeySpec)
      String(cipher.doFinal(data), StandardCharsets.UTF_8)
    } catch (e: Exception) {
      e.printStackTrace()
      ""
    }
  }

  @JvmStatic
  fun decrypt(data: String, key: String, iv: String, mode: String): String {
    return if (iv.isEmpty()) {
      if (mode.contains("/CBC/", ignoreCase = true)) {
        decrypt(decodeBase64(data), decodeBase64(key), ByteArray(16), mode)
      } else {
        decrypt(decodeBase64(data), decodeBase64(key), mode)
      }
    } else {
      decrypt(decodeBase64(data), decodeBase64(key), decodeBase64(iv), mode)
    }
  }
}
