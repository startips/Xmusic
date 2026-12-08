package cn.toside.music.mobile.ui.screen.home

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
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
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import cn.toside.music.mobile.R
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.backup.BackupRepository
import cn.toside.music.mobile.data.download.DownloadStatus
import cn.toside.music.mobile.data.download.DownloadTaskItem
import cn.toside.music.mobile.data.local.LocalScanState
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.storage.PlaylistRepository
import cn.toside.music.mobile.data.storage.PlaylistSortField
import cn.toside.music.mobile.data.storage.PlaylistSortOrder
import cn.toside.music.mobile.data.storage.SettingsRepository
import cn.toside.music.mobile.data.storage.UserPlaylistInfo
import cn.toside.music.mobile.data.storage.fetchOnlinePlaylistTracks
import cn.toside.music.mobile.ui.components.list.SourceSelectorRow
import cn.toside.music.mobile.ui.components.list.TrackListItem
import cn.toside.music.mobile.ui.components.list.sourceDisplayNameRes
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonGroup
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.components.m3e.ExpressiveGroupOption
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardGroup
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardItem
import cn.toside.music.mobile.ui.components.m3e.XmusicBottomSheet
import cn.toside.music.mobile.ui.components.m3e.XmusicFilledTextField
import cn.toside.music.mobile.ui.components.m3e.xmusicMarquee
import cn.toside.music.mobile.ui.theme.HomeHeaderMetrics
import cn.toside.music.mobile.ui.theme.LocalXmusicHaptics
import cn.toside.music.mobile.ui.theme.XmusicIcons
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSecondaryWeight
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import cn.toside.music.mobile.utils.HapticType
import cn.toside.music.mobile.utils.PowerSaveMonitor
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal fun filterVisibleDownloadTasks(tasks: List<DownloadTaskItem>): List<DownloadTaskItem> {
  return tasks.filter {
    it.status == DownloadStatus.QUEUED ||
      it.status == DownloadStatus.DOWNLOADING ||
      it.status == DownloadStatus.FAILED
  }
}

private fun UserPlaylistInfo.isOnlineSynced(): Boolean =
  !source.isNullOrBlank() && !sourceListId.isNullOrBlank()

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
  val count: Int,
  val activeTaskBadge: Int = 0,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun MyLibraryScreen(
  selectedListId: String,
  tracks: List<MusicTrack>,
  userPlaylists: List<UserPlaylistInfo>,
  playlistCounts: Map<String, Int>,
  playlistCovers: Map<String, String?> = emptyMap(),
  isHorizontal: Boolean = false,
  builtinTileOrder: List<String> = SettingsRepository.DEFAULT_BUILTIN_TILE_ORDER,
  currentTrackId: String?,
  favoriteIds: Set<String>,
  downloadedIds: Set<String>,
  downloadTasks: List<DownloadTaskItem>,
  localScanState: LocalScanState,
  onSelectPlaylist: (String) -> Unit,
  onCreatePlaylist: (String) -> Unit,
  onRenamePlaylist: (String, String) -> Unit,
  onDeletePlaylist: (String) -> Unit,
  onReorderPlaylists: (List<String>) -> Unit,
  onReorderBuiltinTiles: (List<String>) -> Unit = {},
  onReorderTracks: (String, List<String>) -> Unit = { _, _ -> },
  onSortPlaylist: (String, PlaylistSortField, PlaylistSortOrder) -> Unit,
  onRemoveTracks: (String, List<String>) -> Unit,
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
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val resources = LocalResources.current
  val haptics = LocalXmusicHaptics.current
  val density = LocalDensity.current
  val scope = rememberCoroutineScope()

  var isInDetail by rememberSaveable { mutableStateOf(false) }
  var showFilterBar by remember { mutableStateOf(false) }
  var filterQuery by remember(selectedListId) { mutableStateOf("") }
  var selectionMode by remember(selectedListId) { mutableStateOf(false) }
  var selectedIds by remember(selectedListId) { mutableStateOf<Set<String>>(emptySet()) }

  var showCreateDialog by remember { mutableStateOf(false) }
  var renameTarget by remember { mutableStateOf<UserPlaylistInfo?>(null) }
  var playlistNameInput by remember { mutableStateOf("") }
  var manageTarget by remember { mutableStateOf<UserPlaylistInfo?>(null) }
  var deleteConfirmTarget by remember { mutableStateOf<UserPlaylistInfo?>(null) }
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

  var draggingBuiltinId by remember { mutableStateOf<String?>(null) }
  var builtinDragOffset by remember { mutableStateOf(Offset.Zero) }
  var builtinGridSize by remember { mutableStateOf(IntSize.Zero) }
  var workingBuiltinOrder by remember { mutableStateOf(SettingsRepository.normalizeBuiltinTileOrder(builtinTileOrder)) }
  LaunchedEffect(builtinTileOrder, draggingBuiltinId, dragState.draggingId) {
    if (draggingBuiltinId == null && dragState.draggingId == null) {
      workingBuiltinOrder = SettingsRepository.normalizeBuiltinTileOrder(builtinTileOrder)
    }
  }
  val builtinGapPx = with(density) { 10.dp.toPx() }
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
        val userIds = if (list.size >= 2) list.mapTo(HashSet()) { it.id } else emptySet()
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
    Toast.makeText(
      context,
      resources.getString(R.string.library_playlist_refresh_success, pl.name, freshTracks.size),
      Toast.LENGTH_SHORT,
    ).show()
  }

  fun refreshOnlinePlaylist(pl: UserPlaylistInfo) {
    val src = pl.source
    val srcListId = pl.sourceListId
    if (src.isNullOrBlank() || srcListId.isNullOrBlank() || refreshingPlaylistId != null) return
    refreshingPlaylistId = pl.id
    scope.launch {
      try {
        val sdk = AppGraph.musicSdkRegistry.get(src)
          ?: throw IllegalStateException("Unsupported source: $src")
        val freshTracks = fetchOnlinePlaylistTracks(
          fetchPage = { page -> sdk.getSongListDetail(srcListId, page) },
        )
        if (freshTracks.isEmpty()) {
          Toast.makeText(
            context,
            resources.getString(R.string.list_update_error).replace("{name}", pl.name),
            Toast.LENGTH_SHORT,
          ).show()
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
      } catch (_: Exception) {
        Toast.makeText(
          context,
          resources.getString(R.string.list_update_error).replace("{name}", pl.name),
          Toast.LENGTH_SHORT,
        ).show()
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

  val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    Manifest.permission.READ_MEDIA_AUDIO
  } else {
    Manifest.permission.READ_EXTERNAL_STORAGE
  }
  val permLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.RequestPermission(),
  ) { granted ->
    if (granted) {
      onScanLocal()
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

  val builtinSpecsById = mapOf(
    PlaylistRepository.LIST_ID_LOVE to BuiltinPlaylistTileSpec(
      id = PlaylistRepository.LIST_ID_LOVE,
      title = stringResource(R.string.list_name_love),
      icon = Icons.Rounded.Favorite,
      iconBg = scheme.primaryContainer.copy(alpha = 0.85f),
      iconTint = scheme.onPrimaryContainer,
      count = playlistCounts[PlaylistRepository.LIST_ID_LOVE] ?: 0,
    ),
    PlaylistRepository.LIST_ID_DEFAULT to BuiltinPlaylistTileSpec(
      id = PlaylistRepository.LIST_ID_DEFAULT,
      title = stringResource(R.string.list_name_default),
      icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
      iconBg = scheme.secondaryContainer.copy(alpha = 0.85f),
      iconTint = scheme.onSecondaryContainer,
      count = playlistCounts[PlaylistRepository.LIST_ID_DEFAULT] ?: 0,
    ),
    PlaylistRepository.LIST_ID_LOCAL to BuiltinPlaylistTileSpec(
      id = PlaylistRepository.LIST_ID_LOCAL,
      title = stringResource(R.string.list_name_local),
      icon = Icons.Rounded.FolderOpen,
      iconBg = scheme.tertiaryContainer.copy(alpha = 0.85f),
      iconTint = scheme.onTertiaryContainer,
      count = playlistCounts[PlaylistRepository.LIST_ID_LOCAL] ?: 0,
    ),
    PlaylistRepository.LIST_ID_DOWNLOAD to BuiltinPlaylistTileSpec(
      id = PlaylistRepository.LIST_ID_DOWNLOAD,
      title = stringResource(R.string.list_name_download),
      icon = Icons.Rounded.Download,
      iconBg = scheme.surfaceContainerHighest,
      iconTint = scheme.primary,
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
      isRefreshingPlaylist = activeUserPlaylist != null && refreshingPlaylistId == activeUserPlaylist.id,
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
        onRemoveTracks(selectedListId, ids)
        selectionMode = false
        selectedIds = emptySet()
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
            onClick = openCreateAction,
          )
          LibraryCompactIconPill(
            icon = Icons.Rounded.Download,
            contentDescription = stringResource(R.string.list_import),
            containerColor = scheme.surfaceContainerHigh,
            contentColor = scheme.onSurfaceVariant,
            testTag = "library_import_btn",
            onClick = { showImportSheet = true },
          )
          LibraryCompactIconPill(
            icon = XmusicIcons.Footprint,
            contentDescription = stringResource(R.string.stats_entry_btn),
            containerColor = scheme.surfaceContainerHigh,
            contentColor = scheme.onSurfaceVariant,
            testTag = "library_stats_btn",
            onClick = onOpenStats,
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
            bottom = XmusicSpacing.md,
          ),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          itemsIndexed(builtinSpecs, key = { _, spec -> spec.id }) { _, spec ->
            val selected = selectedListId == spec.id
            val isDragged = dragState.draggingId == spec.id
            val dragScale by animateFloatAsState(if (isDragged) 1.025f else 1f, label = "bDragScaleLand")
            val dragElevation by animateDpAsState(if (isDragged) 8.dp else 0.dp, label = "bDragElevLand")
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .then(if (!isDragged) Modifier.animateItem() else Modifier)
                .zIndex(if (isDragged) 1f else 0f)
                .graphicsLayer {
                  translationY = if (isDragged) dragState.dragDeltaY else 0f
                  scaleX = dragScale
                  scaleY = dragScale
                  shadowElevation = dragElevation.toPx()
                }
                .testTag("library_tab_${spec.id}")
                .clip(RoundedCornerShape(XmusicRadius.sm))
                .background(
                  when {
                    isDragged -> scheme.surfaceContainerHighest
                    selected -> scheme.secondaryContainer
                    else -> Color.Transparent
                  },
                )
                .clickable(enabled = !dragState.isDragging) { openPlaylistAction(spec.id) }
                .padding(horizontal = 10.dp, vertical = 9.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Box(
                modifier = Modifier
                  .size(30.dp)
                  .clip(RoundedCornerShape(8.dp))
                  .background(spec.iconBg),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = spec.icon,
                  contentDescription = null,
                  tint = spec.iconTint,
                  modifier = Modifier.size(16.dp),
                )
              }
              Text(
                text = spec.title,
                color = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
                fontSize = 13.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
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
              Text(
                text = "${spec.count}",
                color = if (selected) scheme.onSecondaryContainer.copy(alpha = 0.8f) else scheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
              )
            }
          }

          item(key = "landscape_user_header") {
            Text(
              text = "${stringResource(R.string.library_my_playlists)} (${userPlaylists.size})",
              color = scheme.onSurfaceVariant,
              fontSize = 12.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier
                .padding(top = 10.dp, bottom = 4.dp, start = 4.dp)
                .testTag("library_playlists_section_header"),
            )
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
          } else {
            itemsIndexed(workingPlaylists, key = { _, pl -> pl.id }) { _, pl ->
              val selected = selectedListId == pl.id
              val count = playlistCounts[pl.id] ?: 0
              val isDragged = dragState.draggingId == pl.id
              val isRefreshing = refreshingPlaylistId == pl.id
              val dragScale by animateFloatAsState(if (isDragged) 1.025f else 1f, label = "plDragScaleLand")
              val dragElevation by animateDpAsState(if (isDragged) 8.dp else 0.dp, label = "plDragElevLand")
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .then(if (!isDragged) Modifier.animateItem() else Modifier)
                  .zIndex(if (isDragged) 1f else 0f)
                  .graphicsLayer {
                    translationY = if (isDragged) dragState.dragDeltaY else 0f
                    scaleX = dragScale
                    scaleY = dragScale
                    shadowElevation = dragElevation.toPx()
                  }
                  .testTag("library_tab_${pl.id}")
                  .clip(RoundedCornerShape(XmusicRadius.sm))
                  .background(
                    when {
                      isDragged -> scheme.surfaceContainerHighest
                      selected -> scheme.secondaryContainer
                      else -> Color.Transparent
                    },
                  )
                  .clickable(enabled = !dragState.isDragging) { openPlaylistAction(pl.id) }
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
                      color = scheme.primary,
                      strokeWidth = 2.dp,
                      modifier = Modifier.size(16.dp),
                    )
                  } else {
                    Icon(
                      imageVector = Icons.Rounded.MoreHoriz,
                      contentDescription = stringResource(R.string.library_playlist_manage),
                      tint = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                      modifier = Modifier.size(17.dp),
                    )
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
    val reducedMotion = PowerSaveMonitor.isPowerSaveMode(context)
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
          // Row 1 (40.dp): Library-level Quick Actions (aligned with HomeHeaderMetrics)
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .height(HomeHeaderMetrics.PrimaryRowHeight)
              .padding(horizontal = HomeHeaderMetrics.HorizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            LibraryActionPill(
              icon = Icons.Rounded.Add,
              label = stringResource(R.string.library_action_new),
              containerColor = scheme.primaryContainer,
              contentColor = scheme.onPrimaryContainer,
              testTag = "library_create_playlist_btn",
              onClick = openCreateAction,
            )
            LibraryActionPill(
              icon = Icons.Rounded.Download,
              label = stringResource(R.string.library_action_import),
              containerColor = scheme.surfaceContainerHigh,
              contentColor = scheme.onSurface,
              testTag = "library_import_btn",
              onClick = { showImportSheet = true },
            )
            LibraryActionPill(
              icon = XmusicIcons.Footprint,
              label = stringResource(R.string.library_action_stats),
              containerColor = scheme.surfaceContainerHigh,
              contentColor = scheme.onSurface,
              testTag = "library_stats_btn",
              onClick = onOpenStats,
            )
          }

          Spacer(Modifier.height(HomeHeaderMetrics.RowGap))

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
              bottom = XmusicSpacing.md,
            ),
          ) {
            // Section 1: 2x2 Built-in Bento Grid (long-press drag-to-reorder)
            item(key = "builtin_grid") {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .onSizeChanged { builtinGridSize = it }
                  .pointerInput(Unit) {
                    detectDragGesturesAfterLongPress(
                      onDragStart = { offset ->
                        val w = builtinGridSize.width.toFloat()
                        val h = builtinGridSize.height.toFloat()
                        if (w <= 0f || h <= 0f) return@detectDragGesturesAfterLongPress
                        val col = if (offset.x < w / 2f) 0 else 1
                        val row = if (offset.y < h / 2f) 0 else 1
                        val idx = (row * 2 + col).coerceIn(0, latestWorkingBuiltinOrder.lastIndex)
                        draggingBuiltinId = latestWorkingBuiltinOrder[idx]
                        builtinDragOffset = Offset.Zero
                        haptics.perform(HapticType.CONFIRM)
                      },
                      onDrag = { change, dragAmount ->
                        val activeId = draggingBuiltinId ?: return@detectDragGesturesAfterLongPress
                        change.consume()
                        builtinDragOffset += dragAmount
                        val w = builtinGridSize.width.toFloat()
                        val h = builtinGridSize.height.toFloat()
                        if (w <= 0f || h <= 0f) return@detectDragGesturesAfterLongPress
                        val cellW = (w - builtinGapPx) / 2f
                        val cellH = (h - builtinGapPx) / 2f
                        val order = latestWorkingBuiltinOrder
                        val fromIdx = order.indexOf(activeId)
                        if (fromIdx !in 0..3) return@detectDragGesturesAfterLongPress
                        val fromCol = fromIdx % 2
                        val fromRow = fromIdx / 2
                        val centerX = fromCol * (cellW + builtinGapPx) + cellW / 2f + builtinDragOffset.x
                        val centerY = fromRow * (cellH + builtinGapPx) + cellH / 2f + builtinDragOffset.y
                        val targetCol = if (centerX < w / 2f) 0 else 1
                        val targetRow = if (centerY < h / 2f) 0 else 1
                        val toIdx = targetRow * 2 + targetCol
                        if (toIdx != fromIdx && toIdx in order.indices) {
                          val mutable = order.toMutableList()
                          val tmp = mutable[fromIdx]
                          mutable[fromIdx] = mutable[toIdx]
                          mutable[toIdx] = tmp
                          workingBuiltinOrder = mutable
                          builtinDragOffset -= Offset(
                            (targetCol - fromCol) * (cellW + builtinGapPx),
                            (targetRow - fromRow) * (cellH + builtinGapPx),
                          )
                          haptics.perform(HapticType.TICK)
                        }
                      },
                      onDragEnd = {
                        val finalOrder = latestWorkingBuiltinOrder
                        val origOrder = latestBuiltinOrder
                        draggingBuiltinId = null
                        builtinDragOffset = Offset.Zero
                        if (finalOrder != origOrder) {
                          latestOnReorderBuiltinTiles(finalOrder)
                        }
                      },
                      onDragCancel = {
                        val finalOrder = latestWorkingBuiltinOrder
                        val origOrder = latestBuiltinOrder
                        draggingBuiltinId = null
                        builtinDragOffset = Offset.Zero
                        if (finalOrder != origOrder) {
                          latestOnReorderBuiltinTiles(finalOrder)
                        }
                      },
                    )
                  }
                  .testTag("library_builtin_grid"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  for (slot in 0..1) {
                    val spec = builtinSpecs[slot]
                    val isDragged = draggingBuiltinId == spec.id
                    BuiltinPlaylistTile(
                      spec = spec,
                      isDragged = isDragged,
                      dragOffset = if (isDragged) builtinDragOffset else Offset.Zero,
                      enabled = draggingBuiltinId == null && !dragState.isDragging,
                      onClick = { openPlaylistAction(spec.id) },
                      modifier = Modifier.weight(1f),
                    )
                  }
                }
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  for (slot in 2..3) {
                    val spec = builtinSpecs[slot]
                    val isDragged = draggingBuiltinId == spec.id
                    BuiltinPlaylistTile(
                      spec = spec,
                      isDragged = isDragged,
                      dragOffset = if (isDragged) builtinDragOffset else Offset.Zero,
                      enabled = draggingBuiltinId == null && !dragState.isDragging,
                      onClick = { openPlaylistAction(spec.id) },
                      modifier = Modifier.weight(1f),
                    )
                  }
                }
              }
            }

            // Section 2: Vertical User Playlists Header
            item(key = "user_playlists_header") {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(top = 18.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = "${stringResource(R.string.library_my_playlists)} (${workingPlaylists.size})",
                  color = scheme.onSurface,
                  fontSize = 15.5.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.testTag("library_playlists_section_header"),
                )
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
            } else {
              itemsIndexed(
                items = workingPlaylists,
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
                val isRefreshing = refreshingPlaylistId == pl.id
                val dragScale by animateFloatAsState(if (isDragged) 1.025f else 1f, label = "plDragScale")
                val dragElevation by animateDpAsState(if (isDragged) 8.dp else 0.dp, label = "plDragElev")
                Column(
                  modifier = Modifier
                    .fillMaxWidth()
                    .then(if (!isDragged) Modifier.animateItem() else Modifier)
                    .zIndex(if (isDragged) 1f else 0f)
                    .graphicsLayer {
                      translationY = if (isDragged) dragState.dragDeltaY else 0f
                      scaleX = dragScale
                      scaleY = dragScale
                      shadowElevation = dragElevation.toPx()
                    },
                ) {
                  SegmentedCardItem(
                    index = if (isDragged) 0 else idx,
                    count = if (isDragged) 1 else workingPlaylists.size,
                    backgroundColor = if (isDragged) scheme.surfaceContainerHighest else scheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                  ) {
                    Row(
                      modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_tab_${pl.id}")
                        .clickable(enabled = !dragState.isDragging) { openPlaylistAction(pl.id) }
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
                            color = scheme.primary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                          )
                        } else {
                          Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = stringResource(R.string.library_playlist_manage),
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                          )
                        }
                      }
                    }
                  }
                  if (idx < workingPlaylists.lastIndex) {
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
    AlertDialog(
      onDismissRequest = { showCreateDialog = false },
      title = {
        Text(
          stringResource(if (editing != null) R.string.list_rename_title else R.string.list_create),
        )
      },
      text = {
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
      },
      confirmButton = {
        TextButton(
          onClick = {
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
          modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .testTag("playlist_name_confirm"),
        ) {
          Text(stringResource(R.string.common_confirm))
        }
      },
      dismissButton = {
        TextButton(onClick = { showCreateDialog = false }) {
          Text(stringResource(R.string.common_cancel))
        }
      },
    )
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
        val canRefreshOnline = targetForManage.isOnlineSynced()
        val manageCount = if (canRefreshOnline) 4 else 3
        SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
          var itemIdx = 0
          if (canRefreshOnline) {
            SegmentedCardItem(index = itemIdx++, count = manageCount, modifier = Modifier.fillMaxWidth()) {
              ManageRow(
                icon = Icons.Rounded.Refresh,
                label = stringResource(R.string.library_playlist_refresh),
                testTag = "playlist_manage_refresh",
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
    AlertDialog(
      onDismissRequest = { pendingRefreshConfirm = null },
      title = { Text(stringResource(R.string.library_playlist_refresh)) },
      text = {
        Text(
          text = stringResource(R.string.list_sync_confirm_tip).replace("{name}", targetPl.name),
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            applyRefreshedOnlinePlaylist(targetPl, freshTracks)
            pendingRefreshConfirm = null
          },
          modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .testTag("playlist_refresh_confirm"),
        ) {
          Text(stringResource(R.string.common_confirm))
        }
      },
      dismissButton = {
        TextButton(onClick = { pendingRefreshConfirm = null }) {
          Text(stringResource(R.string.common_cancel))
        }
      },
    )
  }

  val pendingDelete = deleteConfirmTarget
  if (pendingDelete != null) {
    AlertDialog(
      onDismissRequest = { deleteConfirmTarget = null },
      title = { Text(stringResource(R.string.common_delete)) },
      text = {
        Text(
          text = stringResource(R.string.library_playlist_delete_confirm, pendingDelete.name),
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            if (selectedListId == pendingDelete.id) {
              isInDetail = false
            }
            onDeletePlaylist(pendingDelete.id)
            deleteConfirmTarget = null
            manageTarget = null
          },
          modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .testTag("playlist_delete_confirm"),
        ) {
          Text(stringResource(R.string.common_confirm), color = scheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = { deleteConfirmTarget = null }) {
          Text(stringResource(R.string.common_cancel))
        }
      },
    )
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
    AlertDialog(
      onDismissRequest = { if (!urlImporting) showUrlImportDialog = false },
      modifier = Modifier
        .semantics { testTagsAsResourceId = true }
        .testTag("library_import_url_dialog"),
      title = { Text(stringResource(R.string.list_import)) },
      text = {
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
      },
      confirmButton = {
        TextButton(
          enabled = !urlImporting && urlImportInput.isNotBlank(),
          onClick = {
            val clean = urlImportInput.trim()
            val src = BackupRepository.detectSourceFromPlaylistInput(clean, urlImportSource)
            urlImporting = true
            scope.launch {
              runCatching {
                val sdk = AppGraph.musicSdkRegistry.get(src) ?: AppGraph.wySdk
                val detail = sdk.getSongListDetail(clean, page = 1)
                val title = detail.info.name.ifBlank { clean }
                val created = AppGraph.playlistRepository.createUserPlaylist(
                  name = title,
                  source = src,
                  sourceListId = clean,
                  initialTracks = detail.list,
                )
                created to detail.list.size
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
          modifier = Modifier.testTag("library_import_url_confirm"),
        ) {
          Text(if (urlImporting) "..." else stringResource(R.string.common_confirm))
        }
      },
      dismissButton = {
        TextButton(
          enabled = !urlImporting,
          onClick = { showUrlImportDialog = false },
        ) {
          Text(stringResource(R.string.common_cancel))
        }
      },
    )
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
  val density = LocalDensity.current
  val selectedTracks = remember(displayTracks, selectedIds) {
    displayTracks.filter { it.id in selectedIds }
  }

  val trackListState = rememberLazyListState()
  val trackDragState = remember { PlaylistDragReorderState() }
  var workingTracks by remember(selectedListId) { mutableStateOf(displayTracks) }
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
    val list = workingTracks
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
        Surface(
          shape = RoundedCornerShape(XmusicRadius.full),
          color = scheme.surfaceContainerHigh.copy(alpha = 0.85f),
        ) {
          IconButton(
            onClick = onBack,
            modifier = Modifier
              .size(34.dp)
              .testTag("library_back_btn"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
              contentDescription = null,
              tint = scheme.onSurface,
              modifier = Modifier.size(18.dp),
            )
          }
        }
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
      Surface(
        shape = RoundedCornerShape(XmusicRadius.full),
        color = if (showFilterBar) scheme.primaryContainer else scheme.surfaceContainerHigh.copy(alpha = 0.72f),
      ) {
        IconButton(
          onClick = onToggleFilterBar,
          modifier = Modifier
            .size(34.dp)
            .testTag("library_filter_btn"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = if (showFilterBar) scheme.primary else scheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
          )
        }
      }
      Surface(
        shape = RoundedCornerShape(XmusicRadius.full),
        color = scheme.surfaceContainerHigh.copy(alpha = 0.72f),
      ) {
        IconButton(
          onClick = onOpenSort,
          modifier = Modifier
            .size(34.dp)
            .testTag("library_sort_btn"),
        ) {
          Icon(
            imageVector = Icons.Rounded.SwapVert,
            contentDescription = stringResource(R.string.list_sort),
            tint = scheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
          )
        }
      }
      Surface(
        shape = RoundedCornerShape(XmusicRadius.full),
        color = if (selectionMode) scheme.primaryContainer else scheme.surfaceContainerHigh.copy(alpha = 0.72f),
      ) {
        IconButton(
          onClick = onToggleSelectionMode,
          modifier = Modifier
            .size(34.dp)
            .testTag("library_multiselect_btn"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Checklist,
            contentDescription = stringResource(R.string.library_multiselect),
            tint = if (selectionMode) scheme.primary else scheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
          )
        }
      }
      if (activeUserPlaylist != null) {
        Surface(
          shape = RoundedCornerShape(XmusicRadius.full),
          color = scheme.surfaceContainerHigh.copy(alpha = 0.72f),
        ) {
          IconButton(
            onClick = { onOpenManage(activeUserPlaylist) },
            enabled = !isRefreshingPlaylist,
            modifier = Modifier
              .size(34.dp)
              .testTag("library_manage_playlist_btn"),
          ) {
            if (isRefreshingPlaylist) {
              CircularProgressIndicator(
                color = scheme.primary,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp),
              )
            } else {
              Icon(
                imageVector = Icons.Rounded.MoreHoriz,
                contentDescription = stringResource(R.string.library_playlist_manage),
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
              )
            }
          }
        }
      }
      if (selectedListId == PlaylistRepository.LIST_ID_LOCAL) {
        Surface(
          shape = RoundedCornerShape(XmusicRadius.full),
          color = scheme.surfaceContainerHigh.copy(alpha = 0.72f),
        ) {
          IconButton(
            onClick = onTriggerScanFolder,
            modifier = Modifier
              .size(34.dp)
              .testTag("library_scan_folder_btn"),
          ) {
            Icon(
              imageVector = Icons.Rounded.CreateNewFolder,
              contentDescription = stringResource(R.string.library_scan_folder),
              tint = scheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp),
            )
          }
        }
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
          fontSize = 12.5.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = stringResource(R.string.list_select_all),
            color = scheme.primary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
              .clickable { onSelectedIdsChange(displayTracks.mapTo(HashSet()) { it.id }) }
              .testTag("multiselect_select_all"),
          )
          Text(
            text = stringResource(R.string.list_select_unall),
            color = scheme.primary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
              .clickable {
                val allSet = displayTracks.mapTo(HashSet()) { it.id }
                onSelectedIdsChange(allSet - selectedIds)
              }
              .testTag("multiselect_invert"),
          )
          Text(
            text = stringResource(R.string.list_select_cancel),
            color = scheme.onSurfaceVariant,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
              .clickable(onClick = onToggleSelectionMode)
              .testTag("multiselect_cancel"),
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
              CircularProgressIndicator(
                color = scheme.primary,
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.dp,
              )
            }
          }
        }
      } else {
        LazyColumn(
          state = trackListState,
          userScrollEnabled = !trackDragState.isDragging,
          modifier = Modifier
            .fillMaxSize()
            .pointerInput(trackListState) {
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
          contentPadding = PaddingValues(bottom = XmusicSpacing.md),
        ) {
          itemsIndexed(
            items = workingTracks,
            key = { _, t -> t.id },
            contentType = { _, _ -> "track" },
          ) { index, track ->
            val checked = track.id in selectedIds
            val isDragged = trackDragState.draggingId == track.id
            val dragScale by animateFloatAsState(if (isDragged) 1.02f else 1f, label = "trDragScale")
            val dragElevation by animateDpAsState(if (isDragged) 8.dp else 0.dp, label = "trDragElev")
            TrackListItem(
              track = track,
              index = index,
              isPlayingTrack = track.id == currentTrackId,
              isFavorite = track.id in favoriteIds,
              selectionMode = selectionMode,
              isSelected = checked,
              isDownloaded = track.id in downloadedIds,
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
                .then(if (!isDragged) Modifier.animateItem() else Modifier)
                .zIndex(if (isDragged) 1f else 0f)
                .graphicsLayer {
                  translationY = if (isDragged) trackDragState.dragDeltaY else 0f
                  scaleX = dragScale
                  scaleY = dragScale
                  shadowElevation = dragElevation.toPx()
                }
                .then(
                  if (isDragged) {
                    Modifier
                      .clip(RoundedCornerShape(XmusicRadius.sm))
                      .background(scheme.surfaceContainerHighest)
                  } else {
                    Modifier
                  },
                ),
            )
          }
        }
      }
    }

    AnimatedVisibility(visible = selectionMode && selectedTracks.isNotEmpty()) {
      Surface(
        color = scheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
        modifier = Modifier
          .fillMaxWidth()
          .testTag("library_multiselect_actions"),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = XmusicSpacing.md, vertical = 8.dp),
          horizontalArrangement = Arrangement.SpaceEvenly,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          BatchActionButton(
            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
            label = stringResource(R.string.library_add_to_playlist),
            testTag = "multiselect_add_to_playlist",
            onClick = { onBatchAddToPlaylist(selectedTracks) },
          )
          BatchActionButton(
            icon = Icons.AutoMirrored.Rounded.DriveFileMove,
            label = stringResource(R.string.library_move_to_playlist),
            testTag = "multiselect_move_to_playlist",
            onClick = { onBatchMoveToPlaylist(selectedTracks) },
          )
          if (selectedListId != PlaylistRepository.LIST_ID_LOCAL) {
            BatchActionButton(
              icon = Icons.Rounded.Download,
              label = stringResource(R.string.library_download_track),
              testTag = "multiselect_download",
              onClick = { onBatchDownload(selectedTracks) },
            )
          }
          BatchActionButton(
            icon = Icons.Rounded.DeleteOutline,
            label = stringResource(R.string.list_remove),
            testTag = "multiselect_remove",
            onClick = { onRemoveTracks(selectedTracks.map { it.id }) },
          )
        }
      }
    }
  }
}

@Composable
private fun LibraryActionPill(
  icon: ImageVector,
  label: String,
  containerColor: Color,
  contentColor: Color,
  testTag: String,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .testTag(testTag)
      .height(HomeHeaderMetrics.ChipHeight)
      .clip(RoundedCornerShape(XmusicRadius.full))
      .background(containerColor)
      .clickable(onClick = onClick)
      .padding(horizontal = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = label,
      tint = contentColor,
      modifier = Modifier.size(16.dp),
    )
    Text(
      text = label,
      color = contentColor,
      fontSize = 13.sp,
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
  onClick: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(XmusicRadius.full),
    color = containerColor,
  ) {
    IconButton(
      onClick = onClick,
      modifier = Modifier
        .size(HomeHeaderMetrics.ChipHeight)
        .testTag(testTag),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = contentColor,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}

@Composable
private fun BuiltinPlaylistTile(
  spec: BuiltinPlaylistTileSpec,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  isDragged: Boolean = false,
  dragOffset: Offset = Offset.Zero,
  enabled: Boolean = true,
) {
  val scheme = MaterialTheme.colorScheme
  val dragScale by animateFloatAsState(if (isDragged) 1.04f else 1f, label = "bTileScale")
  val dragElev by animateDpAsState(if (isDragged) 8.dp else 0.dp, label = "bTileElev")
  Surface(
    shape = RoundedCornerShape(XmusicRadius.md),
    color = if (isDragged) scheme.surfaceContainerHighest else scheme.surfaceContainerHigh.copy(alpha = 0.72f),
    modifier = modifier
      .zIndex(if (isDragged) 1f else 0f)
      .graphicsLayer {
        translationX = dragOffset.x
        translationY = dragOffset.y
        scaleX = dragScale
        scaleY = dragScale
        shadowElevation = dragElev.toPx()
      }
      .testTag("library_tab_${spec.id}")
      .clip(RoundedCornerShape(XmusicRadius.md))
      .clickable(enabled = enabled, onClick = onClick),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Box(
        modifier = Modifier
          .size(38.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(spec.iconBg),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = spec.icon,
          contentDescription = null,
          tint = spec.iconTint,
          modifier = Modifier.size(20.dp),
        )
      }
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
            color = scheme.onSurface,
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

@Composable
private fun PlaylistCoverThumb(
  coverUrl: String?,
  size: androidx.compose.ui.unit.Dp,
) {
  val scheme = MaterialTheme.colorScheme
  Box(
    modifier = Modifier
      .size(size)
      .clip(RoundedCornerShape(10.dp))
      .background(scheme.primaryContainer.copy(alpha = 0.65f)),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
      contentDescription = null,
      tint = scheme.onPrimaryContainer.copy(alpha = 0.72f),
      modifier = Modifier.size(size * 0.48f),
    )
    if (!coverUrl.isNullOrBlank()) {
      AsyncImage(
        model = coverUrl,
        contentDescription = null,
        contentScale = ContentScale.Crop,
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
  onClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .testTag(testTag)
      .clickable(onClick = onClick)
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
    )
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
      .background(scheme.surfaceContainer)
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
            Spacer(Modifier.height(3.dp))
            LinearProgressIndicator(
              progress = { task.progress.coerceIn(0f, 1f) },
              modifier = Modifier.fillMaxWidth().height(3.dp),
              color = scheme.primary,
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
