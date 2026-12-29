package com.startips.xmusic.ui.screen.home

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.stats.ListeningStatsRepository
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.PlaylistSortField
import com.startips.xmusic.data.storage.PlaylistSortOrder
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.storage.UserPlaylistInfo
import com.startips.xmusic.data.storage.fetchOnlinePlaylistFull
import com.startips.xmusic.data.storage.fetchOnlinePlaylistTracks
import com.startips.xmusic.data.storage.normalizePlaylistSourceListId
import com.startips.xmusic.ui.components.list.SourceSelectorRow
import com.startips.xmusic.ui.components.list.sourceDisplayNameRes
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonGroup
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveGroupOption
import com.startips.xmusic.ui.components.m3e.ExpressiveIconButton
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.LocalXmusicSnackbar
import com.startips.xmusic.ui.components.m3e.rememberBouncyClickState
import com.startips.xmusic.ui.components.m3e.SegmentedCardGroup
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicDialog
import com.startips.xmusic.ui.components.m3e.XmusicFilledTextField
import com.startips.xmusic.ui.components.m3e.XmusicGlass
import com.startips.xmusic.ui.components.m3e.xmusicMarquee
import com.startips.xmusic.ui.theme.HomeHeaderMetrics
import com.startips.xmusic.ui.theme.LocalHomeBottomInset
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicIcons
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.core.util.PowerSaveMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import com.startips.xmusic.ui.components.m3e.LocalContentActive

internal fun UserPlaylistInfo.isRefreshablePlaylist(
  supportedOnlineSources: Collection<String> = SettingsRepository.PLATFORM_SOURCE_IDS,
): Boolean {
  val src = source?.trim().orEmpty()
  val sid = sourceListId?.trim().orEmpty()
  if (src.isEmpty() || sid.isEmpty()) return false
  if (src == ListeningStatsRepository.SOURCE_STATS) {
    return ListeningStatsRepository.isValidStatsSourceListId(sid)
  }
  return src in supportedOnlineSources
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun MyLibraryScreen(
  selectedListId: String,
  userPlaylists: List<UserPlaylistInfo>,
  playlistCounts: Map<String, Int>,
  isHorizontal: Boolean = false,
  builtinTileOrder: List<String> = SettingsRepository.DEFAULT_BUILTIN_TILE_ORDER,
  currentTrackId: String?,
  favoriteIds: Set<String>,
  downloadedIds: Set<String>,
  onSelectPlaylist: (String) -> Unit,
  onCreatePlaylist: (String) -> Unit,
  onRenamePlaylist: (String, String) -> Unit,
  onDeletePlaylist: (String) -> Unit,
  onReorderPlaylists: (List<String>) -> Unit,
  onReorderBuiltinTiles: (List<String>) -> Unit = {},
  onReorderTracks: (String, List<String>) -> Unit = { _, _ -> },
  onSortPlaylist: (String, PlaylistSortField, PlaylistSortOrder) -> Unit,
  onRemoveTracks: (String, List<String>) -> Unit,
  onDeleteDownloadedTracks: (List<MusicTrack>) -> Unit = {},
  onBatchAddToPlaylist: (List<MusicTrack>) -> Unit,
  onBatchMoveToPlaylist: (List<MusicTrack>) -> Unit,
  onBatchDownload: (List<MusicTrack>) -> Unit,
  onRetryDownload: (String) -> Unit,
  onCancelDownload: (String) -> Unit,
  onDismissDownloadTask: (String) -> Unit = {},
  onScanLocal: () -> Unit,
  onScanFolderUri: (android.net.Uri) -> Unit,
  onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onOpenTrackActions: (MusicTrack) -> Unit,
  onOpenStats: () -> Unit = {},
  isPrivateRadioActive: Boolean = false,
  isPrivateRadioPlaying: Boolean = false,
  isPrivateRadioLoading: Boolean = false,
  onTogglePrivateRadioPlay: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val resources = LocalResources.current
  val haptics = LocalXmusicHaptics.current
  val snackbar = LocalXmusicSnackbar.current
  val density = LocalDensity.current
  val scope = rememberCoroutineScope()
  val tracks by AppGraph.playlistRepository.activeTracks.collectAsStateWithLifecycle()
  val playlistCovers by AppGraph.playlistRepository.playlistCovers.collectAsStateWithLifecycle()
  val downloadTasks by AppGraph.trackDownloadManager.tasks.collectAsStateWithLifecycle()
  val localScanState by AppGraph.localMusicRepository.scanState.collectAsStateWithLifecycle()
  val pendingUpdateIds by AppGraph.playlistAutoRefreshManager.pendingUpdatePlaylistIds.collectAsStateWithLifecycle()
  val autoRefreshingId by AppGraph.playlistAutoRefreshManager.autoRefreshingPlaylistId.collectAsStateWithLifecycle()
  var lastShownScanSeq by remember { mutableStateOf(localScanState.scanSeq) }
  LaunchedEffect(localScanState.scanSeq) {
    if (
      localScanState.scanSeq > lastShownScanSeq &&
      !localScanState.isScanning &&
      !localScanState.lastScanSilent &&
      localScanState.errorMessage == null
    ) {
      lastShownScanSeq = localScanState.scanSeq
      val total = playlistCounts[PlaylistRepository.LIST_ID_LOCAL] ?: 0
      val msg = if (localScanState.removedCount > 0) {
        resources.getString(R.string.library_local_scan_done_pruned, total, localScanState.removedCount)
      } else {
        resources.getString(R.string.library_local_scan_done, total)
      }
      snackbar?.show(msg)
    } else if (localScanState.scanSeq > lastShownScanSeq && !localScanState.isScanning) {
      lastShownScanSeq = localScanState.scanSeq
    }
  }

  var isInDetail by rememberSaveable { mutableStateOf(false) }
  val contentActive = LocalContentActive.current
  LaunchedEffect(selectedListId, isInDetail, isHorizontal, contentActive) {
    if (contentActive && (isHorizontal || isInDetail)) {
      when (selectedListId) {
        PlaylistRepository.LIST_ID_LOCAL -> AppGraph.playlistAutoRefreshManager.onOpenLocalMusic()
        PlaylistRepository.LIST_ID_LOVE,
        PlaylistRepository.LIST_ID_DEFAULT,
        PlaylistRepository.LIST_ID_DOWNLOAD,
        -> Unit
        else -> AppGraph.playlistAutoRefreshManager.onOpenUserPlaylist(selectedListId)
      }
    }
  }
  var showFilterBar by remember { mutableStateOf(false) }
  var filterQuery by remember(selectedListId) { mutableStateOf("") }
  var showPlaylistSearchBar by rememberSaveable { mutableStateOf(false) }
  var playlistSearchQuery by rememberSaveable { mutableStateOf("") }
  val isPlaylistFiltering = playlistSearchQuery.isNotBlank()
  val latestIsPlaylistFiltering by rememberUpdatedState(isPlaylistFiltering)
  var selectionMode by remember(selectedListId) { mutableStateOf(false) }
  var selectedIds by remember(selectedListId) { mutableStateOf<Set<String>>(emptySet()) }

  var showCreateDialog by remember { mutableStateOf(false) }
  var renameTarget by remember { mutableStateOf<UserPlaylistInfo?>(null) }
  var playlistNameInput by remember { mutableStateOf("") }
  var manageTarget by remember { mutableStateOf<UserPlaylistInfo?>(null) }
  var deleteConfirmTarget by remember { mutableStateOf<UserPlaylistInfo?>(null) }
  var pendingDeleteDownloadedTracks by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
  var showSortSheet by remember { mutableStateOf(false) }
  var showImportSheet by remember { mutableStateOf(false) }
  var showUrlImportDialog by remember { mutableStateOf(false) }
  var urlImportInput by remember { mutableStateOf("") }
  var urlImportSource by remember { mutableStateOf("wy") }
  var urlImporting by remember { mutableStateOf(false) }
  var importFeedback by remember { mutableStateOf<String?>(null) }
  var pendingExportTarget by remember { mutableStateOf<UserPlaylistInfo?>(null) }
  var refreshingPlaylistId by remember { mutableStateOf<String?>(null) }
  var pendingRefreshConfirm by remember { mutableStateOf<Pair<UserPlaylistInfo, List<MusicTrack>>?>(null) }

  val dragState = remember { PlaylistDragReorderState() }
  var workingPlaylists by remember { mutableStateOf(userPlaylists) }
  LaunchedEffect(userPlaylists, dragState.draggingId) {
    if (dragState.draggingId == null) {
      workingPlaylists = userPlaylists
    }
  }
  LaunchedEffect(userPlaylists.isEmpty()) {
    if (userPlaylists.isEmpty() && (showPlaylistSearchBar || playlistSearchQuery.isNotEmpty())) {
      showPlaylistSearchBar = false
      playlistSearchQuery = ""
    }
  }
  val displayedPlaylists = remember(workingPlaylists, playlistSearchQuery, resources) {
    filterUserPlaylistsByQuery(
      playlists = workingPlaylists,
      rawQuery = playlistSearchQuery,
      sourceLabelResolver = { src -> resources.getString(sourceDisplayNameRes(src)) },
    )
  }

  var draggingBuiltinId by remember { mutableStateOf<String?>(null) }
  var workingBuiltinOrder by remember { mutableStateOf(SettingsRepository.normalizeBuiltinTileOrder(builtinTileOrder)) }
  LaunchedEffect(builtinTileOrder, draggingBuiltinId, dragState.draggingId) {
    if (draggingBuiltinId == null && dragState.draggingId == null) {
      workingBuiltinOrder = SettingsRepository.normalizeBuiltinTileOrder(builtinTileOrder)
    }
  }
  val latestWorkingBuiltinOrder by rememberUpdatedState(workingBuiltinOrder)
  val latestBuiltinOrder by rememberUpdatedState(SettingsRepository.normalizeBuiltinTileOrder(builtinTileOrder))
  val latestOnReorderBuiltinTiles by rememberUpdatedState(onReorderBuiltinTiles)

  val hubListState = rememberLazyListState()
  val edgeScrollZonePx = with(density) { 56.dp.toPx() }
  val maxEdgeScrollStepPx = with(density) { 10.dp.toPx() }

  fun checkNeighborSwap(listState: LazyListState) {
    val currentId = dragState.draggingId ?: return
    val visible = listState.layoutInfo.visibleItemsInfo
    val draggedInfo = visible.firstOrNull { it.key == currentId } ?: return
    val draggedCenterY = draggedInfo.offset + dragState.dragDeltaY + draggedInfo.size / 2f

    // Built-in section reorder (landscape left sidebar)
    val builtinIds = workingBuiltinOrder
    val bFromIdx = builtinIds.indexOf(currentId)
    if (bFromIdx >= 0) {
      val bToIdx = when {
        dragState.dragDeltaY > 0f && bFromIdx < builtinIds.lastIndex -> {
          val nextInfo = visible.firstOrNull { it.key == builtinIds[bFromIdx + 1] }
          if (nextInfo != null && draggedCenterY > nextInfo.offset + nextInfo.size / 2f) bFromIdx + 1 else -1
        }
        dragState.dragDeltaY < 0f && bFromIdx > 0 -> {
          val prevInfo = visible.firstOrNull { it.key == builtinIds[bFromIdx - 1] }
          if (prevInfo != null && draggedCenterY < prevInfo.offset + prevInfo.size / 2f) bFromIdx - 1 else -1
        }
        else -> -1
      }
      if (bToIdx in builtinIds.indices && bToIdx != bFromIdx) {
        val targetInfo = visible.firstOrNull { it.key == builtinIds[bToIdx] } ?: return
        val mutable = builtinIds.toMutableList()
        val moved = mutable.removeAt(bFromIdx)
        mutable.add(bToIdx, moved)
        workingBuiltinOrder = mutable
        dragState.dragDeltaY -= (targetInfo.offset - draggedInfo.offset)
        haptics.perform(HapticType.TICK)
      }
      return
    }

    val currentList = workingPlaylists
    val fromIdx = currentList.indexOfFirst { it.id == currentId }
    if (fromIdx < 0) return
    val toIdx = when {
      dragState.dragDeltaY > 0f && fromIdx < currentList.lastIndex -> {
        val nextId = currentList[fromIdx + 1].id
        val nextInfo = visible.firstOrNull { it.key == nextId }
        if (nextInfo != null && draggedCenterY > nextInfo.offset + nextInfo.size / 2f) fromIdx + 1 else -1
      }
      dragState.dragDeltaY < 0f && fromIdx > 0 -> {
        val prevId = currentList[fromIdx - 1].id
        val prevInfo = visible.firstOrNull { it.key == prevId }
        if (prevInfo != null && draggedCenterY < prevInfo.offset + prevInfo.size / 2f) fromIdx - 1 else -1
      }
      else -> -1
    }
    if (toIdx in currentList.indices && toIdx != fromIdx) {
      val targetInfo = visible.firstOrNull { it.key == currentList[toIdx].id } ?: return
      val mutable = currentList.toMutableList()
      val moved = mutable.removeAt(fromIdx)
      mutable.add(toIdx, moved)
      workingPlaylists = mutable
      dragState.dragDeltaY -= (targetInfo.offset - draggedInfo.offset)
      haptics.perform(HapticType.TICK)
    }
  }

  LaunchedEffect(dragState.draggingId, hubListState) {
    while (dragState.draggingId != null) {
      withFrameNanos {}
      val speed = dragState.autoScrollSpeed
      if (speed != 0f) {
        val firstUserId = workingPlaylists.firstOrNull()?.id
        val layoutInfo = hubListState.layoutInfo
        val allowScroll = if (speed < 0f) {
          val firstInfo = firstUserId?.let { id -> layoutInfo.visibleItemsInfo.firstOrNull { it.key == id } }
          firstInfo == null || firstInfo.offset < layoutInfo.viewportStartOffset
        } else {
          hubListState.canScrollForward
        }
        if (allowScroll) {
          val scrolled = hubListState.scrollBy(speed)
          if (scrolled != 0f) {
            checkNeighborSwap(hubListState)
          }
        }
      }
    }
  }

  val latestWorkingPlaylists by rememberUpdatedState(workingPlaylists)
  val latestUserPlaylists by rememberUpdatedState(userPlaylists)
  val latestOnReorderPlaylists by rememberUpdatedState(onReorderPlaylists)

  fun finishPlaylistDrag() {
    dragState.autoScrollSpeed = 0f
    val finalIds = latestWorkingPlaylists.map { it.id }
    val originalIds = latestUserPlaylists.map { it.id }
    val finalBuiltins = latestWorkingBuiltinOrder
    val origBuiltins = latestBuiltinOrder
    dragState.draggingId = null
    dragState.dragDeltaY = 0f
    if (finalIds != originalIds) {
      latestOnReorderPlaylists(finalIds)
    }
    if (finalBuiltins != origBuiltins) {
      latestOnReorderBuiltinTiles(finalBuiltins)
    }
  }

  val hubDragModifier = Modifier.pointerInput(hubListState, isHorizontal) {
    detectDragGesturesAfterLongPress(
      onDragStart = { offset ->
        val list = latestWorkingPlaylists
        val userIds = if (!latestIsPlaylistFiltering && list.size >= 2) list.mapTo(HashSet()) { it.id } else emptySet()
        val builtinIds = if (isHorizontal) latestWorkingBuiltinOrder.toHashSet() else emptySet()
        if (userIds.isEmpty() && builtinIds.isEmpty()) return@detectDragGesturesAfterLongPress
        val y = offset.y.toInt()
        val hit = hubListState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
          (info.key in userIds || info.key in builtinIds) && y in info.offset..(info.offset + info.size)
        } ?: return@detectDragGesturesAfterLongPress
        dragState.draggingId = hit.key as String
        dragState.dragDeltaY = 0f
        dragState.autoScrollSpeed = 0f
        haptics.perform(HapticType.CONFIRM)
      },
      onDrag = { change, dragAmount ->
        val currentId = dragState.draggingId ?: return@detectDragGesturesAfterLongPress
        change.consume()
        dragState.dragDeltaY += dragAmount.y
        val bList = latestWorkingBuiltinOrder
        val bIdx = bList.indexOf(currentId)
        if (bIdx >= 0) {
          if (bIdx == 0 && dragState.dragDeltaY < -24f) {
            dragState.dragDeltaY = -24f
          } else if (bIdx == bList.lastIndex && dragState.dragDeltaY > 24f) {
            dragState.dragDeltaY = 24f
          }
          checkNeighborSwap(hubListState)
          return@detectDragGesturesAfterLongPress
        }
        val list = latestWorkingPlaylists
        val fromIdx = list.indexOfFirst { it.id == currentId }
        if (fromIdx == 0 && dragState.dragDeltaY < -24f) {
          dragState.dragDeltaY = -24f
        } else if (fromIdx == list.lastIndex && dragState.dragDeltaY > 24f) {
          dragState.dragDeltaY = 24f
        }
        checkNeighborSwap(hubListState)
        val layoutInfo = hubListState.layoutInfo
        val draggedInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == currentId }
        if (draggedInfo != null) {
          val draggedTop = draggedInfo.offset + dragState.dragDeltaY
          val draggedBottom = draggedTop + draggedInfo.size
          val vpTop = layoutInfo.viewportStartOffset.toFloat()
          val vpBottom = layoutInfo.viewportEndOffset.toFloat()
          dragState.autoScrollSpeed = when {
            draggedBottom > vpBottom - edgeScrollZonePx && dragState.dragDeltaY > 0f -> {
              val frac = ((draggedBottom - (vpBottom - edgeScrollZonePx)) / edgeScrollZonePx).coerceIn(0.2f, 1f)
              maxEdgeScrollStepPx * frac
            }
            draggedTop < vpTop + edgeScrollZonePx && dragState.dragDeltaY < 0f -> {
              val frac = (((vpTop + edgeScrollZonePx) - draggedTop) / edgeScrollZonePx).coerceIn(0.2f, 1f)
              -maxEdgeScrollStepPx * frac
            }
            else -> 0f
          }
        }
      },
      onDragEnd = { finishPlaylistDrag() },
      onDragCancel = { finishPlaylistDrag() },
    )
  }

  fun applyRefreshedOnlinePlaylist(pl: UserPlaylistInfo, freshTracks: List<MusicTrack>) {
    AppGraph.playlistRepository.updateOnlinePlaylistTracks(pl.id, freshTracks)
    AppGraph.playlistAutoRefreshManager.clearPendingUpdate(pl.id)
    snackbar?.show(resources.getString(R.string.library_playlist_refresh_success, pl.name, freshTracks.size))
  }

  fun refreshOnlinePlaylist(pl: UserPlaylistInfo) {
    val src = pl.source
    val srcListId = pl.sourceListId
    val supportedSources = AppGraph.musicSdkRegistry.orderedSources
    if (
      !pl.isRefreshablePlaylist(supportedSources) ||
      src.isNullOrBlank() ||
      srcListId.isNullOrBlank() ||
      refreshingPlaylistId != null ||
      autoRefreshingId == pl.id
    ) return
    refreshingPlaylistId = pl.id
    scope.launch {
      try {
        val freshTracks = if (src == ListeningStatsRepository.SOURCE_STATS) {
          withContext(Dispatchers.Default) {
            AppGraph.listeningStatsRepository.resolveTracksForStatsPlaylist(srcListId)
          }
        } else {
          val sdk = AppGraph.musicSdkRegistry.get(src)
            ?: throw IllegalStateException("Unsupported source: $src")
          fetchOnlinePlaylistTracks(
            fetchPage = { page -> sdk.getSongListDetail(srcListId, page) },
          )
        }
        if (freshTracks.isEmpty()) {
          snackbar?.show(resources.getString(R.string.list_update_error).replace("{name}", pl.name))
          return@launch
        }
        val existing = AppGraph.playlistRepository.getTracksSnapshot(pl.id)
        val freshIds = freshTracks.mapTo(HashSet()) { it.id }
        val hasLocalExtras = existing.any { it.id !in freshIds }
        if (hasLocalExtras) {
          pendingRefreshConfirm = pl to freshTracks
        } else {
          applyRefreshedOnlinePlaylist(pl, freshTracks)
        }
      } catch (ce: kotlinx.coroutines.CancellationException) {
        throw ce
      } catch (_: Exception) {
        snackbar?.show(resources.getString(R.string.list_update_error).replace("{name}", pl.name))
      } finally {
        refreshingPlaylistId = null
      }
    }
  }

  BackHandler(enabled = !isHorizontal && isInDetail) {
    when {
      selectionMode -> {
        selectionMode = false
        selectedIds = emptySet()
      }
      showFilterBar -> {
        showFilterBar = false
        filterQuery = ""
      }
      else -> isInDetail = false
    }
  }

  BackHandler(enabled = (isHorizontal || !isInDetail) && showPlaylistSearchBar) {
    showPlaylistSearchBar = false
    playlistSearchQuery = ""
  }

  var showAudioPermissionDialog by remember { mutableStateOf(false) }
  val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    Manifest.permission.READ_MEDIA_AUDIO
  } else {
    Manifest.permission.READ_EXTERNAL_STORAGE
  }
  val appSettingsLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.StartActivityForResult(),
  ) {
    val granted = ContextCompat.checkSelfPermission(context, audioPermission) ==
      PackageManager.PERMISSION_GRANTED
    if (granted) {
      onScanLocal()
    }
  }
  val permLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission(),
  ) { granted ->
    if (granted) {
      onScanLocal()
    } else {
      showAudioPermissionDialog = true
    }
  }
  val folderLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocumentTree(),
  ) { uri ->
    if (uri != null) {
      scope.launch { onScanFolderUri(uri) }
    }
  }
  val importPlaylistFileLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri == null) return@rememberLauncherForActivityResult
    scope.launch {
      runCatching { AppGraph.backupRepository.importSinglePlaylistFromUri(uri) }
        .onSuccess { (pl, count) ->
          onSelectPlaylist(pl.id)
          isInDetail = true
          importFeedback = "${pl.name} ($count)"
        }
        .onFailure { err ->
          importFeedback = err.message ?: resources.getString(R.string.list_import_tip__failed)
        }
    }
  }
  val exportPlaylistFileLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("application/json"),
  ) { uri ->
    val target = pendingExportTarget
    pendingExportTarget = null
    if (uri == null || target == null) return@rememberLauncherForActivityResult
    scope.launch {
      runCatching { AppGraph.backupRepository.exportSinglePlaylistToUri(target.id, target.name, uri) }
        .onSuccess {
          importFeedback = "${target.name} · ${resources.getString(R.string.list_export)}"
        }
        .onFailure { err ->
          importFeedback = err.message ?: resources.getString(R.string.list_import_tip__failed)
        }
    }
  }

  val displayTracks = remember(tracks, filterQuery) {
    val q = filterQuery.trim().lowercase()
    if (q.isEmpty()) {
      tracks
    } else {
      tracks.filter {
        it.name.lowercase().contains(q) ||
          it.singer.lowercase().contains(q) ||
          it.albumName.lowercase().contains(q)
      }
    }
  }
  val visibleDownloadTasks = remember(downloadTasks) { filterVisibleDownloadTasks(downloadTasks) }

  val activeUserPlaylist = userPlaylists.firstOrNull { it.id == selectedListId }
  val activeTitle = when (selectedListId) {
    PlaylistRepository.LIST_ID_LOVE -> stringResource(R.string.list_name_love)
    PlaylistRepository.LIST_ID_DEFAULT -> stringResource(R.string.list_name_default)
    PlaylistRepository.LIST_ID_LOCAL -> stringResource(R.string.list_name_local)
    PlaylistRepository.LIST_ID_DOWNLOAD -> stringResource(R.string.list_name_download)
    else -> activeUserPlaylist?.name ?: stringResource(R.string.list_name_love)
  }

  val unifiedTileIconBg = scheme.primaryContainer.copy(alpha = 0.85f)
  val unifiedTileIconTint = scheme.onPrimaryContainer
  val builtinSpecsById = mapOf(
    SettingsRepository.TILE_ID_RADIO to BuiltinPlaylistTileSpec(
      id = SettingsRepository.TILE_ID_RADIO,
      title = stringResource(R.string.radio_title),
      icon = Icons.Rounded.Radio,
      iconBg = unifiedTileIconBg,
      iconTint = unifiedTileIconTint,
      testTag = "library_private_radio_card",
      iconMotion = ExpressiveIconMotion.Wiggle,
      count = null,
      isHighlighted = isPrivateRadioActive,
      isPlaying = isPrivateRadioPlaying,
      isLoading = isPrivateRadioLoading && !isPrivateRadioActive,
    ),
    SettingsRepository.TILE_ID_STATS to BuiltinPlaylistTileSpec(
      id = SettingsRepository.TILE_ID_STATS,
      title = stringResource(R.string.library_action_stats),
      icon = XmusicIcons.Footprint,
      iconBg = unifiedTileIconBg,
      iconTint = unifiedTileIconTint,
      testTag = "library_stats_btn",
      iconMotion = ExpressiveIconMotion.Pop,
      count = null,
    ),
    PlaylistRepository.LIST_ID_LOVE to BuiltinPlaylistTileSpec(
      id = PlaylistRepository.LIST_ID_LOVE,
      title = stringResource(R.string.list_name_love),
      icon = Icons.Rounded.Favorite,
      iconBg = unifiedTileIconBg,
      iconTint = unifiedTileIconTint,
      testTag = "library_tab_${PlaylistRepository.LIST_ID_LOVE}",
      iconMotion = ExpressiveIconMotion.Pop,
      count = playlistCounts[PlaylistRepository.LIST_ID_LOVE] ?: 0,
    ),
    PlaylistRepository.LIST_ID_DEFAULT to BuiltinPlaylistTileSpec(
      id = PlaylistRepository.LIST_ID_DEFAULT,
      title = stringResource(R.string.list_name_default),
      icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
      iconBg = unifiedTileIconBg,
      iconTint = unifiedTileIconTint,
      testTag = "library_tab_${PlaylistRepository.LIST_ID_DEFAULT}",
      iconMotion = ExpressiveIconMotion.NudgeRight,
      count = playlistCounts[PlaylistRepository.LIST_ID_DEFAULT] ?: 0,
    ),
    PlaylistRepository.LIST_ID_LOCAL to BuiltinPlaylistTileSpec(
      id = PlaylistRepository.LIST_ID_LOCAL,
      title = stringResource(R.string.list_name_local),
      icon = Icons.Rounded.FolderOpen,
      iconBg = unifiedTileIconBg,
      iconTint = unifiedTileIconTint,
      testTag = "library_tab_${PlaylistRepository.LIST_ID_LOCAL}",
      iconMotion = ExpressiveIconMotion.Wiggle,
      count = playlistCounts[PlaylistRepository.LIST_ID_LOCAL] ?: 0,
    ),
    PlaylistRepository.LIST_ID_DOWNLOAD to BuiltinPlaylistTileSpec(
      id = PlaylistRepository.LIST_ID_DOWNLOAD,
      title = stringResource(R.string.list_name_download),
      icon = Icons.Rounded.Download,
      iconBg = unifiedTileIconBg,
      iconTint = unifiedTileIconTint,
      testTag = "library_tab_${PlaylistRepository.LIST_ID_DOWNLOAD}",
      iconMotion = ExpressiveIconMotion.NudgeDown,
      count = playlistCounts[PlaylistRepository.LIST_ID_DOWNLOAD] ?: 0,
      activeTaskBadge = visibleDownloadTasks.size,
    ),
  )
  val builtinSpecs = workingBuiltinOrder.mapNotNull { builtinSpecsById[it] }

  val openCreateAction = {
    playlistNameInput = ""
    renameTarget = null
    showCreateDialog = true
  }

  val openPlaylistAction: (String) -> Unit = { id ->
    onSelectPlaylist(id)
    if (!isHorizontal) {
      isInDetail = true
    }
  }

  val openBuiltinTileAction: (String) -> Unit = { id ->
    when (id) {
      SettingsRepository.TILE_ID_RADIO -> onTogglePrivateRadioPlay()
      SettingsRepository.TILE_ID_STATS -> onOpenStats()
      else -> openPlaylistAction(id)
    }
  }

  val detailPaneContent: @Composable (Boolean, Modifier) -> Unit = { showBackButton, paneModifier ->
    LibraryDetailPane(
      selectedListId = selectedListId,
      activeTitle = activeTitle,
      activeUserPlaylist = activeUserPlaylist,
      displayTracks = displayTracks,
      currentTrackId = currentTrackId,
      favoriteIds = favoriteIds,
      downloadedIds = downloadedIds,
      visibleDownloadTasks = visibleDownloadTasks,
      localScanState = localScanState,
      showBackButton = showBackButton,
      isRefreshingPlaylist = activeUserPlaylist != null && (refreshingPlaylistId == activeUserPlaylist.id || autoRefreshingId == activeUserPlaylist.id),
      hasPendingPlaylistUpdate = activeUserPlaylist != null && activeUserPlaylist.id in pendingUpdateIds,
      showFilterBar = showFilterBar,
      filterQuery = filterQuery,
      selectionMode = selectionMode,
      selectedIds = selectedIds,
      importFeedback = importFeedback,
      onBack = {
        selectionMode = false
        selectedIds = emptySet()
        showFilterBar = false
        filterQuery = ""
        isInDetail = false
      },
      onDismissFeedback = { importFeedback = null },
      onToggleFilterBar = {
        showFilterBar = !showFilterBar
        if (!showFilterBar) filterQuery = ""
      },
      onFilterQueryChange = { filterQuery = it },
      onOpenSort = { showSortSheet = true },
      onToggleSelectionMode = {
        selectionMode = !selectionMode
        selectedIds = emptySet()
      },
      onSelectedIdsChange = { selectedIds = it },
      onOpenManage = { pl -> manageTarget = pl },
      onTriggerScanLocal = {
        val granted = ContextCompat.checkSelfPermission(context, audioPermission) ==
          PackageManager.PERMISSION_GRANTED
        if (granted) {
          onScanLocal()
        } else {
          permLauncher.launch(audioPermission)
        }
      },
      onTriggerScanFolder = { folderLauncher.launch(null) },
      onPlayTrack = onPlayTrack,
      onToggleFavorite = onToggleFavorite,
      onOpenTrackActions = onOpenTrackActions,
      onBatchAddToPlaylist = { list ->
        onBatchAddToPlaylist(list)
        selectionMode = false
        selectedIds = emptySet()
      },
      onBatchMoveToPlaylist = { list ->
        onBatchMoveToPlaylist(list)
        selectionMode = false
        selectedIds = emptySet()
      },
      onBatchDownload = { list ->
        onBatchDownload(list)
        selectionMode = false
        selectedIds = emptySet()
      },
      onRemoveTracks = { ids ->
        if (selectedListId == PlaylistRepository.LIST_ID_DOWNLOAD) {
          val idSet = ids.toHashSet()
          val targets = tracks.filter { it.id in idSet }
          if (targets.isNotEmpty()) {
            pendingDeleteDownloadedTracks = targets
          }
        } else {
          onRemoveTracks(selectedListId, ids)
          selectionMode = false
          selectedIds = emptySet()
        }
      },
      onReorderTracks = { ids -> onReorderTracks(selectedListId, ids) },
      onRetryDownload = onRetryDownload,
      onCancelDownload = onCancelDownload,
      onDismissDownloadTask = onDismissDownloadTask,
      modifier = paneModifier,
    )
  }

  if (isHorizontal) {
    // Adaptive Landscape 2-Column Master-Detail Layout
    Row(modifier = modifier.fillMaxSize()) {
      Column(
        modifier = Modifier
          .weight(0.36f)
          .fillMaxHeight(),
      ) {
        // Row 1 (40.dp): Compact icon pills aligned with HomeHeaderMetrics
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .height(HomeHeaderMetrics.PrimaryRowHeight)
            .padding(start = HomeHeaderMetrics.HorizontalPadding, end = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          LibraryCompactIconPill(
            icon = Icons.Rounded.Add,
            contentDescription = stringResource(R.string.list_create),
            containerColor = scheme.primaryContainer,
            contentColor = scheme.onPrimaryContainer,
            testTag = "library_create_playlist_btn",
            iconMotion = ExpressiveIconMotion.TwistAdd,
            onClick = openCreateAction,
          )
          LibraryCompactIconPill(
            icon = Icons.Rounded.Download,
            contentDescription = stringResource(R.string.list_import),
            containerColor = XmusicGlass.cardContainerHigh(),
            contentColor = scheme.onSurfaceVariant,
            testTag = "library_import_btn",
            iconMotion = ExpressiveIconMotion.NudgeDown,
            onClick = { showImportSheet = true },
          )
        }

        Spacer(Modifier.height(HomeHeaderMetrics.RowGap))

        LazyColumn(
          state = hubListState,
          userScrollEnabled = !dragState.isDragging,
          modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .then(hubDragModifier)
            .testTag("library_hub_list"),
          contentPadding = PaddingValues(
            start = HomeHeaderMetrics.HorizontalPadding,
            end = 8.dp,
            bottom = XmusicSpacing.md + LocalHomeBottomInset.current,
          ),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          itemsIndexed(builtinSpecs, key = { _, spec -> spec.id }) { _, spec ->
            val selected = spec.count != null && selectedListId == spec.id
            val isDragged = dragState.draggingId == spec.id
            LandscapeBuiltinRow(
              spec = spec,
              selected = selected,
              isDragged = isDragged,
              isAnyDragged = dragState.isDragging,
              dragDeltaY = if (isDragged) dragState.dragDeltaY else 0f,
              enabled = !dragState.isDragging,
              onClick = { openBuiltinTileAction(spec.id) },
              modifier = Modifier
                .fillMaxWidth()
                .then(if (!isDragged) Modifier.animateItem() else Modifier),
            )
          }

          item(key = "landscape_user_header") {
            val playlistCountLabel = if (isPlaylistFiltering) {
              "${displayedPlaylists.size}/${workingPlaylists.size}"
            } else {
              "${workingPlaylists.size}"
            }
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 4.dp),
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                if (workingPlaylists.isNotEmpty()) {
                  ExpressiveIconButton(
                    onClick = {
                      showPlaylistSearchBar = !showPlaylistSearchBar
                      if (!showPlaylistSearchBar) playlistSearchQuery = ""
                    },
                    active = showPlaylistSearchBar,
                    size = 28.dp,
                    minTouchSize = 28.dp,
                    backgroundColor = if (showPlaylistSearchBar) scheme.primaryContainer else scheme.surfaceContainerHigh.copy(alpha = 0.72f),
                    contentColor = if (showPlaylistSearchBar) scheme.primary else scheme.onSurfaceVariant,
                    icon = Icons.Rounded.Search,
                    iconSize = 15.dp,
                    iconMotion = ExpressiveIconMotion.Pop,
                    contentDescription = stringResource(R.string.library_search_playlists),
                    modifier = Modifier.testTag("library_playlist_search_btn"),
                  )
                }
                Text(
                  text = "${stringResource(R.string.library_my_playlists)} ($playlistCountLabel)",
                  color = scheme.onSurfaceVariant,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier
                    .weight(1f)
                    .padding(start = if (workingPlaylists.isNotEmpty()) 0.dp else 2.dp)
                    .testTag("library_playlists_section_header"),
                )
              }
              AnimatedVisibility(visible = showPlaylistSearchBar) {
                XmusicFilledTextField(
                  value = playlistSearchQuery,
                  onValueChange = { playlistSearchQuery = it },
                  singleLine = true,
                  placeholder = { Text(stringResource(R.string.library_playlist_filter_hint), fontSize = 12.5.sp) },
                  trailingIcon = {
                    if (playlistSearchQuery.isNotEmpty()) {
                      IconButton(onClick = { playlistSearchQuery = "" }) {
                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                      }
                    }
                  },
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .testTag("library_playlist_search_input"),
                )
              }
            }
          }

          if (workingPlaylists.isEmpty()) {
            item(key = "landscape_empty") {
              Text(
                text = stringResource(R.string.library_playlists_empty_tip),
                color = scheme.onSurfaceVariant.copy(alpha = 0.78f),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
              )
            }
          } else if (displayedPlaylists.isEmpty()) {
            item(key = "landscape_search_empty") {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(horizontal = 4.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Text(
                  text = stringResource(R.string.library_playlists_search_empty),
                  color = scheme.onSurfaceVariant.copy(alpha = 0.85f),
                  fontSize = 12.sp,
                  lineHeight = 16.sp,
                )
                ExpressiveButton(
                  text = stringResource(R.string.library_clear_search),
                  variant = ExpressiveButtonVariant.Tonal,
                  size = ExpressiveButtonSize.Sm,
                  onClick = { playlistSearchQuery = "" },
                  modifier = Modifier.testTag("library_playlist_search_clear_btn"),
                )
              }
            }
          } else {
            itemsIndexed(displayedPlaylists, key = { _, pl -> pl.id }) { _, pl ->
              val selected = selectedListId == pl.id
              val count = playlistCounts[pl.id] ?: 0
              val isDragged = dragState.draggingId == pl.id
              val isAnyDragged = dragState.isDragging
              val isRefreshing = refreshingPlaylistId == pl.id || autoRefreshingId == pl.id
              val hasPendingUpdate = pl.id in pendingUpdateIds
              val rowInteraction = remember(pl.id) { MutableInteractionSource() }
              val rowPressed by rowInteraction.collectIsPressedAsState()
              val rowBouncy = rememberBouncyClickState(dipScale = 0.94f, dipMs = 58, dampingRatio = 0.38f, stiffness = 430f)
              val dragScale by animateFloatAsState(
                targetValue = when {
                  isDragged -> 1.02f
                  isAnyDragged -> 0.988f
                  rowPressed -> 0.98f
                  else -> 1f
                },
                animationSpec = if (rowPressed && !isDragged) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
                label = "plDragScaleLand",
              )
              val rowAlpha by animateFloatAsState(
                targetValue = if (isAnyDragged && !isDragged) 0.84f else 1f,
                label = "plDragAlphaLand",
              )
              val dragElevation by animateDpAsState(if (isDragged) 10.dp else 0.dp, label = "plDragElevLand")
              val rowStateBg = when {
                isDragged -> scheme.surfaceContainerHighest
                selected -> scheme.secondaryContainer
                else -> Color.Transparent
              }
              val rowPressAlpha by animateFloatAsState(
                targetValue = if (rowPressed && !isDragged && !selected) 0.05f else 0f,
                animationSpec = tween(durationMillis = 90),
                label = "plRowPressLand",
              )
              val itemShape = RoundedCornerShape(XmusicRadius.sm)
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .then(if (!isDragged) Modifier.animateItem() else Modifier)
                  .zIndex(if (isDragged) 1f else 0f)
                  .graphicsLayer {
                    val s = dragScale * rowBouncy.scale
                    translationY = if (isDragged) dragState.dragDeltaY else 0f
                    scaleX = s
                    scaleY = s
                    alpha = rowAlpha
                    shape = itemShape
                    clip = false
                    shadowElevation = dragElevation.toPx()
                    ambientShadowColor = scheme.primary.copy(alpha = 0.25f)
                    spotShadowColor = scheme.scrim.copy(alpha = 0.32f)
                  }
                  .testTag("library_tab_${pl.id}")
                  .clip(itemShape)
                  .background(rowStateBg)
                  .then(if (rowPressAlpha > 0.001f) Modifier.background(scheme.onSurface.copy(alpha = rowPressAlpha)) else Modifier)
                  .clickable(
                    enabled = !dragState.isDragging,
                    interactionSource = rowInteraction,
                    indication = null,
                  ) {
                    haptics.perform(HapticType.TICK)
                    rowBouncy.trigger(0L) { openPlaylistAction(pl.id) }
                  }
                  .padding(start = 8.dp, end = 2.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                PlaylistCoverThumb(
                  coverUrl = playlistCovers[pl.id],
                  size = 34.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = pl.name,
                    color = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
                    fontSize = 13.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.xmusicMarquee(),
                  )
                  Text(
                    text = stringResource(R.string.library_track_count, count),
                    color = if (selected) scheme.onSecondaryContainer.copy(alpha = 0.75f) else scheme.onSurfaceVariant,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                  )
                }
                IconButton(
                  onClick = { manageTarget = pl },
                  enabled = !isRefreshing && !dragState.isDragging,
                  modifier = Modifier
                    .size(32.dp)
                    .testTag("library_playlist_more_${pl.id}"),
                ) {
                  if (isRefreshing) {
                    CircularProgressIndicator(
                      modifier = Modifier.size(16.dp),
                      strokeWidth = 2.dp,
                      color = if (selected) scheme.onSecondaryContainer else scheme.primary,
                    )
                  } else {
                    Box {
                      Icon(
                        imageVector = Icons.Rounded.MoreHoriz,
                        contentDescription = stringResource(R.string.library_playlist_manage),
                        tint = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp),
                      )
                      if (hasPendingUpdate) {
                        Box(
                          modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(scheme.primary),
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

      Box(
        modifier = Modifier
          .width(1.dp)
          .fillMaxHeight()
          .padding(vertical = 8.dp)
          .background(scheme.outlineVariant.copy(alpha = 0.45f)),
      )

      detailPaneContent(
        false,
        Modifier
          .weight(0.64f)
          .fillMaxHeight(),
      )
    }
  } else {
    // Portrait Two-Level Navigation: L1 Library Hub <-> L2 Playlist Detail
    val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
    AnimatedContent(
      targetState = isInDetail,
      modifier = modifier
        .fillMaxSize()
        .clipToBounds(),
      transitionSpec = {
        if (reducedMotion) {
          (fadeIn(tween(150)) togetherWith fadeOut(tween(110))).using(SizeTransform(clip = false))
        } else {
          val dir = if (targetState) 1 else -1
          (
            slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { (it * 0.08f * dir).roundToInt() } +
              fadeIn(tween(180, delayMillis = 30))
            ) togetherWith (
            slideOutHorizontally(tween(170, easing = FastOutSlowInEasing)) { -(it * 0.06f * dir).roundToInt() } +
              fadeOut(tween(120))
            )
        }
      },
      label = "myLibraryHubDetail",
    ) { inDetail ->
      if (!inDetail) {
        Column(modifier = Modifier.fillMaxSize()) {
          if (!importFeedback.isNullOrBlank()) {
            ImportFeedbackBar(
              message = importFeedback.orEmpty(),
              onDismiss = { importFeedback = null },
            )
          }

          LazyColumn(
            state = hubListState,
            userScrollEnabled = !dragState.isDragging && draggingBuiltinId == null,
            modifier = Modifier
              .weight(1f)
              .fillMaxWidth()
              .then(hubDragModifier)
              .testTag("library_hub_list"),
            contentPadding = PaddingValues(
              start = HomeHeaderMetrics.HorizontalPadding,
              end = HomeHeaderMetrics.HorizontalPadding,
              top = 4.dp,
              bottom = XmusicSpacing.md + LocalHomeBottomInset.current,
            ),
          ) {
            // Section 1: Unified 2x3 Built-in Bento Grid (all 6 tiles long-press drag-to-reorder)
            item(key = "builtin_grid") {
              BuiltinTileReorderGrid(
                specs = builtinSpecs,
                draggingId = draggingBuiltinId,
                externalDragging = dragState.isDragging,
                onDragStart = { id -> draggingBuiltinId = id },
                onReorderWorking = { nextOrder -> workingBuiltinOrder = nextOrder },
                onDragFinish = {
                  val finalOrder = latestWorkingBuiltinOrder
                  val origOrder = latestBuiltinOrder
                  draggingBuiltinId = null
                  if (finalOrder != origOrder) {
                    latestOnReorderBuiltinTiles(finalOrder)
                  }
                },
                onTileClick = openBuiltinTileAction,
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("library_builtin_grid"),
              )
            }

            // Section 2: Vertical User Playlists Header with Search, Create & Import actions
            item(key = "user_playlists_header") {
              val playlistCountLabel = if (isPlaylistFiltering) {
                "${displayedPlaylists.size}/${workingPlaylists.size}"
              } else {
                "${workingPlaylists.size}"
              }
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(top = 18.dp, bottom = 10.dp),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  if (workingPlaylists.isNotEmpty()) {
                    ExpressiveIconButton(
                      onClick = {
                        showPlaylistSearchBar = !showPlaylistSearchBar
                        if (!showPlaylistSearchBar) playlistSearchQuery = ""
                      },
                      active = showPlaylistSearchBar,
                      size = 32.dp,
                      minTouchSize = 32.dp,
                      backgroundColor = if (showPlaylistSearchBar) scheme.primaryContainer else scheme.surfaceContainerHigh.copy(alpha = 0.72f),
                      contentColor = if (showPlaylistSearchBar) scheme.primary else scheme.onSurfaceVariant,
                      icon = Icons.Rounded.Search,
                      iconSize = 17.dp,
                      iconMotion = ExpressiveIconMotion.Pop,
                      contentDescription = stringResource(R.string.library_search_playlists),
                      modifier = Modifier.testTag("library_playlist_search_btn"),
                    )
                  }
                  Text(
                    text = "${stringResource(R.string.library_my_playlists)} ($playlistCountLabel)",
                    color = scheme.onSurface,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                      .weight(1f)
                      .testTag("library_playlists_section_header"),
                  )
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                  ) {
                    LibraryActionPill(
                      icon = Icons.Rounded.Add,
                      label = stringResource(R.string.library_action_new),
                      containerColor = scheme.primaryContainer,
                      contentColor = scheme.onPrimaryContainer,
                      testTag = "library_create_playlist_btn",
                      iconMotion = ExpressiveIconMotion.TwistAdd,
                      onClick = openCreateAction,
                    )
                    LibraryActionPill(
                      icon = Icons.Rounded.Download,
                      label = stringResource(R.string.library_action_import),
                      containerColor = XmusicGlass.cardContainerHigh(),
                      contentColor = scheme.onSurface,
                      testTag = "library_import_btn",
                      iconMotion = ExpressiveIconMotion.NudgeDown,
                      onClick = { showImportSheet = true },
                    )
                  }
                }
                AnimatedVisibility(visible = showPlaylistSearchBar) {
                  XmusicFilledTextField(
                    value = playlistSearchQuery,
                    onValueChange = { playlistSearchQuery = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.library_playlist_filter_hint), fontSize = 13.5.sp) },
                    trailingIcon = {
                      if (playlistSearchQuery.isNotEmpty()) {
                        IconButton(onClick = { playlistSearchQuery = "" }) {
                          Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                      }
                    },
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(top = 8.dp)
                      .testTag("library_playlist_search_input"),
                  )
                }
              }
            }

            if (workingPlaylists.isEmpty()) {
              item(key = "empty_playlists") {
                Surface(
                  shape = RoundedCornerShape(XmusicRadius.md),
                  color = scheme.surfaceContainerLow,
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Column(
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(horizontal = XmusicSpacing.md, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    Icon(
                      imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                      contentDescription = null,
                      tint = scheme.onSurfaceVariant.copy(alpha = 0.52f),
                      modifier = Modifier.size(34.dp),
                    )
                    Text(
                      text = stringResource(R.string.library_playlists_empty_tip),
                      color = scheme.onSurfaceVariant,
                      fontSize = 13.sp,
                      fontWeight = XmusicSecondaryWeight,
                    )
                  }
                }
              }
            } else if (displayedPlaylists.isEmpty()) {
              item(key = "empty_search_playlists") {
                Surface(
                  shape = RoundedCornerShape(XmusicRadius.md),
                  color = scheme.surfaceContainerLow,
                  modifier = Modifier
                    .fillMaxWidth()
                    .animateItem(),
                ) {
                  Column(
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(horizontal = XmusicSpacing.md, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.Search,
                      contentDescription = null,
                      tint = scheme.onSurfaceVariant.copy(alpha = 0.52f),
                      modifier = Modifier.size(32.dp),
                    )
                    Text(
                      text = stringResource(R.string.library_playlists_search_empty),
                      color = scheme.onSurfaceVariant,
                      fontSize = 13.sp,
                      fontWeight = XmusicSecondaryWeight,
                    )
                    ExpressiveButton(
                      text = stringResource(R.string.library_clear_search),
                      variant = ExpressiveButtonVariant.Tonal,
                      size = ExpressiveButtonSize.Sm,
                      onClick = { playlistSearchQuery = "" },
                      modifier = Modifier.testTag("library_playlist_search_clear_btn"),
                    )
                  }
                }
              }
            } else {
              itemsIndexed(
                items = displayedPlaylists,
                key = { _, pl -> pl.id },
              ) { idx, pl ->
                val count = playlistCounts[pl.id] ?: 0
                val sourceLabel = pl.source?.takeIf { it.isNotBlank() }?.let {
                  stringResource(sourceDisplayNameRes(it))
                }
                val subtitle = if (!sourceLabel.isNullOrBlank()) {
                  "${stringResource(R.string.library_track_count, count)} · $sourceLabel"
                } else {
                  stringResource(R.string.library_track_count, count)
                }
                val isDragged = dragState.draggingId == pl.id
                val isAnyPlaylistDragged = dragState.isDragging
                val isRefreshing = refreshingPlaylistId == pl.id || autoRefreshingId == pl.id
                val hasPendingUpdate = pl.id in pendingUpdateIds
                val rowInteraction = remember(pl.id) { MutableInteractionSource() }
                val rowPressed by rowInteraction.collectIsPressedAsState()
                val rowBouncy = rememberBouncyClickState(dipScale = 0.94f, dipMs = 60, dampingRatio = 0.38f, stiffness = 430f)
                val dragScale by animateFloatAsState(
                  targetValue = when {
                    isDragged -> 1.02f
                    isAnyPlaylistDragged -> 0.988f
                    rowPressed -> 0.975f
                    else -> 1f
                  },
                  animationSpec = if (rowPressed && !isDragged) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
                  label = "plDragScale",
                )
                val rowAlpha by animateFloatAsState(
                  targetValue = if (isAnyPlaylistDragged && !isDragged) 0.84f else 1f,
                  label = "plDragAlpha",
                )
                val dragElevation by animateDpAsState(if (isDragged) 10.dp else 0.dp, label = "plDragElev")
                // Keep each card's natural segmented corners while lifted so long-press never mutates shape.
                val topR by animateDpAsState(
                  targetValue = if (idx == 0) 20.dp else 6.dp,
                  animationSpec = XmusicMotion.shapeMorph(),
                  label = "plTopR",
                )
                val botR by animateDpAsState(
                  targetValue = if (idx == displayedPlaylists.lastIndex) 20.dp else 6.dp,
                  animationSpec = XmusicMotion.shapeMorph(),
                  label = "plBotR",
                )
                val cardShape = RoundedCornerShape(
                  topStart = topR.coerceAtLeast(0.dp),
                  topEnd = topR.coerceAtLeast(0.dp),
                  bottomStart = botR.coerceAtLeast(0.dp),
                  bottomEnd = botR.coerceAtLeast(0.dp),
                )
                // Use opaque surface while lifted so RenderNode shadow never bleeds through translucent glass.
                val restingCardBg = XmusicGlass.cardContainer()
                val cardBg by animateColorAsState(
                  targetValue = when {
                    isDragged -> scheme.surfaceContainerHighest
                    rowPressed -> scheme.surfaceContainerHigh
                    else -> restingCardBg
                  },
                  label = "plCardBg",
                )
                Column(
                  modifier = Modifier
                    .fillMaxWidth()
                    .then(if (!isDragged) Modifier.animateItem() else Modifier)
                    .zIndex(if (isDragged) 1f else 0f),
                ) {
                  SegmentedCardItem(
                    shape = cardShape,
                    backgroundColor = cardBg,
                    modifier = Modifier
                      .fillMaxWidth()
                      .graphicsLayer {
                        val s = dragScale * rowBouncy.scale
                        translationY = if (isDragged) dragState.dragDeltaY else 0f
                        scaleX = s
                        scaleY = s
                        alpha = rowAlpha
                        shape = cardShape
                        clip = false
                        shadowElevation = dragElevation.toPx()
                        ambientShadowColor = scheme.primary.copy(alpha = 0.25f)
                        spotShadowColor = scheme.scrim.copy(alpha = 0.34f)
                      },
                  ) {
                    Row(
                      modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_tab_${pl.id}")
                        .clickable(
                          enabled = !dragState.isDragging,
                          interactionSource = rowInteraction,
                          indication = null,
                        ) {
                          if (rowBouncy.isPending) return@clickable
                          haptics.perform(HapticType.LIGHT)
                          rowBouncy.trigger(140L) { openPlaylistAction(pl.id) }
                        }
                        .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                      PlaylistCoverThumb(
                        coverUrl = playlistCovers[pl.id],
                        size = 46.dp,
                      )
                      Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                      ) {
                        Text(
                          text = pl.name,
                          color = scheme.onSurface,
                          fontSize = 15.sp,
                          fontWeight = FontWeight.SemiBold,
                          maxLines = 1,
                          softWrap = false,
                          modifier = Modifier.xmusicMarquee(),
                        )
                        Text(
                          text = subtitle,
                          color = scheme.onSurfaceVariant,
                          fontSize = 12.sp,
                          fontWeight = XmusicSecondaryWeight,
                          maxLines = 1,
                          overflow = TextOverflow.Ellipsis,
                        )
                      }
                      IconButton(
                        onClick = { manageTarget = pl },
                        enabled = !isRefreshing && !dragState.isDragging,
                        modifier = Modifier
                          .size(36.dp)
                          .testTag("library_playlist_more_${pl.id}"),
                      ) {
                        if (isRefreshing) {
                          CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = scheme.primary,
                          )
                        } else {
                          Box {
                            Icon(
                              imageVector = Icons.Rounded.MoreHoriz,
                              contentDescription = stringResource(R.string.library_playlist_manage),
                              tint = scheme.onSurfaceVariant,
                              modifier = Modifier.size(20.dp),
                            )
                            if (hasPendingUpdate) {
                              Box(
                                modifier = Modifier
                                  .align(Alignment.TopEnd)
                                  .size(6.dp)
                                  .clip(CircleShape)
                                  .background(scheme.primary),
                              )
                            }
                          }
                        }
                      }
                    }
                  }
                  if (idx < displayedPlaylists.lastIndex) {
                    Spacer(Modifier.height(2.dp))
                  }
                }
              }
            }
          }
        }
      } else {
        detailPaneContent(true, Modifier.fillMaxSize())
      }
    }
  }

  if (showCreateDialog) {
    val editing = renameTarget
    XmusicDialog(
      onDismissRequest = { showCreateDialog = false },
      title = stringResource(if (editing != null) R.string.list_rename_title else R.string.list_create),
      icon = if (editing != null) Icons.Rounded.Edit else Icons.Rounded.Add,
      confirmText = stringResource(R.string.common_confirm),
      confirmTestTag = "playlist_name_confirm",
      onConfirm = {
        val clean = playlistNameInput.trim()
        if (clean.isNotEmpty()) {
          if (editing != null) {
            onRenamePlaylist(editing.id, clean)
          } else {
            onCreatePlaylist(clean)
          }
          showCreateDialog = false
          manageTarget = null
        }
      },
      dismissText = stringResource(R.string.common_cancel),
    ) {
      XmusicFilledTextField(
        value = playlistNameInput,
        onValueChange = { playlistNameInput = it },
        singleLine = true,
        placeholder = { Text(stringResource(R.string.list_create_input_placeholder)) },
        modifier = Modifier
          .fillMaxWidth()
          .semantics { testTagsAsResourceId = true }
          .testTag("playlist_name_input"),
      )
    }
  }

  val targetForManage = manageTarget
  if (targetForManage != null) {
    XmusicBottomSheet(
      onDismissRequest = { manageTarget = null },
    ) { sheetScope ->
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .semantics { testTagsAsResourceId = true }
          .testTag("playlist_manage_sheet")
          .padding(horizontal = XmusicSpacing.md)
          .padding(bottom = XmusicSpacing.lg),
      ) {
        Text(
          text = targetForManage.name,
          color = scheme.onSurface,
          fontSize = 17.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(XmusicSpacing.sm))
        val canRefreshOnline = targetForManage.isRefreshablePlaylist(AppGraph.musicSdkRegistry.orderedSources)
        val manageCount = if (canRefreshOnline) 4 else 3
        SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
          var itemIdx = 0
          if (canRefreshOnline) {
            SegmentedCardItem(index = itemIdx++, count = manageCount, modifier = Modifier.fillMaxWidth()) {
              ManageRow(
                icon = Icons.Rounded.Refresh,
                label = stringResource(R.string.library_playlist_refresh),
                testTag = "playlist_manage_refresh",
                badgeText = if (targetForManage.id in pendingUpdateIds) {
                  stringResource(R.string.library_playlist_update_badge)
                } else {
                  null
                },
                onClick = {
                  sheetScope.dismissThen { refreshOnlinePlaylist(targetForManage) }
                },
              )
            }
          }
          SegmentedCardItem(index = itemIdx++, count = manageCount, modifier = Modifier.fillMaxWidth()) {
            ManageRow(
              icon = Icons.Rounded.Edit,
              label = stringResource(R.string.list_rename),
              testTag = "playlist_manage_rename",
              onClick = {
                renameTarget = targetForManage
                playlistNameInput = targetForManage.name
                showCreateDialog = true
              },
            )
          }
          SegmentedCardItem(index = itemIdx++, count = manageCount, modifier = Modifier.fillMaxWidth()) {
            ManageRow(
              icon = Icons.Rounded.IosShare,
              label = stringResource(R.string.list_export),
              testTag = "playlist_manage_export",
              onClick = {
                sheetScope.dismissThen {
                  pendingExportTarget = targetForManage
                  val safeName = targetForManage.name.replace(Regex("[^a-zA-Z0-9_\\-\\u4e00-\\u9fa5]"), "_").ifBlank { "playlist" }
                  exportPlaylistFileLauncher.launch("xmusic_$safeName.json")
                }
              },
            )
          }
          SegmentedCardItem(index = itemIdx++, count = manageCount, modifier = Modifier.fillMaxWidth()) {
            ManageRow(
              icon = Icons.Rounded.DeleteOutline,
              label = stringResource(R.string.common_delete),
              testTag = "playlist_manage_delete",
              isError = true,
              onClick = {
                deleteConfirmTarget = targetForManage
              },
            )
          }
        }
      }
    }
  }

  val refreshConfirm = pendingRefreshConfirm
  if (refreshConfirm != null) {
    val (targetPl, freshTracks) = refreshConfirm
    XmusicDialog(
      onDismissRequest = { pendingRefreshConfirm = null },
      title = stringResource(R.string.library_playlist_refresh),
      icon = Icons.Rounded.Refresh,
      confirmText = stringResource(R.string.common_confirm),
      confirmTestTag = "playlist_refresh_confirm",
      onConfirm = {
        applyRefreshedOnlinePlaylist(targetPl, freshTracks)
        pendingRefreshConfirm = null
      },
      dismissText = stringResource(R.string.common_cancel),
    ) {
      Text(
        text = stringResource(R.string.list_sync_confirm_tip).replace("{name}", targetPl.name),
      )
    }
  }

  val pendingDelete = deleteConfirmTarget
  if (pendingDelete != null) {
    XmusicDialog(
      onDismissRequest = { deleteConfirmTarget = null },
      title = stringResource(R.string.common_delete),
      icon = Icons.Rounded.DeleteOutline,
      confirmText = stringResource(R.string.common_confirm),
      confirmTestTag = "playlist_delete_confirm",
      isDestructive = true,
      onConfirm = {
        if (selectedListId == pendingDelete.id) {
          isInDetail = false
        }
        AppGraph.playlistAutoRefreshManager.clearPendingUpdate(pendingDelete.id)
        onDeletePlaylist(pendingDelete.id)
        deleteConfirmTarget = null
        manageTarget = null
      },
      dismissText = stringResource(R.string.common_cancel),
    ) {
      Text(
        text = stringResource(R.string.library_playlist_delete_confirm, pendingDelete.name),
      )
    }
  }

  if (showAudioPermissionDialog) {
    XmusicDialog(
      onDismissRequest = { showAudioPermissionDialog = false },
      title = stringResource(R.string.library_scan_perm_title),
      icon = Icons.Rounded.FolderOpen,
      confirmText = stringResource(R.string.library_scan_perm_open_settings),
      confirmTestTag = "local_scan_perm_open_settings",
      onConfirm = {
        showAudioPermissionDialog = false
        val settingsIntent = Intent(
          Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
          Uri.fromParts("package", context.packageName, null),
        )
        runCatching { appSettingsLauncher.launch(settingsIntent) }
      },
      dismissText = stringResource(R.string.common_cancel),
    ) {
      Text(
        text = stringResource(
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            R.string.library_scan_perm_desc_audio
          } else {
            R.string.library_scan_perm_desc_storage
          },
        ),
      )
    }
  }

  if (pendingDeleteDownloadedTracks.isNotEmpty()) {
    val deleteTargets = pendingDeleteDownloadedTracks
    XmusicDialog(
      onDismissRequest = { pendingDeleteDownloadedTracks = emptyList() },
      title = stringResource(R.string.library_download_delete_title),
      icon = Icons.Rounded.DeleteOutline,
      confirmText = stringResource(R.string.common_delete),
      confirmTestTag = "download_batch_delete_confirm",
      isDestructive = true,
      onConfirm = {
        onDeleteDownloadedTracks(deleteTargets)
        val msg = if (deleteTargets.size == 1) {
          resources.getString(R.string.library_download_deleted_single, deleteTargets.first().name)
        } else {
          resources.getString(R.string.library_download_deleted_batch, deleteTargets.size)
        }
        snackbar?.show(msg)
        pendingDeleteDownloadedTracks = emptyList()
        selectionMode = false
        selectedIds = emptySet()
      },
      dismissText = stringResource(R.string.common_cancel),
    ) {
      val confirmMsg = if (deleteTargets.size == 1) {
        stringResource(R.string.library_download_delete_single_confirm, deleteTargets.first().name)
      } else {
        stringResource(R.string.library_download_delete_batch_confirm, deleteTargets.size)
      }
      Text(text = confirmMsg)
    }
  }

  if (showSortSheet) {
    var chosenField by remember { mutableStateOf(PlaylistSortField.NAME) }
    var chosenOrder by remember { mutableStateOf(PlaylistSortOrder.ASC) }
    XmusicBottomSheet(
      onDismissRequest = { showSortSheet = false },
    ) { sheetScope ->
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .semantics { testTagsAsResourceId = true }
          .testTag("library_sort_sheet")
          .padding(horizontal = XmusicSpacing.md)
          .padding(bottom = XmusicSpacing.lg),
      ) {
        Text(
          text = stringResource(R.string.list_sort),
          color = scheme.onSurface,
          fontSize = 17.sp,
          fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(XmusicSpacing.sm))
        Text(
          text = stringResource(R.string.list_sort_modal_by_field),
          color = scheme.onSurfaceVariant,
          fontSize = 12.5.sp,
          fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(6.dp))
        ExpressiveButtonGroup(
          options = listOf(
            ExpressiveGroupOption(PlaylistSortField.NAME, stringResource(R.string.list_sort_modal_by_name), testTag = "sort_field_name"),
            ExpressiveGroupOption(PlaylistSortField.SINGER, stringResource(R.string.list_sort_modal_by_singer), testTag = "sort_field_singer"),
            ExpressiveGroupOption(PlaylistSortField.ALBUM, stringResource(R.string.list_sort_modal_by_album), testTag = "sort_field_album"),
            ExpressiveGroupOption(PlaylistSortField.DURATION, stringResource(R.string.list_sort_modal_by_time), testTag = "sort_field_duration"),
            ExpressiveGroupOption(PlaylistSortField.SOURCE, stringResource(R.string.list_sort_modal_by_source), testTag = "sort_field_source"),
          ),
          selectedId = chosenField,
          onSelect = { chosenField = it },
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(XmusicSpacing.sm))
        Text(
          text = stringResource(R.string.list_sort_modal_by_type),
          color = scheme.onSurfaceVariant,
          fontSize = 12.5.sp,
          fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(6.dp))
        ExpressiveButtonGroup(
          options = listOf(
            ExpressiveGroupOption(PlaylistSortOrder.ASC, stringResource(R.string.list_sort_modal_by_up), testTag = "sort_order_asc"),
            ExpressiveGroupOption(PlaylistSortOrder.DESC, stringResource(R.string.list_sort_modal_by_down), testTag = "sort_order_desc"),
            ExpressiveGroupOption(PlaylistSortOrder.RANDOM, stringResource(R.string.list_sort_modal_by_random), testTag = "sort_order_random"),
          ),
          selectedId = chosenOrder,
          onSelect = { chosenOrder = it },
          modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(XmusicSpacing.md))
        ExpressiveButton(
          text = stringResource(R.string.common_confirm),
          variant = ExpressiveButtonVariant.Filled,
          size = ExpressiveButtonSize.Md,
          onClick = {
            onSortPlaylist(selectedListId, chosenField, chosenOrder)
            sheetScope.dismiss()
          },
          modifier = Modifier
            .fillMaxWidth()
            .testTag("sort_apply_btn"),
        )
      }
    }
  }

  if (showImportSheet) {
    XmusicBottomSheet(
      onDismissRequest = { showImportSheet = false },
    ) { sheetScope ->
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .semantics { testTagsAsResourceId = true }
          .testTag("library_import_sheet")
          .padding(horizontal = XmusicSpacing.md)
          .padding(bottom = XmusicSpacing.lg),
      ) {
        Text(
          text = stringResource(R.string.list_import),
          color = scheme.onSurface,
          fontSize = 18.sp,
          fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(XmusicSpacing.sm))
        SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
          SegmentedCardItem(index = 0, count = 2, modifier = Modifier.fillMaxWidth()) {
            ManageRow(
              icon = Icons.Rounded.Link,
              label = stringResource(R.string.songlist_open_input_placeholder),
              testTag = "library_import_url_option",
              onClick = {
                val clip = runCatching {
                  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                  cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                }.getOrNull().orEmpty()
                if (clip.contains("http://") || clip.contains("https://")) {
                  urlImportInput = clip
                  urlImportSource = BackupRepository.detectSourceFromPlaylistInput(clip, urlImportSource)
                } else {
                  urlImportInput = ""
                }
                showUrlImportDialog = true
              },
            )
          }
          SegmentedCardItem(index = 1, count = 2, modifier = Modifier.fillMaxWidth()) {
            ManageRow(
              icon = Icons.Rounded.FolderOpen,
              label = stringResource(R.string.list_import_part_desc),
              testTag = "library_import_file_option",
              onClick = {
                sheetScope.dismissThen {
                  importPlaylistFileLauncher.launch(arrayOf("*/*"))
                }
              },
            )
          }
        }
      }
    }
  }

  if (showUrlImportDialog) {
    XmusicDialog(
      onDismissRequest = { if (!urlImporting) showUrlImportDialog = false },
      title = stringResource(R.string.list_import),
      icon = Icons.Rounded.Link,
      confirmText = if (urlImporting) "..." else stringResource(R.string.common_confirm),
      confirmEnabled = !urlImporting && urlImportInput.isNotBlank(),
      confirmTestTag = "library_import_url_confirm",
      onConfirm = {
        val clean = urlImportInput.trim()
        val src = BackupRepository.detectSourceFromPlaylistInput(clean, urlImportSource)
        urlImporting = true
        scope.launch {
          runCatching {
            val sdk = AppGraph.musicSdkRegistry.get(src) ?: AppGraph.wySdk
            val normalizedId = normalizePlaylistSourceListId(src, clean) {
              AppGraph.musicSdkRegistry.extractMiguPlaylistId(it)
            }
            val fetched = fetchOnlinePlaylistFull(
              fetchPage = { page -> sdk.getSongListDetail(clean, page) },
            )
            if (fetched.tracks.isEmpty()) {
              throw IllegalStateException(resources.getString(R.string.list_import_tip__failed))
            }
            val title = fetched.info?.name?.ifBlank { normalizedId } ?: normalizedId
            val created = AppGraph.playlistRepository.createUserPlaylist(
              name = title,
              source = src,
              sourceListId = normalizedId,
              initialTracks = fetched.tracks,
            )
            created to fetched.tracks.size
          }.onSuccess { (created, count) ->
            urlImporting = false
            showUrlImportDialog = false
            showImportSheet = false
            onSelectPlaylist(created.id)
            isInDetail = true
            importFeedback = "${created.name} ($count)"
          }.onFailure { err ->
            urlImporting = false
            importFeedback = err.message ?: resources.getString(R.string.list_import_tip__failed)
          }
        }
      },
      dismissText = stringResource(R.string.common_cancel),
      onDismissClick = { if (!urlImporting) showUrlImportDialog = false },
      modifier = Modifier.testTag("library_import_url_dialog"),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        SourceSelectorRow(
          sources = AppGraph.musicSdkRegistry.orderedSources,
          selectedSource = urlImportSource,
          onSelect = { urlImportSource = it },
          contentPadding = PaddingValues(0.dp),
          modifier = Modifier.fillMaxWidth(),
        )
        XmusicFilledTextField(
          value = urlImportInput,
          onValueChange = { value ->
            urlImportInput = value
            val detected = BackupRepository.detectSourceFromPlaylistInput(value, urlImportSource)
            if (detected != urlImportSource) {
              urlImportSource = detected
            }
          },
          placeholder = { Text(stringResource(R.string.songlist_open_input_placeholder), fontSize = 13.sp) },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("library_import_url_input"),
        )
        Text(
          text = stringResource(R.string.songlist_open_input_tip),
          color = scheme.onSurfaceVariant,
          fontSize = 12.sp,
          lineHeight = 17.sp,
        )
      }
    }
  }
}

internal fun filterUserPlaylistsByQuery(
  playlists: List<UserPlaylistInfo>,
  rawQuery: String,
  sourceLabelResolver: (String) -> String,
): List<UserPlaylistInfo> {
  val tokens = rawQuery
    .trim()
    .lowercase(java.util.Locale.ROOT)
    .split(Regex("\\s+"))
    .filter { it.isNotEmpty() }
  if (tokens.isEmpty()) return playlists
  return playlists.filter { pl ->
    val nameLower = pl.name.lowercase(java.util.Locale.ROOT)
    val srcRaw = pl.source?.trim().orEmpty().lowercase(java.util.Locale.ROOT)
    val srcLabel = if (srcRaw.isNotEmpty()) sourceLabelResolver(srcRaw).lowercase(java.util.Locale.ROOT) else ""
    tokens.all { token ->
      nameLower.contains(token) ||
        (srcRaw.isNotEmpty() && srcRaw.contains(token)) ||
        (srcLabel.isNotEmpty() && srcLabel.contains(token))
    }
  }
}
