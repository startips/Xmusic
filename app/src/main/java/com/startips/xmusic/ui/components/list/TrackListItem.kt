package com.startips.xmusic.ui.components.list

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.QualityBadge
import com.startips.xmusic.ui.components.m3e.AnimatedFavoriteIcon
import com.startips.xmusic.ui.components.m3e.ExpressiveIconButton
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.rememberBouncyClickState
import com.startips.xmusic.ui.components.m3e.xmusicMarquee
import com.startips.xmusic.ui.theme.LocalCarMode
import com.startips.xmusic.ui.theme.LocalShowAlbumName
import com.startips.xmusic.ui.theme.LocalXmusicExtraColors
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.core.util.PowerSaveMonitor
import coil3.compose.AsyncImage

@Composable
fun QualityTagBadge(badge: QualityBadge) {
  val extra = LocalXmusicExtraColors.current
  val textColor = when (badge.tier) {
    QualityBadge.Tier.SECONDARY -> extra.badgeSecondary
    QualityBadge.Tier.TERTIARY -> extra.badgeTertiary
  }
  val bgAlpha = if (extra.isDark) 0.20f else 0.14f
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(6.dp))
      .background(textColor.copy(alpha = bgAlpha))
      .padding(horizontal = 5.dp, vertical = 1.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = badge.text,
      color = textColor,
      fontSize = 10.5.sp,
      fontWeight = FontWeight.SemiBold,
      letterSpacing = 0.sp,
      maxLines = 1,
    )
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackListItem(
  track: MusicTrack,
  index: Int,
  isPlayingTrack: Boolean,
  isFavorite: Boolean,
  onClick: () -> Unit,
  onToggleFavorite: () -> Unit,
  modifier: Modifier = Modifier,
  showCover: Boolean = true,
  showSourceBadge: Boolean = false,
  showAlbumName: Boolean = LocalShowAlbumName.current,
  onMoreClick: (() -> Unit)? = null,
  selectionMode: Boolean = false,
  isSelected: Boolean = false,
  isDownloaded: Boolean = false,
  enableMarquee: Boolean? = null,
  onLongClick: (() -> Unit)? = null,
  isDragged: Boolean = false,
  isAnyDragged: Boolean = false,
  dragTranslationY: Float = 0f,
) {
  val effectiveMarquee = enableMarquee ?: isPlayingTrack
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val carMode = LocalCarMode.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val interactionSource = remember(track.id) { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val latestOnClick by rememberUpdatedState(onClick)
  val rowBouncy = rememberBouncyClickState(
    dipScale = 0.962f,
    dipMs = 58,
    dampingRatio = 0.40f,
    stiffness = 450f,
  )
  val rowScale by animateFloatAsState(
    targetValue = when {
      isDragged -> 1.02f
      isAnyDragged -> 0.988f
      pressed && !reducedMotion -> 0.98f
      else -> 1f
    },
    animationSpec = if (pressed && !isDragged) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "trackRowScale",
  )
  val rowAlpha by animateFloatAsState(
    targetValue = if (isAnyDragged && !isDragged) 0.84f else 1f,
    label = "trackRowAlpha",
  )
  val dragElevation by animateDpAsState(if (isDragged) 10.dp else 0.dp, label = "trackRowDragElev")
  // One-way playing highlight: fade the newly playing track in smoothly on same RGB,
  // while snapping the previously playing track to 0 instantly so it never dark-flashes.
  val playingBgAlpha = remember(track.id) { Animatable(if (isPlayingTrack) 0.72f else 0f) }
  LaunchedEffect(isPlayingTrack, reducedMotion) {
    if (isPlayingTrack) {
      if (reducedMotion) {
        playingBgAlpha.snapTo(0.72f)
      } else {
        playingBgAlpha.animateTo(0.72f, tween(durationMillis = 160, easing = FastOutSlowInEasing))
      }
    } else {
      playingBgAlpha.snapTo(0f)
    }
  }
  val stateBgColor = when {
    isDragged -> scheme.surfaceContainerHighest
    selectionMode && isSelected -> scheme.secondaryContainer.copy(alpha = 0.65f)
    playingBgAlpha.value > 0.001f -> scheme.primaryContainer.copy(alpha = playingBgAlpha.value)
    else -> Color.Transparent
  }
  val pressOverlayAlpha by animateFloatAsState(
    targetValue = if (pressed && !isDragged && !isPlayingTrack && !(selectionMode && isSelected)) 0.05f else 0f,
    animationSpec = tween(durationMillis = 90),
    label = "trackRowPressAlpha",
  )
  val titleColor = if (isPlayingTrack) scheme.onPrimaryContainer else scheme.onSurface
  val subColor = if (isPlayingTrack) scheme.onPrimaryContainer.copy(alpha = 0.78f) else scheme.onSurfaceVariant
  val isTop3 = index < 3
  val rowShape = RoundedCornerShape(XmusicRadius.sm)
  val triggerRowClick = {
    haptics.perform(HapticType.LIGHT)
    rowBouncy.trigger(0L) { latestOnClick() }
  }

  Row(
    modifier = modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = if (carMode) 68.dp else 58.dp)
      .testTag("track_item_$index")
      .graphicsLayer {
        val totalScale = rowScale * rowBouncy.scale
        translationY = if (isDragged) dragTranslationY else 0f
        scaleX = totalScale
        scaleY = totalScale
        alpha = rowAlpha
        shape = rowShape
        clip = false
        shadowElevation = dragElevation.toPx()
        ambientShadowColor = scheme.primary.copy(alpha = 0.25f)
        spotShadowColor = scheme.scrim.copy(alpha = 0.32f)
      }
      .clip(rowShape)
      .background(stateBgColor)
      .then(if (pressOverlayAlpha > 0.001f) Modifier.background(scheme.onSurface.copy(alpha = pressOverlayAlpha)) else Modifier)
      .then(
        if (onLongClick != null) {
          Modifier.combinedClickable(
            enabled = !isAnyDragged,
            interactionSource = interactionSource,
            indication = null,
            onClick = triggerRowClick,
            onLongClick = onLongClick,
          )
        } else {
          Modifier.clickable(
            enabled = !isAnyDragged,
            interactionSource = interactionSource,
            indication = null,
            onClick = triggerRowClick,
          )
        },
      )
      .padding(horizontal = if (carMode) 10.dp else 6.dp, vertical = if (carMode) 8.dp else 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (selectionMode) {
      Checkbox(
        checked = isSelected,
        onCheckedChange = { onClick() },
        modifier = Modifier
          .size(34.dp)
          .testTag("track_select_$index"),
      )
      Spacer(Modifier.width(4.dp))
    }
    if (showCover) {
      var coverLoaded by remember(track.img) { mutableStateOf(false) }
      Box(
        modifier = Modifier
          .size(if (carMode) 50.dp else 44.dp)
          .clip(RoundedCornerShape(if (carMode) 12.dp else 10.dp))
          .background(scheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
      ) {
        if (!coverLoaded) {
          Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = scheme.onSurfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.size(if (carMode) 22.dp else 20.dp),
          )
        }
        if (!track.img.isNullOrBlank()) {
          AsyncImage(
            model = track.img,
            contentDescription = track.name,
            contentScale = ContentScale.Crop,
            onSuccess = { coverLoaded = true },
            onError = { coverLoaded = false },
            modifier = Modifier.matchParentSize(),
          )
        }
      }
      Spacer(Modifier.width(if (carMode) 12.dp else 10.dp))
    } else {
      Text(
        text = "${index + 1}",
        color = if (isTop3 || isPlayingTrack) scheme.primary else scheme.onSurfaceVariant,
        fontSize = 13.5.sp,
        fontWeight = if (isTop3 || isPlayingTrack) FontWeight.SemiBold else FontWeight.Medium,
        textAlign = TextAlign.Center,
        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
        maxLines = 1,
        modifier = Modifier.width(30.dp),
      )
      Spacer(Modifier.width(4.dp))
    }

    Column(
      modifier = Modifier
        .weight(1f)
        .padding(end = 4.dp),
      verticalArrangement = Arrangement.Center,
    ) {
      Text(
        text = track.name,
        color = titleColor,
        fontSize = if (carMode) 17.sp else 16.sp,
        fontWeight = if (isPlayingTrack) FontWeight.SemiBold else FontWeight.Medium,
        letterSpacing = 0.sp,
        maxLines = 1,
        softWrap = !effectiveMarquee,
        overflow = if (effectiveMarquee) TextOverflow.Clip else TextOverflow.Ellipsis,
        modifier = Modifier.xmusicMarquee(enabled = effectiveMarquee),
      )
      Spacer(Modifier.height(2.dp))
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        if (showSourceBadge && track.source.isNotBlank()) {
          SourceTagBadge(track.source)
        }
        val qualityBadge = remember(track) { track.bestQualityBadge() }
        qualityBadge?.let { badge ->
          QualityTagBadge(badge)
        }
        val subtitle = remember(track.singer, track.albumName, showAlbumName) {
          buildString {
            append(track.singer)
            if (showAlbumName && track.albumName.isNotBlank()) {
              append(" · ")
              append(track.albumName)
            }
          }
        }
        Text(
          text = subtitle,
          color = subColor,
          fontSize = if (carMode) 14.sp else 13.sp,
          fontWeight = XmusicSecondaryWeight,
          letterSpacing = 0.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
      }
    }

    if (isDownloaded) {
      Icon(
        imageVector = Icons.Rounded.DownloadDone,
        contentDescription = null,
        tint = scheme.primary,
        modifier = Modifier
          .padding(start = 6.dp)
          .size(15.dp),
      )
    }

    if (track.interval.isNotBlank()) {
      Text(
        text = track.interval,
        color = subColor,
        fontSize = 12.5.sp,
        fontWeight = XmusicSecondaryWeight,
        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
        maxLines = 1,
        modifier = Modifier.padding(start = 6.dp),
      )
    }

    if (!selectionMode) {
      val favColor = if (isFavorite) scheme.primary else subColor.copy(alpha = 0.72f)
      val rowBtnSize = if (carMode) 42.dp else 34.dp
      val rowIconSize = if (carMode) 21.dp else 18.dp
      ExpressiveIconButton(
        onClick = {
          haptics.perform(HapticType.HEART)
          onToggleFavorite()
        },
        active = isFavorite,
        size = rowBtnSize,
        backgroundColor = if (isFavorite) scheme.primaryContainer.copy(alpha = 0.45f) else androidx.compose.ui.graphics.Color.Transparent,
        contentColor = favColor,
        modifier = Modifier
          .testTag("track_fav_$index")
          .semantics { selected = isFavorite },
      ) {
        AnimatedFavoriteIcon(
          isFavorite = isFavorite,
          tint = favColor,
          iconSize = rowIconSize,
          burstColor = scheme.primary,
        )
      }
      if (onMoreClick != null) {
        ExpressiveIconButton(
          onClick = onMoreClick,
          size = rowBtnSize,
          minTouchSize = if (carMode) 46.dp else 38.dp,
          backgroundColor = Color.Transparent,
          contentColor = subColor.copy(alpha = 0.78f),
          icon = Icons.Rounded.MoreVert,
          iconSize = rowIconSize,
          iconMotion = ExpressiveIconMotion.Pop,
          modifier = Modifier.testTag("track_more_$index"),
        )
      }
    }
  }
}
