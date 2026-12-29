package com.startips.xmusic.ui.screen.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.startips.xmusic.R
import com.startips.xmusic.data.download.DownloadStatus
import com.startips.xmusic.data.download.DownloadTaskItem
import com.startips.xmusic.data.local.LocalScanState
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.UserPlaylistInfo
import com.startips.xmusic.ui.components.list.TrackListItem
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveIconButton
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.LocalXmusicSnackbar
import com.startips.xmusic.ui.components.m3e.XmusicFilledTextField
import com.startips.xmusic.ui.components.m3e.XmusicFloatingToolbar
import com.startips.xmusic.ui.components.m3e.XmusicGlass
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.components.m3e.XmusicWavyLinearProgress
import com.startips.xmusic.ui.theme.HomeHeaderMetrics
import com.startips.xmusic.ui.theme.LocalHomeBottomInset
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.core.util.HapticType
import kotlinx.coroutines.delay

internal fun filterVisibleDownloadTasks(tasks: List<DownloadTaskItem>): List<DownloadTaskItem> {
  return tasks.filter {
    it.status == DownloadStatus.QUEUED ||
      it.status == DownloadStatus.DOWNLOADING ||
      it.status == DownloadStatus.FAILED
  }
}

internal class PlaylistDragReorderState {
  var draggingId by mutableStateOf<String?>(null)
  var dragDeltaY by mutableFloatStateOf(0f)
  var autoScrollSpeed by mutableFloatStateOf(0f)
  val isDragging: Boolean get() = draggingId != null
}

@Composable
internal fun LibraryDetailPane(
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
internal fun BatchActionButton(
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
internal fun DownloadTasksSection(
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
