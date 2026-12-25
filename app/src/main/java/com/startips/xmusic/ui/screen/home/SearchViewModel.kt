package com.startips.xmusic.ui.screen.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.data.musicsdk.MusicSdkRegistry
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListDetailResult
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.storage.BrowseCacheRepository
import com.startips.xmusic.data.storage.SearchHistoryRepository
import com.startips.xmusic.data.storage.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

enum class SearchMode { MUSIC, SONGLIST }

@Immutable
data class SearchUiState(
  val selectedSource: String = "all",
  val searchMode: SearchMode = SearchMode.MUSIC,
  val query: String = "",
  val submittedQuery: String = "",
  val hotWords: List<String> = emptyList(),
  val searchTips: List<String> = emptyList(),
  val showSearchTips: Boolean = false,
  val results: List<MusicTrack> = emptyList(),
  val playlistResults: List<SongListItem> = emptyList(),
  val page: Int = 1,
  val hasMore: Boolean = false,
  val isLoading: Boolean = false,
  val isLoadingMore: Boolean = false,
  val errorMsg: String? = null,
  val loadMoreError: String? = null,
  val openedPlaylist: SongListItem? = null,
  val detailResult: SongListDetailResult? = null,
  val detailHasMore: Boolean = false,
  val detailLoading: Boolean = false,
  val detailLoadingMore: Boolean = false,
  val detailError: String? = null,
  val detailLoadMoreError: String? = null,
)

class SearchViewModel internal constructor(
  private val browseCacheProvider: () -> BrowseCacheRepository?,
  private val sdkRegistryProvider: () -> MusicSdkRegistry?,
  private val searchHistoryProvider: () -> SearchHistoryRepository?,
  autoLoadHotWords: Boolean,
  private val settingsRepositoryProvider: () -> SettingsRepository? = { null },
  private val tipFetcher: (suspend (String) -> List<String>)? = null,
  private val tipDebounceMs: Long = DEFAULT_TIP_DEBOUNCE_MS,
  private val tipScopeProvider: (() -> CoroutineScope)? = null,
) : ViewModel() {

  companion object {
    internal const val DEFAULT_TIP_DEBOUNCE_MS = 250L
    private const val MAX_TIP_CACHE_ENTRIES = 40
  }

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
  private var tipJob: Job? = null
  private var searchRequestSeq: Long = 0L
  private var tipRequestSeq: Long = 0L
  private val tipCacheLock = Any()
  private val tipCache = LinkedHashMap<String, List<String>>(MAX_TIP_CACHE_ENTRIES + 8, 0.75f, true)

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

  private fun getCachedTips(cleanKeyword: String): List<String>? = synchronized(tipCacheLock) {
    tipCache[cleanKeyword.lowercase(Locale.ROOT)]
  }

  private fun putCachedTips(cleanKeyword: String, tips: List<String>) {
    if (tips.isEmpty()) return
    synchronized(tipCacheLock) {
      tipCache[cleanKeyword.lowercase(Locale.ROOT)] = tips
      while (tipCache.size > MAX_TIP_CACHE_ENTRIES) {
        val eldestKey = tipCache.entries.firstOrNull()?.key ?: break
        tipCache.remove(eldestKey)
      }
    }
  }

  private fun scheduleTipSearch(cleanKeyword: String, immediate: Boolean = false) {
    tipJob?.cancel()
    val reqSeq = ++tipRequestSeq
    val customFetcher = tipFetcher
    val registry = if (customFetcher == null) runCatching { sdkRegistryProvider() }.getOrNull() else null
    if (customFetcher == null && registry == null) return
    val scope = tipScopeProvider?.invoke() ?: viewModelScope
    tipJob = scope.launch {
      if (!immediate && tipDebounceMs > 0L) {
        delay(tipDebounceMs)
      }
      val fetched = try {
        if (customFetcher != null) {
          customFetcher(cleanKeyword)
        } else {
          registry!!.getSearchTips(cleanKeyword)
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
        emptyList()
      }
      if (fetched.isNotEmpty()) {
        putCachedTips(cleanKeyword, fetched)
      }
      _uiState.update { cur ->
        if (reqSeq == tipRequestSeq && cur.query.trim() == cleanKeyword) {
          cur.copy(
            searchTips = fetched,
            showSearchTips = fetched.isNotEmpty(),
          )
        } else {
          cur
        }
      }
    }
  }

  fun onQueryChange(next: String) {
    val clean = next.trim()
    if (clean.isEmpty()) {
      tipJob?.cancel()
      tipRequestSeq++
      _uiState.update {
        it.copy(
          query = next,
          searchTips = emptyList(),
          showSearchTips = false,
        )
      }
      return
    }
    val prevClean = _uiState.value.query.trim()
    if (clean == prevClean) {
      _uiState.update { it.copy(query = next) }
      return
    }
    val cached = getCachedTips(clean)
    if (cached != null) {
      tipJob?.cancel()
      tipRequestSeq++
      _uiState.update {
        it.copy(
          query = next,
          searchTips = cached,
          showSearchTips = cached.isNotEmpty(),
        )
      }
      return
    }
    _uiState.update { it.copy(query = next) }
    scheduleTipSearch(clean)
  }

  fun onSearchInputFocused() {
    val clean = _uiState.value.query.trim()
    if (clean.isEmpty()) return
    val cached = getCachedTips(clean)
    if (cached != null) {
      _uiState.update { it.copy(searchTips = cached, showSearchTips = cached.isNotEmpty()) }
      return
    }
    if (_uiState.value.searchTips.isNotEmpty()) {
      _uiState.update { it.copy(showSearchTips = true) }
    } else {
      scheduleTipSearch(clean, immediate = true)
    }
  }

  fun dismissSearchTips() {
    tipJob?.cancel()
    tipRequestSeq++
    if (_uiState.value.showSearchTips) {
      _uiState.update { it.copy(showSearchTips = false) }
    }
  }

  fun clearSearch() {
    searchJob?.cancel()
    searchRequestSeq++
    tipJob?.cancel()
    tipRequestSeq++
    _uiState.update {
      it.copy(
        query = "",
        submittedQuery = "",
        searchTips = emptyList(),
        showSearchTips = false,
        results = emptyList(),
        playlistResults = emptyList(),
        page = 1,
        hasMore = false,
        isLoading = false,
        isLoadingMore = false,
        errorMsg = null,
        loadMoreError = null,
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
        isLoadingMore = false,
        loadMoreError = null,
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
    _uiState.update { it.copy(searchMode = mode, isLoadingMore = false, loadMoreError = null) }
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
    if (cur.isLoading || cur.isLoadingMore || !cur.hasMore || cur.submittedQuery.isBlank()) return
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
    tipJob?.cancel()
    tipRequestSeq++
    val reqSeq = ++searchRequestSeq
    _uiState.update { cur ->
      cur.copy(
        query = clean,
        submittedQuery = clean,
        showSearchTips = false,
        results = if (targetPage == 1) emptyList() else cur.results,
        playlistResults = if (targetPage == 1) emptyList() else cur.playlistResults,
        page = if (targetPage == 1) 1 else cur.page,
        hasMore = if (targetPage == 1) false else cur.hasMore,
        isLoading = if (targetPage == 1) true else cur.isLoading,
        isLoadingMore = targetPage > 1,
        errorMsg = if (targetPage == 1) null else cur.errorMsg,
        loadMoreError = null,
      )
    }
    if (targetPage == 1) {
      runCatching { searchHistoryProvider()?.add(clean) }
    }
    val registry = runCatching { sdkRegistryProvider() }.getOrNull() ?: run {
      _uiState.update { it.copy(isLoading = false, isLoadingMore = false) }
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
              val (mergedTracks, addedCount) = if (targetPage == 1) {
                BrowseCacheRepository.mergeUniqueTracks(emptyList(), res.list)
              } else {
                BrowseCacheRepository.mergeUniqueTracks(cur.results, res.list)
              }
              cur.copy(
                results = mergedTracks,
                page = targetPage,
                hasMore = targetPage < res.allPage && res.list.isNotEmpty() && (targetPage == 1 || addedCount > 0),
                isLoading = false,
                isLoadingMore = false,
                loadMoreError = null,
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
              val (mergedPlaylists, addedCount) = if (targetPage == 1) {
                val seen = HashSet<String>(merged.first.size)
                val list = merged.first.filter { seen.add("${it.source}|${it.id}") }
                list to list.size
              } else {
                val seen = HashSet<String>(cur.playlistResults.size + merged.first.size)
                val combined = ArrayList<SongListItem>(cur.playlistResults.size + merged.first.size)
                for (item in cur.playlistResults) {
                  if (seen.add("${item.source}|${item.id}")) combined.add(item)
                }
                val base = combined.size
                for (item in merged.first) {
                  if (seen.add("${item.source}|${item.id}")) combined.add(item)
                }
                combined to (combined.size - base)
              }
              cur.copy(
                playlistResults = mergedPlaylists,
                page = targetPage,
                hasMore = merged.second && (targetPage == 1 || addedCount > 0),
                isLoading = false,
                isLoadingMore = false,
                loadMoreError = null,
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
            if (targetPage > 1) {
              cur.copy(
                loadMoreError = e.message ?: "Failed to load more",
                isLoading = false,
                isLoadingMore = false,
              )
            } else {
              cur.copy(
                errorMsg = e.message ?: "Search failed",
                isLoading = false,
                isLoadingMore = false,
              )
            }
          } else {
            cur
          }
        }
      }
    }
  }

  private fun detailHasMoreFor(detail: SongListDetailResult): Boolean =
    BrowseCacheRepository.computeDetailHasMore(
      loadedPage = detail.page,
      limit = detail.limit,
      total = detail.total,
      mergedCount = detail.list.size,
      lastPageCount = detail.list.size,
      addedCount = detail.list.size,
    )

  fun openPlaylistDetail(item: SongListItem) {
    val cache = runCatching { browseCacheProvider() }.getOrNull() ?: return
    detailJob?.cancel()
    val memHit = cache.peekSongListDetail(item.source, item.id)
    if (memHit != null) {
      _uiState.update {
        it.copy(
          openedPlaylist = item,
          detailResult = memHit.value,
          detailHasMore = detailHasMoreFor(memHit.value),
          detailLoading = false,
          detailLoadingMore = false,
          detailError = null,
          detailLoadMoreError = null,
        )
      }
      if (memHit.isFresh(BrowseCacheRepository.TTL_LIST_MS)) return
      detailJob = viewModelScope.launch {
        try {
          val fresh = cache.fetchSongListDetailPage(item.source, item.id, page = 1, forceRefresh = true)
          _uiState.update { cur ->
            if (cur.openedPlaylist?.id == item.id && cur.openedPlaylist.source == item.source && fresh.data.list.isNotEmpty()) {
              cur.copy(detailResult = fresh.data, detailHasMore = fresh.hasMore)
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
        detailHasMore = false,
        detailLoading = true,
        detailLoadingMore = false,
        detailError = null,
        detailLoadMoreError = null,
      )
    }
    detailJob = viewModelScope.launch {
      try {
        val diskHit = cache.readCachedSongListDetail(item.source, item.id)
        if (diskHit != null) {
          _uiState.update { cur ->
            if (cur.openedPlaylist?.id == item.id && cur.openedPlaylist.source == item.source) {
              cur.copy(
                detailResult = diskHit.data,
                detailHasMore = detailHasMoreFor(diskHit.data),
                detailLoading = false,
              )
            } else cur
          }
          if (!diskHit.isStale) return@launch
          val fresh = try {
            cache.fetchSongListDetailPage(item.source, item.id, page = 1, forceRefresh = true)
          } catch (ce: CancellationException) {
            throw ce
          } catch (_: Exception) {
            null
          }
          if (fresh != null && fresh.data.list.isNotEmpty()) {
            _uiState.update { cur ->
              if (cur.openedPlaylist?.id == item.id && cur.openedPlaylist.source == item.source) {
                cur.copy(detailResult = fresh.data, detailHasMore = fresh.hasMore)
              } else cur
            }
          }
          return@launch
        }
        val fetched = cache.fetchSongListDetailPage(item.source, item.id, page = 1, forceRefresh = false)
        _uiState.update { cur ->
          if (cur.openedPlaylist?.id == item.id && cur.openedPlaylist.source == item.source) {
            cur.copy(
              detailResult = fetched.data,
              detailHasMore = fetched.hasMore,
              detailLoading = false,
            )
          } else cur
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        _uiState.update { cur ->
          if (cur.openedPlaylist?.id == item.id && cur.openedPlaylist.source == item.source) {
            if (cur.detailResult == null) {
              cur.copy(detailError = e.message ?: "Failed to load playlist detail", detailLoading = false)
            } else {
              cur.copy(detailLoading = false)
            }
          } else {
            cur
          }
        }
      }
    }
  }

  fun loadMorePlaylistDetail() {
    val cur = _uiState.value
    val playlist = cur.openedPlaylist ?: return
    val detail = cur.detailResult ?: return
    if (cur.detailLoading || cur.detailLoadingMore || !cur.detailHasMore) return
    val cache = runCatching { browseCacheProvider() }.getOrNull() ?: return
    val nextPage = detail.page + 1
    _uiState.update { it.copy(detailLoadingMore = true, detailLoadMoreError = null) }
    detailJob?.cancel()
    detailJob = viewModelScope.launch {
      try {
        val fetched = cache.fetchSongListDetailPage(
          source = playlist.source,
          playlistId = playlist.id,
          page = nextPage,
          forceRefresh = false,
        )
        _uiState.update { state ->
          if (state.openedPlaylist?.id == playlist.id && state.openedPlaylist.source == playlist.source) {
            state.copy(
              detailResult = fetched.data,
              detailHasMore = fetched.hasMore,
              detailLoadingMore = false,
              detailLoadMoreError = null,
            )
          } else state
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        _uiState.update { state ->
          if (state.openedPlaylist?.id == playlist.id && state.openedPlaylist.source == playlist.source) {
            state.copy(
              detailLoadingMore = false,
              detailLoadMoreError = e.message ?: "Failed to load more",
            )
          } else state
        }
      }
    }
  }

  fun dismissPlaylistDetail() {
    detailJob?.cancel()
    _uiState.update {
      it.copy(
        openedPlaylist = null,
        detailLoadingMore = false,
        detailLoadMoreError = null,
      )
    }
  }
}
