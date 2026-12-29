package com.startips.xmusic.ui.screen.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.ui.components.m3e.ExpressiveIconButton
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.rememberBouncyClickState
import com.startips.xmusic.ui.components.m3e.rememberIconMotionModifier
import com.startips.xmusic.ui.theme.HomeHeaderMetrics
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.core.util.HapticType
import coil3.compose.AsyncImage

@Composable
internal fun LibraryActionPill(
  icon: ImageVector,
  label: String,
  containerColor: Color,
  contentColor: Color,
  testTag: String,
  iconMotion: ExpressiveIconMotion = ExpressiveIconMotion.None,
  actionDelayMs: Long = XmusicMotion.SHEET_OPEN_DELAY_MS,
  onClick: () -> Unit,
) {
  val haptics = LocalXmusicHaptics.current
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val bouncy = rememberBouncyClickState(dipScale = 0.87f, dipMs = 60, dampingRatio = 0.36f, stiffness = 430f)
  val latestOnClick by rememberUpdatedState(onClick)
  var motionTrigger by remember { mutableStateOf(0) }
  val iconMotionMod = rememberIconMotionModifier(iconMotion, motionTrigger)
  val pressScale by animateFloatAsState(
    targetValue = if (pressed) 0.94f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "libActionPillScale",
  )
  Row(
    modifier = Modifier
      .testTag(testTag)
      .height(30.dp)
      .graphicsLayer {
        val s = pressScale * bouncy.scale
        scaleX = s
        scaleY = s
      }
      .clip(RoundedCornerShape(XmusicRadius.full))
      .background(containerColor)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
      ) {
        if (actionDelayMs > 0L && bouncy.isPending) return@clickable
        motionTrigger++
        haptics.perform(HapticType.LIGHT)
        bouncy.trigger(actionDelayMs) { latestOnClick() }
      }
      .padding(horizontal = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = label,
      tint = contentColor,
      modifier = Modifier
        .size(15.dp)
        .then(iconMotionMod),
    )
    Text(
      text = label,
      color = contentColor,
      fontSize = 12.5.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
internal fun LibraryCompactIconPill(
  icon: ImageVector,
  contentDescription: String,
  containerColor: Color,
  contentColor: Color,
  testTag: String,
  iconMotion: ExpressiveIconMotion = ExpressiveIconMotion.None,
  actionDelayMs: Long = XmusicMotion.SHEET_OPEN_DELAY_MS,
  onClick: () -> Unit,
) {
  ExpressiveIconButton(
    onClick = onClick,
    size = HomeHeaderMetrics.ChipHeight,
    minTouchSize = HomeHeaderMetrics.ChipHeight,
    backgroundColor = containerColor,
    contentColor = contentColor,
    icon = icon,
    iconSize = 18.dp,
    iconMotion = iconMotion,
    actionDelayMs = actionDelayMs,
    contentDescription = contentDescription,
    modifier = Modifier.testTag(testTag),
  )
}

@Composable
internal fun PlaylistCoverThumb(
  coverUrl: String?,
  size: androidx.compose.ui.unit.Dp,
) {
  val scheme = MaterialTheme.colorScheme
  var coverLoaded by remember(coverUrl) { mutableStateOf(false) }
  Box(
    modifier = Modifier
      .size(size)
      .clip(RoundedCornerShape(10.dp))
      .background(scheme.primaryContainer.copy(alpha = 0.65f)),
    contentAlignment = Alignment.Center,
  ) {
    if (!coverLoaded) {
      Icon(
        imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
        contentDescription = null,
        tint = scheme.onPrimaryContainer.copy(alpha = 0.72f),
        modifier = Modifier.size(size * 0.48f),
      )
    }
    if (!coverUrl.isNullOrBlank()) {
      AsyncImage(
        model = coverUrl,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onSuccess = { coverLoaded = true },
        onError = { coverLoaded = false },
        modifier = Modifier.matchParentSize(),
      )
    }
  }
}

@Composable
internal fun ImportFeedbackBar(
  message: String,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = XmusicSpacing.md, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = message,
      color = scheme.primary,
      fontSize = 13.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
      Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
    }
  }
}

@Composable
internal fun ManageRow(
  icon: ImageVector,
  label: String,
  testTag: String,
  isError: Boolean = false,
  badgeText: String? = null,
  onClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val rowTint by animateColorAsState(
    targetValue = scheme.onSurface.copy(alpha = if (pressed) 0.06f else 0f),
    animationSpec = tween(durationMillis = 120),
    label = "manageRowTint",
  )
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .testTag(testTag)
      .background(rowTint)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(horizontal = XmusicSpacing.md, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = if (isError) scheme.error else scheme.onSurfaceVariant,
      modifier = Modifier.size(20.dp),
    )
    Spacer(Modifier.width(12.dp))
    Text(
      text = label,
      color = if (isError) scheme.error else scheme.onSurface,
      fontSize = 15.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (!badgeText.isNullOrBlank()) {
      Spacer(Modifier.width(8.dp))
      Text(
        text = badgeText,
        color = scheme.onPrimaryContainer,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
          .clip(RoundedCornerShape(XmusicRadius.full))
          .background(scheme.primaryContainer)
          .padding(horizontal = 8.dp, vertical = 2.dp),
      )
    }
  }
}
