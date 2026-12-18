package com.startips.xmusic.ui.dialog

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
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
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.data.radio.RadioGenreCatalog
import com.startips.xmusic.data.radio.RadioVibeMode
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveChip
import com.startips.xmusic.ui.components.m3e.ExpressiveIconButton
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

@StringRes
fun radioVibeDescriptionRes(mode: RadioVibeMode): Int = when (mode) {
  RadioVibeMode.DEFAULT -> R.string.radio_vibe_desc_default
  RadioVibeMode.DISCOVER -> R.string.radio_vibe_desc_discover
  RadioVibeMode.FAMILIAR -> R.string.radio_vibe_desc_familiar
  RadioVibeMode.LATE_NIGHT -> R.string.radio_vibe_desc_late_night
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

@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun PrivateRadioSheet(
  playbackState: PlaybackUiState,
  onStartOrToggleRadio: (RadioVibeMode) -> Unit,
  onSelectVibe: (RadioVibeMode) -> Unit,
  onRefreshMix: (RadioVibeMode) -> Unit,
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
  val isThisVibeActive = playbackState.isPrivateRadioActive && playbackState.privateRadioVibe == activeVibe
  val isRadioPlaying = isThisVibeActive && playbackState.isPlaying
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
      val headerSubtitle = if (playbackState.privateRadioLoading) {
        stringResource(R.string.radio_hero_subtitle_loading)
      } else {
        null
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
          isThisVibeActive -> stringResource(R.string.radio_resume_btn)
          else -> stringResource(R.string.radio_play_btn)
        }
        ExpressiveButton(
          text = playLabel,
          icon = if (isRadioPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
          onClick = { onStartOrToggleRadio(activeVibe) },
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
          onClick = { onRefreshMix(activeVibe) },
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
            onClick = { onSelectVibe(vibe) },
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
          .heightIn(max = 380.dp),
        contentPadding = PaddingValues(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        // Channel overview card (keeps upcoming tracks hidden for mystery)
        item(key = "vibe_description_card") {
          AnimatedContent(
            targetState = activeVibe,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            label = "radioVibeDesc",
          ) { vibe ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(XmusicRadius.md))
                .background(scheme.primaryContainer.copy(alpha = 0.48f))
                .padding(14.dp)
                .testTag("radio_vibe_desc_card"),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Box(
                modifier = Modifier
                  .size(40.dp)
                  .clip(RoundedCornerShape(12.dp))
                  .background(scheme.primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
              ) {
                if (playbackState.privateRadioLoading) {
                  XmusicLoadingIndicator(size = 22.dp)
                } else {
                  Icon(
                    imageVector = radioVibeIcon(vibe),
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(20.dp),
                  )
                }
              }
              Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
              ) {
                Text(
                  text = stringResource(radioVibeLabelRes(vibe)),
                  color = scheme.onPrimaryContainer,
                  fontSize = 15.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = stringResource(radioVibeDescriptionRes(vibe)),
                  color = scheme.onPrimaryContainer.copy(alpha = 0.82f),
                  fontSize = 13.sp,
                  fontWeight = XmusicSecondaryWeight,
                  lineHeight = 18.5.sp,
                )
              }
            }
          }
        }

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
                      AppGraph.privateRadioChannelCache.clearAll()
                    },
                  )
                }
              }
            }
          }
        }

        // Taste Profile & Hidden Tracks section
        if (profileSummary.topArtists.isNotEmpty() || profileSummary.dislikedTracks.isNotEmpty()) {
          item(key = "taste_profile_section") {
            Column(
              modifier = Modifier
                .fillMaxWidth()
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
