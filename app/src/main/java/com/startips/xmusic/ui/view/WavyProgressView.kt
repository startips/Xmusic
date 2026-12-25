package com.startips.xmusic.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.startips.xmusic.core.util.PowerSaveMonitor
import android.view.View
import com.startips.xmusic.playback.dsp.AudioSpectrumEngine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * M3 Expressive wavy progress indicator for PlayDetail and PlayerBar.
 *
 * Draws a gentle animated sine wave on the played portion while playing and
 * smoothly eases to a crisp flat track when paused or dragging.
 */
class WavyProgressView(context: Context) : View(context) {
  companion object {
    const val MODE_OFF = "off"
    const val MODE_BARS = "bars"
    const val MODE_RIBBON = "ribbon"
    const val MODE_DOTS = "dots"
    private const val TWO_PI = (PI * 2.0).toFloat()
    private const val EPSILON = 0.005f
    private const val BANDS = AudioSpectrumEngine.BAND_COUNT
    private const val DOT_MAX_COLS = 72
    private const val DOT_COL_PITCH_DP = 5.6f
    private const val DOT_ROW_PITCH_DP = 4.2f
    private const val DOT_RADIUS_DP = 1.55f
    private const val DOT_PEAK_DECAY_PER_SEC = 1.6f
    private val DOT_TIER_ALPHAS = floatArrayOf(1f, 0.86f, 0.70f, 0.54f, 0.42f)

    private fun clamp01(value: Float): Float = when {
      value.isNaN() || value < 0f -> 0f
      value > 1f -> 1f
      else -> value
    }

    private fun scaleAlpha(color: Int, factor: Float): Int {
      val a = (Color.alpha(color) * factor).roundToInt().coerceIn(0, 255)
      return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun blendColor(from: Int, to: Int, ratio: Float): Int {
      val t = clamp01(ratio)
      val inv = 1f - t
      val r = (Color.red(from) * inv + Color.red(to) * t).roundToInt().coerceIn(0, 255)
      val g = (Color.green(from) * inv + Color.green(to) * t).roundToInt().coerceIn(0, 255)
      val b = (Color.blue(from) * inv + Color.blue(to) * t).roundToInt().coerceIn(0, 255)
      return Color.argb(255, r, g, b)
    }
  }

  private var activeColorInt = 0xFF4DAF7C.toInt()
  private var bufferedColorInt = 0x474DAF7C
  private var trackColorInt = 0x28000000
  private var secondaryColorInt = 0xFF3B82CE.toInt()
  private var tertiaryColorInt = 0xFF7C5CCC.toInt()
  private var hasSecondaryColor = false
  private var hasTertiaryColor = false
  private var visualizerMode = MODE_OFF

  private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
    color = activeColorInt
  }
  private val bufferedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    color = bufferedColorInt
  }
  private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    color = trackColorInt
  }
  private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.FILL
    color = activeColorInt
  }
  private val wavePath = Path()
  private val thumbRect = RectF()

  // Fused audio spectrum state (zero-GC)
  private var powerSaveMode = false
  private var spectrumRegistered = false
  private var spectrumFactor = 0f
  private val rawBands = FloatArray(BANDS)
  private val smoothBands = FloatArray(BANDS)
  private val displayBands = FloatArray(BANDS)
  private val barEdgeTaper = FloatArray(BANDS) { i ->
    val norm = i.toFloat() / (BANDS - 1).toFloat()
    (0.42 + 0.58 * sin(PI * norm)).toFloat()
  }
  private val barRect = RectF()
  private val capsuleActivePaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val capsuleBufferedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val capsuleInactivePaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val dotPeakLevels = FloatArray(DOT_MAX_COLS)
  private val dotActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val dotBufferedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val dotInactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val dotPeakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private var shadersDirty = true
  private var cachedShaderW = -1
  private var cachedShaderH = -1

  private var progress = 0f
  private var buffered = 0f
  private var playing = false
  private var dragging = false

  private var amplitudeDp = 2.3f
  private var wavelengthDp = 34f
  private var waveSpeed = 1.8f
  private var strokeWidthDp = 3.4f
  private var inactiveStrokeWidthDp = 3.0f
  private var showThumb = true
  private var thumbGapDp = 5.5f
  private var thumbWidthDp = 4.5f
  private var thumbHeightDp = 17f

  private var ampFactor = 0f
  private var dragFactor = 0f
  private var phaseRad = 0f
  private var lastFrameNs = 0L

  private var isAttached = false
  private var windowVisible = true
  private var frameScheduled = false
  private var hasDrawnOnce = false

  private val frameRunnable = Runnable {
    frameScheduled = false
    invalidate()
  }

  init {
    refreshPowerSaveState()
    setWillNotDraw(false)
  }

  private var powerSaveUnsubscribe: (() -> Unit)? = null

  private fun refreshPowerSaveState() {
    powerSaveMode = PowerSaveMonitor.isPowerSaveMode(context)
  }

  private fun isSpectrumMode(): Boolean =
    visualizerMode == MODE_BARS || visualizerMode == MODE_RIBBON

  private fun syncSpectrumRegistration() {
    val want = isAttached && windowVisible && isShown && playing && !dragging && !powerSaveMode && isSpectrumMode()
    if (want == spectrumRegistered) return
    spectrumRegistered = want
    if (want) {
      AudioSpectrumEngine.registerConsumer()
    } else {
      AudioSpectrumEngine.unregisterConsumer()
    }
  }

  private fun maxBandEnergy(): Float {
    var m = 0f
    for (i in 0 until BANDS) {
      if (smoothBands[i] > m) m = smoothBands[i]
    }
    return m
  }

  fun setVisualizerMode(mode: String?) {
    val next = when (mode) {
      MODE_BARS -> MODE_BARS
      MODE_RIBBON, MODE_DOTS -> MODE_RIBBON
      else -> MODE_OFF
    }
    if (this.visualizerMode == next) {
      syncSpectrumRegistration()
      return
    }
    this.visualizerMode = next
    shadersDirty = true
    lastFrameNs = 0L
    syncSpectrumRegistration()
    scheduleNextFrameIfNeeded()
    invalidate()
  }

  fun setSecondaryColor(color: Int) {
    if (!hasSecondaryColor || secondaryColorInt != color) {
      secondaryColorInt = color
      hasSecondaryColor = true
      shadersDirty = true
      invalidate()
    }
  }

  fun setTertiaryColor(color: Int) {
    if (!hasTertiaryColor || tertiaryColorInt != color) {
      tertiaryColorInt = color
      hasTertiaryColor = true
      shadersDirty = true
      invalidate()
    }
  }

  fun setProgress(progress: Float) {
    val next = clamp01(progress)
    if (abs(this.progress - next) > 0.0001f) {
      this.progress = next
      invalidate()
    }
  }

  fun setBuffered(buffered: Float) {
    val next = clamp01(buffered)
    if (abs(this.buffered - next) > 0.0001f) {
      this.buffered = next
      invalidate()
    }
  }

  fun setPlaying(playing: Boolean) {
    refreshPowerSaveState()
    if (this.playing == playing) {
      syncSpectrumRegistration()
      scheduleNextFrameIfNeeded()
      return
    }
    this.playing = playing
    lastFrameNs = 0L
    syncSpectrumRegistration()
    scheduleNextFrameIfNeeded()
    invalidate()
  }

  fun setDragging(dragging: Boolean) {
    if (this.dragging == dragging) return
    this.dragging = dragging
    lastFrameNs = 0L
    syncSpectrumRegistration()
    scheduleNextFrameIfNeeded()
    invalidate()
  }

  fun setActiveColor(color: Int) {
    if (activeColorInt != color) {
      activeColorInt = color
      activePaint.color = color
      thumbPaint.color = color
      shadersDirty = true
      invalidate()
    }
  }

  fun setBufferedColor(color: Int) {
    if (bufferedColorInt != color) {
      bufferedColorInt = color
      bufferedPaint.color = color
      shadersDirty = true
      invalidate()
    }
  }

  fun setTrackColor(color: Int) {
    if (trackColorInt != color) {
      trackColorInt = color
      trackPaint.color = color
      shadersDirty = true
      invalidate()
    }
  }

  fun setAmplitude(amplitudeDp: Float) {
    val next = max(0f, amplitudeDp)
    if (this.amplitudeDp != next) {
      this.amplitudeDp = next
      invalidate()
    }
  }

  fun setWavelength(wavelengthDp: Float) {
    val next = max(8f, wavelengthDp)
    if (this.wavelengthDp != next) {
      this.wavelengthDp = next
      invalidate()
    }
  }

  fun setWaveSpeed(waveSpeed: Float) {
    val next = max(0f, waveSpeed)
    if (this.waveSpeed != next) {
      this.waveSpeed = next
      invalidate()
    }
  }

  fun setStrokeWidthDp(strokeWidthDp: Float) {
    val next = max(1f, strokeWidthDp)
    if (this.strokeWidthDp != next) {
      this.strokeWidthDp = next
      invalidate()
    }
  }

  fun setInactiveStrokeWidthDp(inactiveStrokeWidthDp: Float) {
    val next = max(1f, inactiveStrokeWidthDp)
    if (this.inactiveStrokeWidthDp != next) {
      this.inactiveStrokeWidthDp = next
      invalidate()
    }
  }

  fun setShowThumb(showThumb: Boolean) {
    if (this.showThumb != showThumb) {
      this.showThumb = showThumb
      syncSpectrumRegistration()
      scheduleNextFrameIfNeeded()
      invalidate()
    }
  }

  fun setThumbGapDp(thumbGapDp: Float) {
    val next = max(0f, thumbGapDp)
    if (this.thumbGapDp != next) {
      this.thumbGapDp = next
      invalidate()
    }
  }

  fun setThumbWidthDp(thumbWidthDp: Float) {
    val next = max(1f, thumbWidthDp)
    if (this.thumbWidthDp != next) {
      this.thumbWidthDp = next
      invalidate()
    }
  }

  fun setThumbHeightDp(thumbHeightDp: Float) {
    val next = max(2f, thumbHeightDp)
    if (this.thumbHeightDp != next) {
      this.thumbHeightDp = next
      invalidate()
    }
  }

  private fun shouldAnimate(): Boolean {
    val targetDrag = if (dragging) 1f else 0f
    if (isSpectrumMode()) {
      val targetSpec = if (playing && !dragging && !powerSaveMode) 1f else 0f
      return isAttached && windowVisible && isShown && (
        (playing && !dragging && !powerSaveMode) ||
          abs(targetSpec - spectrumFactor) >= EPSILON ||
          maxBandEnergy() > 0.004f ||
          abs(targetDrag - dragFactor) >= EPSILON
        )
    }
    val targetAmp = if (playing && !dragging) 1f else 0f
    return isAttached && windowVisible && isShown && (
      (playing && !dragging) ||
        abs(targetAmp - ampFactor) >= EPSILON ||
        abs(targetDrag - dragFactor) >= EPSILON
      )
  }

  private fun scheduleNextFrameIfNeeded() {
    if (shouldAnimate() && !frameScheduled) {
      frameScheduled = true
      postOnAnimation(frameRunnable)
    }
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    isAttached = true
    refreshPowerSaveState()
    powerSaveUnsubscribe?.invoke()
    powerSaveUnsubscribe = PowerSaveMonitor.addListener(context) { enabled ->
      post {
        if (powerSaveMode != enabled) {
          powerSaveMode = enabled
          syncSpectrumRegistration()
          if (enabled) {
            removeCallbacks(frameRunnable)
            frameScheduled = false
          } else {
            scheduleNextFrameIfNeeded()
          }
          invalidate()
        }
      }
    }
    lastFrameNs = 0L
    syncSpectrumRegistration()
    scheduleNextFrameIfNeeded()
  }

  override fun onDetachedFromWindow() {
    isAttached = false
    powerSaveUnsubscribe?.invoke()
    powerSaveUnsubscribe = null
    removeCallbacks(frameRunnable)
    frameScheduled = false
    lastFrameNs = 0L
    syncSpectrumRegistration()
    super.onDetachedFromWindow()
  }

  override fun onWindowVisibilityChanged(visibility: Int) {
    super.onWindowVisibilityChanged(visibility)
    windowVisible = visibility == VISIBLE
    lastFrameNs = 0L
    if (windowVisible) refreshPowerSaveState()
    syncSpectrumRegistration()
    if (windowVisible) {
      scheduleNextFrameIfNeeded()
      invalidate()
    } else {
      removeCallbacks(frameRunnable)
      frameScheduled = false
    }
  }

  override fun onVisibilityChanged(changedView: View, visibility: Int) {
    super.onVisibilityChanged(changedView, visibility)
    lastFrameNs = 0L
    if (visibility == VISIBLE) refreshPowerSaveState()
    syncSpectrumRegistration()
    if (visibility == VISIBLE) {
      scheduleNextFrameIfNeeded()
      invalidate()
    } else {
      removeCallbacks(frameRunnable)
      frameScheduled = false
    }
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w, h, oldw, oldh)
    shadersDirty = true
  }

  private fun ensureSpectrumShaders(w: Int, h: Int) {
    if (!shadersDirty && cachedShaderW == w && cachedShaderH == h) return
    cachedShaderW = w
    cachedShaderH = h
    shadersDirty = false

    val resolvedSecondary = if (hasSecondaryColor) secondaryColorInt else activeColorInt
    val resolvedTertiary = if (hasTertiaryColor) tertiaryColorInt else resolvedSecondary

    capsuleActivePaint.shader = LinearGradient(
      0f, 0f, 0f, h.toFloat(),
      activeColorInt, resolvedSecondary, Shader.TileMode.CLAMP,
    )

    val dotGrad = LinearGradient(
      0f, 0f, w.toFloat(), 0f,
      intArrayOf(activeColorInt, resolvedSecondary, resolvedTertiary),
      floatArrayOf(0f, 0.55f, 1f),
      Shader.TileMode.CLAMP,
    )
    dotActivePaint.shader = dotGrad
    dotPeakPaint.shader = dotGrad
  }

  private fun drawWavySegment(
    canvas: Canvas,
    x1: Float,
    x2: Float,
    cy: Float,
    ampPx: Float,
    wavelengthPx: Float,
    fadeLenPx: Float,
    density: Float,
  ) {
    wavePath.reset()
    val step = max(2f, density * 1.5f)
    val k = TWO_PI / max(8f * density, wavelengthPx)
    var started = false
    var x = x1
    while (x < x2) {
      val edgeFade = min(1f, min((x - x1) / fadeLenPx, (x2 - x) / fadeLenPx))
      val y = cy + sin((x * k - phaseRad).toDouble()).toFloat() * ampPx * max(0f, edgeFade)
      if (!started) {
        wavePath.moveTo(x, y)
        started = true
      } else {
        wavePath.lineTo(x, y)
      }
      x += step
    }
    if (!started) {
      wavePath.moveTo(x1, cy)
    }
    wavePath.lineTo(x2, cy)
    canvas.drawPath(wavePath, activePaint)
  }

  override fun onDraw(canvas: Canvas) {
    frameScheduled = false
    val width = width
    val height = height
    if (width <= 0 || height <= 0) return

    val nowNs = System.nanoTime()
    var dt = 0f
    if (lastFrameNs != 0L) {
      val rawDt = (nowNs - lastFrameNs) / 1_000_000_000.0
      if (rawDt > 0.0) {
        dt = min(rawDt, 0.05).toFloat()
      }
    }
    lastFrameNs = nowNs

    val spectrumActive = isSpectrumMode()
    val targetAmp = if (!spectrumActive && playing && !dragging) 1f else 0f
    val targetDrag = if (dragging) 1f else 0f
    val targetSpec = if (spectrumActive && playing && !dragging && !powerSaveMode) 1f else 0f
    if (!hasDrawnOnce) {
      hasDrawnOnce = true
      ampFactor = targetAmp
      dragFactor = targetDrag
      spectrumFactor = targetSpec
    } else if (dt > 0f) {
      ampFactor += (targetAmp - ampFactor) * min(1f, dt * 11f)
      if (abs(targetAmp - ampFactor) < EPSILON) ampFactor = targetAmp

      dragFactor += (targetDrag - dragFactor) * min(1f, dt * 14f)
      if (abs(targetDrag - dragFactor) < EPSILON) dragFactor = targetDrag

      val specRate = if (targetSpec > spectrumFactor) 1f - exp(-dt * 9.0f) else 1f - exp(-dt * 7.5f)
      spectrumFactor += (targetSpec - spectrumFactor) * specRate
      if (abs(targetSpec - spectrumFactor) < 0.004f) spectrumFactor = targetSpec

      if ((!spectrumActive || visualizerMode == MODE_RIBBON) && playing && !dragging) {
        phaseRad = (phaseRad + dt * waveSpeed) % TWO_PI
      }
    }

    val density = resources.displayMetrics.density
    val cy = height * 0.5f
    val wavelengthPx = wavelengthDp * density

    if (spectrumActive) {
      val dtSec = if (dt > 0f) dt else 0.016f
      val hasAudio = playing && !dragging && !powerSaveMode &&
        AudioSpectrumEngine.sampleSpectrum(rawBands, null, nowNs)
      val atk = 1.0f - exp(-dtSec * 20.0f)
      val dec = 1.0f - exp(-dtSec * 7.5f)
      for (i in 0 until BANDS) {
        val target = if (hasAudio) rawBands[i] else 0f
        val cur = smoothBands[i]
        smoothBands[i] = cur + (target - cur) * (if (target > cur) atk else dec)
      }
      for (i in 0 until BANDS) {
        val prev = smoothBands[max(0, i - 1)]
        val cur = smoothBands[i]
        val next = smoothBands[min(BANDS - 1, i + 1)]
        displayBands[i] = prev * 0.20f + cur * 0.60f + next * 0.20f
      }

      drawFusedSpectrumBar(canvas, width, height, cy, density, dtSec)
      scheduleNextFrameIfNeeded()
      return
    }

    if (showThumb) {
      trackPaint.color = trackColorInt
      bufferedPaint.color = bufferedColorInt
      activePaint.color = activeColorInt
      val curThumbW = (thumbWidthDp + 1.2f * dragFactor) * density
      val curThumbH = (thumbHeightDp + 4.0f * dragFactor) * density
      val padX = max(curThumbW * 0.5f + 2f * density, strokeWidthDp * 0.5f * density)
      val trackStart = padX
      val trackEnd = width - padX
      val trackW = max(1f, trackEnd - trackStart)
      val curX = trackStart + trackW * progress
      val bufX = trackStart + trackW * max(progress, buffered)
      val gapPx = thumbGapDp * density
      val activeEnd = max(trackStart, curX - curThumbW * 0.5f - gapPx)
      val inactiveStart = min(trackEnd, curX + curThumbW * 0.5f + gapPx)

      val rightStrokePx = inactiveStrokeWidthDp * density
      trackPaint.strokeWidth = rightStrokePx
      bufferedPaint.strokeWidth = rightStrokePx

      if (inactiveStart < trackEnd) {
        canvas.drawLine(inactiveStart, cy, trackEnd, cy, trackPaint)
        if (bufX > inactiveStart) {
          canvas.drawLine(inactiveStart, cy, min(trackEnd, bufX), cy, bufferedPaint)
        }
      }

      val curAmp = amplitudeDp * density * ampFactor
      if (activeEnd > trackStart) {
        if (curAmp > 0.15f && activeEnd - trackStart > 2f * density) {
          activePaint.strokeWidth = strokeWidthDp * density
          drawWavySegment(canvas, trackStart, activeEnd, cy, curAmp, wavelengthPx, 8f * density, density)
        } else {
          activePaint.strokeWidth = (strokeWidthDp + 0.4f) * density
          canvas.drawLine(trackStart, cy, activeEnd, cy, activePaint)
        }
      }

      thumbRect.set(
        curX - curThumbW * 0.5f,
        cy - curThumbH * 0.5f,
        curX + curThumbW * 0.5f,
        cy + curThumbH * 0.5f,
      )
      canvas.drawRoundRect(thumbRect, curThumbW * 0.5f, curThumbW * 0.5f, thumbPaint)
    } else {
      trackPaint.color = trackColorInt
      bufferedPaint.color = bufferedColorInt
      activePaint.color = activeColorInt
      val curStrokePx = (strokeWidthDp + 1.2f * dragFactor) * density
      val padX = curStrokePx * 0.5f + 1f * density
      val trackStart = padX
      val trackEnd = width - padX
      val trackW = max(1f, trackEnd - trackStart)
      val curX = trackStart + trackW * progress
      val bufX = trackStart + trackW * max(progress, buffered)

      val rightStrokePx = (inactiveStrokeWidthDp + 1.2f * dragFactor) * density
      trackPaint.strokeWidth = rightStrokePx
      bufferedPaint.strokeWidth = rightStrokePx

      if (curX < trackEnd) {
        canvas.drawLine(curX, cy, trackEnd, cy, trackPaint)
        if (bufX > curX) {
          canvas.drawLine(curX, cy, min(trackEnd, bufX), cy, bufferedPaint)
        }
      }

      val curAmp = amplitudeDp * density * ampFactor
      if (curX > trackStart) {
        activePaint.strokeWidth = curStrokePx
        if (curAmp > 0.1f && curX - trackStart > 2f * density) {
          drawWavySegment(canvas, trackStart, curX, cy, curAmp, wavelengthPx, 6f * density, density)
        } else {
          canvas.drawLine(trackStart, cy, curX, cy, activePaint)
        }
      }
    }

    scheduleNextFrameIfNeeded()
  }

  private fun drawFusedSpectrumBar(
    canvas: Canvas,
    width: Int,
    height: Int,
    cy: Float,
    density: Float,
    dtSec: Float,
  ) {
    ensureSpectrumShaders(width, height)

    val curThumbW = if (showThumb) (thumbWidthDp + 1.2f * dragFactor) * density else 0f
    val curThumbH = if (showThumb) (thumbHeightDp + 4.0f * dragFactor) * density else 0f
    val padX = if (showThumb) {
      max(curThumbW * 0.5f + 2f * density, strokeWidthDp * 0.5f * density)
    } else {
      strokeWidthDp * 0.5f * density
    }
    val trackStart = padX
    val trackEnd = width - padX
    val trackW = max(1f, trackEnd - trackStart)
    val curX = trackStart + trackW * progress
    val bufX = trackStart + trackW * max(progress, buffered)
    val gapPx = if (showThumb) thumbGapDp * density else 0f
    val activeEnd = if (showThumb) max(trackStart, curX - curThumbW * 0.5f - gapPx) else curX
    val inactiveStart = if (showThumb) min(trackEnd, curX + curThumbW * 0.5f + gapPx) else curX
    val isCompact = height <= 18f * density

    val rightStrokePx = inactiveStrokeWidthDp * density
    val ks = spectrumFactor * spectrumFactor * (3f - 2f * spectrumFactor)

    if (ks <= 0.005f) {
      dotPeakLevels.fill(0f)
      trackPaint.color = trackColorInt
      bufferedPaint.color = bufferedColorInt
      activePaint.color = activeColorInt
      trackPaint.strokeWidth = rightStrokePx
      bufferedPaint.strokeWidth = rightStrokePx
      if (inactiveStart < trackEnd) {
        canvas.drawLine(inactiveStart, cy, trackEnd, cy, trackPaint)
        if (bufX > inactiveStart) {
          canvas.drawLine(inactiveStart, cy, min(trackEnd, bufX), cy, bufferedPaint)
        }
      }
      if (activeEnd > trackStart) {
        activePaint.strokeWidth = (strokeWidthDp + 0.4f) * density
        canvas.drawLine(trackStart, cy, activeEnd, cy, activePaint)
      }
      if (showThumb) {
        thumbRect.set(
          curX - curThumbW * 0.5f,
          cy - curThumbH * 0.5f,
          curX + curThumbW * 0.5f,
          cy + curThumbH * 0.5f,
        )
        canvas.drawRoundRect(thumbRect, curThumbW * 0.5f, curThumbW * 0.5f, thumbPaint)
      }
      return
    }

    if (visualizerMode == MODE_BARS) {
      if (ks < 0.995f) {
        val flatFade = 1f - ks
        trackPaint.color = scaleAlpha(trackColorInt, flatFade)
        bufferedPaint.color = scaleAlpha(bufferedColorInt, flatFade)
        activePaint.color = scaleAlpha(activeColorInt, flatFade)
        trackPaint.strokeWidth = rightStrokePx
        bufferedPaint.strokeWidth = rightStrokePx
        if (inactiveStart < trackEnd) {
          canvas.drawLine(inactiveStart, cy, trackEnd, cy, trackPaint)
          if (bufX > inactiveStart) {
            canvas.drawLine(inactiveStart, cy, min(trackEnd, bufX), cy, bufferedPaint)
          }
        }
        if (activeEnd > trackStart) {
          activePaint.strokeWidth = (strokeWidthDp + 0.4f) * density
          canvas.drawLine(trackStart, cy, activeEnd, cy, activePaint)
        }
      }

      capsuleActivePaint.alpha = (ks * 255f).roundToInt().coerceIn(0, 255)
      capsuleBufferedPaint.color = scaleAlpha(bufferedColorInt, ks)
      val baseInactive = Color.argb(
        max(Color.alpha(trackColorInt), 115),
        Color.red(trackColorInt),
        Color.green(trackColorInt),
        Color.blue(trackColorInt),
      )
      capsuleInactivePaint.color = scaleAlpha(baseInactive, ks)

      val slotW = trackW / BANDS.toFloat()
      val barW = if (isCompact) {
        max(1.6f * density, min(slotW * 0.55f, 3.0f * density))
      } else {
        max(2.2f * density, min(slotW * 0.56f, 5.2f * density))
      }
      val radius = barW * 0.5f
      val minHalfH = strokeWidthDp * 0.5f * density
      val maxHalfH = if (isCompact) {
        max(minHalfH + 1.5f * density, height * 0.5f - 1.0f * density)
      } else {
        max(minHalfH + 2f * density, height * 0.5f - 2.5f * density)
      }
      val half = BANDS / 2
      val clearStart = curThumbW * 0.5f + gapPx * 0.25f
      val clearSpan = max(1f, gapPx * 0.75f)

      for (pos in 0 until BANDS) {
        val cx = trackStart + slotW * (pos + 0.5f)
        val clearance = if (showThumb) ((abs(cx - curX) - clearStart) / clearSpan).coerceIn(0f, 1f) else 1f
        if (clearance <= 0.02f) continue

        val distFromCenter = if (pos < half) (half - 1 - pos) else (pos - half)
        val bandIdx = min(BANDS - 1, distFromCenter * 2)
        val energy = (displayBands[bandIdx] * barEdgeTaper[pos]).coerceIn(0f, 1f)
        val halfH = (minHalfH + energy * (maxHalfH - minHalfH) * ks) * clearance

        val paint = when {
          cx <= curX -> capsuleActivePaint
          cx <= bufX -> capsuleBufferedPaint
          else -> capsuleInactivePaint
        }
        barRect.set(cx - radius, cy - halfH, cx + radius, cy + halfH)
        canvas.drawRoundRect(barRect, radius, radius, paint)
      }
    } else {
      // MODE_DOTS (via MODE_RIBBON key): symmetric LED dot-matrix equalizer with smooth peak-hold dots
      if (ks < 0.995f) {
        val flatFade = 1f - ks
        trackPaint.color = scaleAlpha(trackColorInt, flatFade)
        bufferedPaint.color = scaleAlpha(bufferedColorInt, flatFade)
        activePaint.color = scaleAlpha(activeColorInt, flatFade)
        trackPaint.strokeWidth = rightStrokePx
        bufferedPaint.strokeWidth = rightStrokePx
        if (inactiveStart < trackEnd) {
          canvas.drawLine(inactiveStart, cy, trackEnd, cy, trackPaint)
          if (bufX > inactiveStart) {
            canvas.drawLine(inactiveStart, cy, min(trackEnd, bufX), cy, bufferedPaint)
          }
        }
        if (activeEnd > trackStart) {
          activePaint.strokeWidth = (strokeWidthDp + 0.4f) * density
          canvas.drawLine(trackStart, cy, activeEnd, cy, activePaint)
        }
      }

      val colPitchPx = (if (isCompact) 4.2f else DOT_COL_PITCH_DP) * density
      val rowPitchPx = (if (isCompact) 2.6f else DOT_ROW_PITCH_DP) * density
      val baseDotR = (if (isCompact) 1.05f else DOT_RADIUS_DP) * density
      val cols = (trackW / colPitchPx).toInt().coerceIn(12, DOT_MAX_COLS)
      val actualColPitch = trackW / cols.toFloat()
      val padY = (if (isCompact) 1.0f else 3.0f) * density
      val maxRows = ((height * 0.5f - padY) / rowPitchPx).toInt().coerceIn(if (isCompact) 1 else 2, if (isCompact) 2 else 4)
      val half = BANDS / 2
      val clearStart = curThumbW * 0.5f + gapPx * 0.25f
      val clearSpan = max(1f, gapPx * 0.75f)
      val spineAlpha = (ks * 255f).roundToInt().coerceIn(0, 255)
      val baseInactive = Color.argb(
        max(Color.alpha(trackColorInt), 105),
        Color.red(trackColorInt),
        Color.green(trackColorInt),
        Color.blue(trackColorInt),
      )

      for (col in 0 until cols) {
        val cx = trackStart + actualColPitch * (col + 0.5f)
        val clearance = if (showThumb) ((abs(cx - curX) - clearStart) / clearSpan).coerceIn(0f, 1f) else 1f
        if (clearance <= 0.02f) {
          dotPeakLevels[col] = 0f
          continue
        }

        val u = (col + 0.5f) / cols.toFloat()
        val pos = (u * (BANDS - 1)).roundToInt().coerceIn(0, BANDS - 1)
        val distFromCenter = if (pos < half) (half - 1 - pos) else (pos - half)
        val bandIdx = min(BANDS - 1, distFromCenter * 2)
        val edgeTaper = (0.52 + 0.48 * sin(PI * u)).toFloat()
        val travelPulse = 0.05f * (0.5f + 0.5f * sin((u * TWO_PI * 1.6f - phaseRad).toDouble()).toFloat())
        val energy = ((displayBands[bandIdx] * edgeTaper) + travelPulse).coerceIn(0f, 1f)

        val peakCur = dotPeakLevels[col]
        val decayedPeak = max(0f, peakCur - DOT_PEAK_DECAY_PER_SEC * dtSec)
        val nextPeak = if (energy > decayedPeak) energy else decayedPeak
        dotPeakLevels[col] = nextPeak

        val isPlayed = cx <= curX
        val paint = when {
          isPlayed -> dotActivePaint
          cx <= bufX -> dotBufferedPaint
          else -> dotInactivePaint
        }
        val paintBaseColor = when {
          isPlayed -> activeColorInt
          cx <= bufX -> bufferedColorInt
          else -> baseInactive
        }

        // Row 0: crisp center track dot
        val spineR = baseDotR * (0.85f + 0.15f * clearance) * ks
        if (isPlayed) {
          dotActivePaint.alpha = spineAlpha
        } else {
          paint.color = scaleAlpha(paintBaseColor, ks)
        }
        canvas.drawCircle(cx, cy, spineR, paint)

        val litRows = energy * maxRows.toFloat() * ks * (if (isPlayed) 1f else 0.45f)
        val fullLitRows = floor(litRows).toInt()
        for (row in 1..maxRows) {
          val tierAlpha = DOT_TIER_ALPHAS[min(row, DOT_TIER_ALPHAS.lastIndex)]
          val dy = row * rowPitchPx
          val tierScale = 1f - 0.06f * row
          if (row <= fullLitRows) {
            val dotR = baseDotR * tierScale * (0.82f + 0.18f * clearance)
            if (isPlayed) {
              dotActivePaint.alpha = (spineAlpha * tierAlpha).roundToInt().coerceIn(0, 255)
            } else {
              paint.color = scaleAlpha(paintBaseColor, ks * tierAlpha)
            }
            canvas.drawCircle(cx, cy - dy, dotR, paint)
            canvas.drawCircle(cx, cy + dy, dotR, paint)
          } else {
            val frac = litRows - (row - 1)
            if (frac > 0.14f) {
              val dotR = baseDotR * tierScale * (0.55f + 0.45f * frac) * clearance
              if (isPlayed) {
                dotActivePaint.alpha = (spineAlpha * tierAlpha * frac).roundToInt().coerceIn(0, 255)
              } else {
                paint.color = scaleAlpha(paintBaseColor, ks * tierAlpha * frac)
              }
              canvas.drawCircle(cx, cy - dy, dotR, paint)
              canvas.drawCircle(cx, cy + dy, dotR, paint)
            }
          }
        }

        // Peak-hold subtle glint dot on played half
        if (isPlayed) {
          val peakRow = floor(nextPeak * maxRows.toFloat() * ks).toInt()
          if (peakRow in 1..maxRows && peakRow > fullLitRows) {
            val peakDy = peakRow * rowPitchPx
            val peakR = baseDotR * 0.72f * clearance
            dotPeakPaint.alpha = (spineAlpha * 0.62f).roundToInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy - peakDy, peakR, dotPeakPaint)
            canvas.drawCircle(cx, cy + peakDy, peakR, dotPeakPaint)
          }
        }
      }
    }

    if (showThumb) {
      thumbRect.set(
        curX - curThumbW * 0.5f,
        cy - curThumbH * 0.5f,
        curX + curThumbW * 0.5f,
        cy + curThumbH * 0.5f,
      )
      canvas.drawRoundRect(thumbRect, curThumbW * 0.5f, curThumbW * 0.5f, thumbPaint)
    }
  }
}
