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
    private const val SPOT_COUNT = 12
    private val RIBBON_ALPHAS = floatArrayOf(0.16f, 0.26f, 0.42f)
    private val AMBIENT_STOPS = floatArrayOf(0f, 0.18f, 0.36f, 0.54f, 0.70f, 0.84f, 0.94f, 1.0f)
    private val AMBIENT_FALLOFF = floatArrayOf(1.0f, 0.84f, 0.58f, 0.34f, 0.16f, 0.06f, 0.015f, 0.0f)

    private const val AMBIENT_AGSL_SRC = """
      uniform float2 uResolution;
      uniform float uDarkMode;
      uniform float4 uSpot0;
      uniform float4 uSpot1;
      uniform float4 uSpot2;
      uniform float4 uSpot3;
      uniform float4 uSpot4;
      uniform float4 uSpot5;
      uniform float4 uSpot6;
      uniform float4 uSpot7;
      uniform float4 uSpot8;
      uniform float4 uSpot9;
      uniform float4 uSpot10;
      uniform float4 uSpot11;
      uniform float3 uCol0;
      uniform float3 uCol1;
      uniform float3 uCol2;
      uniform float3 uCol3;
      uniform float3 uCol4;
      uniform float3 uCol5;
      uniform float3 uCol6;
      uniform float3 uCol7;
      uniform float3 uCol8;
      uniform float3 uCol9;
      uniform float3 uCol10;
      uniform float3 uCol11;

      float ign(float2 p) {
        return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
      }

      void evalSpot(
        float2 p,
        float4 spot,
        float3 col,
        inout float3 premulSum,
        inout float alphaSum
      ) {
        if (spot.w <= 0.001 || spot.z <= 1.0) return;
        float d = length(p - spot.xy) / spot.z;
        if (d >= 1.0) return;
        float edge = 1.0 - smoothstep(0.0, 1.0, d);
        float gauss = exp(-(d * d) * 2.4) * edge;
        float a = spot.w * gauss;
        premulSum += col * a;
        alphaSum += a;
      }

      half4 main(float2 fragCoord) {
        float3 premul = float3(0.0);
        float aSum = 0.0;

        evalSpot(fragCoord, uSpot0, uCol0, premul, aSum);
        evalSpot(fragCoord, uSpot1, uCol1, premul, aSum);
        evalSpot(fragCoord, uSpot2, uCol2, premul, aSum);
        evalSpot(fragCoord, uSpot3, uCol3, premul, aSum);
        evalSpot(fragCoord, uSpot4, uCol4, premul, aSum);
        evalSpot(fragCoord, uSpot5, uCol5, premul, aSum);
        evalSpot(fragCoord, uSpot6, uCol6, premul, aSum);
        evalSpot(fragCoord, uSpot7, uCol7, premul, aSum);
        evalSpot(fragCoord, uSpot8, uCol8, premul, aSum);
        evalSpot(fragCoord, uSpot9, uCol9, premul, aSum);
        evalSpot(fragCoord, uSpot10, uCol10, premul, aSum);
        evalSpot(fragCoord, uSpot11, uCol11, premul, aSum);

        if (aSum <= 0.001) {
          return half4(0.0);
        }

        float maxAlpha = mix(0.18, 0.24, uDarkMode);
        float finalAlpha = clamp(aSum, 0.0, maxAlpha);
        float3 rgb = premul / max(aSum, 0.0001);
        float lumLift = mix(0.02, 0.14, uDarkMode);
        rgb = clamp(rgb * (1.0 + lumLift) + float3(lumLift * 0.20), 0.0, 1.0);

        float dither = (ign(fragCoord) - 0.5) / 255.0;
        rgb = clamp(rgb + dither, 0.0, 1.0);

        return half4(half3(rgb * finalAlpha), half(finalAlpha));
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

  // Zero-GC state for "ambient" rhythmic beat-triggered light spots
  private val energyBuf = FloatArray(3)
  private var slowBass = 0f
  private var slowMid = 0f
  private var slowTreble = 0f
  private var hadAmbientAudio = false
  private var bassCooldownSec = 0f
  private var accentCooldownSec = 0f
  private var sinceLastSpawnSec = 0f
  private var rngState: Int = (System.nanoTime() xor 0x5DEECE66DL).toInt().let { if (it == 0) 0x1234567 else it }
  private val spotActive = BooleanArray(SPOT_COUNT)
  private val spotX = FloatArray(SPOT_COUNT)
  private val spotY = FloatArray(SPOT_COUNT)
  private val spotDriftX = FloatArray(SPOT_COUNT)
  private val spotDriftY = FloatArray(SPOT_COUNT)
  private val spotRadiusNorm = FloatArray(SPOT_COUNT)
  private val spotAge = FloatArray(SPOT_COUNT)
  private val spotLife = FloatArray(SPOT_COUNT)
  private val spotPeak = FloatArray(SPOT_COUNT)
  private val spotColorIdx = IntArray(SPOT_COUNT)
  private val spotUniformNames = Array(SPOT_COUNT) { i -> "uSpot$i" }
  private val spotColUniformNames = Array(SPOT_COUNT) { i -> "uCol$i" }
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
      bassCooldownSec = 0.14f
      accentCooldownSec = 0.18f
      sinceLastSpawnSec = 0f
    } else {
      slowBass = 0f
      slowMid = 0f
      slowTreble = 0f
      hadAmbientAudio = false
      spotActive.fill(false)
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
    } else {
      bassCooldownSec = 0.16f
      accentCooldownSec = 0.22f
      sinceLastSpawnSec = 0f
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
    val ambientPeaks = if (darkMode) intArrayOf(66, 60, 56) else intArrayOf(52, 48, 44)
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
      for (i in 0 until SPOT_COUNT) {
        if (spotActive[i]) return 1f
      }
      return 0f
    }
    var m = 0f
    for (i in 0 until BANDS) {
      if (smoothBands[i] > m) m = smoothBands[i]
    }
    return m
  }

  private fun nextRandFloat(): Float {
    var x = rngState
    x = x xor (x shl 13)
    x = x xor (x ushr 17)
    x = x xor (x shl 5)
    rngState = if (x == 0) 0x2468ACE1 else x
    return (rngState ushr 8).toFloat() / 16777216f
  }

  private fun spawnBeatSpot(
    colorIdx: Int,
    minRadiusNorm: Float,
    maxRadiusNorm: Float,
    minLifeSec: Float,
    maxLifeSec: Float,
    peakScale: Float,
  ) {
    // Pick a free slot, or recycle the oldest fading spot
    var slot = -1
    var maxProgress = -1f
    for (i in 0 until SPOT_COUNT) {
      if (!spotActive[i]) {
        slot = i
        break
      }
      val prog = if (spotLife[i] > 0f) spotAge[i] / spotLife[i] else 1f
      if (prog > maxProgress) {
        maxProgress = prog
        slot = i
      }
    }
    if (slot < 0) return

    // Pick a well-spaced random point across the screen (avoid clumping on top of active spots)
    var bestX = 0.5f
    var bestY = 0.5f
    var bestMinDistSq = -1f
    for (attempt in 0 until 6) {
      val cx = 0.08f + nextRandFloat() * 0.84f
      val cy = 0.08f + nextRandFloat() * 0.84f
      var minDistSq = Float.MAX_VALUE
      for (i in 0 until SPOT_COUNT) {
        if (!spotActive[i] || i == slot) continue
        val dx = cx - spotX[i]
        val dy = cy - spotY[i]
        val d2 = dx * dx + dy * dy
        if (d2 < minDistSq) minDistSq = d2
      }
      if (minDistSq > bestMinDistSq) {
        bestMinDistSq = minDistSq
        bestX = cx
        bestY = cy
      }
    }

    spotActive[slot] = true
    spotX[slot] = bestX
    spotY[slot] = bestY
    spotDriftX[slot] = (nextRandFloat() - 0.5f) * 0.032f
    spotDriftY[slot] = (nextRandFloat() - 0.5f) * 0.024f
    spotRadiusNorm[slot] = minRadiusNorm + nextRandFloat() * (maxRadiusNorm - minRadiusNorm)
    spotAge[slot] = 0f
    spotLife[slot] = minLifeSec + nextRandFloat() * (maxLifeSec - minLifeSec)
    spotPeak[slot] = peakScale.coerceIn(0.35f, 1.0f)
    spotColorIdx[slot] = colorIdx.coerceIn(0, 2)
    sinceLastSpawnSec = 0f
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
      val hasAudio = active &&
        AudioSpectrumEngine.sampleSpectrum(null, energyBuf, nowNs)

      // Advance existing beat spots smoothly (naturally fade out on pause without cut-off)
      for (i in 0 until SPOT_COUNT) {
        if (!spotActive[i]) continue
        spotAge[i] += dtSec
        spotX[i] = (spotX[i] + spotDriftX[i] * dtSec).coerceIn(0.04f, 0.96f)
        spotY[i] = (spotY[i] + spotDriftY[i] * dtSec).coerceIn(0.04f, 0.96f)
        if (spotAge[i] >= spotLife[i]) {
          spotActive[i] = false
        }
      }

      if (hasAudio) {
        bassCooldownSec = max(0f, bassCooldownSec - dtSec)
        accentCooldownSec = max(0f, accentCooldownSec - dtSec)
        sinceLastSpawnSec += dtSec

        val bass = energyBuf[0]
        val mid = energyBuf[1]
        val treble = energyBuf[2]
        if (!hadAmbientAudio) {
          // Warm-start baselines on first live frame so tapping Play never flashes
          hadAmbientAudio = true
          slowBass = bass
          slowMid = mid
          slowTreble = treble
        } else {
          val bassFlux = max(0f, bass - slowBass * 1.05f)
          val midFlux = max(0f, mid - slowMid * 1.08f)
          val trebleFlux = max(0f, treble - slowTreble * 1.10f)

          val baseRise = 1.0f - exp(-dtSec * 5.2f)
          val baseFall = 1.0f - exp(-dtSec * 2.6f)
          slowBass += (bass - slowBass) * (if (bass > slowBass) baseRise else baseFall)
          slowMid += (mid - slowMid) * (if (mid > slowMid) baseRise else baseFall)
          slowTreble += (treble - slowTreble) * (if (treble > slowTreble) baseRise else baseFall)

          if (bassFlux > 0.036f && bass > 0.12f && bassCooldownSec <= 0f) {
            val strength = (0.58f + 0.42f * ((bassFlux - 0.036f) / 0.16f).coerceIn(0f, 1f))
            val colorChoice = if (nextRandFloat() < 0.70f) 0 else 1
            spawnBeatSpot(
              colorIdx = colorChoice,
              minRadiusNorm = 0.32f,
              maxRadiusNorm = 0.48f,
              minLifeSec = 0.85f,
              maxLifeSec = 1.22f,
              peakScale = strength,
            )
            // Often spawn a softer companion glow across the screen for fuller rhythmic density
            if (bassFlux > 0.09f && nextRandFloat() < 0.72f) {
              spawnBeatSpot(
                colorIdx = 2,
                minRadiusNorm = 0.22f,
                maxRadiusNorm = 0.34f,
                minLifeSec = 0.68f,
                maxLifeSec = 0.96f,
                peakScale = strength * 0.74f,
              )
            }
            bassCooldownSec = 0.13f
          } else if ((midFlux > 0.044f || trebleFlux > 0.050f) && accentCooldownSec <= 0f) {
            val dominantFlux = max(midFlux, trebleFlux)
            val strength = (0.52f + 0.42f * ((dominantFlux - 0.044f) / 0.14f).coerceIn(0f, 1f))
            val colorChoice = if (trebleFlux > midFlux) 2 else 1
            spawnBeatSpot(
              colorIdx = colorChoice,
              minRadiusNorm = 0.22f,
              maxRadiusNorm = 0.36f,
              minLifeSec = 0.68f,
              maxLifeSec = 1.02f,
              peakScale = strength,
            )
            accentCooldownSec = 0.14f
          } else if (sinceLastSpawnSec > 0.62f && max(bass, max(mid, treble)) > 0.08f) {
            // Soft calm passages still get gentle, roomy rhythmic breathing light spots
            val colorChoice = (nextRandFloat() * 3f).toInt().coerceIn(0, 2)
            spawnBeatSpot(
              colorIdx = colorChoice,
              minRadiusNorm = 0.26f,
              maxRadiusNorm = 0.42f,
              minLifeSec = 1.05f,
              maxLifeSec = 1.45f,
              peakScale = 0.56f,
            )
          }
        }
      } else if (!active) {
        hadAmbientAudio = false
        val dec = 1.0f - exp(-dtSec * 4.5f)
        slowBass -= slowBass * dec
        slowMid -= slowMid * dec
        slowTreble -= slowTreble * dec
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

  private fun spotColorFor(idx: Int): Int = when (idx) {
    1 -> secondaryColor
    2 -> tertiaryColor
    else -> primaryColor
  }

  private fun computeSpotAlpha(i: Int): Float {
    if (!spotActive[i] || spotLife[i] <= 0f) return 0f
    val p = (spotAge[i] / spotLife[i]).coerceIn(0f, 1f)
    val fadeIn = (p / 0.16f).coerceIn(0f, 1f)
    val smoothIn = fadeIn * fadeIn * (3f - 2f * fadeIn)
    val inv = 1f - p
    val fadeOut = inv * inv
    val baseMax = if (darkMode) 0.16f else 0.13f
    return (baseMax * intensity * spotPeak[i] * smoothIn * fadeOut).coerceIn(0f, 0.22f)
  }

  private fun computeSpotRadiusPx(i: Int, minDim: Float): Float {
    val p = if (spotLife[i] > 0f) (spotAge[i] / spotLife[i]).coerceIn(0f, 1f) else 1f
    val inv = 1f - p
    val expand = 0.78f + 0.54f * (1f - inv * inv)
    return minDim * spotRadiusNorm[i] * expand
  }

  private fun drawAmbientHalo(canvas: Canvas, w: Float, h: Float) {
    var anyVisible = false
    for (i in 0 until SPOT_COUNT) {
      if (spotActive[i]) {
        anyVisible = true
        break
      }
    }
    if (!anyVisible) return

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !agslFailed) {
      if (drawAmbientAgsl(canvas, w, h)) {
        return
      }
    }

    drawAmbientFallback(canvas, w, h)
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  private fun drawAmbientAgsl(
    canvas: Canvas,
    w: Float,
    h: Float,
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

    val minDim = min(w, h)
    shader.setFloatUniform("uResolution", w, h)
    shader.setFloatUniform("uDarkMode", if (darkMode) 1f else 0f)
    for (i in 0 until SPOT_COUNT) {
      val alpha = computeSpotAlpha(i)
      if (alpha > 0.001f) {
        val cx = spotX[i] * w
        val cy = spotY[i] * h
        val r = computeSpotRadiusPx(i, minDim)
        val col = spotColorFor(spotColorIdx[i])
        shader.setFloatUniform(spotUniformNames[i], cx, cy, r, alpha)
        shader.setFloatUniform(
          spotColUniformNames[i],
          Color.red(col) / 255f,
          Color.green(col) / 255f,
          Color.blue(col) / 255f,
        )
      } else {
        shader.setFloatUniform(spotUniformNames[i], 0f, 0f, 0f, 0f)
        shader.setFloatUniform(spotColUniformNames[i], 0f, 0f, 0f)
      }
    }

    canvas.drawRect(0f, 0f, w, h, agslPaint)
    return true
  }

  private fun drawAmbientFallback(
    canvas: Canvas,
    w: Float,
    h: Float,
  ) {
    val minDim = min(w, h)
    for (i in 0 until SPOT_COUNT) {
      val alpha = computeSpotAlpha(i)
      if (alpha <= 0.002f) continue
      val cIdx = spotColorIdx[i].coerceIn(0, LAYER_COUNT - 1)
      val r = computeSpotRadiusPx(i, minDim)
      val paintAlpha = ((alpha / 0.30f) * 255f).roundToInt().coerceIn(0, 255)
      drawBloom(
        canvas = canvas,
        shader = ambientShaders[cIdx],
        paint = ambientPaints[cIdx],
        w = w,
        h = h,
        cx = spotX[i] * w,
        cy = spotY[i] * h,
        rx = r,
        ry = r,
        alpha = paintAlpha,
      )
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
