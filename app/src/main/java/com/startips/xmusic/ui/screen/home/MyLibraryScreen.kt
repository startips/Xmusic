package com.startips.xmusic.ui.screen.home

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.download.DownloadStatus
import com.startips.xmusic.data.download.DownloadTaskItem
import com.startips.xmusic.data.local.LocalScanState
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
import com.startips.xmusic.ui.components.list.TrackListItem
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
import com.startips.xmusic.ui.components.m3e.rememberIconMotionModifier
import com.startips.xmusic.ui.components.m3e.SegmentedCardGroup
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicDialog
import com.startips.xmusic.ui.components.m3e.XmusicFilledTextField
import com.startips.xmusic.ui.components.m3e.XmusicFloatingToolbar
import com.startips.xmusic.ui.components.m3e.XmusicGlass
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.components.m3e.XmusicWavyLinearProgress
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
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal fun filterVisibleDownloadTasks(tasks: List<DownloadTaskItem>): List<DownloadTaskItem> {
  return tasks.filter {
    it.status == DownloadStatus.QUEUED ||
      it.status == DownloadStatus.DOWNLOADING ||
      it.status == DownloadStatus.FAILED
  }
}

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

private class PlaylistDragReorderState {
  var draggingId by mutableStateOf<String?>(null)
  var dragDeltaY by mutableFloatStateOf(0f)
  var autoScrollSpeed by mutableFloatStateOf(0f)
  val isDragging: Boolean get() = draggingId != null
}

private data class BuiltinPlaylistTileSpec(
  val id: String,
  val title: String,
  val icon: ImageVector,
  val iconBg: Color,
  val iconTint: Color,
  val testTag: String,
  val iconMotion: ExpressiveIconMotion,
  val count: Int? = null,
  val activeTaskBadge: Int = 0,
  val isHighlighted: Boolean = false,
  val isPlaying: Boolean = false,
  val isLoading: Boolean = false,
)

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
  LaunchedEffect(selectedListId, isInDetail, isHorizontal) {
    if (isHorizontal || isInDetail) {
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

@Composable
private fun LibraryDetailPane(
  selectedListId: String,
  activeTitle: String,
  activeUserPlaylist: UserPlaylistInfo?,
  displayTracks: List<MusicTrack>,
  currentTrackId: String?,
  favoriteIds: Set<String>,
  downloadedIds: Set<String>,
  visibleDownloadTasks: List<DownloadTaskItem>,
  localScanState: LocalScanState,
  showBackButton: Boolean,
  isRefreshingPlaylist: Boolean = false,
  hasPendingPlaylistUpdate: Boolean = false,
  showFilterBar: Boolean,
  filterQuery: String,
  selectionMode: Boolean,
  selectedIds: Set<String>,
  importFeedback: String?,
  onBack: () -> Unit,
  onDismissFeedback: () -> Unit,
  onToggleFilterBar: () -> Unit,
  onFilterQueryChange: (String) -> Unit,
  onOpenSort: () -> Unit,
  onToggleSelectionMode: () -> Unit,
  onSelectedIdsChange: (Set<String>) -> Unit,
  onOpenManage: (UserPlaylistInfo) -> Unit,
  onTriggerScanLocal: () -> Unit,
  onTriggerScanFolder: () -> Unit,
  onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onOpenTrackActions: (MusicTrack) -> Unit,
  onBatchAddToPlaylist: (List<MusicTrack>) -> Unit,
  onBatchMoveToPlaylist: (List<MusicTrack>) -> Unit,
  onBatchDownload: (List<MusicTrack>) -> Unit,
  onRemoveTracks: (List<String>) -> Unit,
  onReorderTracks: (List<String>) -> Unit = {},
  onRetryDownload: (String) -> Unit,
  onCancelDownload: (String) -> Unit,
  onDismissDownloadTask: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val snackbar = LocalXmusicSnackbar.current
  val density = LocalDensity.current
  val selectedTracks = remember(displayTracks, selectedIds) {
    displayTracks.filter { it.id in selectedIds }
  }
  var filterTransitionActive by remember(selectedListId) { mutableStateOf(false) }
  LaunchedEffect(showFilterBar, filterQuery) {
    if (showFilterBar || filterQuery.isNotBlank()) {
      filterTransitionActive = true
    } else if (filterTransitionActive) {
      kotlinx.coroutines.delay(420L)
      filterTransitionActive = false
    }
  }

  val trackListState = rememberLazyListState()
  val trackDragState = remember { PlaylistDragReorderState() }
  var workingTracks by remember(selectedListId) { mutableStateOf(displayTracks) }
  LaunchedEffect(selectedListId) {
    trackDragState.draggingId = null
    trackDragState.dragDeltaY = 0f
    trackDragState.autoScrollSpeed = 0f
    workingTracks = displayTracks
  }
  LaunchedEffect(displayTracks, trackDragState.draggingId) {
    if (trackDragState.draggingId == null) {
      workingTracks = displayTracks
    }
  }
  val canDragTracks = !selectionMode && filterQuery.isBlank() && workingTracks.size >= 2
  val trackEdgeZonePx = with(density) { 56.dp.toPx() }
  val trackMaxEdgeStepPx = with(density) { 10.dp.toPx() }
  val latestWorkingTracks by rememberUpdatedState(workingTracks)
  val latestDisplayTracks by rememberUpdatedState(displayTracks)
  val latestCanDragTracks by rememberUpdatedState(canDragTracks)
  val latestOnReorderTracks by rememberUpdatedState(onReorderTracks)

  fun checkTrackNeighborSwap(state: LazyListState) {
    val currentId = trackDragState.draggingId ?: return
    val list = latestWorkingTracks
    val fromIdx = list.indexOfFirst { it.id == currentId }
    if (fromIdx < 0) return
    val visible = state.layoutInfo.visibleItemsInfo
    val draggedInfo = visible.firstOrNull { it.key == currentId } ?: return
    val draggedCenterY = draggedInfo.offset + trackDragState.dragDeltaY + draggedInfo.size / 2f
    val toIdx = when {
      trackDragState.dragDeltaY > 0f && fromIdx < list.lastIndex -> {
        val nextInfo = visible.firstOrNull { it.key == list[fromIdx + 1].id }
        if (nextInfo != null && draggedCenterY > nextInfo.offset + nextInfo.size / 2f) fromIdx + 1 else -1
      }
      trackDragState.dragDeltaY < 0f && fromIdx > 0 -> {
        val prevInfo = visible.firstOrNull { it.key == list[fromIdx - 1].id }
        if (prevInfo != null && draggedCenterY < prevInfo.offset + prevInfo.size / 2f) fromIdx - 1 else -1
      }
      else -> -1
    }
    if (toIdx in list.indices && toIdx != fromIdx) {
      val targetInfo = visible.firstOrNull { it.key == list[toIdx].id } ?: return
      val mutable = list.toMutableList()
      val moved = mutable.removeAt(fromIdx)
      mutable.add(toIdx, moved)
      workingTracks = mutable
      trackDragState.dragDeltaY -= (targetInfo.offset - draggedInfo.offset)
      haptics.perform(HapticType.TICK)
    }
  }

  LaunchedEffect(trackDragState.draggingId, trackListState) {
    while (trackDragState.draggingId != null) {
      withFrameNanos {}
      val speed = trackDragState.autoScrollSpeed
      if (speed != 0f) {
        val canScroll = if (speed < 0f) trackListState.canScrollBackward else trackListState.canScrollForward
        if (canScroll) {
          val scrolled = trackListState.scrollBy(speed)
          if (scrolled != 0f) {
            checkTrackNeighborSwap(trackListState)
          }
        }
      }
    }
  }

  fun finishTrackDrag() {
    trackDragState.autoScrollSpeed = 0f
    val finalIds = latestWorkingTracks.map { it.id }
    val origIds = latestDisplayTracks.map { it.id }
    trackDragState.draggingId = null
    trackDragState.dragDeltaY = 0f
    if (finalIds != origIds) {
      latestOnReorderTracks(finalIds)
    }
  }

  Column(modifier = modifier.fillMaxSize()) {
    // Row 1 (40.dp): Back + Active Playlist Title + Play All / Scan Local
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(HomeHeaderMetrics.PrimaryRowHeight)
        .padding(horizontal = HomeHeaderMetrics.HorizontalPadding),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (showBackButton) {
        ExpressiveIconButton(
          onClick = onBack,
          size = 34.dp,
          minTouchSize = 34.dp,
          backgroundColor = scheme.surfaceContainerHigh.copy(alpha = 0.85f),
          contentColor = scheme.onSurface,
          icon = Icons.AutoMirrored.Rounded.ArrowBack,
          iconSize = 18.dp,
          iconMotion = ExpressiveIconMotion.NudgeLeft,
          actionDelayMs = 140L,
          modifier = Modifier.testTag("library_back_btn"),
        )
      }

      Text(
        text = "$activeTitle (${displayTracks.size})",
        color = scheme.onSurface,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
          .weight(1f)
          .testTag("library_header"),
      )

      if (selectedListId == PlaylistRepository.LIST_ID_LOCAL) {
        ExpressiveButton(
          text = stringResource(
            if (localScanState.isScanning) R.string.library_scanning else R.string.library_scan_local,
          ),
          icon = Icons.Rounded.FolderOpen,
          variant = ExpressiveButtonVariant.Tonal,
          size = ExpressiveButtonSize.Sm,
          enabled = !localScanState.isScanning,
          onClick = onTriggerScanLocal,
          modifier = Modifier.testTag("library_scan_local_btn"),
        )
      } else if (displayTracks.isNotEmpty() && !selectionMode) {
        ExpressiveButton(
          text = stringResource(R.string.play_all),
          icon = Icons.Rounded.PlayArrow,
          variant = ExpressiveButtonVariant.Tonal,
          size = ExpressiveButtonSize.Sm,
          onClick = { onPlayTrack(displayTracks.first(), displayTracks) },
          modifier = Modifier.testTag("library_play_all"),
        )
      }
    }

    Spacer(Modifier.height(HomeHeaderMetrics.RowGap))

    // Row 2 (34.dp): Playlist-scoped contextual actions
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier
        .fillMaxWidth()
        .height(HomeHeaderMetrics.SecondaryRowHeight)
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = HomeHeaderMetrics.HorizontalPadding),
    ) {
      ExpressiveIconButton(
        onClick = onToggleFilterBar,
        active = showFilterBar,
        size = 34.dp,
        minTouchSize = 34.dp,
        backgroundColor = if (showFilterBar) scheme.primaryContainer else scheme.surfaceContainerHigh.copy(alpha = 0.72f),
        contentColor = if (showFilterBar) scheme.primary else scheme.onSurfaceVariant,
        icon = Icons.Rounded.Search,
        iconSize = 18.dp,
        iconMotion = ExpressiveIconMotion.Pop,
        modifier = Modifier.testTag("library_filter_btn"),
      )
      ExpressiveIconButton(
        onClick = onOpenSort,
        size = 34.dp,
        minTouchSize = 34.dp,
        backgroundColor = scheme.surfaceContainerHigh.copy(alpha = 0.72f),
        contentColor = scheme.onSurfaceVariant,
        icon = Icons.Rounded.SwapVert,
        iconSize = 18.dp,
        iconMotion = ExpressiveIconMotion.FlipVertical,
        actionDelayMs = XmusicMotion.SHEET_OPEN_DELAY_MS,
        contentDescription = stringResource(R.string.list_sort),
        modifier = Modifier.testTag("library_sort_btn"),
      )
      ExpressiveIconButton(
        onClick = onToggleSelectionMode,
        active = selectionMode,
        size = 34.dp,
        minTouchSize = 34.dp,
        backgroundColor = if (selectionMode) scheme.primaryContainer else scheme.surfaceContainerHigh.copy(alpha = 0.72f),
        contentColor = if (selectionMode) scheme.primary else scheme.onSurfaceVariant,
        icon = Icons.Rounded.Checklist,
        iconSize = 18.dp,
        iconMotion = ExpressiveIconMotion.Pop,
        contentDescription = stringResource(R.string.library_multiselect),
        modifier = Modifier.testTag("library_multiselect_btn"),
      )
      if (activeUserPlaylist != null) {
        ExpressiveIconButton(
          onClick = { onOpenManage(activeUserPlaylist) },
          enabled = !isRefreshingPlaylist,
          size = 34.dp,
          minTouchSize = 34.dp,
          backgroundColor = scheme.surfaceContainerHigh.copy(alpha = 0.72f),
          contentColor = scheme.onSurfaceVariant,
          actionDelayMs = XmusicMotion.SHEET_OPEN_DELAY_MS,
          contentDescription = stringResource(R.string.library_playlist_manage),
          modifier = Modifier.testTag("library_manage_playlist_btn"),
        ) {
          if (isRefreshingPlaylist) {
            XmusicLoadingIndicator(size = 20.dp, contained = false)
          } else {
            Box {
              Icon(
                imageVector = Icons.Rounded.MoreHoriz,
                contentDescription = stringResource(R.string.library_playlist_manage),
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
              )
              if (hasPendingPlaylistUpdate) {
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
      if (selectedListId == PlaylistRepository.LIST_ID_LOCAL) {
        ExpressiveIconButton(
          onClick = onTriggerScanFolder,
          size = 34.dp,
          minTouchSize = 34.dp,
          backgroundColor = scheme.surfaceContainerHigh.copy(alpha = 0.72f),
          contentColor = scheme.onSurfaceVariant,
          icon = Icons.Rounded.CreateNewFolder,
          iconSize = 18.dp,
          iconMotion = ExpressiveIconMotion.TwistAdd,
          actionDelayMs = XmusicMotion.SHEET_OPEN_DELAY_MS,
          contentDescription = stringResource(R.string.library_scan_folder),
          modifier = Modifier.testTag("library_scan_folder_btn"),
        )
      }
    }

    Spacer(Modifier.height(XmusicSpacing.xxs))

    if (!importFeedback.isNullOrBlank()) {
      ImportFeedbackBar(
        message = importFeedback,
        onDismiss = onDismissFeedback,
      )
    }

    AnimatedVisibility(visible = showFilterBar) {
      XmusicFilledTextField(
        value = filterQuery,
        onValueChange = onFilterQueryChange,
        singleLine = true,
        placeholder = { Text(stringResource(R.string.library_filter_hint), fontSize = 13.5.sp) },
        trailingIcon = {
          if (filterQuery.isNotEmpty()) {
            IconButton(onClick = { onFilterQueryChange("") }) {
              Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
            }
          }
        },
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = XmusicSpacing.md, vertical = 4.dp)
          .testTag("library_filter_input"),
      )
    }

    AnimatedVisibility(visible = selectionMode) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = XmusicSpacing.md, vertical = 4.dp)
          .clip(RoundedCornerShape(XmusicRadius.md))
          .background(scheme.secondaryContainer.copy(alpha = 0.7f))
          .padding(horizontal = 10.dp, vertical = 6.dp)
          .testTag("library_multiselect_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.list_select_count).replace("{count}", "${selectedTracks.size}"),
          color = scheme.onSecondaryContainer,
          fontSize = 13.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        Row(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          ExpressiveButton(
            text = stringResource(R.string.list_select_all),
            variant = ExpressiveButtonVariant.Tonal,
            size = ExpressiveButtonSize.Sm,
            onClick = { onSelectedIdsChange(displayTracks.mapTo(HashSet()) { it.id }) },
            modifier = Modifier.testTag("multiselect_select_all"),
          )
          ExpressiveButton(
            text = stringResource(R.string.list_select_unall),
            variant = ExpressiveButtonVariant.Tonal,
            size = ExpressiveButtonSize.Sm,
            onClick = {
              val allSet = displayTracks.mapTo(HashSet()) { it.id }
              onSelectedIdsChange(allSet - selectedIds)
            },
            modifier = Modifier.testTag("multiselect_invert"),
          )
          ExpressiveButton(
            text = stringResource(R.string.list_select_cancel),
            variant = ExpressiveButtonVariant.Surface,
            size = ExpressiveButtonSize.Sm,
            onClick = onToggleSelectionMode,
            modifier = Modifier.testTag("multiselect_cancel"),
          )
        }
      }
    }

    AnimatedVisibility(visible = selectedListId == PlaylistRepository.LIST_ID_DOWNLOAD && visibleDownloadTasks.isNotEmpty()) {
      DownloadTasksSection(
        tasks = visibleDownloadTasks,
        onRetry = onRetryDownload,
        onCancel = onCancelDownload,
        onDismiss = onDismissDownloadTask,
      )
    }

    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      val toolbarHazeState = rememberHazeState()
      val libraryBlurEnabled = XmusicGlass.isRealtimeBlurEnabled()
      if (displayTracks.isEmpty()) {
        Box(
          modifier = Modifier.fillMaxSize(),
          contentAlignment = Alignment.Center,
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = XmusicSpacing.lg),
          ) {
            Icon(
              imageVector = when (selectedListId) {
                PlaylistRepository.LIST_ID_LOCAL -> Icons.Rounded.FolderOpen
                PlaylistRepository.LIST_ID_DOWNLOAD -> Icons.Rounded.Download
                PlaylistRepository.LIST_ID_LOVE -> Icons.Rounded.FavoriteBorder
                else -> Icons.Rounded.MusicNote
              },
              contentDescription = null,
              tint = scheme.onSurfaceVariant.copy(alpha = 0.5f),
              modifier = Modifier.size(44.dp),
            )
            Spacer(Modifier.height(XmusicSpacing.xs))
            Text(
              text = stringResource(
                if (selectedListId == PlaylistRepository.LIST_ID_LOCAL) R.string.library_scan_empty else R.string.no_item,
              ),
              color = scheme.onSurfaceVariant,
              fontSize = 14.sp,
            )
            if (selectedListId == PlaylistRepository.LIST_ID_LOCAL && localScanState.isScanning) {
              Spacer(Modifier.height(8.dp))
              XmusicLoadingIndicator(size = 28.dp, contained = false)
            }
          }
        }
      } else {
        LazyColumn(
          state = trackListState,
          userScrollEnabled = !trackDragState.isDragging,
          modifier = Modifier
            .fillMaxSize()
            .then(if (libraryBlurEnabled) Modifier.hazeSource(state = toolbarHazeState) else Modifier)
            .pointerInput(trackListState, selectedListId) {
              detectDragGesturesAfterLongPress(
                onDragStart = { offset ->
                  if (!latestCanDragTracks) return@detectDragGesturesAfterLongPress
                  val list = latestWorkingTracks
                  val idSet = list.mapTo(HashSet()) { it.id }
                  val y = offset.y.toInt()
                  val hit = trackListState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                    info.key in idSet && y in info.offset..(info.offset + info.size)
                  } ?: return@detectDragGesturesAfterLongPress
                  trackDragState.draggingId = hit.key as String
                  trackDragState.dragDeltaY = 0f
                  trackDragState.autoScrollSpeed = 0f
                  haptics.perform(HapticType.CONFIRM)
                },
                onDrag = { change, dragAmount ->
                  val currentId = trackDragState.draggingId ?: return@detectDragGesturesAfterLongPress
                  change.consume()
                  trackDragState.dragDeltaY += dragAmount.y
                  val list = latestWorkingTracks
                  val fromIdx = list.indexOfFirst { it.id == currentId }
                  if (fromIdx == 0 && trackDragState.dragDeltaY < -24f) {
                    trackDragState.dragDeltaY = -24f
                  } else if (fromIdx == list.lastIndex && trackDragState.dragDeltaY > 24f) {
                    trackDragState.dragDeltaY = 24f
                  }
                  checkTrackNeighborSwap(trackListState)
                  val layoutInfo = trackListState.layoutInfo
                  val draggedInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == currentId }
                  if (draggedInfo != null) {
                    val draggedTop = draggedInfo.offset + trackDragState.dragDeltaY
                    val draggedBottom = draggedTop + draggedInfo.size
                    val vpTop = layoutInfo.viewportStartOffset.toFloat()
                    val vpBottom = layoutInfo.viewportEndOffset.toFloat()
                    trackDragState.autoScrollSpeed = when {
                      draggedBottom > vpBottom - trackEdgeZonePx && trackDragState.dragDeltaY > 0f -> {
                        val frac = ((draggedBottom - (vpBottom - trackEdgeZonePx)) / trackEdgeZonePx).coerceIn(0.2f, 1f)
                        trackMaxEdgeStepPx * frac
                      }
                      draggedTop < vpTop + trackEdgeZonePx && trackDragState.dragDeltaY < 0f -> {
                        val frac = (((vpTop + trackEdgeZonePx) - draggedTop) / trackEdgeZonePx).coerceIn(0.2f, 1f)
                        -trackMaxEdgeStepPx * frac
                      }
                      else -> 0f
                    }
                  }
                },
                onDragEnd = { finishTrackDrag() },
                onDragCancel = { finishTrackDrag() },
              )
            }
            .testTag("library_list")
            .padding(horizontal = XmusicSpacing.xs),
          contentPadding = PaddingValues(
            bottom = (if (selectionMode && selectedTracks.isNotEmpty()) 84.dp else XmusicSpacing.md) + LocalHomeBottomInset.current,
          ),
        ) {
          itemsIndexed(
            items = workingTracks,
            key = { _, t -> t.id },
            contentType = { _, _ -> "track" },
          ) { index, track ->
            val checked = track.id in selectedIds
            val isDragged = trackDragState.draggingId == track.id
            TrackListItem(
              track = track,
              index = index,
              isPlayingTrack = track.id == currentTrackId,
              isFavorite = track.id in favoriteIds,
              selectionMode = selectionMode,
              isSelected = checked,
              isDownloaded = track.id in downloadedIds,
              isDragged = isDragged,
              isAnyDragged = trackDragState.isDragging,
              dragTranslationY = if (isDragged) trackDragState.dragDeltaY else 0f,
              onClick = {
                if (trackDragState.isDragging) return@TrackListItem
                if (selectionMode) {
                  onSelectedIdsChange(if (checked) selectedIds - track.id else selectedIds + track.id)
                } else {
                  onPlayTrack(track, workingTracks)
                }
              },
              onLongClick = null,
              onToggleFavorite = { onToggleFavorite(track) },
              showSourceBadge = true,
              onMoreClick = { onOpenTrackActions(track) },
              modifier = Modifier
                .then(
                  if (
                    shouldAnimateLibraryTrackItem(
                      selectedListId = selectedListId,
                      isDragged = isDragged,
                      isAnyDragged = trackDragState.isDragging,
                      isFiltering = showFilterBar || filterQuery.isNotBlank() || filterTransitionActive,
                    )
                  ) {
                    Modifier.animateItem()
                  } else {
                    Modifier
                  },
                )
                .zIndex(if (isDragged) 1f else 0f),
            )
          }
        }
      }

      androidx.compose.animation.AnimatedVisibility(
        visible = selectionMode && selectedTracks.isNotEmpty(),
        enter = slideInVertically(XmusicMotion.expressiveBounce()) { it / 2 } +
          scaleIn(initialScale = 0.88f, animationSpec = XmusicMotion.expressiveBounce()) +
          fadeIn(),
        exit = slideOutVertically { it / 2 } + scaleOut(targetScale = 0.90f) + fadeOut(),
        modifier = Modifier
          .align(Alignment.BottomCenter)
          .padding(bottom = 12.dp + LocalHomeBottomInset.current),
      ) {
        XmusicFloatingToolbar(
          containerColor = scheme.primaryContainer,
          contentColor = scheme.onPrimaryContainer,
          hazeState = toolbarHazeState,
          modifier = Modifier.testTag("library_multiselect_actions"),
        ) {
          ExpressiveIconButton(
            onClick = { onBatchAddToPlaylist(selectedTracks) },
            size = 40.dp,
            backgroundColor = Color.Transparent,
            contentColor = scheme.onPrimaryContainer,
            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
            iconSize = 20.dp,
            contentDescription = stringResource(R.string.library_add_to_playlist),
            modifier = Modifier.testTag("multiselect_add_to_playlist"),
          )
          ExpressiveIconButton(
            onClick = { onBatchMoveToPlaylist(selectedTracks) },
            size = 40.dp,
            backgroundColor = Color.Transparent,
            contentColor = scheme.onPrimaryContainer,
            icon = Icons.AutoMirrored.Rounded.DriveFileMove,
            iconSize = 20.dp,
            contentDescription = stringResource(R.string.library_move_to_playlist),
            modifier = Modifier.testTag("multiselect_move_to_playlist"),
          )
          if (selectedListId != PlaylistRepository.LIST_ID_LOCAL) {
            ExpressiveIconButton(
              onClick = { onBatchDownload(selectedTracks) },
              size = 40.dp,
              backgroundColor = Color.Transparent,
              contentColor = scheme.onPrimaryContainer,
              icon = Icons.Rounded.Download,
              iconSize = 20.dp,
              contentDescription = stringResource(R.string.library_download_track),
              modifier = Modifier.testTag("multiselect_download"),
            )
          }
          ExpressiveIconButton(
            onClick = { onRemoveTracks(selectedTracks.map { it.id }) },
            size = 40.dp,
            backgroundColor = scheme.errorContainer,
            contentColor = scheme.onErrorContainer,
            icon = Icons.Rounded.DeleteOutline,
            iconSize = 20.dp,
            contentDescription = stringResource(R.string.list_remove),
            modifier = Modifier.testTag("multiselect_remove"),
          )
        }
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

internal fun shouldAnimateLibraryTrackItem(
  selectedListId: String,
  isDragged: Boolean,
  isAnyDragged: Boolean,
  isFiltering: Boolean = false,
): Boolean {
  if (isDragged) return false
  // The Recent/Default list promotes the tapped track to index 0 on every play; keep placement
  // animation enabled during drag-reordering or active search/filtering so filtered results
  // rebound upward smoothly like Favorites without jittering on normal play promotion.
  return selectedListId != PlaylistRepository.LIST_ID_DEFAULT || isAnyDragged || isFiltering
}

@Composable
private fun LibraryActionPill(
  icon: ImageVector,
  label: String,
  containerColor: Color,
  contentColor: Color,
  testTag: String,
  iconMotion: ExpressiveIconMotion = ExpressiveIconMotion.None,
  actionDelayMs: Long = XmusicMotion.SHEET_OPEN_DELAY_MS,
  onClick: () -> Unit,
) {
  val haptics = LocalXmusicHaptics.current
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val bouncy = rememberBouncyClickState(dipScale = 0.87f, dipMs = 60, dampingRatio = 0.36f, stiffness = 430f)
  val latestOnClick by rememberUpdatedState(onClick)
  var motionTrigger by remember { mutableStateOf(0) }
  val iconMotionMod = rememberIconMotionModifier(iconMotion, motionTrigger)
  val pressScale by animateFloatAsState(
    targetValue = if (pressed) 0.94f else 1f,
    animationSpec = if (pressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "libActionPillScale",
  )
  Row(
    modifier = Modifier
      .testTag(testTag)
      .height(30.dp)
      .graphicsLayer {
        val s = pressScale * bouncy.scale
        scaleX = s
        scaleY = s
      }
      .clip(RoundedCornerShape(XmusicRadius.full))
      .background(containerColor)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
      ) {
        if (actionDelayMs > 0L && bouncy.isPending) return@clickable
        motionTrigger++
        haptics.perform(HapticType.LIGHT)
        bouncy.trigger(actionDelayMs) { latestOnClick() }
      }
      .padding(horizontal = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = label,
      tint = contentColor,
      modifier = Modifier
        .size(15.dp)
        .then(iconMotionMod),
    )
    Text(
      text = label,
      color = contentColor,
      fontSize = 12.5.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun LibraryCompactIconPill(
  icon: ImageVector,
  contentDescription: String,
  containerColor: Color,
  contentColor: Color,
  testTag: String,
  iconMotion: ExpressiveIconMotion = ExpressiveIconMotion.None,
  actionDelayMs: Long = XmusicMotion.SHEET_OPEN_DELAY_MS,
  onClick: () -> Unit,
) {
  ExpressiveIconButton(
    onClick = onClick,
    size = HomeHeaderMetrics.ChipHeight,
    minTouchSize = HomeHeaderMetrics.ChipHeight,
    backgroundColor = containerColor,
    contentColor = contentColor,
    icon = icon,
    iconSize = 18.dp,
    iconMotion = iconMotion,
    actionDelayMs = actionDelayMs,
    contentDescription = contentDescription,
    modifier = Modifier.testTag(testTag),
  )
}

private class BuiltinTileMotionState {
  var lastSlotIndex = -1
  var syncShift by mutableStateOf(Offset.Zero)
  val animOffset = Animatable(Offset.Zero, Offset.VectorConverter)
  var animToken by mutableIntStateOf(0)
}

@Composable
private fun BuiltinTileReorderGrid(
  specs: List<BuiltinPlaylistTileSpec>,
  draggingId: String?,
  externalDragging: Boolean,
  onDragStart: (String) -> Unit,
  onReorderWorking: (List<String>) -> Unit,
  onDragFinish: () -> Unit,
  onTileClick: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val density = LocalDensity.current
  val haptics = LocalXmusicHaptics.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val gapPx = with(density) { 10.dp.roundToPx() }
  val minCellHPx = with(density) { 68.dp.roundToPx() }
  val maxOverscrollPx = with(density) { 26.dp.toPx() }

  var dragOffset by remember { mutableStateOf(Offset.Zero) }
  var settlingId by remember { mutableStateOf<String?>(null) }
  var measuredCellW by remember { mutableFloatStateOf(0f) }
  var measuredCellH by remember { mutableFloatStateOf(0f) }
  val tileMotions = remember { HashMap<String, BuiltinTileMotionState>() }

  val latestSpecs by rememberUpdatedState(specs)
  val latestDraggingId by rememberUpdatedState(draggingId)
  val latestReducedMotion by rememberUpdatedState(reducedMotion)
  val latestOnDragStart by rememberUpdatedState(onDragStart)
  val latestOnReorderWorking by rememberUpdatedState(onReorderWorking)
  val latestOnDragFinish by rememberUpdatedState(onDragFinish)

  fun finishDrag() {
    val activeId = latestDraggingId
    val residual = dragOffset
    if (activeId != null && !latestReducedMotion && (residual.x != 0f || residual.y != 0f)) {
      val motion = tileMotions.getOrPut(activeId) { BuiltinTileMotionState() }
      motion.syncShift += residual
      motion.animToken++
      settlingId = activeId
    } else {
      settlingId = null
    }
    dragOffset = Offset.Zero
    latestOnDragFinish()
  }

  Layout(
    modifier = modifier.pointerInput(gapPx) {
      detectDragGesturesAfterLongPress(
        onDragStart = { offset ->
          val currentSpecs = latestSpecs
          val cellW = measuredCellW
          val cellH = measuredCellH
          if (currentSpecs.isEmpty() || cellW <= 0f || cellH <= 0f) return@detectDragGesturesAfterLongPress
          val stepX = cellW + gapPx
          val stepY = cellH + gapPx
          val rowCount = (currentSpecs.size + 1) / 2
          val col = if (offset.x < cellW + gapPx / 2f) 0 else 1
          val row = (offset.y / stepY).toInt().coerceIn(0, rowCount - 1)
          val idx = (row * 2 + col).coerceIn(0, currentSpecs.lastIndex)
          val hitId = currentSpecs[idx].id
          settlingId = null
          dragOffset = Offset.Zero
          latestOnDragStart(hitId)
          haptics.perform(HapticType.CONFIRM)
        },
        onDrag = { change, dragAmount ->
          val activeId = latestDraggingId ?: return@detectDragGesturesAfterLongPress
          val currentSpecs = latestSpecs
          val cellW = measuredCellW
          val cellH = measuredCellH
          if (currentSpecs.isEmpty() || cellW <= 0f || cellH <= 0f) return@detectDragGesturesAfterLongPress
          change.consume()

          val stepX = cellW + gapPx
          val stepY = cellH + gapPx
          val rowCount = (currentSpecs.size + 1) / 2
          val order = currentSpecs.map { it.id }
          val fromIdx = order.indexOf(activeId)
          if (fromIdx !in order.indices) return@detectDragGesturesAfterLongPress
          val fromCol = fromIdx % 2
          val fromRow = fromIdx / 2
          val baseX = fromCol * stepX
          val baseY = fromRow * stepY
          val gridW = cellW * 2f + gapPx
          val gridH = cellH * rowCount + gapPx * (rowCount - 1)

          val nextOffset = dragOffset + dragAmount
          val minDx = -baseX - maxOverscrollPx
          val maxDx = (gridW - cellW) - baseX + maxOverscrollPx
          val minDy = -baseY - maxOverscrollPx
          val maxDy = (gridH - cellH) - baseY + maxOverscrollPx
          dragOffset = Offset(
            x = nextOffset.x.coerceIn(minDx, maxDx),
            y = nextOffset.y.coerceIn(minDy, maxDy),
          )

          val centerX = baseX + cellW / 2f + dragOffset.x
          val centerY = baseY + cellH / 2f + dragOffset.y
          val seamX = cellW + gapPx / 2f
          val hystX = cellW * 0.10f
          val targetCol = when (fromCol) {
            0 -> if (centerX > seamX + hystX) 1 else 0
            else -> if (centerX < seamX - hystX) 0 else 1
          }

          val hystY = cellH * 0.14f
          val targetRow = when {
            centerY > (fromRow + 1) * stepY - gapPx / 2f + hystY ->
              (centerY / stepY).toInt().coerceIn(0, rowCount - 1)
            centerY < fromRow * stepY - gapPx / 2f - hystY ->
              (centerY / stepY).toInt().coerceIn(0, rowCount - 1)
            else -> fromRow
          }

          val toIdx = (targetRow * 2 + targetCol).coerceIn(0, order.lastIndex)
          if (toIdx != fromIdx) {
            val mutable = order.toMutableList()
            val moved = mutable.removeAt(fromIdx)
            mutable.add(toIdx, moved)
            latestOnReorderWorking(mutable)
            val newCol = toIdx % 2
            val newRow = toIdx / 2
            dragOffset -= Offset(
              x = (newCol - fromCol) * stepX,
              y = (newRow - fromRow) * stepY,
            )
            haptics.perform(HapticType.TICK)
          }
        },
        onDragEnd = { finishDrag() },
        onDragCancel = { finishDrag() },
      )
    },
    content = {
      val stepX = measuredCellW + gapPx
      val stepY = measuredCellH + gapPx
      specs.forEachIndexed { slotIndex, spec ->
        key(spec.id) {
          val isDragged = draggingId == spec.id
          val isSettling = settlingId == spec.id
          val motion = remember(spec.id) { tileMotions.getOrPut(spec.id) { BuiltinTileMotionState() } }

          if (motion.lastSlotIndex == -1) {
            motion.lastSlotIndex = slotIndex
          } else if (motion.lastSlotIndex != slotIndex) {
            if (!isDragged && !reducedMotion && measuredCellW > 0f && measuredCellH > 0f) {
              val oldPos = Offset(
                x = (motion.lastSlotIndex % 2) * stepX,
                y = (motion.lastSlotIndex / 2) * stepY,
              )
              val newPos = Offset(
                x = (slotIndex % 2) * stepX,
                y = (slotIndex / 2) * stepY,
              )
              motion.syncShift += (oldPos - newPos)
              motion.animToken++
            }
            motion.lastSlotIndex = slotIndex
          }

          LaunchedEffect(motion.animToken, isDragged, reducedMotion) {
            if (isDragged) {
              motion.syncShift = Offset.Zero
              if (motion.animOffset.value != Offset.Zero) {
                motion.animOffset.snapTo(Offset.Zero)
              }
              return@LaunchedEffect
            }
            if (reducedMotion) {
              motion.syncShift = Offset.Zero
              if (motion.animOffset.value != Offset.Zero) {
                motion.animOffset.snapTo(Offset.Zero)
              }
              if (settlingId == spec.id) settlingId = null
              return@LaunchedEffect
            }
            val start = motion.animOffset.value + motion.syncShift
            if (start != Offset.Zero) {
              motion.animOffset.snapTo(start)
              motion.syncShift = Offset.Zero
              motion.animOffset.animateTo(
                targetValue = Offset.Zero,
                animationSpec = XmusicMotion.spatialSmooth(),
              )
            }
            if (settlingId == spec.id) {
              settlingId = null
            }
          }

          val visualOffset = if (isDragged) {
            dragOffset
          } else {
            motion.animOffset.value + motion.syncShift
          }
          val zOrder = when {
            isDragged -> 10f
            isSettling -> 5f
            else -> 0f
          }

          BuiltinPlaylistTile(
            spec = spec,
            isDragged = isDragged,
            isAnyDragged = draggingId != null,
            dragOffset = visualOffset,
            zOrder = zOrder,
            enabled = draggingId == null && !externalDragging,
            onClick = { onTileClick(spec.id) },
          )
        }
      }
    },
  ) { measurables, constraints ->
    val count = measurables.size
    if (count == 0) {
      layout(constraints.minWidth, 0) {}
    } else {
      val totalW = constraints.maxWidth
      val cellW = ((totalW - gapPx) / 2).coerceAtLeast(0)
      val maxIntrinsicH = measurables.maxOfOrNull { it.maxIntrinsicHeight(cellW) } ?: minCellHPx
      val cellH = maxOf(minCellHPx, maxIntrinsicH)
      val cellConstraints = Constraints.fixed(cellW, cellH)
      val placeables = measurables.map { it.measure(cellConstraints) }
      val rowCount = (count + 1) / 2
      val totalH = rowCount * cellH + (rowCount - 1).coerceAtLeast(0) * gapPx

      if (measuredCellW != cellW.toFloat()) measuredCellW = cellW.toFloat()
      if (measuredCellH != cellH.toFloat()) measuredCellH = cellH.toFloat()

      layout(totalW, totalH) {
        placeables.forEachIndexed { idx, placeable ->
          val col = idx % 2
          val row = idx / 2
          placeable.placeRelative(
            x = col * (cellW + gapPx),
            y = row * (cellH + gapPx),
          )
        }
      }
    }
  }
}

@Composable
private fun BuiltinPlaylistTile(
  spec: BuiltinPlaylistTileSpec,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  isDragged: Boolean = false,
  isAnyDragged: Boolean = false,
  dragOffset: Offset = Offset.Zero,
  zOrder: Float = if (isDragged) 1f else 0f,
  enabled: Boolean = true,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val scope = rememberCoroutineScope()
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  var motionTrigger by remember { mutableIntStateOf(0) }
  var isClickPending by remember { mutableStateOf(false) }
  val clickScale = remember { Animatable(1f) }
  val iconBoxScale = remember { Animatable(1f) }
  val iconMotionMod = rememberIconMotionModifier(spec.iconMotion, motionTrigger)

  val tileScale by animateFloatAsState(
    targetValue = when {
      isDragged -> 1.03f
      isAnyDragged -> 0.985f
      pressed && enabled -> 0.96f
      else -> 1f
    },
    animationSpec = if (pressed && !isDragged) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "bTileScale",
  )
  val tileAlpha by animateFloatAsState(
    targetValue = if (isAnyDragged && !isDragged) 0.84f else 1f,
    label = "bTileAlpha",
  )
  val dragElev by animateDpAsState(if (isDragged) 10.dp else 0.dp, label = "bTileElev")
  // Switch to opaque surfaceContainerHighest immediately on drag so shadow never bleeds through.
  val cardColor by animateColorAsState(
    targetValue = when {
      isDragged -> scheme.surfaceContainerHighest
      spec.isHighlighted && spec.isPlaying -> scheme.primaryContainer
      spec.isHighlighted -> scheme.primaryContainer.copy(alpha = 0.82f)
      pressed && enabled -> scheme.surfaceContainerHigh
      else -> scheme.surfaceContainerHigh.copy(alpha = 0.78f)
    },
    label = "bTileCardColor",
  )
  val iconBg by animateColorAsState(
    targetValue = when {
      spec.isHighlighted && spec.isPlaying -> scheme.primary
      spec.isHighlighted -> scheme.primary.copy(alpha = 0.86f)
      else -> spec.iconBg
    },
    label = "bTileIconBg",
  )
  val iconTint by animateColorAsState(
    targetValue = if (spec.isHighlighted) scheme.onPrimary else spec.iconTint,
    label = "bTileIconTint",
  )
  val titleColor by animateColorAsState(
    targetValue = if (spec.isHighlighted) scheme.onPrimaryContainer else scheme.onSurface,
    label = "bTileTitleColor",
  )
  val tileShape = RoundedCornerShape(XmusicRadius.md)

  Surface(
    shape = tileShape,
    color = cardColor,
    modifier = modifier
      .zIndex(zOrder)
      .graphicsLayer {
        val totalScale = tileScale * clickScale.value
        translationX = dragOffset.x
        translationY = dragOffset.y
        scaleX = totalScale
        scaleY = totalScale
        alpha = tileAlpha
        shape = tileShape
        clip = false
        shadowElevation = dragElev.toPx()
        ambientShadowColor = scheme.primary.copy(alpha = 0.25f)
        spotShadowColor = scheme.scrim.copy(alpha = 0.34f)
      }
      .testTag(spec.testTag)
      .clip(tileShape)
      .clickable(
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
        onClick = {
          if (reducedMotion) {
            haptics.perform(HapticType.LIGHT)
            onClick()
            return@clickable
          }
          if (isClickPending) return@clickable
          isClickPending = true
          motionTrigger++
          haptics.perform(HapticType.LIGHT)
          scope.launch {
            try {
              launch {
                clickScale.snapTo(1f)
                clickScale.animateTo(0.91f, tween(durationMillis = 65, easing = FastOutSlowInEasing))
                clickScale.animateTo(1f, spring(dampingRatio = 0.36f, stiffness = 440f))
              }
              launch {
                iconBoxScale.snapTo(1f)
                iconBoxScale.animateTo(1.14f, tween(durationMillis = 75, easing = FastOutSlowInEasing))
                iconBoxScale.animateTo(1f, spring(dampingRatio = 0.38f, stiffness = 420f))
              }
              delay(175L)
              onClick()
            } finally {
              isClickPending = false
            }
          }
        },
      ),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 68.dp)
        .padding(horizontal = 12.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Box(
        modifier = Modifier
          .size(38.dp)
          .graphicsLayer {
            scaleX = iconBoxScale.value
            scaleY = iconBoxScale.value
          }
          .clip(RoundedCornerShape(12.dp))
          .background(iconBg),
        contentAlignment = Alignment.Center,
      ) {
        if (spec.isLoading) {
          CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
            color = iconTint,
          )
        } else {
          Icon(
            imageVector = spec.icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier
              .size(20.dp)
              .then(iconMotionMod),
          )
        }
      }
      if (spec.count == null) {
        Text(
          text = spec.title,
          color = titleColor,
          fontSize = 14.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
      } else {
        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            Text(
              text = spec.title,
              color = titleColor,
              fontSize = 14.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            if (spec.activeTaskBadge > 0) {
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(XmusicRadius.full))
                  .background(scheme.primary)
                  .padding(horizontal = 5.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "${spec.activeTaskBadge}",
                  color = scheme.onPrimary,
                  fontSize = 10.sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1,
                )
              }
            }
          }
          Text(
            text = stringResource(R.string.library_track_count, spec.count),
            color = scheme.onSurfaceVariant,
            fontSize = 12.sp,
            fontWeight = XmusicSecondaryWeight,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@Composable
private fun LandscapeBuiltinRow(
  spec: BuiltinPlaylistTileSpec,
  selected: Boolean,
  isDragged: Boolean,
  isAnyDragged: Boolean,
  dragDeltaY: Float,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val scope = rememberCoroutineScope()
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  var motionTrigger by remember { mutableIntStateOf(0) }
  var isClickPending by remember { mutableStateOf(false) }
  val clickScale = remember { Animatable(1f) }
  val iconMotionMod = rememberIconMotionModifier(spec.iconMotion, motionTrigger)
  val dragScale by animateFloatAsState(
    targetValue = when {
      isDragged -> 1.02f
      isAnyDragged -> 0.988f
      pressed && enabled -> 0.98f
      else -> 1f
    },
    animationSpec = if (pressed && !isDragged) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "bDragScaleLand",
  )
  val rowAlpha by animateFloatAsState(
    targetValue = if (isAnyDragged && !isDragged) 0.84f else 1f,
    label = "bDragAlphaLand",
  )
  val dragElevation by animateDpAsState(if (isDragged) 10.dp else 0.dp, label = "bDragElevLand")
  val rowStateColor = when {
    isDragged -> scheme.surfaceContainerHighest
    spec.isHighlighted && spec.isPlaying -> scheme.primaryContainer
    spec.isHighlighted -> scheme.primaryContainer.copy(alpha = 0.72f)
    selected -> scheme.secondaryContainer
    else -> Color.Transparent
  }
  val rowPressAlpha by animateFloatAsState(
    targetValue = if (pressed && enabled && !isDragged && !spec.isHighlighted && !selected) 0.05f else 0f,
    animationSpec = tween(durationMillis = 90),
    label = "bLandRowPress",
  )
  val iconBg by animateColorAsState(
    targetValue = if (spec.isHighlighted) scheme.primary else spec.iconBg,
    label = "bLandIconBg",
  )
  val iconTint by animateColorAsState(
    targetValue = if (spec.isHighlighted) scheme.onPrimary else spec.iconTint,
    label = "bLandIconTint",
  )
  val itemShape = RoundedCornerShape(XmusicRadius.sm)

  Row(
    modifier = modifier
      .zIndex(if (isDragged) 1f else 0f)
      .graphicsLayer {
        val totalScale = dragScale * clickScale.value
        translationY = dragDeltaY
        scaleX = totalScale
        scaleY = totalScale
        alpha = rowAlpha
        shape = itemShape
        clip = false
        shadowElevation = dragElevation.toPx()
        ambientShadowColor = scheme.primary.copy(alpha = 0.25f)
        spotShadowColor = scheme.scrim.copy(alpha = 0.32f)
      }
      .testTag(spec.testTag)
      .clip(itemShape)
      .background(rowStateColor)
      .then(if (rowPressAlpha > 0.001f) Modifier.background(scheme.onSurface.copy(alpha = rowPressAlpha)) else Modifier)
      .clickable(
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
      ) {
        if (reducedMotion) {
          haptics.perform(HapticType.LIGHT)
          onClick()
          return@clickable
        }
        if (isClickPending) return@clickable
        isClickPending = true
        motionTrigger++
        haptics.perform(HapticType.LIGHT)
        scope.launch {
          try {
            launch {
              clickScale.snapTo(1f)
              clickScale.animateTo(0.93f, tween(durationMillis = 60, easing = FastOutSlowInEasing))
              clickScale.animateTo(1f, spring(dampingRatio = 0.38f, stiffness = 440f))
            }
            delay(175L)
            onClick()
          } finally {
            isClickPending = false
          }
        }
      }
      .padding(horizontal = 10.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Box(
      modifier = Modifier
        .size(30.dp)
        .clip(RoundedCornerShape(8.dp))
        .background(iconBg),
      contentAlignment = Alignment.Center,
    ) {
      if (spec.isLoading) {
        CircularProgressIndicator(
          modifier = Modifier.size(15.dp),
          strokeWidth = 2.dp,
          color = iconTint,
        )
      } else {
        Icon(
          imageVector = spec.icon,
          contentDescription = null,
          tint = iconTint,
          modifier = Modifier
            .size(16.dp)
            .then(iconMotionMod),
        )
      }
    }
    Text(
      text = spec.title,
      color = when {
        spec.isHighlighted -> scheme.onPrimaryContainer
        selected -> scheme.onSecondaryContainer
        else -> scheme.onSurface
      },
      fontSize = 13.5.sp,
      fontWeight = if (selected || spec.isHighlighted) FontWeight.SemiBold else FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (spec.activeTaskBadge > 0) {
      Box(
        modifier = Modifier
          .size(7.dp)
          .clip(CircleShape)
          .background(scheme.primary),
      )
    }
    if (spec.count != null) {
      Text(
        text = "${spec.count}",
        color = if (selected) scheme.onSecondaryContainer.copy(alpha = 0.8f) else scheme.onSurfaceVariant,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
      )
    }
  }
}

@Composable
private fun PlaylistCoverThumb(
  coverUrl: String?,
  size: androidx.compose.ui.unit.Dp,
) {
  val scheme = MaterialTheme.colorScheme
  var coverLoaded by remember(coverUrl) { mutableStateOf(false) }
  Box(
    modifier = Modifier
      .size(size)
      .clip(RoundedCornerShape(10.dp))
      .background(scheme.primaryContainer.copy(alpha = 0.65f)),
    contentAlignment = Alignment.Center,
  ) {
    if (!coverLoaded) {
      Icon(
        imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
        contentDescription = null,
        tint = scheme.onPrimaryContainer.copy(alpha = 0.72f),
        modifier = Modifier.size(size * 0.48f),
      )
    }
    if (!coverUrl.isNullOrBlank()) {
      AsyncImage(
        model = coverUrl,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onSuccess = { coverLoaded = true },
        onError = { coverLoaded = false },
        modifier = Modifier.matchParentSize(),
      )
    }
  }
}

@Composable
private fun ImportFeedbackBar(
  message: String,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = XmusicSpacing.md, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = message,
      color = scheme.primary,
      fontSize = 13.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
      Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
    }
  }
}

@Composable
private fun BatchActionButton(
  icon: ImageVector,
  label: String,
  testTag: String,
  onClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  Column(
    modifier = Modifier
      .testTag(testTag)
      .clip(RoundedCornerShape(XmusicRadius.sm))
      .clickable(onClick = onClick)
      .padding(horizontal = 8.dp, vertical = 4.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = label,
      tint = scheme.primary,
      modifier = Modifier.size(19.dp),
    )
    Text(
      text = label,
      color = scheme.onSurface,
      fontSize = 11.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun ManageRow(
  icon: ImageVector,
  label: String,
  testTag: String,
  isError: Boolean = false,
  badgeText: String? = null,
  onClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  val rowTint by animateColorAsState(
    targetValue = scheme.onSurface.copy(alpha = if (pressed) 0.06f else 0f),
    animationSpec = tween(durationMillis = 120),
    label = "manageRowTint",
  )
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .testTag(testTag)
      .background(rowTint)
      .clickable(
        interactionSource = interactionSource,
        indication = null,
        onClick = onClick,
      )
      .padding(horizontal = XmusicSpacing.md, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = if (isError) scheme.error else scheme.onSurfaceVariant,
      modifier = Modifier.size(20.dp),
    )
    Spacer(Modifier.width(12.dp))
    Text(
      text = label,
      color = if (isError) scheme.error else scheme.onSurface,
      fontSize = 15.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (!badgeText.isNullOrBlank()) {
      Spacer(Modifier.width(8.dp))
      Text(
        text = badgeText,
        color = scheme.onPrimaryContainer,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
          .clip(RoundedCornerShape(XmusicRadius.full))
          .background(scheme.primaryContainer)
          .padding(horizontal = 8.dp, vertical = 2.dp),
      )
    }
  }
}

@Composable
private fun DownloadTasksSection(
  tasks: List<DownloadTaskItem>,
  onRetry: (String) -> Unit,
  onCancel: (String) -> Unit,
  onDismiss: (String) -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = XmusicSpacing.md, vertical = 4.dp)
      .clip(RoundedCornerShape(XmusicRadius.md))
      .background(XmusicGlass.cardContainer())
      .padding(XmusicSpacing.sm)
      .testTag("download_tasks_section"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text(
      text = "${stringResource(R.string.library_download_tasks)} (${tasks.size})",
      color = scheme.onSurface,
      fontSize = 12.5.sp,
      fontWeight = FontWeight.SemiBold,
    )
    tasks.take(20).forEach { task ->
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .testTag("download_task_${task.taskId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "${task.track.name} · ${task.track.singer}",
            color = scheme.onSurface,
            fontSize = 12.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.QUEUED) {
            Spacer(Modifier.height(4.dp))
            XmusicWavyLinearProgress(
              progress = { task.progress.coerceIn(0f, 1f) },
              modifier = Modifier.fillMaxWidth(),
            )
          } else {
            val statusStr = when (task.status) {
              DownloadStatus.COMPLETED -> stringResource(R.string.library_downloaded_badge)
              DownloadStatus.FAILED -> task.errorMessage ?: stringResource(R.string.library_download_failed)
              DownloadStatus.CANCELLED -> stringResource(R.string.common_cancel)
              else -> ""
            }
            Text(
              text = statusStr,
              color = if (task.status == DownloadStatus.FAILED) scheme.error else scheme.onSurfaceVariant,
              fontSize = 11.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        when (task.status) {
          DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING -> {
            IconButton(
              onClick = { onCancel(task.taskId) },
              modifier = Modifier.size(30.dp),
            ) {
              Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
            }
          }
          DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
              IconButton(
                onClick = { onRetry(task.taskId) },
                modifier = Modifier.size(30.dp),
              ) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
              }
              IconButton(
                onClick = { onDismiss(task.taskId) },
                modifier = Modifier.size(30.dp),
              ) {
                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
              }
            }
          }
          else -> Unit
        }
      }
    }
  }
}
