package com.startips.xmusic.ui.screen.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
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
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.ui.components.list.SourceSelectorRow
import com.startips.xmusic.ui.components.list.TrackListItem
import com.startips.xmusic.ui.components.list.sourceDisplayNameRes
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveChip
import com.startips.xmusic.ui.components.m3e.PullUpLoadMoreBox
import com.startips.xmusic.ui.components.m3e.PullUpLoadMoreFooter
import com.startips.xmusic.ui.components.m3e.XmusicFrostedSurface
import com.startips.xmusic.ui.components.m3e.XmusicGlass
import com.startips.xmusic.ui.components.m3e.XmusicLoadingIndicator
import com.startips.xmusic.ui.components.m3e.rememberBouncyClickState
import com.startips.xmusic.ui.components.m3e.rememberPullUpLoadMoreState
import com.startips.xmusic.ui.theme.HomeHeaderMetrics
import com.startips.xmusic.ui.theme.LocalHomeBottomInset
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.core.util.HapticType
import coil3.compose.AsyncImage
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import java.util.Locale
import com.startips.xmusic.ui.components.m3e.LocalContentActive

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
  currentTrackId: String?,
  favoriteIds: Set<String>,
  onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
  onToggleFavorite: (MusicTrack) -> Unit,
  onOpenTrackActions: (MusicTrack) -> Unit,
  collectedSourceListKeys: Set<String> = emptySet(),
  onCollectPlaylist: ((SongListItem, List<MusicTrack>, Boolean) -> Unit)? = null,
  modifier: Modifier = Modifier,
  vm: SearchViewModel = viewModel(),
) {
  val scheme = MaterialTheme.colorScheme
  val keyboard = LocalSoftwareKeyboardController.current
  val focusManager = LocalFocusManager.current
  val uiState by vm.uiState.collectAsStateWithLifecycle()
  val settings by AppGraph.settingsRepository.settings.collectAsStateWithLifecycle()
  val searchHistory by AppGraph.searchHistoryRepository.history.collectAsStateWithLifecycle()

  val sourceChoices = settings.sourceOrder
  var lastSubmitAtMs by remember { mutableLongStateOf(0L) }
  var inputFocused by remember { mutableStateOf(false) }
  val inputInteractionSource = remember { MutableInteractionSource() }

  LaunchedEffect(inputInteractionSource) {
    inputInteractionSource.interactions.collect { interaction ->
      if (interaction is PressInteraction.Release) {
        vm.onSearchInputFocused()
      }
    }
  }

  val selectedSource = uiState.selectedSource
  val searchMode = uiState.searchMode
  val query = uiState.query
  val submittedQuery = uiState.submittedQuery
  val hotWords = uiState.hotWords
  val searchTips = uiState.searchTips
  val showTipsOverlay = uiState.showSearchTips && searchTips.isNotEmpty()
  val results = uiState.results
  val playlistResults = uiState.playlistResults
  val page = uiState.page
  val hasMore = uiState.hasMore
  val isLoading = uiState.isLoading
  val isLoadingMore = uiState.isLoadingMore
  val errorMsg = uiState.errorMsg
  val loadMoreError = uiState.loadMoreError

  val tipsHazeState = remember { HazeState() }
  val realtimeBlur = XmusicGlass.isRealtimeBlurEnabled()
  val underlyingContentAlpha by animateFloatAsState(
    targetValue = if (showTipsOverlay) 0f else 1f,
    animationSpec = tween(durationMillis = if (showTipsOverlay) 140 else 180),
    label = "searchUnderlyingAlpha",
  )

  BackHandler(enabled = showTipsOverlay) {
    keyboard?.hide()
    focusManager.clearFocus()
    vm.dismissSearchTips()
  }

  val playlistPullUpState = rememberPullUpLoadMoreState(
    hasMore = hasMore,
    isLoadingMore = isLoadingMore,
    loadMoreError = loadMoreError,
    hasItems = playlistResults.isNotEmpty(),
    enabled = !isLoading,
    onLoadMore = { vm.loadNextPage() },
  )
  val trackPullUpState = rememberPullUpLoadMoreState(
    hasMore = hasMore,
    isLoadingMore = isLoadingMore,
    loadMoreError = loadMoreError,
    hasItems = results.isNotEmpty(),
    enabled = !isLoading,
    onLoadMore = { vm.loadNextPage() },
  )
  LaunchedEffect(submittedQuery, selectedSource, searchMode) {
    playlistPullUpState.reset()
    trackPullUpState.reset()
  }

  fun submit(keyword: String, targetPage: Int = 1) {
    val clean = keyword.trim()
    if (clean.isEmpty()) return
    keyboard?.hide()
    focusManager.clearFocus()
    vm.submitSearch(clean, targetPage)
  }

  val contentActive = LocalContentActive.current
  LaunchedEffect(contentActive) {
    if (contentActive) vm.reloadIfEmptyAfterRestore()
  }

  Column(
    modifier = modifier
      .fillMaxSize(),
  ) {
    // Pill Search Input + Compact Inline Song/Playlist Toggle
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = HomeHeaderMetrics.HorizontalPadding)
        .height(HomeHeaderMetrics.PrimaryRowHeight),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier
          .weight(1f)
          .height(HomeHeaderMetrics.PrimaryRowHeight)
          .clip(CircleShape)
          .background(XmusicGlass.cardContainerHigh())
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
            .clickable { submit(query, 1) }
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
            onValueChange = { vm.onQueryChange(it) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
              color = scheme.onSurface,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
            ),
            cursorBrush = SolidColor(scheme.primary),
            interactionSource = inputInteractionSource,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
              onSearch = {
                val now = System.currentTimeMillis()
                if (now - lastSubmitAtMs > 250L) {
                  lastSubmitAtMs = now
                  submit(query, 1)
                }
              },
            ),
            modifier = Modifier
              .fillMaxWidth()
              .onFocusChanged { state ->
                val focused = state.isFocused
                if (focused && !inputFocused) {
                  vm.onSearchInputFocused()
                }
                inputFocused = focused
              }
              .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown && (it.key == Key.Enter || it.key == Key.NumPadEnter)) {
                  val now = System.currentTimeMillis()
                  if (now - lastSubmitAtMs > 250L) {
                    lastSubmitAtMs = now
                    submit(query, 1)
                  }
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
            onClick = { vm.clearSearch() },
            modifier = Modifier
              .size(32.dp)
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

      ExpressiveChip(
        label = stringResource(if (searchMode == SearchMode.MUSIC) R.string.search_type_music else R.string.search_type_songlist),
        selected = searchMode == SearchMode.SONGLIST,
        leadingIcon = if (searchMode == SearchMode.MUSIC) Icons.Rounded.MusicNote else Icons.Rounded.Album,
        height = HomeHeaderMetrics.PrimaryRowHeight,
        horizontalPadding = 12.dp,
        fontSize = 13.5.sp,
        onClick = {
          val nextMode = if (searchMode == SearchMode.MUSIC) SearchMode.SONGLIST else SearchMode.MUSIC
          vm.selectMode(nextMode)
          if (submittedQuery.isBlank() && query.isNotBlank()) {
            submit(query, 1)
          }
        },
        modifier = Modifier.testTag("search_mode_toggle"),
      )
    }

    Box(
      modifier = Modifier
        .weight(1f)
        .fillMaxWidth(),
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .graphicsLayer { alpha = underlyingContentAlpha }
          .then(if (realtimeBlur && showTipsOverlay) Modifier.hazeSource(state = tipsHazeState) else Modifier),
      ) {
        Spacer(Modifier.height(HomeHeaderMetrics.RowGap))
        SourceSelectorRow(
          sources = sourceChoices,
          selectedSource = selectedSource,
          onSelect = { src ->
            vm.selectSource(src)
            if (submittedQuery.isBlank() && query.isNotBlank()) {
              submit(query, 1)
            }
          },
          onReorderSources = { next ->
            AppGraph.settingsRepository.update {
              it.copy(sourceOrder = SettingsRepository.normalizeSourceOrder(next))
            }
          },
          modifier = Modifier
            .fillMaxWidth()
            .height(HomeHeaderMetrics.SecondaryRowHeight),
          contentPadding = PaddingValues(horizontal = HomeHeaderMetrics.HorizontalPadding),
        )
        Spacer(Modifier.height(HomeHeaderMetrics.HeaderBottomGap))

        val bottomInset = LocalHomeBottomInset.current
        val activeListEmpty = if (searchMode == SearchMode.MUSIC) results.isEmpty() else playlistResults.isEmpty()
        when {
      submittedQuery.isEmpty() -> {
        LazyColumn(
          modifier = Modifier
            .fillMaxSize()
            .testTag("search_results_list"),
          contentPadding = PaddingValues(
            start = HomeHeaderMetrics.HorizontalPadding,
            end = HomeHeaderMetrics.HorizontalPadding,
            bottom = XmusicSpacing.md + bottomInset,
          ),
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
                  ExpressiveChip(
                    label = word,
                    selected = false,
                    height = 32.dp,
                    horizontalPadding = 11.dp,
                    unselectedContainerColor = XmusicGlass.cardContainerHigh(),
                    unselectedContentColor = scheme.onSurface,
                    onClick = { submit(word, 1) },
                    modifier = Modifier.testTag("search_history_$idx"),
                  )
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
                  ExpressiveChip(
                    label = word,
                    selected = false,
                    height = 32.dp,
                    horizontalPadding = 11.dp,
                    unselectedContainerColor = XmusicGlass.chipContainer(),
                    unselectedContentColor = scheme.onSurface,
                    onClick = { submit(word, 1) },
                    modifier = Modifier.testTag("search_hot_word_$idx"),
                  )
                }
              }
            }
          }
        }
      }

      isLoading && activeListEmpty -> {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          XmusicLoadingIndicator(size = 48.dp, contained = true)
        }
      }

      errorMsg != null && activeListEmpty -> {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          Column(
            modifier = Modifier.padding(horizontal = HomeHeaderMetrics.HorizontalPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Text(
              text = errorMsg.orEmpty(),
              color = scheme.error,
              fontSize = 13.sp,
              modifier = Modifier.padding(bottom = XmusicSpacing.sm),
            )
            ExpressiveButton(
              text = stringResource(R.string.common_retry),
              onClick = { submit(submittedQuery, 1) },
              size = ExpressiveButtonSize.Sm,
            )
          }
        }
      }

      activeListEmpty -> {
        Box(
          modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = HomeHeaderMetrics.HorizontalPadding),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = stringResource(R.string.no_item),
            color = scheme.onSurfaceVariant,
            fontSize = 14.sp,
          )
        }
      }

      searchMode == SearchMode.SONGLIST -> {
        PullUpLoadMoreBox(
          state = playlistPullUpState,
          modifier = Modifier.fillMaxSize(),
        ) {
          LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 148.dp),
            contentPadding = PaddingValues(
              start = HomeHeaderMetrics.HorizontalPadding,
              end = HomeHeaderMetrics.HorizontalPadding,
              bottom = XmusicSpacing.md + bottomInset,
            ),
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
            val cardInteraction = remember(item.id, index) { MutableInteractionSource() }
            val cardPressed by cardInteraction.collectIsPressedAsState()
            val cardBouncy = rememberBouncyClickState(dipScale = 0.91f, dipMs = 62, dampingRatio = 0.36f, stiffness = 430f)
            val cardHaptics = LocalXmusicHaptics.current
            var coverLoaded by remember(item.img) { mutableStateOf(false) }
            val cardScale by animateFloatAsState(
              targetValue = if (cardPressed) 0.96f else 1f,
              animationSpec = if (cardPressed) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
              label = "searchCardScale",
            )
            val coverScrim by animateColorAsState(
              targetValue = if (cardPressed) Color.Black.copy(alpha = 0.08f) else Color.Transparent,
              label = "searchCardScrim",
            )
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .testTag("songlist_card_$index")
                .graphicsLayer {
                  val s = cardScale * cardBouncy.scale
                  scaleX = s
                  scaleY = s
                }
                .clip(RoundedCornerShape(XmusicRadius.md))
                .clickable(
                  interactionSource = cardInteraction,
                  indication = null,
                ) {
                  if (cardBouncy.isPending) return@clickable
                  cardHaptics.perform(HapticType.TICK)
                  cardBouncy.trigger(140L) { vm.openPlaylistDetail(item) }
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
          if (playlistResults.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "pull_load_more_playlists") {
              PullUpLoadMoreFooter(
                state = playlistPullUpState,
                onRetry = { vm.loadNextPage() },
                footerTestTag = "search_playlists_pull_load_more_footer",
              )
            }
          }
        }
        }
      }

      else -> {
        PullUpLoadMoreBox(
          state = trackPullUpState,
          modifier = Modifier.fillMaxSize(),
        ) {
          LazyColumn(
            modifier = Modifier
              .fillMaxSize()
              .testTag("search_results_list"),
            contentPadding = PaddingValues(
              start = HomeHeaderMetrics.HorizontalPadding,
              end = HomeHeaderMetrics.HorizontalPadding,
              bottom = XmusicSpacing.md + bottomInset,
            ),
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
            if (results.isNotEmpty()) {
              item(key = "pull_load_more_tracks") {
                PullUpLoadMoreFooter(
                  state = trackPullUpState,
                  onRetry = { vm.loadNextPage() },
                  footerTestTag = "search_tracks_pull_load_more_footer",
                )
              }
            }
          }
        }
      }
        }
      }

      val bottomInsetForTips = LocalHomeBottomInset.current
      SearchTipsOverlay(
        visible = showTipsOverlay,
        tips = searchTips,
        query = query,
        hazeState = tipsHazeState,
        bottomClearance = bottomInsetForTips,
        onSelectTip = { tip -> submit(tip, 1) },
        onDismiss = {
          keyboard?.hide()
          focusManager.clearFocus()
          vm.dismissSearchTips()
        },
        modifier = Modifier.fillMaxSize(),
      )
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

@Composable
private fun SearchTipsOverlay(
  visible: Boolean,
  tips: List<String>,
  query: String,
  hazeState: HazeState,
  bottomClearance: androidx.compose.ui.unit.Dp,
  onSelectTip: (String) -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val density = LocalDensity.current
  val dismissInteraction = remember { MutableInteractionSource() }
  var lastNonEmptyTips by remember { mutableStateOf(tips) }
  val renderedTips = tips.ifEmpty { lastNonEmptyTips }
  SideEffect {
    if (tips.isNotEmpty() && lastNonEmptyTips != tips) {
      lastNonEmptyTips = tips
    }
  }

  AnimatedVisibility(
    visible = visible,
    enter = fadeIn(tween(160)) + slideInVertically(
      animationSpec = XmusicMotion.spatialSmooth(),
      initialOffsetY = { -it / 10 },
    ),
    exit = fadeOut(tween(120)) + slideOutVertically(
      animationSpec = tween(130),
      targetOffsetY = { -it / 12 },
    ),
    modifier = modifier,
  ) {
    val imeBottomDp = with(density) { WindowInsets.ime.getBottom(density).toDp() }
    val effectiveBottomInset = if (imeBottomDp > 0.dp) imeBottomDp else bottomClearance

    BoxWithConstraints(
      modifier = Modifier
        .fillMaxSize()
        .testTag("search_tips_overlay"),
    ) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .clickable(
            interactionSource = dismissInteraction,
            indication = null,
            onClick = onDismiss,
          )
          .testTag("search_tips_backdrop"),
      )

      val aboveBottomSpace = (maxHeight - effectiveBottomInset - 14.dp).coerceAtLeast(0.dp)
      val compactHeight = aboveBottomSpace < 140.dp
      val maxCardHeight = when {
        aboveBottomSpace >= 140.dp -> (aboveBottomSpace * 0.92f).coerceAtMost(420.dp)
        else -> (maxHeight - 16.dp).coerceAtLeast(120.dp).coerceAtMost(240.dp)
      }
      val rowVerticalPadding = if (compactHeight) 8.dp else 11.dp

      XmusicFrostedSurface(
        shape = RoundedCornerShape(XmusicRadius.lg),
        tintColor = XmusicGlass.dialogContainer(),
        fallbackColor = XmusicGlass.dialogContainer(),
        hazeState = hazeState,
        blurRadius = XmusicGlass.DefaultBlurRadius,
        shadowElevation = 6.dp,
        modifier = Modifier
          .fillMaxWidth()
          .padding(
            start = HomeHeaderMetrics.HorizontalPadding,
            end = HomeHeaderMetrics.HorizontalPadding,
            top = 8.dp,
            bottom = 8.dp,
          )
          .heightIn(max = maxCardHeight)
          .testTag("search_tips_card"),
      ) {
        LazyColumn(
          modifier = Modifier.fillMaxWidth(),
          contentPadding = PaddingValues(vertical = 4.dp),
        ) {
          itemsIndexed(
            items = renderedTips,
            key = { index, item -> "${index}_$item" },
          ) { index, tip ->
            val highlighted = remember(tip, query, scheme.primary) {
              buildHighlightedSuggestionText(
                suggestion = tip,
                query = query,
                highlightColor = scheme.primary,
              )
            }
            Column(modifier = Modifier.fillMaxWidth()) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable { onSelectTip(tip) }
                  .padding(horizontal = 14.dp, vertical = rowVerticalPadding)
                  .testTag("search_tip_$index"),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Icon(
                  imageVector = Icons.Rounded.Search,
                  contentDescription = null,
                  tint = scheme.onSurfaceVariant.copy(alpha = 0.72f),
                  modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                  text = highlighted,
                  color = scheme.onSurface,
                  style = MaterialTheme.typography.bodyMedium,
                  fontSize = 14.5.sp,
                  fontWeight = FontWeight.Normal,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
              }
              if (index < renderedTips.lastIndex) {
                HorizontalDivider(
                  thickness = 0.5.dp,
                  color = scheme.outlineVariant.copy(alpha = 0.28f),
                  modifier = Modifier.padding(start = 43.dp, end = 14.dp),
                )
              }
            }
          }
        }
      }
    }
  }
}

private val SEARCH_TOKEN_SPLIT_REGEX = Regex("\\s+")

internal fun buildHighlightedSuggestionText(
  suggestion: String,
  query: String,
  highlightColor: Color,
): AnnotatedString {
  val cleanQuery = query.trim()
  if (suggestion.isEmpty() || cleanQuery.isEmpty()) {
    return AnnotatedString(suggestion)
  }
  val lowerSuggestion = suggestion.lowercase(Locale.ROOT)
  val ranges = ArrayList<IntRange>()

  val wholeLower = cleanQuery.lowercase(Locale.ROOT)
  var searchFrom = 0
  while (searchFrom < lowerSuggestion.length) {
    val idx = lowerSuggestion.indexOf(wholeLower, startIndex = searchFrom)
    if (idx < 0) break
    ranges.add(idx until (idx + wholeLower.length))
    searchFrom = idx + wholeLower.length
  }

  if (ranges.isEmpty()) {
    val tokens = cleanQuery.split(SEARCH_TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }.distinctBy { it.lowercase(Locale.ROOT) }
    for (token in tokens) {
      val tokenLower = token.lowercase(Locale.ROOT)
      var from = 0
      while (from < lowerSuggestion.length) {
        val idx = lowerSuggestion.indexOf(tokenLower, startIndex = from)
        if (idx < 0) break
        ranges.add(idx until (idx + tokenLower.length))
        from = idx + tokenLower.length
      }
    }
  }

  if (ranges.isEmpty()) return AnnotatedString(suggestion)

  ranges.sortBy { it.first }
  val merged = ArrayList<IntRange>(ranges.size)
  for (r in ranges) {
    val last = merged.lastOrNull()
    if (last != null && r.first <= last.last + 1) {
      merged[merged.lastIndex] = last.first..maxOf(last.last, r.last)
    } else {
      merged.add(r)
    }
  }

  return buildAnnotatedString {
    append(suggestion)
    val style = SpanStyle(color = highlightColor, fontWeight = FontWeight.SemiBold)
    for (r in merged) {
      val start = r.first.coerceIn(0, suggestion.length)
      val end = (r.last + 1).coerceIn(start, suggestion.length)
      if (start < end) {
        addStyle(style, start, end)
      }
    }
  }
}
