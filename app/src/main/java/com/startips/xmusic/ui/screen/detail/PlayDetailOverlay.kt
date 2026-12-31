package com.startips.xmusic.ui.screen.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.ThumbDownOffAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.startips.xmusic.R
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.playback.PlaybackUiState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.startips.xmusic.ui.dialog.QualitySwitchSheet
import com.startips.xmusic.ui.dialog.resolveDetailedFormatSummary
import com.startips.xmusic.ui.dialog.resolveEffectivePlaybackQuality
import com.startips.xmusic.ui.components.list.sourceDisplayNameRes
import com.startips.xmusic.ui.components.m3e.AnimatedFavoriteIcon
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveIconButton
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.rememberBouncyClickState
import com.startips.xmusic.ui.components.m3e.FluidBackdrop
import com.startips.xmusic.ui.components.m3e.LocalXmusicSnackbar
import com.startips.xmusic.ui.components.m3e.PlayPauseGlowOverlay
import com.startips.xmusic.ui.components.m3e.rememberPlayPauseGlowController
import com.startips.xmusic.ui.components.m3e.XmusicGlass
import com.startips.xmusic.ui.theme.LocalCarMode
import com.startips.xmusic.ui.theme.LocalXmusicExtraColors
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.ui.theme.resolveHorizontalLayout
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.ui.view.SpectrumView
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.geometry.Size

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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun PlayDetailOverlay(
  state: PlaybackUiState,
  dynamicBg: Boolean,
  morph: PlayerMorphState,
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
    if (dismissOffsetPx.value != 0f) {
      if (detailReducedMotion) {
        dismissOffsetPx.snapTo(0f)
      } else {
        dismissOffsetPx.animateTo(0f, spring(dampingRatio = 1f, stiffness = 340f))
      }
    }
  }
  var artworkTarget by remember { mutableStateOf<ArtworkTarget?>(null) }
  val pageArtworkAlpha: () -> Float = { if (morph.isCoverInFlight) 0f else 1f }

  val rootCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
  val playCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
  val dragAreaCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
  val playGlowController = rememberPlayPauseGlowController()

  BoxWithConstraints(
    modifier = Modifier
      .fillMaxSize()
      .playerPageMorph(morph, dragPx = { dismissOffsetPx.value }, shapeRangePx = dismissShapeRangePx)
      .onPlaced { coords -> rootCoordsRef[0] = coords }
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
    BackHandler(enabled = isVisible && hasInnerBackTarget) {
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
          .fillMaxHeight(0.28f)
          .align(Alignment.BottomCenter)
          .background(
            Brush.verticalGradient(
              0.00f to Color.Transparent,
              0.35f to scheme.background.copy(alpha = 0.14f),
              0.70f to scheme.background.copy(alpha = 0.44f),
              1.00f to scheme.background.copy(alpha = 0.70f),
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

    val chrome = Modifier.playerPageChrome(morph)
    val onArtworkPlaced: (LayoutCoordinates, Boolean) -> Unit = { coords, feathered ->
      val root = rootCoordsRef[0]
      if (root != null && root.isAttached && !pagerState.isScrollInProgress) {
        val next = ArtworkTarget(
          bounds = root.localBoundingBoxOf(coords, clipBounds = false),
          cornerRadius = if (feathered) 0.dp else 24.dp,
          feathered = feathered,
        )
        if (artworkTarget != next) artworkTarget = next
      }
    }

    val timerActive by remember {
      AppGraph.playbackManager.sleepTimerRemainingSec.map { it != null }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = AppGraph.playbackManager.sleepTimerRemainingSec.value != null)
    val artworkActive = state.isPlaying || state.isLoadingUrl || state.isSwitchingQuality
    val flyingTarget = artworkTarget
    val coverUrl = track?.img
    if (!detailReducedMotion && flyingTarget != null && !coverUrl.isNullOrBlank() && !isLyricsPage) {
      FlyingCover(
        morph = morph,
        target = flyingTarget,
        imgUrl = coverUrl,
        dragPx = { dismissOffsetPx.value },
        shapeRangePx = dismissShapeRangePx,
        pageSize = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()),
        restScale = if (flyingTarget.feathered) 1f else computeAlbumCardScale(artworkActive, false),
        imageRestScale = if (flyingTarget.feathered) computeFadeArtworkScale(artworkActive, false) else 1f,
      )
    }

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
      val shortCarStage = screenHeight < 400.dp
      Row(
        modifier = chrome
          .fillMaxSize()
          .padding(
            start = landscapeStartPad.coerceAtLeast(20.dp),
            end = landscapeEndPad.coerceAtLeast(20.dp),
            top = statusBarTop + 10.dp,
            bottom = bottomPadding + if (shortCarStage) 0.dp else 4.dp,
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
            val coverSize = if (shortCarStage) 56.dp else (screenHeight * 0.24f).coerceIn(84.dp, 120.dp)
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
                layerAlpha = pageArtworkAlpha,
                modifier = Modifier
                  .size(coverSize)
                  .onPlaced { onArtworkPlaced(it, false) },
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
                layerAlpha = pageArtworkAlpha,
                modifier = Modifier
                  .size(coverSize)
                  .onPlaced { onArtworkPlaced(it, false) },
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
            progressAndTransportSection(Modifier, shortCarStage, useLargeCarTransport)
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
        modifier = chrome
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
            layerAlpha = pageArtworkAlpha,
            modifier = Modifier
              .size(coverSize)
              .onPlaced { onArtworkPlaced(it, false) },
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
        modifier = chrome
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
        modifier = chrome
          .align(Alignment.TopEnd)
          .padding(end = landscapeEndPad, top = statusBarTop + 4.dp)
          .testTag("play_detail_settings_btn"),
      )
    } else {
      Column(
        modifier = chrome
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
                    .onPlaced { coords -> dragAreaCoordsRef[0] = coords }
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
                          // Window coordinates: the page itself moves under the finger.
                          fun windowY(position: Offset): Float =
                            dragAreaCoordsRef[0]?.takeIf { it.isAttached }?.localToWindow(position)?.y ?: position.y
                          val originY = windowY(slopChange.position) - totalDy
                          scope.launch { dismissOffsetPx.snapTo(totalDy) }
                          val completed = verticalDrag(slopChange.id) { change ->
                            val fingerY = windowY(change.position) - originY
                            velocityTracker.addPosition(change.uptimeMillis, Offset(0f, fingerY))
                            totalDy = fingerY.coerceAtLeast(0f)
                            change.consume()
                            val target = totalDy
                            scope.launch { dismissOffsetPx.snapTo(target) }
                          }
                          val velocityY = velocityTracker.calculateVelocity().y
                          if (completed && shouldDismissPlayDetail(totalDy, velocityY, dismissThresholdPx, dismissFlingMinDragPx, dismissFlingVelocityPx)) {
                            haptics.perform(HapticType.LIGHT)
                            morph.releaseVelocity = -velocityY.coerceAtLeast(0f) / rootHeightPx
                            latestOnDismiss()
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
                    layerAlpha = pageArtworkAlpha,
                    modifier = Modifier
                      .fillMaxSize()
                      .onPlaced { onArtworkPlaced(it, true) },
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
        modifier = chrome
          .fillMaxWidth()
          .height(statusBarTop + 92.dp)
          .align(Alignment.TopCenter)
          .background(
            Brush.verticalGradient(
              0.00f to scheme.background.copy(alpha = 0.68f),
              0.46f to scheme.background.copy(alpha = 0.40f),
              0.76f to scheme.background.copy(alpha = 0.12f),
              1.00f to Color.Transparent,
            ),
          ),
      )
      topBarRow(
        chrome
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

    if (showPlaySettingsSheet) {
      PlaySettingsSheet(
        track = track,
        isDownloaded = isDownloaded,
        visualizerMode = visualizerMode,
        showTranslation = showTranslation,
        showRoma = showRoma,
        onDismiss = { showPlaySettingsSheet = false },
        onOpenEqualizer = onOpenEqualizer,
        onOpenSleepTimer = onOpenSleepTimer,
        onSelectVisualizerMode = onSelectVisualizerMode,
        onToggleShowTranslation = onToggleShowTranslation,
        onToggleShowRoma = onToggleShowRoma,
        onOpenLyricPoster = onOpenLyricPoster,
        onDownloadTrack = onDownloadTrack,
        onSwitchTrackSource = onSwitchTrackSource,
        onEditTrackTags = onEditTrackTags,
      )
    }

    if (showQueueSheet) {
      PlayQueueSheet(
        state = state,
        favoriteIds = favoriteIds,
        onDismiss = { showQueueSheet = false },
        onToggleTrackFavorite = onToggleTrackFavorite,
        onPlayQueueIndex = onPlayQueueIndex,
        onPlayLaterIndex = onPlayLaterIndex,
        onRemovePlayLater = onRemovePlayLater,
        onClearPlayLater = onClearPlayLater,
      )
    }
  }
}
