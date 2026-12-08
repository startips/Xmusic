package cn.toside.music.mobile.ui.screen.home

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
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
import androidx.compose.material3.ModalBottomSheet
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.backup.BackupRepository
import cn.toside.music.mobile.ui.components.list.SourceSelectorRow
import cn.toside.music.mobile.ui.components.m3e.XmusicFilledTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import cn.toside.music.mobile.R
import cn.toside.music.mobile.data.download.DownloadStatus
import cn.toside.music.mobile.data.download.DownloadTaskItem
import cn.toside.music.mobile.data.local.LocalScanState
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.storage.PlaylistRepository
import cn.toside.music.mobile.data.storage.PlaylistSortField
import cn.toside.music.mobile.data.storage.PlaylistSortOrder
import cn.toside.music.mobile.data.storage.UserPlaylistInfo
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonGroup
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.components.m3e.ExpressiveGroupOption
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardGroup
import cn.toside.music.mobile.ui.components.m3e.SegmentedCardItem
import cn.toside.music.mobile.ui.components.list.TrackListItem
import cn.toside.music.mobile.ui.theme.HomeHeaderMetrics
import cn.toside.music.mobile.ui.theme.SyncDialogSystemBars
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import kotlinx.coroutines.launch

internal fun filterVisibleDownloadTasks(tasks: List<DownloadTaskItem>): List<DownloadTaskItem> {
  return tasks.filter {
    it.status == DownloadStatus.QUEUED ||
      it.status == DownloadStatus.DOWNLOADING ||
      it.status == DownloadStatus.FAILED
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun MyLibraryScreen(
  selectedListId: String,
  tracks: List<MusicTrack>,
  userPlaylists: List<UserPlaylistInfo>,
  playlistCounts: Map<String, Int>,
  currentTrackId: String?,
  favoriteIds: Set<String>,
  downloadedIds: Set<String>,
  downloadTasks: List<DownloadTaskItem>,
  localScanState: LocalScanState,
  onSelectPlaylist: (String) -> Unit,
  onCreatePlaylist: (String) -> Unit,
  onRenamePlaylist: (String, String) -> Unit,
  onDeletePlaylist: (String) -> Unit,
  onMovePlaylist: (String, Boolean) -> Unit,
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
  val scope = rememberCoroutineScope()

  var showFilterBar by remember { mutableStateOf(false) }
  var filterQuery by remember(selectedListId) { mutableStateOf("") }
  var selectionMode by remember(selectedListId) { mutableStateOf(false) }
  var selectedIds by remember(selectedListId) { mutableStateOf<Set<String>>(emptySet()) }

  var showCreateDialog by remember { mutableStateOf(false) }
  var renameTarget by remember { mutableStateOf<UserPlaylistInfo?>(null) }
  var playlistNameInput by remember { mutableStateOf("") }
  var showManageSheet by remember { mutableStateOf(false) }
  var deleteConfirmTarget by remember { mutableStateOf<UserPlaylistInfo?>(null) }
  var showSortSheet by remember { mutableStateOf(false) }
  var showImportSheet by remember { mutableStateOf(false) }
  var showUrlImportDialog by remember { mutableStateOf(false) }
  var urlImportInput by remember { mutableStateOf("") }
  var urlImportSource by remember { mutableStateOf("wy") }
  var urlImporting by remember { mutableStateOf(false) }
  var importFeedback by remember { mutableStateOf<String?>(null) }
  var pendingExportTarget by remember { mutableStateOf<UserPlaylistInfo?>(null) }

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

  val activeUserPlaylist = userPlaylists.firstOrNull { it.id == selectedListId }
  val activeTitle = when (selectedListId) {
    PlaylistRepository.LIST_ID_LOVE -> stringResource(R.string.list_name_love)
    PlaylistRepository.LIST_ID_DEFAULT -> stringResource(R.string.list_name_default)
    PlaylistRepository.LIST_ID_LOCAL -> stringResource(R.string.list_name_local)
    PlaylistRepository.LIST_ID_DOWNLOAD -> stringResource(R.string.list_name_download)
    else -> activeUserPlaylist?.name ?: stringResource(R.string.list_name_love)
  }

  Column(modifier = modifier.fillMaxSize()) {
    // Playlist Selector Row
    LazyRow(
      modifier = Modifier
        .fillMaxWidth()
        .height(HomeHeaderMetrics.PrimaryRowHeight)
        .testTag("library_playlist_tabs"),
      contentPadding = PaddingValues(horizontal = HomeHeaderMetrics.HorizontalPadding),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      val builtinTabs = listOf(
        PlaylistRepository.LIST_ID_LOVE to resources.getString(R.string.list_name_love),
        PlaylistRepository.LIST_ID_DEFAULT to resources.getString(R.string.list_name_default),
        PlaylistRepository.LIST_ID_LOCAL to resources.getString(R.string.list_name_local),
        PlaylistRepository.LIST_ID_DOWNLOAD to resources.getString(R.string.list_name_download),
      )
      items(builtinTabs, key = { it.first }) { (id, label) ->
        PlaylistTabChip(
          id = id,
          label = label,
          selected = selectedListId == id,
          onClick = { onSelectPlaylist(id) },
        )
      }
      items(userPlaylists, key = { it.id }) { pl ->
        PlaylistTabChip(
          id = pl.id,
          label = pl.name,
          selected = selectedListId == pl.id,
          onClick = { onSelectPlaylist(pl.id) },
        )
      }
      item(key = "__create__") {
        Box(
          modifier = Modifier
            .testTag("library_create_playlist_btn")
            .height(HomeHeaderMetrics.ChipHeight)
            .widthIn(min = 36.dp)
            .clip(RoundedCornerShape(XmusicRadius.full))
            .background(scheme.primaryContainer)
            .clickable {
              playlistNameInput = ""
              renameTarget = null
              showCreateDialog = true
            }
            .padding(horizontal = 10.dp),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Add,
            contentDescription = stringResource(R.string.list_create),
            tint = scheme.onPrimaryContainer,
            modifier = Modifier.size(18.dp),
          )
        }
      }
    }

    Spacer(Modifier.height(HomeHeaderMetrics.RowGap))

    // Row 2: Active playlist title + Play All / Scan Local
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(HomeHeaderMetrics.SecondaryRowHeight)
        .padding(horizontal = HomeHeaderMetrics.HorizontalPadding),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = "$activeTitle (${displayTracks.size})",
        color = scheme.onSurface,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
          .weight(1f)
          .padding(end = 8.dp)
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
          onClick = {
            val granted = ContextCompat.checkSelfPermission(context, audioPermission) ==
              PackageManager.PERMISSION_GRANTED
            if (granted) {
              onScanLocal()
            } else {
              permLauncher.launch(audioPermission)
            }
          },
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

    Spacer(Modifier.height(HomeHeaderMetrics.HeaderBottomGap))

    // Row 3: Edge-to-edge scrollable action icon strip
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
          color = scheme.surfaceContainerHigh.copy(alpha = 0.72f),
        ) {
          IconButton(
            onClick = { showImportSheet = true },
            modifier = Modifier
              .size(34.dp)
              .testTag("library_import_btn"),
          ) {
            Icon(
              imageVector = Icons.Rounded.Download,
              contentDescription = stringResource(R.string.list_import),
              tint = scheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp),
            )
          }
        }
        Surface(
          shape = RoundedCornerShape(XmusicRadius.full),
          color = scheme.surfaceContainerHigh.copy(alpha = 0.72f),
        ) {
          IconButton(
            onClick = onOpenStats,
            modifier = Modifier
              .size(34.dp)
              .testTag("library_stats_btn"),
          ) {
            Icon(
              imageVector = Icons.Rounded.BarChart,
              contentDescription = stringResource(R.string.stats_entry_btn),
              tint = scheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp),
            )
          }
        }
        Surface(
          shape = RoundedCornerShape(XmusicRadius.full),
          color = if (showFilterBar) scheme.primaryContainer else scheme.surfaceContainerHigh.copy(alpha = 0.72f),
        ) {
          IconButton(
            onClick = {
              showFilterBar = !showFilterBar
              if (!showFilterBar) filterQuery = ""
            },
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
            onClick = { showSortSheet = true },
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
            onClick = {
              selectionMode = !selectionMode
              selectedIds = emptySet()
            },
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
              onClick = { showManageSheet = true },
              modifier = Modifier
                .size(34.dp)
                .testTag("library_manage_playlist_btn"),
            ) {
              Icon(
                imageVector = Icons.Rounded.MoreHoriz,
                contentDescription = stringResource(R.string.library_playlist_manage),
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
              )
            }
          }
        }
        if (selectedListId == PlaylistRepository.LIST_ID_LOCAL) {
          Surface(
            shape = RoundedCornerShape(XmusicRadius.full),
            color = scheme.surfaceContainerHigh.copy(alpha = 0.72f),
          ) {
            IconButton(
              onClick = { folderLauncher.launch(null) },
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
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = XmusicSpacing.md, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = importFeedback.orEmpty(),
          color = scheme.primary,
          fontSize = 13.sp,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { importFeedback = null }, modifier = Modifier.size(28.dp)) {
          Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
        }
      }
    }

    AnimatedVisibility(visible = showFilterBar) {
      XmusicFilledTextField(
        value = filterQuery,
        onValueChange = { filterQuery = it },
        singleLine = true,
        placeholder = { Text(stringResource(R.string.library_filter_hint), fontSize = 13.5.sp) },
        trailingIcon = {
          if (filterQuery.isNotEmpty()) {
            IconButton(onClick = { filterQuery = "" }) {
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

    val selectedTracks = remember(displayTracks, selectedIds) {
      displayTracks.filter { it.id in selectedIds }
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
              .clickable { selectedIds = displayTracks.mapTo(HashSet()) { it.id } }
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
                selectedIds = allSet - selectedIds
              }
              .testTag("multiselect_invert"),
          )
          Text(
            text = stringResource(R.string.list_select_cancel),
            color = scheme.onSurfaceVariant,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
              .clickable {
                selectionMode = false
                selectedIds = emptySet()
              }
              .testTag("multiselect_cancel"),
          )
        }
      }
    }

    val visibleDownloadTasks = remember(downloadTasks) { filterVisibleDownloadTasks(downloadTasks) }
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
          modifier = Modifier
            .fillMaxSize()
            .testTag("library_list")
            .padding(horizontal = XmusicSpacing.xs),
          contentPadding = PaddingValues(bottom = XmusicSpacing.md),
        ) {
          itemsIndexed(
            items = displayTracks,
            key = { _, t -> t.id },
            contentType = { _, _ -> "track" },
          ) { index, track ->
            val checked = track.id in selectedIds
            TrackListItem(
              track = track,
              index = index,
              isPlayingTrack = track.id == currentTrackId,
              isFavorite = track.id in favoriteIds,
              selectionMode = selectionMode,
              isSelected = checked,
              isDownloaded = track.id in downloadedIds,
              onClick = {
                if (selectionMode) {
                  selectedIds = if (checked) selectedIds - track.id else selectedIds + track.id
                } else {
                  onPlayTrack(track, displayTracks)
                }
              },
              onLongClick = {
                if (!selectionMode) {
                  selectionMode = true
                  selectedIds = setOf(track.id)
                }
              },
              onToggleFavorite = { onToggleFavorite(track) },
              showSourceBadge = true,
              onMoreClick = { onOpenTrackActions(track) },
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
            onClick = {
              onBatchAddToPlaylist(selectedTracks)
              selectionMode = false
              selectedIds = emptySet()
            },
          )
          BatchActionButton(
            icon = Icons.AutoMirrored.Rounded.DriveFileMove,
            label = stringResource(R.string.library_move_to_playlist),
            testTag = "multiselect_move_to_playlist",
            onClick = {
              onBatchMoveToPlaylist(selectedTracks)
              selectionMode = false
              selectedIds = emptySet()
            },
          )
          if (selectedListId != PlaylistRepository.LIST_ID_LOCAL) {
            BatchActionButton(
              icon = Icons.Rounded.Download,
              label = stringResource(R.string.library_download_track),
              testTag = "multiselect_download",
              onClick = {
                onBatchDownload(selectedTracks)
                selectionMode = false
                selectedIds = emptySet()
              },
            )
          }
          BatchActionButton(
            icon = Icons.Rounded.DeleteOutline,
            label = stringResource(R.string.list_remove),
            testTag = "multiselect_remove",
            onClick = {
              onRemoveTracks(selectedListId, selectedTracks.map { it.id })
              selectionMode = false
              selectedIds = emptySet()
            },
          )
        }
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
              showManageSheet = false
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

  val targetForManage = activeUserPlaylist
  if (showManageSheet && targetForManage != null) {
    val manageSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = { showManageSheet = false },
      sheetState = manageSheetState,
      containerColor = scheme.surfaceContainerLow,
      scrimColor = scheme.scrim,
      shape = RoundedCornerShape(topStart = XmusicRadius.xl, topEnd = XmusicRadius.xl),
    ) {
      SyncDialogSystemBars()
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
        SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
          SegmentedCardItem(index = 0, count = 5, modifier = Modifier.fillMaxWidth()) {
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
          SegmentedCardItem(index = 1, count = 5, modifier = Modifier.fillMaxWidth()) {
            ManageRow(
              icon = Icons.Rounded.IosShare,
              label = stringResource(R.string.list_export),
              testTag = "playlist_manage_export",
              onClick = {
                showManageSheet = false
                pendingExportTarget = targetForManage
                val safeName = targetForManage.name.replace(Regex("[^a-zA-Z0-9_\\-\\u4e00-\\u9fa5]"), "_").ifBlank { "playlist" }
                exportPlaylistFileLauncher.launch("xmusic_$safeName.json")
              },
            )
          }
          SegmentedCardItem(index = 2, count = 5, modifier = Modifier.fillMaxWidth()) {
            ManageRow(
              icon = Icons.Rounded.ArrowUpward,
              label = stringResource(R.string.library_playlist_move_up),
              testTag = "playlist_manage_move_up",
              onClick = {
                onMovePlaylist(targetForManage.id, true)
                showManageSheet = false
              },
            )
          }
          SegmentedCardItem(index = 3, count = 5, modifier = Modifier.fillMaxWidth()) {
            ManageRow(
              icon = Icons.Rounded.ArrowDownward,
              label = stringResource(R.string.library_playlist_move_down),
              testTag = "playlist_manage_move_down",
              onClick = {
                onMovePlaylist(targetForManage.id, false)
                showManageSheet = false
              },
            )
          }
          SegmentedCardItem(index = 4, count = 5, modifier = Modifier.fillMaxWidth()) {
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
            onDeletePlaylist(pendingDelete.id)
            deleteConfirmTarget = null
            showManageSheet = false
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
    val sortSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var chosenField by remember { mutableStateOf(PlaylistSortField.NAME) }
    var chosenOrder by remember { mutableStateOf(PlaylistSortOrder.ASC) }
    ModalBottomSheet(
      onDismissRequest = { showSortSheet = false },
      sheetState = sortSheetState,
      containerColor = scheme.surfaceContainerLow,
      scrimColor = scheme.scrim,
      shape = RoundedCornerShape(topStart = XmusicRadius.xl, topEnd = XmusicRadius.xl),
    ) {
      SyncDialogSystemBars()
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
            showSortSheet = false
          },
          modifier = Modifier
            .fillMaxWidth()
            .testTag("sort_apply_btn"),
        )
      }
    }
  }

  if (showImportSheet) {
    val importSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = { showImportSheet = false },
      sheetState = importSheetState,
      containerColor = scheme.surfaceContainerLow,
      scrimColor = scheme.scrim,
      shape = RoundedCornerShape(topStart = XmusicRadius.xl, topEnd = XmusicRadius.xl),
    ) {
      SyncDialogSystemBars()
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
                showImportSheet = false
                importPlaylistFileLauncher.launch(arrayOf("*/*"))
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
private fun PlaylistTabChip(
  id: String,
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  Box(
    modifier = Modifier
      .testTag("library_tab_$id")
      .height(HomeHeaderMetrics.ChipHeight)
      .clip(RoundedCornerShape(XmusicRadius.full))
      .background(if (selected) scheme.secondaryContainer else scheme.surfaceContainer)
      .clickable(onClick = onClick)
      .padding(horizontal = 12.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      color = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
      fontSize = 13.5.sp,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun BatchActionButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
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
  icon: androidx.compose.ui.graphics.vector.ImageVector,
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
