package com.startips.xmusic.ui.components.m3e

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion
import kotlin.math.roundToInt

@Immutable
data class ExpressiveGroupOption<T>(
  val id: T,
  val label: String,
  val testTag: String? = null,
)

enum class ExpressiveGroupSize { Sm, Md }
enum class ExpressiveGroupTone { Primary, Secondary }

@Composable
fun <T> ExpressiveButtonGroup(
  options: List<ExpressiveGroupOption<T>>,
  selectedId: T,
  onSelect: (T) -> Unit,
  modifier: Modifier = Modifier,
  size: ExpressiveGroupSize = ExpressiveGroupSize.Sm,
  tone: ExpressiveGroupTone = ExpressiveGroupTone.Secondary,
  containerColor: Color = XmusicGlass.pillTrack(),
) {
  val haptics = LocalXmusicHaptics.current
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val density = LocalDensity.current
  val reducedMotion = PowerSaveMonitor.isPowerSaveMode(context)

  val activeIndex = options.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
  var trackWidthPx by remember { mutableIntStateOf(0) }
  val jelly = rememberJellySpan(
    activeIndex = activeIndex,
    count = options.size.coerceAtLeast(1),
    totalSpanPx = trackWidthPx.toFloat(),
    reducedMotion = reducedMotion,
  )

  val outerCorner = if (size == ExpressiveGroupSize.Sm) 18.dp else 20.dp
  val pillCorner = if (size == ExpressiveGroupSize.Sm) 15.dp else 17.dp
  val minH = if (size == ExpressiveGroupSize.Sm) 34.dp else 38.dp
  val activeBg = if (tone == ExpressiveGroupTone.Primary) scheme.primaryContainer else scheme.secondaryContainer
  val activeFg = if (tone == ExpressiveGroupTone.Primary) scheme.onPrimaryContainer else scheme.onSecondaryContainer

  Box(
    modifier = modifier
      .clip(RoundedCornerShape(outerCorner))
      .background(containerColor)
      .padding(3.dp),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(IntrinsicSize.Min)
        .onSizeChanged { trackWidthPx = it.width },
    ) {
      if (trackWidthPx > 0 && jelly.lengthPx > 0f && options.isNotEmpty()) {
        val pillWidthDp = with(density) { jelly.lengthPx.toDp() }
        Box(
          modifier = Modifier
            .align(Alignment.CenterStart)
            .offset { IntOffset(jelly.startPx.roundToInt(), 0) }
            .fillMaxHeight()
            .width(pillWidthDp)
            .graphicsLayer {
              scaleY = jelly.crossAxisScale
            }
            .clip(RoundedCornerShape(pillCorner))
            .background(activeBg),
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        options.forEach { option ->
          val active = option.id == selectedId
          val interactionSource = remember(option.id) { MutableInteractionSource() }
          val pressed by interactionSource.collectIsPressedAsState()
          val bouncy = rememberBouncyClickState(dipScale = 0.91f, dipMs = 55, dampingRatio = 0.38f, stiffness = 440f)

          val animScale by animateFloatAsState(
            targetValue = if (pressed && !reducedMotion) 0.94f else 1f,
            animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
            label = "grpScale",
          )
          val fgColor by animateColorAsState(
            targetValue = if (active) activeFg else scheme.onSurfaceVariant,
            label = "grpFg",
          )

          Box(
            modifier = Modifier
              .weight(1f)
              .then(if (option.testTag != null) Modifier.testTag(option.testTag) else Modifier)
              .graphicsLayer {
                val s = animScale * bouncy.scale
                scaleX = s
                scaleY = s
              }
              .clip(RoundedCornerShape(pillCorner))
              .background(if (pressed && !active) scheme.onSurface.copy(alpha = 0.06f) else Color.Transparent)
              .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.RadioButton,
              ) {
                if (!active) {
                  haptics.perform(HapticType.TICK)
                  bouncy.trigger(0L) { onSelect(option.id) }
                }
              }
              .defaultMinSize(minHeight = minH)
              .padding(
                vertical = if (size == ExpressiveGroupSize.Sm) 7.dp else 9.dp,
                horizontal = if (size == ExpressiveGroupSize.Sm) 6.dp else 8.dp,
              ),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = option.label,
              color = fgColor,
              fontSize = if (size == ExpressiveGroupSize.Sm) 13.sp else 14.sp,
              fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}
