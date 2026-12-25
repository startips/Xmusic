package com.startips.xmusic.ui.screen.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.musicsdk.common.LeaderboardItem
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.storage.BrowseCacheRepository
import com.startips.xmusic.data.storage.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class LeaderboardUiState(
  val selectedSource: String = "wy",
  val boards: List<LeaderboardItem> = emptyList(),
  val selectedBoard: LeaderboardItem? = null,
  val tracks: List<MusicTrack> = emptyList(),
  val page: Int = 1,
  val hasMore: Boolean = false,
  val isLoading: Boolean = false,
  val isLoadingMore: Boolean = false,
  val isRefreshing: Boolean = false,
  val errorMsg: String? = null,
  val loadMoreError: String? = null,
)

class LeaderboardViewModel internal constructor(
  private val browseCacheProvider: () -> BrowseCacheRepository?,
  autoLoad: Boolean,
  private val settingsRepositoryProvider: () -> SettingsRepository? = { null },
) : ViewModel() {

  constructor() : this(
    browseCacheProvider = { AppGraph.browseCacheRepository },
    autoLoad = true,
    settingsRepositoryProvider = { AppGraph.settingsRepository },
  )

  private val _uiState: MutableStateFlow<LeaderboardUiState>
  val uiState: StateFlow<LeaderboardUiState>

  private var boardsJob: Job? = null
  private var boardTracksJob: Job? = null

  init {
    val cache = runCatching { browseCacheProvider() }.getOrNull()
    val saved = runCatching { settingsRepositoryProvider()?.settings?.value }.getOrNull()
    val initSource = saved?.leaderboardSource?.takeIf { it in SettingsRepository.PLATFORM_SOURCE_IDS }
      ?: cache?.lastLeaderboardSource
      ?: "wy"
    val initBoards = cache?.peekLeaderboards(initSource)?.value.orEmpty()
    val savedId = saved?.leaderboardIdBySource?.get(initSource) ?: cache?.getLastLeaderboardId(initSource)
    cache?.lastLeaderboardSource = initSource
    if (!savedId.isNullOrBlank()) cache?.setLastLeaderboardId(initSource, savedId)
    val initBoard = initBoards.firstOrNull { it.id == savedId } ?: initBoards.firstOrNull()
    val initDetail = initBoard?.let { cache?.peekLeaderboardDetail(initSource, it.bangId)?.value }
    val initTracks = initDetail?.list.orEmpty()
    val initHasMore = initDetail?.let { detailHasMoreFor(it) } ?: false
    _uiState = MutableStateFlow(
      LeaderboardUiState(
        selectedSource = initSource,
        boards = initBoards,
        selectedBoard = initBoard,
        tracks = initTracks,
        page = initDetail?.page ?: 1,
        hasMore = initHasMore,
      ),
    )
    uiState = _uiState.asStateFlow()
    if (autoLoad) {
      loadBoards(initSource, forceRefresh = false)
    }
  }

  fun selectSource(src: String) {
    if (src == _uiState.value.selectedSource) return
    runCatching { settingsRepositoryProvider()?.update { it.copy(leaderboardSource = src) } }
    _uiState.update { it.copy(selectedSource = src) }
    loadBoards(src, forceRefresh = false)
  }

  fun selectBoard(board: LeaderboardItem) {
    val curSource = _uiState.value.selectedSource
    runCatching {
      settingsRepositoryProvider()?.update {
        it.copy(leaderboardIdBySource = it.leaderboardIdBySource + (curSource to board.id))
      }
    }
    loadBoard(board, curSource, forceRefresh = false)
  }

  fun refresh() {
    val cur = _uiState.value
    val board = cur.selectedBoard
    if (board != null) {
      loadBoard(board, cur.selectedSource, forceRefresh = true)
    } else {
      loadBoards(cur.selectedSource, forceRefresh = true)
    }
  }

  fun retry() {
    val cur = _uiState.value
    val board = cur.selectedBoard
    if (board != null) {
      loadBoard(board, cur.selectedSource, forceRefresh = true)
    } else {
      loadBoards(cur.selectedSource, forceRefresh = true)
    }
  }

  private fun detailHasMoreFor(detail: com.startips.xmusic.data.musicsdk.common.LeaderboardDetailResult): Boolean =
    BrowseCacheRepository.computeDetailHasMore(
      loadedPage = detail.page,
      limit = detail.limit,
      total = detail.total,
      mergedCount = detail.list.size,
      lastPageCount = detail.list.size,
      addedCount = detail.list.size,
    )

  fun loadMore() {
    val cur = _uiState.value
    val board = cur.selectedBoard ?: return
    if (cur.isLoading || cur.isLoadingMore || cur.isRefreshing || !cur.hasMore) return
    val cache = runCatching { browseCacheProvider() }.getOrNull() ?: return
    val targetSource = cur.selectedSource
    val nextPage = cur.page + 1
    _uiState.update { it.copy(isLoadingMore = true, loadMoreError = null) }
    boardTracksJob?.cancel()
    boardTracksJob = viewModelScope.launch {
      try {
        val fetched = cache.fetchLeaderboardDetailPage(
          source = targetSource,
          bangId = board.bangId,
          page = nextPage,
          forceRefresh = false,
        )
        _uiState.update { state ->
          if (state.selectedSource == targetSource && state.selectedBoard?.bangId == board.bangId) {
            state.copy(
              tracks = fetched.data.list,
              page = fetched.data.page,
              hasMore = fetched.hasMore,
              isLoadingMore = false,
              loadMoreError = null,
            )
          } else state
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        _uiState.update { state ->
          if (state.selectedSource == targetSource && state.selectedBoard?.bangId == board.bangId) {
            state.copy(
              isLoadingMore = false,
              loadMoreError = e.message ?: "Failed to load more",
            )
          } else state
        }
      }
    }
  }

  fun loadBoard(
    board: LeaderboardItem,
    targetSource: String = _uiState.value.selectedSource,
    forceRefresh: Boolean = false,
  ) {
    val cache = runCatching { browseCacheProvider() }.getOrNull() ?: return
    cache.setLastLeaderboardId(targetSource, board.id)
    _uiState.update {
      it.copy(
        selectedBoard = board,
        errorMsg = null,
        loadMoreError = null,
        isLoadingMore = false,
        isRefreshing = forceRefresh,
      )
    }

    boardTracksJob?.cancel()
    if (!forceRefresh) {
      val memHit = cache.peekLeaderboardDetail(targetSource, board.bangId)
      if (memHit != null) {
        _uiState.update {
          it.copy(
            tracks = memHit.value.list,
            page = memHit.value.page,
            hasMore = detailHasMoreFor(memHit.value),
            isLoading = false,
            isLoadingMore = false,
            isRefreshing = false,
            loadMoreError = null,
          )
        }
        if (memHit.isFresh(BrowseCacheRepository.TTL_LIST_MS)) return
        boardTracksJob = viewModelScope.launch {
          try {
            val fresh = cache.fetchLeaderboardDetailPage(targetSource, board.bangId, page = 1, forceRefresh = true)
            _uiState.update { cur ->
              if (cur.selectedSource == targetSource && cur.selectedBoard?.bangId == board.bangId && fresh.data.list.isNotEmpty()) {
                cur.copy(tracks = fresh.data.list, page = fresh.data.page, hasMore = fresh.hasMore)
              } else cur
            }
          } catch (ce: CancellationException) {
            throw ce
          } catch (_: Exception) {
          }
        }
        return
      }
    }

    boardTracksJob = viewModelScope.launch {
      try {
        if (!forceRefresh) {
          val diskHit = cache.readCachedLeaderboardDetail(targetSource, board.bangId)
          if (diskHit != null) {
            _uiState.update { cur ->
              if (cur.selectedSource == targetSource && cur.selectedBoard?.bangId == board.bangId) {
                cur.copy(
                  tracks = diskHit.data.list,
                  page = diskHit.data.page,
                  hasMore = detailHasMoreFor(diskHit.data),
                  isLoading = false,
                  isRefreshing = false,
                )
              } else cur
            }
            if (!diskHit.isStale) return@launch
            val fresh = runCatching {
              cache.fetchLeaderboardDetailPage(targetSource, board.bangId, page = 1, forceRefresh = true)
            }.getOrNull()
            if (fresh != null && fresh.data.list.isNotEmpty()) {
              _uiState.update { cur ->
                if (cur.selectedSource == targetSource && cur.selectedBoard?.bangId == board.bangId) {
                  cur.copy(tracks = fresh.data.list, page = fresh.data.page, hasMore = fresh.hasMore)
                } else cur
              }
            }
            return@launch
          }
          _uiState.update { cur ->
            if (cur.selectedSource == targetSource && cur.selectedBoard?.bangId == board.bangId) {
              cur.copy(tracks = emptyList(), page = 1, hasMore = false, isLoading = true)
            } else cur
          }
        }

        val res = cache.fetchLeaderboardDetailPage(targetSource, board.bangId, page = 1, forceRefresh = forceRefresh)
        _uiState.update { cur ->
          if (cur.selectedSource == targetSource && cur.selectedBoard?.bangId == board.bangId) {
            cur.copy(
              tracks = if (res.data.list.isNotEmpty() || cur.tracks.isEmpty()) res.data.list else cur.tracks,
              page = res.data.page,
              hasMore = res.hasMore,
              isLoading = false,
              isLoadingMore = false,
              isRefreshing = false,
              loadMoreError = null,
            )
          } else cur
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        _uiState.update { cur ->
          if (cur.selectedSource == targetSource && cur.selectedBoard?.bangId == board.bangId) {
            cur.copy(
              errorMsg = if (cur.tracks.isEmpty()) e.message ?: "Failed to load chart" else cur.errorMsg,
              isLoading = false,
              isLoadingMore = false,
              isRefreshing = false,
            )
          } else cur
        }
      }
    }
  }

  fun loadBoards(src: String, forceRefresh: Boolean = false) {
    val cache = runCatching { browseCacheProvider() }.getOrNull() ?: return
    boardsJob?.cancel()
    boardTracksJob?.cancel()
    boardsJob = viewModelScope.launch {
      cache.lastLeaderboardSource = src
      _uiState.update {
        it.copy(
          errorMsg = null,
          loadMoreError = null,
          isLoadingMore = false,
          isRefreshing = forceRefresh,
        )
      }

      val resolvedSavedId = runCatching { settingsRepositoryProvider()?.settings?.value?.leaderboardIdBySource?.get(src) }.getOrNull()
        ?: cache.getLastLeaderboardId(src)

      if (!forceRefresh) {
        val memBoards = cache.peekLeaderboards(src)
        if (memBoards != null) {
          val list = memBoards.value
          val target = list.firstOrNull { it.id == resolvedSavedId } ?: list.firstOrNull()
          _uiState.update { it.copy(boards = list) }
          if (target != null) {
            loadBoard(target, src, forceRefresh = false)
          } else {
            _uiState.update { it.copy(selectedBoard = null, tracks = emptyList(), isLoading = false, isRefreshing = false) }
          }
          if (!memBoards.isFresh(BrowseCacheRepository.TTL_META_MS)) {
            launch {
              try {
                val fresh = cache.fetchLeaderboards(src, forceRefresh = true)
                if (_uiState.value.selectedSource == src && fresh.isNotEmpty()) {
                  _uiState.update { it.copy(boards = fresh) }
                }
              } catch (ce: CancellationException) {
                throw ce
              } catch (_: Exception) {
              }
            }
          }
          return@launch
        }

        val diskBoards = cache.readCachedLeaderboards(src)
        if (diskBoards != null) {
          if (_uiState.value.selectedSource == src) {
            val target = diskBoards.data.firstOrNull { it.id == resolvedSavedId } ?: diskBoards.data.firstOrNull()
            _uiState.update { it.copy(boards = diskBoards.data) }
            if (target != null) {
              loadBoard(target, src, forceRefresh = false)
            } else {
              _uiState.update { it.copy(selectedBoard = null, tracks = emptyList(), isLoading = false, isRefreshing = false) }
            }
            if (diskBoards.isStale) {
              launch {
                try {
                  val fresh = cache.fetchLeaderboards(src, forceRefresh = true)
                  if (_uiState.value.selectedSource == src && fresh.isNotEmpty()) {
                    _uiState.update { it.copy(boards = fresh) }
                  }
                } catch (ce: CancellationException) {
                  throw ce
                } catch (_: Exception) {
                }
              }
            }
          }
          return@launch
        }
      }

      if (forceRefresh) {
        _uiState.update { it.copy(isRefreshing = true) }
      } else {
        _uiState.update { it.copy(boards = emptyList(), selectedBoard = null, tracks = emptyList(), isLoading = true, isRefreshing = false) }
      }
      try {
        val list = cache.fetchLeaderboards(src, forceRefresh = forceRefresh)
        if (_uiState.value.selectedSource == src) {
          val target = list.firstOrNull { it.id == resolvedSavedId } ?: list.firstOrNull()
          _uiState.update { it.copy(boards = list) }
          if (target != null) {
            loadBoard(target, src, forceRefresh = forceRefresh)
          } else {
            _uiState.update { it.copy(isLoading = false, isRefreshing = false) }
          }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        if (_uiState.value.selectedSource == src) {
          _uiState.update {
            it.copy(
              errorMsg = e.message ?: "Failed to load charts",
              isLoading = false,
              isRefreshing = false,
            )
          }
        }
      }
    }
  }
}
