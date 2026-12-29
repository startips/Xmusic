package com.startips.xmusic.ui.screen.detail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.playback.PlayMode
import com.startips.xmusic.playback.PlaybackProgressState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import com.startips.xmusic.ui.components.m3e.AnimatedPlayPauseIcon
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.rememberBouncyClickState
import com.startips.xmusic.ui.components.m3e.rememberIconMotionModifier
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.components.player.WavyProgressBar
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.core.util.PowerSaveMonitor

internal fun playModeIcon(mode: PlayMode): ImageVector = when (mode) {
  PlayMode.LIST_LOOP -> Icons.Rounded.Repeat
  PlayMode.RANDOM -> Icons.Rounded.Shuffle
  PlayMode.LIST -> Icons.AutoMirrored.Rounded.PlaylistPlay
  PlayMode.SINGLE_LOOP -> Icons.Rounded.RepeatOne
}

@Composable
internal fun WingTransportButton(
  icon: ImageVector,
  leftRadius: Dp,
  rightRadius: Dp,
  onClick: () -> Unit,
  compact: Boolean = false,
  largeCar: Boolean = false,
  iconMotion: ExpressiveIconMotion = ExpressiveIconMotion.None,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val bouncy = rememberBouncyClickState(dipScale = 0.86f, dipMs = 58, dampingRatio = 0.36f, stiffness = 440f)
  val latestOnClick by rememberUpdatedState(onClick)
  var motionTrigger by remember { mutableStateOf(0) }
  val iconMotionMod = rememberIconMotionModifier(iconMotion, motionTrigger)

  val btnHeight = when {
    largeCar -> 58.dp
    compact -> 46.dp
    else -> 56.dp
  }
  val btnWidth = when {
    largeCar -> 70.dp
    compact -> 56.dp
    else -> 64.dp
  }
  val maxRestRadius = btnHeight / 2f
  val clampedLeft = minOf(leftRadius, maxRestRadius).coerceAtLeast(0.dp)
  val clampedRight = minOf(rightRadius, maxRestRadius).coerceAtLeast(0.dp)

  val animLeft by animateDpAsState(if (pressed) 14.dp else clampedLeft, XmusicMotion.shapeMorph(), label = "wingL")
  val animRight by animateDpAsState(if (pressed) 14.dp else clampedRight, XmusicMotion.shapeMorph(), label = "wingR")
  val animScale by animateFloatAsState(
    targetValue = if (pressed) 0.91f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "wingScale",
  )

  val safeLeft = animLeft.coerceAtLeast(0.dp)
  val safeRight = animRight.coerceAtLeast(0.dp)

  Box(
    modifier = modifier
      .size(width = btnWidth, height = btnHeight)
      .graphicsLayer {
        val s = animScale * bouncy.scale
        scaleX = s
        scaleY = s
      }
      .clip(
        RoundedCornerShape(
          topStart = safeLeft,
          bottomStart = safeLeft,
          topEnd = safeRight,
          bottomEnd = safeRight,
        ),
      )
      .background(scheme.secondaryContainer.copy(alpha = 0.9f))
      .clickable(
        interactionSource = interactionSource,
        indication = null,
      ) {
        motionTrigger++
        haptics.perform(HapticType.LIGHT)
        bouncy.trigger(0L) { latestOnClick() }
      },
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = scheme.onSecondaryContainer,
      modifier = Modifier
        .size(
          when {
            largeCar -> 30.dp
            compact -> 24.dp
            else -> 28.dp
          },
        )
        .then(iconMotionMod),
    )
  }
}

@Composable
internal fun TogglePlayMorphButton(
  isPlaying: Boolean,
  onClick: () -> Unit,
  compact: Boolean = false,
  largeCar: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val bouncy = rememberBouncyClickState(dipScale = 0.84f, dipMs = 60, dampingRatio = 0.34f, stiffness = 420f)
  val latestOnClick by rememberUpdatedState(onClick)

  val targetRadius = when {
    pressed -> if (compact) 14.dp else 16.dp
    isPlaying -> if (compact) 18.dp else 22.dp
    else -> if (compact) 28.dp else 36.dp
  }
  val animRadius by animateDpAsState(targetRadius, XmusicMotion.shapeMorph(), label = "playMorphR")
  val animScale by animateFloatAsState(
    targetValue = if (pressed) 0.90f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "playMorphScale",
  )

  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val playColor = animateColorAsState(
    targetValue = scheme.primary,
    animationSpec = tween(durationMillis = if (reducedMotion) 0 else XmusicMotion.TRACK_COLOR_MS),
    label = "detailPlayColor",
  )

  Box(
    modifier = modifier
      .size(
        width = when {
          largeCar -> 92.dp
          compact -> 72.dp
          else -> 84.dp
        },
        height = when {
          largeCar -> 66.dp
          compact -> 52.dp
          else -> 66.dp
        },
      )
      .graphicsLayer {
        val s = animScale * bouncy.scale
        scaleX = s
        scaleY = s
      }
      .clip(RoundedCornerShape(animRadius.coerceAtLeast(0.dp)))
      .drawBehind { drawRect(playColor.value) }
      .clickable(
        interactionSource = interactionSource,
        indication = null,
      ) {
        haptics.perform(HapticType.LIGHT)
        bouncy.trigger(0L) { latestOnClick() }
      }
      .testTag("play_detail_toggle"),
    contentAlignment = Alignment.Center,
  ) {
    AnimatedPlayPauseIcon(
      isPlaying = isPlaying,
      tint = scheme.onPrimary,
      iconSize = when {
        largeCar -> 36.dp
        compact -> 28.dp
        else -> 34.dp
      },
    )
  }
}

@Composable
internal fun PlayDetailProgressBlock(
  trackId: String?,
  progressFlow: StateFlow<PlaybackProgressState>,
  isPlaying: Boolean,
  isLoadingUrl: Boolean,
  isSwitchingQuality: Boolean,
  visualizerMode: String,
  coverPaletteColors: List<Color>?,
  onSeekTo: (Double) -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val progress by progressFlow.collectAsStateWithLifecycle()
  val duration = progress.durationSec.coerceAtLeast(0.0)
  var scrubbingFraction by remember(trackId) { mutableStateOf<Float?>(null) }
  val displayedPositionSec = scrubbingFraction?.let { duration * it } ?: progress.positionSec
  val progressFrac = if (duration > 0.0) (progress.positionSec / duration).toFloat().coerceIn(0f, 1f) else 0f
  val bufferedFrac = if (duration > 0.0) (progress.bufferedSec / duration).toFloat().coerceIn(0f, 1f) else 0f
  val paletteInts = remember(coverPaletteColors) { coverPaletteColors?.map { it.toArgb() } }

  WavyProgressBar(
    progress = progressFrac,
    buffered = bufferedFrac,
    playing = isPlaying,
    onSeekFraction = { frac ->
      if (duration > 0.0) onSeekTo(duration * frac)
    },
    onScrubbingFraction = { frac ->
      scrubbingFraction = frac
    },
    visualizerMode = if (visualizerMode == "bars" || visualizerMode == "ribbon") visualizerMode else "off",
    coverPaletteColors = paletteInts,
    trackKey = trackId,
    modifier = Modifier.fillMaxWidth(),
  )

  // Fixed-height timestamp + centered status slot (zero vertical layout shift on track change)
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(20.dp)
      .padding(horizontal = 2.dp),
  ) {
    Text(
      text = formatPlayTime(displayedPositionSec),
      color = if (scrubbingFraction != null) scheme.primary else scheme.onSurfaceVariant,
      fontSize = 12.5.sp,
      fontWeight = if (scrubbingFraction != null) FontWeight.SemiBold else FontWeight.Medium,
      style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
      maxLines = 1,
      modifier = Modifier
        .align(Alignment.CenterStart)
        .testTag("play_detail_position"),
    )

    val statusHintText = when {
      isLoadingUrl -> stringResource(R.string.player__getting_url)
      isSwitchingQuality -> stringResource(R.string.quality_switching)
      else -> null
    }
    androidx.compose.animation.AnimatedVisibility(
      visible = statusHintText != null,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier.align(Alignment.Center),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
          .padding(horizontal = 52.dp)
          .testTag("play_detail_loading_hint"),
      ) {
        XmusicLoadingIndicator(size = 18.dp, contained = false)
        Text(
          text = statusHintText.orEmpty(),
          color = scheme.onSurfaceVariant,
          fontSize = 11.5.sp,
          fontWeight = XmusicSecondaryWeight,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    Text(
      text = formatPlayTime(duration),
      color = scheme.onSurfaceVariant,
      fontSize = 12.5.sp,
      fontWeight = FontWeight.Medium,
      style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
      maxLines = 1,
      modifier = Modifier
        .align(Alignment.CenterEnd)
        .testTag("play_detail_duration"),
    )
  }
}
