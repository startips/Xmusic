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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
import cn.toside.music.mobile.ui.components.list.SourceSelectorRow
import cn.toside.music.mobile.ui.components.list.TrackListItem
import cn.toside.music.mobile.ui.components.list.sourceDisplayNameRes
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
  currentTrackId: String?,
  favoriteIds: Set<String>,
  onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val scope = rememberCoroutineScope()
  val keyboard = LocalSoftwareKeyboardController.current

  val sourceChoices = remember { listOf("all") + AppGraph.musicSdkRegistry.orderedSources }
  var selectedSource by rememberSaveable { mutableStateOf("all") }
  var query by rememberSaveable { mutableStateOf("") }
  var submittedQuery by rememberSaveable { mutableStateOf("") }
  var hotWords by remember { mutableStateOf<List<String>>(emptyList()) }
  var results by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
  var page by remember { mutableIntStateOf(1) }
  var hasMore by remember { mutableStateOf(false) }
  var isLoading by remember { mutableStateOf(false) }
  var errorMsg by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(selectedSource) {
    val target = if (selectedSource == "all") "wy" else selectedSource
    val fetched = try {
      AppGraph.musicSdkRegistry.get(target)?.getHotSearch().orEmpty()
    } catch (_: Exception) {
      emptyList()
    }
    hotWords = fetched.ifEmpty {
      try {
        AppGraph.wySdk.getHotSearch()
      } catch (_: Exception) {
        emptyList()
      }
    }
  }

  fun performSearch(keyword: String, targetPage: Int, targetSource: String = selectedSource) {
    val clean = keyword.trim()
    if (clean.isEmpty()) return
    keyboard?.hide()
    submittedQuery = clean
    isLoading = true
    errorMsg = null
    scope.launch {
      try {
        val res = if (targetSource == "all") {
          AppGraph.musicSdkRegistry.searchAggregated(clean, page = targetPage)
        } else {
          AppGraph.musicSdkRegistry.get(targetSource)?.searchMusic(clean, page = targetPage)
            ?: AppGraph.wySdk.searchMusic(clean, page = targetPage)
        }
        if (targetSource == selectedSource) {
          results = if (targetPage == 1) res.list else results + res.list
          page = targetPage
          hasMore = targetPage < res.allPage && res.list.isNotEmpty()
        }
      } catch (e: Exception) {
        if (targetSource == selectedSource) {
          errorMsg = e.message ?: "Search failed"
        }
      } finally {
        if (targetSource == selectedSource) {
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
    // Pill Search Input
    Row(
      modifier = Modifier
        .fillMaxWidth()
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
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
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
            fontSize = 14.5.sp,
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

    Spacer(Modifier.height(6.dp))
    SourceSelectorRow(
      sources = sourceChoices,
      selectedSource = selectedSource,
      onSelect = { src ->
        selectedSource = src
        if (submittedQuery.isNotBlank()) {
          performSearch(submittedQuery, 1, src)
        } else if (query.isNotBlank()) {
          performSearch(query, 1, src)
        }
      },
      modifier = Modifier.fillMaxWidth(),
      contentPadding = PaddingValues(horizontal = 0.dp),
    )
    Spacer(Modifier.height(XmusicSpacing.xs))

    when {
      submittedQuery.isEmpty() -> {
        LazyColumn(
          modifier = Modifier
            .fillMaxSize()
            .testTag("search_results_list"),
          contentPadding = PaddingValues(bottom = XmusicSpacing.md),
        ) {
          if (hotWords.isNotEmpty()) {
            item(key = "hot_title") {
              Text(
                text = stringResource(R.string.search_hot_search),
                color = scheme.onSurfaceVariant,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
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
                      fontSize = 13.sp,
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

      isLoading && results.isEmpty() -> {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          CircularProgressIndicator(color = scheme.primary)
        }
      }

      errorMsg != null && results.isEmpty() -> {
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

      results.isEmpty() -> {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Text(
            text = stringResource(R.string.no_item),
            color = scheme.onSurfaceVariant,
            fontSize = 14.sp,
          )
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
}
