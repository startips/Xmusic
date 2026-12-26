package com.startips.xmusic.ui.components.m3e

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.startips.xmusic.ui.theme.XmusicMotion
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

/**
 * Computed geometry for a liquid/jelly pill indicator sliding along a 1D axis
 * (horizontal for bottom dock / segmented controls, vertical for landscape floating rail).
 */
@Immutable
data class JellySpanGeometry(
  val startPx: Float,
  val lengthPx: Float,
  val crossAxisScale: Float,
)

/**
 * Volume-conserving squash factor for the cross-axis (height when sliding horizontally,
 * width when sliding vertically). When the pill stretches beyond [restSpanPx], it gently
 * compresses along the perpendicular axis up to [maxSquash].
 */
internal fun computeJellyCrossAxisScale(
  currentSpanPx: Float,
  restSpanPx: Float,
  maxSquash: Float = 0.14f,
): Float {
  if (restSpanPx <= 0f || currentSpanPx <= 0f || !currentSpanPx.isFinite() || !restSpanPx.isFinite()) {
    return 1f
  }
  val safeMax = maxSquash.coerceIn(0f, 0.35f)
  val stretchRatio = (currentSpanPx / restSpanPx - 1f).coerceAtLeast(0f)
  return (1f - stretchRatio * safeMax).coerceIn(1f - safeMax, 1f)
}

/**
 * Maps a pointer coordinate along a uniform [count]-slot dock of [totalSpanPx] into a
 * valid slot index `[0, count - 1]`.
 */
internal fun resolveScrubIndex(
  pointerPx: Float,
  totalSpanPx: Float,
  count: Int,
): Int {
  if (count <= 1 || totalSpanPx <= 0f || !pointerPx.isFinite()) return 0
  val slot = totalSpanPx / count.toFloat()
  return (pointerPx / slot).toInt().coerceIn(0, count - 1)
}

/**
 * Symmetric asymptotic rubber-band displacement curve for swipe-to-skip and pull-to-dismiss.
 * Responsive near zero and smoothly approaches +/- [maxOffsetPx] without hard clipping.
 */
internal fun computeElasticDragOffset(
  rawDeltaPx: Float,
  maxOffsetPx: Float,
): Float {
  if (rawDeltaPx == 0f || maxOffsetPx <= 0f || !rawDeltaPx.isFinite() || !maxOffsetPx.isFinite()) {
    return 0f
  }
  val mag = abs(rawDeltaPx)
  val factor = maxOffsetPx * 1.15f
  val damped = maxOffsetPx * (1f - exp((-mag / factor).toDouble()).toFloat())
  return sign(rawDeltaPx) * damped
}

/**
 * Dual-endpoint asynchronous spring state for a "jelly / liquid drop" sliding indicator.
 *
 * When moving forward (`target > prev`), the leading (end) edge springs faster with a livelier
 * bounce while the trailing (start) edge follows slightly behind, stretching the capsule mid-flight
 * and snapping back into place upon landing. Moving backward swaps lead and trail.
 *
 * When [scrubCenterPx] is non-null (active finger drag-to-scrub), the capsule tracks the finger
 * directly within `[0, totalSpanPx]` and settles smoothly with [XmusicMotion.jellySettle] on release.
 */
@Composable
fun rememberJellySpan(
  activeIndex: Int,
  count: Int,
  totalSpanPx: Float,
  reducedMotion: Boolean,
  scrubCenterPx: Float? = null,
): JellySpanGeometry {
  val safeCount = count.coerceAtLeast(1)
  val safeIndex = activeIndex.coerceIn(0, safeCount - 1)
  val slotSpan = if (totalSpanPx > 0f) totalSpanPx / safeCount.toFloat() else 0f

  val targetStart = slotSpan * safeIndex
  val targetEnd = targetStart + slotSpan

  val startAnim = remember { Animatable(targetStart) }
  val endAnim = remember { Animatable(targetEnd) }
  var initialized by remember { mutableStateOf(false) }
  var lastIndex by remember { mutableIntStateOf(safeIndex) }
  var lastTotalSpan by remember { mutableStateOf(totalSpanPx) }

  // Snap immediately on first valid measurement or container resize (rotation/profile change)
  LaunchedEffect(totalSpanPx, safeCount) {
    if (totalSpanPx <= 0f) return@LaunchedEffect
    if (!initialized || abs(totalSpanPx - lastTotalSpan) > 1f) {
      startAnim.snapTo(targetStart)
      endAnim.snapTo(targetEnd)
      lastIndex = safeIndex
      lastTotalSpan = totalSpanPx
      initialized = true
    }
  }

  // Live finger drag-to-scrub tracking
  LaunchedEffect(scrubCenterPx, slotSpan, totalSpanPx) {
    if (totalSpanPx <= 0f || slotSpan <= 0f || !initialized) return@LaunchedEffect
    val center = scrubCenterPx ?: return@LaunchedEffect
    val half = slotSpan * 0.5f
    val clampedCenter = center.coerceIn(half, (totalSpanPx - half).coerceAtLeast(half))
    val s = (clampedCenter - half).coerceIn(0f, totalSpanPx)
    val e = (clampedCenter + half).coerceIn(s, totalSpanPx)
    if (reducedMotion) {
      startAnim.snapTo(s)
      endAnim.snapTo(e)
    } else {
      launch { startAnim.snapTo(s) }
      launch { endAnim.snapTo(e) }
    }
  }

  // Asynchronous leading/trailing spring on index change or scrub release
  val isScrubbing = scrubCenterPx != null
  LaunchedEffect(safeIndex, isScrubbing, reducedMotion, initialized) {
    if (!initialized || totalSpanPx <= 0f || isScrubbing) return@LaunchedEffect
    val prev = lastIndex
    lastIndex = safeIndex
    if (reducedMotion) {
      launch { startAnim.animateTo(targetStart, tween(120, easing = FastOutSlowInEasing)) }
      launch { endAnim.animateTo(targetEnd, tween(120, easing = FastOutSlowInEasing)) }
      return@LaunchedEffect
    }
    when {
      safeIndex > prev -> {
        // Moving right / down: end edge leads, start edge trails
        launch { endAnim.animateTo(targetEnd, XmusicMotion.jellyLead()) }
        launch { startAnim.animateTo(targetStart, XmusicMotion.jellyTrail()) }
      }
      safeIndex < prev -> {
        // Moving left / up: start edge leads, end edge trails
        launch { startAnim.animateTo(targetStart, XmusicMotion.jellyLead()) }
        launch { endAnim.animateTo(targetEnd, XmusicMotion.jellyTrail()) }
      }
      else -> {
        // Settling back into active slot after scrub release
        launch { startAnim.animateTo(targetStart, XmusicMotion.jellySettle()) }
        launch { endAnim.animateTo(targetEnd, XmusicMotion.jellySettle()) }
      }
    }
  }

  if (totalSpanPx <= 0f) {
    return JellySpanGeometry(startPx = 0f, lengthPx = 0f, crossAxisScale = 1f)
  }

  val rawStart = startAnim.value
  val rawEnd = endAnim.value
  val clampedStart = minOf(rawStart, rawEnd).coerceIn(0f, totalSpanPx)
  val clampedEnd = maxOf(rawStart, rawEnd).coerceIn(clampedStart, totalSpanPx)
  val length = (clampedEnd - clampedStart).coerceAtLeast(slotSpan * 0.55f)
  val crossScale = if (reducedMotion) {
    1f
  } else {
    computeJellyCrossAxisScale(currentSpanPx = length, restSpanPx = slotSpan)
  }
  return JellySpanGeometry(
    startPx = clampedStart.coerceAtMost((totalSpanPx - length).coerceAtLeast(0f)),
    lengthPx = length.coerceAtMost(totalSpanPx),
    crossAxisScale = crossScale,
  )
}

@Immutable
data class DockRimHighlightState(
  val intensity: Float,
)

internal const val DOCK_RIM_REST_INTENSITY: Float = 0.45f
internal const val DOCK_RIM_SCRUB_INTENSITY: Float = 0.85f
internal const val DOCK_RIM_PEAK_INTENSITY: Float = 1.0f

/**
 * Computes the peak specular rim alpha for a stationary frosted navigation dock.
 * Keeps resting light subtle while brightening smoothly during tab transitions and scrubbing.
 */
internal fun computeDockRimHighlightAlpha(
  intensity: Float,
  isDark: Boolean,
): Float {
  if (!intensity.isFinite()) return 0f
  val clamped = intensity.coerceIn(0f, 1f)
  val maxAlpha = if (isDark) 0.50f else 0.42f
  return clamped * maxAlpha
}

/**
 * Computes the focal coordinate (in dock px) for the specular rim highlight from the
 * active jelly pill geometry and inner dock padding.
 */
internal fun computeDockRimFocusPx(
  pillStartPx: Float,
  pillLengthPx: Float,
  innerPaddingPx: Float,
  dockSpanPx: Float,
): Float {
  if (dockSpanPx <= 0f || !dockSpanPx.isFinite()) return 0f
  val center = innerPaddingPx + pillStartPx + pillLengthPx * 0.5f
  if (!center.isFinite()) return dockSpanPx * 0.5f
  return center.coerceIn(0f, dockSpanPx)
}

/**
 * Drives the intensity envelope of the frosted-glass specular rim highlight on the
 * stationary bottom dock / side rail: steady soft catchlight at rest, elevated while
 * scrubbing, and a brief light swell when switching tabs.
 */
@Composable
fun rememberDockRimHighlight(
  activeIndex: Int,
  isScrubbing: Boolean,
  reducedMotion: Boolean,
): DockRimHighlightState {
  val intensityAnim = remember { Animatable(DOCK_RIM_REST_INTENSITY) }
  var settledIndex by remember { mutableIntStateOf(activeIndex) }

  LaunchedEffect(activeIndex, isScrubbing, reducedMotion) {
    if (reducedMotion) {
      settledIndex = activeIndex
      intensityAnim.snapTo(DOCK_RIM_REST_INTENSITY)
      return@LaunchedEffect
    }
    if (isScrubbing) {
      intensityAnim.animateTo(
        targetValue = DOCK_RIM_SCRUB_INTENSITY,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
      )
      return@LaunchedEffect
    }
    val changed = settledIndex != activeIndex
    settledIndex = activeIndex
    if (changed) {
      intensityAnim.animateTo(
        targetValue = DOCK_RIM_PEAK_INTENSITY,
        animationSpec = tween(durationMillis = 95, easing = FastOutSlowInEasing),
      )
      intensityAnim.animateTo(
        targetValue = DOCK_RIM_REST_INTENSITY,
        animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing),
      )
    } else if (abs(intensityAnim.value - DOCK_RIM_REST_INTENSITY) > 0.01f) {
      intensityAnim.animateTo(
        targetValue = DOCK_RIM_REST_INTENSITY,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
      )
    }
  }

  return DockRimHighlightState(intensity = intensityAnim.value)
}

/**
 * Draws a liquid-glass specular rim highlight along the frosted dock perimeter centered on
 * the active pill's live position, without displacing or wobbling the dock frame.
 */
fun Modifier.dockSpecularRim(
  isHorizontal: Boolean,
  pillStartPx: Float,
  pillLengthPx: Float,
  innerPadding: Dp,
  cornerRadius: Dp?,
  intensity: Float,
  accentColor: Color,
  isDark: Boolean,
): Modifier = drawWithContent {
  drawContent()
  if (size.width <= 0f || size.height <= 0f || pillLengthPx <= 0f) return@drawWithContent
  val peakAlpha = computeDockRimHighlightAlpha(intensity = intensity, isDark = isDark)
  if (peakAlpha <= 0.005f) return@drawWithContent

  val strokePx = 1.25.dp.toPx()
  val halfStroke = strokePx * 0.5f
  val padPx = innerPadding.toPx()
  val radiusPx = (cornerRadius?.toPx() ?: (minOf(size.width, size.height) * 0.5f))
    .coerceAtMost(minOf(size.width, size.height) * 0.5f)
  val insetCorner = (radiusPx - halfStroke).coerceAtLeast(0f)

  val rimColor = if (isDark) {
    lerp(Color.White, accentColor, 0.28f)
  } else {
    lerp(accentColor, Color.White, 0.32f)
  }

  val focusCenter: Offset
  val glowRadius: Float
  if (isHorizontal) {
    val focusX = computeDockRimFocusPx(pillStartPx, pillLengthPx, padPx, size.width)
    focusCenter = Offset(focusX, size.height * 0.16f)
    glowRadius = maxOf(size.height * 1.95f, size.width * 0.34f)
  } else {
    val focusY = computeDockRimFocusPx(pillStartPx, pillLengthPx, padPx, size.height)
    focusCenter = Offset(size.width * 0.20f, focusY)
    glowRadius = maxOf(size.width * 1.95f, size.height * 0.34f)
  }

  val rimBrush = Brush.radialGradient(
    colorStops = arrayOf(
      0f to rimColor.copy(alpha = peakAlpha),
      0.52f to rimColor.copy(alpha = peakAlpha * 0.38f),
      1f to rimColor.copy(alpha = 0f),
    ),
    center = focusCenter,
    radius = glowRadius,
  )

  drawRoundRect(
    brush = rimBrush,
    topLeft = Offset(halfStroke, halfStroke),
    size = Size(
      width = (size.width - strokePx).coerceAtLeast(0f),
      height = (size.height - strokePx).coerceAtLeast(0f),
    ),
    cornerRadius = CornerRadius(insetCorner, insetCorner),
    style = Stroke(width = strokePx),
  )

  // Soft interior edge sheen directly beneath the specular catchlight
  val sheenAlpha = peakAlpha * (if (isDark) 0.24f else 0.18f)
  val sheenBrush = Brush.radialGradient(
    colorStops = arrayOf(
      0f to rimColor.copy(alpha = sheenAlpha),
      0.65f to rimColor.copy(alpha = sheenAlpha * 0.25f),
      1f to rimColor.copy(alpha = 0f),
    ),
    center = focusCenter,
    radius = glowRadius * 0.72f,
  )
  drawRoundRect(
    brush = sheenBrush,
    topLeft = Offset.Zero,
    size = size,
    cornerRadius = CornerRadius(radiusPx, radiusPx),
  )
}
