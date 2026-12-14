package com.startips.xmusic.ui.splash

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.view.WindowCompat
import com.startips.xmusic.ui.view.DitherNoiseShader
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal object SplashTimingPolicy {
  // ~1.72s hold + ~0.32s frosted-veil exit ≈ 2.04s total cold-start choreography.
  const val MIN_DISPLAY_MS = 1720L
  const val REDUCED_MOTION_MIN_DISPLAY_MS = 280L
  const val TAP_SKIP_GUARD_MS = 220L
  const val MAX_TIMEOUT_MS = 3800L

  private val OVERSHOOT_END_RAW = (1.0 - exp(-6.2) * cos(1.65 * PI)).toFloat()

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
   * Smooth S-start + long silky deceleration curve (0 -> 1).
   */
  fun emergenceEase(t: Float): Float {
    val u = t.coerceIn(0f, 1f)
    val smooth = u * u * (3f - 2f * u)
    val decel = 1f - (1f - u).pow(3.4f)
    val blend = (u * 2.2f).coerceIn(0f, 1f)
    return smooth * (1f - blend) + decel * blend
  }

  /**
   * Material 3 Expressive underdamped spring curve (0 -> ~1.055 -> 1.0).
   */
  fun springOvershoot(t: Float): Float {
    val u = t.coerceIn(0f, 1f)
    if (u <= 0f) return 0f
    if (u >= 1f) return 1f
    val raw = (1.0 - exp(-6.2 * u) * cos(1.65 * PI * u)).toFloat()
    return raw / OVERSHOOT_END_RAW
  }

  /**
   * Polar radius for an N-lobe Material 3 Expressive scallop ("cookie") shape.
   */
  fun morphScallopRadius(
    baseRadius: Float,
    angleRad: Float,
    lobeDepth: Float,
    lobes: Int = 8,
  ): Float = baseRadius * (1f + lobeDepth * cos(lobes * angleRad))

  /**
   * Physics-inspired damped standing-wave displacement for a plucked acoustic string.
   *
   * @param u Normalized position along the string in [0, 1] (fixed nodes at 0 and 1).
   * @param phaseT Normalized pluck time in [0, 1].
   * @param harmonicShift Optional phase offset for a subtle stereo overtone ghost string.
   * @return Normalized displacement in roughly [-1, 1], guaranteed 0 at u=0 and u=1.
   */
  fun pluckedStringDisplacement(
    u: Float,
    phaseT: Float,
    harmonicShift: Float = 0f,
  ): Float {
    val x = u.coerceIn(0f, 1f)
    if (x <= 0f || x >= 1f) return 0f
    val t = phaseT.coerceIn(0f, 1f)
    val envelope = sin(PI * x).toFloat()
    val decay = exp(-4.1 * t).toFloat()
    val fundamental = sin(PI * x).toFloat() * sin((5.5 * PI * t + harmonicShift)).toFloat()
    val thirdHarmonic = 0.34f * sin(3.0 * PI * x).toFloat() * sin((11.0 * PI * t + harmonicShift * 1.4f)).toFloat()
    val fifthHarmonic = 0.14f * sin(5.0 * PI * x).toFloat() * sin((16.5 * PI * t + harmonicShift * 1.8f)).toFloat()
    return (envelope * decay * (fundamental + thirdHarmonic + fifthHarmonic)).coerceIn(-1f, 1f)
  }

  /**
   * Smoothly converges wide starting letter-spacing to final tight tracking (0 -> 1).
   */
  fun wordmarkTrackingFactor(t: Float): Float {
    val u = t.coerceIn(0f, 1f)
    return (1f - emergenceEase(u)).coerceIn(0f, 1f)
  }
}

/**
 * Coordinates the cold-start-only native splash overlay cleanly across MainActivity and Compose readiness.
 */
object XmusicSplashController {
  private val mainHandler = Handler(Looper.getMainLooper())
  private val hasShownInProcess = AtomicBoolean(false)

  private var splashViewRef: WeakReference<XmusicSplashView>? = null
  private var activityRef: WeakReference<Activity>? = null
  private var shownAtUptimeMs: Long = 0L
  private var firstFrameDrawn = false
  private var jsReady = false
  private var userSkipRequested = false
  private var exitStarted = false

  private val pendingDismissRunnable = Runnable { performFadeOut(fast = false) }
  private val safetyTimeoutRunnable = Runnable { requestHide(immediate = false) }
  private var exitFallbackRunnable: Runnable? = null

  fun attachIfColdStart(activity: Activity, savedInstanceState: Bundle?) {
    if (savedInstanceState != null) return
    if (!hasShownInProcess.compareAndSet(false, true)) return

    val decor = activity.window?.decorView as? ViewGroup ?: return
    val host: ViewGroup = activity.findViewById<ViewGroup>(android.R.id.content) ?: decor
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
      reducedMotion = isReducedMotion(activity),
      onFirstDraw = { drawUptimeMs -> onFirstFrameDrawn(drawUptimeMs) },
      onTapSkip = { requestUserSkip() },
    )
    host.addView(
      view,
      ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
      ),
    )
    view.bringToFront()

    splashViewRef = WeakReference(view)
    activityRef = WeakReference(activity)
    shownAtUptimeMs = SystemClock.uptimeMillis()
    firstFrameDrawn = false
    jsReady = false
    userSkipRequested = false
    exitStarted = false

    mainHandler.removeCallbacks(safetyTimeoutRunnable)
    mainHandler.postDelayed(safetyTimeoutRunnable, SplashTimingPolicy.MAX_TIMEOUT_MS)
  }

  private fun onFirstFrameDrawn(drawUptimeMs: Long) {
    if (exitStarted) return
    firstFrameDrawn = true
    shownAtUptimeMs = drawUptimeMs
    if (jsReady) {
      scheduleHideIfReady()
    }
  }

  private fun scheduleHideIfReady() {
    val view = splashViewRef?.get() ?: return
    if (exitStarted) return
    val elapsed = (SystemClock.uptimeMillis() - shownAtUptimeMs).coerceAtLeast(0L)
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

      if (firstFrameDrawn) {
        scheduleHideIfReady()
      } else {
        // Fallback if view never draws for any reason: still honor MIN_DISPLAY_MS from attach.
        scheduleHideIfReady()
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
    val fallbackDelayMs = when {
      reduced -> 260L
      fast -> 340L
      else -> 500L
    }
    val fallback = Runnable { detachNow(view) }
    exitFallbackRunnable = fallback
    mainHandler.postDelayed(fallback, fallbackDelayMs)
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
    exitFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
    exitFallbackRunnable = null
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
 * Hardware-accelerated "Acoustic String → X-Note Morph" (~2.0s) cold-start splash view.
 *
 * Choreography:
 * 1. (0.00s - 0.44s) A luminous acoustic string expands from center and plucks into a damped
 *    standing wave with stereo overtone ghosting and glowing harmonic endpoint nodes.
 * 2. (0.38s - 0.98s) The vibrating string coils inward and splits into two kinetic light ribbons
 *    that trace the exact Xmusic left slash and right musical note before crystallizing into the
 *    solid 3-layer vector emblem; their intersection snaps the center diamond into place with
 *    a soft expanding resonance halo.
 * 3. (0.84s - 1.72s) A borderless frosted-glass medallion blooms behind the emblem with a
 *    diagonal specular sheen, while "Xmusic" converges with elastic letter-spacing over a
 *    settling miniature harmonic wave.
 * 4. (1.72s - 2.04s) The frosted medallion gently expands and turns translucent, lifting like a
 *    frosted veil into the home interface.
 */
private class XmusicSplashView(
  context: Context,
  private val palette: SplashPalette,
  private val reducedMotion: Boolean,
  private val onFirstDraw: (Long) -> Unit,
  private val onTapSkip: () -> Unit,
) : View(context) {

  companion object {
    private const val EXIT_DURATION_MS = 320f
    private const val FAST_EXIT_DURATION_MS = 190f
    private const val REDUCED_EXIT_DURATION_MS = 120f
    private const val WORDMARK_TEXT = "Xmusic"

    private const val RAW_CENTER_X = 53.68f
    private const val RAW_CENTER_Y = 54.16f
    private const val RAW_WIDTH = 54.46f
    private const val RAW_HEIGHT = 58.55f

    private const val STRING_SEGMENTS = 72
    private const val HALO_SEGMENTS = 80
    private const val MINI_WAVE_SEGMENTS = 36
    private const val TWO_PI = (PI * 2.0).toFloat()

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

    private fun easeInOutCubic(t: Float): Float {
      val u = t.coerceIn(0f, 1f)
      return if (u < 0.5f) 4f * u * u * u else 1f - (-2f * u + 2f).pow(3) * 0.5f
    }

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

    /**
     * Kinetic centerline guide strokes matching the raw emblem geometry so the collapsing
     * acoustic string whips organically into the Xmusic slash and musical note.
     */
    private fun buildRawGuidePaths(): Pair<Path, Path> {
      // Left diagonal slash centerline (sweeps from left-top across center toward note neck)
      val leftGuide = Path().apply {
        moveTo(31.6f, 29.8f)
        lineTo(65.8f, 66.2f)
      }
      // Right musical note centerline (sweeps up diagonal -> apex -> down stem -> curls note head)
      val rightGuide = Path().apply {
        moveTo(31.6f, 78.0f)
        lineTo(74.8f, 31.8f)
        quadTo(78.8f, 28.2f, 79.0f, 33.8f)
        lineTo(79.0f, 72.2f)
        cubicTo(79.0f, 78.2f, 72.2f, 82.0f, 66.4f, 80.6f)
        cubicTo(61.8f, 79.4f, 61.6f, 73.5f, 66.8f, 70.6f)
        cubicTo(71.4f, 68.1f, 76.4f, 68.6f, 78.6f, 71.2f)
      }
      return Pair(leftGuide, rightGuide)
    }
  }

  private val density = resources.displayMetrics.density
  private fun spToPx(sp: Float): Float =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)

  // Three-layer brand colors
  private val emblemLeftColor: Int
  private val emblemRightColor: Int
  private val emblemOverlapColor: Int

  // Pre-allocated paints, shaders, matrices & paths (zero per-frame GC)
  private val bgPaint = Paint(Paint.DITHER_FLAG).apply { color = palette.backgroundColor }
  private val washPaints = Array(3) { Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG) }
  private val washShaders = arrayOfNulls<RadialGradient>(3)
  private val shaderMatrix = Matrix()
  private val noisePaint = Paint(Paint.DITHER_FLAG)

  // Acoustic string paints & reusable paths
  private val stringGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
  }
  private val stringCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
  }
  private val stringGhostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
  }
  private val stringNodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val stringPath = Path()
  private val stringGhostPath = Path()
  private var stringGradient: LinearGradient? = null

  // Resonance halo ring
  private val haloRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
  }
  private val haloRingPath = Path()

  // Borderless frosted-glass medallion (soft shadow + matte fill + top sheen)
  private val discShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
  private var discShadowShader: RadialGradient? = null
  private val discFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val discSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private var discSheenShader: LinearGradient? = null
  private val discRect = RectF()
  private val discClipPath = Path()

  // Emblem fill paths & kinetic guide traces
  private val rawEmblemPaths = buildRawEmblemPaths()
  private val rawGuidePaths = buildRawGuidePaths()
  private val scaledLeftPath = Path()
  private val scaledRightPath = Path()
  private val scaledOverlapPath = Path()
  private val emblemUnionPath = Path()
  private val scaledLeftGuide = Path()
  private val scaledRightGuide = Path()
  private val leftGuideMeasure = PathMeasure()
  private val rightGuideMeasure = PathMeasure()
  private var leftGuideLength = 0f
  private var rightGuideLength = 0f
  private val traceSegmentPath = Path()
  private val tracePos = FloatArray(2)

  private val ribbonGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
  }
  private val ribbonCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
  }
  private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

  private val emblemLeftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val emblemRightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val emblemOverlapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private var sheenShader: LinearGradient? = null

  // Wordmark & settling mini harmonic wave
  private val wordmarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = palette.onSurfaceColor
    textAlign = Paint.Align.CENTER
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
  }
  private val wordmarkCharWidths = FloatArray(WORDMARK_TEXT.length)
  private val wordmarkSingleChar = CharArray(1)
  private val miniWavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
  }
  private val miniWavePath = Path()

  // Layout metrics
  private var centerX = 0f
  private var centerY = 0f
  private var discRadius = 0f
  private var discCornerRadius = 0f
  private var stringHalfSpan = 0f
  private var emblemW = 0f
  private var emblemH = 0f
  private var emblemScale = 1f
  private var wordmarkY = 0f
  private var miniWaveY = 0f
  private var isLandscape = false

  private var firstDrawUptimeMs = -1L
  private var drawCount = 0
  private var isExiting = false
  private var exitEndDispatched = false
  private var exitStartMs = 0L
  private var onExitEnd: (() -> Unit)? = null
  private var exitDurationMs = EXIT_DURATION_MS
  private var frameLoopScheduled = false

  private val choreographerCallback = object : Choreographer.FrameCallback {
    override fun doFrame(frameTimeNanos: Long) {
      frameLoopScheduled = false
      if (!isAttachedToWindow || exitEndDispatched) return
      if (reducedMotion && !isExiting) return
      invalidate()
      scheduleFrameTick()
    }
  }

  private fun scheduleFrameTick() {
    if (frameLoopScheduled || !isAttachedToWindow || exitEndDispatched) return
    if (reducedMotion && !isExiting) return
    frameLoopScheduled = true
    Choreographer.getInstance().postFrameCallback(choreographerCallback)
  }

  private fun stopFrameTick() {
    if (!frameLoopScheduled) return
    frameLoopScheduled = false
    Choreographer.getInstance().removeFrameCallback(choreographerCallback)
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    invalidate()
    scheduleFrameTick()
  }

  override fun onDetachedFromWindow() {
    stopFrameTick()
    super.onDetachedFromWindow()
  }

  init {
    isClickable = true
    isFocusable = true
    noisePaint.shader = DitherNoiseShader.get()
    noisePaint.alpha = 180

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
        emblemLeftColor = blendColor(palette.primaryColor, Color.WHITE, 0.16f)
        emblemRightColor = blendColor(palette.primaryColor, Color.BLACK, 0.22f)
        emblemOverlapColor = blendColor(palette.primaryColor, Color.BLACK, 0.48f)
      } else {
        emblemLeftColor = blendColor(palette.primaryColor, Color.WHITE, 0.14f)
        emblemRightColor = blendColor(palette.primaryColor, Color.BLACK, 0.18f)
        emblemOverlapColor = blendColor(palette.primaryColor, Color.BLACK, 0.44f)
      }
    }

    emblemLeftPaint.color = emblemLeftColor
    emblemRightPaint.color = emblemRightColor
    emblemOverlapPaint.color = emblemOverlapColor

    // Frosted matte medallion fill aligned with XmusicGlass borderless aesthetic
    val discBaseColor = if (palette.isDark) {
      blendColor(palette.primaryContainerColor, palette.backgroundColor, 0.34f)
    } else {
      blendColor(palette.primaryContainerColor, Color.WHITE, 0.56f)
    }
    discFillPaint.color = withAlpha(discBaseColor, if (palette.isDark) 0.86f else 0.90f)

    buildWashShader(0, palette.primaryColor, if (palette.isDark) 0.14f else 0.085f)
    buildWashShader(1, palette.tertiaryColor, if (palette.isDark) 0.11f else 0.065f)
    buildWashShader(2, emblemLeftColor, if (palette.isDark) 0.20f else 0.12f)
  }

  private fun buildWashShader(idx: Int, baseColor: Int, peakAlpha: Float) {
    val stops = floatArrayOf(0f, 0.44f, 0.78f, 1f)
    val falloff = floatArrayOf(1f, 0.50f, 0.14f, 0f)
    val colors = IntArray(4) { s -> withAlpha(baseColor, peakAlpha * falloff[s]) }
    val grad = RadialGradient(0f, 0f, 1f, colors, stops, Shader.TileMode.CLAMP)
    washShaders[idx] = grad
    washPaints[idx].shader = grad
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w, h, oldw, oldh)
    if (w <= 0 || h <= 0) return

    val wf = w.toFloat()
    val hf = h.toFloat()
    isLandscape = wf > hf
    val minDim = min(wf, hf)

    centerX = wf * 0.5f
    centerY = hf * (if (isLandscape) 0.43f else 0.45f)

    val discDiameter = if (isLandscape) {
      (minDim * 0.28f).coerceIn(92f * density, 114f * density)
    } else {
      (minDim * 0.33f).coerceIn(114f * density, 144f * density)
    }
    discRadius = discDiameter * 0.5f
    discCornerRadius = discRadius * 0.62f
    discRect.set(-discRadius, -discRadius, discRadius, discRadius)
    discClipPath.reset()
    discClipPath.addRoundRect(discRect, discCornerRadius, discCornerRadius, Path.Direction.CW)

    stringHalfSpan = if (isLandscape) {
      (wf * 0.28f).coerceIn(120f * density, 240f * density)
    } else {
      (wf * 0.39f).coerceIn(116f * density, 190f * density)
    }

    emblemH = discRadius * 1.12f
    emblemW = emblemH * (RAW_WIDTH / RAW_HEIGHT)
    emblemScale = emblemH / RAW_HEIGHT

    wordmarkPaint.textSize = spToPx(if (isLandscape) 20f else 24f)
    wordmarkPaint.getTextWidths(WORDMARK_TEXT, wordmarkCharWidths)
    wordmarkY = centerY + discRadius + (if (isLandscape) 34f else 44f) * density
    miniWaveY = wordmarkY + (if (isLandscape) 16f else 20f) * density

    // Transform brand vector paths & centerline guides centered at (0, 0)
    val m = Matrix().apply {
      postTranslate(-RAW_CENTER_X, -RAW_CENTER_Y)
      postScale(emblemScale, emblemScale)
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

    scaledLeftGuide.set(rawGuidePaths.first)
    scaledLeftGuide.transform(m)
    scaledRightGuide.set(rawGuidePaths.second)
    scaledRightGuide.transform(m)
    leftGuideMeasure.setPath(scaledLeftGuide, false)
    rightGuideMeasure.setPath(scaledRightGuide, false)
    leftGuideLength = leftGuideMeasure.length
    rightGuideLength = rightGuideMeasure.length

    // String horizontal gradient
    stringGradient = LinearGradient(
      centerX - stringHalfSpan,
      0f,
      centerX + stringHalfSpan,
      0f,
      intArrayOf(
        withAlpha(palette.primaryColor, 0f),
        emblemLeftColor,
        palette.primaryColor,
        palette.tertiaryColor,
        withAlpha(palette.tertiaryColor, 0f),
      ),
      floatArrayOf(0f, 0.14f, 0.50f, 0.86f, 1f),
      Shader.TileMode.CLAMP,
    )
    stringCorePaint.shader = stringGradient
    stringGlowPaint.shader = stringGradient
    stringGhostPaint.shader = stringGradient

    // Diffuse borderless medallion shadow shader
    val shadowPeak = if (palette.isDark) 0.42f else 0.14f
    discShadowShader = RadialGradient(
      0f,
      0f,
      discRadius * 1.48f,
      intArrayOf(
        withAlpha(Color.BLACK, shadowPeak),
        withAlpha(Color.BLACK, shadowPeak * 0.42f),
        Color.TRANSPARENT,
      ),
      floatArrayOf(0.45f, 0.76f, 1f),
      Shader.TileMode.CLAMP,
    )
    discShadowPaint.shader = discShadowShader

    // Vertical frosted-glass top sheen on medallion
    discSheenShader = LinearGradient(
      0f,
      -discRadius,
      0f,
      discRadius,
      intArrayOf(
        withAlpha(Color.WHITE, if (palette.isDark) 0.12f else 0.42f),
        Color.TRANSPARENT,
        withAlpha(Color.BLACK, if (palette.isDark) 0.08f else 0.02f),
      ),
      floatArrayOf(0f, 0.54f, 1f),
      Shader.TileMode.CLAMP,
    )
    discSheenPaint.shader = discSheenShader

    // Diagonal post-settle specular sheen across emblem + medallion
    sheenShader = LinearGradient(
      -discRadius,
      -discRadius,
      discRadius,
      discRadius,
      intArrayOf(
        Color.TRANSPARENT,
        withAlpha(Color.WHITE, if (palette.isDark) 0.24f else 0.36f),
        Color.TRANSPARENT,
      ),
      floatArrayOf(0.32f, 0.50f, 0.68f),
      Shader.TileMode.CLAMP,
    )
    sheenPaint.shader = sheenShader
  }

  override fun onTouchEvent(event: MotionEvent): Boolean {
    if (isExiting) return false
    if (event.actionMasked == MotionEvent.ACTION_UP) {
      performClick()
      onTapSkip()
      return true
    }
    return true
  }

  override fun performClick(): Boolean = super.performClick()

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
    scheduleFrameTick()
  }

  private fun drawAmbientWash(canvas: Canvas, idx: Int, cx: Float, cy: Float, radius: Float, alphaScale: Float) {
    val shader = washShaders[idx] ?: return
    val paint = washPaints[idx]
    shaderMatrix.reset()
    shaderMatrix.setScale(radius, radius)
    shaderMatrix.postTranslate(cx, cy)
    shader.setLocalMatrix(shaderMatrix)
    paint.alpha = (255f * alphaScale.coerceIn(0f, 1f)).roundToInt()
    canvas.drawCircle(cx, cy, radius, paint)
  }

  private fun buildPluckedStringPath(
    target: Path,
    cx: Float,
    cy: Float,
    halfSpan: Float,
    amplitudePx: Float,
    pluckT: Float,
    harmonicShift: Float,
    curlTwist: Float,
  ) {
    target.reset()
    val startX = cx - halfSpan
    val span = halfSpan * 2f
    for (i in 0..STRING_SEGMENTS) {
      val u = i.toFloat() / STRING_SEGMENTS
      val x = startX + span * u
      val waveY = SplashTimingPolicy.pluckedStringDisplacement(u, pluckT, harmonicShift) * amplitudePx
      // As the string coils inward (curlTwist -> 1), introduce an S-curve inflection matching the X-note diagonals
      val sCurve = sin((u - 0.5f) * PI).toFloat() * curlTwist * 14f * density
      val y = cy + waveY + sCurve
      if (i == 0) target.moveTo(x, y) else target.lineTo(x, y)
    }
  }

  private fun buildResonanceHaloPath(cx: Float, cy: Float, radius: Float, amp: Float, phase: Float) {
    haloRingPath.reset()
    for (i in 0..HALO_SEGMENTS) {
      val theta = (i.toFloat() / HALO_SEGMENTS) * TWO_PI
      val r = radius + amp * sin(6f * theta + phase)
      val x = cx + r * cos(theta)
      val y = cy + r * sin(theta)
      if (i == 0) haloRingPath.moveTo(x, y) else haloRingPath.lineTo(x, y)
    }
    haloRingPath.close()
  }

  private fun drawKineticGuideRibbon(
    canvas: Canvas,
    measure: PathMeasure,
    totalLength: Float,
    progress: Float,
    fadeAlpha: Float,
    baseColor: Int,
    coreWidthPx: Float,
  ) {
    if (totalLength <= 0f || progress <= 0f || fadeAlpha <= 0.01f) return
    val head = easeInOutCubic(progress) * totalLength
    // Keep a long luminous tail during sweep, then shrink gracefully as solid fill takes over
    val tailFrac = ((progress - 0.55f) / 0.45f).coerceIn(0f, 1f)
    val tail = (tailFrac * tailFrac) * totalLength * 0.85f
    if (head <= tail + 0.5f) return

    traceSegmentPath.reset()
    measure.getSegment(tail, head, traceSegmentPath, true)

    ribbonGlowPaint.color = withAlpha(baseColor, fadeAlpha * 0.34f)
    ribbonGlowPaint.strokeWidth = coreWidthPx * 2.15f
    canvas.drawPath(traceSegmentPath, ribbonGlowPaint)

    ribbonCorePaint.color = withAlpha(baseColor, fadeAlpha * 0.96f)
    ribbonCorePaint.strokeWidth = coreWidthPx
    canvas.drawPath(traceSegmentPath, ribbonCorePaint)

    // Leading spark droplet at the ribbon tip
    if (progress < 0.96f && measure.getPosTan(head, tracePos, null)) {
      val tipAlpha = fadeAlpha * (1f - ((progress - 0.75f) / 0.25f).coerceIn(0f, 1f))
      if (tipAlpha > 0.02f) {
        sparkPaint.color = withAlpha(if (palette.isDark) Color.WHITE else baseColor, tipAlpha * 0.88f)
        canvas.drawCircle(tracePos[0], tracePos[1], coreWidthPx * 0.62f, sparkPaint)
      }
    }
  }

  private fun drawTrackedWordmark(canvas: Canvas, cx: Float, baselineY: Float, extraTrackingPx: Float, alphaFraction: Float) {
    if (alphaFraction <= 0.01f) return
    wordmarkPaint.alpha = (255f * alphaFraction.coerceIn(0f, 1f)).roundToInt()
    if (extraTrackingPx <= 0.25f) {
      canvas.drawText(WORDMARK_TEXT, cx, baselineY, wordmarkPaint)
      return
    }
    var totalWidth = 0f
    for (i in wordmarkCharWidths.indices) {
      totalWidth += wordmarkCharWidths[i]
      if (i < wordmarkCharWidths.lastIndex) totalWidth += extraTrackingPx
    }
    var cursorX = cx - totalWidth * 0.5f
    for (i in WORDMARK_TEXT.indices) {
      val cw = wordmarkCharWidths[i]
      wordmarkSingleChar[0] = WORDMARK_TEXT[i]
      canvas.drawText(wordmarkSingleChar, 0, 1, cursorX + cw * 0.5f, baselineY, wordmarkPaint)
      cursorX += cw + extraTrackingPx
    }
  }

  override fun onDraw(canvas: Canvas) {
    val w = width.toFloat()
    val h = height.toFloat()
    if (w <= 0f || h <= 0f) return

    val now = SystemClock.uptimeMillis()
    if (firstDrawUptimeMs < 0L) {
      firstDrawUptimeMs = now
      onFirstDraw(now)
    } else if (drawCount == 1 && !isExiting && (now - firstDrawUptimeMs) > 180L) {
      // Frame 1 often runs behind the Android 12+ starting window while Compose finishes its
      // initial layout; if the handoff stalls >180ms, start the choreography cleanly at 0ms here.
      firstDrawUptimeMs = now
      onFirstDraw(now)
    }
    drawCount++
    val elapsedMs = if (reducedMotion) 1450f else (now - firstDrawUptimeMs).coerceAtLeast(0L).toFloat()
    val tSec = elapsedMs / 1000f

    var exitDiscScale = 1f
    var exitEmblemScale = 1f
    var exitLiftPx = 0f
    if (isExiting) {
      val ep = ((now - exitStartMs) / exitDurationMs).coerceIn(0f, 1f)
      val eased = easeOutCubic(ep)
      val nextAlpha = 1f - eased
      if (ep >= 0.94f || nextAlpha <= 0.01f) {
        alpha = 0f
        stopFrameTick()
        if (!exitEndDispatched) {
          exitEndDispatched = true
          val cb = onExitEnd
          onExitEnd = null
          post { cb?.invoke() }
        }
        return
      }
      alpha = nextAlpha
      if (!reducedMotion) {
        exitDiscScale = 1f + 0.18f * eased
        exitEmblemScale = 1f + 0.05f * eased
        exitLiftPx = -8f * density * eased
      }
    } else if (alpha != 1f) {
      alpha = 1f
    }

    val cy = centerY + exitLiftPx

    // 1. Clean Tonal Surface Backdrop + Drifting Ambient Washes + Anti-Banding Noise
    canvas.drawRect(0f, 0f, w, h, bgPaint)
    val awaken = if (reducedMotion) 1f else easeOutCubic((elapsedMs / 360f).coerceIn(0f, 1f))
    val maxDim = max(w, h)
    val driftX = if (reducedMotion) 0f else sin(tSec * 0.9f) * 14f * density
    drawAmbientWash(canvas, 0, w * 0.22f + driftX, h * 0.25f, maxDim * 0.56f, awaken)
    drawAmbientWash(canvas, 1, w * 0.78f - driftX, h * 0.74f, maxDim * 0.54f, awaken)

    // Central acoustic bloom peaking right as the X-note intersection snaps together
    val bloomIn = if (reducedMotion) 0.55f else easeOutCubic(((elapsedMs - 520f) / 360f).coerceIn(0f, 1f))
    val bloomSettle = if (reducedMotion) 0.55f else (1f - 0.42f * easeOutCubic(((elapsedMs - 920f) / 680f).coerceIn(0f, 1f)))
    val centralBloom = bloomIn * bloomSettle
    if (centralBloom > 0.01f) {
      drawAmbientWash(canvas, 2, centerX, cy, discRadius * 2.85f, centralBloom)
    }
    canvas.drawRect(0f, 0f, w, h, noisePaint)

    // 2. Phase 1: Plucked Acoustic String & Standing Wave (0ms - 680ms, skipped in reducedMotion)
    if (!reducedMotion && elapsedMs < 720f) {
      val expandT = easeOutCubic((elapsedMs / 240f).coerceIn(0f, 1f))
      val collapseT = easeInOutCubic(((elapsedMs - 360f) / 300f).coerceIn(0f, 1f))
      val stringAlpha = (1f - easeInOutCubic(((elapsedMs - 450f) / 230f).coerceIn(0f, 1f))).coerceIn(0f, 1f)
      val currentHalfSpan = stringHalfSpan * expandT * (1f - 0.84f * collapseT)
      val pluckT = ((elapsedMs - 70f) / 560f).coerceIn(0f, 1f)
      val ampPx = (if (isLandscape) 20f else 26f) * density * (1f - 0.45f * collapseT)

      if (currentHalfSpan > 2f && stringAlpha > 0.01f) {
        // Stereo overtone ghost string
        buildPluckedStringPath(
          target = stringGhostPath,
          cx = centerX,
          cy = cy,
          halfSpan = currentHalfSpan,
          amplitudePx = ampPx * 0.65f,
          pluckT = pluckT,
          harmonicShift = 0.85f,
          curlTwist = collapseT * 0.6f,
        )
        stringGhostPaint.strokeWidth = 1.6f * density
        stringGhostPaint.alpha = (255f * stringAlpha * 0.34f).roundToInt()
        canvas.drawPath(stringGhostPath, stringGhostPaint)

        // Primary vibrating string (soft glow + crisp core)
        buildPluckedStringPath(
          target = stringPath,
          cx = centerX,
          cy = cy,
          halfSpan = currentHalfSpan,
          amplitudePx = ampPx,
          pluckT = pluckT,
          harmonicShift = 0f,
          curlTwist = collapseT,
        )
        stringGlowPaint.strokeWidth = 8.5f * density
        stringGlowPaint.alpha = (255f * stringAlpha * 0.24f).roundToInt()
        canvas.drawPath(stringPath, stringGlowPaint)

        stringCorePaint.strokeWidth = (2.5f + 0.9f * collapseT) * density
        stringCorePaint.alpha = (255f * stringAlpha * 0.95f).roundToInt()
        canvas.drawPath(stringPath, stringCorePaint)

        // Glowing endpoint anchor nodes glued to the exact tips of the coiling S-curve string
        val nodeR = (3.4f - 1.2f * collapseT) * density
        val endCurveOffsetY = collapseT * 14f * density
        stringNodePaint.color = withAlpha(emblemLeftColor, stringAlpha * 0.88f)
        canvas.drawCircle(centerX - currentHalfSpan, cy - endCurveOffsetY, nodeR, stringNodePaint)
        stringNodePaint.color = withAlpha(palette.tertiaryColor, stringAlpha * 0.88f)
        canvas.drawCircle(centerX + currentHalfSpan, cy + endCurveOffsetY, nodeR, stringNodePaint)
      }
    }

    // 3. Expanding Soft Resonance Halo when X-Note Intersection Snaps (740ms - 1780ms)
    if (!reducedMotion && elapsedMs > 720f && elapsedMs < 1850f) {
      val haloP = ((elapsedMs - 740f) / 1060f).coerceIn(0f, 1f)
      if (haloP > 0f && haloP < 1f) {
        val haloEased = easeOutCubic(haloP)
        val haloR = discRadius * (0.86f + 1.18f * haloEased)
        val haloAmp = (2.2f - 1.5f * haloP) * density
        val haloAlpha = (1f - haloP).pow(2.2f) * (if (palette.isDark) 0.34f else 0.24f)
        haloRingPaint.color = withAlpha(palette.primaryColor, haloAlpha)
        haloRingPaint.strokeWidth = (2.0f - 1.0f * haloP) * density
        buildResonanceHaloPath(centerX, cy, haloR, haloAmp, tSec * 1.5f)
        canvas.drawPath(haloRingPath, haloRingPaint)
      }
    }

    // 4. Phase 3: Borderless Frosted-Glass Medallion blooming behind the emblem (800ms+)
    val discT = if (reducedMotion) 1f else ((elapsedMs - 780f) / 480f).coerceIn(0f, 1f)
    if (discT > 0f) {
      val discSpring = SplashTimingPolicy.springOvershoot(discT)
      val discScale = (0.74f + 0.26f * discSpring) * exitDiscScale
      val discAlpha = easeOutCubic((discT * 1.45f).coerceIn(0f, 1f))

      canvas.save()
      canvas.translate(centerX, cy)
      canvas.scale(discScale, discScale)

      // Soft diffuse shadow halo
      discShadowPaint.alpha = (255f * discAlpha).roundToInt()
      canvas.drawCircle(0f, 3.5f * density, discRadius * 1.48f, discShadowPaint)

      // Matte translucent glass body + vertical frosted sheen
      val baseFillAlpha = if (palette.isDark) 0.86f else 0.90f
      discFillPaint.alpha = (255f * baseFillAlpha * discAlpha).roundToInt()
      canvas.drawRoundRect(discRect, discCornerRadius, discCornerRadius, discFillPaint)

      discSheenPaint.alpha = (255f * discAlpha).roundToInt()
      canvas.drawRoundRect(discRect, discCornerRadius, discCornerRadius, discSheenPaint)
      canvas.restore()
    }

    // 5. Phase 2: Kinetic String Ribbons -> Solid 3-Layer Xmusic Vector Emblem
    val leftRibbonT = if (reducedMotion) 1f else ((elapsedMs - 390f) / 410f).coerceIn(0f, 1f)
    val rightRibbonT = if (reducedMotion) 1f else ((elapsedMs - 430f) / 480f).coerceIn(0f, 1f)

    val leftFillT = if (reducedMotion) 1f else ((elapsedMs - 610f) / 330f).coerceIn(0f, 1f)
    val rightFillT = if (reducedMotion) 1f else ((elapsedMs - 670f) / 340f).coerceIn(0f, 1f)
    val overlapT = if (reducedMotion) 1f else ((elapsedMs - 750f) / 360f).coerceIn(0f, 1f)

    canvas.save()
    canvas.translate(centerX, cy)
    canvas.scale(exitEmblemScale, exitEmblemScale)

    // Kinetic light ribbons tracing the exact slash & note strokes
    if (!reducedMotion) {
      val strokePx = (7.2f * emblemScale).coerceIn(3.2f * density, 9.5f * density)
      val leftRibbonFade = (1f - easeOutCubic(((elapsedMs - 680f) / 210f).coerceIn(0f, 1f))).coerceIn(0f, 1f)
      val rightRibbonFade = (1f - easeOutCubic(((elapsedMs - 760f) / 220f).coerceIn(0f, 1f))).coerceIn(0f, 1f)
      drawKineticGuideRibbon(
        canvas = canvas,
        measure = leftGuideMeasure,
        totalLength = leftGuideLength,
        progress = leftRibbonT,
        fadeAlpha = leftRibbonFade,
        baseColor = emblemLeftColor,
        coreWidthPx = strokePx,
      )
      drawKineticGuideRibbon(
        canvas = canvas,
        measure = rightGuideMeasure,
        totalLength = rightGuideLength,
        progress = rightRibbonT,
        fadeAlpha = rightRibbonFade,
        baseColor = emblemRightColor,
        coreWidthPx = strokePx * 0.92f,
      )
    }

    // Solid Left diagonal bar crystallizing along the ribbon
    if (leftFillT > 0f) {
      canvas.save()
      val s = 0.88f + 0.12f * SplashTimingPolicy.springOvershoot(leftFillT)
      canvas.scale(s, s)
      emblemLeftPaint.alpha = (255f * easeOutCubic((leftFillT * 1.4f).coerceIn(0f, 1f))).roundToInt()
      canvas.drawPath(scaledLeftPath, emblemLeftPaint)
      canvas.restore()
    }

    // Solid Right musical note crystallizing along the ribbon
    if (rightFillT > 0f) {
      canvas.save()
      val s = 0.88f + 0.12f * SplashTimingPolicy.springOvershoot(rightFillT)
      canvas.scale(s, s)
      emblemRightPaint.alpha = (255f * easeOutCubic((rightFillT * 1.4f).coerceIn(0f, 1f))).roundToInt()
      canvas.drawPath(scaledRightPath, emblemRightPaint)
      canvas.restore()
    }

    // Center overlap diamond snapping into place at intersection impact
    if (overlapT > 0f) {
      canvas.save()
      val s = 0.42f + 0.58f * SplashTimingPolicy.springOvershoot(overlapT)
      canvas.scale(s, s)
      emblemOverlapPaint.alpha = (255f * easeOutCubic((overlapT * 1.7f).coerceIn(0f, 1f))).roundToInt()
      canvas.drawPath(scaledOverlapPath, emblemOverlapPaint)
      canvas.restore()

      // Brief luminous spark ping on diamond snap
      if (!reducedMotion && overlapT < 0.72f) {
        val sparkP = (overlapT / 0.72f).coerceIn(0f, 1f)
        val sparkAlpha = sin(sparkP * PI).toFloat() * (if (palette.isDark) 0.55f else 0.42f)
        val sparkR = (4f + 10f * easeOutCubic(sparkP)) * density
        sparkPaint.color = withAlpha(if (palette.isDark) Color.WHITE else emblemLeftColor, sparkAlpha)
        canvas.drawCircle(0f, 0f, sparkR, sparkPaint)
      }
    }

    // Silky diagonal specular sheen sweep across frosted medallion + emblem
    if (!reducedMotion) {
      val sheenT = ((elapsedMs - 1040f) / 480f).coerceIn(0f, 1f)
      if (sheenT > 0f && sheenT < 1f && sheenShader != null) {
        canvas.save()
        canvas.clipPath(discClipPath)
        val sweep = (-1.25f + 2.50f * easeOutCubic(sheenT)) * discRadius * 2f
        shaderMatrix.reset()
        shaderMatrix.setTranslate(sweep, sweep * 0.35f)
        sheenShader?.setLocalMatrix(shaderMatrix)
        sheenPaint.alpha = (255f * sin(sheenT * PI).toFloat() * 0.55f).roundToInt()
        canvas.drawRect(-discRadius, -discRadius, discRadius, discRadius, sheenPaint)
        canvas.restore()

        canvas.save()
        canvas.clipPath(emblemUnionPath)
        sheenPaint.alpha = (255f * sin(sheenT * PI).toFloat()).roundToInt()
        canvas.drawRect(-emblemW * 0.65f, -emblemH * 0.65f, emblemW * 0.65f, emblemH * 0.65f, sheenPaint)
        canvas.restore()
      }
    }
    canvas.restore()

    // 6. Elastic-Tracking Wordmark + Settling Mini Harmonic Baseline
    val wmT = if (reducedMotion) 1f else ((elapsedMs - 940f) / 480f).coerceIn(0f, 1f)
    if (wmT > 0f) {
      val wmEased = easeOutCubic(wmT)
      val dy = (1f - wmEased) * 11f * density + exitLiftPx * 0.5f
      val extraTracking = if (reducedMotion) 0f else SplashTimingPolicy.wordmarkTrackingFactor(wmT) * 5.2f * density
      drawTrackedWordmark(
        canvas = canvas,
        cx = centerX,
        baselineY = wordmarkY + dy,
        extraTrackingPx = extraTracking,
        alphaFraction = wmEased,
      )
    }

    val waveT = if (reducedMotion) 1f else ((elapsedMs - 1060f) / 460f).coerceIn(0f, 1f)
    if (waveT > 0f) {
      val waveAlpha = easeOutCubic(waveT) * 0.78f
      val halfW = (24f * easeOutCubic(waveT)) * density
      val baseY = miniWaveY + exitLiftPx * 0.4f
      val settleAmp = if (reducedMotion) {
        0f
      } else {
        val damping = exp(-2.6 * ((elapsedMs - 1060f).coerceAtLeast(0f) / 600f)).toFloat()
        (3.2f * damping + 0.85f) * density
      }

      miniWavePath.reset()
      for (i in 0..MINI_WAVE_SEGMENTS) {
        val u = i.toFloat() / MINI_WAVE_SEGMENTS
        val x = centerX - halfW + (halfW * 2f) * u
        val env = sin(PI * u).toFloat()
        val y = baseY + env * settleAmp * sin((3.0 * PI * u - tSec * 5.2f)).toFloat()
        if (i == 0) miniWavePath.moveTo(x, y) else miniWavePath.lineTo(x, y)
      }
      miniWavePaint.color = withAlpha(palette.primaryColor, waveAlpha)
      miniWavePaint.strokeWidth = 2.0f * density
      canvas.drawPath(miniWavePath, miniWavePaint)
    }

    if (!reducedMotion || isExiting) {
      scheduleFrameTick()
    }
  }
}
