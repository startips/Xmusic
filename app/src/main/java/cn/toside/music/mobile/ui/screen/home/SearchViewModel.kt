package cn.toside.music.mobile.ui.screen.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.musicsdk.MusicSdkRegistry
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.musicsdk.common.SongListDetailResult
import cn.toside.music.mobile.data.musicsdk.common.SongListItem
import cn.toside.music.mobile.data.storage.BrowseCacheRepository
import cn.toside.music.mobile.data.storage.SearchHistoryRepository
import cn.toside.music.mobile.data.storage.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SearchMode { MUSIC, SONGLIST }

@Immutable
data class SearchUiState(
  val selectedSource: String = "all",
  val searchMode: SearchMode = SearchMode.MUSIC,
  val query: String = "",
  val submittedQuery: String = "",
  val hotWords: List<String> = emptyList(),
  val results: List<MusicTrack> = emptyList(),
  val playlistResults: List<SongListItem> = emptyList(),
  val page: Int = 1,
  val hasMore: Boolean = false,
  val isLoading: Boolean = false,
  val errorMsg: String? = null,
  val openedPlaylist: SongListItem? = null,
  val detailResult: SongListDetailResult? = null,
  val detailLoading: Boolean = false,
  val detailError: String? = null,
)

class SearchViewModel internal constructor(
  private val browseCacheProvider: () -> BrowseCacheRepository?,
  private val sdkRegistryProvider: () -> MusicSdkRegistry?,
  private val searchHistoryProvider: () -> SearchHistoryRepository?,
  autoLoadHotWords: Boolean,
  private val settingsRepositoryProvider: () -> SettingsRepository? = { null },
) : ViewModel() {

  constructor() : this(
    browseCacheProvider = { AppGraph.browseCacheRepository },
    sdkRegistryProvider = { AppGraph.musicSdkRegistry },
    searchHistoryProvider = { AppGraph.searchHistoryRepository },
    autoLoadHotWords = true,
    settingsRepositoryProvider = { AppGraph.settingsRepository },
  )

  private val _uiState: MutableStateFlow<SearchUiState>
  val uiState: StateFlow<SearchUiState>

  private var searchJob: Job? = null
  private var hotWordJob: Job? = null
  private var detailJob: Job? = null
  private var searchRequestSeq: Long = 0L

  init {
    val saved = runCatching { settingsRepositoryProvider()?.settings?.value }.getOrNull()
    val initSource = saved?.searchSource?.takeIf { it in SettingsRepository.ALL_SOURCE_IDS } ?: "all"
    val initMode = if (saved?.searchMode == "songlist") SearchMode.SONGLIST else SearchMode.MUSIC
    val hotTarget = if (initSource == "all") "wy" else initSource
    _uiState = MutableStateFlow(
      SearchUiState(
        selectedSource = initSource,
        searchMode = initMode,
        hotWords = runCatching {
          browseCacheProvider()?.peekHotSearch(hotTarget)?.value.orEmpty()
        }.getOrDefault(emptyList()),
      ),
    )
    uiState = _uiState.asStateFlow()
    if (autoLoadHotWords) {
      loadHotWords(initSource)
    }
  }

  fun onQueryChange(next: String) {
    _uiState.update { it.copy(query = next) }
  }

  fun clearSearch() {
    searchJob?.cancel()
    searchRequestSeq++
    _uiState.update {
      it.copy(
        query = "",
        submittedQuery = "",
        results = emptyList(),
        playlistResults = emptyList(),
        page = 1,
        hasMore = false,
        isLoading = false,
        errorMsg = null,
      )
    }
  }

  fun selectSource(src: String) {
    val cur = _uiState.value
    if (src == cur.selectedSource) return
    runCatching { settingsRepositoryProvider()?.update { it.copy(searchSource = src) } }
    val targetHot = if (src == "all") "wy" else src
    val peeked = runCatching { browseCacheProvider()?.peekHotSearch(targetHot)?.value }.getOrNull()
    _uiState.update {
      it.copy(
        selectedSource = src,
        hotWords = peeked ?: it.hotWords,
      )
    }
    loadHotWords(src)
    if (cur.submittedQuery.isNotBlank()) {
      performSearch(cur.submittedQuery, targetPage = 1, targetSource = src, targetMode = cur.searchMode)
    }
  }

  fun selectMode(mode: SearchMode) {
    val cur = _uiState.value
    if (mode == cur.searchMode) return
    runCatching {
      settingsRepositoryProvider()?.update {
        it.copy(searchMode = if (mode == SearchMode.SONGLIST) "songlist" else "music")
      }
    }
    _uiState.update { it.copy(searchMode = mode) }
    if (cur.submittedQuery.isNotBlank()) {
      performSearch(cur.submittedQuery, targetPage = 1, targetSource = cur.selectedSource, targetMode = mode)
    }
  }

  fun submitSearch(
    keyword: String = _uiState.value.query,
    targetPage: Int = 1,
  ) {
    val cur = _uiState.value
    performSearch(keyword, targetPage, cur.selectedSource, cur.searchMode)
  }

  fun loadNextPage() {
    val cur = _uiState.value
    if (cur.isLoading || !cur.hasMore || cur.submittedQuery.isBlank()) return
    performSearch(cur.submittedQuery, cur.page + 1, cur.selectedSource, cur.searchMode)
  }

  fun reloadIfEmptyAfterRestore() {
    val cur = _uiState.value
    if (cur.submittedQuery.isNotBlank() && cur.results.isEmpty() && cur.playlistResults.isEmpty() && !cur.isLoading) {
      performSearch(cur.submittedQuery, 1, cur.selectedSource, cur.searchMode)
    }
  }

  private fun loadHotWords(source: String) {
    val cache = runCatching { browseCacheProvider() }.getOrNull() ?: return
    val target = if (source == "all") "wy" else source
    cache.peekHotSearch(target)?.let { hit ->
      _uiState.update { it.copy(hotWords = hit.value) }
      if (hit.isFresh(BrowseCacheRepository.TTL_META_MS)) return
    }
    hotWordJob?.cancel()
    hotWordJob = viewModelScope.launch {
      val fetched = try {
        cache.fetchHotSearch(target)
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
        emptyList()
      }
      val resolved = fetched.ifEmpty {
        try {
          cache.fetchHotSearch("wy")
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Exception) {
          emptyList()
        }
      }
      if (_uiState.value.selectedSource == source) {
        _uiState.update { it.copy(hotWords = resolved) }
      }
    }
  }

  fun performSearch(
    keyword: String,
    targetPage: Int,
    targetSource: String = _uiState.value.selectedSource,
    targetMode: SearchMode = _uiState.value.searchMode,
  ) {
    val clean = keyword.trim()
    if (clean.isEmpty()) return
    searchJob?.cancel()
    val reqSeq = ++searchRequestSeq
    _uiState.update { cur ->
      cur.copy(
        query = clean,
        submittedQuery = clean,
        results = if (targetPage == 1) emptyList() else cur.results,
        playlistResults = if (targetPage == 1) emptyList() else cur.playlistResults,
        page = if (targetPage == 1) 1 else cur.page,
        hasMore = if (targetPage == 1) false else cur.hasMore,
        isLoading = true,
        errorMsg = null,
      )
    }
    if (targetPage == 1) {
      runCatching { searchHistoryProvider()?.add(clean) }
    }
    val registry = runCatching { sdkRegistryProvider() }.getOrNull() ?: run {
      _uiState.update { it.copy(isLoading = false) }
      return
    }

    searchJob = viewModelScope.launch {
      try {
        if (targetMode == SearchMode.MUSIC) {
          val res = if (targetSource == "all") {
            registry.searchAggregated(clean, page = targetPage)
          } else {
            registry.get(targetSource)?.searchMusic(clean, page = targetPage)
              ?: registry.wy.searchMusic(clean, page = targetPage)
          }
          _uiState.update { cur ->
            if (reqSeq == searchRequestSeq && clean == cur.submittedQuery && targetSource == cur.selectedSource && targetMode == cur.searchMode) {
              cur.copy(
                results = if (targetPage == 1) res.list else cur.results + res.list,
                page = targetPage,
                hasMore = targetPage < res.allPage && res.list.isNotEmpty(),
                isLoading = false,
              )
            } else {
              cur
            }
          }
        } else {
          val merged = if (targetSource == "all") {
            coroutineScope {
              val picks = listOf("wy", "kw", "tx").mapNotNull { registry.get(it) }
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
            val res = registry.get(targetSource)?.searchSongLists(clean, page = targetPage, limit = 20)
              ?: registry.wy.searchSongLists(clean, page = targetPage, limit = 20)
            res.list to (res.list.isNotEmpty() && targetPage * res.limit < res.total)
          }
          _uiState.update { cur ->
            if (reqSeq == searchRequestSeq && clean == cur.submittedQuery && targetSource == cur.selectedSource && targetMode == cur.searchMode) {
              cur.copy(
                playlistResults = if (targetPage == 1) merged.first else cur.playlistResults + merged.first,
                page = targetPage,
                hasMore = merged.second,
                isLoading = false,
              )
            } else {
              cur
            }
          }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        _uiState.update { cur ->
          if (reqSeq == searchRequestSeq && clean == cur.submittedQuery && targetSource == cur.selectedSource && targetMode == cur.searchMode) {
            cur.copy(errorMsg = e.message ?: "Search failed", isLoading = false)
          } else {
            cur
          }
        }
      }
    }
  }

  fun openPlaylistDetail(item: SongListItem) {
    val cache = runCatching { browseCacheProvider() }.getOrNull() ?: return
    detailJob?.cancel()
    val memHit = cache.peekSongListDetail(item.source, item.id)
    if (memHit != null) {
      _uiState.update {
        it.copy(
          openedPlaylist = item,
          detailResult = memHit.value,
          detailLoading = false,
          detailError = null,
        )
      }
      if (memHit.isFresh(BrowseCacheRepository.TTL_LIST_MS)) return
      detailJob = viewModelScope.launch {
        try {
          val fresh = cache.fetchSongListDetail(item.source, item.id, forceRefresh = true)
          _uiState.update { cur ->
            if (cur.openedPlaylist?.id == item.id && cur.openedPlaylist.source == item.source && fresh.list.isNotEmpty()) {
              cur.copy(detailResult = fresh)
            } else cur
          }
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Exception) {
        }
      }
      return
    }

    _uiState.update {
      it.copy(
        openedPlaylist = item,
        detailResult = null,
        detailLoading = true,
        detailError = null,
      )
    }
    detailJob = viewModelScope.launch {
      try {
        val diskHit = cache.readCachedSongListDetail(item.source, item.id)
        if (diskHit != null) {
          _uiState.update { cur ->
            if (cur.openedPlaylist?.id == item.id && cur.openedPlaylist.source == item.source) {
              cur.copy(detailResult = diskHit.data, detailLoading = false)
            } else cur
          }
          if (!diskHit.isStale) return@launch
          val fresh = runCatching { cache.fetchSongListDetail(item.source, item.id, forceRefresh = true) }.getOrNull()
          if (fresh != null && fresh.list.isNotEmpty()) {
            _uiState.update { cur ->
              if (cur.openedPlaylist?.id == item.id && cur.openedPlaylist.source == item.source) {
                cur.copy(detailResult = fresh)
              } else cur
            }
          }
          return@launch
        }
        val fetched = cache.fetchSongListDetail(item.source, item.id, forceRefresh = false)
        _uiState.update { cur ->
          if (cur.openedPlaylist?.id == item.id && cur.openedPlaylist.source == item.source) {
            cur.copy(detailResult = fetched, detailLoading = false)
          } else cur
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        _uiState.update { cur ->
          if (cur.openedPlaylist?.id == item.id && cur.openedPlaylist.source == item.source && cur.detailResult == null) {
            cur.copy(detailError = e.message ?: "Failed to load playlist detail", detailLoading = false)
          } else {
            cur.copy(detailLoading = false)
          }
        }
      }
    }
  }

  fun dismissPlaylistDetail() {
    detailJob?.cancel()
    _uiState.update { it.copy(openedPlaylist = null) }
  }
}
