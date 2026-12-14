package com.startips.xmusic.ui.components.m3e

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion

@Composable
fun ExpressiveSwitch(
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  val haptics = LocalXmusicHaptics.current
  val context = LocalContext.current
  val reducedMotion = PowerSaveMonitor.isPowerSaveMode(context)
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val scheme = MaterialTheme.colorScheme

  var prevChecked by remember { mutableStateOf(checked) }
  val stretchDp = remember { Animatable(0f) }
  val checkPop = remember { Animatable(if (checked) 1f else 0f) }

  LaunchedEffect(checked, reducedMotion) {
    val changed = prevChecked != checked
    prevChecked = checked
    if (reducedMotion) {
      stretchDp.snapTo(0f)
      checkPop.snapTo(if (checked) 1f else 0f)
      return@LaunchedEffect
    }
    if (changed) {
      stretchDp.animateTo(4.5f, tween(durationMillis = 75, easing = FastOutSlowInEasing))
      stretchDp.animateTo(0f, XmusicMotion.expressiveBounce())
    }
  }
  LaunchedEffect(checked, reducedMotion) {
    if (reducedMotion) {
      checkPop.snapTo(if (checked) 1f else 0f)
    } else if (checked) {
      checkPop.snapTo(0.45f)
      checkPop.animateTo(1f, XmusicMotion.expressiveBounce())
    } else {
      checkPop.animateTo(0f, tween(90))
    }
  }

  val targetW = if (pressed) (if (checked) 23.dp else 21.dp) else (if (checked) 20.dp else 14.dp)
  val targetH = if (pressed) (if (checked) 20.dp else 17.dp) else (if (checked) 20.dp else 14.dp)
  val targetX = if (pressed) (if (checked) 19.dp else 4.dp) else (if (checked) 22.dp else 5.dp)

  val thumbW by animateDpAsState(targetW, XmusicMotion.shapeMorph(), label = "swThumbW")
  val thumbH by animateDpAsState(targetH, XmusicMotion.shapeMorph(), label = "swThumbH")
  val thumbX by animateDpAsState(targetX, XmusicMotion.jellySettle(), label = "swThumbX")

  val trackBg by animateColorAsState(
    targetValue = if (checked) scheme.primary else scheme.surfaceContainerHighest,
    label = "swTrackBg",
  )
  val thumbBg by animateColorAsState(
    targetValue = if (checked) scheme.onPrimary else scheme.onSurfaceVariant.copy(alpha = 0.72f),
    label = "swThumbBg",
  )

  val extraW = stretchDp.value.coerceAtLeast(0f).dp
  val renderW = (thumbW + extraW).coerceAtMost(27.dp)
  val renderX = (thumbX - extraW / 2f).coerceIn(3.dp, (48.dp - renderW - 3.dp).coerceAtLeast(3.dp))
  val trackScale by animateFloatAsState(
    targetValue = if (pressed && !reducedMotion) 0.94f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "swTrackScale",
  )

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
        .graphicsLayer {
          scaleX = trackScale
          scaleY = trackScale
        }
        .clip(CircleShape)
        .background(trackBg),
      contentAlignment = Alignment.CenterStart,
    ) {
      Box(
        modifier = Modifier
          .offset(x = renderX)
          .size(width = renderW, height = thumbH)
          .clip(RoundedCornerShape(14.dp))
          .background(thumbBg),
        contentAlignment = Alignment.Center,
      ) {
        if (checkPop.value > 0.05f) {
          Canvas(
            modifier = Modifier
              .size(10.dp)
              .graphicsLayer {
                val s = checkPop.value
                scaleX = s
                scaleY = s
                alpha = s.coerceIn(0f, 1f)
              },
          ) {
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
