package cn.toside.music.mobile.ui.screen.home

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.toside.music.mobile.R
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.backup.BackupRepository
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.musicsdk.common.SongListDetailResult
import cn.toside.music.mobile.data.musicsdk.common.SongListItem
import cn.toside.music.mobile.data.musicsdk.common.SongListTag
import cn.toside.music.mobile.data.storage.BrowseCacheRepository
import cn.toside.music.mobile.ui.components.list.SourceSelectorRow
import cn.toside.music.mobile.ui.components.list.TrackListItem
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.components.m3e.ExpressiveIconButton
import cn.toside.music.mobile.ui.components.m3e.XmusicFilledTextField
import cn.toside.music.mobile.ui.theme.SyncDialogSystemBars
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSecondaryWeight
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun SongListScreen(
  currentTrackId: String?,
  favoriteIds: Set<String>,
  onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onOpenTrackActions: (MusicTrack) -> Unit,
  collectedSourceListKeys: Set<String> = emptySet(),
  onCollectPlaylist: ((SongListItem, List<MusicTrack>) -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val cache = AppGraph.browseCacheRepository

  var selectedSource by rememberSaveable { mutableStateOf(cache.lastSongListSource) }
  var showOpenUrlDialog by remember { mutableStateOf(false) }
  var openUrlInput by remember { mutableStateOf("") }
  var openUrlSource by remember { mutableStateOf(selectedSource) }

  val initialTag = remember(selectedSource) { cache.getLastSongListTag(selectedSource) }
  val initialTags = remember(selectedSource) { cache.peekTags(selectedSource)?.value.orEmpty() }
  val initialPage = remember(selectedSource, initialTag) { cache.peekSongList(selectedSource, initialTag)?.value }

  var hotTags by remember { mutableStateOf(initialTags) }
  var selectedTagId by remember { mutableStateOf(initialTag) }
  var playlists by remember { mutableStateOf(initialPage?.list.orEmpty()) }
  var page by remember { mutableIntStateOf(initialPage?.loadedPage ?: 1) }
  var hasMore by remember { mutableStateOf(initialPage?.hasMore ?: false) }
  var isLoading by remember { mutableStateOf(false) }
  var isRefreshing by remember { mutableStateOf(false) }
  var errorMsg by remember { mutableStateOf<String?>(null) }

  var openedPlaylist by remember { mutableStateOf<SongListItem?>(null) }
  var detailResult by remember { mutableStateOf<SongListDetailResult?>(null) }
  var detailLoading by remember { mutableStateOf(false) }
  var detailError by remember { mutableStateOf<String?>(null) }

  fun loadPlaylists(
    tagId: String,
    targetPage: Int,
    targetSource: String = selectedSource,
    forceRefresh: Boolean = false,
  ) {
    selectedTagId = tagId
    cache.setLastSongListTag(targetSource, tagId)
    errorMsg = null

    if (targetPage == 1 && !forceRefresh) {
      val memHit = cache.peekSongList(targetSource, tagId)
      if (memHit != null) {
        playlists = memHit.value.list
        page = memHit.value.loadedPage
        hasMore = memHit.value.hasMore
        isLoading = false
        isRefreshing = false
        if (memHit.isFresh(BrowseCacheRepository.TTL_LIST_MS)) {
          return
        }
        // Stale-While-Revalidate: keep cached list visible and refresh silently
        scope.launch {
          runCatching {
            cache.fetchSongListPage(targetSource, tagId, page = 1, forceRefresh = true)
          }.onSuccess { fresh ->
            if (targetSource == selectedSource && tagId == selectedTagId && fresh.list.isNotEmpty()) {
              playlists = fresh.list
              page = fresh.loadedPage
              hasMore = fresh.hasMore
            }
          }
        }
        return
      }
    }

    if (forceRefresh) {
      isRefreshing = true
    } else if (targetPage > 1) {
      isLoading = true
    }

    scope.launch {
      try {
        if (targetPage == 1 && !forceRefresh) {
          val diskHit = cache.readCachedSongList(targetSource, tagId)
          if (diskHit != null) {
            if (targetSource == selectedSource && tagId == selectedTagId) {
              playlists = diskHit.data.list
              page = diskHit.data.loadedPage
              hasMore = diskHit.data.hasMore
              isLoading = false
            }
            if (!diskHit.isStale) return@launch
            // Stale disk cache: refresh silently without blanking UI
            runCatching {
              cache.fetchSongListPage(targetSource, tagId, page = 1, forceRefresh = true)
            }.onSuccess { fresh ->
              if (targetSource == selectedSource && tagId == selectedTagId && fresh.list.isNotEmpty()) {
                playlists = fresh.list
                page = fresh.loadedPage
                hasMore = fresh.hasMore
              }
            }
            return@launch
          }
          if (targetSource == selectedSource && tagId == selectedTagId) {
            playlists = emptyList()
            isLoading = true
          }
        }

        val res = cache.fetchSongListPage(
          source = targetSource,
          tagId = tagId,
          page = targetPage,
          forceRefresh = forceRefresh,
        )
        if (targetSource == selectedSource && tagId == selectedTagId) {
          if (res.list.isNotEmpty() || playlists.isEmpty()) {
            playlists = res.list
            page = res.loadedPage
            hasMore = res.hasMore
          }
        }
      } catch (e: Exception) {
        if (targetSource == selectedSource && tagId == selectedTagId && playlists.isEmpty()) {
          errorMsg = e.message ?: "Failed to load playlists"
        }
      } finally {
        if (targetSource == selectedSource && tagId == selectedTagId) {
          isLoading = false
          isRefreshing = false
        }
      }
    }
  }

  fun openPlaylistDetail(item: SongListItem) {
    openedPlaylist = item
    detailError = null
    val memHit = cache.peekSongListDetail(item.source, item.id)
    if (memHit != null) {
      detailResult = memHit.value
      detailLoading = false
      if (memHit.isFresh(BrowseCacheRepository.TTL_LIST_MS)) return
      scope.launch {
        runCatching { cache.fetchSongListDetail(item.source, item.id, forceRefresh = true) }
          .onSuccess { fresh ->
            if (openedPlaylist?.id == item.id && openedPlaylist?.source == item.source && fresh.list.isNotEmpty()) {
              detailResult = fresh
            }
          }
      }
      return
    }
    detailResult = null
    detailLoading = true
    scope.launch {
      try {
        val diskHit = cache.readCachedSongListDetail(item.source, item.id)
        if (diskHit != null) {
          if (openedPlaylist?.id == item.id && openedPlaylist?.source == item.source) {
            detailResult = diskHit.data
            detailLoading = false
          }
          if (!diskHit.isStale) return@launch
          runCatching { cache.fetchSongListDetail(item.source, item.id, forceRefresh = true) }
            .onSuccess { fresh ->
              if (openedPlaylist?.id == item.id && openedPlaylist?.source == item.source && fresh.list.isNotEmpty()) {
                detailResult = fresh
              }
            }
          return@launch
        }
        val fetched = cache.fetchSongListDetail(item.source, item.id, forceRefresh = false)
        if (openedPlaylist?.id == item.id && openedPlaylist?.source == item.source) {
          detailResult = fetched
        }
      } catch (e: Exception) {
        if (openedPlaylist?.id == item.id && openedPlaylist?.source == item.source && detailResult == null) {
          detailError = e.message ?: "Failed to load playlist detail"
        }
      } finally {
        if (openedPlaylist?.id == item.id && openedPlaylist?.source == item.source) {
          detailLoading = false
        }
      }
    }
  }

  LaunchedEffect(selectedSource) {
    val src = selectedSource
    cache.lastSongListSource = src
    val savedTag = cache.getLastSongListTag(src)
    selectedTagId = savedTag
    val memTags = cache.peekTags(src)
    if (memTags != null) {
      hotTags = memTags.value
      if (!memTags.isFresh(BrowseCacheRepository.TTL_META_MS)) {
        launch {
          runCatching { cache.fetchTags(src, forceRefresh = true) }
            .onSuccess { if (src == selectedSource && it.isNotEmpty()) hotTags = it }
        }
      }
    } else {
      hotTags = emptyList()
      launch {
        val diskTags = cache.readCachedTags(src)
        if (diskTags != null) {
          if (src == selectedSource) hotTags = diskTags.data
          if (diskTags.isStale) {
            runCatching { cache.fetchTags(src, forceRefresh = true) }
              .onSuccess { if (src == selectedSource && it.isNotEmpty()) hotTags = it }
          }
        } else {
          runCatching { cache.fetchTags(src, forceRefresh = false) }
            .onSuccess { if (src == selectedSource) hotTags = it }
        }
      }
    }
    loadPlaylists(savedTag, 1, src, forceRefresh = false)
  }

  Column(modifier = modifier.fillMaxSize()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(end = XmusicSpacing.md),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      SourceSelectorRow(
        sources = AppGraph.musicSdkRegistry.orderedSources,
        selectedSource = selectedSource,
        onSelect = { src ->
          if (src != selectedSource) {
            selectedSource = src
          }
        },
        contentPadding = PaddingValues(start = XmusicSpacing.md, end = 4.dp),
        modifier = Modifier.weight(1f),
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
        backgroundColor = scheme.surfaceContainer,
        contentColor = scheme.onSurfaceVariant,
        icon = Icons.Rounded.Link,
        iconSize = 18.dp,
        contentDescription = stringResource(R.string.songlist_open),
        modifier = Modifier.testTag("songlist_open_url_btn"),
      )
    }
    Spacer(Modifier.height(6.dp))
    LazyRow(
      contentPadding = PaddingValues(horizontal = XmusicSpacing.md),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier.fillMaxWidth(),
    ) {
      item(key = "tag_all") {
        val active = selectedTagId.isEmpty()
        TagChip(
          label = stringResource(R.string.stats_filter_all),
          selected = active,
          onClick = { loadPlaylists("", 1) },
        )
      }
      itemsIndexed(hotTags, key = { idx, tag -> "${tag.id}_$idx" }) { _, tag ->
        TagChip(
          label = tag.name,
          selected = selectedTagId == tag.id,
          onClick = { loadPlaylists(tag.id, 1) },
        )
      }
    }

    Spacer(Modifier.height(XmusicSpacing.sm))

    PullToRefreshBox(
      isRefreshing = isRefreshing,
      onRefresh = { loadPlaylists(selectedTagId, 1, selectedSource, forceRefresh = true) },
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
    ) {
      when {
        isLoading && playlists.isEmpty() -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = scheme.primary)
          }
        }

        errorMsg != null && playlists.isEmpty() -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Text(errorMsg.orEmpty(), color = scheme.error, fontSize = 13.sp)
              Spacer(Modifier.height(XmusicSpacing.xs))
              ExpressiveButton(
                text = stringResource(R.string.lyric__retry),
                onClick = { loadPlaylists(selectedTagId, 1, selectedSource, forceRefresh = true) },
                size = ExpressiveButtonSize.Sm,
              )
            }
          }
        }

        else -> {
          LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 148.dp),
            contentPadding = PaddingValues(
              start = XmusicSpacing.md,
              end = XmusicSpacing.md,
              bottom = XmusicSpacing.md,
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
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("songlist_card_$index")
                  .clip(RoundedCornerShape(8.dp))
                  .clickable { openPlaylistDetail(item) }
                  .padding(bottom = 4.dp),
              ) {
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(XmusicRadius.md))
                    .background(scheme.surfaceContainerHigh),
                ) {
                  Icon(
                    imageVector = Icons.Rounded.Album,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier
                      .size(36.dp)
                      .align(Alignment.Center),
                  )
                  if (!item.img.isNullOrBlank()) {
                    AsyncImage(
                      model = item.img,
                      contentDescription = item.name,
                      contentScale = ContentScale.Crop,
                      modifier = Modifier.matchParentSize(),
                    )
                  }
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

            if (hasMore) {
              item(span = { GridItemSpan(maxLineSpan) }, key = "load_more_playlists") {
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = XmusicSpacing.xs),
                  contentAlignment = Alignment.Center,
                ) {
                  if (isLoading) {
                    CircularProgressIndicator(
                      color = scheme.primary,
                      modifier = Modifier.size(24.dp),
                      strokeWidth = 2.5.dp,
                    )
                  } else {
                    ExpressiveButton(
                      text = stringResource(R.string.loading),
                      onClick = { loadPlaylists(selectedTagId, page + 1) },
                      variant = ExpressiveButtonVariant.Surface,
                      size = ExpressiveButtonSize.Sm,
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

  if (showOpenUrlDialog) {
    AlertDialog(
      onDismissRequest = { showOpenUrlDialog = false },
      modifier = Modifier
        .semantics { testTagsAsResourceId = true }
        .testTag("songlist_import_url_dialog"),
      title = { Text(stringResource(R.string.songlist_open)) },
      text = {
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
      },
      confirmButton = {
        TextButton(
          onClick = {
            val clean = openUrlInput.trim()
            if (clean.isNotEmpty()) {
              val src = BackupRepository.detectSourceFromPlaylistInput(clean, openUrlSource)
              showOpenUrlDialog = false
              openPlaylistDetail(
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
          modifier = Modifier.testTag("songlist_import_url_confirm"),
        ) {
          Text(stringResource(R.string.common_confirm))
        }
      },
      dismissButton = {
        TextButton(onClick = { showOpenUrlDialog = false }) {
          Text(stringResource(R.string.common_cancel))
        }
      },
    )
  }

  val activeSheetPlaylist = openedPlaylist
  if (activeSheetPlaylist != null) {
    SongListDetailSheet(
      playlist = activeSheetPlaylist,
      detailResult = detailResult,
      detailLoading = detailLoading,
      detailError = detailError,
      currentTrackId = currentTrackId,
      favoriteIds = favoriteIds,
      onPlayTrack = onPlayTrack,
      onToggleFavorite = onToggleFavorite,
      onOpenTrackActions = onOpenTrackActions,
      isAlreadyCollected = "${activeSheetPlaylist.source}|${activeSheetPlaylist.id}" in collectedSourceListKeys,
      onCollectPlaylist = onCollectPlaylist,
      onDismiss = { openedPlaylist = null },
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
  isAlreadyCollected: Boolean = false,
  onCollectPlaylist: ((SongListItem, List<MusicTrack>) -> Unit)? = null,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = scheme.surfaceContainerLow,
    scrimColor = scheme.scrim,
    shape = RoundedCornerShape(topStart = XmusicRadius.xl, topEnd = XmusicRadius.xl),
  ) {
    SyncDialogSystemBars()
    BoxWithConstraints(
      modifier = Modifier
        .fillMaxWidth()
        .semantics { testTagsAsResourceId = true }
        .testTag("songlist_detail_sheet")
        .padding(horizontal = XmusicSpacing.md),
    ) {
      val wideHeader = maxWidth >= 520.dp
      val tracks = detailResult?.list.orEmpty()
      var playlistCollected by remember(playlist.id, isAlreadyCollected) { mutableStateOf(isAlreadyCollected) }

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
            if (!playlist.img.isNullOrBlank()) {
              AsyncImage(
                model = playlist.img,
                contentDescription = playlist.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
              )
            }
          }
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = playlist.name,
              color = scheme.onSurface,
              fontSize = 17.sp,
              fontWeight = FontWeight.SemiBold,
              lineHeight = 23.sp,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
            if (playlist.author.isNotBlank()) {
              Text(
                text = playlist.author,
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
                    onCollectPlaylist(playlist, tracks)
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
                  onCollectPlaylist(playlist, tracks)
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
            CircularProgressIndicator(color = scheme.primary)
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
          LazyColumn(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 160.dp, max = 420.dp),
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
) {
  val scheme = MaterialTheme.colorScheme
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(XmusicRadius.full))
      .background(if (selected) scheme.secondaryContainer else scheme.surfaceContainer)
      .clickable(onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 6.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      color = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
      fontSize = 13.5.sp,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      letterSpacing = 0.sp,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
