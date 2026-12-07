package cn.toside.music.mobile.ui.components.m3e

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.toside.music.mobile.ui.theme.LocalXmusicHaptics
import cn.toside.music.mobile.ui.theme.XmusicMotion
import cn.toside.music.mobile.utils.HapticType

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
  containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
) {
  val haptics = LocalXmusicHaptics.current
  val scheme = MaterialTheme.colorScheme

  Row(
    modifier = modifier
      .clip(RoundedCornerShape(20.dp))
      .background(containerColor)
      .padding(3.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    options.forEachIndexed { index, option ->
      val active = option.id == selectedId
      val isFirst = index == 0
      val isLast = index == options.lastIndex
      val interactionSource = remember(option.id) { MutableInteractionSource() }
      val pressed by interactionSource.collectIsPressedAsState()

      val maxR = if (size == ExpressiveGroupSize.Sm) 16.dp else 18.dp
      val outerRest = if (size == ExpressiveGroupSize.Sm) 14.dp else 16.dp
      val innerRest = 6.dp
      val innerPress = 11.dp

      val restLeft = if (active) maxR else if (isFirst) outerRest else innerRest
      val restRight = if (active) maxR else if (isLast) outerRest else innerRest
      val targetLeft = if (pressed && !active) (if (isFirst) outerRest else innerPress) else restLeft
      val targetRight = if (pressed && !active) (if (isLast) outerRest else innerPress) else restRight
      val targetWeight = if (active) (if (pressed) 1.2f else 1.14f) else (if (pressed) 1.08f else 1f)

      val animLeft by animateDpAsState(targetLeft, XmusicMotion.shapeMorph(), label = "grpLeft")
      val animRight by animateDpAsState(targetRight, XmusicMotion.shapeMorph(), label = "grpRight")
      val animWeight by animateFloatAsState(targetWeight, XmusicMotion.shapeMorph(), label = "grpWeight")
      val animScale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
        label = "grpScale",
      )

      val activeBg = if (tone == ExpressiveGroupTone.Primary) scheme.primaryContainer else scheme.secondaryContainer
      val activeFg = if (tone == ExpressiveGroupTone.Primary) scheme.onPrimaryContainer else scheme.onSecondaryContainer
      val bgColor = when {
        active -> activeBg
        pressed -> scheme.onSurface.copy(alpha = 0.06f)
        else -> Color.Transparent
      }
      val fgColor = if (active) activeFg else scheme.onSurfaceVariant

      val shape = RoundedCornerShape(
        topStart = animLeft,
        bottomStart = animLeft,
        topEnd = animRight,
        bottomEnd = animRight,
      )

      Box(
        modifier = Modifier
          .weight(animWeight)
          .then(if (option.testTag != null) Modifier.testTag(option.testTag) else Modifier)
          .graphicsLayer {
            scaleX = animScale
            scaleY = animScale
          }
          .clip(shape)
          .background(bgColor)
          .clickable(
            interactionSource = interactionSource,
            indication = null,
            role = Role.RadioButton,
          ) {
            if (!active) {
              haptics.perform(HapticType.TICK)
              onSelect(option.id)
            }
          }
          .defaultMinSize(minHeight = if (size == ExpressiveGroupSize.Sm) 34.dp else 38.dp)
          .padding(
            vertical = if (size == ExpressiveGroupSize.Sm) 7.dp else 9.dp,
            horizontal = if (size == ExpressiveGroupSize.Sm) 8.dp else 10.dp,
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
