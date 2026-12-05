package cn.toside.music.mobile.data.storage

import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.storage.XmusicStorageEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray

class PlaylistRepository(
  private val storageEngine: XmusicStorageEngine,
  private val scope: CoroutineScope,
) {
  companion object {
    const val LIST_ID_LOVE = "love"
    const val LIST_ID_DEFAULT = "default"
  }

  private val _favoriteTracks = MutableStateFlow<List<MusicTrack>>(emptyList())
  val favoriteTracks: StateFlow<List<MusicTrack>> = _favoriteTracks.asStateFlow()

  private val _favoriteIds = MutableStateFlow<Set<String>>(emptySet())
  val favoriteIds: StateFlow<Set<String>> = _favoriteIds.asStateFlow()

  init {
    refreshFavorites()
  }

  fun refreshFavorites() {
    scope.launch(Dispatchers.IO) {
      val raw = storageEngine.getPlaylistTracksJson(LIST_ID_LOVE)
      val tracks = parseTracksArray(raw)
      _favoriteTracks.value = tracks
      _favoriteIds.value = tracks.mapTo(HashSet()) { it.id }
    }
  }

  fun isFavorite(trackId: String): Boolean = trackId in _favoriteIds.value

  fun toggleFavorite(track: MusicTrack): Boolean {
    val currentlyFav = isFavorite(track.id)
    if (currentlyFav) {
      _favoriteTracks.value = _favoriteTracks.value.filterNot { it.id == track.id }
      _favoriteIds.value = _favoriteIds.value - track.id
      scope.launch(Dispatchers.IO) {
        storageEngine.removePlaylistTracks(LIST_ID_LOVE, listOf(track.id))
      }
      return false
    } else {
      _favoriteTracks.value = listOf(track) + _favoriteTracks.value.filterNot { it.id == track.id }
      _favoriteIds.value = _favoriteIds.value + track.id
      scope.launch(Dispatchers.IO) {
        val arr = JSONArray().put(track.toStorageJson()).toString()
        storageEngine.addPlaylistTracks(LIST_ID_LOVE, arr, atTop = true)
      }
      return true
    }
  }

  private fun parseTracksArray(rawJson: String): List<MusicTrack> {
    if (rawJson.isBlank()) return emptyList()
    return try {
      val arr = JSONArray(rawJson)
      List(arr.length()) { i ->
        arr.optJSONObject(i)?.let { MusicTrack.fromStorageJson(it) }
      }.filterNotNull()
    } catch (_: Exception) {
      emptyList()
    }
  }
}
