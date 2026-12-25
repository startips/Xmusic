package com.startips.xmusic.ui.components.m3e

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.ui.theme.HomeHeaderMetrics
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion

/**
 * Material 3 Expressive chip with spring press feedback and capsule <-> squircle shape morph
 * on selection.
 */
@Composable
fun ExpressiveChip(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  leadingIcon: ImageVector? = null,
  showCheckWhenSelected: Boolean = false,
  height: Dp = HomeHeaderMetrics.ChipHeight,
  horizontalPadding: Dp = 12.dp,
  fontSize: TextUnit = 13.5.sp,
  selectedContainerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
  selectedContentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
  unselectedContainerColor: Color = XmusicGlass.chipContainer(),
  unselectedContentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
  actionDelayMs: Long = 0L,
  lockShapeOnPress: Boolean = false,
  border: BorderStroke? = null,
) {
  val haptics = LocalXmusicHaptics.current
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val bouncy = rememberBouncyClickState(dipScale = 0.88f, dipMs = 58, dampingRatio = 0.38f, stiffness = 440f)
  val latestOnClick by rememberUpdatedState(onClick)

  val targetRadius = when {
    !lockShapeOnPress && (pressed || bouncy.isPending) && enabled -> 9.dp
    selected -> 10.dp
    else -> height / 2f
  }
  val animRadius by animateDpAsState(
    targetValue = targetRadius,
    animationSpec = XmusicMotion.shapeMorph(),
    label = "chipRadius",
  )
  val animScale by animateFloatAsState(
    targetValue = if (pressed && enabled) 0.96f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "chipScale",
  )

  val bgColor = if (selected) selectedContainerColor else unselectedContainerColor
  val fgColor = if (selected) selectedContentColor else unselectedContentColor
  val chipShape = RoundedCornerShape(animRadius.coerceAtLeast(0.dp))

  Row(
    modifier = modifier
      .height(height)
      .graphicsLayer {
        val s = animScale * bouncy.scale
        scaleX = s
        scaleY = s
      }
      .clip(chipShape)
      .background(bgColor)
      .then(if (border != null) Modifier.border(border, chipShape) else Modifier)
      .clickable(
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
        role = Role.Button,
      ) {
        if (actionDelayMs > 0L && bouncy.isPending) return@clickable
        haptics.perform(HapticType.TICK)
        bouncy.trigger(actionDelayMs) { latestOnClick() }
      }
      .padding(horizontal = horizontalPadding),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    if (leadingIcon != null) {
      Icon(
        imageVector = leadingIcon,
        contentDescription = null,
        tint = fgColor,
        modifier = Modifier.size(15.dp),
      )
    } else if (showCheckWhenSelected) {
      AnimatedVisibility(
        visible = selected,
        enter = expandHorizontally() + fadeIn(),
        exit = shrinkHorizontally() + fadeOut(),
      ) {
        Icon(
          imageVector = Icons.Rounded.Check,
          contentDescription = null,
          tint = fgColor,
          modifier = Modifier.size(14.dp),
        )
      }
    }
    Text(
      text = label,
      color = fgColor,
      fontSize = fontSize,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      letterSpacing = 0.sp,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
