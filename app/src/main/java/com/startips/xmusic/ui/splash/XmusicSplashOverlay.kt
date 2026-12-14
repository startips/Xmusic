package com.startips.xmusic.ui.splash

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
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
  const val MIN_DISPLAY_MS = 1950L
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
 * Hardware-accelerated Material 3 Expressive "Harmonic Morph" cold-start splash view.
 *
 * Choreography:
 * 1. Tonal surface backdrop with ultra-soft ambient washes and anti-banding dither noise.
 * 2. Expanding wavy acoustic pulse rings echoing Xmusic's signature WavyProgressBar.
 * 3. Morphing 8-lobe M3E scallop ("cookie") badge container entering with spring overshoot.
 * 4. Staggered 3-layer Xmusic brand vector emblem with subtle post-settle diagonal sheen.
 * 5. Minimalist "Xmusic" wordmark and 3-bar breathing acoustic pill beneath the badge.
 */
private class XmusicSplashView(
  context: Context,
  private val palette: SplashPalette,
  private val reducedMotion: Boolean,
  private val onTapSkip: () -> Unit,
) : View(context) {

  companion object {
    private const val EXIT_DURATION_MS = 340f
    private const val FAST_EXIT_DURATION_MS = 200f
    private const val REDUCED_EXIT_DURATION_MS = 120f
    private const val WORDMARK_TEXT = "Xmusic"

    private const val RAW_CENTER_X = 53.68f
    private const val RAW_CENTER_Y = 54.16f
    private const val RAW_WIDTH = 54.46f
    private const val RAW_HEIGHT = 58.55f

    private const val SCALLOP_SEGMENTS = 96
    private const val RING_SEGMENTS = 84
    private const val TWO_PI = (PI * 2.0).toFloat()
    private val PULSE_STARTS_MS = floatArrayOf(260f, 580f)
    private const val PULSE_DURATION_MS = 1450f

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

  // Three-layer brand colors
  private val emblemLeftColor: Int
  private val emblemRightColor: Int
  private val emblemOverlapColor: Int

  // Pre-allocated paints, shaders, matrices & paths (zero per-frame GC)
  private val bgPaint = Paint(Paint.DITHER_FLAG).apply { color = palette.backgroundColor }
  private val washPaints = Array(2) { Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG) }
  private val washShaders = arrayOfNulls<RadialGradient>(2)
  private val shaderMatrix = Matrix()
  private val noisePaint = Paint(Paint.DITHER_FLAG)

  private val pulseRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
  }
  private val pulseRingPath = Path()

  private val scallopFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.FILL
    color = palette.primaryContainerColor
  }
  private val scallopRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeWidth = 1.4f * density
    color = withAlpha(palette.primaryColor, if (palette.isDark) 0.24f else 0.18f)
  }
  private val scallopPath = Path()

  private val rawEmblemPaths = buildRawEmblemPaths()
  private val scaledLeftPath = Path()
  private val scaledRightPath = Path()
  private val scaledOverlapPath = Path()
  private val emblemUnionPath = Path()
  private val emblemLeftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val emblemRightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val emblemOverlapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private var sheenShader: LinearGradient? = null

  private val wordmarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = palette.onSurfaceColor
    textAlign = Paint.Align.CENTER
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
  }
  private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val barRect = RectF()
  private val barColors = intArrayOf(palette.primaryColor, palette.secondaryColor, palette.tertiaryColor)

  // Layout metrics
  private var badgeCenterX = 0f
  private var badgeCenterY = 0f
  private var badgeRadius = 0f
  private var emblemW = 0f
  private var emblemH = 0f
  private var wordmarkY = 0f
  private var sonicPillY = 0f
  private var isLandscape = false

  private val startUptimeMs = SystemClock.uptimeMillis()
  private var isExiting = false
  private var exitEndDispatched = false
  private var exitStartMs = 0L
  private var onExitEnd: (() -> Unit)? = null
  private var exitDurationMs = EXIT_DURATION_MS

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

    buildWashShader(0, palette.primaryColor, if (palette.isDark) 0.13f else 0.08f)
    buildWashShader(1, palette.tertiaryColor, if (palette.isDark) 0.10f else 0.06f)
  }

  private fun buildWashShader(idx: Int, baseColor: Int, peakAlpha: Float) {
    val stops = floatArrayOf(0f, 0.45f, 0.78f, 1f)
    val falloff = floatArrayOf(1f, 0.50f, 0.15f, 0f)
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

    badgeCenterX = wf * 0.5f
    badgeCenterY = hf * (if (isLandscape) 0.43f else 0.45f)

    val badgeDiameter = if (isLandscape) {
      (minDim * 0.28f).coerceIn(92f * density, 116f * density)
    } else {
      (minDim * 0.34f).coerceIn(118f * density, 148f * density)
    }
    badgeRadius = badgeDiameter * 0.5f

    emblemH = badgeRadius * 1.08f
    emblemW = emblemH * (RAW_WIDTH / RAW_HEIGHT)

    wordmarkPaint.textSize = spToPx(if (isLandscape) 20f else 24f)
    wordmarkY = badgeCenterY + badgeRadius + (if (isLandscape) 34f else 44f) * density
    sonicPillY = wordmarkY + (if (isLandscape) 16f else 20f) * density

    // Transform brand vector paths centered at (0, 0)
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

    sheenShader = LinearGradient(
      -emblemW * 0.5f,
      -emblemH * 0.5f,
      emblemW * 0.5f,
      emblemH * 0.5f,
      intArrayOf(
        Color.TRANSPARENT,
        withAlpha(Color.WHITE, if (palette.isDark) 0.24f else 0.34f),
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

  private fun buildScallopPath(radius: Float, lobeDepth: Float) {
    scallopPath.reset()
    for (i in 0..SCALLOP_SEGMENTS) {
      val theta = (i.toFloat() / SCALLOP_SEGMENTS) * TWO_PI
      val r = SplashTimingPolicy.morphScallopRadius(radius, theta, lobeDepth, lobes = 8)
      val x = r * cos(theta)
      val y = r * sin(theta)
      if (i == 0) scallopPath.moveTo(x, y) else scallopPath.lineTo(x, y)
    }
    scallopPath.close()
  }

  private fun buildWavyRingPath(cx: Float, cy: Float, radius: Float, amp: Float, phase: Float) {
    pulseRingPath.reset()
    for (i in 0..RING_SEGMENTS) {
      val theta = (i.toFloat() / RING_SEGMENTS) * TWO_PI
      val r = radius + amp * sin(6f * theta + phase)
      val x = cx + r * cos(theta)
      val y = cy + r * sin(theta)
      if (i == 0) pulseRingPath.moveTo(x, y) else pulseRingPath.lineTo(x, y)
    }
    pulseRingPath.close()
  }

  override fun onDraw(canvas: Canvas) {
    val w = width.toFloat()
    val h = height.toFloat()
    if (w <= 0f || h <= 0f) return

    val now = SystemClock.uptimeMillis()
    val elapsedMs = if (reducedMotion) 1400f else (now - startUptimeMs).toFloat()
    val tSec = elapsedMs / 1000f

    var exitBadgeScale = 1f
    var exitEmblemScale = 1f
    var exitLiftPx = 0f
    if (isExiting) {
      val ep = ((now - exitStartMs) / exitDurationMs).coerceIn(0f, 1f)
      val eased = easeOutCubic(ep)
      val nextAlpha = 1f - eased
      if (ep >= 0.94f || nextAlpha <= 0.01f) {
        alpha = 0f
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
        exitBadgeScale = 1f + 0.22f * eased
        exitEmblemScale = 1f + 0.06f * eased
        exitLiftPx = -8f * density * eased
      }
    } else if (alpha != 1f) {
      alpha = 1f
    }

    // 1. Clean Tonal Surface Backdrop + Ambient Washes + Anti-Banding Noise
    canvas.drawRect(0f, 0f, w, h, bgPaint)
    val awaken = if (reducedMotion) 1f else easeOutCubic((elapsedMs / 360f).coerceIn(0f, 1f))
    val maxDim = max(w, h)
    drawAmbientWash(
      canvas,
      0,
      w * 0.22f,
      h * 0.26f,
      maxDim * 0.56f,
      awaken,
    )
    drawAmbientWash(
      canvas,
      1,
      w * 0.80f,
      h * 0.72f,
      maxDim * 0.54f,
      awaken,
    )
    canvas.drawRect(0f, 0f, w, h, noisePaint)

    val cy = badgeCenterY + exitLiftPx

    // 2. Expanding Acoustic Wavy Pulse Rings (skipped in reduced motion)
    if (!reducedMotion) {
      for (i in PULSE_STARTS_MS.indices) {
        val localMs = elapsedMs - PULSE_STARTS_MS[i]
        if (localMs > 0f && localMs < PULSE_DURATION_MS) {
          val p = (localMs / PULSE_DURATION_MS).coerceIn(0f, 1f)
          val eased = easeOutCubic(p)
          val ringR = badgeRadius * (1.02f + 1.15f * eased)
          val ringAmp = (2.8f - 1.6f * p) * density
          val ringAlpha = (1f - p).pow(2.1f) * (if (palette.isDark) 0.36f else 0.26f)
          pulseRingPaint.color = withAlpha(
            if (i == 0) palette.primaryColor else palette.tertiaryColor,
            ringAlpha,
          )
          pulseRingPaint.strokeWidth = (2.2f - 1.0f * p) * density
          buildWavyRingPath(badgeCenterX, cy, ringR, ringAmp, tSec * 1.4f + i * 1.2f)
          canvas.drawPath(pulseRingPath, pulseRingPaint)
        }
      }
    }

    // 3. Morphing 8-Lobe M3E Scallop ("Cookie") Badge Container
    val badgeT = if (reducedMotion) 1f else (elapsedMs / 540f).coerceIn(0f, 1f)
    val badgeSpring = SplashTimingPolicy.springOvershoot(badgeT)
    val badgeScale = (0.52f + 0.48f * badgeSpring) * exitBadgeScale
    val lobeDepth = 0.068f * badgeSpring.coerceAtLeast(0f)
    val introRot = if (reducedMotion) 0f else -18f + 24f * easeOutCubic((elapsedMs / 700f).coerceIn(0f, 1f))
    val driftRot = if (reducedMotion) 0f else (tSec * 10f)
    val totalBadgeRot = introRot + driftRot

    buildScallopPath(badgeRadius, lobeDepth)
    canvas.save()
    canvas.translate(badgeCenterX, cy)
    canvas.scale(badgeScale, badgeScale)
    canvas.rotate(totalBadgeRot)
    scallopFillPaint.alpha = (255f * easeOutCubic((elapsedMs / 240f).coerceIn(0f, 1f))).roundToInt()
    canvas.drawPath(scallopPath, scallopFillPaint)
    canvas.drawPath(scallopPath, scallopRimPaint)
    canvas.restore()

    // 4. Staggered 3-Layer Xmusic Vector Emblem
    val leftT = if (reducedMotion) 1f else ((elapsedMs - 110f) / 450f).coerceIn(0f, 1f)
    val rightT = if (reducedMotion) 1f else ((elapsedMs - 190f) / 470f).coerceIn(0f, 1f)
    val overlapT = if (reducedMotion) 1f else ((elapsedMs - 290f) / 410f).coerceIn(0f, 1f)

    val leftSpring = SplashTimingPolicy.springOvershoot(leftT)
    val rightSpring = SplashTimingPolicy.springOvershoot(rightT)
    val overlapSpring = SplashTimingPolicy.springOvershoot(overlapT)

    canvas.save()
    canvas.translate(badgeCenterX, cy)
    canvas.scale(exitEmblemScale, exitEmblemScale)

    // Left diagonal bar
    if (leftT > 0f) {
      canvas.save()
      val s = 0.72f + 0.28f * leftSpring
      val offset = (1f - easeOutCubic(leftT)) * 6f * density
      canvas.translate(-offset, -offset)
      canvas.scale(s, s)
      emblemLeftPaint.alpha = (255f * easeOutCubic((leftT * 1.6f).coerceIn(0f, 1f))).roundToInt()
      canvas.drawPath(scaledLeftPath, emblemLeftPaint)
      canvas.restore()
    }

    // Right musical note
    if (rightT > 0f) {
      canvas.save()
      val s = 0.74f + 0.26f * rightSpring
      val offsetY = (1f - easeOutCubic(rightT)) * 8f * density
      canvas.translate(0f, offsetY)
      canvas.scale(s, s)
      emblemRightPaint.alpha = (255f * easeOutCubic((rightT * 1.6f).coerceIn(0f, 1f))).roundToInt()
      canvas.drawPath(scaledRightPath, emblemRightPaint)
      canvas.restore()
    }

    // Center overlap diamond
    if (overlapT > 0f) {
      canvas.save()
      val s = 0.55f + 0.45f * overlapSpring
      canvas.scale(s, s)
      emblemOverlapPaint.alpha = (255f * easeOutCubic((overlapT * 1.8f).coerceIn(0f, 1f))).roundToInt()
      canvas.drawPath(scaledOverlapPath, emblemOverlapPaint)
      canvas.restore()
    }

    // Subtle diagonal specular sheen sweep post-settle
    if (!reducedMotion) {
      val sheenT = ((elapsedMs - 720f) / 560f).coerceIn(0f, 1f)
      if (sheenT > 0f && sheenT < 1f && sheenShader != null) {
        canvas.save()
        canvas.clipPath(emblemUnionPath)
        val sweep = (-1.15f + 2.30f * easeOutCubic(sheenT)) * emblemW
        shaderMatrix.reset()
        shaderMatrix.setTranslate(sweep, sweep * 0.4f)
        sheenShader?.setLocalMatrix(shaderMatrix)
        sheenPaint.alpha = (255f * sin(sheenT * PI).toFloat()).roundToInt()
        canvas.drawRect(-emblemW * 0.65f, -emblemH * 0.65f, emblemW * 0.65f, emblemH * 0.65f, sheenPaint)
        canvas.restore()
      }
    }
    canvas.restore()

    // 5. Minimalist Brand Wordmark + 3-Bar M3E Sonic Pill
    val wmT = if (reducedMotion) 1f else ((elapsedMs - 400f) / 500f).coerceIn(0f, 1f)
    if (wmT > 0f) {
      val wmEased = easeOutCubic(wmT)
      val dy = (1f - wmEased) * 14f * density + exitLiftPx * 0.5f
      wordmarkPaint.alpha = (255f * wmEased).roundToInt()
      canvas.drawText(WORDMARK_TEXT, badgeCenterX, wordmarkY + dy, wordmarkPaint)
    }

    val pillT = if (reducedMotion) 1f else ((elapsedMs - 560f) / 480f).coerceIn(0f, 1f)
    if (pillT > 0f) {
      val pillAlpha = easeOutCubic(pillT)
      val barW = 4.2f * density
      val barGap = 5.2f * density
      val totalW = barW * 3f + barGap * 2f
      val startX = badgeCenterX - totalW * 0.5f
      val baseY = sonicPillY + exitLiftPx * 0.4f
      val radius = barW * 0.5f

      for (i in 0 until 3) {
        val wave = if (reducedMotion) {
          if (i == 1) 1f else 0.55f
        } else {
          0.45f + 0.55f * (0.5f + 0.5f * sin(tSec * 4.2f + i * 1.15f))
        }
        val barH = (5f + 9f * wave) * density
        val left = startX + i * (barW + barGap)
        barRect.set(left, baseY - barH * 0.5f, left + barW, baseY + barH * 0.5f)
        barPaint.color = withAlpha(barColors[i], pillAlpha * 0.88f)
        canvas.drawRoundRect(barRect, radius, radius, barPaint)
      }
    }

    if (!reducedMotion || isExiting) {
      postInvalidateOnAnimation()
    }
  }
}
