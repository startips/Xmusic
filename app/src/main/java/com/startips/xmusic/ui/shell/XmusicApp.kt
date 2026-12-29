package com.startips.xmusic.ui.shell

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.verticalDrag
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
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Leaderboard
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import com.startips.xmusic.ui.components.m3e.XmusicFilledTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.PendingExternalImport
import com.startips.xmusic.core.AppLanguage
import com.startips.xmusic.core.LocaleManager
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import com.startips.xmusic.playback.PlaybackNotice
import com.startips.xmusic.playback.PlaybackProgressState
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.data.storage.CacheManagerRepository
import com.startips.xmusic.data.storage.ThemeMode
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.storage.UserPlaylistInfo
import com.startips.xmusic.data.storage.fetchOnlinePlaylistTracks
import com.startips.xmusic.ui.components.m3e.AnimatedFavoriteIcon
import com.startips.xmusic.ui.components.m3e.AnimatedPlayPauseIcon
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonGroup
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveGroupOption
import com.startips.xmusic.ui.components.m3e.ExpressiveIconButton
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.rememberBouncyClickState
import com.startips.xmusic.ui.components.m3e.ExpressiveSwitch
import com.startips.xmusic.ui.components.m3e.FluidBackdrop
import com.startips.xmusic.ui.components.m3e.LocalXmusicHazeState
import com.startips.xmusic.ui.components.m3e.LocalXmusicSnackbar
import com.startips.xmusic.ui.components.m3e.PlayPauseGlowOverlay
import com.startips.xmusic.ui.components.m3e.rememberPlayPauseGlowController
import com.startips.xmusic.ui.components.m3e.SegmentedCardGroup
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicDialog
import com.startips.xmusic.ui.components.m3e.XmusicFrostedSurface
import com.startips.xmusic.ui.components.m3e.XmusicGlass
import com.startips.xmusic.ui.components.m3e.XmusicSnackbarController
import com.startips.xmusic.ui.components.m3e.XmusicSnackbarHost
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import com.startips.xmusic.ui.components.m3e.computeElasticDragOffset
import com.startips.xmusic.ui.components.m3e.NAV_DOCK_HOLD_DELAY_MS
import com.startips.xmusic.ui.components.m3e.computeNavDockShadowDp
import com.startips.xmusic.ui.components.m3e.rememberJellySpan
import com.startips.xmusic.ui.components.m3e.rememberNavDockScale
import com.startips.xmusic.ui.components.m3e.resolveScrubIndex
import com.startips.xmusic.ui.components.player.MiniWavyProgressBar
import com.startips.xmusic.ui.dialog.AddToPlaylistSheet
import com.startips.xmusic.ui.dialog.BackupSyncSheet
import com.startips.xmusic.ui.dialog.CommentsSheet
import com.startips.xmusic.ui.dialog.EqualizerSheet
import com.startips.xmusic.ui.dialog.ListeningStatsSheet
import com.startips.xmusic.ui.dialog.LocalTagEditorSheet
import com.startips.xmusic.ui.dialog.LyricPosterSheet
import com.startips.xmusic.ui.dialog.RuntimeLogSheet
import com.startips.xmusic.ui.dialog.AboutSheet
import com.startips.xmusic.ui.dialog.SettingsSheetContent
import com.startips.xmusic.ui.dialog.SleepTimerSheet
import com.startips.xmusic.ui.dialog.TrackActionSheet
import com.startips.xmusic.ui.dialog.UpdateSheet
import com.startips.xmusic.ui.screen.detail.PlayDetailOverlay
import com.startips.xmusic.ui.screen.home.LeaderboardScreen
import com.startips.xmusic.ui.screen.home.MyLibraryScreen
import com.startips.xmusic.ui.screen.home.SearchScreen
import com.startips.xmusic.ui.screen.home.SongListScreen
import com.startips.xmusic.ui.theme.HomeHeaderMetrics
import com.startips.xmusic.ui.theme.LocalHomeBottomInset
import com.startips.xmusic.ui.theme.LocalXmusicExtraColors
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.SyncDialogSystemBars
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.ui.theme.XmusicTheme
import com.startips.xmusic.ui.theme.XmusicThemeSeeds
import com.startips.xmusic.ui.theme.resolveHorizontalLayout
import com.startips.xmusic.core.util.BatteryOptimizationUtil
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.widget.XmusicCapsuleWidgetProvider
import com.startips.xmusic.widget.XmusicCardWidgetProvider
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private data class PlaylistPickRequest(
  val tracks: List<MusicTrack>,
  val moveFromListId: String?,
)

enum class HomeTab(
  val tag: String,
  @param:StringRes val labelRes: Int,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
) {
  SEARCH("nav_search", R.string.nav_search, Icons.Rounded.Search, Icons.Outlined.Search),
  SONGLIST("nav_songlist", R.string.nav_songlist, Icons.Rounded.Album, Icons.Outlined.Album),
  TOP("nav_top", R.string.nav_top, Icons.Rounded.Leaderboard, Icons.Outlined.Leaderboard),
  LOVE("nav_love", R.string.nav_love, Icons.Rounded.Favorite, Icons.Outlined.FavoriteBorder),
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable
fun XmusicApp() {
  val settings by AppGraph.settingsRepository.settings.collectAsStateWithLifecycle()
  val playbackState by AppGraph.playbackManager.state.collectAsStateWithLifecycle()
  val favoriteIds by AppGraph.playlistRepository.favoriteIds.collectAsStateWithLifecycle()
  val downloadedIds by AppGraph.playlistRepository.downloadedTrackIds.collectAsStateWithLifecycle()
  val userPlaylists by AppGraph.playlistRepository.userPlaylists.collectAsStateWithLifecycle()
  val selectedListId by AppGraph.playlistRepository.selectedListId.collectAsStateWithLifecycle()
  val playlistCounts by AppGraph.playlistRepository.playlistCounts.collectAsStateWithLifecycle()
  val updateState by AppGraph.appUpdateRepository.state.collectAsStateWithLifecycle()

  var activeTab by rememberSaveable { mutableStateOf(HomeTab.SEARCH) }
  var showSettingsSheet by rememberSaveable { mutableStateOf(false) }
  var showPlayDetail by rememberSaveable { mutableStateOf(false) }
  var actionTrack by remember { mutableStateOf<MusicTrack?>(null) }
  var commentsTrack by remember { mutableStateOf<MusicTrack?>(null) }
  var showSleepTimerSheet by rememberSaveable { mutableStateOf(false) }
  var pendingPlaylistRequest by remember { mutableStateOf<PlaylistPickRequest?>(null) }
  var tagEditorTrack by remember { mutableStateOf<MusicTrack?>(null) }
  var pendingDeleteDownloadedTrack by remember { mutableStateOf<MusicTrack?>(null) }
  var showEqualizerSheet by rememberSaveable { mutableStateOf(false) }
  var showLyricPosterSheet by rememberSaveable { mutableStateOf(false) }
  var showStatsSheet by rememberSaveable { mutableStateOf(false) }
  var showBackupSyncSheet by rememberSaveable { mutableStateOf(false) }
  var showUpdateSheet by rememberSaveable { mutableStateOf(false) }
  var showRuntimeLogSheet by rememberSaveable { mutableStateOf(false) }
  var showAboutSheet by rememberSaveable { mutableStateOf(false) }

  val latestUpdateChannel by rememberUpdatedState(settings.updateChannel)
  LaunchedEffect(settings.updateChannel) {
    // Delay slightly after cold launch so UI first-frame & playback restore finish first,
    // and coalesce with SettingsRepository's async hydration if updateChannel updates quickly.
    delay(2_500L)
    AppGraph.appUpdateRepository.startCheckForUpdatesIfStale(
      channel = settings.updateChannel,
      silent = true,
    )
  }
  val appLifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(appLifecycleOwner) {
    var firstStartHandled = false
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_START) {
        if (firstStartHandled) {
          AppGraph.appUpdateRepository.startCheckForUpdatesIfStale(
            channel = latestUpdateChannel,
            silent = true,
          )
        } else {
          firstStartHandled = true
        }
      }
    }
    appLifecycleOwner.lifecycle.addObserver(observer)
    onDispose { appLifecycleOwner.lifecycle.removeObserver(observer) }
  }

  XmusicTheme(
    settings = settings,
    coverSeedColor = playbackState.coverSeedColor,
  ) {
    val scheme = MaterialTheme.colorScheme
    val appContext = LocalContext.current
    val resources = LocalResources.current
    val snackbarScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarController = remember(snackbarHostState, snackbarScope) {
      XmusicSnackbarController(snackbarHostState, snackbarScope)
    }
    val currentResources by rememberUpdatedState(resources)
    LaunchedEffect(snackbarController) {
      AppGraph.playbackManager.notices.collect { notice ->
        val msg = when (notice) {
          is PlaybackNotice.AutoSkipping -> currentResources.getString(
            R.string.playback_auto_skipping_snackbar,
            notice.trackName,
          )
          is PlaybackNotice.AutoSkipStopped -> currentResources.getString(
            R.string.playback_auto_skip_stopped_snackbar,
          )
        }
        snackbarController.show(msg)
      }
    }
    CompositionLocalProvider(LocalXmusicSnackbar provides snackbarController) {
    val homeRootCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val homePlayCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val homePlayGlowController = rememberPlayPauseGlowController()
    val homeReducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
    val homeIsDarkTheme = LocalXmusicExtraColors.current.isDark
    val homePlayHaloColor = remember(settings.dynamicCoverColor, playbackState.coverPaletteColors, scheme.primary) {
      if (settings.dynamicCoverColor) {
        playbackState.coverPaletteColors?.getOrNull(0)?.let { lerp(scheme.primary, it, 0.35f) } ?: scheme.primary
      } else {
        scheme.primary
      }
    }
    val onHomeTogglePlay: () -> Unit = {
      if (!homeReducedMotion && !showPlayDetail) {
        homePlayGlowController.emitFromCoordinates(
          rootCoords = homeRootCoordsRef[0],
          buttonCoords = homePlayCoordsRef[0],
          color = homePlayHaloColor,
        )
      }
      AppGraph.playbackManager.togglePlayPause()
    }

    BoxWithConstraints(
      modifier = Modifier
        .fillMaxSize()
        .onPlaced { coords -> homeRootCoordsRef[0] = coords }
        .background(scheme.background)
        .semantics { testTagsAsResourceId = true },
    ) {
      val isHorizontal = resolveHorizontalLayout(maxWidth.value, maxHeight.value, settings.carMode)
      val isCarLayout = settings.carMode && isHorizontal

      val homeTabSlot = remember {
        movableContentOf<Modifier, Boolean> { contentMod, horizontal ->
          HomeTabContent(
            activeTab = activeTab,
            isHorizontal = horizontal,
            playbackState = playbackState,
            selectedListId = selectedListId,
            userPlaylists = userPlaylists,
            playlistCounts = playlistCounts,
            favoriteIds = favoriteIds,
            downloadedIds = downloadedIds,
            builtinTileOrder = settings.builtinTileOrder,
            onOpenTrackActions = { track -> actionTrack = track },
            onBatchAddToPlaylist = { list ->
              pendingPlaylistRequest = PlaylistPickRequest(list, moveFromListId = null)
            },
            onBatchMoveToPlaylist = { list ->
              pendingPlaylistRequest = PlaylistPickRequest(list, moveFromListId = selectedListId)
            },
            onOpenStats = { showStatsSheet = true },
            onTogglePrivateRadioPlay = {
              AppGraph.playbackManager.togglePrivateRadio()
            },
            modifier = contentMod,
          )
        }
      }

      // FluidBackdrop stays outside hazeSource so its AGSL AndroidView never triggers
      // per-frame full-screen offscreen layer captures; translucent frosted chrome
      // naturally lets the soft fluid glow shine through beneath blurred Compose content.
      FluidBackdrop(
        enabled = settings.dynamicBg,
        playing = playbackState.isPlaying,
        occluded = showSettingsSheet || showPlayDetail,
        coverPaletteColors = if (settings.dynamicCoverColor) playbackState.coverPaletteColors else null,
        modifier = Modifier.fillMaxSize(),
      )

      if (isHorizontal) {
        PlayPauseGlowOverlay(
          controller = homePlayGlowController,
          isDarkTheme = homeIsDarkTheme,
          modifier = Modifier.fillMaxSize(),
        )
      }

      val hazeState = rememberHazeState()
      val realtimeBlur = XmusicGlass.isRealtimeBlurEnabled()
      val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
      val bottomOverlayInset = if (isHorizontal) 0.dp else 150.dp + navBottom

      CompositionLocalProvider(
        LocalHomeBottomInset provides bottomOverlayInset,
        LocalXmusicHazeState provides if (isHorizontal) null else hazeState,
      ) {
        if (isHorizontal) {
          val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
          val layoutDirection = LocalLayoutDirection.current
          val startInset = safeInsets.calculateStartPadding(layoutDirection)
          val endInset = safeInsets.calculateEndPadding(layoutDirection)
          Row(modifier = Modifier.fillMaxSize()) {
            FloatingNavRail(
              activeTab = activeTab,
              onSelectTab = { activeTab = it },
              topInset = safeInsets.calculateTopPadding(),
              bottomInset = navBottom,
              startInset = startInset,
              carMode = isCarLayout,
              hasActiveTrack = playbackState.currentTrack != null,
              currentTrackImg = playbackState.currentTrack?.img,
              isPlaying = playbackState.isPlaying,
              hasUpdate = updateState.hasUpdate,
              onOpenPlayDetail = {
                if (playbackState.currentTrack != null) showPlayDetail = true
              },
              onOpenSettings = { showSettingsSheet = true },
            )
            Column(
              modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(end = endInset),
            ) {
              HomeTopBar(
                activeTab = activeTab,
                isHorizontal = true,
                carMode = isCarLayout,
                carUiScalePercent = settings.carUiScalePercent,
                hasUpdate = updateState.hasUpdate,
                onOpenSettings = { showSettingsSheet = true },
              )
              homeTabSlot(Modifier.weight(1f).fillMaxWidth(), true)
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(top = 6.dp, bottom = (if (isCarLayout) 12.dp else 10.dp) + navBottom),
              ) {
                FloatingPlayerBar(
                  state = playbackState,
                  isFavorite = playbackState.currentTrack?.id in favoriteIds,
                  isHorizontal = true,
                  carMode = isCarLayout,
                  visualizerMode = settings.visualizerMode,
                  dynamicCoverColor = settings.dynamicCoverColor,
                  occluded = showPlayDetail || showSettingsSheet,
                  onOpenDetail = { showPlayDetail = true },
                  onTogglePlay = onHomeTogglePlay,
                  onPlayButtonPlaced = { coords -> homePlayCoordsRef[0] = coords },
                  onPrev = { AppGraph.playbackManager.playPrevious() },
                  onNext = { AppGraph.playbackManager.playNext() },
                  onToggleFavorite = { AppGraph.playbackManager.toggleCurrentFavorite() },
                  onAddToPlaylist = {
                    playbackState.currentTrack?.let { t ->
                      pendingPlaylistRequest = PlaylistPickRequest(listOf(t), moveFromListId = null)
                    }
                  },
                )
              }
            }
          }
        } else {
          Box(modifier = Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            var bottomDockHeightPx by remember { mutableIntStateOf(0) }
            Column(
              modifier = Modifier
                .fillMaxSize()
                .then(if (realtimeBlur) Modifier.hazeSource(state = hazeState) else Modifier),
            ) {
              HomeTopBar(
                activeTab = activeTab,
                isHorizontal = false,
                hasUpdate = updateState.hasUpdate,
                onOpenSettings = { showSettingsSheet = true },
              )
              homeTabSlot(Modifier.weight(1f).fillMaxWidth(), false)
            }
            val scrimHeightDp = if (bottomDockHeightPx > 0) {
              with(density) { bottomDockHeightPx.toDp() } + 14.dp
            } else {
              bottomOverlayInset + 14.dp
            }
            Box(
              modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(scrimHeightDp)
                .background(
                  if (realtimeBlur) {
                    Brush.verticalGradient(
                      0f to Color.Transparent,
                      0.42f to scheme.background.copy(alpha = 0.34f),
                      0.80f to scheme.background.copy(alpha = 0.72f),
                      1f to scheme.background.copy(alpha = 0.92f),
                    )
                  } else {
                    Brush.verticalGradient(
                      0f to Color.Transparent,
                      0.38f to scheme.background.copy(alpha = 0.54f),
                      0.78f to scheme.background.copy(alpha = 0.88f),
                      1f to scheme.background.copy(alpha = 0.96f),
                    )
                  },
                ),
            )
            PlayPauseGlowOverlay(
              controller = homePlayGlowController,
              isDarkTheme = homeIsDarkTheme,
              modifier = Modifier.fillMaxSize(),
            )
            Column(
              modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged { bottomDockHeightPx = it.height }
                .pointerInput(Unit) {
                  awaitEachGesture {
                    awaitFirstDown(
                      requireUnconsumed = false,
                      pass = androidx.compose.ui.input.pointer.PointerEventPass.Final,
                    )
                    do {
                      val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final)
                      event.changes.forEach { change ->
                        if (!change.isConsumed) change.consume()
                      }
                    } while (event.changes.any { it.pressed })
                  }
                }
                .padding(bottom = 10.dp + navBottom),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              FloatingPlayerBar(
                state = playbackState,
                isFavorite = playbackState.currentTrack?.id in favoriteIds,
                isHorizontal = false,
                visualizerMode = settings.visualizerMode,
                dynamicCoverColor = settings.dynamicCoverColor,
                occluded = showPlayDetail || showSettingsSheet,
                onOpenDetail = { showPlayDetail = true },
                onTogglePlay = onHomeTogglePlay,
                onPlayButtonPlaced = { coords -> homePlayCoordsRef[0] = coords },
                onPrev = { AppGraph.playbackManager.playPrevious() },
                onNext = { AppGraph.playbackManager.playNext() },
                onToggleFavorite = { AppGraph.playbackManager.toggleCurrentFavorite() },
                onAddToPlaylist = {
                  playbackState.currentTrack?.let { t ->
                    pendingPlaylistRequest = PlaylistPickRequest(listOf(t), moveFromListId = null)
                  }
                },
              )
              BottomNavBar(
                activeTab = activeTab,
                onSelectTab = { activeTab = it },
              )
            }
          }
        }
      }

      val overlayReducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
      AnimatedVisibility(
        visible = showPlayDetail,
        enter = if (overlayReducedMotion) {
          fadeIn(tween(150))
        } else {
          slideInVertically(
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 360f),
            initialOffsetY = { (it * 0.42f).roundToInt() },
          ) + fadeIn(
            animationSpec = tween(durationMillis = 200, delayMillis = 20),
          ) + scaleIn(
            initialScale = 0.95f,
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 360f),
          )
        },
        exit = if (overlayReducedMotion) {
          fadeOut(tween(120))
        } else {
          slideOutVertically(
            animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f),
            targetOffsetY = { (it * 0.35f).roundToInt() },
          ) + fadeOut(
            animationSpec = tween(durationMillis = 160),
          )
        },
      ) {
        PlayDetailOverlay(
          state = playbackState,
          isVisible = showPlayDetail,
          dynamicBg = settings.dynamicBg,
          dynamicCoverColor = settings.dynamicCoverColor,
          showTranslation = settings.showLyricTranslation,
          showRoma = settings.showLyricRoma,
          visualizerMode = settings.visualizerMode,
          preferredQuality = settings.playQuality,
          isFavorite = playbackState.currentTrack?.id in favoriteIds,
          isDownloaded = playbackState.currentTrack?.id in downloadedIds,
          favoriteIds = favoriteIds,
          onToggleTrackFavorite = { t -> AppGraph.playlistRepository.toggleFavorite(t) },
          onDismiss = { showPlayDetail = false },
          onTogglePlayPause = { AppGraph.playbackManager.togglePlayPause() },
          onPrev = { AppGraph.playbackManager.playPrevious() },
          onNext = { AppGraph.playbackManager.playNext() },
          onSeekTo = { sec -> AppGraph.playbackManager.seekTo(sec) },
          onCyclePlayMode = { AppGraph.playbackManager.cyclePlayMode() },
          onToggleFavorite = { AppGraph.playbackManager.toggleCurrentFavorite() },
          onAddToPlaylist = {
            playbackState.currentTrack?.let { t ->
              pendingPlaylistRequest = PlaylistPickRequest(listOf(t), moveFromListId = null)
            }
          },
          onPlayQueueIndex = { idx -> AppGraph.playbackManager.playFromQueueIndex(idx) },
          onPlayLaterIndex = { idx -> AppGraph.playbackManager.playFromPlayLaterIndex(idx) },
          onRemovePlayLater = { trackId -> AppGraph.playbackManager.removeFromPlayLater(trackId) },
          onClearPlayLater = { AppGraph.playbackManager.clearPlayLater() },
          onSelectQuality = { q -> AppGraph.playbackManager.switchPlayQuality(q) },
          onOpenComments = { commentsTrack = playbackState.currentTrack },
          onOpenSleepTimer = { showSleepTimerSheet = true },
          onOpenEqualizer = { showEqualizerSheet = true },
          onOpenLyricPoster = { showLyricPosterSheet = true },
          onCycleVisualizerMode = {
            val order = listOf("off", "ambient", "bars", "ribbon")
            val nextIdx = (order.indexOf(settings.visualizerMode) + 1) % order.size
            AppGraph.settingsRepository.update { it.copy(visualizerMode = order[nextIdx]) }
          },
          onSelectVisualizerMode = { mode ->
            AppGraph.settingsRepository.update { it.copy(visualizerMode = mode) }
          },
          onToggleShowTranslation = { enabled ->
            AppGraph.settingsRepository.update { it.copy(showLyricTranslation = enabled) }
          },
          onToggleShowRoma = { enabled ->
            AppGraph.settingsRepository.update { it.copy(showLyricRoma = enabled) }
          },
          onDownloadTrack = { t -> AppGraph.trackDownloadManager.enqueueDownload(t) },
          onSwitchTrackSource = { orig, alt -> AppGraph.playbackManager.switchTrackSource(orig, alt) },
          onEditTrackTags = { t -> tagEditorTrack = t },
          onOpenSettings = { showSettingsSheet = true },
          onDislikeRadioTrack = {
            val disliked = AppGraph.playbackManager.dislikeRadioTrack()
            if (disliked != null) {
              snackbarController.show(
                message = resources.getString(R.string.radio_disliked_snackbar, disliked.name),
                actionLabel = resources.getString(R.string.radio_undo_action),
                onAction = {
                  AppGraph.tasteProfileRepository.removeDislike(disliked.trackId, disliked.titleKey)
                },
              )
            }
          },
        )
      }

      if (showSettingsSheet) {
        XmusicBottomSheet(
          onDismissRequest = { showSettingsSheet = false },
        ) { sheetScope ->
          SettingsSheetContent(
            settings = settings,
            onOpenEqualizer = {
              showEqualizerSheet = true
            },
            onOpenBackupSync = {
              showBackupSyncSheet = true
            },
            onOpenUpdate = {
              showUpdateSheet = true
            },
            onOpenRuntimeLog = {
              showRuntimeLogSheet = true
            },
            onOpenAbout = {
              showAboutSheet = true
            },
            onClose = { sheetScope.dismiss() },
          )
        }
      }

      val activeActionTrack = actionTrack
      if (activeActionTrack != null) {
        TrackActionSheet(
          track = activeActionTrack,
          isFavorite = activeActionTrack.id in favoriteIds,
          isDownloaded = activeActionTrack.id in downloadedIds,
          activePlaylistId = if (!showPlayDetail && activeTab == HomeTab.LOVE) selectedListId else null,
          onPlayNext = { t ->
            AppGraph.playbackManager.enqueueNext(t)
            snackbarController.show(resources.getString(R.string.queue_added_next))
          },
          onToggleFavorite = { t -> AppGraph.playlistRepository.toggleFavorite(t) },
          onOpenComments = { t ->
            actionTrack = null
            commentsTrack = t
          },
          onSwitchSource = { orig, alt -> AppGraph.playbackManager.switchTrackSource(orig, alt) },
          onAddToPlaylist = { t ->
            actionTrack = null
            pendingPlaylistRequest = PlaylistPickRequest(listOf(t), moveFromListId = null)
          },
          onDownload = { t -> AppGraph.trackDownloadManager.enqueueDownload(t) },
          onEditTags = { t ->
            actionTrack = null
            tagEditorTrack = t
          },
          onMoveTrackOrder = { t, delta ->
            AppGraph.playlistRepository.moveTrackOrder(selectedListId, t.id, delta)
          },
          onRemoveFromPlaylist = { t ->
            if (selectedListId == PlaylistRepository.LIST_ID_DOWNLOAD) {
              pendingDeleteDownloadedTrack = t
            } else {
              AppGraph.playlistRepository.removeTracksFromPlaylist(selectedListId, listOf(t.id))
            }
          },
          onDismiss = { actionTrack = null },
        )
      }

      val activeDeleteDownloadedTrack = pendingDeleteDownloadedTrack
      if (activeDeleteDownloadedTrack != null) {
        XmusicDialog(
          onDismissRequest = { pendingDeleteDownloadedTrack = null },
          title = stringResource(R.string.library_download_delete_title),
          icon = Icons.Rounded.DeleteOutline,
          confirmText = stringResource(R.string.common_delete),
          confirmTestTag = "download_delete_confirm",
          isDestructive = true,
          onConfirm = {
            AppGraph.trackDownloadManager.deleteDownloadedTracks(listOf(activeDeleteDownloadedTrack))
            pendingDeleteDownloadedTrack = null
            snackbarController.show(
              resources.getString(R.string.library_download_deleted_single, activeDeleteDownloadedTrack.name),
            )
          },
          dismissText = stringResource(R.string.common_cancel),
        ) {
          Text(
            text = stringResource(R.string.library_download_delete_single_confirm, activeDeleteDownloadedTrack.name),
          )
        }
      }

      val pendingImport by AppGraph.pendingExternalImport.collectAsStateWithLifecycle()
      val activeExternalImport = pendingImport
      if (activeExternalImport != null) {
        val titleText = when (activeExternalImport) {
          is PendingExternalImport.RemoteScript,
          is PendingExternalImport.LocalScript -> stringResource(R.string.external_import_script_title)
          is PendingExternalImport.FullBackup -> stringResource(R.string.external_import_backup_title)
        }
        val bodyText = when (activeExternalImport) {
          is PendingExternalImport.RemoteScript -> stringResource(
            R.string.external_import_remote_script_msg,
            activeExternalImport.url,
          )
          is PendingExternalImport.LocalScript -> stringResource(
            R.string.external_import_local_script_msg,
            activeExternalImport.metaName.ifBlank { activeExternalImport.displayName },
            activeExternalImport.metaAuthor.ifBlank { "-" },
          )
          is PendingExternalImport.FullBackup -> stringResource(
            R.string.external_import_backup_msg,
            activeExternalImport.displayName,
          )
        }
        val isDestructiveImport = activeExternalImport is PendingExternalImport.FullBackup
        XmusicDialog(
          onDismissRequest = { AppGraph.pendingExternalImport.value = null },
          title = titleText,
          confirmText = stringResource(R.string.common_confirm),
          isDestructive = isDestructiveImport,
          onConfirm = {
            val req = activeExternalImport
            AppGraph.pendingExternalImport.value = null
            val importEnabledTpl = resources.getString(R.string.user_api_import_and_enabled_tip)
            val backupRestoredMsg = resources.getString(R.string.settings_backup_full_restored)
            val importFailedMsg = resources.getString(R.string.list_import_tip__failed)
            AppGraph.appScope.launch(Dispatchers.IO) {
              val toastMsg = try {
                when (req) {
                  is PendingExternalImport.RemoteScript -> {
                    val info = AppGraph.userApiRepository.importFromUrl(req.url)
                    importEnabledTpl.replace("{name}", info.name)
                  }
                  is PendingExternalImport.LocalScript -> {
                    val info = AppGraph.userApiRepository.importFromScript(req.scriptText)
                    importEnabledTpl.replace("{name}", info.name)
                  }
                  is PendingExternalImport.FullBackup -> {
                    AppGraph.backupRepository.restoreAllBackupJson(req.rawJson)
                    backupRestoredMsg
                  }
                }
              } catch (e: Exception) {
                e.message ?: importFailedMsg
              }
              withContext(Dispatchers.Main) {
                snackbarController.show(toastMsg)
              }
            }
          },
          dismissText = stringResource(R.string.common_cancel),
        ) {
          Text(text = bodyText)
        }
      }

      val activeCommentsTrack = commentsTrack
      if (activeCommentsTrack != null) {
        CommentsSheet(
          track = activeCommentsTrack,
          onDismiss = { commentsTrack = null },
        )
      }

      if (showSleepTimerSheet) {
        val timerRemainingSec by AppGraph.playbackManager.sleepTimerRemainingSec.collectAsStateWithLifecycle()
        SleepTimerSheet(
          remainingSec = timerRemainingSec,
          selectedPresetMinutes = playbackState.sleepTimerTotalMinutes,
          waitTrackEnd = playbackState.sleepTimerWaitTrackEnd,
          onStartTimer = { mins, waitEnd -> AppGraph.playbackManager.startSleepTimer(mins, waitEnd) },
          onToggleWaitTrackEnd = { AppGraph.playbackManager.setSleepTimerWaitTrackEnd(it) },
          onCancelTimer = { AppGraph.playbackManager.cancelSleepTimer() },
          onDismiss = { showSleepTimerSheet = false },
        )
      }

      val playlistReq = pendingPlaylistRequest
      if (playlistReq != null) {
        AddToPlaylistSheet(
          trackCount = playlistReq.tracks.size,
          isMoveMode = playlistReq.moveFromListId != null,
          excludePlaylistId = playlistReq.moveFromListId,
          userPlaylists = userPlaylists,
          playlistCounts = playlistCounts,
          onCreatePlaylistAndSelect = { name ->
            val created = AppGraph.playlistRepository.createUserPlaylist(name)
            val fromId = playlistReq.moveFromListId
            if (fromId != null) {
              AppGraph.playlistRepository.moveTracksBetweenPlaylists(fromId, created.id, playlistReq.tracks)
            } else {
              AppGraph.playlistRepository.addTracksToPlaylist(created.id, playlistReq.tracks, atTop = true)
            }
            val msgRes = if (fromId != null) R.string.library_moved_to_playlist_toast else R.string.library_added_to_playlist_toast
            snackbarController.show(resources.getString(msgRes, created.name))
            pendingPlaylistRequest = null
          },
          onSelectPlaylist = { targetId ->
            val fromId = playlistReq.moveFromListId
            if (fromId != null) {
              AppGraph.playlistRepository.moveTracksBetweenPlaylists(fromId, targetId, playlistReq.tracks)
            } else {
              AppGraph.playlistRepository.addTracksToPlaylist(targetId, playlistReq.tracks, atTop = true)
            }
            val targetName = when (targetId) {
              PlaylistRepository.LIST_ID_LOVE -> resources.getString(R.string.list_name_love)
              PlaylistRepository.LIST_ID_DEFAULT -> resources.getString(R.string.list_name_default)
              else -> userPlaylists.firstOrNull { it.id == targetId }?.name.orEmpty()
            }
            if (targetName.isNotBlank()) {
              val msgRes = if (fromId != null) R.string.library_moved_to_playlist_toast else R.string.library_added_to_playlist_toast
              snackbarController.show(resources.getString(msgRes, targetName))
            }
            pendingPlaylistRequest = null
          },
          onDismiss = { pendingPlaylistRequest = null },
        )
      }

      val activeTagTrack = tagEditorTrack
      if (activeTagTrack != null) {
        LocalTagEditorSheet(
          track = activeTagTrack,
          onSaved = {},
          onDismiss = { tagEditorTrack = null },
        )
      }

      if (showEqualizerSheet) {
        EqualizerSheet(onDismiss = { showEqualizerSheet = false })
      }

      if (showLyricPosterSheet) {
        val activeLyricIdx by AppGraph.playbackManager.activeLyricIndex.collectAsStateWithLifecycle()
        LyricPosterSheet(
          track = playbackState.currentTrack,
          lyrics = playbackState.lyrics,
          activeIndex = activeLyricIdx,
          onDismiss = { showLyricPosterSheet = false },
        )
      }

      if (showStatsSheet) {
        ListeningStatsSheet(
          onPlayTracks = { track, queue -> AppGraph.playbackManager.playTrack(track, queue) },
          onDismiss = { showStatsSheet = false },
        )
      }

      if (showBackupSyncSheet) {
        BackupSyncSheet(onDismiss = { showBackupSyncSheet = false })
      }

      if (showUpdateSheet) {
        UpdateSheet(onDismiss = { showUpdateSheet = false })
      }

      if (showRuntimeLogSheet) {
        RuntimeLogSheet(
          settings = settings,
          onDismiss = { showRuntimeLogSheet = false },
        )
      }

      if (showAboutSheet) {
        AboutSheet(onDismiss = { showAboutSheet = false })
      }

      val snackbarBottomPadding = when {
        showPlayDetail -> navBottom + 20.dp
        isHorizontal -> navBottom + 88.dp
        else -> navBottom + 156.dp
      }
      CompositionLocalProvider(LocalXmusicHazeState provides if (isHorizontal) null else hazeState) {
        XmusicSnackbarHost(
          hostState = snackbarHostState,
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = snackbarBottomPadding),
        )
      }
    }
    }
  }
}

@Composable
private fun HomeTabContent(
  activeTab: HomeTab,
  isHorizontal: Boolean,
  playbackState: PlaybackUiState,
  selectedListId: String,
  userPlaylists: List<UserPlaylistInfo>,
  playlistCounts: Map<String, Int>,
  favoriteIds: Set<String>,
  downloadedIds: Set<String>,
  builtinTileOrder: List<String>,
  onOpenTrackActions: (MusicTrack) -> Unit,
  onBatchAddToPlaylist: (List<MusicTrack>) -> Unit,
  onBatchMoveToPlaylist: (List<MusicTrack>) -> Unit,
  onOpenStats: () -> Unit,
  onTogglePrivateRadioPlay: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val scope = rememberCoroutineScope()
  val currentId = playbackState.currentTrack?.id
  val playAction = { track: MusicTrack, list: List<MusicTrack> ->
    AppGraph.playbackManager.playTrack(track, list)
  }
  val favAction = { track: MusicTrack ->
    AppGraph.playlistRepository.toggleFavorite(track)
    Unit
  }
  val collectedSourceListKeys = remember(userPlaylists) {
    userPlaylists.mapNotNull { pl ->
      val s = pl.source
      val sid = pl.sourceListId
      if (!s.isNullOrBlank() && !sid.isNullOrBlank()) "$s|$sid" else null
    }.toSet()
  }
  val collectPlaylistAction: (SongListItem, List<MusicTrack>, Boolean) -> Unit = { item, list, hasMore ->
    val key = "${item.source}|${item.id}"
    if (key !in collectedSourceListKeys) {
      val created = AppGraph.playlistRepository.createUserPlaylist(
        name = item.name,
        source = item.source,
        sourceListId = item.id,
        initialTracks = list,
      )
      if (hasMore) {
        val sdk = AppGraph.musicSdkRegistry.get(item.source)
        if (sdk != null) {
          scope.launch {
            runCatching {
              fetchOnlinePlaylistTracks(
                fetchPage = { page -> sdk.getSongListDetail(item.id, page) },
              )
            }.onSuccess { fullTracks ->
              if (
                fullTracks.size > list.size &&
                AppGraph.playlistRepository.userPlaylists.value.any { it.id == created.id }
              ) {
                AppGraph.playlistRepository.addTracksToPlaylist(created.id, fullTracks, atTop = false)
              }
            }
          }
        }
      }
    }
  }

  val context = LocalContext.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()

  AnimatedContent(
    targetState = activeTab,
    modifier = modifier.clipToBounds(),
    transitionSpec = {
      if (reducedMotion) {
        (fadeIn(tween(160)) togetherWith fadeOut(tween(120)))
          .using(SizeTransform(clip = false))
      } else {
        val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
        val enter = if (isHorizontal) {
          slideInVertically(
            animationSpec = XmusicMotion.spatialSmooth(),
            initialOffsetY = { (it * HomeHeaderMetrics.TAB_VERTICAL_ENTER_FRACTION * dir).roundToInt() },
          ) + fadeIn(
            animationSpec = tween(
              durationMillis = HomeHeaderMetrics.TAB_FADE_IN_MS,
              delayMillis = HomeHeaderMetrics.TAB_FADE_DELAY_MS,
            ),
          ) + scaleIn(
            initialScale = HomeHeaderMetrics.TAB_ENTER_SCALE,
            animationSpec = XmusicMotion.spatialSmooth(),
          )
        } else {
          slideInHorizontally(
            animationSpec = XmusicMotion.spatialSmooth(),
            initialOffsetX = { (it * HomeHeaderMetrics.TAB_ENTER_OFFSET_FRACTION * dir).roundToInt() },
          ) + fadeIn(
            animationSpec = tween(
              durationMillis = HomeHeaderMetrics.TAB_FADE_IN_MS,
              delayMillis = HomeHeaderMetrics.TAB_FADE_DELAY_MS,
            ),
          ) + scaleIn(
            initialScale = HomeHeaderMetrics.TAB_ENTER_SCALE,
            animationSpec = XmusicMotion.spatialSmooth(),
          )
        }
        val exit = if (isHorizontal) {
          slideOutVertically(
            animationSpec = tween(
              durationMillis = HomeHeaderMetrics.TAB_EXIT_MS,
              easing = FastOutSlowInEasing,
            ),
            targetOffsetY = { -(it * HomeHeaderMetrics.TAB_VERTICAL_EXIT_FRACTION * dir).roundToInt() },
          ) + fadeOut(
            animationSpec = tween(durationMillis = HomeHeaderMetrics.TAB_FADE_OUT_MS),
          )
        } else {
          slideOutHorizontally(
            animationSpec = tween(
              durationMillis = HomeHeaderMetrics.TAB_EXIT_MS,
              easing = FastOutSlowInEasing,
            ),
            targetOffsetX = { -(it * HomeHeaderMetrics.TAB_EXIT_OFFSET_FRACTION * dir).roundToInt() },
          ) + fadeOut(
            animationSpec = tween(durationMillis = HomeHeaderMetrics.TAB_FADE_OUT_MS),
          )
        }
        (enter togetherWith exit).using(SizeTransform(clip = false))
      }
    },
    label = "homeTabContent",
  ) { tab ->
    when (tab) {
      HomeTab.SEARCH -> SearchScreen(
        currentTrackId = currentId,
        favoriteIds = favoriteIds,
        onPlayTrack = playAction,
        onToggleFavorite = favAction,
        onOpenTrackActions = onOpenTrackActions,
        collectedSourceListKeys = collectedSourceListKeys,
        onCollectPlaylist = collectPlaylistAction,
      )
      HomeTab.SONGLIST -> SongListScreen(
        currentTrackId = currentId,
        favoriteIds = favoriteIds,
        onPlayTrack = playAction,
        onToggleFavorite = favAction,
        onOpenTrackActions = onOpenTrackActions,
        collectedSourceListKeys = collectedSourceListKeys,
        onCollectPlaylist = collectPlaylistAction,
      )
      HomeTab.TOP -> LeaderboardScreen(
        currentTrackId = currentId,
        favoriteIds = favoriteIds,
        onPlayTrack = playAction,
        onToggleFavorite = favAction,
        onOpenTrackActions = onOpenTrackActions,
      )
      HomeTab.LOVE -> MyLibraryScreen(
        selectedListId = selectedListId,
        userPlaylists = userPlaylists,
        playlistCounts = playlistCounts,
        isHorizontal = isHorizontal,
        builtinTileOrder = builtinTileOrder,
        currentTrackId = currentId,
        favoriteIds = favoriteIds,
        downloadedIds = downloadedIds,
        onSelectPlaylist = { AppGraph.playlistRepository.selectPlaylist(it) },
        onCreatePlaylist = { name ->
          val created = AppGraph.playlistRepository.createUserPlaylist(name)
          AppGraph.playlistRepository.selectPlaylist(created.id)
        },
        onRenamePlaylist = { id, newName -> AppGraph.playlistRepository.renameUserPlaylist(id, newName) },
        onDeletePlaylist = { id -> AppGraph.playlistRepository.deleteUserPlaylist(id) },
        onReorderPlaylists = { ids -> AppGraph.playlistRepository.reorderUserPlaylists(ids) },
        onReorderBuiltinTiles = { ids ->
          AppGraph.settingsRepository.update {
            it.copy(builtinTileOrder = SettingsRepository.normalizeBuiltinTileOrder(ids))
          }
        },
        onReorderTracks = { listId, ids -> AppGraph.playlistRepository.reorderPlaylistTracks(listId, ids) },
        onSortPlaylist = { id, field, order -> AppGraph.playlistRepository.sortPlaylist(id, field, order) },
        onRemoveTracks = { id, ids -> AppGraph.playlistRepository.removeTracksFromPlaylist(id, ids) },
        onDeleteDownloadedTracks = { list -> AppGraph.trackDownloadManager.deleteDownloadedTracks(list) },
        onBatchAddToPlaylist = onBatchAddToPlaylist,
        onBatchMoveToPlaylist = onBatchMoveToPlaylist,
        onBatchDownload = { list -> AppGraph.trackDownloadManager.enqueueBatch(list) },
        onRetryDownload = { taskId -> AppGraph.trackDownloadManager.retryDownload(taskId) },
        onCancelDownload = { taskId -> AppGraph.trackDownloadManager.cancelDownload(taskId) },
        onDismissDownloadTask = { taskId -> AppGraph.trackDownloadManager.dismissTask(taskId) },
        onScanLocal = { scope.launch { AppGraph.localMusicRepository.scanLocalAudio() } },
        onScanFolderUri = { uri -> scope.launch { AppGraph.localMusicRepository.scanTreeUri(uri) } },
        onPlayTrack = playAction,
        onToggleFavorite = favAction,
        onOpenTrackActions = onOpenTrackActions,
        onOpenStats = onOpenStats,
        isPrivateRadioActive = playbackState.isPrivateRadioActive,
        isPrivateRadioPlaying = playbackState.isPlaying,
        isPrivateRadioLoading = playbackState.privateRadioLoading,
        onTogglePrivateRadioPlay = onTogglePrivateRadioPlay,
      )
    }
  }
}

@Composable
private fun HomeTopBar(
  activeTab: HomeTab,
  isHorizontal: Boolean,
  hasUpdate: Boolean,
  onOpenSettings: () -> Unit,
  carMode: Boolean = false,
  carUiScalePercent: Int = 125,
) {
  val scheme = MaterialTheme.colorScheme
  val extra = LocalXmusicExtraColors.current
  val haptics = LocalXmusicHaptics.current
  val context = LocalContext.current
  val density = LocalDensity.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(top = statusBarTop)
      .height(if (carMode) 56.dp else 52.dp)
      .padding(horizontal = HomeHeaderMetrics.HorizontalPadding),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    AnimatedContent(
      targetState = activeTab,
      transitionSpec = {
        if (reducedMotion) {
          (fadeIn(tween(150)) togetherWith fadeOut(tween(110)))
            .using(SizeTransform(clip = false))
        } else {
          val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
          if (isHorizontal) {
            val dy = with(density) { 14.dp.roundToPx() } * dir
            (
              slideInVertically(XmusicMotion.spatialSmooth()) { dy } +
                fadeIn(tween(180, delayMillis = 20))
              ) togetherWith (
              slideOutVertically(tween(140, easing = FastOutSlowInEasing)) { -dy } +
                fadeOut(tween(110))
              )
          } else {
            val dx = with(density) { 20.dp.roundToPx() } * dir
            (
              slideInHorizontally(XmusicMotion.spatialSmooth()) { dx } +
                fadeIn(tween(180, delayMillis = 20))
              ) togetherWith (
              slideOutHorizontally(tween(140, easing = FastOutSlowInEasing)) { -dx } +
                fadeOut(tween(110))
              )
          }.using(SizeTransform(clip = false))
        }
      },
      label = "headerTitle",
      modifier = Modifier.weight(1f).padding(end = XmusicSpacing.xs),
    ) { tab ->
      Text(
        text = stringResource(tab.labelRes),
        color = scheme.onSurface,
        style = MaterialTheme.typography.headlineMedium,
        fontSize = if (carMode) 25.sp else 23.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (carMode) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(5.dp),
          modifier = Modifier
            .clip(CircleShape)
            .background(scheme.primaryContainer.copy(alpha = 0.78f))
            .clickable {
              haptics.perform(HapticType.TICK)
              onOpenSettings()
            }
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .testTag("car_mode_badge"),
        ) {
          Icon(
            imageVector = Icons.Rounded.DirectionsCar,
            contentDescription = null,
            tint = scheme.onPrimaryContainer,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = "${stringResource(R.string.car_mode_badge)} · $carUiScalePercent%",
            color = scheme.onPrimaryContainer,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      BadgedBox(
        badge = {
          if (hasUpdate) {
            Badge(
              containerColor = extra.updateDot,
              modifier = Modifier
                .offset(x = (-6).dp, y = 6.dp)
                .size(9.dp)
                .border(1.5.dp, scheme.background, CircleShape)
                .testTag("btn_settings_update_dot"),
            )
          }
        },
      ) {
        ExpressiveIconButton(
          onClick = onOpenSettings,
          size = if (carMode) 44.dp else 40.dp,
          backgroundColor = XmusicGlass.cardContainerHigh(),
          contentColor = scheme.onSurfaceVariant,
          icon = Icons.Rounded.Settings,
          iconSize = if (carMode) 21.dp else 19.dp,
          iconMotion = ExpressiveIconMotion.SpinGear,
          actionDelayMs = 190L,
          contentDescription = stringResource(R.string.nav_setting),
          modifier = Modifier.testTag("btn_settings"),
        )
      }
    }
  }
}

@Composable
private fun FloatingPlayerBar(
  state: PlaybackUiState,
  isFavorite: Boolean,
  isHorizontal: Boolean,
  visualizerMode: String,
  dynamicCoverColor: Boolean,
  occluded: Boolean,
  onOpenDetail: () -> Unit,
  onTogglePlay: () -> Unit,
  onPrev: () -> Unit,
  onNext: () -> Unit,
  onToggleFavorite: () -> Unit,
  onAddToPlaylist: () -> Unit = {},
  carMode: Boolean = false,
  onPlayButtonPlaced: (LayoutCoordinates) -> Unit = {},
) {
  val scheme = MaterialTheme.colorScheme
  val extra = LocalXmusicExtraColors.current
  val haptics = LocalXmusicHaptics.current
  val context = LocalContext.current
  val density = LocalDensity.current
  val screenWidthDp = LocalConfiguration.current.screenWidthDp
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val dockHorizontalPadding = if (!isHorizontal && screenWidthDp < 380) 12.dp else 16.dp
  val track = state.currentTrack
  val paletteInts = remember(dynamicCoverColor, state.coverPaletteColors) {
    if (dynamicCoverColor) state.coverPaletteColors?.map { it.toArgb() } else null
  }
  val scope = rememberCoroutineScope()
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val pressScale by animateFloatAsState(
    targetValue = if (pressed && track != null && !reducedMotion) 0.975f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "miniPlayerPressScale",
  )

  val swipeOffsetPx = remember { Animatable(0f) }
  val maxSwipePx = with(density) { 48.dp.toPx() }
  val triggerSwipePx = with(density) { 36.dp.toPx() }
  val barBouncy = rememberBouncyClickState(dipScale = 0.95f, dipMs = 55, dampingRatio = 0.40f, stiffness = 440f)
  val latestTrack by rememberUpdatedState(track)
  val latestOnNext by rememberUpdatedState(onNext)
  val latestOnPrev by rememberUpdatedState(onPrev)
  val latestOnOpenDetail by rememberUpdatedState(onOpenDetail)

  val isCarDriverBar = carMode && isHorizontal
  val barShape = RoundedCornerShape(if (isCarDriverBar) 26.dp else 22.dp)

  XmusicFrostedSurface(
    shape = barShape,
    tintColor = XmusicGlass.playerBarTint(),
    fallbackColor = XmusicGlass.playerBarFallback(),
    shadowElevation = 5.dp,
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = dockHorizontalPadding)
      .graphicsLayer {
        val s = pressScale * barBouncy.scale
        scaleX = s
        scaleY = s
        translationX = swipeOffsetPx.value
      }
      .pointerInput(reducedMotion) {
        awaitEachGesture {
          val down = awaitFirstDown(requireUnconsumed = false)
          if (latestTrack == null) return@awaitEachGesture
          var dragX = 0f
          var crossed = false
          val slopChange = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
            change.consume()
            dragX = overSlop
          }
          if (slopChange != null) {
            val elastic0 = computeElasticDragOffset(dragX, maxSwipePx)
            scope.launch { swipeOffsetPx.snapTo(elastic0) }
            val completed = horizontalDrag(slopChange.id) { change ->
              val dx = change.positionChange().x
              if (dx != 0f) {
                change.consume()
                dragX += dx
                val elastic = computeElasticDragOffset(dragX, maxSwipePx)
                scope.launch { swipeOffsetPx.snapTo(elastic) }
                val nowCrossed = abs(dragX) >= triggerSwipePx
                if (nowCrossed && !crossed) {
                  crossed = true
                  haptics.perform(HapticType.TICK)
                } else if (!nowCrossed && crossed) {
                  crossed = false
                }
              }
            }
            if (completed && latestTrack != null && abs(dragX) >= triggerSwipePx) {
              if (dragX < 0f) {
                latestOnNext()
              } else {
                latestOnPrev()
              }
            }
            scope.launch {
              if (reducedMotion) {
                swipeOffsetPx.snapTo(0f)
              } else {
                swipeOffsetPx.animateTo(0f, XmusicMotion.jellySettle())
              }
            }
          }
        }
      }
      .clickable(
        enabled = track != null,
        interactionSource = interactionSource,
        indication = null,
      ) {
        if (barBouncy.isPending) return@clickable
        haptics.perform(HapticType.TICK)
        barBouncy.trigger(110L) { latestOnOpenDetail() }
      }
      .testTag("player_bar"),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(
          vertical = if (isCarDriverBar) 9.dp else 7.dp,
          horizontal = if (isCarDriverBar) 12.dp else 9.dp,
        ),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      val barReducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
      if (isCarDriverBar) {
        // Left-hand-drive cockpit layout: primary media controls placed on the driver's left side
        Row(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          ExpressiveIconButton(
            onClick = onPrev,
            size = 44.dp,
            backgroundColor = scheme.surfaceContainerHighest.copy(alpha = 0.72f),
            contentColor = scheme.onSurface,
            icon = Icons.Rounded.SkipPrevious,
            iconSize = 24.dp,
            iconMotion = ExpressiveIconMotion.NudgeLeft,
            contentDescription = stringResource(R.string.widget_action_prev),
            modifier = Modifier.testTag("player_bar_prev"),
          )
          ExpressiveIconButton(
            onClick = onTogglePlay,
            active = state.isPlaying,
            size = 50.dp,
            backgroundColor = scheme.primary,
            contentColor = scheme.onPrimary,
            contentDescription = stringResource(if (state.isPlaying) R.string.widget_action_pause else R.string.widget_action_play),
            modifier = Modifier
              .onPlaced(onPlayButtonPlaced)
              .testTag("player_bar_toggle"),
          ) {
            AnimatedPlayPauseIcon(
              isPlaying = state.isPlaying,
              tint = scheme.onPrimary,
              iconSize = 26.dp,
            )
          }
          ExpressiveIconButton(
            onClick = onNext,
            size = 44.dp,
            backgroundColor = scheme.surfaceContainerHighest.copy(alpha = 0.72f),
            contentColor = scheme.onSurface,
            icon = Icons.Rounded.SkipNext,
            iconSize = 24.dp,
            iconMotion = ExpressiveIconMotion.NudgeRight,
            contentDescription = stringResource(R.string.widget_action_next),
            modifier = Modifier.testTag("player_bar_next"),
          )
          if (track != null) {
            val favTint = if (isFavorite) scheme.primary else scheme.onSurfaceVariant
            ExpressiveIconButton(
              onClick = {
                haptics.perform(HapticType.HEART)
                onToggleFavorite()
              },
              onLongClick = onAddToPlaylist,
              active = isFavorite,
              size = 44.dp,
              backgroundColor = scheme.surfaceContainerHighest.copy(alpha = 0.72f),
              contentColor = favTint,
              modifier = Modifier.testTag("player_bar_fav"),
            ) {
              AnimatedFavoriteIcon(
                isFavorite = isFavorite,
                tint = favTint,
                iconSize = 21.dp,
                burstColor = scheme.primary,
              )
            }
          }
        }
        Spacer(Modifier.width(12.dp))
      }

      AnimatedContent(
        targetState = track?.id,
        transitionSpec = {
          if (barReducedMotion) {
            fadeIn(tween(120)) togetherWith fadeOut(tween(100))
          } else {
            (fadeIn(tween(180)) + scaleIn(initialScale = 0.92f, animationSpec = tween(180)))
              .togetherWith(fadeOut(tween(120)))
          }
        },
        label = "miniCoverMorph",
      ) { _ ->
        Box(
          modifier = Modifier
            .size(if (isCarDriverBar) 50.dp else 44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(scheme.primaryContainer),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = scheme.onPrimaryContainer,
          )
          if (!track?.img.isNullOrBlank()) {
            AsyncImage(
              model = track?.img,
              contentDescription = track?.name,
              contentScale = ContentScale.Crop,
              modifier = Modifier.matchParentSize(),
            )
          }
        }
      }

      Column(
        modifier = Modifier
          .weight(1f)
          .padding(horizontal = if (isCarDriverBar) 12.dp else 10.dp),
      ) {
        AnimatedContent(
          targetState = track?.name ?: "Xmusic",
          transitionSpec = {
            if (barReducedMotion) {
              fadeIn(tween(120)) togetherWith fadeOut(tween(100))
            } else {
              (fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 4 })
                .togetherWith(fadeOut(tween(110)) + slideOutVertically(tween(110)) { -it / 4 })
            }.using(SizeTransform(clip = false))
          },
          label = "miniTitleMorph",
        ) { titleText ->
          Text(
            text = titleText,
            color = scheme.onSurface,
            fontSize = if (isCarDriverBar) 16.5.sp else 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          MiniPlayerSubtitle(
            state = state,
            track = track,
            occluded = occluded,
            isCarDriverBar = isCarDriverBar,
            activeLyricIndexFlow = AppGraph.playbackManager.activeLyricIndex,
            modifier = Modifier.weight(1f),
          )
          if (track != null) {
            MiniPlayerTimeLabel(
              progressFlow = AppGraph.playbackManager.progress,
              occluded = occluded,
            )
          }
        }
        if (track != null) {
          Spacer(Modifier.height(if (isCarDriverBar) 4.dp else 3.dp))
          MiniPlayerWavyProgress(
            progressFlow = AppGraph.playbackManager.progress,
            occluded = occluded,
            playing = state.isPlaying && !occluded,
            visualizerMode = visualizerMode,
            coverPaletteColors = paletteInts,
          )
        }
      }

      if (!isCarDriverBar) {
        Row(
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (track != null) {
            val favTint = if (isFavorite) scheme.primary else scheme.onSurfaceVariant
            ExpressiveIconButton(
              onClick = {
                haptics.perform(HapticType.HEART)
                onToggleFavorite()
              },
              onLongClick = onAddToPlaylist,
              active = isFavorite,
              size = 36.dp,
              backgroundColor = scheme.surfaceContainerHighest.copy(alpha = 0.62f),
              contentColor = favTint,
              modifier = Modifier.testTag("player_bar_fav"),
            ) {
              AnimatedFavoriteIcon(
                isFavorite = isFavorite,
                tint = favTint,
                iconSize = 17.dp,
                burstColor = scheme.primary,
              )
            }
          }
          ExpressiveIconButton(
            onClick = onTogglePlay,
            active = state.isPlaying,
            size = 38.dp,
            backgroundColor = scheme.primary,
            contentColor = scheme.onPrimary,
            contentDescription = stringResource(if (state.isPlaying) R.string.widget_action_pause else R.string.widget_action_play),
            modifier = Modifier
              .onPlaced(onPlayButtonPlaced)
              .testTag("player_bar_toggle"),
          ) {
            AnimatedPlayPauseIcon(
              isPlaying = state.isPlaying,
              tint = scheme.onPrimary,
              iconSize = 20.dp,
            )
          }
          ExpressiveIconButton(
            onClick = onNext,
            size = 36.dp,
            backgroundColor = scheme.surfaceContainerHighest.copy(alpha = 0.62f),
            contentColor = scheme.onSurfaceVariant,
            icon = Icons.Rounded.SkipNext,
            iconSize = 19.dp,
            iconMotion = ExpressiveIconMotion.NudgeRight,
            contentDescription = stringResource(R.string.widget_action_next),
            modifier = Modifier.testTag("player_bar_next"),
          )
        }
      }
    }
  }
}

@Composable
private fun MiniPlayerSubtitle(
  state: PlaybackUiState,
  track: MusicTrack?,
  occluded: Boolean,
  isCarDriverBar: Boolean,
  activeLyricIndexFlow: kotlinx.coroutines.flow.StateFlow<Int>,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val activeLyricIndex = if (track != null && state.isPlaying && !occluded && state.lyrics.isNotEmpty()) {
    activeLyricIndexFlow.collectAsStateWithLifecycle().value
  } else {
    remember(occluded, state.isPlaying, track?.id) { activeLyricIndexFlow.value }
  }
  val subText = when {
    state.isLoadingUrl -> stringResource(R.string.player__getting_url)
    state.isAutoSkipping -> stringResource(R.string.playback_auto_skipping_short)
    state.errorMessage != null -> state.errorMessage
    track != null -> {
      val line = state.lyrics.getOrNull(activeLyricIndex)?.text
      if (state.isPlaying && !line.isNullOrBlank()) line else track.singer
    }
    else -> stringResource(R.string.widget_card_idle_artist)
  }
  Text(
    text = subText,
    color = if (state.errorMessage != null || state.isAutoSkipping) scheme.error else scheme.onSurfaceVariant,
    fontSize = if (isCarDriverBar) 13.5.sp else 12.5.sp,
    fontWeight = XmusicSecondaryWeight,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier,
  )
}

@Composable
private fun MiniPlayerTimeLabel(
  progressFlow: kotlinx.coroutines.flow.StateFlow<PlaybackProgressState>,
  occluded: Boolean,
) {
  val scheme = MaterialTheme.colorScheme
  val progress = if (!occluded) {
    progressFlow.collectAsStateWithLifecycle().value
  } else {
    remember(occluded) { progressFlow.value }
  }
  val duration = progress.durationSec.coerceAtLeast(0.0)
  if (duration > 0.0) {
    Text(
      text = "${formatPlayTime(progress.positionSec)} / ${formatPlayTime(duration)}",
      color = scheme.onSurfaceVariant,
      fontSize = 11.sp,
      fontWeight = XmusicSecondaryWeight,
      style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
      maxLines = 1,
      modifier = Modifier.padding(start = 6.dp),
    )
  }
}

@Composable
private fun MiniPlayerWavyProgress(
  progressFlow: kotlinx.coroutines.flow.StateFlow<PlaybackProgressState>,
  occluded: Boolean,
  playing: Boolean,
  visualizerMode: String,
  coverPaletteColors: List<Int>?,
) {
  val progress = if (!occluded) {
    progressFlow.collectAsStateWithLifecycle().value
  } else {
    remember(occluded) { progressFlow.value }
  }
  val duration = progress.durationSec.coerceAtLeast(0.0)
  val progressFrac = if (duration > 0.0) (progress.positionSec / duration).toFloat().coerceIn(0f, 1f) else 0f
  val bufferedFrac = if (duration > 0.0) (progress.bufferedSec / duration).toFloat().coerceIn(0f, 1f) else 0f
  MiniWavyProgressBar(
    progress = progressFrac,
    buffered = bufferedFrac,
    playing = playing,
    visualizerMode = visualizerMode,
    coverPaletteColors = coverPaletteColors,
    modifier = Modifier.fillMaxWidth(),
  )
}

@Composable
private fun BottomNavBar(
  activeTab: HomeTab,
  onSelectTab: (HomeTab) -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val extra = LocalXmusicExtraColors.current
  val haptics = LocalXmusicHaptics.current
  val context = LocalContext.current
  val density = LocalDensity.current
  val screenWidthDp = LocalConfiguration.current.screenWidthDp
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val dockHorizontalPadding = if (screenWidthDp < 380) 12.dp else 16.dp

  val tabs = HomeTab.entries
  val activeIndex = tabs.indexOf(activeTab).coerceAtLeast(0)
  val latestActiveIndex by rememberUpdatedState(activeIndex)
  val latestOnSelectTab by rememberUpdatedState(onSelectTab)

  var rowWidthPx by remember { mutableIntStateOf(0) }
  var scrubCenterPx by remember { mutableStateOf<Float?>(null) }
  var scrubHoverIndex by remember { mutableStateOf<Int?>(null) }
  var isHoldingDock by remember { mutableStateOf(false) }
  var dockTapPulseToken by remember { mutableIntStateOf(0) }
  val isScrubbing = scrubCenterPx != null || isHoldingDock
  val visualActiveIndex = scrubHoverIndex ?: activeIndex
  val scrubPopScale by animateFloatAsState(
    targetValue = if (isScrubbing && !reducedMotion) 1.05f else 1f,
    animationSpec = if (isScrubbing) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "navScrubPop",
  )
  val dockHoldScale = rememberNavDockScale(
    isHolding = isScrubbing,
    tapPulseToken = dockTapPulseToken,
    reducedMotion = reducedMotion,
  )
  val dockShadowDp by animateDpAsState(
    targetValue = computeNavDockShadowDp(isHolding = isScrubbing).dp,
    animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
    label = "navDockShadow",
  )

  val jelly = rememberJellySpan(
    activeIndex = visualActiveIndex,
    count = tabs.size,
    totalSpanPx = rowWidthPx.toFloat(),
    reducedMotion = reducedMotion,
    scrubCenterPx = scrubCenterPx,
  )

  XmusicFrostedSurface(
    shape = CircleShape,
    tintColor = XmusicGlass.navDockTint(),
    fallbackColor = XmusicGlass.navDockFallback(),
    shadowElevation = dockShadowDp,
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = dockHorizontalPadding)
      .height(62.dp)
      .graphicsLayer {
        scaleX = dockHoldScale
        scaleY = dockHoldScale
      },
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(5.dp)
        .onSizeChanged { rowWidthPx = it.width }
        .pointerInput(tabs.size) {
          val touchSlop = viewConfiguration.touchSlop
          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (rowWidthPx <= 0) return@awaitEachGesture
            val pointerId = down.id
            val downPos = down.position
            var currentPos = downPos
            var cancelledBeforeHold = false

            val earlyExit = withTimeoutOrNull(NAV_DOCK_HOLD_DELAY_MS) {
              while (true) {
                val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == pointerId } ?: run {
                  cancelledBeforeHold = true
                  return@withTimeoutOrNull true
                }
                currentPos = change.position
                if (!change.pressed) {
                  val liftDx = abs(currentPos.x - downPos.x)
                  val liftDy = abs(currentPos.y - downPos.y)
                  if (liftDx <= touchSlop && liftDy <= touchSlop) {
                    dockTapPulseToken += 1
                  }
                  cancelledBeforeHold = true
                  return@withTimeoutOrNull true
                }
                val dx = abs(currentPos.x - downPos.x)
                val dy = abs(currentPos.y - downPos.y)
                if (dx > touchSlop && dx >= dy) {
                  change.consume()
                  return@withTimeoutOrNull false
                }
                if (dy > touchSlop && dy > dx) {
                  cancelledBeforeHold = true
                  return@withTimeoutOrNull true
                }
              }
            }

            if (cancelledBeforeHold || earlyExit == true) return@awaitEachGesture
            var trackedIdx = latestActiveIndex
            try {
              val startX = currentPos.x.coerceIn(0f, rowWidthPx.toFloat())
              isHoldingDock = true
              scrubCenterPx = startX
              haptics.perform(HapticType.LIGHT)
              val firstIdx = resolveScrubIndex(startX, rowWidthPx.toFloat(), tabs.size)
              scrubHoverIndex = firstIdx
              if (firstIdx != trackedIdx) {
                trackedIdx = firstIdx
                haptics.perform(HapticType.TICK)
              }
              while (true) {
                val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                change.consume()
                val nextX = change.position.x.coerceIn(0f, rowWidthPx.toFloat())
                scrubCenterPx = nextX
                val hitIdx = resolveScrubIndex(nextX, rowWidthPx.toFloat(), tabs.size)
                scrubHoverIndex = hitIdx
                if (hitIdx != trackedIdx) {
                  trackedIdx = hitIdx
                  haptics.perform(HapticType.TICK)
                }
                if (!change.pressed) break
              }
              if (trackedIdx != latestActiveIndex) {
                latestOnSelectTab(tabs[trackedIdx])
              }
            } finally {
              isHoldingDock = false
              scrubCenterPx = null
              scrubHoverIndex = null
            }
          }
        },
    ) {
      if (rowWidthPx > 0 && jelly.lengthPx > 0f) {
        val pillWidthDp = with(density) { jelly.lengthPx.toDp() }
        Box(
          modifier = Modifier
            .align(Alignment.CenterStart)
            .offset { IntOffset(jelly.startPx.roundToInt(), 0) }
            .fillMaxHeight()
            .width(pillWidthDp)
            .graphicsLayer {
              scaleY = jelly.crossAxisScale * scrubPopScale
              scaleX = if (isScrubbing && !reducedMotion) 1.02f else 1f
            }
            .clip(CircleShape)
            .background(XmusicGlass.navActivePill()),
        )
      }

      Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        tabs.forEachIndexed { idx, tab ->
          val active = idx == visualActiveIndex
          val interactionSource = remember(tab) { MutableInteractionSource() }
          val pressed by interactionSource.collectIsPressedAsState()
          val pressScale by animateFloatAsState(
            targetValue = if (pressed && !isScrubbing && !reducedMotion) 0.90f else 1f,
            animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
            label = "navTabScale",
          )

          Column(
            modifier = Modifier
              .weight(1f)
              .fillMaxHeight()
              .testTag(tab.tag)
              .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
              }
              .clickable(
                interactionSource = interactionSource,
                indication = null,
              ) {
                if (!active) {
                  haptics.perform(HapticType.TICK)
                  onSelectTab(tab)
                }
              },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
          ) {
            val iconScale by animateFloatAsState(
              targetValue = if (active && !reducedMotion) 1.08f else 1f,
              animationSpec = XmusicMotion.expressiveBounce(),
              label = "navIconScale",
            )
            NavTabAnimatedIcon(
              tab = tab,
              selected = active,
              tint = if (active) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
              iconSize = 20.dp,
              baseScale = iconScale,
            )
            Spacer(Modifier.height(2.dp))
            Text(
              text = stringResource(tab.labelRes),
              color = if (active) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
              fontSize = 11.5.sp,
              fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.padding(horizontal = 4.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun FloatingNavRail(
  activeTab: HomeTab,
  onSelectTab: (HomeTab) -> Unit,
  topInset: Dp,
  bottomInset: Dp,
  startInset: Dp = 0.dp,
  carMode: Boolean = false,
  hasActiveTrack: Boolean = false,
  currentTrackImg: String? = null,
  isPlaying: Boolean = false,
  hasUpdate: Boolean = false,
  onOpenPlayDetail: () -> Unit = {},
  onOpenSettings: () -> Unit = {},
) {
  val scheme = MaterialTheme.colorScheme
  val extra = LocalXmusicExtraColors.current
  val haptics = LocalXmusicHaptics.current
  val context = LocalContext.current
  val density = LocalDensity.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()

  val tabs = HomeTab.entries
  val activeIndex = tabs.indexOf(activeTab).coerceAtLeast(0)
  val latestActiveIndex by rememberUpdatedState(activeIndex)
  val latestOnSelectTab by rememberUpdatedState(onSelectTab)

  var colHeightPx by remember { mutableIntStateOf(0) }
  var scrubCenterPx by remember { mutableStateOf<Float?>(null) }
  var scrubHoverIndex by remember { mutableStateOf<Int?>(null) }
  var isHoldingRail by remember { mutableStateOf(false) }
  var railTapPulseToken by remember { mutableIntStateOf(0) }
  val isScrubbing = scrubCenterPx != null || isHoldingRail
  val visualActiveIndex = scrubHoverIndex ?: activeIndex
  val scrubPopScale by animateFloatAsState(
    targetValue = if (isScrubbing && !reducedMotion) 1.05f else 1f,
    animationSpec = if (isScrubbing) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "railScrubPop",
  )
  val railHoldScale = rememberNavDockScale(
    isHolding = isScrubbing,
    tapPulseToken = railTapPulseToken,
    reducedMotion = reducedMotion,
  )
  val railShadowDp by animateDpAsState(
    targetValue = computeNavDockShadowDp(isHolding = isScrubbing).dp,
    animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
    label = "railShadow",
  )

  val jelly = rememberJellySpan(
    activeIndex = visualActiveIndex,
    count = tabs.size,
    totalSpanPx = colHeightPx.toFloat(),
    reducedMotion = reducedMotion,
    scrubCenterPx = scrubCenterPx,
  )

  val railCornerRadius = if (carMode) 30.dp else 28.dp
  val railShape = RoundedCornerShape(railCornerRadius)
  val pillShape = RoundedCornerShape(22.dp)

  Box(
    modifier = Modifier
      .fillMaxHeight()
      .padding(
        start = startInset.coerceAtLeast(10.dp),
        end = if (carMode) 6.dp else 4.dp,
        top = topInset + 8.dp,
        bottom = bottomInset + (if (carMode) 12.dp else 10.dp),
      ),
    contentAlignment = Alignment.Center,
  ) {
    XmusicFrostedSurface(
      shape = railShape,
      tintColor = XmusicGlass.navDockTint(),
      fallbackColor = XmusicGlass.navDockFallback(),
      shadowElevation = railShadowDp,
      modifier = Modifier
        .width(if (carMode) 96.dp else 78.dp)
        .fillMaxHeight()
        .graphicsLayer {
          scaleX = railHoldScale
          scaleY = railHoldScale
        },
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .padding(if (carMode) 6.dp else 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .onSizeChanged { colHeightPx = it.height }
            .pointerInput(tabs.size) {
              val touchSlop = viewConfiguration.touchSlop
              awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (colHeightPx <= 0) return@awaitEachGesture
                val pointerId = down.id
                val downPos = down.position
                var currentPos = downPos
                var cancelledBeforeHold = false

                val earlyExit = withTimeoutOrNull(NAV_DOCK_HOLD_DELAY_MS) {
                  while (true) {
                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == pointerId } ?: run {
                      cancelledBeforeHold = true
                      return@withTimeoutOrNull true
                    }
                    currentPos = change.position
                    if (!change.pressed) {
                      val liftDx = abs(currentPos.x - downPos.x)
                      val liftDy = abs(currentPos.y - downPos.y)
                      if (liftDx <= touchSlop && liftDy <= touchSlop) {
                        railTapPulseToken += 1
                      }
                      cancelledBeforeHold = true
                      return@withTimeoutOrNull true
                    }
                    val dx = abs(currentPos.x - downPos.x)
                    val dy = abs(currentPos.y - downPos.y)
                    if (dy > touchSlop && dy >= dx) {
                      change.consume()
                      return@withTimeoutOrNull false
                    }
                    if (dx > touchSlop && dx > dy) {
                      cancelledBeforeHold = true
                      return@withTimeoutOrNull true
                    }
                  }
                }

                if (cancelledBeforeHold || earlyExit == true) return@awaitEachGesture
                var trackedIdx = latestActiveIndex
                try {
                  val startY = currentPos.y.coerceIn(0f, colHeightPx.toFloat())
                  isHoldingRail = true
                  scrubCenterPx = startY
                  haptics.perform(HapticType.LIGHT)
                  val firstIdx = resolveScrubIndex(startY, colHeightPx.toFloat(), tabs.size)
                  scrubHoverIndex = firstIdx
                  if (firstIdx != trackedIdx) {
                    trackedIdx = firstIdx
                    haptics.perform(HapticType.TICK)
                  }
                  while (true) {
                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                    change.consume()
                    val nextY = change.position.y.coerceIn(0f, colHeightPx.toFloat())
                    scrubCenterPx = nextY
                    val hitIdx = resolveScrubIndex(nextY, colHeightPx.toFloat(), tabs.size)
                    scrubHoverIndex = hitIdx
                    if (hitIdx != trackedIdx) {
                      trackedIdx = hitIdx
                      haptics.perform(HapticType.TICK)
                    }
                    if (!change.pressed) break
                  }
                  if (trackedIdx != latestActiveIndex) {
                    latestOnSelectTab(tabs[trackedIdx])
                  }
                } finally {
                  isHoldingRail = false
                  scrubCenterPx = null
                  scrubHoverIndex = null
                }
              }
            },
        ) {
          if (colHeightPx > 0 && jelly.lengthPx > 0f) {
            val pillHeightDp = with(density) { jelly.lengthPx.toDp() }
            Box(
              modifier = Modifier
                .align(Alignment.TopCenter)
                .offset { IntOffset(0, jelly.startPx.roundToInt()) }
                .fillMaxWidth()
                .height(pillHeightDp)
                .graphicsLayer {
                  scaleX = jelly.crossAxisScale * scrubPopScale
                  scaleY = if (isScrubbing && !reducedMotion) 1.02f else 1f
                }
                .clip(pillShape)
                .background(XmusicGlass.navActivePill()),
            )
          }

          Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            tabs.forEachIndexed { idx, tab ->
              val active = idx == visualActiveIndex
              val interactionSource = remember(tab) { MutableInteractionSource() }
              val pressed by interactionSource.collectIsPressedAsState()
              val pressScale by animateFloatAsState(
                targetValue = if (pressed && !isScrubbing && !reducedMotion) 0.90f else 1f,
                animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
                label = "railTabScale",
              )
              Column(
                modifier = Modifier
                  .weight(1f)
                  .fillMaxWidth()
                  .testTag(tab.tag)
                  .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                  }
                  .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                  ) {
                    if (!active) {
                      haptics.perform(HapticType.TICK)
                      onSelectTab(tab)
                    }
                  },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
              ) {
                val iconScale by animateFloatAsState(
                  targetValue = if (active && !reducedMotion) 1.08f else 1f,
                  animationSpec = XmusicMotion.expressiveBounce(),
                  label = "railIconScale",
                )
                NavTabAnimatedIcon(
                  tab = tab,
                  selected = active,
                  tint = if (active) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                  iconSize = if (carMode) 25.dp else 21.dp,
                  baseScale = iconScale,
                )
                Spacer(Modifier.height(if (carMode) 4.dp else 3.dp))
                Text(
                  text = stringResource(tab.labelRes),
                  color = if (active) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                  fontSize = if (carMode) 12.5.sp else 11.sp,
                  fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.padding(horizontal = 3.dp),
                )
              }
            }
          }
        }

        if (carMode) {
          Box(
            modifier = Modifier
              .fillMaxWidth(0.56f)
              .padding(vertical = 6.dp)
              .height(1.dp)
              .background(scheme.outlineVariant.copy(alpha = 0.45f)),
          )
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 4.dp),
          ) {
            if (hasActiveTrack) {
              val carCoverBouncy = rememberBouncyClickState(dipScale = 0.86f, dipMs = 60, dampingRatio = 0.36f, stiffness = 430f)
              val latestOpenPlayDetail by rememberUpdatedState(onOpenPlayDetail)
              Box(
                modifier = Modifier
                  .size(48.dp)
                  .graphicsLayer {
                    scaleX = carCoverBouncy.scale
                    scaleY = carCoverBouncy.scale
                  }
                  .clip(RoundedCornerShape(16.dp))
                  .background(if (isPlaying) scheme.primaryContainer else scheme.surfaceContainerHighest.copy(alpha = 0.72f))
                  .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                  ) {
                    if (carCoverBouncy.isPending) return@clickable
                    haptics.perform(HapticType.LIGHT)
                    carCoverBouncy.trigger(150L) { latestOpenPlayDetail() }
                  }
                  .testTag("car_rail_now_playing"),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Rounded.MusicNote,
                  contentDescription = stringResource(R.string.car_mode_open_player),
                  tint = if (isPlaying) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                  modifier = Modifier.size(22.dp),
                )
                if (!currentTrackImg.isNullOrBlank()) {
                  AsyncImage(
                    model = currentTrackImg,
                    contentDescription = stringResource(R.string.car_mode_open_player),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                  )
                }
              }
            }
            BadgedBox(
              badge = {
                if (hasUpdate) {
                  Badge(
                    containerColor = extra.updateDot,
                    modifier = Modifier
                      .offset(x = (-6).dp, y = 6.dp)
                      .size(9.dp)
                      .border(1.5.dp, scheme.surfaceContainerHigh, CircleShape)
                      .testTag("car_rail_settings_update_dot"),
                  )
                }
              },
            ) {
              ExpressiveIconButton(
                onClick = onOpenSettings,
                size = 48.dp,
                backgroundColor = scheme.surfaceContainerHighest.copy(alpha = 0.72f),
                contentColor = scheme.onSurfaceVariant,
                icon = Icons.Rounded.Settings,
                iconSize = 23.dp,
                iconMotion = ExpressiveIconMotion.SpinGear,
                actionDelayMs = 190L,
                contentDescription = stringResource(R.string.nav_setting),
                modifier = Modifier.testTag("car_rail_settings"),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun NavTabAnimatedIcon(
  tab: HomeTab,
  selected: Boolean,
  tint: Color,
  iconSize: Dp,
  baseScale: Float = 1f,
) {
  val context = LocalContext.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val density = LocalDensity.current
  var prevSelected by remember(tab) { mutableStateOf(selected) }
  val rot = remember(tab) { Animatable(0f) }
  val scaleXAnim = remember(tab) { Animatable(1f) }
  val scaleYAnim = remember(tab) { Animatable(1f) }
  val tyAnim = remember(tab) { Animatable(0f) }

  LaunchedEffect(selected, reducedMotion) {
    val wasSelected = prevSelected
    prevSelected = selected
    if (reducedMotion || !selected || wasSelected) return@LaunchedEffect

    when (tab) {
      HomeTab.SEARCH -> {
        rot.animateTo(
          targetValue = 0f,
          animationSpec = keyframes {
            durationMillis = 340
            0f at 0
            -14f at 85
            9f at 195
            0f at 340
          },
        )
      }
      HomeTab.SONGLIST -> {
        rot.snapTo(45f)
        rot.animateTo(
          targetValue = 0f,
          animationSpec = spring(dampingRatio = 0.48f, stiffness = 260f),
        )
      }
      HomeTab.TOP -> {
        val jumpPx = with(density) { -3.5.dp.toPx() }
        launch {
          tyAnim.animateTo(jumpPx, tween(95, easing = FastOutSlowInEasing))
          tyAnim.animateTo(0f, XmusicMotion.expressiveBounce())
        }
        scaleYAnim.animateTo(1.14f, tween(95, easing = FastOutSlowInEasing))
        scaleYAnim.animateTo(1f, XmusicMotion.expressiveBounce())
      }
      HomeTab.LOVE -> {
        launch {
          scaleXAnim.animateTo(1.24f, tween(100, easing = FastOutSlowInEasing))
          scaleXAnim.animateTo(1f, spring(dampingRatio = 0.40f, stiffness = 420f))
        }
        scaleYAnim.animateTo(1.24f, tween(100, easing = FastOutSlowInEasing))
        scaleYAnim.animateTo(1f, spring(dampingRatio = 0.40f, stiffness = 420f))
      }
    }
  }

  Icon(
    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
    contentDescription = stringResource(tab.labelRes),
    tint = tint,
    modifier = Modifier
      .size(iconSize)
      .graphicsLayer {
        rotationZ = rot.value
        scaleX = baseScale * scaleXAnim.value
        scaleY = baseScale * scaleYAnim.value
        translationY = tyAnim.value
      },
  )
}
