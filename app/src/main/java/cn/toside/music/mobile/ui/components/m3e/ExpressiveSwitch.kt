package cn.toside.music.mobile.ui.components.m3e

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import cn.toside.music.mobile.ui.theme.LocalXmusicHaptics
import cn.toside.music.mobile.ui.theme.XmusicMotion
import cn.toside.music.mobile.utils.HapticType

@Composable
fun ExpressiveSwitch(
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  val haptics = LocalXmusicHaptics.current
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val scheme = MaterialTheme.colorScheme

  val targetW = if (pressed) (if (checked) 23.dp else 21.dp) else (if (checked) 20.dp else 14.dp)
  val targetH = if (pressed) (if (checked) 20.dp else 17.dp) else (if (checked) 20.dp else 14.dp)
  val targetX = if (pressed) (if (checked) 19.dp else 4.dp) else (if (checked) 22.dp else 5.dp)

  val thumbW by animateDpAsState(targetW, XmusicMotion.shapeMorph(), label = "swThumbW")
  val thumbH by animateDpAsState(targetH, XmusicMotion.shapeMorph(), label = "swThumbH")
  val thumbX by animateDpAsState(targetX, XmusicMotion.shapeMorph(), label = "swThumbX")

  val trackBg = if (checked) scheme.primary else scheme.surfaceContainerHighest
  val trackBorder = if (checked) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.45f)
  val thumbBg = if (checked) scheme.onPrimary else scheme.onSurfaceVariant.copy(alpha = 0.85f)

  Box(
    modifier = modifier
      .size(width = 48.dp, height = 44.dp)
      .alpha(if (enabled) 1f else 0.45f)
      .clickable(
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
        role = Role.Switch,
      ) {
        haptics.perform(HapticType.TICK)
        onCheckedChange(!checked)
      },
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier = Modifier
        .size(width = 48.dp, height = 28.dp)
        .clip(CircleShape)
        .background(trackBg)
        .border(1.5.dp, trackBorder, CircleShape),
      contentAlignment = Alignment.CenterStart,
    ) {
      Box(
        modifier = Modifier
          .offset(x = thumbX)
          .size(width = thumbW, height = thumbH)
          .clip(RoundedCornerShape(14.dp))
          .background(thumbBg),
        contentAlignment = Alignment.Center,
      ) {
        if (checked) {
          Canvas(modifier = Modifier.size(10.dp)) {
            drawLine(
              color = scheme.primary,
              start = Offset(size.width * 0.15f, size.height * 0.52f),
              end = Offset(size.width * 0.42f, size.height * 0.78f),
              strokeWidth = 1.8.dp.toPx(),
              cap = StrokeCap.Round,
            )
            drawLine(
              color = scheme.primary,
              start = Offset(size.width * 0.42f, size.height * 0.78f),
              end = Offset(size.width * 0.86f, size.height * 0.24f),
              strokeWidth = 1.8.dp.toPx(),
              cap = StrokeCap.Round,
            )
          }
        }
      }
    }
  }
}
