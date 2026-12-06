package cn.toside.music.mobile.ui.screen.detail

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import cn.toside.music.mobile.R
import cn.toside.music.mobile.data.musicsdk.common.formatPlayTime
import cn.toside.music.mobile.data.player.PlayMode
import cn.toside.music.mobile.data.player.PlaybackUiState
import cn.toside.music.mobile.lyric.LyricLine
import cn.toside.music.mobile.ui.components.list.TrackListItem
import cn.toside.music.mobile.ui.components.list.sourceDisplayNameRes
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.components.m3e.ExpressiveIconButton
import cn.toside.music.mobile.ui.components.m3e.FluidBackdrop
import cn.toside.music.mobile.ui.components.player.WavyProgressBar
import cn.toside.music.mobile.ui.theme.LocalXmusicHaptics
import cn.toside.music.mobile.ui.theme.SyncDialogSystemBars
import cn.toside.music.mobile.ui.theme.XmusicMotion
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import cn.toside.music.mobile.utils.HapticType
import cn.toside.music.mobile.view.SpectrumView
import coil3.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun PlayDetailOverlay(
  state: PlaybackUiState,
  dynamicBg: Boolean,
  showTranslation: Boolean,
  showRoma: Boolean,
  visualizerMode: String,
  isFavorite: Boolean,
  onDismiss: () -> Unit,
  onTogglePlayPause: () -> Unit,
  onPrev: () -> Unit,
  onNext: () -> Unit,
  onSeekTo: (Double) -> Unit,
  onCyclePlayMode: () -> Unit,
  onToggleFavorite: () -> Unit,
  onPlayQueueIndex: (Int) -> Unit,
  onOpenComments: () -> Unit,
  onOpenSleepTimer: () -> Unit,
  onOpenEqualizer: () -> Unit = {},
  onOpenLyricPoster: () -> Unit = {},
  onCycleVisualizerMode: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
  val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

  var showLyricsPage by rememberSaveable { mutableStateOf(false) }
  var showQueueSheet by rememberSaveable { mutableStateOf(false) }
  val track = state.currentTrack

  BoxWithConstraints(
    modifier = Modifier
      .fillMaxSize()
      .testTag("play_detail_root")
      .background(scheme.background),
  ) {
    val isLandscape = maxWidth >= 600.dp && (maxWidth / maxHeight) > 1.15f

    BackHandler(enabled = true) {
      when {
        showQueueSheet -> showQueueSheet = false
        !isLandscape && showLyricsPage -> showLyricsPage = false
        else -> onDismiss()
      }
    }

    FluidBackdrop(
      enabled = dynamicBg,
      playing = state.isPlaying,
      audioReactive = state.isPlaying && (visualizerMode == "bars" || visualizerMode == "ribbon"),
      occluded = showQueueSheet,
      coverPaletteColors = state.coverPaletteColors,
      modifier = Modifier.fillMaxSize(),
    )

    if (visualizerMode == "ambient") {
      val pColor = scheme.primary.toArgb()
      val sColor = scheme.secondary.toArgb()
      val tColor = scheme.tertiary.toArgb()
      val ambientIntensity = if (!isLandscape && showLyricsPage) 0.55f else 1.0f
      AndroidView(
        factory = { ctx -> SpectrumView(ctx) },
        update = { view ->
          view.setMode("ambient")
          view.setPrimaryColorValue(pColor)
          view.setSecondaryColorValue(sColor)
          view.setTertiaryColorValue(tColor)
          view.setIntensityValue(ambientIntensity)
          view.setPlaying(state.isPlaying && !showQueueSheet)
        },
        modifier = Modifier.fillMaxSize(),
      )
    }

    val timerActive = state.sleepTimerRemainingSec != null
    val visualizerActive = visualizerMode != "off"

    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(top = statusBarTop, bottom = navBottom + 10.dp)
        .padding(horizontal = XmusicSpacing.md),
    ) {
      // Top Bar
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(54.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ExpressiveIconButton(
          onClick = onDismiss,
          size = 38.dp,
          backgroundColor = scheme.surfaceContainer.copy(alpha = 0.72f),
          contentColor = scheme.onSurface,
          icon = Icons.Rounded.KeyboardArrowDown,
          iconSize = 24.dp,
          modifier = Modifier.testTag("play_detail_close"),
        )

        Column(
          modifier = Modifier
            .weight(1f)
            .padding(horizontal = XmusicSpacing.xs),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text(
            text = track?.name ?: "Xmusic",
            color = scheme.onSurface,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.2).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              text = track?.singer.orEmpty(),
              color = scheme.onSurfaceVariant,
              fontSize = 13.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            val baseFormat = buildFormatLabel(state)
            val fallbackSource = state.resolvedSource?.takeIf {
              track != null && it.isNotBlank() && it != track.source
            }
            val fallbackLabel = fallbackSource?.let { stringResource(sourceDisplayNameRes(it)) }
            val formatBadge = when {
              baseFormat != null && fallbackLabel != null -> "$baseFormat · $fallbackLabel"
              fallbackLabel != null -> fallbackLabel
              else -> baseFormat
            }
            if (formatBadge != null) {
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(6.dp))
                  .background(scheme.primaryContainer.copy(alpha = 0.75f))
                  .padding(horizontal = 5.dp, vertical = 1.dp),
              ) {
                Text(
                  text = formatBadge,
                  color = scheme.onPrimaryContainer,
                  fontSize = 10.sp,
                  fontWeight = FontWeight.Bold,
                  letterSpacing = 0.sp,
                  maxLines = 1,
                  softWrap = false,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.testTag("play_detail_format_badge"),
                )
              }
            }
          }
        }

        if (isLandscape) {
          Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(end = 6.dp),
          ) {
            ExpressiveIconButton(
              onClick = onOpenEqualizer,
              size = 36.dp,
              backgroundColor = scheme.surfaceContainer.copy(alpha = 0.72f),
              contentColor = scheme.onSurfaceVariant,
              icon = Icons.Rounded.Tune,
              iconSize = 18.dp,
              modifier = Modifier.testTag("play_detail_eq_btn"),
            )
            ExpressiveIconButton(
              onClick = onOpenLyricPoster,
              size = 36.dp,
              backgroundColor = scheme.surfaceContainer.copy(alpha = 0.72f),
              contentColor = scheme.onSurfaceVariant,
              icon = Icons.Rounded.Share,
              iconSize = 18.dp,
              modifier = Modifier.testTag("play_detail_poster_btn"),
            )
            ExpressiveIconButton(
              onClick = onOpenComments,
              size = 36.dp,
              backgroundColor = scheme.surfaceContainer.copy(alpha = 0.72f),
              contentColor = scheme.onSurfaceVariant,
              icon = Icons.AutoMirrored.Rounded.Chat,
              iconSize = 18.dp,
              modifier = Modifier.testTag("play_detail_comments_btn"),
            )
            ExpressiveIconButton(
              onClick = onOpenSleepTimer,
              active = timerActive,
              size = 36.dp,
              backgroundColor = if (timerActive) scheme.primaryContainer else scheme.surfaceContainer.copy(alpha = 0.72f),
              contentColor = if (timerActive) scheme.primary else scheme.onSurfaceVariant,
              icon = Icons.Rounded.Timer,
              iconSize = 18.dp,
              modifier = Modifier.testTag("play_detail_sleep_btn"),
            )
            ExpressiveIconButton(
              onClick = onCycleVisualizerMode,
              active = visualizerActive,
              size = 36.dp,
              backgroundColor = if (visualizerActive) scheme.secondaryContainer else scheme.surfaceContainer.copy(alpha = 0.72f),
              contentColor = if (visualizerActive) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
              icon = Icons.Rounded.Equalizer,
              iconSize = 18.dp,
              modifier = Modifier.testTag("play_detail_visualizer_btn"),
            )
          }
        }

        ExpressiveIconButton(
          onClick = {
            haptics.perform(HapticType.HEART)
            onToggleFavorite()
          },
          active = isFavorite,
          size = 38.dp,
          backgroundColor = if (isFavorite) scheme.primaryContainer else scheme.surfaceContainer.copy(alpha = 0.72f),
          contentColor = if (isFavorite) scheme.primary else scheme.onSurfaceVariant,
          icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
          iconSize = 19.dp,
          modifier = Modifier.testTag("play_detail_fav"),
        )
      }

      // Main Stage: Cover Art + Lyrics
      if (isLandscape) {
        Row(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(vertical = XmusicSpacing.sm),
          horizontalArrangement = Arrangement.spacedBy(XmusicSpacing.lg),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Box(
            modifier = Modifier
              .weight(0.9f)
              .fillMaxHeight(),
            contentAlignment = Alignment.Center,
          ) {
            AlbumArtCard(
              imgUrl = track?.img,
              title = track?.name.orEmpty(),
              modifier = Modifier
                .fillMaxHeight(0.86f)
                .widthIn(max = 216.dp)
                .aspectRatio(1f),
            )
          }
          SyncedLyricList(
            lyrics = state.lyrics,
            romaLyrics = state.romaLyrics,
            activeIndex = state.activeLyricIndex,
            showTranslation = showTranslation,
            showRoma = showRoma,
            onSeekLine = { line -> onSeekTo(line.time / 1000.0) },
            modifier = Modifier
              .weight(1.1f)
              .fillMaxHeight()
              .testTag("play_detail_lyrics_list"),
          )
        }
      } else {
        Column(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(top = XmusicSpacing.xs),
        ) {
          AnimatedContent(
            targetState = showLyricsPage,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "coverLyricSwitch",
            modifier = Modifier
              .weight(1f)
              .fillMaxWidth(),
          ) { isLyrics ->
            if (isLyrics) {
              SyncedLyricList(
                lyrics = state.lyrics,
                romaLyrics = state.romaLyrics,
                activeIndex = state.activeLyricIndex,
                showTranslation = showTranslation,
                showRoma = showRoma,
                onSeekLine = { line -> onSeekTo(line.time / 1000.0) },
                modifier = Modifier
                  .fillMaxSize()
                  .testTag("play_detail_lyrics_list")
                  .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                  ) { showLyricsPage = false },
              )
            } else {
              Column(
                modifier = Modifier
                  .fillMaxSize()
                  .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                  ) { showLyricsPage = true },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
              ) {
                AlbumArtCard(
                  imgUrl = track?.img,
                  title = track?.name.orEmpty(),
                  modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .aspectRatio(1f),
                )
                Spacer(Modifier.height(XmusicSpacing.md))
                val activeLine = state.lyrics.getOrNull(state.activeLyricIndex)
                Text(
                  text = activeLine?.text ?: stringResource(R.string.lyric__empty_title),
                  color = scheme.onSurface,
                  fontSize = 15.sp,
                  fontWeight = FontWeight.SemiBold,
                  textAlign = TextAlign.Center,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                val extText = if (showTranslation) activeLine?.extendedLyrics?.firstOrNull() else null
                if (!extText.isNullOrBlank()) {
                  Spacer(Modifier.height(4.dp))
                  Text(
                    text = extText,
                    color = scheme.onSurfaceVariant,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                val romaText = if (showRoma && activeLine != null) state.romaLyrics[activeLine.time] else null
                if (!romaText.isNullOrBlank()) {
                  Spacer(Modifier.height(2.dp))
                  Text(
                    text = romaText,
                    color = scheme.onSurfaceVariant.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
          }

          Row(
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 6.dp),
          ) {
            ExpressiveIconButton(
              onClick = onOpenEqualizer,
              size = 36.dp,
              backgroundColor = scheme.surfaceContainer.copy(alpha = 0.72f),
              contentColor = scheme.onSurfaceVariant,
              icon = Icons.Rounded.Tune,
              iconSize = 17.dp,
              modifier = Modifier.testTag("play_detail_eq_btn"),
            )
            ExpressiveIconButton(
              onClick = onOpenLyricPoster,
              size = 36.dp,
              backgroundColor = scheme.surfaceContainer.copy(alpha = 0.72f),
              contentColor = scheme.onSurfaceVariant,
              icon = Icons.Rounded.Share,
              iconSize = 17.dp,
              modifier = Modifier.testTag("play_detail_poster_btn"),
            )
            ExpressiveIconButton(
              onClick = onOpenComments,
              size = 36.dp,
              backgroundColor = scheme.surfaceContainer.copy(alpha = 0.72f),
              contentColor = scheme.onSurfaceVariant,
              icon = Icons.AutoMirrored.Rounded.Chat,
              iconSize = 17.dp,
              modifier = Modifier.testTag("play_detail_comments_btn"),
            )
            ExpressiveIconButton(
              onClick = onOpenSleepTimer,
              active = timerActive,
              size = 36.dp,
              backgroundColor = if (timerActive) scheme.primaryContainer else scheme.surfaceContainer.copy(alpha = 0.72f),
              contentColor = if (timerActive) scheme.primary else scheme.onSurfaceVariant,
              icon = Icons.Rounded.Timer,
              iconSize = 17.dp,
              modifier = Modifier.testTag("play_detail_sleep_btn"),
            )
            ExpressiveIconButton(
              onClick = onCycleVisualizerMode,
              active = visualizerActive,
              size = 36.dp,
              backgroundColor = if (visualizerActive) scheme.secondaryContainer else scheme.surfaceContainer.copy(alpha = 0.72f),
              contentColor = if (visualizerActive) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
              icon = Icons.Rounded.Equalizer,
              iconSize = 17.dp,
              modifier = Modifier.testTag("play_detail_visualizer_btn"),
            )
            ExpressiveIconButton(
              onClick = { showLyricsPage = !showLyricsPage },
              active = showLyricsPage,
              size = 36.dp,
              backgroundColor = if (showLyricsPage) scheme.secondaryContainer else scheme.surfaceContainer.copy(alpha = 0.7f),
              contentColor = if (showLyricsPage) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
              icon = Icons.Rounded.Lyrics,
              iconSize = 17.dp,
              modifier = Modifier.testTag("play_detail_lyrics_toggle"),
            )
          }
        }
      }

      // Status or Error Banner
      if (state.isLoadingUrl) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp),
          horizontalArrangement = Arrangement.Center,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          CircularProgressIndicator(
            color = scheme.primary,
            modifier = Modifier.size(14.dp),
            strokeWidth = 2.dp,
          )
          Spacer(Modifier.width(8.dp))
          Text(
            text = stringResource(R.string.player__getting_url),
            color = scheme.onSurfaceVariant,
            fontSize = 12.sp,
          )
        }
      } else if (state.errorMessage != null) {
        Surface(
          shape = RoundedCornerShape(XmusicRadius.sm),
          color = scheme.errorContainer,
          modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = XmusicSpacing.xs),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = state.errorMessage,
              color = scheme.onErrorContainer,
              fontSize = 12.sp,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f),
            )
            ExpressiveButton(
              text = stringResource(R.string.setting_basic_source),
              onClick = {
                onDismiss()
                onOpenSettings()
              },
              variant = ExpressiveButtonVariant.Filled,
              size = ExpressiveButtonSize.Sm,
            )
          }
        }
      }

      // Wavy Progress Bar + Tabular Timestamps
      val duration = state.durationSec.coerceAtLeast(0.0)
      val progressFrac = if (duration > 0.0) (state.positionSec / duration).toFloat().coerceIn(0f, 1f) else 0f
      val bufferedFrac = if (duration > 0.0) (state.bufferedSec / duration).toFloat().coerceIn(0f, 1f) else 0f

      WavyProgressBar(
        progress = progressFrac,
        buffered = bufferedFrac,
        playing = state.isPlaying,
        onSeekFraction = { frac ->
          if (duration > 0.0) onSeekTo(duration * frac)
        },
        visualizerMode = if (visualizerMode == "bars" || visualizerMode == "ribbon") visualizerMode else "off",
        coverPaletteColors = state.coverPaletteColors?.map { it.toArgb() },
        modifier = Modifier.fillMaxWidth(),
      )

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = formatPlayTime(state.positionSec),
          color = scheme.onSurfaceVariant,
          fontSize = 12.sp,
          fontWeight = FontWeight.Medium,
          style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
          maxLines = 1,
          modifier = Modifier.testTag("play_detail_position"),
        )
        Text(
          text = formatPlayTime(duration),
          color = scheme.onSurfaceVariant,
          fontSize = 12.sp,
          fontWeight = FontWeight.Medium,
          style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
          maxLines = 1,
          modifier = Modifier.testTag("play_detail_duration"),
        )
      }

      Spacer(Modifier.height(XmusicSpacing.sm))

      // Connected M3E Spring Transport Row
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = XmusicSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        ExpressiveIconButton(
          onClick = {
            haptics.perform(HapticType.TICK)
            onCyclePlayMode()
          },
          size = 40.dp,
          backgroundColor = scheme.surfaceContainer.copy(alpha = 0.72f),
          contentColor = scheme.onSurfaceVariant,
          icon = when (state.playMode) {
            PlayMode.LIST_LOOP -> Icons.Rounded.Repeat
            PlayMode.RANDOM -> Icons.Rounded.Shuffle
            PlayMode.LIST -> Icons.AutoMirrored.Rounded.PlaylistPlay
            PlayMode.SINGLE_LOOP -> Icons.Rounded.RepeatOne
          },
          iconSize = 20.dp,
          modifier = Modifier.testTag("play_detail_mode"),
        )

        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          WingTransportButton(
            icon = Icons.Rounded.SkipPrevious,
            leftRadius = XmusicRadius.full,
            rightRadius = 18.dp,
            onClick = onPrev,
            modifier = Modifier.testTag("play_detail_prev"),
          )
          TogglePlayMorphButton(
            isPlaying = state.isPlaying,
            onClick = onTogglePlayPause,
          )
          WingTransportButton(
            icon = Icons.Rounded.SkipNext,
            leftRadius = 18.dp,
            rightRadius = XmusicRadius.full,
            onClick = onNext,
            modifier = Modifier.testTag("play_detail_next"),
          )
        }

        ExpressiveIconButton(
          onClick = { showQueueSheet = true },
          size = 40.dp,
          backgroundColor = scheme.surfaceContainer.copy(alpha = 0.72f),
          contentColor = scheme.onSurfaceVariant,
          icon = Icons.AutoMirrored.Rounded.QueueMusic,
          iconSize = 20.dp,
          modifier = Modifier.testTag("play_detail_queue_btn"),
        )
      }
    }

    if (showQueueSheet) {
      val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
      ModalBottomSheet(
        onDismissRequest = { showQueueSheet = false },
        sheetState = sheetState,
        containerColor = scheme.surfaceContainerLow,
        scrimColor = scheme.scrim,
        shape = RoundedCornerShape(topStart = XmusicRadius.xl, topEnd = XmusicRadius.xl),
      ) {
        SyncDialogSystemBars()
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .semantics { testTagsAsResourceId = true }
            .testTag("play_detail_queue_sheet")
            .padding(horizontal = XmusicSpacing.md),
        ) {
          Text(
            text = "${stringResource(R.string.queue_title)} (${state.queue.size})",
            color = scheme.onSurface,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = XmusicSpacing.xs),
          )
          LazyColumn(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 160.dp, max = 380.dp),
            contentPadding = PaddingValues(bottom = XmusicSpacing.lg),
          ) {
            itemsIndexed(
              items = state.queue,
              key = { idx, t -> "${t.id}_$idx" },
            ) { idx, qTrack ->
              TrackListItem(
                track = qTrack,
                index = idx,
                isPlayingTrack = idx == state.currentIndex,
                isFavorite = false,
                onClick = {
                  onPlayQueueIndex(idx)
                  showQueueSheet = false
                },
                onToggleFavorite = {},
                showCover = true,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AlbumArtCard(
  imgUrl: String?,
  title: String,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  Surface(
    shape = RoundedCornerShape(24.dp),
    color = scheme.surfaceContainerHigh,
    shadowElevation = 10.dp,
    modifier = modifier,
  ) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      Icon(
        imageVector = Icons.Rounded.MusicNote,
        contentDescription = null,
        tint = scheme.onSurfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier.size(64.dp),
      )
      if (!imgUrl.isNullOrBlank()) {
        AsyncImage(
          model = imgUrl,
          contentDescription = title,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
      }
    }
  }
}

@Composable
private fun SyncedLyricList(
  lyrics: List<LyricLine>,
  romaLyrics: Map<Int, String>,
  activeIndex: Int,
  showTranslation: Boolean,
  showRoma: Boolean,
  onSeekLine: (LyricLine) -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val listState = rememberLazyListState()

  LaunchedEffect(activeIndex, lyrics.size) {
    if (activeIndex in lyrics.indices) {
      listState.animateScrollToItem((activeIndex - 2).coerceAtLeast(0))
    }
  }

  if (lyrics.isEmpty()) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
      Text(
        text = stringResource(R.string.lyric__empty_title),
        color = scheme.onSurfaceVariant,
        fontSize = 14.sp,
      )
    }
    return
  }

  LazyColumn(
    state = listState,
    modifier = modifier,
    contentPadding = PaddingValues(vertical = 80.dp, horizontal = XmusicSpacing.xs),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    itemsIndexed(
      items = lyrics,
      key = { idx, line -> "${line.time}_$idx" },
    ) { index, line ->
      val active = index == activeIndex
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(XmusicRadius.sm))
          .clickable { onSeekLine(line) }
          .padding(vertical = 4.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text(
          text = line.text,
          color = if (active) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.78f),
          fontSize = if (active) 20.sp else 16.sp,
          fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
          letterSpacing = if (active) (-0.2).sp else (-0.1).sp,
          textAlign = TextAlign.Center,
        )
        val ext = if (showTranslation) line.extendedLyrics.firstOrNull() else null
        if (!ext.isNullOrBlank()) {
          Spacer(Modifier.height(3.dp))
          Text(
            text = ext,
            color = if (active) scheme.onSurface.copy(alpha = 0.9f) else scheme.onSurfaceVariant.copy(alpha = 0.62f),
            fontSize = if (active) 14.5.sp else 12.5.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
          )
        }
        val roma = if (showRoma) romaLyrics[line.time] else null
        if (!roma.isNullOrBlank()) {
          Spacer(Modifier.height(2.dp))
          Text(
            text = roma,
            color = if (active) scheme.onSurface.copy(alpha = 0.78f) else scheme.onSurfaceVariant.copy(alpha = 0.52f),
            fontSize = if (active) 13.sp else 11.5.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
          )
        }
      }
    }
  }
}

@Composable
private fun WingTransportButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  leftRadius: Dp,
  rightRadius: Dp,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()

  val animLeft by animateDpAsState(if (pressed) 14.dp else leftRadius, XmusicMotion.shapeMorph(), label = "wingL")
  val animRight by animateDpAsState(if (pressed) 14.dp else rightRadius, XmusicMotion.shapeMorph(), label = "wingR")
  val animScale by animateFloatAsState(
    targetValue = if (pressed) 0.91f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "wingScale",
  )

  Box(
    modifier = modifier
      .size(width = 60.dp, height = 54.dp)
      .graphicsLayer {
        scaleX = animScale
        scaleY = animScale
      }
      .clip(
        RoundedCornerShape(
          topStart = animLeft,
          bottomStart = animLeft,
          topEnd = animRight,
          bottomEnd = animRight,
        ),
      )
      .background(scheme.secondaryContainer.copy(alpha = 0.9f))
      .clickable(
        interactionSource = interactionSource,
        indication = null,
      ) {
        haptics.perform(HapticType.LIGHT)
        onClick()
      },
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = scheme.onSecondaryContainer,
      modifier = Modifier.size(28.dp),
    )
  }
}

@Composable
private fun TogglePlayMorphButton(
  isPlaying: Boolean,
  onClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()

  val targetRadius = when {
    pressed -> 16.dp
    isPlaying -> 22.dp
    else -> 36.dp
  }
  val animRadius by animateDpAsState(targetRadius, XmusicMotion.shapeMorph(), label = "playMorphR")
  val animScale by animateFloatAsState(
    targetValue = if (pressed) 0.90f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "playMorphScale",
  )

  Box(
    modifier = Modifier
      .size(width = 80.dp, height = 64.dp)
      .graphicsLayer {
        scaleX = animScale
        scaleY = animScale
      }
      .clip(RoundedCornerShape(animRadius))
      .background(scheme.primary)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
      ) {
        haptics.perform(HapticType.LIGHT)
        onClick()
      }
      .testTag("play_detail_toggle"),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
      contentDescription = null,
      tint = scheme.onPrimary,
      modifier = Modifier.size(32.dp),
    )
  }
}

private fun buildFormatLabel(state: PlaybackUiState): String? {
  val fmt = state.audioFormat
  if (fmt != null && fmt.codec.isNotBlank()) {
    val sr = if (fmt.sampleRate > 0) " · ${fmt.sampleRate / 1000.0}kHz" else ""
    return "${fmt.codec.uppercase()}$sr"
  }
  return state.activeQuality?.uppercase()
}
