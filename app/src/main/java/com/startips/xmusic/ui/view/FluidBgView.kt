package com.startips.xmusic.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import com.startips.xmusic.core.util.PowerSaveMonitor
import android.util.Log
import android.view.View
import androidx.annotation.RequiresApi
import com.startips.xmusic.playback.dsp.AudioSpectrumEngine
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 120Hz Banding-Free Native Fluid Mesh Background View.
 */
class FluidBgView(context: Context) : View(context) {
  companion object {
    private const val TAG = "FluidBgView"
    private const val ORB_COUNT = 4
    private const val TRANSITION_DURATION_NS = 760_000_000L
    private const val STEADY_FRAME_INTERVAL_MS = 33L
    private const val REACTIVE_FRAME_INTERVAL_MS = 22L
    private val GRADIENT_STOPS = floatArrayOf(0f, 0.28f, 0.56f, 0.82f, 1.0f)
    private val ALPHA_FALLOFF = floatArrayOf(1.00f, 0.74f, 0.36f, 0.09f, 0.0f)

    private const val FLUID_AGSL_SRC = """
      uniform float2 uResolution;
      uniform float uTime;
      uniform float3 uBase;
      uniform float4 uOrb0;
      uniform float4 uOrb1;
      uniform float4 uOrb2;
      uniform float4 uOrb3;
      uniform float4 uCol0;
      uniform float4 uCol1;
      uniform float4 uCol2;
      uniform float4 uCol3;

      float ign(float2 p) {
        return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
      }

      float3 blendOrb(float3 bg, float2 p, float4 orb, float4 col) {
        float r = max(orb.z, 1.0);
        float d = length(p - orb.xy) / r;
        float falloff = 1.0 - smoothstep(0.0, 1.0, d);
        float alpha = clamp(col.a * falloff * orb.w, 0.0, 1.0);
        return mix(bg, col.rgb, alpha);
      }

      half4 main(float2 fragCoord) {
        float2 safeRes = max(uResolution, float2(1.0));
        float2 uv = fragCoord / safeRes;
        float maxDim = max(safeRes.x, safeRes.y);

        float w1 = sin(uv.y * 3.1 + uTime * 0.45 + cos(uv.x * 2.3 - uTime * 0.32));
        float w2 = cos(uv.x * 2.9 - uTime * 0.38 + sin(uv.y * 2.5 + uTime * 0.27));
        float2 p = fragCoord + (maxDim * 0.038) * float2(w1, w2);

        float3 rgb = uBase;
        rgb = blendOrb(rgb, p, uOrb0, uCol0);
        rgb = blendOrb(rgb, p, uOrb1, uCol1);
        rgb = blendOrb(rgb, p, uOrb2, uCol2);
        rgb = blendOrb(rgb, p, uOrb3, uCol3);

        float dither = (ign(fragCoord) - 0.5) * (3.0 / 255.0);
        rgb = clamp(rgb + dither, 0.0, 1.0);
        return half4(half3(rgb), half(1.0));
      }
    """

    private fun lerpArgb(start: Int, end: Int, t: Float): Int {
      val a = (Color.alpha(start) + (Color.alpha(end) - Color.alpha(start)) * t).roundToInt()
      val r = (Color.red(start) + (Color.red(end) - Color.red(start)) * t).roundToInt()
      val g = (Color.green(start) + (Color.green(end) - Color.green(start)) * t).roundToInt()
      val b = (Color.blue(start) + (Color.blue(end) - Color.blue(start)) * t).roundToInt()
      return Color.argb(a, r, g, b)
    }
  }

  private val basePaint = Paint(Paint.DITHER_FLAG)
  private val orbPaints = Array(ORB_COUNT) { Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG) }
  private val orbShaders = arrayOfNulls<RadialGradient>(ORB_COUNT)
  private val builtOrbColors = IntArray(ORB_COUNT)
  private val shaderMatrix = Matrix()
  private val noisePaint = Paint(Paint.DITHER_FLAG)
  private val scratchStopColors = IntArray(5)
  private var agslShader: Any? = null
  private var agslFailed = false
  private val agslPaint = Paint(Paint.DITHER_FLAG)

  private fun isAgslActive(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !agslFailed

  private var startBaseColor = 0xFF141316.toInt()
  private var targetBaseColor = 0xFF141316.toInt()
  private var currentBaseColor = 0xFF141316.toInt()

  private val startOrbColors = intArrayOf(0x664DAF7C, 0x523B82CE, 0x477C5CCC, 0x3D2D6A4F)
  private val targetOrbColors = intArrayOf(0x664DAF7C, 0x523B82CE, 0x477C5CCC, 0x3D2D6A4F)
  private val currentOrbColors = intArrayOf(0x664DAF7C, 0x523B82CE, 0x477C5CCC, 0x3D2D6A4F)

  private var hasInitialBaseColor = false
  private var hasInitialOrbColors = false
  private var transitionActive = false
  private var transitionStartNs = 0L

  private var playing = false
  private var audioReactive = false
  private var spectrumRegistered = false
  private var powerSaveMode = false
  private var isAttached = false
  private var windowVisible = true
  private var frameScheduled = false
  private val energyBuf = FloatArray(3)
  private var smoothBass = 0f
  private var slowBass = 0f
  private var bassPunch = 0f
  private var smoothMid = 0f
  private var smoothTreble = 0f
  private var reactiveBlend = 0f
  private var hadReactiveAudio = false
  private val steadyFrameRunnable = Runnable {
    frameScheduled = false
    if (shouldAnimate()) {
      invalidate()
    }
  }

  private var accumulatedPhaseSec = 0.0
  private var lastFrameNs = 0L
  private var stableWidth = 0
  private var stableHeight = 0

  init {
    refreshPowerSaveState()
    if (!isAgslActive()) {
      noisePaint.shader = DitherNoiseShader.get()
      rebuildOrbShaders()
    }
  }

  private var powerSaveUnsubscribe: (() -> Unit)? = null

  private fun refreshPowerSaveState() {
    powerSaveMode = PowerSaveMonitor.isPowerSaveMode(context)
  }

  private fun cancelScheduledFrames() {
    removeCallbacks(steadyFrameRunnable)
    frameScheduled = false
  }

  fun setBaseColorValue(color: Int) {
    if (!hasInitialBaseColor) {
      hasInitialBaseColor = true
      startBaseColor = color
      targetBaseColor = color
      currentBaseColor = color
      invalidate()
      return
    }
    if (targetBaseColor == color) return
    startBaseColor = currentBaseColor
    targetBaseColor = color
    startColorTransition()
  }

  fun setOrbColors(colors: IntArray?) {
    if (colors == null || colors.isEmpty()) return
    val normalized = IntArray(ORB_COUNT) { i -> colors[i % colors.size] }
    if (!hasInitialOrbColors) {
      hasInitialOrbColors = true
      System.arraycopy(normalized, 0, startOrbColors, 0, ORB_COUNT)
      System.arraycopy(normalized, 0, targetOrbColors, 0, ORB_COUNT)
      System.arraycopy(normalized, 0, currentOrbColors, 0, ORB_COUNT)
      if (!isAgslActive()) rebuildOrbShaders()
      invalidate()
      return
    }
    if (targetOrbColors.contentEquals(normalized)) return
    System.arraycopy(currentOrbColors, 0, startOrbColors, 0, ORB_COUNT)
    System.arraycopy(normalized, 0, targetOrbColors, 0, ORB_COUNT)
    startColorTransition()
  }

  private fun syncSpectrumRegistration() {
    val want = audioReactive && playing && isAttached && windowVisible && isShown && !powerSaveMode
    if (want == spectrumRegistered) return
    spectrumRegistered = want
    if (want) {
      AudioSpectrumEngine.registerConsumer()
    } else {
      AudioSpectrumEngine.unregisterConsumer()
    }
  }

  fun setAudioReactive(reactive: Boolean) {
    if (this.audioReactive == reactive) return
    this.audioReactive = reactive
    if (!reactive) {
      hadReactiveAudio = false
    }
    syncSpectrumRegistration()
    if (!frameScheduled) scheduleNextFrameIfNeeded()
  }

  fun setPlaying(playing: Boolean) {
    refreshPowerSaveState()
    if (this.playing == playing) {
      syncSpectrumRegistration()
      if (playing && !frameScheduled) scheduleNextFrameIfNeeded()
      return
    }
    this.playing = playing
    if (!playing) {
      hadReactiveAudio = false
    }
    if (!frameScheduled) {
      lastFrameNs = 0L
    }
    syncSpectrumRegistration()
    if (!shouldAnimate()) {
      cancelScheduledFrames()
    } else {
      scheduleNextFrameIfNeeded()
    }
  }

  private fun startColorTransition() {
    System.arraycopy(currentOrbColors, 0, startOrbColors, 0, ORB_COUNT)
    startBaseColor = currentBaseColor
    transitionStartNs = System.nanoTime()
    transitionActive = true
    cancelScheduledFrames()
    scheduleNextFrameIfNeeded()
    invalidate()
  }

  private fun shouldAnimate(): Boolean =
    isAttached && windowVisible && isShown && (transitionActive || reactiveBlend > 0.004f || (playing && !powerSaveMode))

  private fun scheduleNextFrameIfNeeded() {
    if (!shouldAnimate() || frameScheduled) return
    frameScheduled = true
    if (transitionActive || isAgslActive()) {
      postInvalidateOnAnimation()
    } else {
      val interval = if (audioReactive || reactiveBlend > 0.004f) REACTIVE_FRAME_INTERVAL_MS else STEADY_FRAME_INTERVAL_MS
      postOnAnimationDelayed(steadyFrameRunnable, interval)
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
          if (enabled) cancelScheduledFrames() else scheduleNextFrameIfNeeded()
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
    syncSpectrumRegistration()
    cancelScheduledFrames()
    lastFrameNs = 0L
    super.onDetachedFromWindow()
  }

  override fun onWindowVisibilityChanged(visibility: Int) {
    super.onWindowVisibilityChanged(visibility)
    windowVisible = visibility == VISIBLE
    lastFrameNs = 0L
    syncSpectrumRegistration()
    if (windowVisible) {
      refreshPowerSaveState()
      syncSpectrumRegistration()
      scheduleNextFrameIfNeeded()
    } else {
      cancelScheduledFrames()
    }
  }

  override fun onVisibilityChanged(changedView: View, visibility: Int) {
    super.onVisibilityChanged(changedView, visibility)
    lastFrameNs = 0L
    syncSpectrumRegistration()
    if (visibility == VISIBLE) {
      refreshPowerSaveState()
      syncSpectrumRegistration()
      scheduleNextFrameIfNeeded()
    } else {
      cancelScheduledFrames()
    }
  }

  private fun rebuildOrbShaders() {
    for (i in 0 until ORB_COUNT) {
      val c = currentOrbColors[i]
      if (orbShaders[i] != null && builtOrbColors[i] == c) continue
      builtOrbColors[i] = c
      val baseAlpha = Color.alpha(c)
      val r = Color.red(c)
      val g = Color.green(c)
      val b = Color.blue(c)
      for (s in GRADIENT_STOPS.indices) {
        val a = min(255, max(0, (baseAlpha * ALPHA_FALLOFF[s]).roundToInt()))
        scratchStopColors[s] = Color.argb(a, r, g, b)
      }
      val grad = RadialGradient(
        0f,
        0f,
        1f,
        scratchStopColors,
        GRADIENT_STOPS,
        Shader.TileMode.CLAMP,
      )
      orbShaders[i] = grad
      orbPaints[i].shader = grad
    }
  }

  override fun onDraw(canvas: Canvas) {
    removeCallbacks(steadyFrameRunnable)
    frameScheduled = false
    val w = width
    val h = height
    if (w <= 0 || h <= 0) return
    if (w != stableWidth) {
      stableWidth = w
      stableHeight = h
    } else if (h > stableHeight) {
      stableHeight = h
    }
    // Keep fluid orb coordinates anchored to full pre-IME height during soft-keyboard adjustResize
    val renderH = max(h, stableHeight)

    val nowNs = System.nanoTime()
    var dtSec = 0.016f
    if (lastFrameNs != 0L) {
      val dt = (nowNs - lastFrameNs) / 1_000_000_000.0
      if (dt > 0.0 && dt < 0.25) {
        dtSec = dt.toFloat()
        if (playing) {
          accumulatedPhaseSec += dt
        }
      }
    }
    lastFrameNs = if (shouldAnimate()) nowNs else 0L

    val reactiveActive = audioReactive && playing && !powerSaveMode
    val hasAudio = reactiveActive && AudioSpectrumEngine.sampleSpectrum(null, energyBuf, nowNs)
    val reactiveTarget = if (hasAudio) 1f else 0f
    val blendRate = if (hasAudio) 1.0f - exp(-dtSec * 6.5f) else 1.0f - exp(-dtSec * 5.2f)
    reactiveBlend += (reactiveTarget - reactiveBlend) * blendRate
    if (!hasAudio && reactiveBlend < 0.004f) reactiveBlend = 0f

    if (hasAudio) {
      val atk = 1.0f - exp(-dtSec * 16.0f)
      val dec = 1.0f - exp(-dtSec * 5.0f)
      val slowDec = 1.0f - exp(-dtSec * 2.2f)
      val bass = energyBuf[0]
      if (!hadReactiveAudio) {
        hadReactiveAudio = true
        slowBass = bass
        bassPunch = 0f
      } else {
        slowBass = if (bass > slowBass) slowBass + (bass - slowBass) * (1.0f - exp(-dtSec * 4.5f))
        else slowBass - (slowBass - bass) * slowDec
        val rawPunch = max(0f, bass - slowBass * 0.88f) * 2.2f
        val punchRate = if (rawPunch > bassPunch) 1.0f - exp(-dtSec * 20.0f) else 1.0f - exp(-dtSec * 6.5f)
        bassPunch += (rawPunch.coerceIn(0f, 1f) - bassPunch) * punchRate
      }

      smoothBass += (bass - smoothBass) * (if (bass > smoothBass) atk else dec)
      smoothMid += (energyBuf[1] - smoothMid) * (if (energyBuf[1] > smoothMid) atk else dec)
      smoothTreble += (energyBuf[2] - smoothTreble) * (if (energyBuf[2] > smoothTreble) atk else dec)
    } else {
      if (!reactiveActive) hadReactiveAudio = false
      val dec = 1.0f - exp(-dtSec * 5.5f)
      smoothBass -= smoothBass * dec
      slowBass -= slowBass * dec
      bassPunch -= bassPunch * dec
      smoothMid -= smoothMid * dec
      smoothTreble -= smoothTreble * dec
    }

    if (transitionActive) {
      val raw = (nowNs - transitionStartNs) / TRANSITION_DURATION_NS.toFloat()
      if (raw >= 1.0f) {
        transitionActive = false
        currentBaseColor = targetBaseColor
        System.arraycopy(targetOrbColors, 0, currentOrbColors, 0, ORB_COUNT)
      } else {
        val clamped = max(0f, raw)
        val inv = 1.0f - clamped
        val eased = 1.0f - inv * inv * inv
        currentBaseColor = lerpArgb(startBaseColor, targetBaseColor, eased)
        for (i in 0 until ORB_COUNT) {
          currentOrbColors[i] = lerpArgb(startOrbColors[i], targetOrbColors[i], eased)
        }
      }
      if (!isAgslActive()) rebuildOrbShaders()
    }

    val maxDim = max(w, renderH).toFloat()
    val t = accumulatedPhaseSec

    val bassDrive = (smoothBass * 0.68f + bassPunch * 0.65f).coerceIn(0f, 1f)
    val midDrive = smoothMid.coerceIn(0f, 1f)
    val trebleDrive = smoothTreble.coerceIn(0f, 1f)
    val rMix = reactiveBlend.coerceIn(0f, 1f)
    val bassScale = 1.0f + ((0.90f + bassDrive * 0.36f) - 1.0f) * rMix
    val midScale = 1.0f + ((0.92f + midDrive * 0.28f + trebleDrive * 0.10f) - 1.0f) * rMix

    val orb0X = w * (0.20f + 0.16f * sin(t * 0.27 + 0.4).toFloat())
    val orb0Y = renderH * (0.18f + 0.13f * cos(t * 0.21 + 0.2).toFloat())
    val orb0R = maxDim * (0.78f + 0.05f * sin(t * 0.33).toFloat()) * bassScale

    val orb1X = w * (0.82f + 0.14f * cos(t * 0.23 + 1.7).toFloat())
    val orb1Y = renderH * (0.30f + 0.15f * sin(t * 0.19 + 1.1).toFloat())
    val orb1R = maxDim * (0.74f + 0.05f * cos(t * 0.29 + 0.8).toFloat()) * midScale

    val orb2X = w * (0.26f + 0.18f * cos(t * 0.18 + 3.1).toFloat())
    val orb2Y = renderH * (0.68f + 0.14f * sin(t * 0.24 + 2.4).toFloat())
    val orb2R = maxDim * (0.72f + 0.04f * sin(t * 0.25 + 2.0).toFloat()) * midScale

    val orb3X = w * (0.78f + 0.15f * sin(t * 0.20 + 4.5).toFloat())
    val orb3Y = renderH * (0.82f + 0.12f * cos(t * 0.16 + 3.8).toFloat())
    val orb3R = maxDim * (0.80f + 0.05f * cos(t * 0.22 + 3.1).toFloat()) * bassScale

    val rawBassAlpha = (182f + bassDrive * 73f).coerceIn(182f, 255f) / 255f
    val rawMidAlpha = (182f + midDrive * 73f).coerceIn(182f, 255f) / 255f
    val bassAlphaScale = 1.0f + (rawBassAlpha - 1.0f) * rMix
    val midAlphaScale = 1.0f + (rawMidAlpha - 1.0f) * rMix

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !agslFailed) {
      val rendered = drawFluidAgsl(
        canvas, w.toFloat(), h.toFloat(), renderH.toFloat(), t.toFloat(),
        orb0X, orb0Y, orb0R, bassAlphaScale,
        orb1X, orb1Y, orb1R, midAlphaScale,
        orb2X, orb2Y, orb2R, midAlphaScale,
        orb3X, orb3Y, orb3R, bassAlphaScale,
      )
      if (rendered) {
        scheduleNextFrameIfNeeded()
        return
      }
      noisePaint.shader = DitherNoiseShader.get()
      rebuildOrbShaders()
    }

    basePaint.color = currentBaseColor
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), basePaint)

    val bassAlpha = (bassAlphaScale * 255f).roundToInt().coerceIn(155, 255)
    val midAlpha = (midAlphaScale * 255f).roundToInt().coerceIn(155, 255)
    orbPaints[0].alpha = bassAlpha
    orbPaints[1].alpha = midAlpha
    orbPaints[2].alpha = midAlpha
    orbPaints[3].alpha = bassAlpha

    drawOrb(canvas, 0, w, h, orb0X, orb0Y, orb0R)
    drawOrb(canvas, 1, w, h, orb1X, orb1Y, orb1R)
    drawOrb(canvas, 2, w, h, orb2X, orb2Y, orb2R)
    drawOrb(canvas, 3, w, h, orb3X, orb3Y, orb3R)

    if (noisePaint.shader != null) {
      canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), noisePaint)
    }

    scheduleNextFrameIfNeeded()
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  private fun drawFluidAgsl(
    canvas: Canvas,
    w: Float,
    h: Float,
    renderH: Float,
    timeSec: Float,
    x0: Float, y0: Float, r0: Float, a0: Float,
    x1: Float, y1: Float, r1: Float, a1: Float,
    x2: Float, y2: Float, r2: Float, a2: Float,
    x3: Float, y3: Float, r3: Float, a3: Float,
  ): Boolean {
    val shader = try {
      (agslShader as? RuntimeShader) ?: RuntimeShader(FLUID_AGSL_SRC).also {
        agslShader = it
        agslPaint.shader = it
      }
    } catch (e: Throwable) {
      Log.w(TAG, "FluidBgView AGSL compile failed, falling back to Canvas", e)
      agslFailed = true
      return false
    }

    shader.setFloatUniform("uResolution", w, renderH)
    shader.setFloatUniform("uTime", timeSec)
    shader.setFloatUniform(
      "uBase",
      Color.red(currentBaseColor) / 255f,
      Color.green(currentBaseColor) / 255f,
      Color.blue(currentBaseColor) / 255f,
    )
    shader.setFloatUniform("uOrb0", x0, y0, r0, a0)
    shader.setFloatUniform("uOrb1", x1, y1, r1, a1)
    shader.setFloatUniform("uOrb2", x2, y2, r2, a2)
    shader.setFloatUniform("uOrb3", x3, y3, r3, a3)
    setOrbColorUniform(shader, "uCol0", currentOrbColors[0])
    setOrbColorUniform(shader, "uCol1", currentOrbColors[1])
    setOrbColorUniform(shader, "uCol2", currentOrbColors[2])
    setOrbColorUniform(shader, "uCol3", currentOrbColors[3])

    canvas.drawRect(0f, 0f, w, h, agslPaint)
    return true
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  private fun setOrbColorUniform(shader: RuntimeShader, name: String, argb: Int) {
    shader.setFloatUniform(
      name,
      Color.red(argb) / 255f,
      Color.green(argb) / 255f,
      Color.blue(argb) / 255f,
      Color.alpha(argb) / 255f,
    )
  }

  private fun drawOrb(canvas: Canvas, idx: Int, w: Int, h: Int, cx: Float, cy: Float, radius: Float) {
    val shader = orbShaders[idx] ?: return
    if (radius <= 1f) return
    shaderMatrix.setScale(radius, radius)
    shaderMatrix.postTranslate(cx, cy)
    shader.setLocalMatrix(shaderMatrix)
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), orbPaints[idx])
  }
}
