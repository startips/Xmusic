package cn.toside.music.mobile.ui.screen.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.toside.music.mobile.R
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.musicsdk.common.SongListDetailResult
import cn.toside.music.mobile.data.musicsdk.common.SongListItem
import cn.toside.music.mobile.data.storage.BrowseCacheRepository
import cn.toside.music.mobile.ui.components.list.SourceSelectorRow
import cn.toside.music.mobile.ui.components.list.TrackListItem
import cn.toside.music.mobile.ui.components.list.sourceDisplayNameRes
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSecondaryWeight
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private enum class SearchMode { MUSIC, SONGLIST }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
  currentTrackId: String?,
  favoriteIds: Set<String>,
  searchHistory: List<String>,
  onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onOpenTrackActions: (MusicTrack) -> Unit,
  collectedSourceListKeys: Set<String> = emptySet(),
  onCollectPlaylist: ((SongListItem, List<MusicTrack>) -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val scope = rememberCoroutineScope()
  val keyboard = LocalSoftwareKeyboardController.current

  val sourceChoices = remember { listOf("all") + AppGraph.musicSdkRegistry.orderedSources }
  var selectedSource by rememberSaveable { mutableStateOf("all") }
  var searchMode by rememberSaveable { mutableStateOf(SearchMode.MUSIC) }
  var query by rememberSaveable { mutableStateOf("") }
  var submittedQuery by rememberSaveable { mutableStateOf("") }
  var hotWords by remember {
    mutableStateOf(
      AppGraph.browseCacheRepository.peekHotSearch(if (selectedSource == "all") "wy" else selectedSource)?.value.orEmpty(),
    )
  }
  var results by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
  var playlistResults by remember { mutableStateOf<List<SongListItem>>(emptyList()) }
  var page by remember { mutableIntStateOf(1) }
  var hasMore by remember { mutableStateOf(false) }
  var isLoading by remember { mutableStateOf(false) }
  var errorMsg by remember { mutableStateOf<String?>(null) }

  var openedPlaylist by remember { mutableStateOf<SongListItem?>(null) }
  var detailResult by remember { mutableStateOf<SongListDetailResult?>(null) }
  var detailLoading by remember { mutableStateOf(false) }
  var detailError by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(selectedSource) {
    val cache = AppGraph.browseCacheRepository
    val target = if (selectedSource == "all") "wy" else selectedSource
    cache.peekHotSearch(target)?.let { hit ->
      hotWords = hit.value
      if (hit.isFresh(BrowseCacheRepository.TTL_META_MS)) return@LaunchedEffect
    }
    val fetched = try {
      cache.fetchHotSearch(target)
    } catch (_: Exception) {
      emptyList()
    }
    hotWords = fetched.ifEmpty {
      try {
        cache.fetchHotSearch("wy")
      } catch (_: Exception) {
        emptyList()
      }
    }
  }

  fun openPlaylistDetail(item: SongListItem) {
    val cache = AppGraph.browseCacheRepository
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

  fun performSearch(
    keyword: String,
    targetPage: Int,
    targetSource: String = selectedSource,
    targetMode: SearchMode = searchMode,
  ) {
    val clean = keyword.trim()
    if (clean.isEmpty()) return
    keyboard?.hide()
    submittedQuery = clean
    if (targetPage == 1) {
      AppGraph.searchHistoryRepository.add(clean)
    }
    isLoading = true
    errorMsg = null
    scope.launch {
      try {
        if (targetMode == SearchMode.MUSIC) {
          val res = if (targetSource == "all") {
            AppGraph.musicSdkRegistry.searchAggregated(clean, page = targetPage)
          } else {
            AppGraph.musicSdkRegistry.get(targetSource)?.searchMusic(clean, page = targetPage)
              ?: AppGraph.wySdk.searchMusic(clean, page = targetPage)
          }
          if (targetSource == selectedSource && targetMode == searchMode) {
            results = if (targetPage == 1) res.list else results + res.list
            page = targetPage
            hasMore = targetPage < res.allPage && res.list.isNotEmpty()
          }
        } else {
          val merged = if (targetSource == "all") {
            coroutineScope {
              val picks = listOf("wy", "kw", "tx").mapNotNull { AppGraph.musicSdkRegistry.get(it) }
              val pages = picks.map { sdk ->
                async {
                  try {
                    sdk.searchSongLists(clean, page = targetPage, limit = 15)
                  } catch (ce: CancellationException) {
                    throw ce
                  } catch (_: Exception) {
                    null
                  }
                }
              }.awaitAll().filterNotNull()
              val interleaved = ArrayList<SongListItem>()
              val maxLen = pages.maxOfOrNull { it.list.size } ?: 0
              for (i in 0 until maxLen) {
                for (p in pages) {
                  if (i < p.list.size) interleaved.add(p.list[i])
                }
              }
              interleaved to pages.any { it.list.isNotEmpty() && targetPage * it.limit < it.total }
            }
          } else {
            val res = AppGraph.musicSdkRegistry.get(targetSource)?.searchSongLists(clean, page = targetPage, limit = 20)
              ?: AppGraph.wySdk.searchSongLists(clean, page = targetPage, limit = 20)
            res.list to (res.list.isNotEmpty() && targetPage * res.limit < res.total)
          }
          if (targetSource == selectedSource && targetMode == searchMode) {
            playlistResults = if (targetPage == 1) merged.first else playlistResults + merged.first
            page = targetPage
            hasMore = merged.second
          }
        }
      } catch (e: Exception) {
        if (targetSource == selectedSource && targetMode == searchMode) {
          errorMsg = e.message ?: "Search failed"
        }
      } finally {
        if (targetSource == selectedSource && targetMode == searchMode) {
          isLoading = false
        }
      }
    }
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .padding(horizontal = XmusicSpacing.md),
  ) {
    // Pill Search Input + Compact Inline Song/Playlist Toggle
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier
          .weight(1f)
          .height(46.dp)
          .clip(CircleShape)
          .background(scheme.surfaceContainerHigh)
          .padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = Icons.Rounded.Search,
          contentDescription = stringResource(R.string.nav_search),
          tint = scheme.onSurfaceVariant,
          modifier = Modifier
            .size(19.dp)
            .clip(CircleShape)
            .clickable { performSearch(query, 1) }
            .testTag("search_submit_btn"),
        )
        Box(
          modifier = Modifier
            .weight(1f)
            .padding(horizontal = 10.dp),
          contentAlignment = Alignment.CenterStart,
        ) {
          if (query.isEmpty()) {
            Text(
              text = "${stringResource(R.string.nav_search)} (${stringResource(sourceDisplayNameRes(selectedSource))})",
              color = scheme.onSurfaceVariant,
              fontSize = 15.sp,
              fontWeight = XmusicSecondaryWeight,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          BasicTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
            ),
            cursorBrush = SolidColor(scheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { performSearch(query, 1) }),
            modifier = Modifier
              .fillMaxWidth()
              .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyUp && (it.key == Key.Enter || it.key == Key.NumPadEnter)) {
                  performSearch(query, 1)
                  true
                } else {
                  false
                }
              }
              .testTag("search_input"),
          )
        }
        if (query.isNotEmpty()) {
          IconButton(
            onClick = {
              query = ""
              submittedQuery = ""
              results = emptyList()
              playlistResults = emptyList()
              errorMsg = null
            },
            modifier = Modifier
              .size(36.dp)
              .testTag("search_clear_btn"),
          ) {
            Icon(
              imageVector = Icons.Rounded.Close,
              contentDescription = null,
              tint = scheme.onSurfaceVariant,
              modifier = Modifier.size(17.dp),
            )
          }
        }
      }

      Box(
        modifier = Modifier
          .height(46.dp)
          .clip(CircleShape)
          .background(if (searchMode == SearchMode.SONGLIST) scheme.secondaryContainer else scheme.surfaceContainer)
          .clickable {
            val nextMode = if (searchMode == SearchMode.MUSIC) SearchMode.SONGLIST else SearchMode.MUSIC
            searchMode = nextMode
            if (submittedQuery.isNotBlank()) {
              performSearch(submittedQuery, 1, targetMode = nextMode)
            } else if (query.isNotBlank()) {
              performSearch(query, 1, targetMode = nextMode)
            }
          }
          .testTag("search_mode_toggle")
          .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = stringResource(if (searchMode == SearchMode.MUSIC) R.string.search_type_music else R.string.search_type_songlist),
          color = if (searchMode == SearchMode.SONGLIST) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
          fontSize = 13.5.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
        )
      }
    }

    Spacer(Modifier.height(6.dp))
    SourceSelectorRow(
      sources = sourceChoices,
      selectedSource = selectedSource,
      onSelect = { src ->
        selectedSource = src
        if (submittedQuery.isNotBlank()) {
          performSearch(submittedQuery, 1, targetSource = src)
        } else if (query.isNotBlank()) {
          performSearch(query, 1, targetSource = src)
        }
      },
      modifier = Modifier.fillMaxWidth(),
      contentPadding = PaddingValues(horizontal = 0.dp),
    )
    Spacer(Modifier.height(XmusicSpacing.xs))

    val activeListEmpty = if (searchMode == SearchMode.MUSIC) results.isEmpty() else playlistResults.isEmpty()
    when {
      submittedQuery.isEmpty() -> {
        LazyColumn(
          modifier = Modifier
            .fillMaxSize()
            .testTag("search_results_list"),
          contentPadding = PaddingValues(bottom = XmusicSpacing.md),
        ) {
          if (searchHistory.isNotEmpty()) {
            item(key = "history_title") {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = stringResource(R.string.search_history_search),
                  color = scheme.onSurfaceVariant,
                  fontSize = 13.5.sp,
                  fontWeight = FontWeight.SemiBold,
                )
                IconButton(
                  onClick = { AppGraph.searchHistoryRepository.clear() },
                  modifier = Modifier
                    .size(28.dp)
                    .testTag("search_history_clear"),
                ) {
                  Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                  )
                }
              }
            }
            item(key = "history_chips") {
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(bottom = 6.dp),
              ) {
                searchHistory.forEachIndexed { idx, word ->
                  Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(XmusicRadius.full))
                      .background(scheme.surfaceContainerHigh)
                      .clickable {
                        query = word
                        performSearch(word, 1)
                      }
                      .testTag("search_history_$idx")
                      .padding(horizontal = 11.dp, vertical = 6.dp),
                  ) {
                    Text(
                      text = word,
                      color = scheme.onSurface,
                      fontSize = 13.5.sp,
                      fontWeight = FontWeight.Medium,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                }
              }
            }
          }
          if (hotWords.isNotEmpty()) {
            item(key = "hot_title") {
              Text(
                text = stringResource(R.string.search_hot_search),
                color = scheme.onSurfaceVariant,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(vertical = 6.dp),
              )
            }
            item(key = "hot_chips") {
              FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
              ) {
                hotWords.take(18).forEachIndexed { idx, word ->
                  Box(
                    modifier = Modifier
                      .clip(RoundedCornerShape(XmusicRadius.full))
                      .background(scheme.surfaceContainer)
                      .clickable {
                        query = word
                        performSearch(word, 1)
                      }
                      .testTag("search_hot_word_$idx")
                      .padding(horizontal = 11.dp, vertical = 6.dp),
                  ) {
                    Text(
                      text = word,
                      color = scheme.onSurface,
                      fontSize = 13.5.sp,
                      fontWeight = FontWeight.Medium,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                }
              }
            }
          }
        }
      }

      isLoading && activeListEmpty -> {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          CircularProgressIndicator(color = scheme.primary)
        }
      }

      errorMsg != null && activeListEmpty -> {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
              text = errorMsg.orEmpty(),
              color = scheme.error,
              fontSize = 13.sp,
              modifier = Modifier.padding(bottom = XmusicSpacing.sm),
            )
            ExpressiveButton(
              text = stringResource(R.string.lyric__retry),
              onClick = { performSearch(submittedQuery, 1) },
              size = ExpressiveButtonSize.Sm,
            )
          }
        }
      }

      activeListEmpty -> {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Text(
            text = stringResource(R.string.no_item),
            color = scheme.onSurfaceVariant,
            fontSize = 14.sp,
          )
        }
      }

      searchMode == SearchMode.SONGLIST -> {
        LazyVerticalGrid(
          columns = GridCells.Adaptive(minSize = 148.dp),
          contentPadding = PaddingValues(bottom = XmusicSpacing.md),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
          modifier = Modifier
            .fillMaxSize()
            .testTag("search_results_list"),
        ) {
          gridItemsIndexed(
            items = playlistResults,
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
              }
              Spacer(Modifier.height(6.dp))
              Text(
                text = item.name,
                color = scheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 19.5.sp,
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
                  .padding(vertical = XmusicSpacing.sm),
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
                    onClick = { performSearch(submittedQuery, page + 1) },
                    variant = ExpressiveButtonVariant.Surface,
                    size = ExpressiveButtonSize.Sm,
                  )
                }
              }
            }
          }
        }
      }

      else -> {
        LazyColumn(
          modifier = Modifier
            .fillMaxSize()
            .testTag("search_results_list"),
          contentPadding = PaddingValues(bottom = XmusicSpacing.md),
        ) {
          itemsIndexed(
            items = results,
            key = { index, item -> "${item.id}_$index" },
            contentType = { _, _ -> "track" },
          ) { index, track ->
            TrackListItem(
              track = track,
              index = index,
              isPlayingTrack = track.id == currentTrackId,
              isFavorite = track.id in favoriteIds,
              onClick = { onPlayTrack(track, results) },
              onToggleFavorite = { onToggleFavorite(track) },
              showSourceBadge = selectedSource == "all",
              onMoreClick = { onOpenTrackActions(track) },
            )
          }
          if (hasMore) {
            item(key = "load_more") {
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = XmusicSpacing.sm),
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
                    onClick = { performSearch(submittedQuery, page + 1) },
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
