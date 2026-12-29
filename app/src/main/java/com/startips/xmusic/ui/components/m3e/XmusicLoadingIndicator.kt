package com.startips.xmusic.ui.components.m3e

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.startips.xmusic.core.util.PowerSaveMonitor
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

private const val MORPH_SEGMENTS = 72
private const val TWO_PI = (PI * 2.0).toFloat()

private fun smoothstep(t: Float): Float {
  val x = t.coerceIn(0f, 1f)
  return x * x * (3f - 2f * x)
}

private fun sampleExpressiveShapeRadius(angle: Float, shapeIndex: Int): Float = when (shapeIndex % 3) {
  0 -> 1f + 0.13f * cos(4f * angle) // 4-lobe Clover
  1 -> 1f + 0.08f * cos(8f * angle) // 8-lobe Cookie / Scallop
  else -> 1f + 0.11f * cos(6f * angle) // 6-lobe Soft Burst
}

/**
 * Material 3 Expressive morphing-polygon loading indicator.
 * Continuously morphs between Clover, Cookie/Scallop, and Soft Burst polygons while rotating,
 * and falls back to a calm static scallop in power-save mode.
 */
@Composable
fun XmusicLoadingIndicator(
  modifier: Modifier = Modifier,
  size: Dp = 44.dp,
  contained: Boolean = false,
  color: Color = MaterialTheme.colorScheme.primary,
  containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
  containedIndicatorColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
) {
  val context = LocalContext.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode() || !LocalContentActive.current

  val morphPhase: Float
  val rotationDeg: Float
  if (reducedMotion) {
    morphPhase = 1f
    rotationDeg = 0f
  } else {
    val transition = rememberInfiniteTransition(label = "m3eLoading")
    val animPhase by transition.animateFloat(
      initialValue = 0f,
      targetValue = 3f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 2100, easing = LinearEasing),
        repeatMode = RepeatMode.Restart,
      ),
      label = "m3eMorphPhase",
    )
    val animRot by transition.animateFloat(
      initialValue = 0f,
      targetValue = 360f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 2400, easing = LinearEasing),
        repeatMode = RepeatMode.Restart,
      ),
      label = "m3eMorphRot",
    )
    morphPhase = animPhase
    rotationDeg = animRot
  }

  val shapePath = remember { Path() }
  val drawColor = if (contained) containedIndicatorColor else color

  val canvasContent: @Composable (Modifier) -> Unit = { canvasMod ->
    Canvas(modifier = canvasMod) {
      val cx = this.size.width * 0.5f
      val cy = this.size.height * 0.5f
      val baseR = minOf(cx, cy) * 0.82f
      val idx0 = floor(morphPhase).toInt().coerceIn(0, 2)
      val idx1 = (idx0 + 1) % 3
      val frac = smoothstep(morphPhase - idx0)

      shapePath.reset()
      for (i in 0..MORPH_SEGMENTS) {
        val theta = (i.toFloat() / MORPH_SEGMENTS) * TWO_PI
        val r0 = sampleExpressiveShapeRadius(theta, idx0)
        val r1 = sampleExpressiveShapeRadius(theta, idx1)
        val r = baseR * (r0 + (r1 - r0) * frac)
        val x = cx + r * cos(theta)
        val y = cy + r * sin(theta)
        if (i == 0) shapePath.moveTo(x, y) else shapePath.lineTo(x, y)
      }
      shapePath.close()

      rotate(degrees = rotationDeg, pivot = Offset(cx, cy)) {
        drawPath(path = shapePath, color = drawColor)
      }
    }
  }

  if (contained) {
    Box(
      modifier = modifier
        .size(size)
        .clip(CircleShape)
        .background(containerColor),
      contentAlignment = Alignment.Center,
    ) {
      canvasContent(Modifier.size(size * 0.62f))
    }
  } else {
    canvasContent(modifier.size(size))
  }
}

/**
 * Material 3 Expressive wavy determinate linear progress bar matching Xmusic's
 * acoustic wave visual language.
 */
@Composable
fun XmusicWavyLinearProgress(
  progress: () -> Float,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode() || !LocalContentActive.current
  val clamped = progress().coerceIn(0f, 1f)
  val animateWave = !reducedMotion && clamped > 0.01f && clamped < 0.995f

  val wavePhase: Float = if (animateWave) {
    val transition = rememberInfiniteTransition(label = "m3eWavyLinear")
    val anim by transition.animateFloat(
      initialValue = 0f,
      targetValue = TWO_PI,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 1200, easing = LinearEasing),
        repeatMode = RepeatMode.Restart,
      ),
      label = "m3eWavePhase",
    )
    anim
  } else {
    0f
  }

  val wavePath = remember { Path() }
  val activeColor = scheme.primary
  val trackColor = scheme.surfaceContainerHighest

  Canvas(
    modifier = modifier.defaultMinSize(minHeight = 10.dp),
  ) {
    val w = size.width
    val cy = size.height * 0.5f
    if (w <= 0f) return@Canvas

    val strokePx = 3.2.dp.toPx()
    val halfStroke = strokePx * 0.5f
    val usableW = (w - strokePx).coerceAtLeast(0f)
    val activeEnd = halfStroke + usableW * clamped
    val gapPx = 5.dp.toPx()

    // Inactive straight track + end stop dot
    val trackStart = if (clamped > 0.005f) activeEnd + gapPx else halfStroke
    val trackEnd = w - halfStroke
    if (trackStart < trackEnd) {
      drawLine(
        color = trackColor,
        start = Offset(trackStart, cy),
        end = Offset(trackEnd, cy),
        strokeWidth = strokePx,
        cap = StrokeCap.Round,
      )
      drawCircle(
        color = activeColor.copy(alpha = 0.45f),
        radius = strokePx * 0.45f,
        center = Offset(trackEnd, cy),
      )
    }

    // Active wavy progress segment
    if (clamped > 0.005f) {
      val ampPx = if (clamped >= 0.995f) 0f else minOf(2.2.dp.toPx(), (size.height - strokePx) * 0.45f).coerceAtLeast(0f)
      val wavelengthPx = 20.dp.toPx()
      val span = (activeEnd - halfStroke).coerceAtLeast(0f)
      val steps = (span / 2.dp.toPx()).toInt().coerceIn(8, 160)
      wavePath.reset()
      for (i in 0..steps) {
        val frac = i.toFloat() / steps
        val x = halfStroke + span * frac
        val edgeDamp = minOf(frac * 8f, (1f - frac) * 8f, 1f).coerceIn(0f, 1f)
        val y = cy + sin((x / wavelengthPx) * TWO_PI - wavePhase) * ampPx * edgeDamp
        if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
      }
      drawPath(
        path = wavePath,
        color = activeColor,
        style = Stroke(
          width = strokePx,
          cap = StrokeCap.Round,
          join = StrokeJoin.Round,
        ),
      )
    }
  }
}

/**
 * PullToRefreshBox paired with Material 3 Expressive's morphing LoadingIndicator.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XmusicPullToRefreshBox(
  isRefreshing: Boolean,
  onRefresh: () -> Unit,
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val state = rememberPullToRefreshState()
  PullToRefreshBox(
    isRefreshing = isRefreshing,
    onRefresh = onRefresh,
    state = state,
    modifier = modifier,
    indicator = {
      PullToRefreshDefaults.IndicatorBox(
        state = state,
        isRefreshing = isRefreshing,
        modifier = Modifier.align(Alignment.TopCenter),
        containerColor = scheme.primaryContainer,
      ) {
        XmusicLoadingIndicator(
          size = 24.dp,
          contained = false,
          color = scheme.onPrimaryContainer,
        )
      }
    },
    content = content,
  )
}
