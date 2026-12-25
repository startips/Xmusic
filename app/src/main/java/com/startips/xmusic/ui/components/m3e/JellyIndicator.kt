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
import androidx.compose.ui.platform.LocalDensity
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
data class NavDockMomentumImpulse(
  val offsetDp: Float,
  val mainAxisScale: Float,
  val crossAxisScale: Float,
)

@Immutable
data class NavDockMomentumState(
  val offsetPx: Float,
  val mainAxisScale: Float,
  val crossAxisScale: Float,
)

/**
 * Computes directional liquid-momentum nudge and subtle squash/stretch for a floating nav dock
 * when switching between [fromIndex] and [toIndex].
 */
internal fun computeNavDockMomentumImpulse(
  fromIndex: Int,
  toIndex: Int,
): NavDockMomentumImpulse {
  val delta = toIndex - fromIndex
  if (delta == 0) return NavDockMomentumImpulse(0f, 1f, 1f)
  val direction = if (delta > 0) 1f else -1f
  val stepFactor = (abs(delta).coerceAtMost(3) - 1) / 2f
  val offsetDp = direction * (3.2f + 1.8f * stepFactor)
  val stretch = 0.013f + 0.005f * stepFactor
  val squash = 0.010f + 0.004f * stepFactor
  return NavDockMomentumImpulse(
    offsetDp = offsetDp,
    mainAxisScale = 1f + stretch,
    crossAxisScale = 1f - squash,
  )
}

/**
 * GPU-only directional nudge + bouncy spring settle for the floating bottom dock / side rail.
 * Stays steady while actively finger-scrubbing and degrades cleanly under [reducedMotion].
 */
@Composable
fun rememberNavDockMomentum(
  activeIndex: Int,
  isScrubbing: Boolean,
  reducedMotion: Boolean,
): NavDockMomentumState {
  val density = LocalDensity.current
  val offsetAnim = remember { Animatable(0f) }
  val mainScaleAnim = remember { Animatable(1f) }
  val crossScaleAnim = remember { Animatable(1f) }
  var settledIndex by remember { mutableIntStateOf(activeIndex) }
  var wasScrubbing by remember { mutableStateOf(isScrubbing) }

  LaunchedEffect(activeIndex, isScrubbing, reducedMotion) {
    if (reducedMotion) {
      settledIndex = activeIndex
      wasScrubbing = isScrubbing
      offsetAnim.snapTo(0f)
      mainScaleAnim.snapTo(1f)
      crossScaleAnim.snapTo(1f)
      return@LaunchedEffect
    }
    if (isScrubbing) {
      wasScrubbing = true
      return@LaunchedEffect
    }
    val fromIndex = settledIndex
    val finishedScrub = wasScrubbing
    wasScrubbing = false
    settledIndex = activeIndex
    if (fromIndex == activeIndex) {
      if (finishedScrub && (offsetAnim.value != 0f || mainScaleAnim.value != 1f || crossScaleAnim.value != 1f)) {
        val settleSpec = spring<Float>(dampingRatio = 0.42f, stiffness = 460f)
        launch { offsetAnim.animateTo(0f, settleSpec) }
        launch { mainScaleAnim.animateTo(1f, settleSpec) }
        launch { crossScaleAnim.animateTo(1f, settleSpec) }
      }
      return@LaunchedEffect
    }
    val impulse = computeNavDockMomentumImpulse(fromIndex = fromIndex, toIndex = activeIndex)
    val kickPx = with(density) { impulse.offsetDp.dp.toPx() }
    val kickSpec = tween<Float>(durationMillis = 72, easing = FastOutSlowInEasing)
    val reboundSpec = spring<Float>(dampingRatio = 0.42f, stiffness = 460f)
    launch {
      offsetAnim.animateTo(kickPx, kickSpec)
      offsetAnim.animateTo(0f, reboundSpec)
    }
    launch {
      mainScaleAnim.animateTo(impulse.mainAxisScale, kickSpec)
      mainScaleAnim.animateTo(1f, reboundSpec)
    }
    launch {
      crossScaleAnim.animateTo(impulse.crossAxisScale, kickSpec)
      crossScaleAnim.animateTo(1f, reboundSpec)
    }
  }

  return NavDockMomentumState(
    offsetPx = offsetAnim.value,
    mainAxisScale = mainScaleAnim.value,
    crossAxisScale = crossScaleAnim.value,
  )
}
