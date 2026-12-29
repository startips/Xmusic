package com.startips.xmusic.ui.components.m3e

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import kotlin.math.max
import kotlin.math.pow

data class PlayPauseGlowPulse(
  val center: Offset,
  val startRadius: Float,
  val maxRadius: Float,
  val color: Color,
  var startNanos: Long,
  val durationNanos: Long,
)

class PlayPauseGlowController {
  val pulses = mutableListOf<PlayPauseGlowPulse>()
  var frameNanos by mutableLongStateOf(0L)
  var hasActivePulses by mutableStateOf(false)

  fun emit(
    center: Offset,
    startRadius: Float,
    maxRadius: Float,
    color: Color,
    durationMs: Long = 920L,
  ) {
    if (center == Offset.Unspecified || maxRadius <= 0f) return
    if (pulses.size >= 4) {
      pulses.removeAt(0)
    }
    pulses.add(
      PlayPauseGlowPulse(
        center = center,
        startRadius = startRadius,
        maxRadius = maxRadius,
        color = color,
        startNanos = -1L,
        durationNanos = durationMs * 1_000_000L,
      ),
    )
    hasActivePulses = true
  }

  fun emitFromCoordinates(
    rootCoords: LayoutCoordinates?,
    buttonCoords: LayoutCoordinates?,
    color: Color,
    durationMs: Long = 920L,
    maxRadiusFraction: Float = 0.48f,
  ) {
    if (
      rootCoords == null || !rootCoords.isAttached ||
      buttonCoords == null || !buttonCoords.isAttached
    ) return
    val center = rootCoords.localPositionOf(
      buttonCoords,
      Offset(buttonCoords.size.width / 2f, buttonCoords.size.height / 2f),
    )
    val btnRadius = max(buttonCoords.size.width, buttonCoords.size.height) / 2f
    val maxDim = max(rootCoords.size.width, rootCoords.size.height).toFloat()
    emit(
      center = center,
      startRadius = btnRadius * 0.85f,
      maxRadius = maxDim * maxRadiusFraction,
      color = color,
      durationMs = durationMs,
    )
  }

  fun tick(nowNanos: Long) {
    for (pulse in pulses) {
      if (pulse.startNanos < 0L) {
        pulse.startNanos = nowNanos
      }
    }
    pulses.removeAll { pulse -> pulse.startNanos >= 0L && nowNanos - pulse.startNanos >= pulse.durationNanos }
    frameNanos = nowNanos
    hasActivePulses = pulses.isNotEmpty()
  }
}

@Composable
fun rememberPlayPauseGlowController(): PlayPauseGlowController {
  val controller = remember { PlayPauseGlowController() }
  LaunchedEffect(controller.hasActivePulses) {
    while (controller.hasActivePulses) {
      withFrameNanos { now ->
        controller.tick(now)
      }
    }
  }
  return controller
}

/**
 * Unclipped Pixel-style subtle half-screen radial glow wash expanding from the
 * Play/Pause button center with no crisp ring or harsh center flash.
 */
@Composable
fun PlayPauseGlowOverlay(
  controller: PlayPauseGlowController,
  isDarkTheme: Boolean,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier
      .fillMaxSize()
      .drawBehind {
        val now = controller.frameNanos
        if (now == 0L || controller.pulses.isEmpty()) return@drawBehind
        val maxAlpha = if (isDarkTheme) 0.18f else 0.14f
        for (pulse in controller.pulses) {
          val start = pulse.startNanos
          if (start < 0L) continue
          val p = ((now - start).toFloat() / pulse.durationNanos.toFloat()).coerceIn(0f, 1f)
          val inv = 1f - p
          val eased = 1f - inv.pow(2.4f)
          val radius = pulse.startRadius + (pulse.maxRadius - pulse.startRadius) * eased
          val fadeInRaw = (p / 0.10f).coerceIn(0f, 1f)
          val fadeIn = fadeInRaw * fadeInRaw * (3f - 2f * fadeInRaw)
          val fadeOut = inv.pow(1.55f)
          val alpha = maxAlpha * fadeIn * fadeOut
          if (alpha <= 0.002f || radius <= 1f) continue

          val softBrush = Brush.radialGradient(
            0.00f to pulse.color.copy(alpha = alpha * 0.45f),
            0.28f to pulse.color.copy(alpha = alpha * 0.88f),
            0.52f to pulse.color.copy(alpha = alpha),
            0.74f to pulse.color.copy(alpha = alpha * 0.44f),
            0.90f to pulse.color.copy(alpha = alpha * 0.10f),
            1.00f to Color.Transparent,
            center = pulse.center,
            radius = radius,
          )
          drawCircle(
            brush = softBrush,
            radius = radius,
            center = pulse.center,
          )
        }
      },
  )
}
