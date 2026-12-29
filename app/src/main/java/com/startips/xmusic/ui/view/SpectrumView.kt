package com.startips.xmusic.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import com.startips.xmusic.core.util.PowerSaveMonitor
import android.view.View
import androidx.annotation.RequiresApi
import com.startips.xmusic.playback.dsp.AudioSpectrumEngine
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Native hardware-accelerated M3E Audio Spectrum Visualizer View.
 * Supports beat-reactive atmospheric halos ("ambient"), mirrored capsule bars ("bars"),
 * and 3-layer organic aurora ribbons ("ribbon"), driven zero-GC directly from [AudioSpectrumEngine].
 */
class SpectrumView(context: Context) : View(context) {
  companion object {
    const val MODE_AMBIENT = "ambient"
    const val MODE_BARS = "bars"
    const val MODE_RIBBON = "ribbon"
    private const val BANDS = AudioSpectrumEngine.BAND_COUNT
    private const val LAYER_COUNT = 3
    private val RIBBON_ALPHAS = floatArrayOf(0.16f, 0.26f, 0.42f)
    private val AMBIENT_STOPS = floatArrayOf(0f, 0.16f, 0.32f, 0.48f, 0.64f, 0.78f, 0.90f, 1.0f)
    private val AMBIENT_FALLOFF = floatArrayOf(1.0f, 0.93f, 0.78f, 0.58f, 0.37f, 0.19f, 0.06f, 0.0f)

    private const val AMBIENT_AGSL_SRC = """
      uniform float2 uResolution;
      uniform float uTime;
      uniform float uBass;
      uniform float uMid;
      uniform float uTreble;
      uniform float uPunch;
      uniform float uVisibility;
      uniform float uIntensity;
      uniform float uDarkMode;
      uniform float3 uColor1;
      uniform float3 uColor2;
      uniform float3 uColor3;

      float ign(float2 p) {
        return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
      }

      half4 main(float2 fragCoord) {
        float2 safeRes = max(uResolution, float2(1.0));
        float2 uv = fragCoord / safeRes;
        float t = uTime;

        float2 q = uv * 1.55;
        float w1 = sin(q.x * 2.2 + t * 0.62 + cos(q.y * 1.9 - t * 0.46));
        float w2 = cos(q.y * 2.4 - t * 0.54 + sin(q.x * 2.0 + t * 0.41));
        float2 warped = uv + (0.12 + 0.05 * uBass) * float2(w1, w2);

        // Multi-directional drifting color fields
        float fieldA = 0.5 + 0.5 * sin(warped.y * 2.6 - warped.x * 1.25 + t * 0.44);
        float fieldB = 0.5 + 0.5 * cos(warped.x * 2.4 + warped.y * 1.45 - t * 0.38);
        float fieldC = 0.5 + 0.5 * sin((warped.x - warped.y) * 2.3 + t * 0.50);

        float e1 = (0.30 + 0.70 * fieldA) * (0.42 + 0.58 * uBass);
        float e2 = (0.30 + 0.70 * fieldB) * (0.38 + 0.62 * uMid);
        float e3 = (0.28 + 0.72 * fieldC) * (0.34 + 0.66 * uTreble);
        float eSum = max(e1 + e2 + e3, 0.001);
        float3 rgb = (uColor1 * e1 + uColor2 * e2 + uColor3 * e3) / eSum;

        // Luminous edge-focused perimeter aura + breathing stage pools
        float2 centered = (uv - 0.5) * 2.0;
        float radialDist = length(centered * float2(1.02, 0.86));
        float edgeAura = smoothstep(0.24, 1.32, radialDist);

        float2 topPoolPos = float2(0.5 + 0.24 * sin(t * 0.42), 0.26 + 0.08 * cos(t * 0.35));
        float topPool = exp(-dot(uv - topPoolPos, uv - topPoolPos) * (4.2 - 1.3 * uBass));

        float2 botPoolPos = float2(0.5 + 0.26 * cos(t * 0.36 + 1.4), 0.86 + 0.06 * sin(t * 0.31));
        float botPool = exp(-dot(uv - botPoolPos, uv - botPoolPos) * (4.8 - 1.5 * uMid));

        // Beat-reactive expanding halo crest
        float ringRadius = 0.56 + 0.34 * uBass + 0.20 * uPunch;
        float ringDelta = (radialDist - ringRadius) / 0.34;
        float ringBand = exp(-(ringDelta * ringDelta)) * (0.25 + 0.75 * uPunch);

        float overallEnergy = clamp(uBass * 0.52 + uMid * 0.32 + uTreble * 0.16, 0.0, 1.0);
        float waveMod = 0.82 + 0.18 * (0.5 + 0.5 * sin(warped.x * 3.1 + warped.y * 2.8 + t * 0.75));

        float shapeWeight = (0.36 + 0.72 * edgeAura) + 0.38 * topPool + 0.30 * botPool + 0.42 * ringBand;
        float energyWeight = 0.18 + 0.42 * overallEnergy + 0.22 * uPunch;
        float modeScale = mix(0.84, 1.12, uDarkMode);
        float maxAlpha = mix(0.46, 0.64, uDarkMode);
        float alpha = clamp(energyWeight * shapeWeight * waveMod * modeScale * uIntensity * uVisibility, 0.0, maxAlpha);

        // Luminous boost in dark mode so the halo clearly glows rather than looking muddy
        float lumLift = mix(0.06, 0.24, uDarkMode) * (0.45 + 0.55 * overallEnergy + 0.50 * uPunch);
        rgb = clamp(rgb * (1.0 + lumLift) + float3(lumLift * 0.32), 0.0, 1.0);

        float dither = (ign(fragCoord) - 0.5) / 255.0;
        rgb = clamp(rgb + dither, 0.0, 1.0);

        return half4(half3(rgb * alpha), half(alpha));
      }
    """
  }

  private val density = context.resources.displayMetrics.density

  private var mode: String = MODE_BARS
  private var playing = false
  private var intensity = 1.0f
  private var darkMode = true
  private var primaryColor = 0xFF4DAF7C.toInt()
  private var secondaryColor = 0xFF3B82CE.toInt()
  private var tertiaryColor = 0xFF7C5CCC.toInt()

  private var powerSaveMode = false
  private var isAttached = false
  private var windowVisible = true
  private var consumerRegistered = false
  private var frameScheduled = false
  private var lastFrameNs = 0L

  private val rawBands = FloatArray(BANDS)
  private val smoothBands = FloatArray(BANDS)
  private val displayBands = FloatArray(BANDS)
  private val barEdgeTaper = FloatArray(BANDS) { i ->
    val norm = i.toFloat() / (BANDS - 1).toFloat()
    (0.35 + 0.65 * sin(PI * norm)).toFloat()
  }

  private val barRect = RectF()
  private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val ribbonPaints = Array(LAYER_COUNT) { Paint(Paint.ANTI_ALIAS_FLAG) }
  private val crestPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
    strokeWidth = 1.5f * density
  }
  private val ribbonPaths = Array(LAYER_COUNT) { Path() }
  private val crestPath = Path()
  private val pointX = FloatArray(BANDS + 2)
  private val pointY = FloatArray(BANDS + 2)

  // Zero-GC state for "ambient" atmospheric halo mode
  private val energyBuf = FloatArray(3)
  private var smoothBass = 0f
  private var slowBass = 0f
  private var bassPunch = 0f
  private var smoothMid = 0f
  private var smoothTreble = 0f
  private var ambientVisibility = 0f
  private var hadAmbientAudio = false
  private var ambientPhase = 0f
  private val ambientPaints = Array(LAYER_COUNT) { Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG) }
  private val ambientShaders = arrayOfNulls<RadialGradient>(LAYER_COUNT)
  private val ambientMatrix = Matrix()
  private val ambientStopColors = IntArray(8)
  private val noisePaint = Paint(Paint.DITHER_FLAG)
  private var agslShader: Any? = null
  private var agslFailed = false
  private val agslPaint = Paint(Paint.DITHER_FLAG)

  private var cachedShaderW = -1
  private var cachedShaderH = -1
  private var shadersDirty = true

  private val frameRunnable = Runnable {
    frameScheduled = false
    invalidate()
  }

  init {
    refreshPowerSaveState()
    noisePaint.shader = DitherNoiseShader.get()
    setWillNotDraw(false)
  }

  private var powerSaveUnsubscribe: (() -> Unit)? = null

  private fun refreshPowerSaveState() {
    powerSaveMode = PowerSaveMonitor.isPowerSaveMode(context)
  }

  private fun syncConsumerRegistration() {
    val want = isAttached && windowVisible && isShown && playing && !powerSaveMode
    if (want == consumerRegistered) return
    consumerRegistered = want
    if (want) {
      AudioSpectrumEngine.registerConsumer()
    } else {
      AudioSpectrumEngine.unregisterConsumer()
    }
  }

  fun setMode(mode: String?) {
    val next = when (mode) {
      MODE_AMBIENT -> MODE_AMBIENT
      MODE_RIBBON -> MODE_RIBBON
      else -> MODE_BARS
    }
    if (this.mode == next) return
    this.mode = next
    if (next == MODE_AMBIENT) {
      rawBands.fill(0f)
      smoothBands.fill(0f)
      displayBands.fill(0f)
      hadAmbientAudio = false
    } else {
      smoothBass = 0f
      slowBass = 0f
      bassPunch = 0f
      smoothMid = 0f
      smoothTreble = 0f
      ambientVisibility = 0f
      hadAmbientAudio = false
    }
    shadersDirty = true
    invalidate()
  }

  fun setPlaying(playing: Boolean) {
    refreshPowerSaveState()
    if (this.playing == playing) {
      syncConsumerRegistration()
      if (playing && !frameScheduled) scheduleNextFrame(force = true)
      return
    }
    this.playing = playing
    if (!playing) {
      hadAmbientAudio = false
    }
    if (!frameScheduled) {
      lastFrameNs = 0L
    }
    syncConsumerRegistration()
    scheduleNextFrame(force = true)
  }

  fun setDarkModeValue(isDark: Boolean) {
    if (darkMode == isDark) return
    darkMode = isDark
    shadersDirty = true
    invalidate()
  }

  fun setPrimaryColorValue(color: Int) {
    if (primaryColor == color) return
    primaryColor = color
    shadersDirty = true
    invalidate()
  }

  fun setSecondaryColorValue(color: Int) {
    if (secondaryColor == color) return
    secondaryColor = color
    shadersDirty = true
    invalidate()
  }

  fun setTertiaryColorValue(color: Int) {
    if (tertiaryColor == color) return
    tertiaryColor = color
    shadersDirty = true
    invalidate()
  }

  fun setIntensityValue(value: Float) {
    val next = value.coerceIn(0.05f, 1.0f)
    if (intensity == next) return
    intensity = next
    shadersDirty = true
    invalidate()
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
          syncConsumerRegistration()
          if (enabled) {
            removeCallbacks(frameRunnable)
            frameScheduled = false
          } else {
            scheduleNextFrame(force = true)
          }
          invalidate()
        }
      }
    }
    lastFrameNs = 0L
    syncConsumerRegistration()
    scheduleNextFrame(force = true)
  }

  override fun onDetachedFromWindow() {
    isAttached = false
    powerSaveUnsubscribe?.invoke()
    powerSaveUnsubscribe = null
    removeCallbacks(frameRunnable)
    frameScheduled = false
    lastFrameNs = 0L
    syncConsumerRegistration()
    super.onDetachedFromWindow()
  }

  override fun onWindowVisibilityChanged(visibility: Int) {
    super.onWindowVisibilityChanged(visibility)
    windowVisible = visibility == VISIBLE
    lastFrameNs = 0L
    if (windowVisible) refreshPowerSaveState()
    syncConsumerRegistration()
    if (windowVisible) {
      scheduleNextFrame(force = true)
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
    syncConsumerRegistration()
    if (visibility == VISIBLE) {
      scheduleNextFrame(force = true)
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

  private fun ensureShaders(w: Int, h: Int) {
    if (!shadersDirty && cachedShaderW == w && cachedShaderH == h) return
    cachedShaderW = w
    cachedShaderH = h
    shadersDirty = false

    val barTop = scaleAlpha(primaryColor, 0.92f * intensity)
    val barBottom = scaleAlpha(secondaryColor, 0.48f * intensity)
    barPaint.shader = LinearGradient(
      0f, 0f, 0f, h.toFloat(),
      barTop, barBottom, Shader.TileMode.CLAMP,
    )

    val layerColors = intArrayOf(tertiaryColor, secondaryColor, primaryColor)
    for (layer in 0 until LAYER_COUNT) {
      val topColor = scaleAlpha(layerColors[layer], RIBBON_ALPHAS[layer] * intensity)
      val botColor = scaleAlpha(layerColors[layer], 0.02f * intensity)
      ribbonPaints[layer].shader = LinearGradient(
        0f, 0f, 0f, h.toFloat(),
        topColor, botColor, Shader.TileMode.CLAMP,
      )
    }
    crestPaint.color = scaleAlpha(primaryColor, 0.68f * intensity)

    val ambientColors = intArrayOf(primaryColor, secondaryColor, tertiaryColor)
    val ambientPeaks = if (darkMode) intArrayOf(132, 118, 108) else intArrayOf(102, 92, 84)
    for (i in 0 until LAYER_COUNT) {
      val base = ambientColors[i]
      val r = Color.red(base)
      val g = Color.green(base)
      val b = Color.blue(base)
      val peak = (ambientPeaks[i] * intensity).roundToInt().coerceIn(0, 255)
      for (s in AMBIENT_STOPS.indices) {
        ambientStopColors[s] = Color.argb((peak * AMBIENT_FALLOFF[s]).roundToInt().coerceIn(0, 255), r, g, b)
      }
      val grad = RadialGradient(0f, 0f, 1f, ambientStopColors, AMBIENT_STOPS, Shader.TileMode.CLAMP)
      ambientShaders[i] = grad
      ambientPaints[i].shader = grad
    }
  }

  private fun scaleAlpha(color: Int, factor: Float): Int {
    val a = (Color.alpha(color) * factor).roundToInt().coerceIn(0, 255)
    return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
  }

  private fun scheduleNextFrame(force: Boolean = false) {
    if (!isAttached || !windowVisible || !isShown || frameScheduled) return
    val hasResidual = maxDisplayEnergy() > 0.004f
    if (!force && !(playing && !powerSaveMode) && !hasResidual) return
    frameScheduled = true
    postOnAnimation(frameRunnable)
  }

  private fun maxDisplayEnergy(): Float {
    if (mode == MODE_AMBIENT) {
      return max(ambientVisibility, max(smoothBass, max(smoothMid, smoothTreble)))
    }
    var m = 0f
    for (i in 0 until BANDS) {
      if (smoothBands[i] > m) m = smoothBands[i]
    }
    return m
  }

  override fun onDraw(canvas: Canvas) {
    frameScheduled = false
    val w = width
    val h = height
    if (w <= 0 || h <= 0) return

    ensureShaders(w, h)

    val nowNs = System.nanoTime()
    var dtSec = 0.016f
    if (lastFrameNs != 0L) {
      val dt = (nowNs - lastFrameNs) / 1_000_000_000.0
      if (dt > 0.0 && dt < 0.25) dtSec = dt.toFloat()
    }
    lastFrameNs = nowNs

    if (mode == MODE_AMBIENT) {
      val active = playing && !powerSaveMode
      val visTarget = if (active) 1f else 0f
      val visRate = if (active) 1.0f - exp(-dtSec * 8.5f) else 1.0f - exp(-dtSec * 4.8f)
      ambientVisibility += (visTarget - ambientVisibility) * visRate
      if (!active && ambientVisibility < 0.002f) ambientVisibility = 0f

      val hasAudio = active &&
        AudioSpectrumEngine.sampleSpectrum(null, energyBuf, nowNs)
      if (hasAudio) {
        val atk = 1.0f - exp(-dtSec * 16.0f)
        val dec = 1.0f - exp(-dtSec * 5.0f)
        val slowDec = 1.0f - exp(-dtSec * 2.2f)
        val bass = energyBuf[0]
        if (!hadAmbientAudio) {
          // Warm-start slowBass from the first live frame so cold playback never spikes bassPunch
          hadAmbientAudio = true
          slowBass = bass
          bassPunch = 0f
        } else {
          slowBass = if (bass > slowBass) {
            slowBass + (bass - slowBass) * (1.0f - exp(-dtSec * 4.5f))
          } else {
            slowBass - (slowBass - bass) * slowDec
          }
          val rawPunch = (max(0f, bass - slowBass * 0.88f) * 2.4f).coerceIn(0f, 1f)
          val punchRate = if (rawPunch > bassPunch) 1.0f - exp(-dtSec * 22.0f) else 1.0f - exp(-dtSec * 6.5f)
          bassPunch += (rawPunch - bassPunch) * punchRate
        }

        smoothBass += (bass - smoothBass) * (if (bass > smoothBass) atk else dec)
        smoothMid += (energyBuf[1] - smoothMid) * (if (energyBuf[1] > smoothMid) atk else dec)
        smoothTreble += (energyBuf[2] - smoothTreble) * (if (energyBuf[2] > smoothTreble) atk else dec)
        ambientPhase += dtSec * (0.52f + smoothBass * 1.05f + bassPunch * 0.35f)
      } else {
        if (!active) hadAmbientAudio = false
        val dec = 1.0f - exp(-dtSec * 5.2f)
        smoothBass -= smoothBass * dec
        slowBass -= slowBass * dec
        bassPunch -= bassPunch * dec
        smoothMid -= smoothMid * dec
        smoothTreble -= smoothTreble * dec
        if (ambientVisibility > 0.002f) {
          ambientPhase += dtSec * (0.35f * ambientVisibility)
        }
      }
      drawAmbientHalo(canvas, w.toFloat(), h.toFloat())
      scheduleNextFrame(force = false)
      return
    }

    val hasAudio = playing && !powerSaveMode &&
      AudioSpectrumEngine.sampleSpectrum(rawBands, null, nowNs)

    val atk = 1.0f - exp(-dtSec * 20.0f)
    val dec = 1.0f - exp(-dtSec * 7.5f)
    for (i in 0 until BANDS) {
      val target = if (hasAudio) rawBands[i] else 0f
      val cur = smoothBands[i]
      smoothBands[i] = cur + (target - cur) * (if (target > cur) atk else dec)
    }

    // 3-tap spatial smoothing so adjacent capsules / ribbon points undulate organically
    for (i in 0 until BANDS) {
      val prev = smoothBands[max(0, i - 1)]
      val cur = smoothBands[i]
      val next = smoothBands[min(BANDS - 1, i + 1)]
      displayBands[i] = prev * 0.20f + cur * 0.60f + next * 0.20f
    }

    if (mode == MODE_RIBBON) {
      drawRibbons(canvas, w.toFloat(), h.toFloat())
    } else {
      drawMirroredBars(canvas, w.toFloat(), h.toFloat())
    }

    scheduleNextFrame(force = false)
  }

  private fun drawMirroredBars(canvas: Canvas, w: Float, h: Float) {
    val horizPad = 20f * density
    val availW = max(20f, w - horizPad * 2f)
    val slotW = availW / BANDS.toFloat()
    val barW = max(2.2f * density, min(slotW * 0.56f, 6.5f * density))
    val radius = barW * 0.5f
    val minBarH = 3.0f * density
    val maxBarH = max(minBarH + 2f, h - 6f * density)
    val bottomY = h - 2f * density

    // Symmetric mirrored spectrum: bass in center (indices 0..15 mirrored), treble toward edges
    val half = BANDS / 2
    for (pos in 0 until BANDS) {
      val distFromCenter = if (pos < half) (half - 1 - pos) else (pos - half)
      val bandIdx = min(BANDS - 1, distFromCenter * 2)
      val energy = (displayBands[bandIdx] * barEdgeTaper[pos]).coerceIn(0f, 1f)
      val barH = minBarH + energy * (maxBarH - minBarH)
      val cx = horizPad + slotW * (pos + 0.5f)
      barRect.set(cx - barW * 0.5f, bottomY - barH, cx + barW * 0.5f, bottomY)
      canvas.drawRoundRect(barRect, radius, radius, barPaint)
    }
  }

  private fun drawRibbons(canvas: Canvas, w: Float, h: Float) {
    val pointCount = BANDS + 2
    val baseY = h
    val layerOffsets = intArrayOf(8, 4, 0)
    val layerAmps = floatArrayOf(0.82f, 0.90f, 1.0f)

    for (layer in 0 until LAYER_COUNT) {
      val path = ribbonPaths[layer]
      path.reset()
      if (layer == LAYER_COUNT - 1) crestPath.reset()

      val ampScale = layerAmps[layer]
      val idxShift = layerOffsets[layer]
      pointX[0] = 0f
      pointY[0] = baseY - 2f * density
      for (i in 0 until BANDS) {
        val mirroredIdx = if (i < BANDS / 2) (BANDS / 2 - 1 - i) else (i - BANDS / 2)
        val bandIdx = (mirroredIdx * 2 + idxShift) % BANDS
        val x = (w * (i + 1)) / (BANDS + 1).toFloat()
        val env = (displayBands[bandIdx] * barEdgeTaper[i] * ampScale).coerceIn(0f, 1f)
        val y = baseY - (2.5f * density + env * (h - 6f * density))
        pointX[i + 1] = x
        pointY[i + 1] = y
      }
      pointX[pointCount - 1] = w
      pointY[pointCount - 1] = baseY - 2f * density

      path.moveTo(0f, baseY)
      path.lineTo(pointX[0], pointY[0])
      if (layer == LAYER_COUNT - 1) {
        crestPath.moveTo(pointX[0], pointY[0])
      }
      for (i in 0 until pointCount - 1) {
        val midX = (pointX[i] + pointX[i + 1]) * 0.5f
        val y0 = pointY[i]
        val x1 = pointX[i + 1]
        val y1 = pointY[i + 1]
        path.cubicTo(midX, y0, midX, y1, x1, y1)
        if (layer == LAYER_COUNT - 1) {
          crestPath.cubicTo(midX, y0, midX, y1, x1, y1)
        }
      }
      path.lineTo(w, baseY)
      path.close()

      canvas.drawPath(path, ribbonPaints[layer])
      if (layer == LAYER_COUNT - 1) {
        canvas.drawPath(crestPath, crestPaint)
      }
    }
  }

  private fun drawAmbientHalo(canvas: Canvas, w: Float, h: Float) {
    val vis = ambientVisibility.coerceIn(0f, 1f)
    if (vis <= 0.002f) return

    val bassDrive = (smoothBass * 0.72f + bassPunch * 0.55f).coerceIn(0f, 1f)
    val midDrive = smoothMid.coerceIn(0f, 1f)
    val trebleDrive = smoothTreble.coerceIn(0f, 1f)
    val punchDrive = bassPunch.coerceIn(0f, 1f)
    val phase = ambientPhase.toDouble()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !agslFailed) {
      if (drawAmbientAgsl(canvas, w, h, bassDrive, midDrive, trebleDrive, punchDrive, vis)) {
        return
      }
    }

    drawAmbientFallback(canvas, w, h, bassDrive, midDrive, trebleDrive, punchDrive, phase, vis)
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  private fun drawAmbientAgsl(
    canvas: Canvas,
    w: Float,
    h: Float,
    bassDrive: Float,
    midDrive: Float,
    trebleDrive: Float,
    punchDrive: Float,
    visibility: Float,
  ): Boolean {
    val shader = try {
      (agslShader as? RuntimeShader) ?: RuntimeShader(AMBIENT_AGSL_SRC).also {
        agslShader = it
        agslPaint.shader = it
      }
    } catch (_: Throwable) {
      agslFailed = true
      return false
    }

    shader.setFloatUniform("uResolution", w, h)
    shader.setFloatUniform("uTime", ambientPhase)
    shader.setFloatUniform("uBass", bassDrive)
    shader.setFloatUniform("uMid", midDrive)
    shader.setFloatUniform("uTreble", trebleDrive)
    shader.setFloatUniform("uPunch", punchDrive)
    shader.setFloatUniform("uVisibility", visibility)
    shader.setFloatUniform("uIntensity", intensity)
    shader.setFloatUniform("uDarkMode", if (darkMode) 1f else 0f)
    shader.setFloatUniform(
      "uColor1",
      Color.red(primaryColor) / 255f,
      Color.green(primaryColor) / 255f,
      Color.blue(primaryColor) / 255f,
    )
    shader.setFloatUniform(
      "uColor2",
      Color.red(secondaryColor) / 255f,
      Color.green(secondaryColor) / 255f,
      Color.blue(secondaryColor) / 255f,
    )
    shader.setFloatUniform(
      "uColor3",
      Color.red(tertiaryColor) / 255f,
      Color.green(tertiaryColor) / 255f,
      Color.blue(tertiaryColor) / 255f,
    )

    canvas.drawRect(0f, 0f, w, h, agslPaint)
    return true
  }

  private fun drawAmbientFallback(
    canvas: Canvas,
    w: Float,
    h: Float,
    bassDrive: Float,
    midDrive: Float,
    trebleDrive: Float,
    punchDrive: Float,
    phase: Double,
    visibility: Float,
  ) {
    val presence = visibility.coerceIn(0f, 1f)
    if (presence <= 0.002f) return
    val maxDim = max(w, h)
    val boost = 1f + 0.28f * punchDrive

    // 1. Top-left outer diffuse wash (mid/vocal)
    drawBloom(
      canvas = canvas,
      shader = ambientShaders[1],
      paint = ambientPaints[1],
      w = w,
      h = h,
      cx = w * (0.08f + 0.09f * cos(phase * 0.55).toFloat()),
      cy = h * (0.06f + 0.06f * sin(phase * 0.43).toFloat()),
      rx = maxDim * (0.94f + 0.16f * midDrive),
      ry = maxDim * (0.94f + 0.16f * midDrive),
      alpha = ((125f + 120f * midDrive) * boost * presence).roundToInt().coerceIn(0, 255),
    )

    // 2. Top-right outer diffuse wash (treble)
    drawBloom(
      canvas = canvas,
      shader = ambientShaders[2],
      paint = ambientPaints[2],
      w = w,
      h = h,
      cx = w * (0.92f + 0.09f * sin(phase * 0.49 + 1.1).toFloat()),
      cy = h * (0.10f + 0.06f * cos(phase * 0.41).toFloat()),
      rx = maxDim * (0.92f + 0.16f * trebleDrive),
      ry = maxDim * (0.92f + 0.16f * trebleDrive),
      alpha = ((115f + 120f * trebleDrive) * boost * presence).roundToInt().coerceIn(0, 255),
    )

    // 3. Mid-left outer diffuse wash (bass/mid bridge)
    drawBloom(
      canvas = canvas,
      shader = ambientShaders[1],
      paint = ambientPaints[1],
      w = w,
      h = h,
      cx = w * (-0.06f + 0.08f * sin(phase * 0.37 + 2.0).toFloat()),
      cy = h * (0.48f + 0.08f * cos(phase * 0.31).toFloat()),
      rx = maxDim * (0.96f + 0.16f * (bassDrive * 0.5f + midDrive * 0.5f)),
      ry = maxDim * (0.96f + 0.16f * (bassDrive * 0.5f + midDrive * 0.5f)),
      alpha = ((105f + 115f * midDrive) * boost * presence).roundToInt().coerceIn(0, 255),
    )

    // 4. Mid-right outer diffuse wash (mid/treble bridge)
    drawBloom(
      canvas = canvas,
      shader = ambientShaders[0],
      paint = ambientPaints[0],
      w = w,
      h = h,
      cx = w * (1.06f + 0.08f * cos(phase * 0.39 + 0.7).toFloat()),
      cy = h * (0.52f + 0.08f * sin(phase * 0.33 + 1.5).toFloat()),
      rx = maxDim * (0.96f + 0.16f * (midDrive * 0.5f + trebleDrive * 0.5f)),
      ry = maxDim * (0.96f + 0.16f * (midDrive * 0.5f + trebleDrive * 0.5f)),
      alpha = ((105f + 115f * trebleDrive) * boost * presence).roundToInt().coerceIn(0, 255),
    )

    // 5. Bottom-left outer diffuse wash (bass)
    drawBloom(
      canvas = canvas,
      shader = ambientShaders[0],
      paint = ambientPaints[0],
      w = w,
      h = h,
      cx = w * (0.14f + 0.10f * sin(phase * 0.45 + 3.1).toFloat()),
      cy = h * (0.94f + 0.05f * cos(phase * 0.35).toFloat()),
      rx = maxDim * (1.04f + 0.22f * bassDrive + 0.10f * punchDrive),
      ry = maxDim * (1.04f + 0.22f * bassDrive + 0.10f * punchDrive),
      alpha = ((130f + 125f * bassDrive) * boost * presence).roundToInt().coerceIn(0, 255),
    )

    // 6. Bottom-right outer diffuse wash (bass/mid)
    drawBloom(
      canvas = canvas,
      shader = ambientShaders[2],
      paint = ambientPaints[2],
      w = w,
      h = h,
      cx = w * (0.86f + 0.10f * cos(phase * 0.47 + 4.2).toFloat()),
      cy = h * (0.92f + 0.05f * sin(phase * 0.38).toFloat()),
      rx = maxDim * (1.02f + 0.18f * (bassDrive * 0.7f + midDrive * 0.3f) + 0.08f * punchDrive),
      ry = maxDim * (1.02f + 0.18f * (bassDrive * 0.7f + midDrive * 0.3f) + 0.08f * punchDrive),
      alpha = ((120f + 120f * bassDrive) * boost * presence).roundToInt().coerceIn(0, 255),
    )

    if (noisePaint.shader != null) {
      noisePaint.alpha = (255f * presence).roundToInt().coerceIn(0, 255)
      canvas.drawRect(0f, 0f, w, h, noisePaint)
    }
  }

  private fun drawBloom(
    canvas: Canvas,
    shader: RadialGradient?,
    paint: Paint,
    w: Float,
    h: Float,
    cx: Float,
    cy: Float,
    rx: Float,
    ry: Float,
    alpha: Int,
  ) {
    if (shader == null || rx <= 1f || ry <= 1f || alpha <= 0) return
    paint.alpha = alpha
    ambientMatrix.setScale(rx, ry)
    ambientMatrix.postTranslate(cx, cy)
    shader.setLocalMatrix(ambientMatrix)
    canvas.drawRect(0f, 0f, w, h, paint)
  }
}
