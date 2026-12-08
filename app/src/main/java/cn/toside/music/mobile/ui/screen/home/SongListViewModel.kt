package cn.toside.music.mobile.ui.screen.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.musicsdk.common.SongListDetailResult
import cn.toside.music.mobile.data.musicsdk.common.SongListItem
import cn.toside.music.mobile.data.musicsdk.common.SongListTag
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
data class SongListUiState(
  val selectedSource: String = "wy",
  val hotTags: List<SongListTag> = emptyList(),
  val selectedTagId: String = "",
  val playlists: List<SongListItem> = emptyList(),
  val page: Int = 1,
  val hasMore: Boolean = false,
  val isLoading: Boolean = false,
  val isRefreshing: Boolean = false,
  val errorMsg: String? = null,
  val openedPlaylist: SongListItem? = null,
  val detailResult: SongListDetailResult? = null,
  val detailLoading: Boolean = false,
  val detailError: String? = null,
)

class SongListViewModel internal constructor(
  private val browseCacheProvider: () -> BrowseCacheRepository?,
  autoLoad: Boolean,
  private val settingsRepositoryProvider: () -> SettingsRepository? = { null },
) : ViewModel() {

  constructor() : this(
    browseCacheProvider = { AppGraph.browseCacheRepository },
    autoLoad = true,
    settingsRepositoryProvider = { AppGraph.settingsRepository },
  )

  private val _uiState: MutableStateFlow<SongListUiState>
  val uiState: StateFlow<SongListUiState>

  private var tagsJob: Job? = null
  private var listJob: Job? = null
  private var detailJob: Job? = null

  init {
    val cache = runCatching { browseCacheProvider() }.getOrNull()
    val saved = runCatching { settingsRepositoryProvider()?.settings?.value }.getOrNull()
    val initSource = saved?.songListSource?.takeIf { it in SettingsRepository.PLATFORM_SOURCE_IDS }
      ?: cache?.lastSongListSource
      ?: "wy"
    val initTag = saved?.songListTagBySource?.get(initSource)
      ?: cache?.getLastSongListTag(initSource).orEmpty()
    cache?.lastSongListSource = initSource
    cache?.setLastSongListTag(initSource, initTag)
    val initTags = cache?.peekTags(initSource)?.value.orEmpty()
    val initPage = cache?.peekSongList(initSource, initTag)?.value
    _uiState = MutableStateFlow(
      SongListUiState(
        selectedSource = initSource,
        hotTags = initTags,
        selectedTagId = initTag,
        playlists = initPage?.list.orEmpty(),
        page = initPage?.loadedPage ?: 1,
        hasMore = initPage?.hasMore ?: false,
      ),
    )
    uiState = _uiState.asStateFlow()
    if (autoLoad) {
      loadForSource(initSource)
    }
  }

  fun selectSource(src: String) {
    if (src == _uiState.value.selectedSource) return
    runCatching { settingsRepositoryProvider()?.update { it.copy(songListSource = src) } }
    _uiState.update { it.copy(selectedSource = src) }
    loadForSource(src)
  }

  fun selectTag(tagId: String) {
    val curSource = _uiState.value.selectedSource
    runCatching {
      settingsRepositoryProvider()?.update {
        it.copy(songListTagBySource = it.songListTagBySource + (curSource to tagId))
      }
    }
    loadPlaylists(tagId = tagId, targetPage = 1, targetSource = curSource, forceRefresh = false)
  }

  fun refresh() {
    val cur = _uiState.value
    loadPlaylists(cur.selectedTagId, targetPage = 1, targetSource = cur.selectedSource, forceRefresh = true)
  }

  fun loadMore() {
    val cur = _uiState.value
    if (cur.isLoading || !cur.hasMore) return
    loadPlaylists(cur.selectedTagId, targetPage = cur.page + 1, targetSource = cur.selectedSource, forceRefresh = false)
  }

  private fun loadForSource(src: String) {
    val cache = runCatching { browseCacheProvider() }.getOrNull() ?: return
    cache.lastSongListSource = src
    val savedTag = runCatching { settingsRepositoryProvider()?.settings?.value?.songListTagBySource?.get(src) }.getOrNull()
      ?: cache.getLastSongListTag(src)
    cache.setLastSongListTag(src, savedTag)
    _uiState.update { it.copy(selectedTagId = savedTag) }

    tagsJob?.cancel()
    val memTags = cache.peekTags(src)
    if (memTags != null) {
      _uiState.update { it.copy(hotTags = memTags.value) }
      if (!memTags.isFresh(BrowseCacheRepository.TTL_META_MS)) {
        tagsJob = viewModelScope.launch {
          try {
            val fresh = cache.fetchTags(src, forceRefresh = true)
            if (_uiState.value.selectedSource == src && fresh.isNotEmpty()) {
              _uiState.update { it.copy(hotTags = fresh) }
            }
          } catch (ce: CancellationException) {
            throw ce
          } catch (_: Exception) {
          }
        }
      }
    } else {
      _uiState.update { it.copy(hotTags = emptyList()) }
      tagsJob = viewModelScope.launch {
        try {
          val diskTags = cache.readCachedTags(src)
          if (diskTags != null) {
            if (_uiState.value.selectedSource == src) {
              _uiState.update { it.copy(hotTags = diskTags.data) }
            }
            if (diskTags.isStale) {
              val fresh = runCatching { cache.fetchTags(src, forceRefresh = true) }.getOrNull()
              if (fresh != null && _uiState.value.selectedSource == src && fresh.isNotEmpty()) {
                _uiState.update { it.copy(hotTags = fresh) }
              }
            }
          } else {
            val fetched = runCatching { cache.fetchTags(src, forceRefresh = false) }.getOrNull()
            if (fetched != null && _uiState.value.selectedSource == src) {
              _uiState.update { it.copy(hotTags = fetched) }
            }
          }
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Exception) {
        }
      }
    }

    loadPlaylists(savedTag, targetPage = 1, targetSource = src, forceRefresh = false)
  }

  fun loadPlaylists(
    tagId: String,
    targetPage: Int,
    targetSource: String = _uiState.value.selectedSource,
    forceRefresh: Boolean = false,
  ) {
    val cache = runCatching { browseCacheProvider() }.getOrNull() ?: return
    cache.setLastSongListTag(targetSource, tagId)
    _uiState.update { it.copy(selectedTagId = tagId, errorMsg = null) }

    listJob?.cancel()
    if (targetPage == 1 && !forceRefresh) {
      val memHit = cache.peekSongList(targetSource, tagId)
      if (memHit != null) {
        _uiState.update {
          it.copy(
            playlists = memHit.value.list,
            page = memHit.value.loadedPage,
            hasMore = memHit.value.hasMore,
            isLoading = false,
            isRefreshing = false,
          )
        }
        if (memHit.isFresh(BrowseCacheRepository.TTL_LIST_MS)) return
        listJob = viewModelScope.launch {
          try {
            val fresh = cache.fetchSongListPage(targetSource, tagId, page = 1, forceRefresh = true)
            _uiState.update { cur ->
              if (cur.selectedSource == targetSource && cur.selectedTagId == tagId && fresh.list.isNotEmpty()) {
                cur.copy(playlists = fresh.list, page = fresh.loadedPage, hasMore = fresh.hasMore)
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

    _uiState.update {
      it.copy(
        isRefreshing = if (forceRefresh) true else it.isRefreshing,
        isLoading = if (!forceRefresh && targetPage > 1) true else it.isLoading,
      )
    }

    listJob = viewModelScope.launch {
      try {
        if (targetPage == 1 && !forceRefresh) {
          val diskHit = cache.readCachedSongList(targetSource, tagId)
          if (diskHit != null) {
            _uiState.update { cur ->
              if (cur.selectedSource == targetSource && cur.selectedTagId == tagId) {
                cur.copy(
                  playlists = diskHit.data.list,
                  page = diskHit.data.loadedPage,
                  hasMore = diskHit.data.hasMore,
                  isLoading = false,
                )
              } else cur
            }
            if (!diskHit.isStale) return@launch
            val fresh = runCatching { cache.fetchSongListPage(targetSource, tagId, page = 1, forceRefresh = true) }.getOrNull()
            if (fresh != null && fresh.list.isNotEmpty()) {
              _uiState.update { cur ->
                if (cur.selectedSource == targetSource && cur.selectedTagId == tagId) {
                  cur.copy(playlists = fresh.list, page = fresh.loadedPage, hasMore = fresh.hasMore)
                } else cur
              }
            }
            return@launch
          }
          _uiState.update { cur ->
            if (cur.selectedSource == targetSource && cur.selectedTagId == tagId) {
              cur.copy(playlists = emptyList(), isLoading = true)
            } else cur
          }
        }

        val res = cache.fetchSongListPage(
          source = targetSource,
          tagId = tagId,
          page = targetPage,
          forceRefresh = forceRefresh,
        )
        _uiState.update { cur ->
          if (cur.selectedSource == targetSource && cur.selectedTagId == tagId) {
            if (res.list.isNotEmpty() || cur.playlists.isEmpty()) {
              cur.copy(
                playlists = res.list,
                page = res.loadedPage,
                hasMore = res.hasMore,
                isLoading = false,
                isRefreshing = false,
              )
            } else {
              cur.copy(isLoading = false, isRefreshing = false)
            }
          } else cur
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        _uiState.update { cur ->
          if (cur.selectedSource == targetSource && cur.selectedTagId == tagId) {
            cur.copy(
              errorMsg = if (cur.playlists.isEmpty()) e.message ?: "Failed to load playlists" else cur.errorMsg,
              isLoading = false,
              isRefreshing = false,
            )
          } else cur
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
