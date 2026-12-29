package com.startips.xmusic.ui.screen.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.ui.components.list.TrackListItem
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonGroup
import com.startips.xmusic.ui.components.m3e.ExpressiveGroupOption
import com.startips.xmusic.ui.components.m3e.ExpressiveGroupSize
import com.startips.xmusic.ui.components.m3e.ExpressiveSwitch
import com.startips.xmusic.ui.components.m3e.SegmentedCardGroup
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import com.startips.xmusic.ui.components.player.AlternativeSourcesPanel
import com.startips.xmusic.ui.components.player.TrackActionRow
import com.startips.xmusic.ui.components.player.rememberAlternativeSourcesState

/** EQ, sleep timer, visualizer, lyric options, poster and direct actions for the playing track. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun PlaySettingsSheet(
  track: MusicTrack?,
  isDownloaded: Boolean,
  visualizerMode: String,
  showTranslation: Boolean,
  showRoma: Boolean,
  onDismiss: () -> Unit,
  onOpenEqualizer: () -> Unit,
  onOpenSleepTimer: () -> Unit,
  onSelectVisualizerMode: (String) -> Unit,
  onToggleShowTranslation: (Boolean) -> Unit,
  onToggleShowRoma: (Boolean) -> Unit,
  onOpenLyricPoster: () -> Unit,
  onDownloadTrack: (MusicTrack) -> Unit,
  onSwitchTrackSource: (original: MusicTrack, target: MusicTrack) -> Unit,
  onEditTrackTags: (MusicTrack) -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val alternatives = rememberAlternativeSourcesState(track)
  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .semantics { testTagsAsResourceId = true }
        .testTag("play_detail_settings_sheet")
        .verticalScroll(rememberScrollState())
        .padding(horizontal = XmusicSpacing.md)
        .padding(bottom = XmusicSpacing.xl),
      verticalArrangement = Arrangement.spacedBy(XmusicSpacing.sm),
    ) {
      Text(
        text = stringResource(R.string.play_detail_setting_title),
        color = scheme.onSurface,
        fontSize = 18.5.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(bottom = 4.dp),
      )

      SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
        SegmentedCardItem(index = 0, count = 3, modifier = Modifier.fillMaxWidth()) {
          TrackActionRow(
            icon = Icons.Rounded.Tune,
            title = stringResource(R.string.eq_title),
            onClick = {
              sheetScope.dismissThen { onOpenEqualizer() }
            },
            modifier = Modifier.testTag("play_detail_eq_btn"),
          )
        }
        SegmentedCardItem(index = 1, count = 3, modifier = Modifier.fillMaxWidth()) {
          val remSec by AppGraph.playbackManager.sleepTimerRemainingSec.collectAsStateWithLifecycle()
          TrackActionRow(
            icon = Icons.Rounded.Timer,
            title = stringResource(R.string.play_detail_setting_timeout_exit),
            badge = remSec?.let { formatPlayTime(it.toDouble()) },
            onClick = {
              sheetScope.dismissThen { onOpenSleepTimer() }
            },
            modifier = Modifier.testTag("play_detail_sleep_btn"),
          )
        }
        SegmentedCardItem(index = 2, count = 3, modifier = Modifier.fillMaxWidth()) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(XmusicSpacing.md),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.Equalizer,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
              )
              Text(
                text = stringResource(R.string.play_detail_setting_visualizer),
                color = scheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
              )
            }
            Spacer(Modifier.height(XmusicSpacing.xs))
            ExpressiveButtonGroup(
              options = listOf(
                ExpressiveGroupOption("off", stringResource(R.string.play_detail_setting_visualizer_off), "play_detail_vis_off"),
                ExpressiveGroupOption("ambient", stringResource(R.string.play_detail_setting_visualizer_ambient), "play_detail_vis_ambient"),
                ExpressiveGroupOption("bars", stringResource(R.string.play_detail_setting_visualizer_bars), "play_detail_vis_bars"),
                ExpressiveGroupOption("ribbon", stringResource(R.string.play_detail_setting_visualizer_ribbon), "play_detail_vis_ribbon"),
              ),
              selectedId = visualizerMode,
              onSelect = onSelectVisualizerMode,
              size = ExpressiveGroupSize.Sm,
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }
      }

      val showDownloadRow = track != null && !track.isLocal
      val showSwitchSourceRow = track != null && !track.isLocal
      val showEditTagsRow = track != null && (track.isLocal || isDownloaded)
      val group2Count = 3 +
        (if (showDownloadRow) 1 else 0) +
        (if (showSwitchSourceRow) 1 else 0) +
        (if (showEditTagsRow) 1 else 0)

      SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
        var rowIdx = 0
        SegmentedCardItem(index = rowIdx++, count = group2Count, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_play_show_translation),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
              modifier = Modifier.weight(1f),
            )
            ExpressiveSwitch(
              checked = showTranslation,
              onCheckedChange = onToggleShowTranslation,
            )
          }
        }
        SegmentedCardItem(index = rowIdx++, count = group2Count, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_play_show_roma),
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
              modifier = Modifier.weight(1f),
            )
            ExpressiveSwitch(
              checked = showRoma,
              onCheckedChange = onToggleShowRoma,
            )
          }
        }
        SegmentedCardItem(index = rowIdx++, count = group2Count, modifier = Modifier.fillMaxWidth()) {
          TrackActionRow(
            icon = Icons.Rounded.Share,
            title = stringResource(R.string.play_detail_poster),
            onClick = {
              sheetScope.dismissThen { onOpenLyricPoster() }
            },
            modifier = Modifier.testTag("play_detail_settings_poster_btn"),
          )
        }
        if (showDownloadRow) {
          SegmentedCardItem(index = rowIdx++, count = group2Count, modifier = Modifier.fillMaxWidth()) {
            TrackActionRow(
              icon = if (isDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
              title = stringResource(if (isDownloaded) R.string.library_downloaded_badge else R.string.library_download_track),
              tintPrimary = isDownloaded,
              trailingIcon = if (isDownloaded) null else Icons.Rounded.ChevronRight,
              onClick = {
                onDownloadTrack(track)
                sheetScope.dismiss()
              },
              modifier = Modifier.testTag("play_detail_download_btn"),
            )
          }
        }
        if (showSwitchSourceRow) {
          SegmentedCardItem(index = rowIdx++, count = group2Count, modifier = Modifier.fillMaxWidth()) {
            TrackActionRow(
              icon = Icons.Rounded.SwapHoriz,
              title = stringResource(R.string.toggle_source),
              trailingIcon = if (alternatives.expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
              onClick = alternatives::toggle,
              modifier = Modifier.testTag("play_detail_switch_source_btn"),
            )
          }
        }
        if (showEditTagsRow) {
          SegmentedCardItem(index = rowIdx++, count = group2Count, modifier = Modifier.fillMaxWidth()) {
            TrackActionRow(
              icon = Icons.Rounded.Edit,
              title = stringResource(R.string.library_edit_tags),
              onClick = {
                sheetScope.dismissThen { onEditTrackTags(track) }
              },
              modifier = Modifier.testTag("play_detail_edit_tags_btn"),
            )
          }
        }
      }

      AlternativeSourcesPanel(
        state = alternatives,
        onSelect = { alt ->
          if (track != null) onSwitchTrackSource(track, alt)
          sheetScope.dismiss()
        },
        modifier = Modifier.testTag("play_detail_source_panel"),
      )
    }
  }
}

/** Play-later and main queue, or the mystery hint while private radio is active. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun PlayQueueSheet(
  state: PlaybackUiState,
  favoriteIds: Set<String>,
  onDismiss: () -> Unit,
  onToggleTrackFavorite: (MusicTrack) -> Unit,
  onPlayQueueIndex: (Int) -> Unit,
  onPlayLaterIndex: (Int) -> Unit,
  onRemovePlayLater: (String) -> Unit,
  onClearPlayLater: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val scope = rememberCoroutineScope()
  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
    val queueListState = rememberLazyListState()
    val hasActivePlayLater = state.isPlayingPlayLater && state.currentTrack != null
    val hasPlayLater = state.playLaterQueue.isNotEmpty()
    val mainQueueStartOffset = (if (hasActivePlayLater) 1 else 0) +
      (if (hasPlayLater) 1 + state.playLaterQueue.size + 1 else 0)
    val totalCount = state.playLaterQueue.size + state.queue.size

    LaunchedEffect(Unit) {
      if (!state.isPrivateRadioActive && !hasPlayLater && !hasActivePlayLater && state.currentIndex in state.queue.indices) {
        queueListState.scrollToItem((state.currentIndex - 1).coerceAtLeast(0))
      }
    }

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .semantics { testTagsAsResourceId = true }
        .testTag("play_detail_queue_sheet")
        .padding(horizontal = XmusicSpacing.md),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = XmusicSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = if (state.isPrivateRadioActive) {
            stringResource(R.string.radio_title)
          } else {
            "${stringResource(R.string.queue_title)} ($totalCount)"
          },
          color = scheme.onSurface,
          fontSize = 18.5.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        if (!state.isPrivateRadioActive && state.currentIndex in state.queue.indices) {
          Text(
            text = stringResource(R.string.queue_locate_current),
            color = scheme.primary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
              .clip(RoundedCornerShape(XmusicRadius.full))
              .background(scheme.primaryContainer.copy(alpha = 0.55f))
              .clickable {
                val target = (mainQueueStartOffset + state.currentIndex - 1).coerceAtLeast(0)
                scope.launch { queueListState.animateScrollToItem(target) }
              }
              .testTag("queue_locate_current_btn")
              .padding(horizontal = 10.dp, vertical = 5.dp),
          )
        }
      }
      LazyColumn(
        state = queueListState,
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 180.dp, max = 420.dp),
        contentPadding = PaddingValues(bottom = XmusicSpacing.lg),
      ) {
        if (hasActivePlayLater) {
          val activeLaterTrack = state.currentTrack!!
          item(key = "active_play_later_${activeLaterTrack.id}") {
            TrackListItem(
              track = activeLaterTrack,
              index = 0,
              isPlayingTrack = true,
              isFavorite = activeLaterTrack.id in favoriteIds,
              onClick = { sheetScope.dismiss() },
              onToggleFavorite = { onToggleTrackFavorite(activeLaterTrack) },
              showCover = true,
            )
          }
        }
        if (hasPlayLater) {
          item(key = "play_later_header") {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 4.dp, start = 4.dp, end = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = stringResource(R.string.queue_play_later_section)
                  .replace("{num}", state.playLaterQueue.size.toString()),
                color = scheme.primary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = stringResource(R.string.queue_clear_later),
                color = scheme.onSurfaceVariant,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                  .clip(RoundedCornerShape(XmusicRadius.sm))
                  .clickable { onClearPlayLater() }
                  .testTag("queue_clear_later_btn")
                  .padding(horizontal = 8.dp, vertical = 3.dp),
              )
            }
          }
          itemsIndexed(
            items = state.playLaterQueue,
            key = { idx, t -> "later_${t.id}_$idx" },
          ) { idx, laterTrack ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(XmusicRadius.sm))
                .clickable {
                  onPlayLaterIndex(idx)
                  sheetScope.dismiss()
                }
                .testTag("queue_later_item_$idx")
                .padding(horizontal = 6.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Box(
                modifier = Modifier
                  .size(42.dp)
                  .clip(RoundedCornerShape(10.dp))
                  .background(scheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Rounded.MusicNote,
                  contentDescription = null,
                  tint = scheme.onSurfaceVariant.copy(alpha = 0.55f),
                  modifier = Modifier.size(18.dp),
                )
                if (!laterTrack.img.isNullOrBlank()) {
                  AsyncImage(
                    model = laterTrack.img,
                    contentDescription = laterTrack.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                  )
                }
              }
              Spacer(Modifier.width(10.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = laterTrack.name,
                  color = scheme.onSurface,
                  fontSize = 14.5.sp,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                val sub = buildString {
                  append(laterTrack.singer)
                  if (laterTrack.albumName.isNotBlank()) {
                    append(" · ")
                    append(laterTrack.albumName)
                  }
                }
                Text(
                  text = sub,
                  color = scheme.onSurfaceVariant,
                  fontSize = 12.sp,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              IconButton(
                onClick = { onRemovePlayLater(laterTrack.id) },
                modifier = Modifier
                  .size(34.dp)
                  .testTag("queue_later_remove_$idx"),
              ) {
                Icon(
                  imageVector = Icons.Rounded.Close,
                  contentDescription = null,
                  tint = scheme.onSurfaceVariant.copy(alpha = 0.7f),
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
          if (!state.isPrivateRadioActive) {
            item(key = "main_queue_header") {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(top = 6.dp, bottom = 4.dp),
              ) {
                HorizontalDivider(
                  color = scheme.outlineVariant.copy(alpha = 0.45f),
                  modifier = Modifier.padding(bottom = 8.dp),
                )
                Text(
                  text = "${stringResource(R.string.queue_empty_list)} (${state.queue.size})",
                  color = scheme.onSurfaceVariant,
                  fontSize = 12.5.sp,
                  fontWeight = FontWeight.SemiBold,
                  modifier = Modifier.padding(horizontal = 4.dp),
                )
              }
            }
          }
        }
        if (state.isPrivateRadioActive) {
          item(key = "radio_mystery_empty") {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 36.dp, horizontal = 16.dp)
                .testTag("radio_queue_mystery_empty"),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Box(
                modifier = Modifier
                  .size(48.dp)
                  .clip(CircleShape)
                  .background(scheme.primaryContainer.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Rounded.Radio,
                  contentDescription = null,
                  tint = scheme.onPrimaryContainer,
                  modifier = Modifier.size(22.dp),
                )
              }
              Text(
                text = stringResource(R.string.radio_queue_mystery_hint),
                color = scheme.onSurfaceVariant,
                fontSize = 13.5.sp,
                fontWeight = XmusicSecondaryWeight,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp,
              )
            }
          }
        } else {
          itemsIndexed(
            items = state.queue,
            key = { idx, t -> "q_${t.id}_$idx" },
          ) { idx, qTrack ->
            TrackListItem(
              track = qTrack,
              index = idx,
              isPlayingTrack = !state.isPlayingPlayLater && idx == state.currentIndex,
              isFavorite = qTrack.id in favoriteIds,
              onClick = {
                onPlayQueueIndex(idx)
                sheetScope.dismiss()
              },
              onToggleFavorite = { onToggleTrackFavorite(qTrack) },
              showCover = true,
            )
          }
        }
      }
    }
  }
}
