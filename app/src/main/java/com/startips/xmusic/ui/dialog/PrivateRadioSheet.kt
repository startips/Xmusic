package com.startips.xmusic.ui.dialog

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ThumbDownOffAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.radio.RadioGenreCatalog
import com.startips.xmusic.data.radio.RadioReasonType
import com.startips.xmusic.data.radio.RadioTrackReason
import com.startips.xmusic.data.radio.RadioVibeMode
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveChip
import com.startips.xmusic.ui.components.m3e.ExpressiveIconButton
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicGlass
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.components.m3e.XmusicSheetHeader
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing

@StringRes
fun radioVibeLabelRes(mode: RadioVibeMode): Int = when (mode) {
  RadioVibeMode.DEFAULT -> R.string.radio_vibe_default
  RadioVibeMode.DISCOVER -> R.string.radio_vibe_discover
  RadioVibeMode.FAMILIAR -> R.string.radio_vibe_familiar
  RadioVibeMode.LATE_NIGHT -> R.string.radio_vibe_late_night
}

fun radioVibeIcon(mode: RadioVibeMode): ImageVector = when (mode) {
  RadioVibeMode.DEFAULT -> Icons.Rounded.Radio
  RadioVibeMode.DISCOVER -> Icons.Rounded.Explore
  RadioVibeMode.FAMILIAR -> Icons.Rounded.Favorite
  RadioVibeMode.LATE_NIGHT -> Icons.Rounded.Bedtime
}

@StringRes
fun radioGenreLabelRes(genreId: String): Int = when (genreId) {
  "mandopop" -> R.string.radio_genre_mandopop
  "cantopop" -> R.string.radio_genre_cantopop
  "western" -> R.string.radio_genre_western
  "folk" -> R.string.radio_genre_folk
  "rock" -> R.string.radio_genre_rock
  "rap" -> R.string.radio_genre_rap
  "acg" -> R.string.radio_genre_acg
  "jkpop" -> R.string.radio_genre_jkpop
  "guofeng" -> R.string.radio_genre_guofeng
  "light" -> R.string.radio_genre_light
  else -> R.string.radio_genre_mandopop
}

@Composable
fun formatRadioReason(reason: RadioTrackReason?): String? {
  if (reason == null) return null
  return when (reason.type) {
    RadioReasonType.SIMILAR_TRACK -> if (reason.detail.isNotBlank()) {
      stringResource(R.string.radio_reason_similar, reason.detail)
    } else null
    RadioReasonType.PLAYLIST_COOCCURRENCE -> when {
      reason.detail.toIntOrNull() != null -> stringResource(R.string.radio_reason_cooccurrence_count, reason.detail)
      reason.detail.isNotBlank() -> stringResource(R.string.radio_reason_cooccurrence_playlist, reason.detail)
      else -> null
    }
    RadioReasonType.FAVORITE_ARTIST -> if (reason.detail.isNotBlank()) {
      stringResource(R.string.radio_reason_artist, reason.detail)
    } else null
    RadioReasonType.NOSTALGIC_FAVORITE -> stringResource(R.string.radio_reason_nostalgic)
    RadioReasonType.STYLE_EXPLORE -> if (reason.detail.isNotBlank()) {
      stringResource(R.string.radio_reason_explore, reason.detail)
    } else null
  }
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun PrivateRadioSheet(
  playbackState: PlaybackUiState,
  favoriteIds: Set<String>,
  onStartOrToggleRadio: () -> Unit,
  onSelectVibe: (RadioVibeMode) -> Unit,
  onRefreshMix: () -> Unit,
  onPlayQueueIndex: (Int) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onDislikeTrack: (MusicTrack) -> Unit,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val resources = LocalResources.current
  val profileSummary by AppGraph.tasteProfileRepository.summary.collectAsStateWithLifecycle()
  val lastVibe by AppGraph.tasteProfileRepository.lastVibeMode.collectAsStateWithLifecycle()

  LaunchedEffect(Unit) {
    AppGraph.tasteProfileRepository.refreshSummary()
  }

  val activeVibe = if (playbackState.isPrivateRadioActive || playbackState.privateRadioLoading) {
    playbackState.privateRadioVibe
  } else {
    lastVibe
  }
  val isRadioPlaying = playbackState.isPrivateRadioActive && playbackState.isPlaying
  val upcomingTracks: List<Pair<Int, MusicTrack>> = remember(
    playbackState.isPrivateRadioActive,
    playbackState.queue,
    playbackState.currentIndex,
  ) {
    if (!playbackState.isPrivateRadioActive || playbackState.queue.isEmpty()) {
      emptyList()
    } else {
      val start = playbackState.currentIndex.coerceIn(0, playbackState.queue.lastIndex)
      playbackState.queue.drop(start).mapIndexed { offset, t -> (start + offset) to t }
    }
  }
  var showDislikedList by remember { mutableStateOf(false) }

  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .semantics { testTagsAsResourceId = true }
        .testTag("private_radio_sheet")
        .navigationBarsPadding()
        .padding(horizontal = XmusicSpacing.md)
        .padding(bottom = XmusicSpacing.md),
    ) {
      val headerSubtitle = when {
        playbackState.privateRadioLoading -> stringResource(R.string.radio_hero_subtitle_loading)
        playbackState.isPrivateRadioActive && playbackState.currentTrack != null -> stringResource(
          R.string.radio_hero_subtitle_playing,
          stringResource(radioVibeLabelRes(activeVibe)),
          playbackState.currentTrack.name,
        )
        else -> stringResource(R.string.radio_hero_subtitle_idle)
      }
      XmusicSheetHeader(
        title = stringResource(R.string.radio_title),
        subtitle = headerSubtitle,
        onClose = { sheetScope.dismiss() },
        closeTestTag = "private_radio_close",
      )

      Spacer(Modifier.height(12.dp))

      // Primary action bar: Play/Pause + Refresh Mix
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        val playLabel = when {
          isRadioPlaying -> stringResource(R.string.radio_pause_btn)
          playbackState.isPrivateRadioActive -> stringResource(R.string.radio_resume_btn)
          else -> stringResource(R.string.radio_play_btn)
        }
        ExpressiveButton(
          text = playLabel,
          icon = if (isRadioPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
          onClick = onStartOrToggleRadio,
          variant = ExpressiveButtonVariant.Filled,
          size = ExpressiveButtonSize.Md,
          enabled = !playbackState.privateRadioLoading,
          modifier = Modifier
            .weight(1f)
            .testTag("private_radio_play_btn"),
        )
        ExpressiveButton(
          text = stringResource(R.string.radio_refresh_btn),
          icon = Icons.Rounded.Refresh,
          onClick = onRefreshMix,
          variant = ExpressiveButtonVariant.Tonal,
          size = ExpressiveButtonSize.Md,
          enabled = !playbackState.privateRadioLoading,
          modifier = Modifier.testTag("private_radio_refresh_btn"),
        )
      }

      Spacer(Modifier.height(12.dp))

      // 4-Vibe Mode Selector
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        for (vibe in RadioVibeMode.entries) {
          val selected = vibe == activeVibe
          ExpressiveChip(
            label = stringResource(radioVibeLabelRes(vibe)),
            selected = selected,
            leadingIcon = radioVibeIcon(vibe),
            selectedContainerColor = scheme.primaryContainer,
            selectedContentColor = scheme.onPrimaryContainer,
            onClick = {
              if (!playbackState.privateRadioLoading) {
                onSelectVibe(vibe)
              }
            },
            modifier = Modifier.testTag("radio_vibe_${vibe.id}"),
          )
        }
      }

      if (!playbackState.privateRadioError.isNullOrBlank()) {
        Spacer(Modifier.height(10.dp))
        Text(
          text = stringResource(R.string.radio_empty_error),
          color = scheme.error,
          fontSize = 13.sp,
          fontWeight = FontWeight.Medium,
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(XmusicRadius.sm))
            .background(scheme.errorContainer.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        )
      }

      Spacer(Modifier.height(12.dp))

      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 420.dp),
        contentPadding = PaddingValues(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        // Cold-start genre picker when taste profile has no library/history yet
        if (profileSummary.needsColdStart) {
          item(key = "cold_start_card") {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(XmusicRadius.md))
                .background(XmusicGlass.cardContainer())
                .padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Icon(
                  imageVector = Icons.Rounded.AutoAwesome,
                  contentDescription = null,
                  tint = scheme.primary,
                  modifier = Modifier.size(18.dp),
                )
                Text(
                  text = stringResource(R.string.radio_cold_start_title),
                  color = scheme.onSurface,
                  fontSize = 14.5.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Text(
                text = stringResource(R.string.radio_cold_start_hint),
                color = scheme.onSurfaceVariant,
                fontSize = 12.5.sp,
                fontWeight = XmusicSecondaryWeight,
                lineHeight = 17.sp,
              )
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                for (spec in RadioGenreCatalog.ALL) {
                  val picked = spec.id in profileSummary.seedGenreIds
                  ExpressiveChip(
                    label = stringResource(radioGenreLabelRes(spec.id)),
                    selected = picked,
                    showCheckWhenSelected = true,
                    onClick = {
                      val cur = profileSummary.seedGenreIds.toMutableList()
                      if (picked) {
                        cur.remove(spec.id)
                      } else {
                        if (cur.size >= 3) cur.removeAt(0)
                        cur.add(spec.id)
                      }
                      AppGraph.tasteProfileRepository.setSeedGenres(cur)
                    },
                  )
                }
              }
            }
          }
        }

        // Loading indicator
        if (playbackState.privateRadioLoading && upcomingTracks.isEmpty()) {
          item(key = "radio_loading") {
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp),
              contentAlignment = Alignment.Center,
            ) {
              XmusicLoadingIndicator(size = 38.dp)
            }
          }
        } else {
          // Upcoming Radio Stream Section
          item(key = "upcoming_header") {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = stringResource(R.string.radio_upcoming_title),
                color = scheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              if (playbackState.privateRadioLoading) {
                XmusicLoadingIndicator(size = 18.dp)
              }
            }
          }

          if (upcomingTracks.isEmpty()) {
            item(key = "upcoming_empty") {
              Text(
                text = stringResource(R.string.radio_upcoming_empty),
                color = scheme.onSurfaceVariant,
                fontSize = 13.sp,
                fontWeight = XmusicSecondaryWeight,
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(XmusicRadius.md))
                  .background(XmusicGlass.cardContainer())
                  .padding(horizontal = 14.dp, vertical = 18.dp),
              )
            }
          } else {
            itemsIndexed(
              items = upcomingTracks.take(15),
              key = { _, pair -> "radio_q_${pair.first}_${pair.second.id}" },
            ) { _, (queueIdx, track) ->
              val isCurrent = playbackState.currentTrack?.id == track.id && queueIdx == playbackState.currentIndex
              val isFav = track.id in favoriteIds
              val reasonText = formatRadioReason(playbackState.privateRadioReasons[track.id])
              RadioQueueRow(
                track = track,
                reasonText = reasonText,
                isCurrent = isCurrent,
                isFavorite = isFav,
                onClick = {
                  haptics.perform(HapticType.LIGHT)
                  onPlayQueueIndex(queueIdx)
                },
                onToggleFavorite = {
                  haptics.perform(HapticType.HEART)
                  onToggleFavorite(track)
                },
                onDislike = {
                  haptics.perform(HapticType.LIGHT)
                  onDislikeTrack(track)
                },
              )
            }
          }
        }

        // Taste Profile & Hidden Tracks section
        if (profileSummary.topArtists.isNotEmpty() || profileSummary.dislikedTracks.isNotEmpty()) {
          item(key = "taste_profile_section") {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .clip(RoundedCornerShape(XmusicRadius.md))
                .background(XmusicGlass.cardContainer())
                .padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Text(
                text = stringResource(R.string.radio_taste_section_title),
                color = scheme.onSurface,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )

              if (profileSummary.topArtists.isNotEmpty()) {
                Text(
                  text = stringResource(R.string.radio_taste_artists_label),
                  color = scheme.onSurfaceVariant,
                  fontSize = 12.sp,
                  fontWeight = XmusicSecondaryWeight,
                )
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  for (artist in profileSummary.topArtists.take(8)) {
                    Box(
                      modifier = Modifier
                        .clip(CircleShape)
                        .background(scheme.secondaryContainer.copy(alpha = 0.72f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                      Text(
                        text = artist.displayName,
                        color = scheme.onSecondaryContainer,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                  }
                }
              }

              // Disliked tracks toggle & list
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(XmusicRadius.sm))
                  .clickable(enabled = profileSummary.dislikedTracks.isNotEmpty()) {
                    haptics.perform(HapticType.TICK)
                    showDislikedList = !showDislikedList
                  }
                  .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = if (profileSummary.dislikedTracks.isEmpty()) {
                    stringResource(R.string.radio_taste_disliked_empty)
                  } else {
                    stringResource(R.string.radio_taste_disliked_title, profileSummary.dislikedTracks.size)
                  },
                  color = scheme.onSurfaceVariant,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                if (profileSummary.dislikedTracks.isNotEmpty()) {
                  Text(
                    text = if (showDislikedList) {
                      stringResource(R.string.settings_source_collapse_btn)
                    } else {
                      resources.getString(R.string.radio_taste_restore_btn)
                    },
                    color = scheme.primary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                  )
                }
              }

              AnimatedVisibility(visible = showDislikedList && profileSummary.dislikedTracks.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                  for (item in profileSummary.dislikedTracks.take(15)) {
                    Row(
                      modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(XmusicRadius.sm))
                        .background(scheme.surfaceContainerHigh.copy(alpha = 0.7f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                      Column(modifier = Modifier.weight(1f)) {
                        Text(
                          text = item.name,
                          color = scheme.onSurface,
                          fontSize = 13.5.sp,
                          fontWeight = FontWeight.Medium,
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                        )
                        if (item.singer.isNotBlank()) {
                          Text(
                            text = item.singer,
                            color = scheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = XmusicSecondaryWeight,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                          )
                        }
                      }
                      ExpressiveIconButton(
                        onClick = {
                          haptics.perform(HapticType.TICK)
                          AppGraph.tasteProfileRepository.removeDislike(item.trackId, item.titleKey)
                        },
                        size = 34.dp,
                        backgroundColor = scheme.surfaceContainerHighest,
                        contentColor = scheme.primary,
                        icon = Icons.AutoMirrored.Rounded.Undo,
                        iconSize = 17.dp,
                        contentDescription = stringResource(R.string.radio_taste_restore_btn),
                      )
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun RadioQueueRow(
  track: MusicTrack,
  reasonText: String?,
  isCurrent: Boolean,
  isFavorite: Boolean,
  onClick: () -> Unit,
  onToggleFavorite: () -> Unit,
  onDislike: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(XmusicRadius.md))
      .background(
        if (isCurrent) scheme.primaryContainer.copy(alpha = 0.62f) else XmusicGlass.cardContainer(),
      )
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Box(
      modifier = Modifier
        .size(44.dp)
        .clip(RoundedCornerShape(10.dp))
        .background(scheme.surfaceContainerHigh),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.MusicNote,
        contentDescription = null,
        tint = scheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
      )
      if (!track.img.isNullOrBlank()) {
        AsyncImage(
          model = track.img,
          contentDescription = track.name,
          contentScale = ContentScale.Crop,
          modifier = Modifier.matchParentSize(),
        )
      }
    }

    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = track.name,
        color = if (isCurrent) scheme.onPrimaryContainer else scheme.onSurface,
        fontSize = 14.5.sp,
        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = track.singer,
          color = if (isCurrent) scheme.onPrimaryContainer.copy(alpha = 0.8f) else scheme.onSurfaceVariant,
          fontSize = 12.5.sp,
          fontWeight = XmusicSecondaryWeight,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        if (!reasonText.isNullOrBlank()) {
          Box(
            modifier = Modifier
              .widthIn(max = 124.dp)
              .clip(RoundedCornerShape(6.dp))
              .background(
                if (isCurrent) scheme.primary.copy(alpha = 0.16f)
                else scheme.secondaryContainer.copy(alpha = 0.65f),
              )
              .padding(horizontal = 6.dp, vertical = 1.dp),
          ) {
            Text(
              text = reasonText,
              color = if (isCurrent) scheme.primary else scheme.onSecondaryContainer,
              fontSize = 10.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }

    ExpressiveIconButton(
      onClick = onToggleFavorite,
      size = 34.dp,
      active = isFavorite,
      backgroundColor = androidx.compose.ui.graphics.Color.Transparent,
      contentColor = if (isFavorite) scheme.primary else scheme.onSurfaceVariant,
      icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
      iconSize = 18.dp,
      iconMotion = ExpressiveIconMotion.Pop,
    )
    ExpressiveIconButton(
      onClick = onDislike,
      size = 34.dp,
      backgroundColor = androidx.compose.ui.graphics.Color.Transparent,
      contentColor = scheme.onSurfaceVariant,
      icon = Icons.Rounded.ThumbDownOffAlt,
      iconSize = 18.dp,
      contentDescription = stringResource(R.string.radio_dislike_btn),
    )
  }
}
