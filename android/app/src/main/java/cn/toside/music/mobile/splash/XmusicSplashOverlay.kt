package cn.toside.music.mobile.splash

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.view.WindowCompat
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal object SplashTimingPolicy {
  const val MIN_DISPLAY_MS = 1950L
  const val REDUCED_MOTION_MIN_DISPLAY_MS = 280L
  const val TAP_SKIP_GUARD_MS = 220L
  const val MAX_TIMEOUT_MS = 3800L

  fun computeRemainingHoldMs(
    elapsedMs: Long,
    reducedMotion: Boolean,
    userSkipped: Boolean,
  ): Long {
    if (userSkipped && elapsedMs >= TAP_SKIP_GUARD_MS) return 0L
    val target = if (reducedMotion) REDUCED_MOTION_MIN_DISPLAY_MS else MIN_DISPLAY_MS
    return max(0L, target - elapsedMs)
  }

  /**
   * Smooth S-start + long silky deceleration curve for water emergence (0 -> 1).
   */
  fun emergenceEase(t: Float): Float {
    val u = t.coerceIn(0f, 1f)
    // Cubic Bezier approximation with gentle buoyancy liftoff and weightless settle:
    // Blend smoothstep startup into an emphasized quartic deceleration.
    val smooth = u * u * (3f - 2f * u)
    val decel = 1f - (1f - u).pow(3.4f)
    val blend = (u * 2.2f).coerceIn(0f, 1f)
    return smooth * (1f - blend) + decel * blend
  }
}

/**
 * Coordinates the cold-start-only native splash overlay cleanly across MainActivity and JS readiness.
 */
object XmusicSplashController {
  private val mainHandler = Handler(Looper.getMainLooper())
  private val hasShownInProcess = AtomicBoolean(false)

  private var splashViewRef: WeakReference<XmusicSplashView>? = null
  private var activityRef: WeakReference<Activity>? = null
  private var shownAtUptimeMs: Long = 0L
  private var jsReady = false
  private var userSkipRequested = false
  private var exitStarted = false

  private val pendingDismissRunnable = Runnable { performFadeOut(fast = false) }
  private val safetyTimeoutRunnable = Runnable { requestHide(immediate = false) }

  fun attachIfColdStart(activity: Activity, savedInstanceState: Bundle?) {
    if (savedInstanceState != null) return
    if (!hasShownInProcess.compareAndSet(false, true)) return

    val decor = activity.window?.decorView as? ViewGroup ?: return
    val palette = SplashThemeStore.resolve(activity)

    activity.window?.let { win ->
      WindowCompat.getInsetsController(win, decor).apply {
        isAppearanceLightStatusBars = !palette.isDark
        isAppearanceLightNavigationBars = !palette.isDark
      }
    }

    val view = XmusicSplashView(
      context = activity,
      palette = palette,
      onTapSkip = { requestUserSkip() },
    )
    decor.addView(
      view,
      ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
      ),
    )

    splashViewRef = WeakReference(view)
    activityRef = WeakReference(activity)
    shownAtUptimeMs = SystemClock.uptimeMillis()
    jsReady = false
    userSkipRequested = false
    exitStarted = false

    mainHandler.removeCallbacks(safetyTimeoutRunnable)
    mainHandler.postDelayed(safetyTimeoutRunnable, SplashTimingPolicy.MAX_TIMEOUT_MS)
  }

  fun requestHide(immediate: Boolean = false) {
    mainHandler.post {
      val view = splashViewRef?.get()
      if (view == null) {
        clearCallbacks()
        return@post
      }
      if (immediate) {
        clearCallbacks()
        detachNow(view)
        return@post
      }
      if (exitStarted) return@post
      jsReady = true
      mainHandler.removeCallbacks(safetyTimeoutRunnable)

      val elapsed = SystemClock.uptimeMillis() - shownAtUptimeMs
      val remaining = SplashTimingPolicy.computeRemainingHoldMs(
        elapsedMs = elapsed,
        reducedMotion = isReducedMotion(view.context),
        userSkipped = userSkipRequested,
      )
      mainHandler.removeCallbacks(pendingDismissRunnable)
      if (remaining == 0L) {
        performFadeOut(fast = userSkipRequested)
      } else {
        mainHandler.postDelayed(pendingDismissRunnable, remaining)
      }
    }
  }

  fun requestUserSkip() {
    mainHandler.post {
      if (splashViewRef?.get() == null) return@post
      if (exitStarted) return@post
      val elapsed = SystemClock.uptimeMillis() - shownAtUptimeMs
      if (elapsed < SplashTimingPolicy.TAP_SKIP_GUARD_MS) return@post

      userSkipRequested = true
      if (jsReady) {
        mainHandler.removeCallbacks(pendingDismissRunnable)
        performFadeOut(fast = true)
      }
    }
  }

  fun onActivityDestroyed(activity: Activity) {
    if (activityRef?.get() === activity) {
      clearCallbacks()
      splashViewRef?.get()?.let { detachNow(it) }
      activityRef = null
    }
  }

  private fun performFadeOut(fast: Boolean) {
    if (exitStarted) return
    val view = splashViewRef?.get() ?: return
    exitStarted = true
    clearCallbacks()
    val reduced = isReducedMotion(view.context)
    view.startExitTransition(reduced = reduced, fast = fast) {
      detachNow(view)
    }
  }

  private fun detachNow(view: View) {
    clearCallbacks()
    (view.parent as? ViewGroup)?.removeView(view)
    if (splashViewRef?.get() === view) {
      splashViewRef = null
    }
  }

  private fun clearCallbacks() {
    mainHandler.removeCallbacks(pendingDismissRunnable)
    mainHandler.removeCallbacks(safetyTimeoutRunnable)
  }

  private fun isReducedMotion(context: Context): Boolean {
    return try {
      Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (_: Exception) {
      false
    }
  }
}

/**
 * Hardware-accelerated "Sonic Horizon" water-emergence cold-start splash view.
 *
 * Renders a serene Material 3 Expressive acoustic horizon where the layered three-tone
 * Xmusic vector emblem rises cleanly from beneath a live undulating water surface,
 * casting perspective ripples and a real-time shimmering water reflection.
 */
private class XmusicSplashView(
  context: Context,
  private val palette: SplashPalette,
  private val onTapSkip: () -> Unit,
) : View(context) {

  companion object {
    private const val EXIT_DURATION_MS = 360f
    private const val FAST_EXIT_DURATION_MS = 220f
    private const val REDUCED_EXIT_DURATION_MS = 120f
    private const val WORDMARK_TEXT = "Xmusic"

    // Exact raw bounding metrics of ic_launcher_foreground vector paths
    private const val RAW_CENTER_X = 53.68f
    private const val RAW_CENTER_Y = 54.16f
    private const val RAW_WIDTH = 54.46f
    private const val RAW_HEIGHT = 58.55f

    private const val WAVE_SEGMENTS = 36
    private const val REFLECTION_STRIPS = 30
    private const val REFLECTION_SCALE_Y = 0.62f

    private val RIPPLE_STARTS_MS = floatArrayOf(320f, 660f, 1060f)
    private const val RIPPLE_DURATION_MS = 1650f
    private const val TWO_PI = (PI * 2.0).toFloat()

    @Volatile
    private var sNoiseShader: BitmapShader? = null
    private val noiseLock = Any()

    private fun fract(v: Double): Double = v - floor(v)

    private fun ensureNoiseShader() {
      if (sNoiseShader != null) return
      synchronized(noiseLock) {
        if (sNoiseShader != null) return
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
          for (x in 0 until size) {
            val inner = 0.06711056 * x + 0.00583715 * y
            val ign = fract(52.9829189 * fract(inner))
            val bright = ign >= 0.5
            val mag = abs(ign - 0.5) * 2.0
            val alpha = 2 + (mag * 3.0).roundToInt()
            pixels[y * size + x] = if (bright) {
              Color.argb(alpha, 255, 255, 255)
            } else {
              Color.argb(alpha, 0, 0, 0)
            }
          }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        sNoiseShader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
      }
    }

    private fun withAlpha(color: Int, alphaFraction: Float): Int {
      val a = (255f * alphaFraction.coerceIn(0f, 1f)).roundToInt()
      return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun blendColor(from: Int, to: Int, ratio: Float): Int {
      val p = ratio.coerceIn(0f, 1f)
      val inv = 1f - p
      val r = (Color.red(from) * inv + Color.red(to) * p).roundToInt().coerceIn(0, 255)
      val g = (Color.green(from) * inv + Color.green(to) * p).roundToInt().coerceIn(0, 255)
      val b = (Color.blue(from) * inv + Color.blue(to) * p).roundToInt().coerceIn(0, 255)
      return Color.argb(255, r, g, b)
    }

    private fun easeOutCubic(t: Float): Float {
      val inv = 1f - t.coerceIn(0f, 1f)
      return 1f - inv * inv * inv
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
      val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
      return t * t * (3f - 2f * t)
    }

    /**
     * Exact three-layer Xmusic brand paths matching ic_launcher_foreground.xml.
     */
    private fun buildRawEmblemPaths(): Triple<Path, Path, Path> {
      val leftBar = Path().apply {
        moveTo(28.20f, 33.22f)
        cubicTo(26.45f, 31.34f, 26.55f, 28.40f, 28.42f, 26.64f)
        cubicTo(30.30f, 24.89f, 33.24f, 24.99f, 35.00f, 26.87f)
        lineTo(69.72f, 64.00f)
        cubicTo(68.16f, 64.39f, 66.64f, 65.00f, 65.22f, 65.80f)
        cubicTo(63.80f, 66.60f, 62.50f, 67.58f, 61.38f, 68.70f)
        close()
      }
      val rightNote = Path().apply {
        moveTo(28.20f, 74.78f)
        lineTo(73.04f, 26.83f)
        cubicTo(74.31f, 25.47f, 76.29f, 25.02f, 78.03f, 25.71f)
        cubicTo(79.77f, 26.39f, 80.91f, 28.07f, 80.91f, 29.94f)
        lineTo(80.91f, 72.76f)
        cubicTo(80.91f, 75.14f, 79.50f, 77.72f, 77.09f, 79.77f)
        cubicTo(74.68f, 81.82f, 71.53f, 83.11f, 68.53f, 83.27f)
        cubicTo(65.54f, 83.44f, 63.04f, 82.45f, 61.74f, 80.61f)
        cubicTo(60.43f, 78.76f, 60.48f, 76.25f, 61.86f, 73.80f)
        cubicTo(63.24f, 71.34f, 65.80f, 69.21f, 68.81f, 68.01f)
        cubicTo(71.82f, 66.82f, 74.95f, 66.68f, 77.31f, 67.65f)
        lineTo(77.31f, 41.45f)
        cubicTo(77.31f, 40.55f, 76.76f, 39.74f, 75.92f, 39.41f)
        cubicTo(75.08f, 39.08f, 74.12f, 39.29f, 73.50f, 39.95f)
        lineTo(35.00f, 81.13f)
        cubicTo(33.24f, 83.01f, 30.30f, 83.11f, 28.42f, 81.36f)
        cubicTo(26.55f, 79.60f, 26.45f, 76.66f, 28.20f, 74.78f)
        close()
      }
      val overlapDiamond = Path().apply {
        moveTo(54.00f, 47.19f)
        lineTo(60.37f, 54.00f)
        lineTo(54.00f, 60.81f)
        lineTo(47.63f, 54.00f)
        close()
      }
      return Triple(leftBar, rightNote, overlapDiamond)
    }
  }

  private val density = resources.displayMetrics.density

  private fun spToPx(sp: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)

  // Three-layer brand colors derived faithfully for both default Xmusic emerald and custom M3 seeds
  private val emblemLeftColor: Int
  private val emblemRightColor: Int
  private val emblemOverlapColor: Int

  // Background, fluid orbs, horizon & water paints (all pre-allocated for zero-GC onDraw)
  private val skyPaint = Paint(Paint.DITHER_FLAG)
  private val orbPaints = Array(2) { Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG) }
  private val orbShaders = arrayOfNulls<RadialGradient>(2)
  private val horizonGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
  private var horizonGlowShader: RadialGradient? = null
  private val heroGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
  private var heroGlowShader: RadialGradient? = null
  private val shaderMatrix = Matrix()
  private val noisePaint = Paint(Paint.DITHER_FLAG)

  private val backWaterPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
    style = Paint.Style.FILL
  }
  private val waterFillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
    style = Paint.Style.FILL
  }
  private val meniscusGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeWidth = 5.5f * density
  }
  private val meniscusLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeWidth = 1.35f * density
  }
  private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
  }
  private val rippleRect = RectF()

  // Reusable water clip & stroke paths
  private val backWaterPath = Path()
  private val frontWaterFillPath = Path()
  private val aboveWaterClipPath = Path()
  private val waterLinePath = Path()
  private val waveYs = FloatArray(WAVE_SEGMENTS + 1)

  // Three-layer vector emblem paths (transformed on size change to exact emblem pixel scale)
  private val rawEmblemPaths = buildRawEmblemPaths()
  private val scaledLeftPath = Path()
  private val scaledRightPath = Path()
  private val scaledOverlapPath = Path()
  private val emblemLeftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val emblemRightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val emblemOverlapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private var sheenShader: LinearGradient? = null
  private val emblemUnionPath = Path()

  // Cached emblem bitmaps for zero-GC submerged refraction & multi-strip shimmering reflection
  private var emblemBitmap: Bitmap? = null
  private var emblemFlippedBitmap: Bitmap? = null
  private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
  private val srcRect = Rect()
  private val dstRectF = RectF()

  // Minimalist brand wordmark
  private val wordmarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = palette.onSurfaceColor
    textAlign = Paint.Align.CENTER
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
  }

  // Layout metrics updated in onSizeChanged
  private var emblemW = 0f
  private var emblemH = 0f
  private var waterBaseY = 0f
  private var hoverGapPx = 0f
  private var isLandscape = false

  private val startUptimeMs = SystemClock.uptimeMillis()
  private var isExiting = false
  private var exitStartMs = 0L
  private var onExitEnd: (() -> Unit)? = null
  private var exitDurationMs = EXIT_DURATION_MS

  init {
    isClickable = true
    isFocusable = true
    ensureNoiseShader()
    sNoiseShader?.let { noisePaint.shader = it }

    if (!palette.isCustomSeed) {
      if (palette.isDark) {
        emblemLeftColor = 0xFF39DC98.toInt()
        emblemRightColor = 0xFF159A82.toInt()
        emblemOverlapColor = 0xFF075D4E.toInt()
      } else {
        emblemLeftColor = 0xFF29CA87.toInt()
        emblemRightColor = 0xFF0B7665.toInt()
        emblemOverlapColor = 0xFF024F3F.toInt()
      }
    } else {
      if (palette.isDark) {
        emblemLeftColor = blendColor(palette.primaryColor, Color.WHITE, 0.18f)
        emblemRightColor = blendColor(palette.primaryColor, Color.BLACK, 0.24f)
        emblemOverlapColor = blendColor(palette.primaryColor, Color.BLACK, 0.52f)
      } else {
        emblemLeftColor = blendColor(palette.primaryColor, Color.WHITE, 0.24f)
        emblemRightColor = blendColor(palette.primaryColor, Color.BLACK, 0.16f)
        emblemOverlapColor = blendColor(palette.primaryColor, Color.BLACK, 0.42f)
      }
    }

    emblemLeftPaint.color = emblemLeftColor
    emblemRightPaint.color = emblemRightColor
    emblemOverlapPaint.color = emblemOverlapColor

    buildOrbShader(0, palette.primaryColor, if (palette.isDark) 0.16f else 0.12f)
    buildOrbShader(1, palette.tertiaryColor, if (palette.isDark) 0.13f else 0.09f)
    buildHorizonGlowShader()
    buildHeroGlowShader()
  }

  private fun buildOrbShader(idx: Int, baseColor: Int, peakAlpha: Float) {
    val stops = floatArrayOf(0f, 0.36f, 0.72f, 1f)
    val falloff = floatArrayOf(1f, 0.58f, 0.18f, 0f)
    val colors = IntArray(4) { s -> withAlpha(baseColor, peakAlpha * falloff[s]) }
    val grad = RadialGradient(0f, 0f, 1f, colors, stops, Shader.TileMode.CLAMP)
    orbShaders[idx] = grad
    orbPaints[idx].shader = grad
  }

  private fun buildHorizonGlowShader() {
    val stops = floatArrayOf(0f, 0.42f, 0.78f, 1f)
    val peak = if (palette.isDark) 0.28f else 0.18f
    val colors = intArrayOf(
      withAlpha(palette.primaryColor, peak),
      withAlpha(palette.secondaryColor, peak * 0.48f),
      withAlpha(palette.tertiaryColor, peak * 0.12f),
      Color.TRANSPARENT,
    )
    val grad = RadialGradient(0f, 0f, 1f, colors, stops, Shader.TileMode.CLAMP)
    horizonGlowShader = grad
    horizonGlowPaint.shader = grad
  }

  private fun buildHeroGlowShader() {
    val stops = floatArrayOf(0f, 0.48f, 1f)
    val peak = if (palette.isDark) 0.22f else 0.12f
    val colors = intArrayOf(
      withAlpha(emblemLeftColor, peak),
      withAlpha(palette.primaryColor, peak * 0.32f),
      Color.TRANSPARENT,
    )
    val grad = RadialGradient(0f, 0f, 1f, colors, stops, Shader.TileMode.CLAMP)
    heroGlowShader = grad
    heroGlowPaint.shader = grad
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w, h, oldw, oldh)
    if (w <= 0 || h <= 0) return

    val wf = w.toFloat()
    val hf = h.toFloat()
    isLandscape = wf > hf
    val minDim = min(wf, hf)

    waterBaseY = hf * (if (isLandscape) 0.56f else 0.54f)
    emblemH = if (isLandscape) {
      (minDim * 0.22f).coerceIn(74f * density, 90f * density)
    } else {
      (minDim * 0.265f).coerceIn(92f * density, 114f * density)
    }
    emblemW = emblemH * (RAW_WIDTH / RAW_HEIGHT)
    hoverGapPx = (if (isLandscape) 10f else 15f) * density
    wordmarkPaint.textSize = spToPx(if (isLandscape) 20f else 23.5f)

    // Sky vertical backdrop gradient
    val zenithColor = if (palette.isDark) {
      blendColor(palette.backgroundColor, Color.BLACK, 0.22f)
    } else {
      blendColor(palette.backgroundColor, Color.WHITE, 0.35f)
    }
    val horizonSkyColor = if (palette.isDark) {
      blendColor(palette.backgroundColor, palette.secondaryColor, 0.10f)
    } else {
      blendColor(palette.backgroundColor, palette.primaryColor, 0.06f)
    }
    skyPaint.shader = LinearGradient(
      0f,
      0f,
      0f,
      waterBaseY,
      intArrayOf(zenithColor, palette.backgroundColor, horizonSkyColor),
      floatArrayOf(0f, 0.62f, 1f),
      Shader.TileMode.CLAMP,
    )

    // Deep water basin vertical gradient
    val waterTopColor = if (palette.isDark) {
      blendColor(palette.backgroundColor, palette.secondaryColor, 0.19f)
    } else {
      blendColor(palette.backgroundColor, palette.primaryColor, 0.13f)
    }
    val waterMidColor = if (palette.isDark) {
      blendColor(palette.backgroundColor, palette.secondaryColor, 0.08f)
    } else {
      blendColor(palette.backgroundColor, palette.secondaryColor, 0.07f)
    }
    val waterBottomColor = if (palette.isDark) {
      blendColor(palette.backgroundColor, Color.BLACK, 0.36f)
    } else {
      blendColor(palette.backgroundColor, palette.backgroundColor, 0f)
    }
    waterFillPaint.shader = LinearGradient(
      0f,
      waterBaseY - 6f * density,
      0f,
      hf,
      intArrayOf(waterTopColor, waterMidColor, waterBottomColor),
      floatArrayOf(0f, 0.32f, 1f),
      Shader.TileMode.CLAMP,
    )

    backWaterPaint.color = withAlpha(
      if (palette.isDark) palette.primaryColor else palette.secondaryColor,
      if (palette.isDark) 0.11f else 0.075f,
    )

    // Meniscus highlight gradients centered beneath the hero emblem
    val meniscusColor = if (palette.isDark) {
      blendColor(palette.primaryColor, Color.WHITE, 0.45f)
    } else {
      blendColor(palette.primaryColor, Color.WHITE, 0.25f)
    }
    meniscusLinePaint.shader = LinearGradient(
      0f,
      0f,
      wf,
      0f,
      intArrayOf(
        Color.TRANSPARENT,
        withAlpha(meniscusColor, if (palette.isDark) 0.16f else 0.14f),
        withAlpha(meniscusColor, if (palette.isDark) 0.72f else 0.56f),
        withAlpha(meniscusColor, if (palette.isDark) 0.16f else 0.14f),
        Color.TRANSPARENT,
      ),
      floatArrayOf(0.02f, 0.24f, 0.50f, 0.76f, 0.98f),
      Shader.TileMode.CLAMP,
    )
    meniscusGlowPaint.shader = LinearGradient(
      0f,
      0f,
      wf,
      0f,
      intArrayOf(
        Color.TRANSPARENT,
        withAlpha(palette.primaryColor, if (palette.isDark) 0.22f else 0.14f),
        Color.TRANSPARENT,
      ),
      floatArrayOf(0.14f, 0.50f, 0.86f),
      Shader.TileMode.CLAMP,
    )

    // Build scaled vector paths centered at (0, 0)
    val scale = emblemH / RAW_HEIGHT
    val m = Matrix().apply {
      postTranslate(-RAW_CENTER_X, -RAW_CENTER_Y)
      postScale(scale, scale)
    }
    scaledLeftPath.set(rawEmblemPaths.first)
    scaledLeftPath.transform(m)
    scaledRightPath.set(rawEmblemPaths.second)
    scaledRightPath.transform(m)
    scaledOverlapPath.set(rawEmblemPaths.third)
    scaledOverlapPath.transform(m)

    emblemUnionPath.reset()
    emblemUnionPath.addPath(scaledLeftPath)
    emblemUnionPath.addPath(scaledRightPath)

    // Soft diagonal sheen shader for post-emergence specular sweep
    sheenShader = LinearGradient(
      -emblemW * 0.5f,
      -emblemH * 0.5f,
      emblemW * 0.5f,
      emblemH * 0.5f,
      intArrayOf(
        Color.TRANSPARENT,
        withAlpha(Color.WHITE, if (palette.isDark) 0.26f else 0.34f),
        Color.TRANSPARENT,
      ),
      floatArrayOf(0.32f, 0.50f, 0.68f),
      Shader.TileMode.CLAMP,
    )
    sheenPaint.shader = sheenShader

    rebuildEmblemBitmaps()
  }

  private fun rebuildEmblemBitmaps() {
    recycleEmblemBitmaps()
    val bw = max(1, (emblemW + 4f * density).roundToInt())
    val bh = max(1, (emblemH + 4f * density).roundToInt())

    val upright = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
    val c1 = Canvas(upright)
    c1.translate(bw * 0.5f, bh * 0.5f)
    c1.drawPath(scaledLeftPath, emblemLeftPaint)
    c1.drawPath(scaledRightPath, emblemRightPaint)
    c1.drawPath(scaledOverlapPath, emblemOverlapPaint)
    emblemBitmap = upright

    val flipped = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
    val c2 = Canvas(flipped)
    c2.translate(bw * 0.5f, bh * 0.5f)
    c2.scale(1f, -1f)
    c2.drawPath(scaledLeftPath, emblemLeftPaint)
    c2.drawPath(scaledRightPath, emblemRightPaint)
    c2.drawPath(scaledOverlapPath, emblemOverlapPaint)
    emblemFlippedBitmap = flipped
  }

  private fun recycleEmblemBitmaps() {
    emblemBitmap?.recycle()
    emblemBitmap = null
    emblemFlippedBitmap?.recycle()
    emblemFlippedBitmap = null
  }

  override fun onDetachedFromWindow() {
    recycleEmblemBitmaps()
    super.onDetachedFromWindow()
  }

  override fun onTouchEvent(event: MotionEvent): Boolean {
    if (event.actionMasked == MotionEvent.ACTION_UP && !isExiting) {
      performClick()
      onTapSkip()
      return true
    }
    return true
  }

  override fun performClick(): Boolean {
    return super.performClick()
  }

  fun startExitTransition(reduced: Boolean, fast: Boolean, onEnd: () -> Unit) {
    if (isExiting) return
    isExiting = true
    onExitEnd = onEnd
    exitDurationMs = when {
      reduced -> REDUCED_EXIT_DURATION_MS
      fast -> FAST_EXIT_DURATION_MS
      else -> EXIT_DURATION_MS
    }
    exitStartMs = SystemClock.uptimeMillis()
    invalidate()
  }

  private fun sampleWaterY(baseY: Float, u: Float, tSec: Float, ampPx: Float, phaseShift: Float): Float {
    val w1 = sin(u * TWO_PI * 1.30f - tSec * 1.40f + phaseShift)
    val w2 = sin(u * TWO_PI * 2.55f + tSec * 1.85f + phaseShift * 1.65f) * 0.38f
    val d = (u - 0.5f) * 3.1f
    val centerWeight = 0.52f + 0.48f * exp(-(d * d))
    return baseY + (w1 + w2) * ampPx * centerWeight
  }

  private fun updateWaterPaths(w: Float, h: Float, baseY: Float, tSec: Float, ampPx: Float) {
    val stepX = w / WAVE_SEGMENTS

    // Back gentle wave layer (subtle parallax depth)
    backWaterPath.reset()
    val backBaseY = baseY - 3.0f * density
    val backAmp = ampPx * 0.72f
    for (i in 0..WAVE_SEGMENTS) {
      val u = i.toFloat() / WAVE_SEGMENTS
      val x = i * stepX
      val y = sampleWaterY(backBaseY, u, tSec * 0.82f, backAmp, 1.95f)
      if (i == 0) backWaterPath.moveTo(x, y) else backWaterPath.lineTo(x, y)
    }
    backWaterPath.lineTo(w, h)
    backWaterPath.lineTo(0f, h)
    backWaterPath.close()

    // Front primary acoustic water surface
    waterLinePath.reset()
    frontWaterFillPath.reset()
    aboveWaterClipPath.reset()
    for (i in 0..WAVE_SEGMENTS) {
      val u = i.toFloat() / WAVE_SEGMENTS
      val x = i * stepX
      val y = sampleWaterY(baseY, u, tSec, ampPx, 0f)
      waveYs[i] = y
      if (i == 0) {
        waterLinePath.moveTo(x, y)
        frontWaterFillPath.moveTo(x, y)
        aboveWaterClipPath.moveTo(0f, 0f)
        aboveWaterClipPath.lineTo(w, 0f)
      } else {
        waterLinePath.lineTo(x, y)
        frontWaterFillPath.lineTo(x, y)
      }
    }
    frontWaterFillPath.lineTo(w, h)
    frontWaterFillPath.lineTo(0f, h)
    frontWaterFillPath.close()

    // Above-water clip polygon bounded cleanly at the bottom by the live wave contour
    for (i in WAVE_SEGMENTS downTo 0) {
      aboveWaterClipPath.lineTo(i * stepX, waveYs[i])
    }
    aboveWaterClipPath.close()
  }

  override fun onDraw(canvas: Canvas) {
    val w = width.toFloat()
    val h = height.toFloat()
    if (w <= 0f || h <= 0f) return

    val now = SystemClock.uptimeMillis()
    val elapsedMs = (now - startUptimeMs).toFloat()
    val tSec = elapsedMs / 1000f

    var overlayAlpha = 1f
    var exitScale = 1f
    var exitWaterDrop = 0f
    if (isExiting) {
      val ep = ((now - exitStartMs) / exitDurationMs).coerceIn(0f, 1f)
      val eased = easeOutCubic(ep)
      overlayAlpha = 1f - eased
      exitScale = 1f + 0.032f * eased
      exitWaterDrop = 14f * density * eased
      if (ep >= 1f) {
        val cb = onExitEnd
        onExitEnd = null
        cb?.invoke()
        return
      }
    }

    val saveLayerCount = if (overlayAlpha < 0.999f) {
      canvas.saveLayerAlpha(0f, 0f, w, h, (overlayAlpha * 255f).roundToInt().coerceIn(0, 255))
    } else {
      canvas.save()
    }

    val cx = w * 0.5f
    val currentWaterY = waterBaseY + exitWaterDrop

    // Scene awaken & emergence animation curves
    val sceneAwaken = easeOutCubic((elapsedMs / 360f).coerceIn(0f, 1f))
    val emergeRaw = ((elapsedMs - 170f) / 1180f).coerceIn(0f, 1f)
    val emergeP = SplashTimingPolicy.emergenceEase(emergeRaw)
    val floatWeight = smoothstep(0.68f, 1.0f, emergeRaw)
    val gentleFloatPx = -2.0f * density * sin((tSec - 1.15f) * 2.1f) * floatWeight

    val startCy = currentWaterY + emblemH * 0.58f
    val restCy = currentWaterY - hoverGapPx - emblemH * 0.5f
    val currentCy = startCy + (restCy - startCy) * emergeP + gentleFloatPx
    val emblemTop = currentCy - emblemH * 0.5f
    val emblemBottom = currentCy + emblemH * 0.5f

    // Wave amplitude swells gently as the logo breaches the water surface, then settles calm
    val breachBell = exp(-((elapsedMs - 640f) / 340f).let { it * it })
    val waveAmpPx = (1.85f + 2.35f * breachBell) * density
    updateWaterPaths(w, h, currentWaterY, tSec, waveAmpPx)

    // 1. Sky dome + soft drifting fluid mesh orbs
    canvas.drawRect(0f, 0f, w, h, skyPaint)
    val maxDim = max(w, h)
    drawOrb(
      canvas,
      0,
      w,
      h,
      w * (0.24f + 0.035f * sin(tSec * 0.85f)),
      currentWaterY * (0.42f + 0.04f * sin(tSec * 0.65f + 0.9f)),
      maxDim * 0.56f,
      sceneAwaken,
    )
    drawOrb(
      canvas,
      1,
      w,
      h,
      w * (0.78f - 0.035f * sin(tSec * 0.72f + 1.5f)),
      h * (0.74f - 0.03f * sin(tSec * 0.78f + 2.2f)),
      maxDim * 0.58f,
      sceneAwaken,
    )

    canvas.save()
    canvas.scale(exitScale, exitScale, cx, currentWaterY - emblemH * 0.25f)

    // 2. Horizon aura & luminous backlight behind rising emblem
    val auraAlpha = sceneAwaken * (0.45f + 0.55f * smoothstep(0.05f, 0.85f, emergeP))
    drawEllipticalShader(
      canvas,
      horizonGlowShader,
      horizonGlowPaint,
      cx,
      currentWaterY,
      w * 0.66f,
      emblemH * 0.58f,
      auraAlpha,
    )
    val heroGlowAlpha = smoothstep(0.18f, 0.95f, emergeP)
    if (heroGlowAlpha > 0.01f) {
      drawEllipticalShader(
        canvas,
        heroGlowShader,
        heroGlowPaint,
        cx,
        min(currentCy, currentWaterY - emblemH * 0.1f),
        emblemW * 1.38f,
        emblemH * 1.24f,
        heroGlowAlpha,
      )
    }

    // 3. Water basin (back parallax wave + deep main water gradient)
    val waterRevealAlpha = (255f * sceneAwaken).roundToInt().coerceIn(0, 255)
    backWaterPaint.alpha = (
      (if (palette.isDark) 0.11f else 0.075f) * 255f * sceneAwaken
      ).roundToInt().coerceIn(0, 255)
    canvas.drawPath(backWaterPath, backWaterPaint)
    waterFillPaint.alpha = waterRevealAlpha
    canvas.drawPath(frontWaterFillPath, waterFillPaint)

    // 4. Submerged portion of emblem visible faintly through translucent water while rising
    val bmp = emblemBitmap
    if (bmp != null && emblemBottom > currentWaterY - 4f * density) {
      val submergedFraction = ((emblemBottom - currentWaterY) / emblemH).coerceIn(0f, 1f)
      val subAlpha = (if (palette.isDark) 0.24f else 0.17f) * sceneAwaken * smoothstep(0f, 0.25f, submergedFraction)
      if (subAlpha > 0.006f) {
        canvas.save()
        canvas.clipPath(frontWaterFillPath)
        val refractShift = sin(tSec * 4.2f) * 1.3f * density * submergedFraction
        val halfBw = bmp.width * 0.5f
        val halfBh = bmp.height * 0.5f
        bitmapPaint.alpha = (subAlpha * 255f).roundToInt().coerceIn(0, 255)
        dstRectF.set(
          cx - halfBw + refractShift,
          currentCy - halfBh,
          cx + halfBw + refractShift,
          currentCy + halfBh,
        )
        canvas.drawBitmap(bmp, null, dstRectF, bitmapPaint)
        canvas.restore()
      }
    }

    // 5. Real-time multi-strip shimmering water reflection below the waterline
    val flippedBmp = emblemFlippedBitmap
    if (flippedBmp != null && emblemTop < currentWaterY) {
      drawWaterReflection(
        canvas = canvas,
        flippedBmp = flippedBmp,
        cx = cx,
        waterY = currentWaterY,
        emblemTop = emblemTop,
        emblemBottom = emblemBottom,
        tSec = tSec,
        breachBoost = breachBell,
        reveal = sceneAwaken,
      )
    }

    // 6. Perspective elliptical water ripples sweeping wide across the lake surface
    drawPerspectiveRipples(canvas, cx, currentWaterY, w, elapsedMs)

    // 7. Luminous meniscus highlight right along the dynamic water crest
    val meniscusAlpha = (sceneAwaken * (0.55f + 0.45f * breachBell)).coerceIn(0f, 1f)
    meniscusGlowPaint.alpha = (meniscusAlpha * 255f).roundToInt().coerceIn(0, 255)
    meniscusLinePaint.alpha = (meniscusAlpha * 255f).roundToInt().coerceIn(0, 255)
    canvas.drawPath(waterLinePath, meniscusGlowPaint)
    canvas.drawPath(waterLinePath, meniscusLinePaint)

    // 8. Above-water crisp vector Hero Emblem (cleanly clipped by the undulating waterline)
    if (emblemTop < currentWaterY + 4f * density) {
      canvas.save()
      canvas.clipPath(aboveWaterClipPath)
      canvas.translate(cx, currentCy)

      // Subtle depth scale as emblem breaks free into the air (0.96 -> 1.00)
      val emergeScale = 0.955f + 0.045f * emergeP
      canvas.scale(emergeScale, emergeScale)

      canvas.drawPath(scaledLeftPath, emblemLeftPaint)
      canvas.drawPath(scaledRightPath, emblemRightPaint)
      canvas.drawPath(scaledOverlapPath, emblemOverlapPaint)

      // Whisper-subtle specular light sheen gliding once across the newly emerged emblem
      val sheenP = ((elapsedMs - 920f) / 680f).coerceIn(0f, 1f)
      if (sheenP > 0.001f && sheenP < 0.999f && sheenShader != null) {
        canvas.save()
        canvas.clipPath(emblemUnionPath)
        val travel = (-1.15f + 2.30f * easeOutCubic(sheenP)) * emblemW
        shaderMatrix.setTranslate(travel, travel * 0.45f)
        sheenShader!!.setLocalMatrix(shaderMatrix)
        val sheenEnvelope = sin(sheenP * PI.toFloat())
        sheenPaint.alpha = (sheenEnvelope * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawRect(-emblemW * 0.6f, -emblemH * 0.6f, emblemW * 0.6f, emblemH * 0.6f, sheenPaint)
        canvas.restore()
      }

      canvas.restore()
    }

    // 9. Minimalist architectural wordmark ("Xmusic") below reflection
    val wordP = easeOutCubic(((elapsedMs - 880f) / 580f).coerceIn(0f, 1f))
    if (wordP > 0.005f) {
      val reflectionFoot = currentWaterY + hoverGapPx * REFLECTION_SCALE_Y + emblemH * REFLECTION_SCALE_Y
      val rawWordY = reflectionFoot + (if (isLandscape) 24f else 46f) * density
      val maxSafeWordY = h - (if (isLandscape) 30f else 68f) * density
      val wordBaseY = min(rawWordY, maxSafeWordY)
      val yDrift = (10f * density) * (1f - wordP)
      wordmarkPaint.letterSpacing = 0.14f + 0.09f * wordP
      val maxAlpha = if (palette.isDark) 0.92f else 0.86f
      wordmarkPaint.alpha = (255f * maxAlpha * wordP).roundToInt().coerceIn(0, 255)
      val fm = wordmarkPaint.fontMetrics
      val baseline = wordBaseY + yDrift - (fm.ascent + fm.descent) * 0.5f
      canvas.drawText(WORDMARK_TEXT, cx, baseline, wordmarkPaint)
    }

    canvas.restore() // exitScale

    // Full-screen IGN micro-dither prevents gradient banding on dark OLED panels
    if (sNoiseShader != null) {
      canvas.drawRect(0f, 0f, w, h, noisePaint)
    }

    canvas.restoreToCount(saveLayerCount)

    if (isAttachedToWindow) {
      postInvalidateOnAnimation()
    }
  }

  private fun drawWaterReflection(
    canvas: Canvas,
    flippedBmp: Bitmap,
    cx: Float,
    waterY: Float,
    emblemTop: Float,
    emblemBottom: Float,
    tSec: Float,
    breachBoost: Float,
    reveal: Float,
  ) {
    val bmpW = flippedBmp.width
    val bmpH = flippedBmp.height
    if (bmpW <= 0 || bmpH <= 0) return

    // Mirror vertical mapping: reflection of emblemBottom sits closest to waterY
    val padHalfY = (bmpH - emblemH) * 0.5f
    val refTop = waterY + (waterY - (emblemBottom + padHalfY)) * REFLECTION_SCALE_Y
    val refBottom = waterY + (waterY - (emblemTop - padHalfY)) * REFLECTION_SCALE_Y
    val refHeight = refBottom - refTop
    if (refHeight <= 1f) return

    val baseRefAlpha = (if (palette.isDark) 0.34f else 0.24f) * reveal
    val maxRippleDx = (2.1f + 2.2f * breachBoost) * density
    val stripSrcH = bmpH.toFloat() / REFLECTION_STRIPS
    val stripDstH = refHeight / REFLECTION_STRIPS
    val maxFadeDepth = emblemH * REFLECTION_SCALE_Y * 1.18f

    canvas.save()
    canvas.clipPath(frontWaterFillPath)
    for (i in 0 until REFLECTION_STRIPS) {
      val dstTop = refTop + i * stripDstH
      val dstBottom = dstTop + stripDstH + 0.6f
      if (dstBottom < waterY - 2f * density) continue

      val stripCenterY = (dstTop + dstBottom) * 0.5f
      val depthBelowWater = max(0f, stripCenterY - waterY)
      val depthNorm = (depthBelowWater / maxFadeDepth).coerceIn(0f, 1f)
      val alpha = baseRefAlpha * (1f - depthNorm).pow(1.65f)
      if (alpha < 0.005f) continue

      val waveDx = sin(tSec * 3.5f - i * 0.52f) * maxRippleDx * (0.28f + 0.72f * depthNorm)
      val srcTop = (i * stripSrcH).roundToInt().coerceIn(0, bmpH - 1)
      val srcBottom = ((i + 1) * stripSrcH).roundToInt().coerceIn(srcTop + 1, bmpH)
      srcRect.set(0, srcTop, bmpW, srcBottom)

      val halfW = bmpW * 0.5f * (1f + 0.035f * depthNorm)
      dstRectF.set(
        cx - halfW + waveDx,
        dstTop,
        cx + halfW + waveDx,
        dstBottom,
      )
      bitmapPaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
      canvas.drawBitmap(flippedBmp, srcRect, dstRectF, bitmapPaint)
    }
    canvas.restore()
  }

  private fun drawPerspectiveRipples(
    canvas: Canvas,
    cx: Float,
    waterY: Float,
    screenW: Float,
    elapsedMs: Float,
  ) {
    val startRx = emblemW * 0.34f
    val maxRx = min(screenW * 0.44f, 220f * density)
    val rippleColor = if (palette.isDark) {
      blendColor(palette.primaryColor, Color.WHITE, 0.32f)
    } else {
      palette.primaryColor
    }
    val peakAlpha = if (palette.isDark) 0.42f else 0.30f

    canvas.save()
    canvas.clipPath(frontWaterFillPath)
    for (startMs in RIPPLE_STARTS_MS) {
      val localMs = elapsedMs - startMs
      if (localMs <= 0f || localMs >= RIPPLE_DURATION_MS) continue
      val p = (localMs / RIPPLE_DURATION_MS).coerceIn(0f, 1f)
      val eased = easeOutCubic(p)
      val rx = startRx + (maxRx - startRx) * eased
      val ry = rx * 0.165f
      val fade = (1f - p).pow(2.0f) * smoothstep(0f, 0.08f, p)
      val alpha = peakAlpha * fade
      if (alpha < 0.005f) continue

      ripplePaint.strokeWidth = (1.65f - 1.05f * p) * density
      ripplePaint.color = withAlpha(rippleColor, alpha)
      val centerY = waterY + 2.5f * density + 5.0f * density * eased
      rippleRect.set(cx - rx, centerY - ry, cx + rx, centerY + ry)
      canvas.drawOval(rippleRect, ripplePaint)
    }
    canvas.restore()
  }

  private fun drawOrb(
    canvas: Canvas,
    idx: Int,
    w: Float,
    h: Float,
    cx: Float,
    cy: Float,
    radius: Float,
    alphaScale: Float,
  ) {
    val shader = orbShaders[idx] ?: return
    if (radius <= 1f || alphaScale <= 0.005f) return
    shaderMatrix.setScale(radius, radius)
    shaderMatrix.postTranslate(cx, cy)
    shader.setLocalMatrix(shaderMatrix)
    orbPaints[idx].alpha = (255f * alphaScale).roundToInt().coerceIn(0, 255)
    canvas.drawRect(0f, 0f, w, h, orbPaints[idx])
  }

  private fun drawEllipticalShader(
    canvas: Canvas,
    shader: RadialGradient?,
    paint: Paint,
    cx: Float,
    cy: Float,
    rx: Float,
    ry: Float,
    alphaScale: Float,
  ) {
    if (shader == null || rx <= 1f || ry <= 1f || alphaScale <= 0.005f) return
    shaderMatrix.setScale(rx, ry)
    shaderMatrix.postTranslate(cx, cy)
    shader.setLocalMatrix(shaderMatrix)
    paint.alpha = (255f * alphaScale).roundToInt().coerceIn(0, 255)
    canvas.drawRect(cx - rx, cy - ry, cx + rx, cy + ry, paint)
  }
}
