package com.startips.xmusic.ui.shell

import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.startips.xmusic.ui.theme.LocalCarMode
import com.startips.xmusic.ui.theme.XmusicMotion
import kotlin.math.roundToInt

private val CompactLandscapeMaxHeight = 480.dp
private val CollapsibleHeaderHeight = 52.dp

/** Phones held sideways: too short to spend three rows on titles and chips. */
internal fun isCompactLandscape(height: Dp, carLayout: Boolean): Boolean =
  !carLayout && height < CompactLandscapeMaxHeight

@Composable
internal fun rememberCompactLandscape(): Boolean {
  val config = LocalConfiguration.current
  return config.screenWidthDp > config.screenHeightDp &&
    isCompactLandscape(config.screenHeightDp.dp, LocalCarMode.current)
}

/** Slides the title bar away while scrolling down and brings it back on the first upward scroll. */
@Stable
internal class HeaderCollapseState(private val rangePx: Float, private val enabled: Boolean) {
  var offsetPx by mutableFloatStateOf(0f)
    private set
  val fraction: Float get() = if (rangePx > 0f) -offsetPx / rangePx else 0f

  suspend fun settle(expanded: Boolean) {
    val target = if (expanded) 0f else -rangePx
    if (offsetPx == target) return
    animate(offsetPx, target, animationSpec = XmusicMotion.spatialSmooth()) { value, _ ->
      offsetPx = value.coerceIn(-rangePx, 0f)
    }
  }

  val connection = object : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
      if (!enabled || available.y == 0f) return Offset.Zero
      val next = (offsetPx + available.y).coerceIn(-rangePx, 0f)
      val consumed = next - offsetPx
      offsetPx = next
      return Offset(0f, consumed)
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
      if (enabled) settle(expanded = fraction < 0.5f)
      return Velocity.Zero
    }
  }
}

@Composable
internal fun rememberHeaderCollapseState(enabled: Boolean, resetKey: Any): HeaderCollapseState {
  val rangePx = with(LocalDensity.current) { CollapsibleHeaderHeight.toPx() }
  val state = remember(enabled, rangePx) { HeaderCollapseState(rangePx, enabled) }
  LaunchedEffect(state, resetKey) { state.settle(expanded = true) }
  return state
}

/** Shrinks the header from the bottom; the status-bar inset above the title always stays. */
internal fun Modifier.collapsingHeader(state: HeaderCollapseState): Modifier = this
  .clipToBounds()
  .layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val offset = state.offsetPx.roundToInt()
    layout(placeable.width, (placeable.height + offset).coerceAtLeast(0)) {
      placeable.placeWithLayer(0, offset) { alpha = 1f - state.fraction }
    }
  }
