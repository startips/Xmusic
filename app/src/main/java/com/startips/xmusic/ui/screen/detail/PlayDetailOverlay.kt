package com.startips.xmusic.ui.screen.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.interaction.DragInteraction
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
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.ThumbDownOffAlt
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.startips.xmusic.R
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.playback.PlayMode
import com.startips.xmusic.playback.PlaybackProgressState
import com.startips.xmusic.playback.PlaybackUiState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.playback.lyric.LyricLine
import com.startips.xmusic.ui.dialog.QualitySwitchSheet
import com.startips.xmusic.ui.dialog.resolveDetailedFormatSummary
import com.startips.xmusic.ui.dialog.resolveEffectivePlaybackQuality
import com.startips.xmusic.ui.components.list.QualityTagBadge
import com.startips.xmusic.ui.components.list.SourceTagBadge
import com.startips.xmusic.ui.components.list.TrackListItem
import com.startips.xmusic.ui.components.list.sourceDisplayNameRes
import com.startips.xmusic.ui.components.m3e.AnimatedFavoriteIcon
import com.startips.xmusic.ui.components.m3e.AnimatedPlayPauseIcon
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonGroup
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveGroupOption
import com.startips.xmusic.ui.components.m3e.ExpressiveGroupSize
import com.startips.xmusic.ui.components.m3e.ExpressiveIconButton
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.rememberBouncyClickState
import com.startips.xmusic.ui.components.m3e.rememberIconMotionModifier
import com.startips.xmusic.ui.components.m3e.ExpressiveSwitch
import com.startips.xmusic.ui.components.m3e.FluidBackdrop
import com.startips.xmusic.ui.components.m3e.LocalXmusicSnackbar
import com.startips.xmusic.ui.components.m3e.PlayPauseGlowOverlay
import com.startips.xmusic.ui.components.m3e.rememberPlayPauseGlowController
import com.startips.xmusic.ui.components.m3e.SegmentedCardGroup
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicGlass
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.components.player.WavyProgressBar
import com.startips.xmusic.ui.theme.LocalCarMode
import com.startips.xmusic.ui.theme.LocalXmusicExtraColors
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.SyncDialogSystemBars
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.ui.theme.resolveHorizontalLayout
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.ui.view.SpectrumView
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** Dismiss after a long enough pull, or a short pull released with a quick downward flick. */
internal fun shouldDismissPlayDetail(
  dragPx: Float,
  velocityPx: Float,
  thresholdPx: Float,
  flingMinDragPx: Float,
  flingVelocityPx: Float,
): Boolean = when {
  velocityPx <= -flingVelocityPx -> false
  dragPx >= thresholdPx -> true
  else -> dragPx >= flingMinDragPx && velocityPx >= flingVelocityPx
}

private data class MiniLyricState(
  val trackId: String?,
  val lyricIndex: Int,
  val primary: String,
  val secondary: String?,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun PlayDetailOverlay(
  state: PlaybackUiState,
  dynamicBg: Boolean,
  isVisible: Boolean = true,
  dynamicCoverColor: Boolean = true,
  showTranslation: Boolean,
  showRoma: Boolean,
  visualizerMode: String,
  preferredQuality: String = "320k",
  isFavorite: Boolean,
  isDownloaded: Boolean = false,
  favoriteIds: Set<String> = emptySet(),
  onToggleTrackFavorite: (MusicTrack) -> Unit = {},
  onDismiss: () -> Unit,
  onTogglePlayPause: () -> Unit,
  onPrev: () -> Unit,
  onNext: () -> Unit,
  onSeekTo: (Double) -> Unit,
  onCyclePlayMode: () -> Unit,
  onToggleFavorite: () -> Unit,
  onAddToPlaylist: () -> Unit = {},
  onPlayQueueIndex: (Int) -> Unit,
  onPlayLaterIndex: (Int) -> Unit = {},
  onRemovePlayLater: (String) -> Unit = {},
  onClearPlayLater: () -> Unit = {},
  onSelectQuality: (String) -> Unit = {},
  onOpenComments: () -> Unit,
  onOpenSleepTimer: () -> Unit,
  onOpenEqualizer: () -> Unit = {},
  onOpenLyricPoster: () -> Unit = {},
  onCycleVisualizerMode: () -> Unit,
  onSelectVisualizerMode: (String) -> Unit = { onCycleVisualizerMode() },
  onToggleShowTranslation: (Boolean) -> Unit = {},
  onToggleShowRoma: (Boolean) -> Unit = {},
  onDownloadTrack: (MusicTrack) -> Unit = {},
  onSwitchTrackSource: (original: MusicTrack, target: MusicTrack) -> Unit = { _, _ -> },
  onEditTrackTags: (MusicTrack) -> Unit = {},
  onOpenSettings: () -> Unit,
  onDislikeRadioTrack: () -> Unit = {},
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val resources = LocalResources.current
  val haptics = LocalXmusicHaptics.current
  val snackbar = LocalXmusicSnackbar.current
  val scope = rememberCoroutineScope()
  val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
  val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
  val density = LocalDensity.current
  val detailReducedMotion = PowerSaveMonitor.rememberPowerSaveMode()

  val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
  var showQueueSheet by rememberSaveable { mutableStateOf(false) }
  var showPlaySettingsSheet by rememberSaveable { mutableStateOf(false) }
  var showQualitySheet by rememberSaveable { mutableStateOf(false) }
  val track = state.currentTrack

  val dismissOffsetPx = remember { Animatable(0f) }
  val dismissThresholdPx = with(density) { 110.dp.toPx() }
  val dismissFlingMinDragPx = with(density) { 20.dp.toPx() }
  val dismissFlingVelocityPx = with(density) { 900.dp.toPx() }
  val dismissShapeRangePx = with(density) { 220.dp.toPx() }
  val predictiveBackMaxPx = with(density) { 132.dp.toPx() }
  val latestOnDismiss by rememberUpdatedState(onDismiss)
  LaunchedEffect(isVisible) {
    if (isVisible && dismissOffsetPx.value != 0f) {
      dismissOffsetPx.snapTo(0f)
    }
  }

  val rootCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
  val playCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
  val playGlowController = rememberPlayPauseGlowController()

  BoxWithConstraints(
    modifier = Modifier
      .fillMaxSize()
      .onPlaced { coords -> rootCoordsRef[0] = coords }
      .graphicsLayer {
        val dy = dismissOffsetPx.value
        if (dy > 0.5f) {
          val dragFraction = (dy / dismissShapeRangePx).coerceIn(0f, 1f)
          translationY = dy
          val s = (1f - 0.055f * dragFraction).coerceIn(0.92f, 1f)
          scaleX = s
          scaleY = s
          shape = RoundedCornerShape(
            topStart = (28f * dragFraction).dp,
            topEnd = (28f * dragFraction).dp,
          )
          clip = true
        }
      }
      .testTag("play_detail_root")
      .background(scheme.background),
  ) {
    val carMode = LocalCarMode.current
    val screenWidth = maxWidth
    val screenHeight = maxHeight
    val rootHeightPx = constraints.maxHeight.toFloat()
    val isLandscape = resolveHorizontalLayout(screenWidth.value, screenHeight.value, carMode)
    val isCarLandscape = carMode && isLandscape
    val isLyricsPage = !isLandscape && pagerState.currentPage == 1

    val hasInnerBackTarget = showQualitySheet || showPlaySettingsSheet || showQueueSheet || isLyricsPage
    BackHandler(enabled = hasInnerBackTarget) {
      when {
        showQualitySheet -> showQualitySheet = false
        showPlaySettingsSheet -> showPlaySettingsSheet = false
        showQueueSheet -> showQueueSheet = false
        else -> scope.launch { pagerState.animateScrollToPage(0) }
      }
    }
    PredictiveBackHandler(enabled = isVisible && !hasInnerBackTarget) { progress ->
      try {
        progress.collect { event ->
          if (!detailReducedMotion) {
            dismissOffsetPx.snapTo(predictiveBackMaxPx * FastOutSlowInEasing.transform(event.progress))
          }
        }
        latestOnDismiss()
      } catch (cancelled: CancellationException) {
        scope.launch { dismissOffsetPx.animateTo(0f, XmusicMotion.spatialSmooth()) }
        throw cancelled
      }
    }

    val effectivePalette = if (dynamicCoverColor) state.coverPaletteColors else null
    val extraColors = LocalXmusicExtraColors.current
    val isDarkTheme = extraColors.isDark

    // 1. Fluid Ambient Backdrop
    FluidBackdrop(
      enabled = dynamicBg,
      playing = state.isPlaying,
      audioReactive = state.isPlaying && (visualizerMode == "bars" || visualizerMode == "ribbon"),
      occluded = showQueueSheet || showPlaySettingsSheet || showQualitySheet,
      coverPaletteColors = effectivePalette,
      modifier = Modifier.fillMaxSize(),
    )

    // 2. Ambient Halo Spectrum (only for "ambient" mode)
    if (visualizerMode == "ambient") {
      val ambientColors = remember(effectivePalette, scheme) {
        if (effectivePalette != null && effectivePalette.size >= 3) {
          Triple(
            effectivePalette[0].toArgb(),
            effectivePalette[1].toArgb(),
            effectivePalette[2].toArgb(),
          )
        } else {
          Triple(
            scheme.primary.toArgb(),
            scheme.secondary.toArgb(),
            scheme.tertiary.toArgb(),
          )
        }
      }
      val ambientIntensity = if (isLyricsPage) 0.62f else 1.0f
      AndroidView(
        factory = { ctx -> SpectrumView(ctx) },
        update = { view ->
          view.setMode("ambient")
          view.setDarkModeValue(isDarkTheme)
          view.setPrimaryColorValue(ambientColors.first)
          view.setSecondaryColorValue(ambientColors.second)
          view.setTertiaryColorValue(ambientColors.third)
          view.setIntensityValue(ambientIntensity)
          view.setPlaying(state.isPlaying && !showQueueSheet && !showPlaySettingsSheet && !showQualitySheet)
        },
        modifier = Modifier.fillMaxSize(),
      )
    }

    // 3. Soft Bottom Readability Scrim (Portrait only; Top readability scrim is layered above artwork below floating TopBar)
    if (!isLandscape) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .fillMaxHeight(0.32f)
          .align(Alignment.BottomCenter)
          .background(
            Brush.verticalGradient(
              0.00f to Color.Transparent,
              0.35f to scheme.background.copy(alpha = 0.16f),
              0.70f to scheme.background.copy(alpha = 0.46f),
              1.00f to scheme.background.copy(alpha = 0.72f),
            ),
          ),
      )
    }

    // 3b. Subtle Pixel-style half-screen radial glow expanding from Play/Pause button (unclipped, no crisp ring)
    PlayPauseGlowOverlay(
      controller = playGlowController,
      isDarkTheme = isDarkTheme,
      modifier = Modifier.fillMaxSize(),
    )

    val timerActive by remember {
      AppGraph.playbackManager.sleepTimerRemainingSec.map { it != null }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = AppGraph.playbackManager.sleepTimerRemainingSec.value != null)
    val artworkActive = state.isPlaying || state.isLoadingUrl || state.isSwitchingQuality
    val fallbackSource = state.resolvedSource?.takeIf {
      track != null && it.isNotBlank() && it != track.source
    }
    val fallbackLabel = fallbackSource?.let { stringResource(sourceDisplayNameRes(it)) }
    val isLocalTrack = track?.isLocal == true || state.resolvedSource == "local"
    val effectiveQuality = resolveEffectivePlaybackQuality(state, preferredQuality)
    val detailedFormatSummary = resolveDetailedFormatSummary(state, fallbackLabel, preferredQuality)

    val portraitBottomExtra = (screenHeight * 0.095f).coerceIn(52.dp, 88.dp)
    val bottomPadding = if (isLandscape) navBottom + 10.dp else navBottom + portraitBottomExtra
    val layoutDirection = LocalLayoutDirection.current
    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
    val landscapeStartPad = safeInsets.calculateStartPadding(layoutDirection).coerceAtLeast(XmusicSpacing.md)
    val landscapeEndPad = safeInsets.calculateEndPadding(layoutDirection).coerceAtLeast(XmusicSpacing.md)

    val actionIconsRow: @Composable (Modifier) -> Unit = { rowModifier ->
      Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = rowModifier.fillMaxWidth(),
      ) {
        val losslessBadge = effectiveQuality.actualTier?.isLossless == true
        val showDowngradeDot = !isLocalTrack &&
          effectiveQuality.isDowngradedFromPreferred &&
          !state.isLoadingUrl &&
          !state.isSwitchingQuality
        val badgeInteraction = remember { MutableInteractionSource() }
        val badgePressed by badgeInteraction.collectIsPressedAsState()
        val badgeBouncy = rememberBouncyClickState(dipScale = 0.87f, dipMs = 60, dampingRatio = 0.36f, stiffness = 430f)
        val badgeScale by animateFloatAsState(
          targetValue = if (badgePressed && !detailReducedMotion) 0.92f else 1f,
          animationSpec = if (badgePressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
          label = "qualityBadgeScale",
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          modifier = Modifier
            .graphicsLayer {
              val s = badgeScale * badgeBouncy.scale
              scaleX = s
              scaleY = s
            }
            .clip(RoundedCornerShape(8.dp))
            .background(
              if (losslessBadge) scheme.primaryContainer.copy(alpha = 0.78f)
              else scheme.secondaryContainer.copy(alpha = 0.78f),
            )
            .clickable(
              interactionSource = badgeInteraction,
              indication = null,
            ) {
              if (badgeBouncy.isPending) return@clickable
              haptics.perform(HapticType.TICK)
              badgeBouncy.trigger(XmusicMotion.SHEET_OPEN_DELAY_MS) { showQualitySheet = true }
            }
            .padding(horizontal = 9.dp, vertical = 4.dp),
        ) {
          Text(
            text = effectiveQuality.badgeLabel,
            color = if (losslessBadge) scheme.onPrimaryContainer else scheme.onSecondaryContainer,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("play_detail_format_badge"),
          )
          if (showDowngradeDot) {
            Box(
              modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(scheme.primary),
            )
          }
        }

        val detailFavTint = if (isFavorite) scheme.primary else scheme.onSurfaceVariant
        val actionBtnSize = when {
          isCarLandscape -> 46.dp
          isLandscape -> 36.dp
          else -> 40.dp
        }
        val actionIconSize = when {
          isCarLandscape -> 24.dp
          isLandscape -> 20.dp
          else -> 22.dp
        }
        val commentIconSize = when {
          isCarLandscape -> 23.dp
          isLandscape -> 19.dp
          else -> 21.dp
        }
        ExpressiveIconButton(
          onClick = onToggleFavorite,
          clickHaptic = HapticType.HEART,
          onLongClick = if (track != null) {
            { onAddToPlaylist() }
          } else {
            null
          },
          enabled = track != null,
          active = isFavorite,
          size = actionBtnSize,
          backgroundColor = if (isCarLandscape) scheme.surfaceContainerHighest.copy(alpha = 0.56f) else Color.Transparent,
          contentColor = detailFavTint,
          modifier = Modifier.testTag("play_detail_fav"),
        ) {
          AnimatedFavoriteIcon(
            isFavorite = isFavorite,
            tint = detailFavTint,
            iconSize = actionIconSize,
            burstColor = scheme.primary,
          )
        }

        if (state.isPrivateRadioActive) {
          ExpressiveIconButton(
            onClick = onDislikeRadioTrack,
            enabled = track != null,
            size = actionBtnSize,
            backgroundColor = if (isCarLandscape) scheme.surfaceContainerHighest.copy(alpha = 0.56f) else Color.Transparent,
            contentColor = scheme.onSurfaceVariant,
            icon = Icons.Rounded.ThumbDownOffAlt,
            iconSize = actionIconSize,
            iconMotion = ExpressiveIconMotion.Pop,
            contentDescription = stringResource(R.string.radio_dislike_btn),
            modifier = Modifier.testTag("play_detail_radio_dislike"),
          )
        } else {
          ExpressiveIconButton(
            onClick = onCyclePlayMode,
            clickHaptic = HapticType.TICK,
            size = actionBtnSize,
            backgroundColor = if (isCarLandscape) scheme.surfaceContainerHighest.copy(alpha = 0.56f) else Color.Transparent,
            contentColor = scheme.onSurfaceVariant,
            modifier = Modifier.testTag("play_detail_mode"),
          ) {
            AnimatedContent(
              targetState = state.playMode,
              transitionSpec = {
                (scaleIn(initialScale = 0.65f, animationSpec = XmusicMotion.expressiveBounce()) + fadeIn(tween(150)))
                  .togetherWith(scaleOut(targetScale = 0.65f, animationSpec = tween(110)) + fadeOut(tween(110)))
              },
              label = "playModeIconMorph",
            ) { mode ->
              Icon(
                imageVector = playModeIcon(mode),
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(actionIconSize),
              )
            }
          }
        }

        ExpressiveIconButton(
          onClick = onOpenComments,
          size = actionBtnSize,
          backgroundColor = if (isCarLandscape) scheme.surfaceContainerHighest.copy(alpha = 0.56f) else Color.Transparent,
          contentColor = scheme.onSurfaceVariant,
          icon = Icons.AutoMirrored.Rounded.Chat,
          iconSize = commentIconSize,
          iconMotion = ExpressiveIconMotion.Wiggle,
          actionDelayMs = XmusicMotion.SHEET_OPEN_DELAY_MS,
          modifier = Modifier.testTag("play_detail_comments_btn"),
        )

        ExpressiveIconButton(
          onClick = { showQueueSheet = true },
          size = actionBtnSize,
          backgroundColor = if (isCarLandscape) scheme.surfaceContainerHighest.copy(alpha = 0.56f) else Color.Transparent,
          contentColor = scheme.onSurfaceVariant,
          icon = Icons.AutoMirrored.Rounded.QueueMusic,
          iconSize = actionIconSize,
          iconMotion = ExpressiveIconMotion.Pop,
          actionDelayMs = XmusicMotion.SHEET_OPEN_DELAY_MS,
          modifier = Modifier.testTag("play_detail_queue_btn"),
        )
      }
    }

    val progressAndTransportSection: @Composable (Modifier, Boolean, Boolean) -> Unit = { secModifier, compact, largeCar ->
      Column(modifier = secModifier.fillMaxWidth()) {
        PlayDetailProgressBlock(
          trackId = track?.id,
          progressFlow = AppGraph.playbackManager.progress,
          isPlaying = state.isPlaying,
          isLoadingUrl = state.isLoadingUrl,
          isSwitchingQuality = state.isSwitchingQuality,
          visualizerMode = visualizerMode,
          coverPaletteColors = effectivePalette,
          onSeekTo = onSeekTo,
        )

        Spacer(Modifier.height(if (compact) 6.dp else 12.dp))

        val playHaloColor = remember(effectivePalette, scheme.primary) {
          effectivePalette?.getOrNull(0)?.let { lerp(scheme.primary, it, 0.35f) } ?: scheme.primary
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(
            when {
              largeCar -> 26.dp
              compact -> 20.dp
              else -> 24.dp
            },
            Alignment.CenterHorizontally,
          ),
        ) {
          WingTransportButton(
            icon = Icons.Rounded.SkipPrevious,
            leftRadius = XmusicRadius.full,
            rightRadius = if (compact) 15.dp else 18.dp,
            onClick = onPrev,
            compact = compact,
            largeCar = largeCar,
            iconMotion = ExpressiveIconMotion.NudgeLeft,
            modifier = Modifier.testTag("play_detail_prev"),
          )
          TogglePlayMorphButton(
            isPlaying = state.isPlaying,
            onClick = {
              if (!detailReducedMotion) {
                playGlowController.emitFromCoordinates(
                  rootCoords = rootCoordsRef[0],
                  buttonCoords = playCoordsRef[0],
                  color = playHaloColor,
                  startsPlayback = !state.isPlaying,
                )
              }
              onTogglePlayPause()
            },
            compact = compact,
            largeCar = largeCar,
            modifier = Modifier.onPlaced { coords -> playCoordsRef[0] = coords },
          )
          WingTransportButton(
            icon = Icons.Rounded.SkipNext,
            leftRadius = if (compact) 15.dp else 18.dp,
            rightRadius = XmusicRadius.full,
            onClick = onNext,
            compact = compact,
            largeCar = largeCar,
            iconMotion = ExpressiveIconMotion.NudgeRight,
            modifier = Modifier.testTag("play_detail_next"),
          )
        }
      }
    }

    val copyTrackName: () -> Unit = {
      val current = track
      if (current != null) {
        haptics.perform(HapticType.CONFIRM)
        val text = if (current.singer.isNotBlank()) "${current.name} - ${current.singer}" else current.name
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("track", text))
        snackbar?.show(resources.getString(R.string.copy_name_tip))
      }
    }

    val topBarRow: @Composable (Modifier) -> Unit = { barModifier ->
      Row(
        modifier = barModifier
          .fillMaxWidth()
          .height(56.dp)
          .padding(horizontal = XmusicSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        ExpressiveIconButton(
          onClick = onDismiss,
          size = 40.dp,
          backgroundColor = Color.Transparent,
          contentColor = scheme.onSurface,
          icon = Icons.Rounded.KeyboardArrowDown,
          iconSize = 26.dp,
          iconMotion = ExpressiveIconMotion.NudgeDown,
          actionDelayMs = XmusicMotion.SHEET_OPEN_DELAY_MS,
          modifier = Modifier.testTag("play_detail_close"),
        )

        Column(
          modifier = Modifier
            .weight(1f)
            .padding(horizontal = XmusicSpacing.xs)
            .combinedClickable(
              interactionSource = remember { MutableInteractionSource() },
              indication = null,
              enabled = track != null,
              onClick = {},
              onLongClick = copyTrackName,
            ),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text(
            text = track?.name ?: "Xmusic",
            color = scheme.onSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (!track?.singer.isNullOrBlank()) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Text(
                text = track?.singer.orEmpty(),
                color = scheme.onSurfaceVariant,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
              )
              if (state.isPrivateRadioActive) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(3.dp),
                  modifier = Modifier
                    .clip(CircleShape)
                    .background(scheme.primaryContainer.copy(alpha = 0.85f))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
                    .testTag("play_detail_radio_badge"),
                ) {
                  Icon(
                    imageVector = Icons.Rounded.Radio,
                    contentDescription = null,
                    tint = scheme.onPrimaryContainer,
                    modifier = Modifier.size(11.dp),
                  )
                  Text(
                    text = stringResource(R.string.radio_title),
                    color = scheme.onPrimaryContainer,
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
        }

        ExpressiveIconButton(
          onClick = { showPlaySettingsSheet = true },
          active = timerActive || visualizerMode != "off",
          size = 40.dp,
          backgroundColor = Color.Transparent,
          contentColor = if (timerActive) scheme.primary else scheme.onSurface,
          icon = Icons.Rounded.Tune,
          iconSize = 22.dp,
          iconMotion = ExpressiveIconMotion.Wiggle,
          actionDelayMs = XmusicMotion.SHEET_OPEN_DELAY_MS,
          modifier = Modifier.testTag("play_detail_settings_btn"),
        )
      }
    }

    if (isCarLandscape) {
      // Left-hand-drive cockpit immersive 2-column layout (e.g. ZEEKR 7X 16" 3.5K):
      // Left (45%, driver side): Return + Cover + Track info + Large Progress + XL Transport + Action Row
      // Right (55%): Full-height high-contrast large synced lyrics stage + Settings button
      val compactCarHeader = screenHeight < 510.dp
      val useLargeCarTransport = screenHeight >= 450.dp
      Row(
        modifier = Modifier
          .fillMaxSize()
          .padding(
            start = landscapeStartPad.coerceAtLeast(20.dp),
            end = landscapeEndPad.coerceAtLeast(20.dp),
            top = statusBarTop + 10.dp,
            bottom = bottomPadding + 4.dp,
          ),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(
          modifier = Modifier
            .weight(0.45f)
            .fillMaxHeight(),
          verticalArrangement = Arrangement.SpaceBetween,
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            ExpressiveIconButton(
              onClick = onDismiss,
              size = 46.dp,
              backgroundColor = XmusicGlass.cardContainerHigh(),
              contentColor = scheme.onSurface,
              icon = Icons.Rounded.KeyboardArrowDown,
              iconSize = 28.dp,
              iconMotion = ExpressiveIconMotion.NudgeDown,
              actionDelayMs = XmusicMotion.SHEET_OPEN_DELAY_MS,
              modifier = Modifier.testTag("play_detail_close"),
            )
            if (state.isPrivateRadioActive) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                  .clip(CircleShape)
                  .background(scheme.primaryContainer.copy(alpha = 0.85f))
                  .padding(horizontal = 10.dp, vertical = 4.dp)
                  .testTag("play_detail_radio_badge"),
              ) {
                Icon(
                  imageVector = Icons.Rounded.Radio,
                  contentDescription = null,
                  tint = scheme.onPrimaryContainer,
                  modifier = Modifier.size(14.dp),
                )
                Text(
                  text = stringResource(R.string.radio_title),
                  color = scheme.onPrimaryContainer,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                )
              }
            }
          }

          if (compactCarHeader) {
            val coverSize = (screenHeight * 0.24f).coerceIn(84.dp, 120.dp)
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
              AlbumArtCard(
                imgUrl = track?.img,
                title = track?.name.orEmpty(),
                isPlaying = artworkActive,
                modifier = Modifier.size(coverSize),
              )
              Column(
                modifier = Modifier
                  .weight(1f)
                  .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = track != null,
                    onClick = {},
                    onLongClick = copyTrackName,
                  ),
              ) {
                Text(
                  text = track?.name ?: "Xmusic",
                  color = scheme.onSurface,
                  fontSize = 19.sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
                if (!track?.singer.isNullOrBlank()) {
                  Spacer(Modifier.height(4.dp))
                  Text(
                    text = track?.singer.orEmpty(),
                    color = scheme.onSurfaceVariant,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
          } else {
            val coverSize = (screenHeight - 340.dp).coerceIn(136.dp, 240.dp)
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Center,
            ) {
              AlbumArtCard(
                imgUrl = track?.img,
                title = track?.name.orEmpty(),
                isPlaying = artworkActive,
                modifier = Modifier.size(coverSize),
              )
              Spacer(Modifier.height(12.dp))
              Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                  .fillMaxWidth()
                  .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = track != null,
                    onClick = {},
                    onLongClick = copyTrackName,
                  ),
              ) {
                Text(
                  text = track?.name ?: "Xmusic",
                  color = scheme.onSurface,
                  fontSize = 20.sp,
                  fontWeight = FontWeight.Bold,
                  textAlign = TextAlign.Center,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
                if (!track?.singer.isNullOrBlank()) {
                  Spacer(Modifier.height(4.dp))
                  Text(
                    text = track?.singer.orEmpty(),
                    color = scheme.onSurfaceVariant,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                  )
                }
              }
            }
          }

          Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(if (compactCarHeader) 4.dp else 8.dp),
          ) {
            actionIconsRow(Modifier)
            progressAndTransportSection(Modifier, false, useLargeCarTransport)
          }
        }

        Box(
          modifier = Modifier
            .weight(0.55f)
            .fillMaxHeight(),
        ) {
          Box(
            modifier = Modifier
              .fillMaxSize()
              .padding(top = 8.dp, bottom = 8.dp, end = 48.dp)
              .verticalEdgeFade(0.12f),
          ) {
            SyncedLyricList(
              lyrics = state.lyrics,
              romaLyrics = state.romaLyrics,
              activeIndexFlow = AppGraph.playbackManager.activeLyricIndex,
              showTranslation = showTranslation,
              showRoma = showRoma,
              onSeekLine = { line -> onSeekTo(line.time / 1000.0) },
              onLongPressLine = { onOpenLyricPoster() },
              verticalContentPadding = 56.dp,
              carMode = true,
              modifier = Modifier
                .fillMaxSize()
                .testTag("play_detail_lyrics_list"),
            )
          }
          ExpressiveIconButton(
            onClick = { showPlaySettingsSheet = true },
            active = timerActive || visualizerMode != "off",
            size = 46.dp,
            backgroundColor = XmusicGlass.cardContainerHigh(),
            contentColor = if (timerActive) scheme.primary else scheme.onSurface,
            icon = Icons.Rounded.Tune,
            iconSize = 23.dp,
            iconMotion = ExpressiveIconMotion.Wiggle,
            actionDelayMs = XmusicMotion.SHEET_OPEN_DELAY_MS,
            modifier = Modifier
              .align(Alignment.TopEnd)
              .testTag("play_detail_settings_btn"),
          )
        }
      }
    } else if (isLandscape) {
      // Redesigned 2-column immersive landscape layout:
      // Left (42%): Cover + Track Title + Singer
      // Right (58%): Edge-faded Lyrics + 5-item Action Row + Right-Column Progress Bar + Compact Transport
      Row(
        modifier = Modifier
          .fillMaxSize()
          .padding(
            start = landscapeStartPad,
            end = landscapeEndPad,
            top = statusBarTop + 6.dp,
            bottom = bottomPadding,
          ),
        horizontalArrangement = Arrangement.spacedBy(XmusicSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(
          modifier = Modifier
            .weight(0.42f)
            .fillMaxHeight()
            .padding(top = 28.dp, bottom = 6.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
        ) {
          val coverSize = (screenHeight * 0.50f).coerceIn(156.dp, 224.dp)
          AlbumArtCard(
            imgUrl = track?.img,
            title = track?.name.orEmpty(),
            isPlaying = artworkActive,
            modifier = Modifier.size(coverSize),
          )
          Spacer(Modifier.height(12.dp))
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
              .fillMaxWidth()
              .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = track != null,
                onClick = {},
                onLongClick = copyTrackName,
              ),
          ) {
            Text(
              text = track?.name ?: "Xmusic",
              color = scheme.onSurface,
              fontSize = 17.5.sp,
              fontWeight = FontWeight.Bold,
              letterSpacing = 0.sp,
              textAlign = TextAlign.Center,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
            if (!track?.singer.isNullOrBlank() || state.isPrivateRadioActive) {
              Spacer(Modifier.height(3.dp))
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 8.dp),
              ) {
                if (!track?.singer.isNullOrBlank()) {
                  Text(
                    text = track?.singer.orEmpty(),
                    color = scheme.onSurfaceVariant,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                  )
                }
                if (state.isPrivateRadioActive) {
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier
                      .clip(CircleShape)
                      .background(scheme.primaryContainer.copy(alpha = 0.85f))
                      .padding(horizontal = 7.dp, vertical = 2.dp)
                      .testTag("play_detail_radio_badge"),
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.Radio,
                      contentDescription = null,
                      tint = scheme.onPrimaryContainer,
                      modifier = Modifier.size(11.dp),
                    )
                    Text(
                      text = stringResource(R.string.radio_title),
                      color = scheme.onPrimaryContainer,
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
          }
        }

        Column(
          modifier = Modifier
            .weight(0.58f)
            .fillMaxHeight()
            .padding(end = 4.dp),
        ) {
          Box(
            modifier = Modifier
              .weight(1f)
              .fillMaxWidth()
              .padding(end = 36.dp)
              .verticalEdgeFade(0.14f),
          ) {
            SyncedLyricList(
              lyrics = state.lyrics,
              romaLyrics = state.romaLyrics,
              activeIndexFlow = AppGraph.playbackManager.activeLyricIndex,
              showTranslation = showTranslation,
              showRoma = showRoma,
              onSeekLine = { line -> onSeekTo(line.time / 1000.0) },
              onLongPressLine = { onOpenLyricPoster() },
              verticalContentPadding = 36.dp,
              modifier = Modifier
                .fillMaxSize()
                .testTag("play_detail_lyrics_list"),
            )
          }

          actionIconsRow(Modifier.padding(vertical = 2.dp))
          progressAndTransportSection(Modifier, true, false)
        }
      }

      // Floating minimal corner buttons in landscape (reclaims 56dp vertical height)
      ExpressiveIconButton(
        onClick = onDismiss,
        size = 38.dp,
        backgroundColor = Color.Transparent,
        contentColor = scheme.onSurface,
        icon = Icons.Rounded.KeyboardArrowDown,
        iconSize = 24.dp,
        iconMotion = ExpressiveIconMotion.NudgeDown,
        actionDelayMs = XmusicMotion.SHEET_OPEN_DELAY_MS,
        modifier = Modifier
          .align(Alignment.TopStart)
          .padding(start = landscapeStartPad, top = statusBarTop + 4.dp)
          .testTag("play_detail_close"),
      )
      ExpressiveIconButton(
        onClick = { showPlaySettingsSheet = true },
        active = timerActive || visualizerMode != "off",
        size = 38.dp,
        backgroundColor = Color.Transparent,
        contentColor = if (timerActive) scheme.primary else scheme.onSurface,
        icon = Icons.Rounded.Tune,
        iconSize = 21.dp,
        iconMotion = ExpressiveIconMotion.Wiggle,
        actionDelayMs = XmusicMotion.SHEET_OPEN_DELAY_MS,
        modifier = Modifier
          .align(Alignment.TopEnd)
          .padding(end = landscapeEndPad, top = statusBarTop + 4.dp)
          .testTag("play_detail_settings_btn"),
      )
    } else {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .padding(bottom = bottomPadding),
      ) {
        Column(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
        ) {
          HorizontalPager(
            state = pagerState,
            modifier = Modifier
              .weight(1f)
              .fillMaxWidth(),
          ) { page ->
            if (page == 0) {
              // Page 0: Full-bleed soft-faded artwork extending behind floating TopBar + 2-line MiniLyric
              Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
              ) {
                Box(
                  modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(top = statusBarTop + 8.dp)
                    .pointerInput(detailReducedMotion) {
                      awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var totalDy = 0f
                        val slopChange = awaitVerticalTouchSlopOrCancellation(down.id) { change, overSlop ->
                          if (overSlop > 0f) {
                            change.consume()
                            totalDy = overSlop
                          }
                        }
                        if (slopChange != null && totalDy > 0f) {
                          val velocityTracker = VelocityTracker()
                          velocityTracker.addPosition(slopChange.uptimeMillis, Offset(0f, totalDy))
                          var fingerY = totalDy
                          scope.launch { dismissOffsetPx.snapTo(totalDy) }
                          val completed = verticalDrag(slopChange.id) { change ->
                            fingerY += change.positionChange().y
                            velocityTracker.addPosition(change.uptimeMillis, Offset(0f, fingerY))
                            totalDy = fingerY.coerceAtLeast(0f)
                            change.consume()
                            val target = totalDy
                            scope.launch { dismissOffsetPx.snapTo(target) }
                          }
                          val velocityY = velocityTracker.calculateVelocity().y
                          if (completed && shouldDismissPlayDetail(totalDy, velocityY, dismissThresholdPx, dismissFlingMinDragPx, dismissFlingVelocityPx)) {
                            haptics.perform(HapticType.LIGHT)
                            scope.launch {
                              if (!detailReducedMotion) {
                                dismissOffsetPx.animateTo(
                                  targetValue = rootHeightPx,
                                  animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = 420f,
                                    visibilityThreshold = 24f,
                                  ),
                                  initialVelocity = velocityY.coerceAtLeast(0f),
                                )
                              }
                              latestOnDismiss()
                            }
                          } else {
                            scope.launch {
                              if (detailReducedMotion) {
                                dismissOffsetPx.snapTo(0f)
                              } else {
                                dismissOffsetPx.animateTo(0f, XmusicMotion.spatialSmooth(), velocityY)
                              }
                            }
                          }
                        }
                      }
                    }
                    .clickable(
                      interactionSource = remember { MutableInteractionSource() },
                      indication = null,
                    ) {
                      scope.launch { pagerState.animateScrollToPage(1) }
                    },
                  contentAlignment = Alignment.Center,
                ) {
                  FadeArtworkStage(
                    imgUrl = track?.img,
                    title = track?.name.orEmpty(),
                    isPlaying = artworkActive,
                    modifier = Modifier.fillMaxSize(),
                  )
                }

                // 2-line MiniLyric (tap to jump to Lyrics page)
                PortraitMiniLyricSection(
                  trackId = track?.id,
                  lyrics = state.lyrics,
                  romaLyrics = state.romaLyrics,
                  activeIndexFlow = AppGraph.playbackManager.activeLyricIndex,
                  showTranslation = showTranslation,
                  showRoma = showRoma,
                  onTap = { scope.launch { pagerState.animateScrollToPage(1) } },
                )
              }
            } else {
              // Page 1: Full Synced Lyrics + Contextual Poster Button
              Box(
                modifier = Modifier
                  .fillMaxSize()
                  .padding(top = statusBarTop + 56.dp)
                  .padding(horizontal = XmusicSpacing.md),
              ) {
                SyncedLyricList(
                  lyrics = state.lyrics,
                  romaLyrics = state.romaLyrics,
                  activeIndexFlow = AppGraph.playbackManager.activeLyricIndex,
                  showTranslation = showTranslation,
                  showRoma = showRoma,
                  onSeekLine = { line -> onSeekTo(line.time / 1000.0) },
                  onLongPressLine = { onOpenLyricPoster() },
                  modifier = Modifier
                    .fillMaxSize()
                    .verticalEdgeFade(0.09f)
                    .testTag("play_detail_lyrics_list")
                    .clickable(
                      interactionSource = remember { MutableInteractionSource() },
                      indication = null,
                    ) {
                      scope.launch { pagerState.animateScrollToPage(0) }
                    },
                )
                ExpressiveIconButton(
                  onClick = onOpenLyricPoster,
                  size = 38.dp,
                  backgroundColor = XmusicGlass.cardContainerHigh(),
                  contentColor = scheme.onSurfaceVariant,
                  icon = Icons.Rounded.Share,
                  iconSize = 18.dp,
                  iconMotion = ExpressiveIconMotion.Pop,
                  actionDelayMs = XmusicMotion.SHEET_OPEN_DELAY_MS,
                  modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 4.dp, bottom = 8.dp)
                    .testTag("play_detail_poster_btn"),
                )
              }
            }
          }

          // Compact 2-dot animated page indicator
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(top = 2.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            repeat(2) { idx ->
              val active = pagerState.currentPage == idx
              val dotWidth by animateDpAsState(
                targetValue = if (active) 18.dp else 6.dp,
                animationSpec = XmusicMotion.expressiveBounce(),
                label = "pagerDotW$idx",
              )
              Box(
                modifier = Modifier
                  .clip(CircleShape)
                  .clickable { scope.launch { pagerState.animateScrollToPage(idx) } }
                  .padding(horizontal = 2.dp, vertical = 4.dp),
              ) {
                Box(
                  modifier = Modifier
                    .size(width = dotWidth, height = 5.dp)
                    .clip(CircleShape)
                    .background(
                      if (active) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.32f),
                    ),
                )
              }
            }
          }
        }

        // Bottom Player Controls Column
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp),
        ) {
          actionIconsRow(Modifier.padding(horizontal = 2.dp, vertical = 4.dp))
          progressAndTransportSection(Modifier, false, false)
        }
      }

      // Floating Portrait Top Readability Scrim + TopBar layered cleanly over feathered cover
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .fillMaxHeight(0.28f)
          .align(Alignment.TopCenter)
          .background(
            Brush.verticalGradient(
              0.00f to scheme.background.copy(alpha = 0.72f),
              0.38f to scheme.background.copy(alpha = 0.40f),
              0.72f to scheme.background.copy(alpha = 0.12f),
              1.00f to Color.Transparent,
            ),
          ),
      )
      topBarRow(
        Modifier
          .align(Alignment.TopCenter)
          .padding(top = statusBarTop),
      )
    }

    // Floating Error Banner (never shifts controls vertically)
    AnimatedVisibility(
      visible = !state.isLoadingUrl && (state.errorMessage != null || state.isAutoSkipping),
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier
        .align(Alignment.TopCenter)
        .padding(
          top = statusBarTop + if (isLandscape) 10.dp else 60.dp,
          start = if (isLandscape) landscapeStartPad + 48.dp else 20.dp,
          end = if (isLandscape) landscapeEndPad + 48.dp else 20.dp,
        ),
    ) {
      Surface(
        shape = RoundedCornerShape(XmusicRadius.md),
        color = scheme.errorContainer,
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          val errMsg = state.errorMessage.orEmpty()
          val bannerText = when {
            state.isAutoSkipping && errMsg.isNotBlank() ->
              stringResource(R.string.playback_auto_skipping_detail, errMsg)
            state.isAutoSkipping ->
              stringResource(R.string.playback_auto_skipping_short)
            else ->
              errMsg
          }
          Text(
            text = bannerText,
            color = scheme.onErrorContainer,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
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

    // Audio Quality Switch Sheet
    if (showQualitySheet) {
      val userApiStatus by AppGraph.userApiRepository.status.collectAsStateWithLifecycle()
      val userApiStatusesById by AppGraph.userApiRepository.statusesById.collectAsStateWithLifecycle()
      val effectiveApiStatus = state.resolvedApiId?.let { userApiStatusesById[it] } ?: userApiStatus
      QualitySwitchSheet(
        state = state,
        preferredQuality = preferredQuality,
        userApiStatus = effectiveApiStatus,
        formatSummary = detailedFormatSummary,
        onSelectQuality = onSelectQuality,
        onDismiss = { showQualitySheet = false },
      )
    }

    // Play Settings Sheet (EQ, Sleep Timer, Visualizer, Lyrics Options, Poster, Direct Track Actions)
    if (showPlaySettingsSheet) {
      var showSourcePanel by remember(track?.id) { mutableStateOf(false) }
      var loadingSources by remember(track?.id) { mutableStateOf(false) }
      var otherSources by remember(track?.id) { mutableStateOf<List<MusicTrack>?>(null) }

      XmusicBottomSheet(
        onDismissRequest = { showPlaySettingsSheet = false },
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
              PlaySettingActionRow(
                icon = Icons.Rounded.Tune,
                title = stringResource(R.string.eq_title),
                badge = null,
                onClick = {
                  sheetScope.dismissThen { onOpenEqualizer() }
                },
                modifier = Modifier.testTag("play_detail_eq_btn"),
              )
            }
            SegmentedCardItem(index = 1, count = 3, modifier = Modifier.fillMaxWidth()) {
              val remSec by AppGraph.playbackManager.sleepTimerRemainingSec.collectAsStateWithLifecycle()
              PlaySettingActionRow(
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
              PlaySettingActionRow(
                icon = Icons.Rounded.Share,
                title = stringResource(R.string.play_detail_poster),
                badge = null,
                onClick = {
                  sheetScope.dismissThen { onOpenLyricPoster() }
                },
                modifier = Modifier.testTag("play_detail_settings_poster_btn"),
              )
            }
            if (showDownloadRow) {
              SegmentedCardItem(index = rowIdx++, count = group2Count, modifier = Modifier.fillMaxWidth()) {
                PlaySettingActionRow(
                  icon = if (isDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                  title = stringResource(if (isDownloaded) R.string.library_downloaded_badge else R.string.library_download_track),
                  badge = null,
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
                PlaySettingActionRow(
                  icon = Icons.Rounded.SwapHoriz,
                  title = stringResource(R.string.toggle_source),
                  badge = null,
                  trailingIcon = if (showSourcePanel) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                  onClick = {
                    showSourcePanel = !showSourcePanel
                    if (showSourcePanel && otherSources == null && !loadingSources) {
                      loadingSources = true
                      scope.launch {
                        otherSources = try {
                          AppGraph.musicSdkRegistry.findOtherSources(track)
                        } catch (_: Exception) {
                          emptyList()
                        } finally {
                          loadingSources = false
                        }
                      }
                    }
                  },
                  modifier = Modifier.testTag("play_detail_switch_source_btn"),
                )
              }
            }
            if (showEditTagsRow) {
              SegmentedCardItem(index = rowIdx++, count = group2Count, modifier = Modifier.fillMaxWidth()) {
                PlaySettingActionRow(
                  icon = Icons.Rounded.Edit,
                  title = stringResource(R.string.library_edit_tags),
                  badge = null,
                  onClick = {
                    sheetScope.dismissThen { onEditTrackTags(track) }
                  },
                  modifier = Modifier.testTag("play_detail_edit_tags_btn"),
                )
              }
            }
          }

          AnimatedVisibility(visible = showSourcePanel && track != null && !track.isLocal) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(XmusicRadius.md))
                .background(XmusicGlass.sheetCard())
                .padding(XmusicSpacing.sm)
                .testTag("play_detail_source_panel"),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              when {
                loadingSources -> {
                  Row(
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
                }

                otherSources.isNullOrEmpty() -> {
                  Text(
                    text = stringResource(R.string.toggle_source_failed),
                    color = scheme.onSurfaceVariant,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                  )
                }

                else -> {
                  val currentTrack = track
                  otherSources.orEmpty().forEach { alt ->
                    Row(
                      modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(XmusicRadius.sm))
                        .background(XmusicGlass.cardContainerHigh())
                        .clickable {
                          if (currentTrack != null) {
                            onSwitchTrackSource(currentTrack, alt)
                          }
                          sheetScope.dismiss()
                        }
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
        }
      }
    }

    // Queue Sheet
    if (showQueueSheet) {
      XmusicBottomSheet(
        onDismissRequest = { showQueueSheet = false },
      ) { sheetScope ->
        val queueListState = rememberLazyListState()
        val hasActivePlayLater = state.isPlayingPlayLater && state.currentTrack != null
        val hasPlayLater = state.playLaterQueue.isNotEmpty()
        val mainQueueStartOffset = (if (hasActivePlayLater) 1 else 0) +
          (if (hasPlayLater) 1 + state.playLaterQueue.size + 1 else 0)
        val totalCount = state.playLaterQueue.size + state.queue.size

        LaunchedEffect(showQueueSheet) {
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
  }
}

private fun playModeIcon(mode: PlayMode): ImageVector = when (mode) {
  PlayMode.LIST_LOOP -> Icons.Rounded.Repeat
  PlayMode.RANDOM -> Icons.Rounded.Shuffle
  PlayMode.LIST -> Icons.AutoMirrored.Rounded.PlaylistPlay
  PlayMode.SINGLE_LOOP -> Icons.Rounded.RepeatOne
}

@Composable
private fun PlaySettingActionRow(
  icon: ImageVector,
  title: String,
  badge: String?,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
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
    label = "playSettingRowScale",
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

internal fun computeFadeArtworkScale(
  isActive: Boolean,
  reducedMotion: Boolean,
): Float = if (isActive && !reducedMotion) 1.035f else 1f

@Composable
private fun FadeArtworkStage(
  imgUrl: String?,
  title: String,
  isPlaying: Boolean = true,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  var coverLoaded by remember(imgUrl) { mutableStateOf(false) }
  var prevImgUrl by remember { mutableStateOf(imgUrl) }
  val trackChangeBoost = remember { Animatable(1f) }
  LaunchedEffect(imgUrl, reducedMotion) {
    val changed = prevImgUrl != imgUrl
    prevImgUrl = imgUrl
    if (!reducedMotion && changed && !imgUrl.isNullOrBlank()) {
      trackChangeBoost.snapTo(1.04f)
      trackChangeBoost.animateTo(1f, XmusicMotion.spatialSmooth())
    }
  }
  val breathScale by animateFloatAsState(
    targetValue = computeFadeArtworkScale(isActive = isPlaying, reducedMotion = reducedMotion),
    animationSpec = spring(
      dampingRatio = Spring.DampingRatioNoBouncy,
      stiffness = Spring.StiffnessLow,
    ),
    label = "fadeCoverBreath",
  )

  Box(
    modifier = modifier
      .clipToBounds()
      .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
      .drawWithContent {
        drawContent()
        drawRect(
          brush = Brush.verticalGradient(
            // 8-stop Smoothstep S-curve top (0.00 -> 0.34) & bottom (0.66 -> 1.00) feathering
            0.00f to Color.Transparent,
            0.02f to Color.Transparent,
            0.06f to Color.Black.copy(alpha = 0.024f),
            0.10f to Color.Black.copy(alpha = 0.094f),
            0.14f to Color.Black.copy(alpha = 0.243f),
            0.19f to Color.Black.copy(alpha = 0.463f),
            0.24f to Color.Black.copy(alpha = 0.706f),
            0.29f to Color.Black.copy(alpha = 0.902f),
            0.34f to Color.Black,
            0.66f to Color.Black,
            0.71f to Color.Black.copy(alpha = 0.902f),
            0.76f to Color.Black.copy(alpha = 0.706f),
            0.81f to Color.Black.copy(alpha = 0.463f),
            0.86f to Color.Black.copy(alpha = 0.243f),
            0.90f to Color.Black.copy(alpha = 0.094f),
            0.94f to Color.Black.copy(alpha = 0.024f),
            0.98f to Color.Transparent,
            1.00f to Color.Transparent,
          ),
          blendMode = BlendMode.DstIn,
        )
      },
    contentAlignment = Alignment.Center,
  ) {
    if (!coverLoaded || imgUrl.isNullOrBlank()) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .background(scheme.primaryContainer.copy(alpha = 0.45f)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.MusicNote,
          contentDescription = null,
          tint = scheme.onPrimaryContainer.copy(alpha = 0.45f),
          modifier = Modifier.size(72.dp),
        )
      }
    }
    if (!imgUrl.isNullOrBlank()) {
      val imageModel = remember(imgUrl, reducedMotion) {
        ImageRequest.Builder(context)
          .data(imgUrl)
          .crossfade(if (reducedMotion) 0 else 200)
          .build()
      }
      AsyncImage(
        model = imageModel,
        contentDescription = title,
        contentScale = ContentScale.Crop,
        onSuccess = { coverLoaded = true },
        onError = { coverLoaded = false },
        modifier = Modifier
          .fillMaxSize()
          .graphicsLayer {
            val safeScale = (breathScale * trackChangeBoost.value).coerceAtLeast(1f)
            scaleX = safeScale
            scaleY = safeScale
          },
      )
    }
  }
}

@Composable
private fun AlbumArtCard(
  imgUrl: String?,
  title: String,
  isPlaying: Boolean = true,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  var prevImgUrl by remember { mutableStateOf(imgUrl) }
  val trackPop = remember { Animatable(1f) }
  LaunchedEffect(imgUrl, reducedMotion) {
    val changed = prevImgUrl != imgUrl
    prevImgUrl = imgUrl
    if (!reducedMotion && changed && !imgUrl.isNullOrBlank()) {
      trackPop.snapTo(0.94f)
      trackPop.animateTo(1f, XmusicMotion.spatialSmooth())
    }
  }
  val coverScale by animateFloatAsState(
    targetValue = if (isPlaying || reducedMotion) 1f else 0.94f,
    animationSpec = XmusicMotion.spatialDefault(),
    label = "albumCardBreath",
  )
  Surface(
    shape = RoundedCornerShape(24.dp),
    color = scheme.surfaceContainerHigh,
    shadowElevation = 0.dp,
    modifier = modifier.graphicsLayer {
      val s = coverScale * trackPop.value
      scaleX = s
      scaleY = s
    },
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
private fun PortraitMiniLyricSection(
  trackId: String?,
  lyrics: List<LyricLine>,
  romaLyrics: Map<Int, String>,
  activeIndexFlow: StateFlow<Int>,
  showTranslation: Boolean,
  showRoma: Boolean,
  onTap: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val activeIndex by activeIndexFlow.collectAsStateWithLifecycle()
  val activeLine = lyrics.getOrNull(activeIndex)
  val primaryText = activeLine?.text?.takeIf { it.isNotBlank() }
    ?: stringResource(R.string.lyric__empty_title)
  val secondaryText = remember(lyrics, activeIndex, showTranslation, showRoma, romaLyrics) {
    val trans = if (showTranslation) activeLine?.extendedLyrics?.firstOrNull()?.takeIf { it.isNotBlank() } else null
    val roma = if (showRoma && activeLine != null) romaLyrics[activeLine.time]?.takeIf { it.isNotBlank() } else null
    val nextPreview = if (activeLine != null) {
      (1..3).firstNotNullOfOrNull { offset ->
        lyrics.getOrNull(activeIndex + offset)?.text?.takeIf { it.isNotBlank() }
      }
    } else null
    trans ?: roma ?: nextPreview
  }

  val miniLyricState = MiniLyricState(
    trackId = trackId,
    lyricIndex = activeIndex,
    primary = primaryText,
    secondary = secondaryText,
  )
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(54.dp)
      .clipToBounds()
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
      ) { onTap() }
      .padding(horizontal = XmusicSpacing.lg)
      .testTag("play_detail_mini_lyric"),
    contentAlignment = Alignment.Center,
  ) {
    AnimatedContent(
      targetState = miniLyricState,
      contentKey = { Triple(it.trackId, it.primary, it.secondary) },
      transitionSpec = {
        if (reducedMotion) {
          (fadeIn(tween(150)) togetherWith fadeOut(tween(110)))
            .using(SizeTransform(clip = true))
        } else {
          val backward = targetState.trackId == initialState.trackId &&
            targetState.lyricIndex >= 0 &&
            initialState.lyricIndex >= 0 &&
            targetState.lyricIndex < initialState.lyricIndex
          val dir = if (backward) -1 else 1
          (
            slideInVertically(
              animationSpec = tween(280, easing = FastOutSlowInEasing),
            ) { (it * 0.35f * dir).roundToInt() } +
              fadeIn(tween(240, delayMillis = 40))
            ) togetherWith (
            slideOutVertically(
              animationSpec = tween(220, easing = FastOutSlowInEasing),
            ) { -(it * 0.35f * dir).roundToInt() } +
              fadeOut(tween(180))
            ) using SizeTransform(clip = true)
        }
      },
      label = "miniLyricTransition",
    ) { lyr ->
      Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Text(
          text = lyr.primary,
          color = scheme.onSurface.copy(alpha = 0.76f),
          fontSize = 16.sp,
          fontWeight = FontWeight.Medium,
          textAlign = TextAlign.Center,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (!lyr.secondary.isNullOrBlank()) {
          Spacer(Modifier.height(3.dp))
          Text(
            text = lyr.secondary,
            color = scheme.onSurfaceVariant.copy(alpha = 0.52f),
            fontSize = 13.5.sp,
            fontWeight = XmusicSecondaryWeight,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SyncedLyricList(
  lyrics: List<LyricLine>,
  romaLyrics: Map<Int, String>,
  activeIndexFlow: StateFlow<Int>,
  showTranslation: Boolean,
  showRoma: Boolean,
  onSeekLine: (LyricLine) -> Unit,
  onLongPressLine: (LyricLine) -> Unit = {},
  verticalContentPadding: Dp = 80.dp,
  carMode: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val activeIndex by activeIndexFlow.collectAsStateWithLifecycle()
  val scheme = MaterialTheme.colorScheme
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val listState = rememberLazyListState()
  var isUserDragging by remember { mutableStateOf(false) }
  var isBrowsing by remember { mutableStateOf(false) }
  var hasSynced by remember(lyrics) { mutableStateOf(false) }

  LaunchedEffect(listState) {
    listState.interactionSource.interactions.collect { interaction ->
      when (interaction) {
        is DragInteraction.Start -> {
          isUserDragging = true
          isBrowsing = true
        }
        is DragInteraction.Stop, is DragInteraction.Cancel -> isUserDragging = false
      }
    }
  }
  LaunchedEffect(isUserDragging) {
    if (!isUserDragging && isBrowsing) {
      delay(LYRIC_BROWSE_HOLD_MS)
      isBrowsing = false
    }
  }

  LaunchedEffect(activeIndex, lyrics, isBrowsing) {
    if (activeIndex !in lyrics.indices || isBrowsing) return@LaunchedEffect
    if (listState.layoutInfo.totalItemsCount == 0) withFrameNanos {}
    val isVisible = listState.layoutInfo.visibleItemsInfo.any { it.index == activeIndex }
    if (!isVisible) {
      val roughOffset = -(listState.layoutInfo.viewportSize.height * LYRIC_ANCHOR_FRACTION * 0.7f).roundToInt()
      if (!hasSynced || reducedMotion) {
        listState.scrollToItem(activeIndex, roughOffset)
      } else {
        listState.animateScrollToItem(activeIndex, roughOffset)
      }
    }
    val layout = listState.layoutInfo
    val item = layout.visibleItemsInfo.firstOrNull { it.index == activeIndex } ?: return@LaunchedEffect
    val anchor = layout.viewportStartOffset + layout.viewportSize.height * LYRIC_ANCHOR_FRACTION
    val delta = item.offset + item.size / 2f - anchor
    if (!hasSynced || reducedMotion) {
      listState.scrollBy(delta)
    } else {
      listState.animateScrollBy(delta, XmusicMotion.lyricFocus())
    }
    hasSynced = true
  }

  if (lyrics.isEmpty()) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
      Text(
        text = stringResource(R.string.lyric__empty_title),
        color = scheme.onSurfaceVariant,
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
      )
    }
    return
  }

  LazyColumn(
    state = listState,
    modifier = modifier,
    contentPadding = PaddingValues(vertical = verticalContentPadding, horizontal = XmusicSpacing.xs),
    verticalArrangement = Arrangement.spacedBy(if (carMode) 10.dp else 6.dp),
  ) {
    itemsIndexed(
      items = lyrics,
      key = { idx, line -> "${line.time}_$idx" },
    ) { index, line ->
      SyncedLyricRow(
        line = line,
        roma = if (showRoma) romaLyrics[line.time] else null,
        showTranslation = showTranslation,
        distance = if (isBrowsing) LYRIC_DISTANCE_BROWSING else abs(index - activeIndex),
        active = index == activeIndex,
        carMode = carMode,
        reducedMotion = reducedMotion,
        onClick = { onSeekLine(line) },
        onLongClick = { onLongPressLine(line) },
      )
    }
  }
}

/** Feathers scrolling content into transparency over [fraction] of the height at both ends. */
private fun Modifier.verticalEdgeFade(fraction: Float): Modifier = this
  .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
  .drawWithContent {
    drawContent()
    drawRect(
      brush = Brush.verticalGradient(
        0f to Color.Transparent,
        fraction to Color.Black,
        1f - fraction to Color.Black,
        1f to Color.Transparent,
      ),
      blendMode = BlendMode.DstIn,
    )
  }

private const val LYRIC_BROWSE_HOLD_MS = 3_500L
private const val LYRIC_ANCHOR_FRACTION = 0.42f
private const val LYRIC_DISTANCE_BROWSING = -1

/** Focus falloff around the active line; while the user browses, every line stays readable. */
internal fun computeLyricLineAlpha(distance: Int): Float = when {
  distance == LYRIC_DISTANCE_BROWSING -> 0.82f
  distance <= 0 -> 1f
  distance == 1 -> 0.74f
  distance == 2 -> 0.60f
  distance == 3 -> 0.48f
  else -> 0.40f
}

/**
 * Text is laid out once at its focused size; focus changes only touch layer scale/alpha and a
 * draw-phase color, so lines never re-measure or re-wrap while the list is gliding.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SyncedLyricRow(
  line: LyricLine,
  roma: String?,
  showTranslation: Boolean,
  distance: Int,
  active: Boolean,
  carMode: Boolean,
  reducedMotion: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val floatSpec = if (reducedMotion) snap<Float>() else XmusicMotion.lyricFocus<Float>()
  val scale by animateFloatAsState(if (active) 1f else 0.82f, floatSpec, label = "lyricScale")
  val lineAlpha by animateFloatAsState(
    targetValue = if (active) 1f else computeLyricLineAlpha(distance),
    animationSpec = if (reducedMotion) snap() else tween(durationMillis = 320),
    label = "lyricAlpha",
  )
  val focus by animateFloatAsState(
    targetValue = if (active) 1f else 0f,
    animationSpec = if (reducedMotion) snap() else tween(durationMillis = 260),
    label = "lyricFocus",
  )
  val mainIdle = scheme.onSurfaceVariant
  val mainActive = scheme.primary
  val subActive = scheme.onSurface
  val centered = LocalTextStyle.current.merge(textAlign = TextAlign.Center, letterSpacing = 0.sp)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .graphicsLayer {
        scaleX = scale
        scaleY = scale
        alpha = lineAlpha.coerceIn(0f, 1f)
        compositingStrategy = CompositingStrategy.ModulateAlpha
      }
      .combinedClickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onClick,
        onLongClick = onLongClick,
      )
      .padding(vertical = if (carMode) 6.dp else 4.dp, horizontal = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    BasicText(
      text = line.text,
      style = centered.merge(
        fontSize = if (carMode) 25.sp else 21.sp,
        lineHeight = if (carMode) 34.sp else 29.sp,
        fontWeight = FontWeight.Bold,
      ),
      color = { lerp(mainIdle, mainActive, focus) },
    )
    val translation = if (showTranslation) line.extendedLyrics.firstOrNull() else null
    if (!translation.isNullOrBlank()) {
      Spacer(Modifier.height(3.dp))
      BasicText(
        text = translation,
        style = centered.merge(
          fontSize = if (carMode) 17.sp else 15.5.sp,
          lineHeight = if (carMode) 23.sp else 21.sp,
          fontWeight = XmusicSecondaryWeight,
        ),
        color = { lerp(mainIdle, subActive, focus).copy(alpha = 0.9f) },
      )
    }
    if (!roma.isNullOrBlank()) {
      Spacer(Modifier.height(2.dp))
      BasicText(
        text = roma,
        style = centered.merge(
          fontSize = if (carMode) 15.5.sp else 14.sp,
          lineHeight = if (carMode) 21.sp else 19.sp,
          fontWeight = XmusicSecondaryWeight,
        ),
        color = { lerp(mainIdle, subActive, focus).copy(alpha = 0.8f) },
      )
    }
  }
}

@Composable
private fun WingTransportButton(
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
private fun TogglePlayMorphButton(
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
private fun PlayDetailProgressBlock(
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
