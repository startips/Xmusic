package cn.toside.music.mobile.view

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Color
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Process-wide 64x64 Interleaved Gradient Noise (IGN) dither texture shared by
 * native custom views to eliminate 8-bit gradient banding with a single allocation.
 */
internal object DitherNoiseShader {
  @Volatile
  private var cachedShader: BitmapShader? = null
  private val lock = Any()

  private fun fract(v: Double): Double = v - floor(v)

  fun get(): BitmapShader {
    cachedShader?.let { return it }
    synchronized(lock) {
      cachedShader?.let { return it }
      val size = 64
      val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
      val pixels = IntArray(size * size)
      for (y in 0 until size) {
        for (x in 0 until size) {
          val inner = 0.06711056 * x + 0.00583715 * y
          val ign = fract(52.9829189 * fract(inner))
          val bright = ign >= 0.5
          val mag = abs(ign - 0.5) * 2.0
          val alpha = 2 + (mag * 4.0).roundToInt()
          pixels[y * size + x] = if (bright) {
            Color.argb(alpha, 255, 255, 255)
          } else {
            Color.argb(alpha, 0, 0, 0)
          }
        }
      }
      bmp.setPixels(pixels, 0, size, 0, 0, size, size)
      return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also {
        cachedShader = it
      }
    }
  }
}
