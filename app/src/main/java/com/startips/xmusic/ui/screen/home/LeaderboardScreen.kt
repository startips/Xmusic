package com.startips.xmusic.ui.screen.home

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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.musicsdk.common.LeaderboardItem
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.storage.BrowseCacheRepository
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.ui.components.list.SourceSelectorRow
import com.startips.xmusic.ui.components.list.TrackListItem
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.PullUpLoadMoreBox
import com.startips.xmusic.ui.components.m3e.PullUpLoadMoreFooter
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.components.m3e.XmusicPullToRefreshBox
import com.startips.xmusic.ui.components.m3e.rememberPullUpLoadMoreState
import com.startips.xmusic.ui.theme.HomeHeaderMetrics
import com.startips.xmusic.ui.theme.LocalHomeBottomInset
import com.startips.xmusic.ui.theme.XmusicSpacing
import kotlinx.coroutines.launch
import com.startips.xmusic.ui.shell.rememberCompactLandscape

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaderboardScreen(
  currentTrackId: String?,
  favoriteIds: Set<String>,
  onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onOpenTrackActions: (MusicTrack) -> Unit,
  modifier: Modifier = Modifier,
  vm: LeaderboardViewModel = viewModel(),
) {
  val scheme = MaterialTheme.colorScheme
  val uiState by vm.uiState.collectAsStateWithLifecycle()
  val settings by AppGraph.settingsRepository.settings.collectAsStateWithLifecycle()

  val selectedSource = uiState.selectedSource
  val boards = uiState.boards
  val selectedBoard = uiState.selectedBoard
  val tracks = uiState.tracks
  val isLoading = uiState.isLoading
  val isLoadingMore = uiState.isLoadingMore
  val isRefreshing = uiState.isRefreshing
  val errorMsg = uiState.errorMsg
  val loadMoreError = uiState.loadMoreError
  val platformSources = remember(settings.sourceOrder) {
    settings.sourceOrder.filterNot { it == "all" }
  }
  val pullUpState = rememberPullUpLoadMoreState(
    hasMore = uiState.hasMore,
    isLoadingMore = isLoadingMore,
    loadMoreError = loadMoreError,
    hasItems = tracks.isNotEmpty(),
    enabled = !isRefreshing && !isLoading,
    onLoadMore = { vm.loadMore() },
  )
  LaunchedEffect(selectedSource, selectedBoard?.id) {
    pullUpState.reset()
  }

  val compactHeader = rememberCompactLandscape()
  val playAllButton: @Composable () -> Unit = {
    ExpressiveButton(
      text = stringResource(R.string.play_all),
      icon = Icons.Rounded.PlayArrow,
      variant = ExpressiveButtonVariant.Tonal,
      size = ExpressiveButtonSize.Sm,
      onClick = { onPlayTrack(tracks.first(), tracks) },
      modifier = Modifier.testTag("leaderboard_play_all"),
    )
  }

  Column(modifier = modifier.fillMaxSize()) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      SourceSelectorRow(
        sources = platformSources,
        selectedSource = selectedSource,
        onSelect = { src -> vm.selectSource(src) },
        onReorderSources = { next ->
          AppGraph.settingsRepository.update {
            it.copy(sourceOrder = SettingsRepository.mergePlatformSourceOrder(it.sourceOrder, next))
          }
        },
        contentPadding = PaddingValues(horizontal = HomeHeaderMetrics.HorizontalPadding),
        modifier = Modifier
          .weight(1f)
          .height(HomeHeaderMetrics.PrimaryRowHeight),
      )
      if (compactHeader && tracks.isNotEmpty()) {
        Box(modifier = Modifier.padding(start = 8.dp, end = HomeHeaderMetrics.HorizontalPadding)) {
          playAllButton()
        }
      }
    }
    Spacer(Modifier.height(HomeHeaderMetrics.RowGap))
    LazyRow(
      contentPadding = PaddingValues(horizontal = HomeHeaderMetrics.HorizontalPadding),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .height(HomeHeaderMetrics.SecondaryRowHeight),
    ) {
      itemsIndexed(boards, key = { idx, board -> "${board.id}_$idx" }) { _, board ->
        TagChip(
          label = board.name,
          selected = selectedBoard?.id == board.id,
          onClick = { vm.selectBoard(board) },
        )
      }
    }

    Spacer(Modifier.height(HomeHeaderMetrics.HeaderBottomGap))

    if (tracks.isNotEmpty() && !compactHeader) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(HomeHeaderMetrics.SecondaryRowHeight)
          .padding(horizontal = HomeHeaderMetrics.HorizontalPadding),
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
        playAllButton()
      }
      Spacer(Modifier.height(HomeHeaderMetrics.HeaderBottomGap))
    }

    XmusicPullToRefreshBox(
      isRefreshing = isRefreshing,
      onRefresh = { vm.refresh() },
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
    ) {
      when {
        isLoading && tracks.isEmpty() -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            XmusicLoadingIndicator(size = 48.dp, contained = true)
          }
        }

        errorMsg != null && tracks.isEmpty() -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Text(errorMsg.orEmpty(), color = scheme.error, fontSize = 13.sp)
              Spacer(Modifier.height(XmusicSpacing.xs))
              ExpressiveButton(
                text = stringResource(R.string.common_retry),
                onClick = { vm.retry() },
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
            LazyColumn(
              modifier = Modifier
                .fillMaxSize()
                .testTag("leaderboard_list")
                .padding(horizontal = XmusicSpacing.xs),
              contentPadding = PaddingValues(bottom = XmusicSpacing.md + bottomInset),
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
              if (tracks.isNotEmpty()) {
                item(key = "pull_load_more_leaderboard") {
                  PullUpLoadMoreFooter(
                    state = pullUpState,
                    onRetry = { vm.loadMore() },
                    footerTestTag = "leaderboard_pull_load_more_footer",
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
