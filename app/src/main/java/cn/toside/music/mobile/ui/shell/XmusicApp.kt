package cn.toside.music.mobile.ui.shell

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Leaderboard
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.toside.music.mobile.R
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.core.AppLanguage
import cn.toside.music.mobile.core.LocaleManager
import cn.toside.music.mobile.data.download.DownloadTaskItem
import cn.toside.music.mobile.data.local.LocalScanState
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.player.PlaybackUiState
import cn.toside.music.mobile.data.storage.AppSettings
import cn.toside.music.mobile.data.storage.CacheManagerRepository
import cn.toside.music.mobile.data.storage.CacheStats
import cn.toside.music.mobile.data.storage.ThemeMode
import cn.toside.music.mobile.data.storage.UserPlaylistInfo
import cn.toside.music.mobile.data.userapi.UserApiInfo
import cn.toside.music.mobile.data.userapi.UserApiStatus
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonGroup
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.components.m3e.ExpressiveGroupOption
import cn.toside.music.mobile.ui.components.m3e.ExpressiveIconButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveSwitch
import cn.toside.music.mobile.ui.components.m3e.FluidBackdrop
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardGroup
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardItem
import cn.toside.music.mobile.ui.dialog.AddToPlaylistSheet
import cn.toside.music.mobile.ui.dialog.CommentsSheet
import cn.toside.music.mobile.ui.dialog.LocalTagEditorSheet
import cn.toside.music.mobile.ui.dialog.SleepTimerSheet
import cn.toside.music.mobile.ui.dialog.TrackActionSheet
import cn.toside.music.mobile.ui.screen.detail.PlayDetailOverlay
import cn.toside.music.mobile.ui.screen.home.LeaderboardScreen
import cn.toside.music.mobile.ui.screen.home.MyLibraryScreen
import cn.toside.music.mobile.ui.screen.home.SearchScreen
import cn.toside.music.mobile.ui.screen.home.SongListScreen
import cn.toside.music.mobile.ui.theme.LocalXmusicHaptics
import cn.toside.music.mobile.ui.theme.XmusicMotion
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import cn.toside.music.mobile.ui.theme.XmusicTheme
import cn.toside.music.mobile.ui.theme.XmusicThemeSeeds
import cn.toside.music.mobile.utils.HapticType
import cn.toside.music.mobile.widget.XmusicCapsuleWidgetProvider
import cn.toside.music.mobile.widget.XmusicCardWidgetProvider
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

private data class PlaylistPickRequest(
  val tracks: List<MusicTrack>,
  val moveFromListId: String?,
)

private const val DEFAULT_TEST_SOURCE_URL = "https://m-api.ceseet.me/script"

enum class HomeTab(
  val tag: String,
  @param:StringRes val labelRes: Int,
  val icon: ImageVector,
) {
  SEARCH("nav_search", R.string.nav_search, Icons.Rounded.Search),
  SONGLIST("nav_songlist", R.string.nav_songlist, Icons.Rounded.Album),
  TOP("nav_top", R.string.nav_top, Icons.Rounded.Leaderboard),
  LOVE("nav_love", R.string.nav_love, Icons.Rounded.Favorite),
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
  val activeLibraryTracks by AppGraph.playlistRepository.activeTracks.collectAsStateWithLifecycle()
  val playlistCounts by AppGraph.playlistRepository.playlistCounts.collectAsStateWithLifecycle()
  val downloadTasks by AppGraph.trackDownloadManager.tasks.collectAsStateWithLifecycle()
  val localScanState by AppGraph.localMusicRepository.scanState.collectAsStateWithLifecycle()
  val cacheStats by AppGraph.cacheManagerRepository.stats.collectAsStateWithLifecycle()
  val userApis by AppGraph.userApiRepository.apis.collectAsStateWithLifecycle()
  val userApiStatus by AppGraph.userApiRepository.status.collectAsStateWithLifecycle()
  val searchHistory by AppGraph.searchHistoryRepository.history.collectAsStateWithLifecycle()

  var activeTab by rememberSaveable { mutableStateOf(HomeTab.SEARCH) }
  var showSettingsSheet by rememberSaveable { mutableStateOf(false) }
  var showPlayDetail by rememberSaveable { mutableStateOf(false) }
  var actionTrack by remember { mutableStateOf<MusicTrack?>(null) }
  var commentsTrack by remember { mutableStateOf<MusicTrack?>(null) }
  var showSleepTimerSheet by rememberSaveable { mutableStateOf(false) }
  var pendingPlaylistRequest by remember { mutableStateOf<PlaylistPickRequest?>(null) }
  var tagEditorTrack by remember { mutableStateOf<MusicTrack?>(null) }

  XmusicTheme(
    settings = settings,
    coverSeedColor = playbackState.coverSeedColor,
  ) {
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(
      modifier = Modifier
        .fillMaxSize()
        .background(scheme.background)
        .semantics { testTagsAsResourceId = true },
    ) {
      val isHorizontal = maxWidth >= 600.dp && (maxWidth / maxHeight) > 1.15f

      FluidBackdrop(
        enabled = settings.dynamicBg,
        playing = playbackState.isPlaying,
        occluded = showSettingsSheet || showPlayDetail,
        coverPaletteColors = playbackState.coverPaletteColors,
        modifier = Modifier.fillMaxSize(),
      )

      if (isHorizontal) {
        Row(modifier = Modifier.fillMaxSize()) {
          val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
          NavigationRail(
            containerColor = scheme.surfaceContainerLow,
            modifier = Modifier
              .fillMaxHeight()
              .padding(top = safeInsets.calculateTopPadding()),
          ) {
            Spacer(Modifier.height(XmusicSpacing.md))
            HomeTab.entries.forEach { tab ->
              NavigationRailItem(
                selected = activeTab == tab,
                onClick = { activeTab = tab },
                icon = { Icon(tab.icon, contentDescription = stringResource(tab.labelRes)) },
                label = {
                  Text(
                    text = stringResource(tab.labelRes),
                    fontSize = 11.5.sp,
                    fontWeight = if (activeTab == tab) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                },
                modifier = Modifier.testTag(tab.tag),
              )
            }
          }
          Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            HomeTopBar(
              title = stringResource(activeTab.labelRes),
              apiStatus = userApiStatus,
              onOpenSettings = { showSettingsSheet = true },
            )
            HomeTabContent(
              activeTab = activeTab,
              playbackState = playbackState,
              selectedListId = selectedListId,
              activeLibraryTracks = activeLibraryTracks,
              userPlaylists = userPlaylists,
              playlistCounts = playlistCounts,
              favoriteIds = favoriteIds,
              downloadedIds = downloadedIds,
              downloadTasks = downloadTasks,
              localScanState = localScanState,
              searchHistory = searchHistory,
              onOpenTrackActions = { track -> actionTrack = track },
              onBatchAddToPlaylist = { list ->
                pendingPlaylistRequest = PlaylistPickRequest(list, moveFromListId = null)
              },
              onBatchMoveToPlaylist = { list ->
                pendingPlaylistRequest = PlaylistPickRequest(list, moveFromListId = selectedListId)
              },
              modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            FloatingPlayerBar(
              state = playbackState,
              isFavorite = playbackState.currentTrack?.id in favoriteIds,
              isHorizontal = true,
              onOpenDetail = { showPlayDetail = true },
              onTogglePlay = { AppGraph.playbackManager.togglePlayPause() },
              onNext = { AppGraph.playbackManager.playNext() },
              onToggleFavorite = { AppGraph.playbackManager.toggleCurrentFavorite() },
            )
          }
        }
      } else {
        Column(modifier = Modifier.fillMaxSize()) {
          HomeTopBar(
            title = stringResource(activeTab.labelRes),
            apiStatus = userApiStatus,
            onOpenSettings = { showSettingsSheet = true },
          )
          HomeTabContent(
            activeTab = activeTab,
            playbackState = playbackState,
            selectedListId = selectedListId,
            activeLibraryTracks = activeLibraryTracks,
            userPlaylists = userPlaylists,
            playlistCounts = playlistCounts,
            favoriteIds = favoriteIds,
            downloadedIds = downloadedIds,
            downloadTasks = downloadTasks,
            localScanState = localScanState,
            searchHistory = searchHistory,
            onOpenTrackActions = { track -> actionTrack = track },
            onBatchAddToPlaylist = { list ->
              pendingPlaylistRequest = PlaylistPickRequest(list, moveFromListId = null)
            },
            onBatchMoveToPlaylist = { list ->
              pendingPlaylistRequest = PlaylistPickRequest(list, moveFromListId = selectedListId)
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
          )
          FloatingPlayerBar(
            state = playbackState,
            isFavorite = playbackState.currentTrack?.id in favoriteIds,
            isHorizontal = false,
            onOpenDetail = { showPlayDetail = true },
            onTogglePlay = { AppGraph.playbackManager.togglePlayPause() },
            onNext = { AppGraph.playbackManager.playNext() },
            onToggleFavorite = { AppGraph.playbackManager.toggleCurrentFavorite() },
          )
          BottomNavBar(
            activeTab = activeTab,
            onSelectTab = { activeTab = it },
          )
        }
      }

      AnimatedVisibility(
        visible = showPlayDetail,
        enter = slideInVertically(initialOffsetY = { it / 3 }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it / 3 }) + fadeOut(),
      ) {
        PlayDetailOverlay(
          state = playbackState,
          dynamicBg = settings.dynamicBg,
          showTranslation = settings.showLyricTranslation,
          showRoma = settings.showLyricRoma,
          visualizerMode = settings.visualizerMode,
          isFavorite = playbackState.currentTrack?.id in favoriteIds,
          onDismiss = { showPlayDetail = false },
          onTogglePlayPause = { AppGraph.playbackManager.togglePlayPause() },
          onPrev = { AppGraph.playbackManager.playPrevious() },
          onNext = { AppGraph.playbackManager.playNext() },
          onSeekTo = { sec -> AppGraph.playbackManager.seekTo(sec) },
          onCyclePlayMode = { AppGraph.playbackManager.cyclePlayMode() },
          onToggleFavorite = { AppGraph.playbackManager.toggleCurrentFavorite() },
          onPlayQueueIndex = { idx -> AppGraph.playbackManager.playFromQueueIndex(idx) },
          onOpenComments = { commentsTrack = playbackState.currentTrack },
          onOpenSleepTimer = { showSleepTimerSheet = true },
          onCycleVisualizerMode = {
            val order = listOf("off", "ambient", "bars", "ribbon")
            val nextIdx = (order.indexOf(settings.visualizerMode) + 1) % order.size
            AppGraph.settingsRepository.update { it.copy(visualizerMode = order[nextIdx]) }
          },
          onOpenSettings = { showSettingsSheet = true },
        )
      }

      if (showSettingsSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
          onDismissRequest = { showSettingsSheet = false },
          sheetState = sheetState,
          containerColor = scheme.surfaceContainerLow,
          scrimColor = scheme.scrim,
          shape = RoundedCornerShape(topStart = XmusicRadius.xl, topEnd = XmusicRadius.xl),
        ) {
          SettingsSheetContent(
            settings = settings,
            apis = userApis,
            apiStatus = userApiStatus,
            cacheStats = cacheStats,
            onClose = { showSettingsSheet = false },
          )
        }
      }

      val activeActionTrack = actionTrack
      if (activeActionTrack != null) {
        TrackActionSheet(
          track = activeActionTrack,
          isFavorite = activeActionTrack.id in favoriteIds,
          isDownloaded = activeActionTrack.id in downloadedIds,
          activePlaylistId = if (activeTab == HomeTab.LOVE) selectedListId else null,
          onPlayNext = { t -> AppGraph.playbackManager.enqueueNext(t) },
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
            AppGraph.playlistRepository.removeTracksFromPlaylist(selectedListId, listOf(t.id))
          },
          onDismiss = { actionTrack = null },
        )
      }

      val activeCommentsTrack = commentsTrack
      if (activeCommentsTrack != null) {
        CommentsSheet(
          track = activeCommentsTrack,
          onDismiss = { commentsTrack = null },
        )
      }

      if (showSleepTimerSheet) {
        SleepTimerSheet(
          remainingSec = playbackState.sleepTimerRemainingSec,
          waitTrackEnd = playbackState.sleepTimerWaitTrackEnd,
          onStartTimer = { mins, waitEnd -> AppGraph.playbackManager.startSleepTimer(mins, waitEnd) },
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
            pendingPlaylistRequest = null
          },
          onSelectPlaylist = { targetId ->
            val fromId = playlistReq.moveFromListId
            if (fromId != null) {
              AppGraph.playlistRepository.moveTracksBetweenPlaylists(fromId, targetId, playlistReq.tracks)
            } else {
              AppGraph.playlistRepository.addTracksToPlaylist(targetId, playlistReq.tracks, atTop = true)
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
    }
  }
}

@Composable
private fun HomeTabContent(
  activeTab: HomeTab,
  playbackState: PlaybackUiState,
  selectedListId: String,
  activeLibraryTracks: List<MusicTrack>,
  userPlaylists: List<UserPlaylistInfo>,
  playlistCounts: Map<String, Int>,
  favoriteIds: Set<String>,
  downloadedIds: Set<String>,
  downloadTasks: List<DownloadTaskItem>,
  localScanState: LocalScanState,
  searchHistory: List<String>,
  onOpenTrackActions: (MusicTrack) -> Unit,
  onBatchAddToPlaylist: (List<MusicTrack>) -> Unit,
  onBatchMoveToPlaylist: (List<MusicTrack>) -> Unit,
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

  Box(modifier = modifier) {
    when (activeTab) {
      HomeTab.SEARCH -> SearchScreen(
        currentTrackId = currentId,
        favoriteIds = favoriteIds,
        searchHistory = searchHistory,
        onPlayTrack = playAction,
        onToggleFavorite = favAction,
        onOpenTrackActions = onOpenTrackActions,
      )
      HomeTab.SONGLIST -> SongListScreen(
        currentTrackId = currentId,
        favoriteIds = favoriteIds,
        onPlayTrack = playAction,
        onToggleFavorite = favAction,
        onOpenTrackActions = onOpenTrackActions,
        onCollectPlaylist = { item, list ->
          AppGraph.playlistRepository.createUserPlaylist(
            name = item.name,
            source = item.source,
            sourceListId = item.id,
            initialTracks = list,
          )
        },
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
        tracks = activeLibraryTracks,
        userPlaylists = userPlaylists,
        playlistCounts = playlistCounts,
        currentTrackId = currentId,
        favoriteIds = favoriteIds,
        downloadedIds = downloadedIds,
        downloadTasks = downloadTasks,
        localScanState = localScanState,
        onSelectPlaylist = { AppGraph.playlistRepository.selectPlaylist(it) },
        onCreatePlaylist = { name ->
          val created = AppGraph.playlistRepository.createUserPlaylist(name)
          AppGraph.playlistRepository.selectPlaylist(created.id)
        },
        onRenamePlaylist = { id, newName -> AppGraph.playlistRepository.renameUserPlaylist(id, newName) },
        onDeletePlaylist = { id -> AppGraph.playlistRepository.deleteUserPlaylist(id) },
        onMovePlaylist = { id, up -> AppGraph.playlistRepository.moveUserPlaylist(id, up) },
        onSortPlaylist = { id, field, order -> AppGraph.playlistRepository.sortPlaylist(id, field, order) },
        onRemoveTracks = { id, ids -> AppGraph.playlistRepository.removeTracksFromPlaylist(id, ids) },
        onBatchAddToPlaylist = onBatchAddToPlaylist,
        onBatchMoveToPlaylist = onBatchMoveToPlaylist,
        onBatchDownload = { list -> AppGraph.trackDownloadManager.enqueueBatch(list) },
        onRetryDownload = { taskId -> AppGraph.trackDownloadManager.retryDownload(taskId) },
        onCancelDownload = { taskId -> AppGraph.trackDownloadManager.cancelDownload(taskId) },
        onScanLocal = { scope.launch { AppGraph.localMusicRepository.scanLocalAudio() } },
        onScanFolderUri = { uri -> scope.launch { AppGraph.localMusicRepository.scanTreeUri(uri) } },
        onPlayTrack = playAction,
        onToggleFavorite = favAction,
        onOpenTrackActions = onOpenTrackActions,
      )
    }
  }
}

@Composable
private fun HomeTopBar(
  title: String,
  apiStatus: UserApiStatus,
  onOpenSettings: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(top = statusBarTop)
      .height(52.dp)
      .padding(horizontal = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    AnimatedContent(
      targetState = title,
      transitionSpec = {
        (slideInHorizontally { 24 } + fadeIn()) togetherWith (slideOutHorizontally { -24 } + fadeOut())
      },
      label = "headerTitle",
      modifier = Modifier.weight(1f).padding(end = XmusicSpacing.xs),
    ) { targetTitle ->
      Text(
        text = targetTitle,
        color = scheme.onSurface,
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }

    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      val (pillBg, pillFg, pillText) = when (apiStatus) {
        is UserApiStatus.Ready -> Triple(scheme.primaryContainer, scheme.onPrimaryContainer, apiStatus.name)
        is UserApiStatus.Initializing -> Triple(scheme.secondaryContainer, scheme.onSecondaryContainer, "...")
        is UserApiStatus.Failed -> Triple(scheme.errorContainer, scheme.onErrorContainer, "API!")
        UserApiStatus.Idle -> Triple(scheme.surfaceContainerHigh, scheme.onSurfaceVariant, stringResource(R.string.setting_basic_source))
      }
      Box(
        modifier = Modifier
          .testTag("api_status_pill")
          .clip(CircleShape)
          .background(pillBg)
          .clickable(onClick = onOpenSettings)
          .padding(horizontal = 10.dp, vertical = 5.dp),
      ) {
        Text(
          text = pillText,
          color = pillFg,
          fontSize = 11.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      ExpressiveIconButton(
        onClick = onOpenSettings,
        size = 40.dp,
        backgroundColor = scheme.surfaceContainer,
        contentColor = scheme.onSurfaceVariant,
        icon = Icons.Rounded.Settings,
        iconSize = 19.dp,
        contentDescription = stringResource(R.string.nav_setting),
        modifier = Modifier.testTag("btn_settings"),
      )
    }
  }
}

@Composable
private fun FloatingPlayerBar(
  state: PlaybackUiState,
  isFavorite: Boolean,
  isHorizontal: Boolean,
  onOpenDetail: () -> Unit,
  onTogglePlay: () -> Unit,
  onNext: () -> Unit,
  onToggleFavorite: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
  val bottomMargin = if (isHorizontal) 14.dp + navBottom else 8.dp
  val track = state.currentTrack

  Surface(
    shape = RoundedCornerShape(22.dp),
    color = scheme.surfaceContainerHigh,
    shadowElevation = 4.dp,
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 10.dp)
      .padding(top = 4.dp, bottom = bottomMargin)
      .clickable(enabled = track != null, onClick = onOpenDetail)
      .testTag("player_bar"),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 7.dp, horizontal = 9.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier = Modifier
          .size(44.dp)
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

      Column(
        modifier = Modifier
          .weight(1f)
          .padding(horizontal = 10.dp),
      ) {
        Text(
          text = track?.name ?: "Xmusic",
          color = scheme.onSurface,
          fontSize = 15.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        val subText = when {
          state.isLoadingUrl -> stringResource(R.string.player__getting_url)
          state.errorMessage != null -> state.errorMessage
          track != null -> {
            val line = state.lyrics.getOrNull(state.activeLyricIndex)?.text
            if (state.isPlaying && !line.isNullOrBlank()) line else track.singer
          }
          else -> stringResource(R.string.widget_card_idle_artist)
        }
        Text(
          text = subText,
          color = if (state.errorMessage != null) scheme.error else scheme.onSurfaceVariant,
          fontSize = 12.5.sp,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (track != null) {
          ExpressiveIconButton(
            onClick = {
              haptics.perform(HapticType.HEART)
              onToggleFavorite()
            },
            active = isFavorite,
            size = 36.dp,
            backgroundColor = scheme.surfaceContainerHighest,
            contentColor = if (isFavorite) scheme.primary else scheme.onSurfaceVariant,
            icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
            iconSize = 17.dp,
            modifier = Modifier.testTag("player_bar_fav"),
          )
        }
        ExpressiveIconButton(
          onClick = onTogglePlay,
          active = state.isPlaying,
          size = 38.dp,
          backgroundColor = scheme.primary,
          contentColor = scheme.onPrimary,
          icon = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
          iconSize = 20.dp,
          contentDescription = stringResource(if (state.isPlaying) R.string.widget_action_pause else R.string.widget_action_play),
          modifier = Modifier.testTag("player_bar_toggle"),
        )
        ExpressiveIconButton(
          onClick = onNext,
          size = 36.dp,
          backgroundColor = scheme.surfaceContainerHighest,
          contentColor = scheme.onSurfaceVariant,
          icon = Icons.Rounded.SkipNext,
          iconSize = 19.dp,
          contentDescription = stringResource(R.string.widget_action_next),
          modifier = Modifier.testTag("player_bar_next"),
        )
      }
    }
  }
}

@Composable
private fun BottomNavBar(
  activeTab: HomeTab,
  onSelectTab: (HomeTab) -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
  val density = LocalDensity.current
  val pillWidth = 58.dp
  val pillHeight = 30.dp

  var rowWidthPx by remember { mutableStateOf(0) }
  val slotWidthDp = with(density) {
    if (rowWidthPx > 0) (rowWidthPx / HomeTab.entries.size.toFloat()).toDp() else 80.dp
  }
  val activeIndex = HomeTab.entries.indexOf(activeTab).coerceAtLeast(0)
  val targetOffsetDp = slotWidthDp * activeIndex + (slotWidthDp - pillWidth) / 2f
  val animatedOffset by animateDpAsState(
    targetValue = targetOffsetDp,
    animationSpec = spring(
      dampingRatio = 0.68f,
      stiffness = Spring.StiffnessMediumLow,
    ),
    label = "navPillX",
  )

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .background(scheme.surfaceContainerLow)
      .padding(horizontal = 8.dp)
      .padding(top = 10.dp, bottom = 8.dp + navBottom),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .onSizeChanged { rowWidthPx = it.width },
    ) {
      if (rowWidthPx > 0) {
        Box(
          modifier = Modifier
            .offset { IntOffset(animatedOffset.roundToPx(), 0) }
            .size(width = pillWidth, height = pillHeight)
            .clip(CircleShape)
            .background(scheme.secondaryContainer),
        )
      }

      Row(modifier = Modifier.fillMaxWidth()) {
        HomeTab.entries.forEach { tab ->
          val active = tab == activeTab
          val interactionSource = remember(tab) { MutableInteractionSource() }
          val pressed by interactionSource.collectIsPressedAsState()
          val pressScale by animateFloatAsState(
            targetValue = if (pressed) 0.91f else 1f,
            animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
            label = "navTabScale",
          )

          Column(
            modifier = Modifier
              .weight(1f)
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
          ) {
            Box(
              modifier = Modifier
                .size(width = pillWidth, height = pillHeight)
                .padding(bottom = 3.dp),
              contentAlignment = Alignment.Center,
            ) {
              Icon(
                imageVector = tab.icon,
                contentDescription = stringResource(tab.labelRes),
                tint = if (active) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
              )
            }
            Text(
              text = stringResource(tab.labelRes),
              color = if (active) scheme.onSurface else scheme.onSurfaceVariant,
              fontSize = 11.5.sp,
              fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SettingsSheetContent(
  settings: AppSettings,
  apis: List<UserApiInfo>,
  apiStatus: UserApiStatus,
  cacheStats: CacheStats,
  onClose: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val haptics = LocalXmusicHaptics.current
  val scope = rememberCoroutineScope()

  var urlInput by rememberSaveable { mutableStateOf(DEFAULT_TEST_SOURCE_URL) }
  var importing by remember { mutableStateOf(false) }
  var importError by remember { mutableStateOf<String?>(null) }
  var widgetPinMessage by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(Unit) {
    AppGraph.cacheManagerRepository.refreshStats()
  }

  fun importSource(url: String) {
    if (importing) return
    importing = true
    importError = null
    scope.launch {
      try {
        AppGraph.userApiRepository.importFromUrl(url)
      } catch (e: Exception) {
        importError = e.message ?: "Import failed"
      } finally {
        importing = false
      }
    }
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxWidth()
      .semantics { testTagsAsResourceId = true }
      .testTag("settings_sheet"),
    contentPadding = PaddingValues(
      start = XmusicSpacing.md,
      end = XmusicSpacing.md,
      bottom = XmusicSpacing.xl,
    ),
    verticalArrangement = Arrangement.spacedBy(XmusicSpacing.md),
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.nav_setting),
          color = scheme.onSurface,
          fontSize = 20.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        ExpressiveButton(
          text = stringResource(R.string.close),
          onClick = onClose,
          variant = ExpressiveButtonVariant.Tonal,
          size = ExpressiveButtonSize.Sm,
          icon = Icons.Rounded.Close,
          modifier = Modifier.testTag("settings_close"),
        )
      }
    }

    // Custom Music Source (UserApi)
    item {
      SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
        SegmentedCardItem(index = 0, count = 3, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = stringResource(R.string.setting_basic_source),
                color = scheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
              )
              val statusLabel = when (apiStatus) {
                is UserApiStatus.Ready -> "${apiStatus.name} · ${stringResource(R.string.setting_basic_source_status_success)}"
                is UserApiStatus.Initializing -> stringResource(R.string.setting_basic_source_status_initing)
                is UserApiStatus.Failed -> "${stringResource(R.string.setting_basic_source_status_failed)}: ${apiStatus.error}"
                UserApiStatus.Idle -> stringResource(R.string.setting_basic_source_title)
              }
              Text(
                text = statusLabel,
                color = when (apiStatus) {
                  is UserApiStatus.Ready -> scheme.primary
                  is UserApiStatus.Failed -> scheme.error
                  else -> scheme.onSurfaceVariant
                },
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                  .padding(start = 8.dp)
                  .testTag("settings_api_status"),
              )
            }

            Spacer(Modifier.height(XmusicSpacing.xs))

            OutlinedTextField(
              value = urlInput,
              onValueChange = { urlInput = it },
              singleLine = true,
              label = { Text("Script URL", fontSize = 12.sp) },
              modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_url_input"),
            )

            Spacer(Modifier.height(XmusicSpacing.xs))

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              ExpressiveButton(
                text = if (importing) "..." else stringResource(R.string.setting_basic_source_manage),
                onClick = { importSource(urlInput) },
                enabled = !importing && urlInput.isNotBlank(),
                variant = ExpressiveButtonVariant.Filled,
                size = ExpressiveButtonSize.Sm,
                modifier = Modifier.testTag("btn_import_source"),
              )
              ExpressiveButton(
                text = stringResource(R.string.setting_basic_source_test),
                onClick = {
                  urlInput = DEFAULT_TEST_SOURCE_URL
                  importSource(DEFAULT_TEST_SOURCE_URL)
                },
                enabled = !importing,
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                modifier = Modifier.testTag("btn_test_source"),
              )
              if (importing) {
                CircularProgressIndicator(
                  color = scheme.primary,
                  modifier = Modifier.size(18.dp),
                  strokeWidth = 2.dp,
                )
              }
            }

            if (importError != null) {
              Spacer(Modifier.height(6.dp))
              Text(
                text = importError.orEmpty(),
                color = scheme.error,
                fontSize = 12.sp,
              )
            }

            if (apis.isNotEmpty()) {
              Spacer(Modifier.height(XmusicSpacing.sm))
              apis.forEach { api ->
                val isSelected = settings.apiSource == api.id
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_api_item_${api.id}")
                    .clip(RoundedCornerShape(XmusicRadius.sm))
                    .background(if (isSelected) scheme.primaryContainer.copy(alpha = 0.65f) else scheme.surfaceContainerHigh)
                    .clickable { AppGraph.userApiRepository.activateApi(api.id) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  if (isSelected) {
                    Icon(
                      imageVector = Icons.Rounded.CheckCircle,
                      contentDescription = null,
                      tint = scheme.primary,
                      modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                  }
                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = "${api.name} ${api.version}".trim(),
                      color = scheme.onSurface,
                      fontSize = 13.sp,
                      fontWeight = FontWeight.Medium,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    if (api.description.isNotBlank()) {
                      Text(
                        text = api.description,
                        color = scheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                  }
                  IconButton(
                    onClick = { AppGraph.userApiRepository.removeApi(api.id) },
                    modifier = Modifier.size(32.dp),
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.DeleteOutline,
                      contentDescription = null,
                      tint = scheme.onSurfaceVariant,
                      modifier = Modifier.size(17.dp),
                    )
                  }
                }
                Spacer(Modifier.height(4.dp))
              }
            }
          }
        }

        SegmentedCardItem(index = 1, count = 4, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_play_play_quality),
              color = scheme.onSurface,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            ExpressiveButtonGroup(
              options = listOf(
                ExpressiveGroupOption("128k", "128k", testTag = "quality_128k"),
                ExpressiveGroupOption("320k", "320k", testTag = "quality_320k"),
                ExpressiveGroupOption("flac", "FLAC", testTag = "quality_flac"),
                ExpressiveGroupOption("flac24bit", "24bit", testTag = "quality_flac24bit"),
              ),
              selectedId = settings.playQuality,
              onSelect = { q -> AppGraph.settingsRepository.update { it.copy(playQuality = q) } },
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }

        SegmentedCardItem(index = 2, count = 4, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_play_show_translation),
              color = scheme.onSurface,
              fontSize = 14.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm),
            )
            ExpressiveSwitch(
              checked = settings.showLyricTranslation,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(showLyricTranslation = enabled) }
              },
            )
          }
        }

        SegmentedCardItem(index = 3, count = 4, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_play_show_roma),
              color = scheme.onSurface,
              fontSize = 14.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm),
            )
            ExpressiveSwitch(
              checked = settings.showLyricRoma,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(showLyricRoma = enabled) }
              },
            )
          }
        }
      }
    }

    // Theme & Appearance
    item {
      SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
        SegmentedCardItem(index = 0, count = 5, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_basic_theme_mode),
              color = scheme.onSurface,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            ExpressiveButtonGroup(
              options = listOf(
                ExpressiveGroupOption(ThemeMode.SYSTEM, stringResource(R.string.setting_basic_theme_mode_system), testTag = "theme_system"),
                ExpressiveGroupOption(ThemeMode.LIGHT, stringResource(R.string.setting_basic_theme_mode_light), testTag = "theme_light"),
                ExpressiveGroupOption(ThemeMode.DARK, stringResource(R.string.setting_basic_theme_mode_dark), testTag = "theme_dark"),
              ),
              selectedId = settings.themeMode,
              onSelect = { mode ->
                AppGraph.settingsRepository.update { it.copy(themeMode = mode) }
              },
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }

        SegmentedCardItem(index = 1, count = 5, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_basic_theme_seed),
              color = scheme.onSurface,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(XmusicSpacing.xs),
            ) {
              XmusicThemeSeeds.options.forEach { option ->
                val selected = settings.themeSeedId == option.id && settings.customSeedColor == null
                Column(
                  modifier = Modifier
                    .weight(1f)
                    .testTag("seed_${option.id}")
                    .clip(RoundedCornerShape(XmusicRadius.sm))
                    .clickable {
                      haptics.perform(HapticType.TICK)
                      AppGraph.settingsRepository.update {
                        it.copy(themeSeedId = option.id, customSeedColor = null)
                      }
                    }
                    .padding(vertical = 6.dp),
                  horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                  Box(
                    modifier = Modifier
                      .size(28.dp)
                      .clip(CircleShape)
                      .background(option.seed)
                      .then(
                        if (selected) Modifier.border(2.5.dp, scheme.onSurface, CircleShape)
                        else Modifier,
                      ),
                  )
                  Spacer(Modifier.height(4.dp))
                  Text(
                    text = stringResource(option.nameRes),
                    color = if (selected) scheme.onSurface else scheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
            }
          }
        }

        SegmentedCardItem(index = 2, count = 5, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_basic_theme_dynamic_bg),
              color = scheme.onSurface,
              fontSize = 14.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm),
            )
            ExpressiveSwitch(
              checked = settings.dynamicBg,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(dynamicBg = enabled) }
              },
            )
          }
        }

        SegmentedCardItem(index = 3, count = 5, modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.setting_common_enable_haptics),
              color = scheme.onSurface,
              fontSize = 14.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f).padding(end = XmusicSpacing.sm),
            )
            ExpressiveSwitch(
              checked = settings.enableHaptics,
              onCheckedChange = { enabled ->
                AppGraph.settingsRepository.update { it.copy(enableHaptics = enabled) }
              },
            )
          }
        }

        SegmentedCardItem(index = 4, count = 5, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.play_detail_setting_visualizer),
              color = scheme.onSurface,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            ExpressiveButtonGroup(
              options = listOf(
                ExpressiveGroupOption("off", stringResource(R.string.play_detail_setting_visualizer_off), testTag = "vis_off"),
                ExpressiveGroupOption("ambient", stringResource(R.string.play_detail_setting_visualizer_ambient), testTag = "vis_ambient"),
                ExpressiveGroupOption("bars", stringResource(R.string.play_detail_setting_visualizer_bars), testTag = "vis_bars"),
                ExpressiveGroupOption("ribbon", stringResource(R.string.play_detail_setting_visualizer_ribbon), testTag = "vis_ribbon"),
              ),
              selectedId = settings.visualizerMode,
              onSelect = { mode ->
                AppGraph.settingsRepository.update { it.copy(visualizerMode = mode) }
              },
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }
      }
    }

    // Language
    item {
      SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
        SegmentedCardItem(index = 0, count = 1, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_basic_lang),
              color = scheme.onSurface,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            val currentLang = AppLanguage.fromSetting(settings.langId)
            ExpressiveButtonGroup(
              options = listOf(
                ExpressiveGroupOption(AppLanguage.SYSTEM, stringResource(R.string.setting_basic_theme_mode_system), testTag = "lang_system"),
                ExpressiveGroupOption(AppLanguage.ZH_CN, "简体中文", testTag = "lang_zh_cn"),
                ExpressiveGroupOption(AppLanguage.ZH_TW, "繁體中文", testTag = "lang_zh_tw"),
                ExpressiveGroupOption(AppLanguage.EN_US, "English", testTag = "lang_en_us"),
              ),
              selectedId = currentLang,
                onSelect = { lang ->
                AppGraph.settingsRepository.update { it.copy(langId = lang.settingValue) }
                LocaleManager.applyLanguage(lang.settingValue)
              },
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }
      }
    }

    // Storage & Cache Management (M3)
    item {
      SegmentedCardGroup(
        modifier = Modifier
          .fillMaxWidth()
          .testTag("settings_storage_cache_section"),
      ) {
        SegmentedCardItem(index = 0, count = 2, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                text = stringResource(R.string.setting_storage_cache),
                color = scheme.onSurface,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = CacheManagerRepository.formatBytes(cacheStats.totalCacheBytes),
                color = scheme.primary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("settings_cache_total_text"),
              )
            }
            Spacer(Modifier.height(6.dp))
            Text(
              text = "${stringResource(R.string.settings_cache_media)}: ${CacheManagerRepository.formatBytes(cacheStats.mediaCacheBytes)} · " +
                "${stringResource(R.string.settings_cache_app)}: ${CacheManagerRepository.formatBytes(cacheStats.appCacheBytes)}",
              color = scheme.onSurfaceVariant,
              fontSize = 12.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = "${stringResource(R.string.settings_cache_downloads)}: ${CacheManagerRepository.formatBytes(cacheStats.downloadsBytes)} (${cacheStats.downloadsCount})",
              color = scheme.onSurfaceVariant,
              fontSize = 12.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            ExpressiveButton(
              text = if (cacheStats.isClearing) "..." else stringResource(R.string.setting_storage_cache_clear_all),
              icon = Icons.Rounded.DeleteOutline,
              variant = ExpressiveButtonVariant.Tonal,
              size = ExpressiveButtonSize.Sm,
              enabled = !cacheStats.isClearing,
              onClick = { AppGraph.cacheManagerRepository.clearAllCaches() },
              modifier = Modifier.testTag("settings_clear_cache_btn"),
            )
          }
        }

        SegmentedCardItem(index = 1, count = 2, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.setting_storage_cache_limit),
              color = scheme.onSurface,
              fontSize = 14.sp,
              fontWeight = FontWeight.Medium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            ExpressiveButtonGroup(
              options = listOf(
                ExpressiveGroupOption(0, stringResource(R.string.setting_storage_cache_off), testTag = "cache_limit_0"),
                ExpressiveGroupOption(512, "512M", testTag = "cache_limit_512"),
                ExpressiveGroupOption(1024, "1G", testTag = "cache_limit_1024"),
                ExpressiveGroupOption(2048, "2G", testTag = "cache_limit_2048"),
                ExpressiveGroupOption(4096, "4G", testTag = "cache_limit_4096"),
              ),
              selectedId = settings.cacheMaxSizeMb.let { mb ->
                when (mb) {
                  0, 512, 1024, 2048, 4096 -> mb
                  else -> 1024
                }
              },
              onSelect = { mb ->
                AppGraph.settingsRepository.update { it.copy(cacheMaxSizeMb = mb) }
              },
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }
      }
    }

    // Desktop Widgets Pinning (M3)
    item {
      SegmentedCardGroup(
        modifier = Modifier
          .fillMaxWidth()
          .testTag("settings_widgets_section"),
      ) {
        SegmentedCardItem(index = 0, count = 1, modifier = Modifier.fillMaxWidth()) {
          Column(modifier = Modifier.padding(XmusicSpacing.md)) {
            Text(
              text = stringResource(R.string.settings_widgets_title),
              color = scheme.onSurface,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              ExpressiveButton(
                text = stringResource(R.string.settings_widget_pin_capsule),
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                onClick = {
                  val mgr = AppWidgetManager.getInstance(context)
                  val supported = mgr != null && mgr.isRequestPinAppWidgetSupported &&
                    mgr.requestPinAppWidget(ComponentName(context, XmusicCapsuleWidgetProvider::class.java), null, null)
                  widgetPinMessage = context.getString(
                    if (supported) R.string.settings_widget_pin_requested else R.string.settings_widget_pin_unsupported,
                  )
                },
                modifier = Modifier
                  .weight(1f)
                  .testTag("btn_pin_widget_capsule"),
              )
              ExpressiveButton(
                text = stringResource(R.string.settings_widget_pin_card),
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                onClick = {
                  val mgr = AppWidgetManager.getInstance(context)
                  val supported = mgr != null && mgr.isRequestPinAppWidgetSupported &&
                    mgr.requestPinAppWidget(ComponentName(context, XmusicCardWidgetProvider::class.java), null, null)
                  widgetPinMessage = context.getString(
                    if (supported) R.string.settings_widget_pin_requested else R.string.settings_widget_pin_unsupported,
                  )
                },
                modifier = Modifier
                  .weight(1f)
                  .testTag("btn_pin_widget_card"),
              )
            }
            if (widgetPinMessage != null) {
              Spacer(Modifier.height(6.dp))
              Text(
                text = widgetPinMessage.orEmpty(),
                color = scheme.onSurfaceVariant,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                modifier = Modifier.testTag("settings_widget_pin_feedback"),
              )
            }
          }
        }
      }
    }
  }
}
