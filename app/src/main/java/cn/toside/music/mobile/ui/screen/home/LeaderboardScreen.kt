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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import cn.toside.music.mobile.ui.components.list.TrackListItem
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import kotlinx.coroutines.launch

@Composable
fun LeaderboardScreen(
  currentTrackId: String?,
  favoriteIds: Set<String>,
  onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val scope = rememberCoroutineScope()

  var boards by remember { mutableStateOf<List<LeaderboardItem>>(emptyList()) }
  var selectedBoard by remember { mutableStateOf<LeaderboardItem?>(null) }
  var tracks by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
  var isLoading by remember { mutableStateOf(false) }
  var errorMsg by remember { mutableStateOf<String?>(null) }

  fun loadBoard(board: LeaderboardItem) {
    selectedBoard = board
    isLoading = true
    errorMsg = null
    scope.launch {
      try {
        tracks = AppGraph.wySdk.getLeaderboardDetail(board.bangId, page = 1).list
      } catch (e: Exception) {
        errorMsg = e.message ?: "Failed to load chart"
      } finally {
        isLoading = false
      }
    }
  }

  LaunchedEffect(Unit) {
    val list = AppGraph.wySdk.getLeaderboards()
    boards = list
    list.firstOrNull()?.let { loadBoard(it) }
  }

  Column(modifier = modifier.fillMaxSize()) {
    LazyRow(
      contentPadding = PaddingValues(horizontal = XmusicSpacing.md),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier.fillMaxWidth(),
    ) {
      items(boards, key = { it.id }) { board ->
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
          fontSize = 12.sp,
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

    when {
      isLoading -> {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          CircularProgressIndicator(color = scheme.primary)
        }
      }

      errorMsg != null -> {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(errorMsg.orEmpty(), color = scheme.error, fontSize = 13.sp)
            Spacer(Modifier.height(XmusicSpacing.xs))
            ExpressiveButton(
              text = stringResource(R.string.lyric__retry),
              onClick = { selectedBoard?.let { loadBoard(it) } },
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
            )
          }
        }
      }
    }
  }
}
