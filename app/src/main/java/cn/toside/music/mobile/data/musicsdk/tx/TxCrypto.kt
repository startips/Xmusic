package cn.toside.music.mobile.data.musicsdk.tx

import cn.toside.music.mobile.data.musicsdk.common.SdkCryptoUtils
import java.util.Base64
import java.util.Locale

/**
 * Pure-JVM request signing helper (`zzcSign`) for QQ Music (`tx`).
 */
object TxCrypto {
  private val PART_1_INDEXES = intArrayOf(23, 14, 6, 36, 16, 40, 7, 19)
  private val PART_2_INDEXES = intArrayOf(16, 1, 32, 12, 19, 27, 8, 5)
  private val SCRAMBLE_VALUES = intArrayOf(
    89, 39, 179, 150, 218, 82, 58, 252, 177, 52,
    186, 123, 120, 64, 242, 133, 143, 161, 121, 179,
  )

  fun zzcSign(text: String): String {
    val hash = SdkCryptoUtils.sha1Hex(text)
    val part1 = buildString(PART_1_INDEXES.size) {
      for (idx in PART_1_INDEXES) {
        if (idx in hash.indices) append(hash[idx])
      }
    }
    val part2 = buildString(PART_2_INDEXES.size) {
      for (idx in PART_2_INDEXES) {
        if (idx in hash.indices) append(hash[idx])
      }
    }
    val part3 = ByteArray(SCRAMBLE_VALUES.size) { i ->
      val byteVal = hash.substring(i * 2, i * 2 + 2).toInt(16)
      (SCRAMBLE_VALUES[i] xor byteVal).toByte()
    }
    val b64Part = Base64.getEncoder().encodeToString(part3).replace(Regex("""[\\/+=]"""), "")
    return "zzc$part1$b64Part$part2".lowercase(Locale.US)
  }
}
