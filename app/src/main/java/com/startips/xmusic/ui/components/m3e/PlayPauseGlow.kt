package com.startips.xmusic.ui.components.m3e

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

internal const val GLOW_PLAY_DURATION_MS = 1450L
internal const val GLOW_PAUSE_DURATION_MS = 950L
internal const val GLOW_PAUSE_STRENGTH = 0.62f
private const val GLOW_MAX_PULSES = 3
private const val GLOW_OUTER_EXTENT = 1.35f

private val GlowExpandEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

private fun smooth01(x: Float): Float {
  val t = x.coerceIn(0f, 1f)
  return t * t * (3f - 2f * t)
}

/** Expansion fraction `[0, 1]`: brief soft acceleration followed by a long deceleration. */
internal fun computeGlowExpansion(progress: Float): Float =
  GlowExpandEasing.transform(progress.coerceIn(0f, 1f))

/** Travelling ring opacity: stays bright while the light is still spreading, then fades out. */
internal fun computeGlowRingAlpha(progress: Float): Float {
  val p = progress.coerceIn(0f, 1f)
  val fadeOut = ((p - 0.30f) / 0.70f).coerceIn(0f, 1f)
  return smooth01(p / 0.10f) * (1f - fadeOut) * (1f - 0.35f * fadeOut)
}

/** Center fill opacity: a short bloom at the button that hands over to the ring. */
internal fun computeGlowFillAlpha(progress: Float): Float {
  val p = progress.coerceIn(0f, 1f)
  return smooth01(p / 0.06f) * (1f - smooth01(p / 0.62f))
}

private class GlowPulse(
  val center: Offset,
  val startRadius: Float,
  val maxRadius: Float,
  val color: Color,
  val strength: Float,
  val durationNanos: Long,
) {
  var startNanos = -1L
}

/**
 * Drives the glow from its own frame loop. [frameNanos] is only ever read in the draw phase, so
 * emitting or finishing a pulse never recomposes the (large) hosting screen.
 */
@Stable
class PlayPauseGlowController internal constructor(private val scope: CoroutineScope) {
  private val pulses = ArrayList<GlowPulse>(GLOW_MAX_PULSES)
  private var frameNanos by mutableLongStateOf(0L)
  private var frameJob: Job? = null
  private val agslPainter: GlowAgslPainter? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) GlowAgslPainter.createOrNull() else null

  /** @param startsPlayback full-length glow for play, shorter and dimmer glow for pause. */
  fun emitFromCoordinates(
    rootCoords: LayoutCoordinates?,
    buttonCoords: LayoutCoordinates?,
    color: Color,
    startsPlayback: Boolean,
    maxRadiusFraction: Float = 0.48f,
  ) {
    if (
      rootCoords == null || !rootCoords.isAttached ||
      buttonCoords == null || !buttonCoords.isAttached
    ) return
    if (scope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return
    val center = rootCoords.localPositionOf(
      buttonCoords,
      Offset(buttonCoords.size.width / 2f, buttonCoords.size.height / 2f),
    )
    val maxRadius = max(rootCoords.size.width, rootCoords.size.height) * maxRadiusFraction
    if (maxRadius <= 0f) return
    if (pulses.size >= GLOW_MAX_PULSES) pulses.removeAt(0)
    pulses.add(
      GlowPulse(
        center = center,
        startRadius = max(buttonCoords.size.width, buttonCoords.size.height) * 0.30f,
        maxRadius = maxRadius,
        color = color,
        strength = if (startsPlayback) 1f else GLOW_PAUSE_STRENGTH,
        durationNanos = (if (startsPlayback) GLOW_PLAY_DURATION_MS else GLOW_PAUSE_DURATION_MS) * 1_000_000L,
      ),
    )
    if (frameJob?.isActive != true) {
      frameJob = scope.launch {
        while (pulses.isNotEmpty()) withFrameNanos(::tick)
      }
    }
  }

  private fun tick(nowNanos: Long) {
    for (pulse in pulses) {
      if (pulse.startNanos < 0L) pulse.startNanos = nowNanos
    }
    pulses.removeAll { nowNanos - it.startNanos >= it.durationNanos }
    frameNanos = nowNanos
  }

  internal fun draw(scope: DrawScope, peakAlpha: Float) {
    val now = frameNanos
    if (now == 0L) return
    for (i in pulses.indices) {
      val pulse = pulses[i]
      if (pulse.startNanos < 0L) continue
      val p = ((now - pulse.startNanos).toFloat() / pulse.durationNanos).coerceIn(0f, 1f)
      val ring = peakAlpha * pulse.strength * computeGlowRingAlpha(p)
      val fill = peakAlpha * pulse.strength * computeGlowFillAlpha(p)
      if (ring <= 0.001f && fill <= 0.001f) continue
      val expansion = computeGlowExpansion(p)
      val radius = pulse.startRadius + (pulse.maxRadius - pulse.startRadius) * expansion
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslPainter != null) {
        agslPainter.draw(scope, i, pulse.center, radius, expansion, ring, fill, pulse.color)
      } else {
        scope.drawGlowGradient(pulse.center, radius, ring, fill, pulse.color)
      }
    }
  }
}

private fun DrawScope.drawGlowGradient(center: Offset, radius: Float, ring: Float, fill: Float, color: Color) {
  val outer = radius * GLOW_OUTER_EXTENT
  drawCircle(
    brush = Brush.radialGradient(
      0.00f to color.copy(alpha = max(fill, ring * 0.30f)),
      0.30f to color.copy(alpha = max(fill * 0.72f, ring * 0.62f)),
      0.48f to color.copy(alpha = max(fill * 0.38f, ring * 0.93f)),
      0.58f to color.copy(alpha = ring),
      0.72f to color.copy(alpha = ring * 0.66f),
      0.86f to color.copy(alpha = ring * 0.20f),
      0.95f to color.copy(alpha = ring * 0.04f),
      1.00f to color.copy(alpha = 0f),
      center = center,
      radius = outer,
    ),
    radius = outer,
    center = center,
  )
}

/** Gaussian ring + center fill with sub-LSB dithering so low-alpha light never shows banding. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class GlowAgslPainter private constructor(private val shaders: Array<RuntimeShader>) {
  private val paints = Array(shaders.size) { Paint().apply { shader = shaders[it] } }

  fun draw(
    scope: DrawScope,
    slot: Int,
    center: Offset,
    radius: Float,
    expansion: Float,
    ring: Float,
    fill: Float,
    color: Color,
  ) {
    val shader = shaders[slot]
    shader.setFloatUniform("uCenter", center.x, center.y)
    shader.setFloatUniform("uRadius", radius)
    shader.setFloatUniform("uRingWidth", 0.46f - 0.14f * expansion)
    shader.setFloatUniform("uEdgeStart", 0.20f + 0.60f * expansion)
    shader.setFloatUniform("uAlpha", ring, fill)
    shader.setFloatUniform("uColor", color.red, color.green, color.blue)
    val extent = radius * GLOW_OUTER_EXTENT
    scope.drawIntoCanvas { canvas ->
      canvas.nativeCanvas.drawRect(
        max(0f, center.x - extent),
        max(0f, center.y - extent),
        min(scope.size.width, center.x + extent),
        min(scope.size.height, center.y + extent),
        paints[slot],
      )
    }
  }

  companion object {
    private const val GLOW_AGSL_SRC = """
      uniform float2 uCenter;
      uniform float uRadius;
      uniform float uRingWidth;
      uniform float uEdgeStart;
      uniform float2 uAlpha;
      uniform float3 uColor;

      float ign(float2 p) {
        return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
      }

      half4 main(float2 p) {
        float d = length(p - uCenter) / max(uRadius, 1.0);
        if (d >= 1.35) return half4(0.0);
        float q = (d - 0.78) / uRingWidth;
        float ring = exp(-q * q) * uAlpha.x;
        float fill = (1.0 - smoothstep(0.0, 1.2, d)) * uAlpha.y;
        float edge = 1.0 - smoothstep(uEdgeStart, 1.35, d);
        float a = (ring + fill - ring * fill) * edge;
        float dither = (ign(p) - 0.5) / 255.0 * smoothstep(0.0, 0.008, a);
        float3 rgb = clamp(uColor * a + dither, 0.0, a);
        return half4(half3(rgb), half(a));
      }
    """

    fun createOrNull(): GlowAgslPainter? = runCatching {
      GlowAgslPainter(Array(GLOW_MAX_PULSES) { RuntimeShader(GLOW_AGSL_SRC) })
    }.getOrNull()
  }
}

@Composable
fun rememberPlayPauseGlowController(): PlayPauseGlowController {
  val scope = rememberCoroutineScope()
  return remember(scope) { PlayPauseGlowController(scope) }
}

/**
 * Pixel-style light wash expanding from the Play/Pause button: a soft ring keeps its brightness
 * while it travels and only then dissolves, with no crisp edge or harsh center flash.
 */
@Composable
fun PlayPauseGlowOverlay(
  controller: PlayPauseGlowController,
  isDarkTheme: Boolean,
  modifier: Modifier = Modifier,
) {
  val peakAlpha = if (isDarkTheme) 0.30f else 0.22f
  Box(
    modifier = modifier
      .fillMaxSize()
      .drawBehind { controller.draw(this, peakAlpha) },
  )
}
