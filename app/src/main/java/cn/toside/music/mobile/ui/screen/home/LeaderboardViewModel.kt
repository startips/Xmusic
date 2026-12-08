package cn.toside.music.mobile.ui.screen.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.musicsdk.common.LeaderboardItem
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.storage.BrowseCacheRepository
import cn.toside.music.mobile.data.storage.SettingsRepository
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
  val isLoading: Boolean = false,
  val isRefreshing: Boolean = false,
  val errorMsg: String? = null,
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
    val initTracks = initBoard?.let { cache?.peekLeaderboardDetail(initSource, it.bangId)?.value?.list }.orEmpty()
    _uiState = MutableStateFlow(
      LeaderboardUiState(
        selectedSource = initSource,
        boards = initBoards,
        selectedBoard = initBoard,
        tracks = initTracks,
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

  fun loadBoard(
    board: LeaderboardItem,
    targetSource: String = _uiState.value.selectedSource,
    forceRefresh: Boolean = false,
  ) {
    val cache = runCatching { browseCacheProvider() }.getOrNull() ?: return
    cache.setLastLeaderboardId(targetSource, board.id)
    _uiState.update { it.copy(selectedBoard = board, errorMsg = null) }

    boardTracksJob?.cancel()
    if (!forceRefresh) {
      val memHit = cache.peekLeaderboardDetail(targetSource, board.bangId)
      if (memHit != null) {
        _uiState.update {
          it.copy(
            tracks = memHit.value.list,
            isLoading = false,
            isRefreshing = false,
          )
        }
        if (memHit.isFresh(BrowseCacheRepository.TTL_LIST_MS)) return
        boardTracksJob = viewModelScope.launch {
          try {
            val fresh = cache.fetchLeaderboardDetail(targetSource, board.bangId, forceRefresh = true)
            _uiState.update { cur ->
              if (cur.selectedSource == targetSource && cur.selectedBoard?.bangId == board.bangId && fresh.list.isNotEmpty()) {
                cur.copy(tracks = fresh.list)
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

    if (forceRefresh) {
      _uiState.update { it.copy(isRefreshing = true) }
    }

    boardTracksJob = viewModelScope.launch {
      try {
        if (!forceRefresh) {
          val diskHit = cache.readCachedLeaderboardDetail(targetSource, board.bangId)
          if (diskHit != null) {
            _uiState.update { cur ->
              if (cur.selectedSource == targetSource && cur.selectedBoard?.bangId == board.bangId) {
                cur.copy(tracks = diskHit.data.list, isLoading = false)
              } else cur
            }
            if (!diskHit.isStale) return@launch
            val fresh = runCatching { cache.fetchLeaderboardDetail(targetSource, board.bangId, forceRefresh = true) }.getOrNull()
            if (fresh != null && fresh.list.isNotEmpty()) {
              _uiState.update { cur ->
                if (cur.selectedSource == targetSource && cur.selectedBoard?.bangId == board.bangId) {
                  cur.copy(tracks = fresh.list)
                } else cur
              }
            }
            return@launch
          }
          _uiState.update { cur ->
            if (cur.selectedSource == targetSource && cur.selectedBoard?.bangId == board.bangId) {
              cur.copy(tracks = emptyList(), isLoading = true)
            } else cur
          }
        }

        val res = cache.fetchLeaderboardDetail(targetSource, board.bangId, forceRefresh = forceRefresh).list
        _uiState.update { cur ->
          if (cur.selectedSource == targetSource && cur.selectedBoard?.bangId == board.bangId) {
            cur.copy(
              tracks = if (res.isNotEmpty() || cur.tracks.isEmpty()) res else cur.tracks,
              isLoading = false,
              isRefreshing = false,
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
      _uiState.update { it.copy(errorMsg = null) }

      if (!forceRefresh) {
        val memBoards = cache.peekLeaderboards(src)
        if (memBoards != null) {
          val list = memBoards.value
          val savedId = cache.getLastLeaderboardId(src)
          val target = list.firstOrNull { it.id == savedId } ?: list.firstOrNull()
          _uiState.update { it.copy(boards = list) }
          if (target != null) {
            loadBoard(target, src, forceRefresh = false)
          } else {
            _uiState.update { it.copy(selectedBoard = null, tracks = emptyList(), isLoading = false) }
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
            val savedId = cache.getLastLeaderboardId(src)
            val target = diskBoards.data.firstOrNull { it.id == savedId } ?: diskBoards.data.firstOrNull()
            _uiState.update { it.copy(boards = diskBoards.data) }
            if (target != null) {
              loadBoard(target, src, forceRefresh = false)
            } else {
              _uiState.update { it.copy(selectedBoard = null, tracks = emptyList(), isLoading = false) }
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
        _uiState.update { it.copy(boards = emptyList(), selectedBoard = null, tracks = emptyList(), isLoading = true) }
      }
      try {
        val list = cache.fetchLeaderboards(src, forceRefresh = forceRefresh)
        if (_uiState.value.selectedSource == src) {
          val savedId = cache.getLastLeaderboardId(src)
          val target = list.firstOrNull { it.id == savedId } ?: list.firstOrNull()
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
