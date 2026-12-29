package com.startips.xmusic.ui.components.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.ui.components.list.QualityTagBadge
import com.startips.xmusic.ui.components.list.SourceTagBadge
import com.startips.xmusic.ui.components.m3e.XmusicGlass
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.components.m3e.rememberBouncyClickState
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Bouncy action row shared by the track menu and the player's settings sheet. */
@Composable
fun TrackActionRow(
  icon: ImageVector,
  title: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  badge: String? = null,
  tintPrimary: Boolean = false,
  trailingIcon: ImageVector? = Icons.Rounded.ChevronRight,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val bouncy = rememberBouncyClickState(dipScale = 0.96f, dipMs = 55, dampingRatio = 0.40f, stiffness = 450f)
  val latestOnClick by rememberUpdatedState(onClick)
  val pressScale by animateFloatAsState(
    targetValue = if (pressed) 0.98f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "trackActionRowScale",
  )
  Row(
    modifier = modifier
      .fillMaxWidth()
      .graphicsLayer {
        val s = pressScale * bouncy.scale
        scaleX = s
        scaleY = s
      }
      .clickable(
        interactionSource = interactionSource,
        indication = null,
      ) {
        if (bouncy.isPending) return@clickable
        haptics.perform(HapticType.TICK)
        bouncy.trigger(XmusicMotion.SHEET_OPEN_DELAY_MS) { latestOnClick() }
      }
      .padding(horizontal = XmusicSpacing.md, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = if (tintPrimary) scheme.primary else scheme.onSurfaceVariant,
      modifier = Modifier.size(20.dp),
    )
    Text(
      text = title,
      color = if (tintPrimary) scheme.primary else scheme.onSurface,
      fontSize = 15.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (!badge.isNullOrBlank()) {
      Text(
        text = badge,
        color = scheme.primary,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
      )
    }
    if (trailingIcon != null) {
      Icon(
        imageVector = trailingIcon,
        contentDescription = null,
        tint = scheme.onSurfaceVariant.copy(alpha = 0.6f),
        modifier = Modifier.size(20.dp),
      )
    }
  }
}

/** Lazily looked-up versions of one track on the other music sources. */
@Stable
class AlternativeSourcesState internal constructor(
  private val track: MusicTrack?,
  private val scope: CoroutineScope,
) {
  var expanded by mutableStateOf(false)
    private set
  internal var loading by mutableStateOf(false)
  internal var sources by mutableStateOf<List<MusicTrack>?>(null)

  fun toggle() {
    val target = track ?: return
    expanded = !expanded
    if (!expanded || sources != null || loading) return
    loading = true
    scope.launch {
      try {
        sources = AppGraph.musicSdkRegistry.findOtherSources(target)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        sources = emptyList()
      } finally {
        loading = false
      }
    }
  }
}

@Composable
fun rememberAlternativeSourcesState(track: MusicTrack?): AlternativeSourcesState {
  val scope = rememberCoroutineScope()
  return remember(track?.id, scope) { AlternativeSourcesState(track, scope) }
}

@Composable
fun AlternativeSourcesPanel(
  state: AlternativeSourcesState,
  onSelect: (MusicTrack) -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  AnimatedVisibility(visible = state.expanded) {
    Column(
      modifier = modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(XmusicRadius.md))
        .background(XmusicGlass.sheetCard())
        .padding(XmusicSpacing.sm),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      val sources = state.sources
      when {
        state.loading -> Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          XmusicLoadingIndicator(size = 20.dp, contained = false)
          Text(
            text = stringResource(R.string.toggle_source_try),
            color = scheme.onSurfaceVariant,
            fontSize = 12.5.sp,
          )
        }

        sources.isNullOrEmpty() -> Text(
          text = stringResource(R.string.toggle_source_failed),
          color = scheme.onSurfaceVariant,
          fontSize = 12.5.sp,
          lineHeight = 18.sp,
        )

        else -> sources.forEach { alt ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(XmusicRadius.sm))
              .background(XmusicGlass.cardContainerHigh())
              .clickable { onSelect(alt) }
              .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            SourceTagBadge(alt.source)
            Text(
              text = "${alt.name} · ${alt.singer}",
              color = scheme.onSurface,
              fontSize = 13.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            alt.bestQualityBadge()?.let { QualityTagBadge(it) }
            if (alt.interval.isNotBlank()) {
              Text(
                text = alt.interval,
                color = scheme.onSurfaceVariant,
                fontSize = 11.sp,
                maxLines = 1,
              )
            }
          }
        }
      }
    }
  }
}
