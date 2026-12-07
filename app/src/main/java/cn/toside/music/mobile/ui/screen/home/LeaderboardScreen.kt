package cn.toside.music.mobile.ui.screen.home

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.toside.music.mobile.R
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.musicsdk.common.LeaderboardItem
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.storage.BrowseCacheRepository
import cn.toside.music.mobile.ui.components.list.SourceSelectorRow
import cn.toside.music.mobile.ui.components.list.TrackListItem
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaderboardScreen(
  currentTrackId: String?,
  favoriteIds: Set<String>,
  onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onOpenTrackActions: (MusicTrack) -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val scope = rememberCoroutineScope()
  val cache = AppGraph.browseCacheRepository

  var selectedSource by rememberSaveable { mutableStateOf(cache.lastLeaderboardSource) }
  val initialBoards = remember(selectedSource) { cache.peekLeaderboards(selectedSource)?.value.orEmpty() }
  val initialBoard = remember(selectedSource, initialBoards) {
    val savedId = cache.getLastLeaderboardId(selectedSource)
    initialBoards.firstOrNull { it.id == savedId } ?: initialBoards.firstOrNull()
  }
  val initialTracks = remember(selectedSource, initialBoard) {
    initialBoard?.let { cache.peekLeaderboardDetail(selectedSource, it.bangId)?.value?.list }.orEmpty()
  }

  var boards by remember { mutableStateOf(initialBoards) }
  var selectedBoard by remember { mutableStateOf(initialBoard) }
  var tracks by remember { mutableStateOf(initialTracks) }
  var isLoading by remember { mutableStateOf(false) }
  var isRefreshing by remember { mutableStateOf(false) }
  var errorMsg by remember { mutableStateOf<String?>(null) }

  fun loadBoard(
    board: LeaderboardItem,
    targetSource: String = selectedSource,
    forceRefresh: Boolean = false,
  ) {
    selectedBoard = board
    cache.setLastLeaderboardId(targetSource, board.id)
    errorMsg = null

    if (!forceRefresh) {
      val memHit = cache.peekLeaderboardDetail(targetSource, board.bangId)
      if (memHit != null) {
        tracks = memHit.value.list
        isLoading = false
        isRefreshing = false
        if (memHit.isFresh(BrowseCacheRepository.TTL_LIST_MS)) {
          return
        }
        scope.launch {
          runCatching {
            cache.fetchLeaderboardDetail(targetSource, board.bangId, forceRefresh = true)
          }.onSuccess { fresh ->
            if (targetSource == selectedSource && selectedBoard?.bangId == board.bangId && fresh.list.isNotEmpty()) {
              tracks = fresh.list
            }
          }
        }
        return
      }
    }

    if (forceRefresh) {
      isRefreshing = true
    }

    scope.launch {
      try {
        if (!forceRefresh) {
          val diskHit = cache.readCachedLeaderboardDetail(targetSource, board.bangId)
          if (diskHit != null) {
            if (targetSource == selectedSource && selectedBoard?.bangId == board.bangId) {
              tracks = diskHit.data.list
              isLoading = false
            }
            if (!diskHit.isStale) return@launch
            runCatching {
              cache.fetchLeaderboardDetail(targetSource, board.bangId, forceRefresh = true)
            }.onSuccess { fresh ->
              if (targetSource == selectedSource && selectedBoard?.bangId == board.bangId && fresh.list.isNotEmpty()) {
                tracks = fresh.list
              }
            }
            return@launch
          }
          if (targetSource == selectedSource && selectedBoard?.bangId == board.bangId) {
            tracks = emptyList()
            isLoading = true
          }
        }

        val res = cache.fetchLeaderboardDetail(targetSource, board.bangId, forceRefresh = forceRefresh).list
        if (targetSource == selectedSource && selectedBoard?.bangId == board.bangId) {
          if (res.isNotEmpty() || tracks.isEmpty()) {
            tracks = res
          }
        }
      } catch (e: Exception) {
        if (targetSource == selectedSource && selectedBoard?.bangId == board.bangId && tracks.isEmpty()) {
          errorMsg = e.message ?: "Failed to load chart"
        }
      } finally {
        if (targetSource == selectedSource && selectedBoard?.bangId == board.bangId) {
          isLoading = false
          isRefreshing = false
        }
      }
    }
  }

  LaunchedEffect(selectedSource) {
    val src = selectedSource
    cache.lastLeaderboardSource = src
    errorMsg = null

    val memBoards = cache.peekLeaderboards(src)
    if (memBoards != null) {
      val list = memBoards.value
      boards = list
      val savedId = cache.getLastLeaderboardId(src)
      val target = list.firstOrNull { it.id == savedId } ?: list.firstOrNull()
      if (target != null) {
        loadBoard(target, src, forceRefresh = false)
      } else {
        selectedBoard = null
        tracks = emptyList()
        isLoading = false
      }
      if (!memBoards.isFresh(BrowseCacheRepository.TTL_META_MS)) {
        launch {
          runCatching { cache.fetchLeaderboards(src, forceRefresh = true) }
            .onSuccess { fresh ->
              if (src == selectedSource && fresh.isNotEmpty()) {
                boards = fresh
              }
            }
        }
      }
      return@LaunchedEffect
    }

    val diskBoards = cache.readCachedLeaderboards(src)
    if (diskBoards != null) {
      if (src == selectedSource) {
        boards = diskBoards.data
        val savedId = cache.getLastLeaderboardId(src)
        val target = diskBoards.data.firstOrNull { it.id == savedId } ?: diskBoards.data.firstOrNull()
        if (target != null) {
          loadBoard(target, src, forceRefresh = false)
        } else {
          selectedBoard = null
          tracks = emptyList()
          isLoading = false
        }
        if (diskBoards.isStale) {
          launch {
            runCatching { cache.fetchLeaderboards(src, forceRefresh = true) }
              .onSuccess { fresh ->
                if (src == selectedSource && fresh.isNotEmpty()) {
                  boards = fresh
                }
              }
          }
        }
      }
      return@LaunchedEffect
    }

    boards = emptyList()
    selectedBoard = null
    tracks = emptyList()
    isLoading = true
    try {
      val list = cache.fetchLeaderboards(src, forceRefresh = false)
      if (src == selectedSource) {
        boards = list
        val savedId = cache.getLastLeaderboardId(src)
        val target = list.firstOrNull { it.id == savedId } ?: list.firstOrNull()
        if (target != null) {
          loadBoard(target, src, forceRefresh = false)
        } else {
          isLoading = false
        }
      }
    } catch (e: Exception) {
      if (src == selectedSource) {
        errorMsg = e.message ?: "Failed to load charts"
        isLoading = false
      }
    }
  }

  Column(modifier = modifier.fillMaxSize()) {
    SourceSelectorRow(
      sources = AppGraph.musicSdkRegistry.orderedSources,
      selectedSource = selectedSource,
      onSelect = { src ->
        if (src != selectedSource) {
          selectedSource = src
        }
      },
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(6.dp))
    LazyRow(
      contentPadding = PaddingValues(horizontal = XmusicSpacing.md),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier.fillMaxWidth(),
    ) {
      itemsIndexed(boards, key = { idx, board -> "${board.id}_$idx" }) { _, board ->
        TagChip(
          label = board.name,
          selected = selectedBoard?.id == board.id,
          onClick = { loadBoard(board) },
        )
      }
    }

    if (tracks.isNotEmpty()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = XmusicSpacing.md, vertical = XmusicSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "${selectedBoard?.name.orEmpty()} (${tracks.size})",
          color = scheme.onSurfaceVariant,
          fontSize = 13.5.sp,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        ExpressiveButton(
          text = stringResource(R.string.play_all),
          icon = Icons.Rounded.PlayArrow,
          variant = ExpressiveButtonVariant.Tonal,
          size = ExpressiveButtonSize.Sm,
          onClick = { onPlayTrack(tracks.first(), tracks) },
          modifier = Modifier.testTag("leaderboard_play_all"),
        )
      }
    } else {
      Spacer(Modifier.height(XmusicSpacing.sm))
    }

    PullToRefreshBox(
      isRefreshing = isRefreshing,
      onRefresh = { selectedBoard?.let { loadBoard(it, selectedSource, forceRefresh = true) } },
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
    ) {
      when {
        isLoading && tracks.isEmpty() -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = scheme.primary)
          }
        }

        errorMsg != null && tracks.isEmpty() -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Text(errorMsg.orEmpty(), color = scheme.error, fontSize = 13.sp)
              Spacer(Modifier.height(XmusicSpacing.xs))
              ExpressiveButton(
                text = stringResource(R.string.lyric__retry),
                onClick = { selectedBoard?.let { loadBoard(it, selectedSource, forceRefresh = true) } },
                size = ExpressiveButtonSize.Sm,
              )
            }
          }
        }

        else -> {
          LazyColumn(
            modifier = Modifier
              .fillMaxSize()
              .testTag("leaderboard_list")
              .padding(horizontal = XmusicSpacing.xs),
            contentPadding = PaddingValues(bottom = XmusicSpacing.md),
          ) {
            itemsIndexed(
              items = tracks,
              key = { index, t -> "${t.id}_$index" },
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
