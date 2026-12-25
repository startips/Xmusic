package com.startips.xmusic.ui.screen.home

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListDetailResult
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.musicsdk.common.SongListTag
import com.startips.xmusic.data.storage.BrowseCacheRepository
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.storage.normalizePlaylistSourceListId
import com.startips.xmusic.ui.components.list.SourceSelectorRow
import com.startips.xmusic.ui.components.list.TrackListItem
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveChip
import com.startips.xmusic.ui.components.m3e.ExpressiveIconButton
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.rememberBouncyClickState
import com.startips.xmusic.ui.components.m3e.PullUpLoadMoreBox
import com.startips.xmusic.ui.components.m3e.PullUpLoadMoreFooter
import com.startips.xmusic.ui.components.m3e.rememberPullUpLoadMoreState
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.XmusicDialog
import com.startips.xmusic.ui.components.m3e.XmusicFilledTextField
import com.startips.xmusic.ui.components.m3e.XmusicGlass
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.components.m3e.XmusicPullToRefreshBox
import com.startips.xmusic.ui.theme.HomeHeaderMetrics
import com.startips.xmusic.ui.theme.LocalHomeBottomInset
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.SyncDialogSystemBars
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.core.util.HapticType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun SongListScreen(
  currentTrackId: String?,
  favoriteIds: Set<String>,
  onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onOpenTrackActions: (MusicTrack) -> Unit,
  collectedSourceListKeys: Set<String> = emptySet(),
  onCollectPlaylist: ((SongListItem, List<MusicTrack>, Boolean) -> Unit)? = null,
  modifier: Modifier = Modifier,
  vm: SongListViewModel = viewModel(),
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val haptics = LocalXmusicHaptics.current
  val density = LocalDensity.current
  val uiState by vm.uiState.collectAsStateWithLifecycle()
  val settings by AppGraph.settingsRepository.settings.collectAsStateWithLifecycle()

  val selectedSource = uiState.selectedSource
  val hotTags = uiState.hotTags
  val selectedTagId = uiState.selectedTagId
  val playlists = uiState.playlists
  val hasMore = uiState.hasMore
  val isLoading = uiState.isLoading
  val isLoadingMore = uiState.isLoadingMore
  val isRefreshing = uiState.isRefreshing
  val errorMsg = uiState.errorMsg
  val loadMoreError = uiState.loadMoreError

  val pullUpState = rememberPullUpLoadMoreState(
    hasMore = hasMore,
    isLoadingMore = isLoadingMore,
    loadMoreError = loadMoreError,
    hasItems = playlists.isNotEmpty(),
    enabled = !isRefreshing && !isLoading,
    onLoadMore = { vm.loadMore() },
  )
  LaunchedEffect(selectedSource, selectedTagId) {
    pullUpState.reset()
  }

  val platformSources = remember(settings.sourceOrder) {
    settings.sourceOrder.filterNot { it == "all" }
  }
  val orderedHotTags = remember(hotTags, settings.songListTagOrderBySource, selectedSource) {
    SettingsRepository.applyTagOrder(hotTags, settings.songListTagOrderBySource[selectedSource].orEmpty())
  }
  val tagRowState = rememberLazyListState()
  var draggingTagId by remember(selectedSource) { mutableStateOf<String?>(null) }
  var tagDragDeltaX by remember(selectedSource) { mutableFloatStateOf(0f) }
  var tagAutoScrollSpeed by remember(selectedSource) { mutableFloatStateOf(0f) }
  var workingTags by remember(selectedSource) { mutableStateOf(orderedHotTags) }
  LaunchedEffect(orderedHotTags, draggingTagId) {
    if (draggingTagId == null) {
      workingTags = orderedHotTags
    }
  }
  val tagEdgeZonePx = with(density) { 44.dp.toPx() }
  val tagMaxEdgeStepPx = with(density) { 8.dp.toPx() }
  val latestWorkingTags by rememberUpdatedState(workingTags)
  val latestOrderedTags by rememberUpdatedState(orderedHotTags)
  val latestSelectedSource by rememberUpdatedState(selectedSource)

  fun checkTagHorizontalSwap(state: LazyListState) {
    val currentId = draggingTagId ?: return
    val list = latestWorkingTags
    val fromIdx = list.indexOfFirst { it.id == currentId }
    if (fromIdx < 0) return
    val visible = state.layoutInfo.visibleItemsInfo
    val draggedInfo = visible.firstOrNull { it.key == currentId } ?: return
    val draggedCenterX = draggedInfo.offset + tagDragDeltaX + draggedInfo.size / 2f
    val toIdx = when {
      tagDragDeltaX > 0f && fromIdx < list.lastIndex -> {
        val nextInfo = visible.firstOrNull { it.key == list[fromIdx + 1].id }
        if (nextInfo != null && draggedCenterX > nextInfo.offset + nextInfo.size / 2f) fromIdx + 1 else -1
      }
      tagDragDeltaX < 0f && fromIdx > 0 -> {
        val prevInfo = visible.firstOrNull { it.key == list[fromIdx - 1].id }
        if (prevInfo != null && draggedCenterX < prevInfo.offset + prevInfo.size / 2f) fromIdx - 1 else -1
      }
      else -> -1
    }
    if (toIdx in list.indices && toIdx != fromIdx) {
      val targetInfo = visible.firstOrNull { it.key == list[toIdx].id } ?: return
      val mutable = list.toMutableList()
      val moved = mutable.removeAt(fromIdx)
      mutable.add(toIdx, moved)
      workingTags = mutable
      tagDragDeltaX -= (targetInfo.offset - draggedInfo.offset)
      haptics.perform(HapticType.TICK)
    }
  }

  LaunchedEffect(draggingTagId, tagRowState) {
    while (draggingTagId != null) {
      withFrameNanos {}
      val speed = tagAutoScrollSpeed
      if (speed != 0f) {
        val canScroll = if (speed < 0f) tagRowState.canScrollBackward else tagRowState.canScrollForward
        if (canScroll) {
          val scrolled = tagRowState.scrollBy(speed)
          if (scrolled != 0f) {
            checkTagHorizontalSwap(tagRowState)
          }
        }
      }
    }
  }

  fun finishTagDrag() {
    tagAutoScrollSpeed = 0f
    val finalIds = latestWorkingTags.map { it.id }
    val origIds = latestOrderedTags.map { it.id }
    val src = latestSelectedSource
    draggingTagId = null
    tagDragDeltaX = 0f
    if (finalIds != origIds) {
      AppGraph.settingsRepository.update {
        it.copy(songListTagOrderBySource = it.songListTagOrderBySource + (src to finalIds))
      }
    }
  }

  var showOpenUrlDialog by remember { mutableStateOf(false) }
  var openUrlInput by remember { mutableStateOf("") }
  var openUrlSource by remember { mutableStateOf(selectedSource) }

  Column(modifier = modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(HomeHeaderMetrics.PrimaryRowHeight)
        .padding(end = HomeHeaderMetrics.HorizontalPadding),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      SourceSelectorRow(
        sources = platformSources,
        selectedSource = selectedSource,
        onSelect = { src -> vm.selectSource(src) },
        onReorderSources = { next ->
          AppGraph.settingsRepository.update {
            it.copy(sourceOrder = SettingsRepository.mergePlatformSourceOrder(it.sourceOrder, next))
          }
        },
        contentPadding = PaddingValues(start = HomeHeaderMetrics.HorizontalPadding, end = 4.dp),
        modifier = Modifier
          .weight(1f)
          .height(HomeHeaderMetrics.PrimaryRowHeight),
      )
      ExpressiveIconButton(
        onClick = {
          openUrlSource = selectedSource
          val clip = runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
          }.getOrNull().orEmpty()
          if (clip.contains("http://") || clip.contains("https://")) {
            openUrlInput = clip
            openUrlSource = BackupRepository.detectSourceFromPlaylistInput(clip, selectedSource)
          } else {
            openUrlInput = ""
          }
          showOpenUrlDialog = true
        },
        size = 36.dp,
        backgroundColor = XmusicGlass.cardContainer(),
        contentColor = scheme.onSurfaceVariant,
        icon = Icons.Rounded.Link,
        iconSize = 18.dp,
        iconMotion = ExpressiveIconMotion.Pop,
        actionDelayMs = 150L,
        contentDescription = stringResource(R.string.songlist_open),
        modifier = Modifier.testTag("songlist_open_url_btn"),
      )
    }
    Spacer(Modifier.height(HomeHeaderMetrics.RowGap))
    LazyRow(
      state = tagRowState,
      userScrollEnabled = draggingTagId == null,
      contentPadding = PaddingValues(horizontal = HomeHeaderMetrics.HorizontalPadding),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .height(HomeHeaderMetrics.SecondaryRowHeight)
        .pointerInput(tagRowState, selectedSource) {
          detectDragGesturesAfterLongPress(
            onDragStart = { offset ->
              val list = latestWorkingTags
              if (list.size < 2) return@detectDragGesturesAfterLongPress
              val idSet = list.mapTo(HashSet()) { it.id }
              val x = offset.x.toInt()
              val hit = tagRowState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                info.key in idSet && x in info.offset..(info.offset + info.size)
              } ?: return@detectDragGesturesAfterLongPress
              draggingTagId = hit.key as String
              tagDragDeltaX = 0f
              tagAutoScrollSpeed = 0f
              haptics.perform(HapticType.CONFIRM)
            },
            onDrag = { change, dragAmount ->
              val currentId = draggingTagId ?: return@detectDragGesturesAfterLongPress
              change.consume()
              tagDragDeltaX += dragAmount.x
              val list = latestWorkingTags
              val fromIdx = list.indexOfFirst { it.id == currentId }
              if (fromIdx == 0 && tagDragDeltaX < -24f) {
                tagDragDeltaX = -24f
              } else if (fromIdx == list.lastIndex && tagDragDeltaX > 24f) {
                tagDragDeltaX = 24f
              }
              checkTagHorizontalSwap(tagRowState)
              val layoutInfo = tagRowState.layoutInfo
              val draggedInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == currentId }
              if (draggedInfo != null) {
                val draggedLeft = draggedInfo.offset + tagDragDeltaX
                val draggedRight = draggedLeft + draggedInfo.size
                val vpStart = layoutInfo.viewportStartOffset.toFloat()
                val vpEnd = layoutInfo.viewportEndOffset.toFloat()
                tagAutoScrollSpeed = when {
                  draggedRight > vpEnd - tagEdgeZonePx && tagDragDeltaX > 0f -> {
                    val frac = ((draggedRight - (vpEnd - tagEdgeZonePx)) / tagEdgeZonePx).coerceIn(0.2f, 1f)
                    tagMaxEdgeStepPx * frac
                  }
                  draggedLeft < vpStart + tagEdgeZonePx && tagDragDeltaX < 0f -> {
                    val frac = (((vpStart + tagEdgeZonePx) - draggedLeft) / tagEdgeZonePx).coerceIn(0.2f, 1f)
                    -tagMaxEdgeStepPx * frac
                  }
                  else -> 0f
                }
              }
            },
            onDragEnd = { finishTagDrag() },
            onDragCancel = { finishTagDrag() },
          )
        },
    ) {
      item(key = "tag_all") {
        val active = selectedTagId.isEmpty()
        TagChip(
          label = stringResource(R.string.stats_filter_all),
          selected = active,
          onClick = { if (draggingTagId == null) vm.selectTag("") },
        )
      }
      itemsIndexed(workingTags, key = { _, tag -> tag.id }) { _, tag ->
        val isSelected = selectedTagId == tag.id
        val isDragged = draggingTagId == tag.id
        val isAnyTagDragged = draggingTagId != null
        val dragScale by animateFloatAsState(
          targetValue = when {
            isDragged -> 1.05f
            isAnyTagDragged -> 0.97f
            else -> 1f
          },
          label = "tagDragScale",
        )
        val tagAlpha by animateFloatAsState(
          targetValue = if (isAnyTagDragged && !isDragged) 0.80f else 1f,
          label = "tagDragAlpha",
        )
        val dragElev by animateDpAsState(if (isDragged) 8.dp else 0.dp, label = "tagDragElev")
        val chipRadius by animateDpAsState(
          targetValue = if (isSelected) 10.dp else HomeHeaderMetrics.ChipHeight / 2f,
          animationSpec = XmusicMotion.shapeMorph(),
          label = "tagChipRadius",
        )
        val dragShape = RoundedCornerShape(chipRadius.coerceAtLeast(0.dp))
        val borderColor by animateColorAsState(
          targetValue = if (isDragged) scheme.primary.copy(alpha = 0.45f) else Color.Transparent,
          label = "tagBorderColor",
        )
        Box(
          modifier = Modifier
            .then(if (!isDragged) Modifier.animateItem() else Modifier)
            .zIndex(if (isDragged) 1f else 0f)
            .graphicsLayer {
              translationX = if (isDragged) tagDragDeltaX else 0f
              scaleX = dragScale
              scaleY = dragScale
              alpha = tagAlpha
              shape = dragShape
              clip = false
              shadowElevation = dragElev.toPx()
              ambientShadowColor = scheme.primary.copy(alpha = 0.25f)
              spotShadowColor = scheme.scrim.copy(alpha = 0.30f)
            },
        ) {
          TagChip(
            label = tag.name,
            selected = isSelected,
            highlighted = isDragged,
            lockShapeOnPress = true,
            border = if (isDragged) BorderStroke(1.dp, borderColor) else null,
            onClick = { if (draggingTagId == null) vm.selectTag(tag.id) },
          )
        }
      }
    }

    Spacer(Modifier.height(HomeHeaderMetrics.HeaderBottomGap))

    XmusicPullToRefreshBox(
      isRefreshing = isRefreshing,
      onRefresh = { vm.refresh() },
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
    ) {
      when {
        isLoading && playlists.isEmpty() -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            XmusicLoadingIndicator(size = 48.dp, contained = true)
          }
        }

        errorMsg != null && playlists.isEmpty() -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Text(errorMsg.orEmpty(), color = scheme.error, fontSize = 13.sp)
              Spacer(Modifier.height(XmusicSpacing.xs))
              ExpressiveButton(
                text = stringResource(R.string.common_retry),
                onClick = { vm.refresh() },
                size = ExpressiveButtonSize.Sm,
              )
            }
          }
        }

        else -> {
          val bottomInset = LocalHomeBottomInset.current
          PullUpLoadMoreBox(
            state = pullUpState,
            modifier = Modifier.fillMaxSize(),
          ) {
            LazyVerticalGrid(
              columns = GridCells.Adaptive(minSize = 148.dp),
              contentPadding = PaddingValues(
                start = XmusicSpacing.md,
                end = XmusicSpacing.md,
                bottom = XmusicSpacing.md + bottomInset,
              ),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
              verticalArrangement = Arrangement.spacedBy(14.dp),
              modifier = Modifier
                .fillMaxSize()
                .testTag("songlist_grid"),
            ) {
            itemsIndexed(
              items = playlists,
              key = { idx, item -> "${item.id}_$idx" },
              contentType = { _, _ -> "playlist_card" },
            ) { index, item ->
              val cardInteraction = remember(item.id, index) { MutableInteractionSource() }
              val cardPressed by cardInteraction.collectIsPressedAsState()
              var coverLoaded by remember(item.img) { mutableStateOf(false) }
              val cardScale by animateFloatAsState(
                targetValue = if (cardPressed) 0.965f else 1f,
                animationSpec = if (cardPressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
                label = "songlistCardScale",
              )
              val coverScrim by animateColorAsState(
                targetValue = if (cardPressed) Color.Black.copy(alpha = 0.08f) else Color.Transparent,
                label = "songlistCardScrim",
              )
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("songlist_card_$index")
                  .graphicsLayer {
                    scaleX = cardScale
                    scaleY = cardScale
                  }
                  .clip(RoundedCornerShape(XmusicRadius.md))
                  .clickable(
                    interactionSource = cardInteraction,
                    indication = null,
                  ) {
                    haptics.perform(HapticType.TICK)
                    vm.openPlaylistDetail(item)
                  }
                  .padding(bottom = 4.dp),
              ) {
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(XmusicRadius.md))
                    .background(scheme.surfaceContainerHigh),
                ) {
                  if (!coverLoaded) {
                    Icon(
                      imageVector = Icons.Rounded.Album,
                      contentDescription = null,
                      tint = scheme.onSurfaceVariant.copy(alpha = 0.4f),
                      modifier = Modifier
                        .size(36.dp)
                        .align(Alignment.Center),
                    )
                  }
                  if (!item.img.isNullOrBlank()) {
                    AsyncImage(
                      model = item.img,
                      contentDescription = item.name,
                      contentScale = ContentScale.Crop,
                      onSuccess = { coverLoaded = true },
                      onError = { coverLoaded = false },
                      modifier = Modifier.matchParentSize(),
                    )
                  }
                  Box(
                    modifier = Modifier
                      .matchParentSize()
                      .background(coverScrim),
                  )
                  if (!item.playCount.isNullOrBlank()) {
                    Box(
                      modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(XmusicRadius.full))
                        .background(Color.Black.copy(alpha = 0.52f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                      Text(
                        text = item.playCount,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                      )
                    }
                  }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                  text = item.name,
                  color = scheme.onSurface,
                  style = MaterialTheme.typography.bodyMedium,
                  fontSize = 14.sp,
                  fontWeight = FontWeight.Medium,
                  lineHeight = 19.5.sp,
                  letterSpacing = 0.sp,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.padding(horizontal = 2.dp),
                )
              }
            }

            if (playlists.isNotEmpty()) {
              item(span = { GridItemSpan(maxLineSpan) }, key = "pull_load_more_playlists") {
                PullUpLoadMoreFooter(
                  state = pullUpState,
                  onRetry = { vm.loadMore() },
                  footerTestTag = "songlist_pull_load_more_footer",
                )
              }
            }
            }
          }
        }
      }
    }
  }

  if (showOpenUrlDialog) {
    XmusicDialog(
      onDismissRequest = { showOpenUrlDialog = false },
      title = stringResource(R.string.songlist_open),
      icon = Icons.Rounded.Link,
      confirmText = stringResource(R.string.common_confirm),
      confirmTestTag = "songlist_import_url_confirm",
      onConfirm = {
        val clean = openUrlInput.trim()
        if (clean.isNotEmpty()) {
          val src = BackupRepository.detectSourceFromPlaylistInput(clean, openUrlSource)
          showOpenUrlDialog = false
          vm.openPlaylistDetail(
            SongListItem(
              id = clean,
              source = src,
              name = clean,
              author = "",
              img = null,
              playCount = null,
              desc = null,
            ),
          )
        }
      },
      dismissText = stringResource(R.string.common_cancel),
      modifier = Modifier.testTag("songlist_import_url_dialog"),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        SourceSelectorRow(
          sources = AppGraph.musicSdkRegistry.orderedSources,
          selectedSource = openUrlSource,
          onSelect = { openUrlSource = it },
          contentPadding = PaddingValues(0.dp),
          modifier = Modifier.fillMaxWidth(),
        )
        XmusicFilledTextField(
          value = openUrlInput,
          onValueChange = { value ->
            openUrlInput = value
            val detected = BackupRepository.detectSourceFromPlaylistInput(value, openUrlSource)
            if (detected != openUrlSource) {
              openUrlSource = detected
            }
          },
          placeholder = { Text(stringResource(R.string.songlist_open_input_placeholder), fontSize = 13.sp) },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("songlist_import_url_input"),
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

  val activeSheetPlaylist = uiState.openedPlaylist
  if (activeSheetPlaylist != null) {
    SongListDetailSheet(
      playlist = activeSheetPlaylist,
      detailResult = uiState.detailResult,
      detailLoading = uiState.detailLoading,
      detailError = uiState.detailError,
      detailHasMore = uiState.detailHasMore,
      detailLoadingMore = uiState.detailLoadingMore,
      detailLoadMoreError = uiState.detailLoadMoreError,
      onLoadMoreDetail = { vm.loadMorePlaylistDetail() },
      currentTrackId = currentTrackId,
      favoriteIds = favoriteIds,
      onPlayTrack = onPlayTrack,
      onToggleFavorite = onToggleFavorite,
      onOpenTrackActions = onOpenTrackActions,
      isAlreadyCollected = "${activeSheetPlaylist.source}|${activeSheetPlaylist.id}" in collectedSourceListKeys,
      onCollectPlaylist = onCollectPlaylist,
      onDismiss = { vm.dismissPlaylistDetail() },
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
internal fun SongListDetailSheet(
  playlist: SongListItem,
  detailResult: SongListDetailResult?,
  detailLoading: Boolean,
  detailError: String?,
  currentTrackId: String?,
  favoriteIds: Set<String>,
  onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onOpenTrackActions: (MusicTrack) -> Unit,
  detailHasMore: Boolean = false,
  detailLoadingMore: Boolean = false,
  detailLoadMoreError: String? = null,
  onLoadMoreDetail: (() -> Unit)? = null,
  isAlreadyCollected: Boolean = false,
  onCollectPlaylist: ((SongListItem, List<MusicTrack>, Boolean) -> Unit)? = null,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { _ ->
    BoxWithConstraints(
      modifier = Modifier
        .fillMaxWidth()
        .semantics { testTagsAsResourceId = true }
        .testTag("songlist_detail_sheet")
        .padding(horizontal = XmusicSpacing.md),
    ) {
      val wideHeader = maxWidth >= 520.dp
      val tracks = detailResult?.list.orEmpty()
      val info = detailResult?.info
      val effectivePlaylist = remember(playlist, info) {
        val resolvedId = normalizePlaylistSourceListId(playlist.source, playlist.id) {
          AppGraph.musicSdkRegistry.extractMiguPlaylistId(it)
        }
        playlist.copy(
          id = resolvedId,
          name = info?.name?.takeIf { it.isNotBlank() } ?: playlist.name,
          img = info?.img?.takeIf { it.isNotBlank() } ?: playlist.img,
          author = info?.author?.takeIf { it.isNotBlank() } ?: playlist.author,
          desc = info?.desc?.takeIf { it.isNotBlank() } ?: playlist.desc,
          playCount = info?.playCount?.takeIf { it.isNotBlank() } ?: playlist.playCount,
        )
      }
      var playlistCollected by remember(effectivePlaylist.id, isAlreadyCollected) { mutableStateOf(isAlreadyCollected) }

      Column(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Box(
            modifier = Modifier
              .size(56.dp)
              .clip(RoundedCornerShape(XmusicRadius.sm))
              .background(scheme.surfaceContainerHigh),
          ) {
            if (!effectivePlaylist.img.isNullOrBlank()) {
              AsyncImage(
                model = effectivePlaylist.img,
                contentDescription = effectivePlaylist.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
              )
            }
          }
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = effectivePlaylist.name,
              color = scheme.onSurface,
              fontSize = 17.sp,
              fontWeight = FontWeight.SemiBold,
              lineHeight = 23.sp,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
            if (effectivePlaylist.author.isNotBlank()) {
              Text(
                text = effectivePlaylist.author,
                color = scheme.onSurfaceVariant,
                fontSize = 13.sp,
                fontWeight = XmusicSecondaryWeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
          if (wideHeader && tracks.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              if (onCollectPlaylist != null) {
                ExpressiveButton(
                  text = stringResource(if (playlistCollected) R.string.library_collected_playlist else R.string.library_collect_playlist),
                  icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                  variant = ExpressiveButtonVariant.Tonal,
                  size = ExpressiveButtonSize.Sm,
                  enabled = !playlistCollected,
                  onClick = {
                    onCollectPlaylist(effectivePlaylist, tracks, detailHasMore)
                    playlistCollected = true
                  },
                  modifier = Modifier.testTag("songlist_detail_collect"),
                )
              }
              ExpressiveButton(
                text = stringResource(R.string.play_all),
                icon = Icons.Rounded.PlayArrow,
                variant = ExpressiveButtonVariant.Filled,
                size = ExpressiveButtonSize.Sm,
                onClick = { onPlayTrack(tracks.first(), tracks) },
                modifier = Modifier.testTag("songlist_detail_play_all"),
              )
            }
          }
        }

        if (!wideHeader && tracks.isNotEmpty()) {
          Spacer(Modifier.height(10.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            if (onCollectPlaylist != null) {
              ExpressiveButton(
                text = stringResource(if (playlistCollected) R.string.library_collected_playlist else R.string.library_collect_playlist),
                icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                variant = ExpressiveButtonVariant.Tonal,
                size = ExpressiveButtonSize.Sm,
                enabled = !playlistCollected,
                onClick = {
                  onCollectPlaylist(effectivePlaylist, tracks, detailHasMore)
                  playlistCollected = true
                },
                modifier = Modifier
                  .weight(1f)
                  .testTag("songlist_detail_collect"),
              )
            }
            ExpressiveButton(
              text = stringResource(R.string.play_all),
              icon = Icons.Rounded.PlayArrow,
              variant = ExpressiveButtonVariant.Filled,
              size = ExpressiveButtonSize.Sm,
              onClick = { onPlayTrack(tracks.first(), tracks) },
              modifier = Modifier
                .weight(1f)
                .testTag("songlist_detail_play_all"),
            )
          }
        }

      Spacer(Modifier.height(XmusicSpacing.sm))

      when {
        detailLoading -> {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(220.dp),
            contentAlignment = Alignment.Center,
          ) {
            XmusicLoadingIndicator(size = 48.dp, contained = true)
          }
        }

        detailError != null -> {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .height(180.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(detailError, color = scheme.error, fontSize = 13.sp)
          }
        }

        else -> {
          val tracks = detailResult?.list.orEmpty()
          val detailPullUpState = rememberPullUpLoadMoreState(
            hasMore = detailHasMore && onLoadMoreDetail != null,
            isLoadingMore = detailLoadingMore,
            loadMoreError = detailLoadMoreError,
            hasItems = tracks.isNotEmpty(),
            enabled = !detailLoading,
            onLoadMore = { onLoadMoreDetail?.invoke() },
          )
          PullUpLoadMoreBox(
            state = detailPullUpState,
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 160.dp, max = 420.dp),
          ) {
            LazyColumn(
              modifier = Modifier
                .fillMaxWidth()
                .testTag("songlist_detail_list"),
              contentPadding = PaddingValues(bottom = XmusicSpacing.lg),
            ) {
              itemsIndexed(
                items = tracks,
                key = { idx, t -> "${t.id}_$idx" },
                contentType = { _, _ -> "track" },
              ) { index, track ->
                TrackListItem(
                  track = track,
                  index = index,
                  isPlayingTrack = track.id == currentTrackId,
                  isFavorite = track.id in favoriteIds,
                  onClick = { onPlayTrack(track, tracks) },
                  onToggleFavorite = { onToggleFavorite(track) },
                  showCover = false,
                  onMoreClick = { onOpenTrackActions(track) },
                )
              }
              if (tracks.isNotEmpty()) {
                item(key = "pull_load_more_detail") {
                  PullUpLoadMoreFooter(
                    state = detailPullUpState,
                    onRetry = { onLoadMoreDetail?.invoke() },
                    footerTestTag = "songlist_detail_pull_load_more_footer",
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

@Composable
internal fun TagChip(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
  highlighted: Boolean = false,
  lockShapeOnPress: Boolean = false,
  border: BorderStroke? = null,
) {
  val scheme = MaterialTheme.colorScheme
  ExpressiveChip(
    label = label,
    selected = selected,
    onClick = onClick,
    selectedContainerColor = if (highlighted) scheme.primaryContainer else scheme.secondaryContainer,
    selectedContentColor = if (highlighted) scheme.onPrimaryContainer else scheme.onSecondaryContainer,
    unselectedContainerColor = if (highlighted) scheme.primaryContainer else XmusicGlass.chipContainer(),
    unselectedContentColor = if (highlighted) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
    lockShapeOnPress = lockShapeOnPress,
    border = border,
  )
}
