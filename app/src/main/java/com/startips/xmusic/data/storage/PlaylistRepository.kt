package com.startips.xmusic.data.storage

import androidx.compose.runtime.Immutable
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListDetailInfo
import com.startips.xmusic.data.musicsdk.common.SongListDetailResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.Collator
import java.util.Locale
import java.util.UUID

@Immutable
data class UserPlaylistInfo(
  val id: String,
  val name: String,
  val source: String? = null,
  val sourceListId: String? = null,
  val locationUpdateTime: Long? = null,
) {
  fun toJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("name", name)
    if (!source.isNullOrBlank()) put("source", source)
    if (!sourceListId.isNullOrBlank()) put("sourceListId", sourceListId)
    put("locationUpdateTime", locationUpdateTime ?: JSONObject.NULL)
  }

  companion object {
    fun fromJson(obj: JSONObject): UserPlaylistInfo? {
      val id = obj.optString("id", "").trim()
      val name = obj.optString("name", "").trim()
      if (id.isEmpty() || name.isEmpty()) return null
      val source = obj.opt("source")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }
      val sourceListId = obj.opt("sourceListId")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }
      val updateTime = if (obj.has("locationUpdateTime") && !obj.isNull("locationUpdateTime")) {
        obj.optLong("locationUpdateTime", 0L).takeIf { it > 0L }
      } else {
        null
      }
      return UserPlaylistInfo(
        id = id,
        name = name,
        source = source,
        sourceListId = sourceListId,
        locationUpdateTime = updateTime,
      )
    }
  }
}

enum class PlaylistSortField {
  NAME,
  SINGER,
  ALBUM,
  DURATION,
  SOURCE,
}

enum class PlaylistSortOrder {
  ASC,
  DESC,
  RANDOM,
}

/**
 * Manages built-in (`love`, `default`, `local`, `download`) and user-created playlists
 * persisted in [XmusicStorageEngine] (`@user_list` + `playlist_tracks` table).
 */
class PlaylistRepository(
  private val storageEngine: XmusicStorageEngine,
  private val scope: CoroutineScope,
) {
  companion object {
    const val KEY_USER_LIST = "@user_list"
    const val LIST_ID_LOVE = "love"
    const val LIST_ID_DEFAULT = "default"
    const val LIST_ID_LOCAL = "local"
    const val LIST_ID_DOWNLOAD = "download"
    private const val MAX_DEFAULT_HISTORY = 200

    private val BUILTIN_IDS = listOf(
      LIST_ID_LOVE,
      LIST_ID_DEFAULT,
      LIST_ID_LOCAL,
      LIST_ID_DOWNLOAD,
    )

    internal fun sortTracks(
      tracks: List<MusicTrack>,
      field: PlaylistSortField,
      order: PlaylistSortOrder,
    ): List<MusicTrack> {
      if (tracks.size <= 1) return tracks
      if (order == PlaylistSortOrder.RANDOM) {
        return tracks.shuffled()
      }
      val collator = Collator.getInstance(Locale.CHINA).apply {
        strength = Collator.PRIMARY
      }
      val baseComparator = Comparator<MusicTrack> { a, b ->
        val cmp = when (field) {
          PlaylistSortField.NAME -> collator.compare(a.name.trim(), b.name.trim())
          PlaylistSortField.SINGER -> collator.compare(a.singer.trim(), b.singer.trim())
          PlaylistSortField.ALBUM -> collator.compare(a.albumName.trim(), b.albumName.trim())
          PlaylistSortField.DURATION -> a.durationSec.compareTo(b.durationSec)
          PlaylistSortField.SOURCE -> collator.compare(a.source, b.source)
        }
        if (cmp != 0) cmp else collator.compare(a.name.trim(), b.name.trim()).let {
          if (it != 0) it else a.id.compareTo(b.id)
        }
      }
      val comparator = if (order == PlaylistSortOrder.DESC) baseComparator.reversed() else baseComparator
      return tracks.sortedWith(comparator)
    }

    internal fun parseUserListJson(rawJson: String?): List<UserPlaylistInfo> {
      if (rawJson.isNullOrBlank()) return emptyList()
      return try {
        val arr = JSONArray(rawJson)
        val out = ArrayList<UserPlaylistInfo>(arr.length())
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
          val item = arr.optJSONObject(i)?.let { UserPlaylistInfo.fromJson(it) } ?: continue
          if (seen.add(item.id) && item.id !in BUILTIN_IDS) {
            out.add(item)
          }
        }
        out
      } catch (_: Exception) {
        emptyList()
      }
    }

    internal fun serializeUserListJson(lists: List<UserPlaylistInfo>): String {
      val arr = JSONArray()
      for (info in lists) {
        arr.put(info.toJson())
      }
      return arr.toString()
    }

    internal fun computeReorderedUserPlaylists(
      current: List<UserPlaylistInfo>,
      orderedIds: List<String>,
    ): List<UserPlaylistInfo> {
      if (current.size <= 1) return current
      val byId = current.associateBy { it.id }
      val seen = HashSet<String>(current.size)
      val reordered = ArrayList<UserPlaylistInfo>(current.size)
      for (id in orderedIds) {
        if (id in BUILTIN_IDS || !seen.add(id)) continue
        byId[id]?.let(reordered::add)
      }
      for (info in current) {
        if (seen.add(info.id)) {
          reordered.add(info)
        }
      }
      return reordered
    }

    internal fun computeReorderedTracks(
      current: List<MusicTrack>,
      orderedIds: List<String>,
    ): List<MusicTrack> {
      if (current.size <= 1) return current
      val byId = current.associateBy { it.id }
      val seen = HashSet<String>(current.size)
      val reordered = ArrayList<MusicTrack>(current.size)
      for (id in orderedIds) {
        if (!seen.add(id)) continue
        byId[id]?.let(reordered::add)
      }
      for (track in current) {
        if (seen.add(track.id)) {
          reordered.add(track)
        }
      }
      return reordered
    }
  }

  private val stateLock = Any()
  private val dbWriteLock = Any()
  private val tracksCache = LinkedHashMap<String, List<MusicTrack>>()
  private var initialHydrationDone = false
  private val initialHydrationDeferred = CompletableDeferred<Unit>()
  private val locallyMutatedLists = HashSet<String>()
  private val preHydrationReplacedLists = HashSet<String>()
  private val preHydrationDeletedUserIds = HashSet<String>()
  private val preHydrationRemovedTracks = HashMap<String, MutableSet<String>>()
  private var userListsMutated = false

  @Volatile
  var onLocalPlaylistMutated: (() -> Unit)? = null

  private fun isSyncablePlaylist(listId: String): Boolean =
    listId != LIST_ID_LOCAL && listId != LIST_ID_DOWNLOAD

  private val _favoriteTracks = MutableStateFlow<List<MusicTrack>>(emptyList())
  val favoriteTracks: StateFlow<List<MusicTrack>> = _favoriteTracks.asStateFlow()

  private val _favoriteIds = MutableStateFlow<Set<String>>(emptySet())
  val favoriteIds: StateFlow<Set<String>> = _favoriteIds.asStateFlow()

  private val _downloadedTracks = MutableStateFlow<List<MusicTrack>>(emptyList())
  val downloadedTracks: StateFlow<List<MusicTrack>> = _downloadedTracks.asStateFlow()

  private val _downloadedTrackIds = MutableStateFlow<Set<String>>(emptySet())
  val downloadedTrackIds: StateFlow<Set<String>> = _downloadedTrackIds.asStateFlow()

  private val _localTracks = MutableStateFlow<List<MusicTrack>>(emptyList())
  val localTracks: StateFlow<List<MusicTrack>> = _localTracks.asStateFlow()

  private val _userPlaylists = MutableStateFlow<List<UserPlaylistInfo>>(emptyList())
  val userPlaylists: StateFlow<List<UserPlaylistInfo>> = _userPlaylists.asStateFlow()

  private val _selectedListId = MutableStateFlow(LIST_ID_LOVE)
  val selectedListId: StateFlow<String> = _selectedListId.asStateFlow()

  private val _activeTracks = MutableStateFlow<List<MusicTrack>>(emptyList())
  val activeTracks: StateFlow<List<MusicTrack>> = _activeTracks.asStateFlow()

  private val _playlistCounts = MutableStateFlow<Map<String, Int>>(emptyMap())
  val playlistCounts: StateFlow<Map<String, Int>> = _playlistCounts.asStateFlow()

  private val _playlistCovers = MutableStateFlow<Map<String, String?>>(emptyMap())
  val playlistCovers: StateFlow<Map<String, String?>> = _playlistCovers.asStateFlow()

  init {
    refreshAll(preserveLocalMutations = true)
  }

  suspend fun awaitInitialHydration() {
    initialHydrationDeferred.await()
  }

  fun refreshAll(preserveLocalMutations: Boolean = false) {
    scope.launch(storageEngine.ioWriteDispatcher) {
      try {
      val userLists = parseUserListJson(storageEngine.getItem(KEY_USER_LIST))
      val allIds = BUILTIN_IDS + userLists.map { it.id }
      val loaded = LinkedHashMap<String, List<MusicTrack>>(allIds.size)
      for (id in allIds) {
        loaded[id] = parseTracksArray(storageEngine.getPlaylistTracksJson(id))
      }
      synchronized(stateLock) {
        if (preserveLocalMutations && !initialHydrationDone) {
          val effectiveUserLists = if (userListsMutated) {
            // Merge pre-hydration creations/renames/deletes on top of disk playlists so cold-start
            // mutations never wipe existing playlists from disk.
            val memById = _userPlaylists.value.associateBy { it.id }
            val merged = ArrayList<UserPlaylistInfo>(userLists.size + _userPlaylists.value.size)
            val seen = HashSet<String>()
            for (diskPl in userLists) {
              if (diskPl.id in preHydrationDeletedUserIds) continue
              val effective = memById[diskPl.id] ?: diskPl
              if (seen.add(effective.id)) merged.add(effective)
            }
            for (memPl in _userPlaylists.value) {
              if (memPl.id !in preHydrationDeletedUserIds && seen.add(memPl.id)) {
                merged.add(memPl)
              }
            }
            merged
          } else {
            userLists
          }
          _userPlaylists.value = effectiveUserLists

          val effectiveIds = (BUILTIN_IDS + effectiveUserLists.map { it.id }).distinct()
          for (id in effectiveIds) {
            val diskTracks = loaded[id].orEmpty()
            if (id in preHydrationReplacedLists) {
              // Explicit full replacement (e.g. backup/sync restore) takes precedence.
              continue
            } else if (id in locallyMutatedLists) {
              val memTracks = tracksCache[id].orEmpty()
              val removed = preHydrationRemovedTracks[id].orEmpty()
              val seenTrackIds = HashSet<String>(memTracks.size + diskTracks.size)
              val mergedTracks = ArrayList<MusicTrack>(memTracks.size + diskTracks.size)
              for (t in memTracks) {
                if (t.id !in removed && seenTrackIds.add(t.id)) mergedTracks.add(t)
              }
              for (t in diskTracks) {
                if (t.id !in removed && seenTrackIds.add(t.id)) mergedTracks.add(t)
              }
              tracksCache[id] = if (id == LIST_ID_DEFAULT) mergedTracks.take(MAX_DEFAULT_HISTORY) else mergedTracks
            } else {
              tracksCache[id] = diskTracks
            }
          }
          if (_selectedListId.value !in tracksCache.keys && _selectedListId.value !in effectiveIds) {
            _selectedListId.value = LIST_ID_LOVE
          }
          initialHydrationDone = true
          locallyMutatedLists.clear()
          preHydrationReplacedLists.clear()
          preHydrationDeletedUserIds.clear()
          preHydrationRemovedTracks.clear()
          userListsMutated = false
        } else {
          tracksCache.clear()
          tracksCache.putAll(loaded)
          _userPlaylists.value = userLists
          if (_selectedListId.value !in loaded.keys) {
            _selectedListId.value = LIST_ID_LOVE
          }
          initialHydrationDone = true
          locallyMutatedLists.clear()
          preHydrationReplacedLists.clear()
          preHydrationDeletedUserIds.clear()
          preHydrationRemovedTracks.clear()
          userListsMutated = false
        }
        publishFlowsLocked()
      }
      } finally {
        initialHydrationDeferred.complete(Unit)
      }
    }
  }

  /**
   * Synchronously and atomically applies restored/synced playlists to SQLite and in-memory state
   * without async `refreshAll()` races, while cleaning up orphaned tracks of deleted user playlists.
   * Callers should invoke this on a background/IO thread.
   */
  fun applyRestoredPlaylists(
    defaultTracks: List<MusicTrack>? = null,
    loveTracks: List<MusicTrack>? = null,
    userLists: List<Pair<UserPlaylistInfo, List<MusicTrack>>>? = null,
  ) {
    val dedupedDefault = defaultTracks?.distinctBy { it.id }
    val dedupedLove = loveTracks?.distinctBy { it.id }
    val dedupedUsers = userLists?.filter { (info, _) -> info.id !in BUILTIN_IDS }
      ?.map { (info, tracks) -> info to tracks.distinctBy { it.id } }

    val obsoleteUserIds = if (dedupedUsers != null) {
      val newIds = dedupedUsers.mapTo(HashSet()) { it.first.id }
      val existingFromMemory = synchronized(stateLock) { _userPlaylists.value.map { it.id } }
      val existingFromDisk = parseUserListJson(storageEngine.getItem(KEY_USER_LIST)).map { it.id }
      (existingFromMemory + existingFromDisk).distinct().filter { it !in newIds && it !in BUILTIN_IDS }
    } else {
      emptyList()
    }

    val defaultJson = dedupedDefault?.let { list ->
      JSONArray().apply { list.forEach { put(it.toStorageJson()) } }.toString()
    }
    val loveJson = dedupedLove?.let { list ->
      JSONArray().apply { list.forEach { put(it.toStorageJson()) } }.toString()
    }
    val userMetaJson = dedupedUsers?.let { lists ->
      serializeUserListJson(lists.map { it.first })
    }
    val userTracksJsonMap = dedupedUsers?.associate { (info, tracks) ->
      info.id to JSONArray().apply { tracks.forEach { put(it.toStorageJson()) } }.toString()
    }

    synchronized(dbWriteLock) {
      storageEngine.restorePlaylistsTransaction(
        defaultTracksJson = defaultJson,
        loveTracksJson = loveJson,
        userListMetaKey = KEY_USER_LIST,
        userListMetaJson = userMetaJson,
        userListTracksById = userTracksJsonMap,
        obsoleteUserListIds = obsoleteUserIds,
      )
    }

    synchronized(stateLock) {
      if (dedupedDefault != null) {
        tracksCache[LIST_ID_DEFAULT] = dedupedDefault
        if (!initialHydrationDone) {
          locallyMutatedLists.add(LIST_ID_DEFAULT)
          preHydrationReplacedLists.add(LIST_ID_DEFAULT)
        }
      }
      if (dedupedLove != null) {
        tracksCache[LIST_ID_LOVE] = dedupedLove
        if (!initialHydrationDone) {
          locallyMutatedLists.add(LIST_ID_LOVE)
          preHydrationReplacedLists.add(LIST_ID_LOVE)
        }
      }
      if (dedupedUsers != null) {
        for (oldId in obsoleteUserIds) {
          tracksCache.remove(oldId)
          if (!initialHydrationDone) preHydrationDeletedUserIds.add(oldId)
        }
        val infos = dedupedUsers.map { it.first }
        _userPlaylists.value = infos
        if (!initialHydrationDone) userListsMutated = true
        for ((info, tracks) in dedupedUsers) {
          tracksCache[info.id] = tracks
          if (!initialHydrationDone) {
            locallyMutatedLists.add(info.id)
            preHydrationReplacedLists.add(info.id)
          }
        }
        val validIds = BUILTIN_IDS + infos.map { it.id }
        if (_selectedListId.value !in validIds) {
          _selectedListId.value = LIST_ID_LOVE
        }
      }
      publishFlowsLocked()
    }
  }

  fun refreshFavorites() {
    scope.launch(storageEngine.ioWriteDispatcher) {
      val tracks = parseTracksArray(storageEngine.getPlaylistTracksJson(LIST_ID_LOVE))
      synchronized(stateLock) {
        tracksCache[LIST_ID_LOVE] = tracks
        publishFlowsLocked()
      }
    }
  }

  fun selectPlaylist(listId: String) {
    synchronized(stateLock) {
      if (_selectedListId.value == listId) return
      _selectedListId.value = listId
      _activeTracks.value = tracksCache[listId].orEmpty()
    }
  }

  fun getTracksSnapshot(listId: String): List<MusicTrack> {
    synchronized(stateLock) {
      return tracksCache[listId].orEmpty()
    }
  }

  fun isFavorite(trackId: String): Boolean = trackId in _favoriteIds.value

  fun toggleFavorite(track: MusicTrack): Boolean {
    val currentlyFav = isFavorite(track.id)
    if (currentlyFav) {
      removeTracksFromPlaylist(LIST_ID_LOVE, listOf(track.id))
      return false
    } else {
      addTracksToPlaylist(LIST_ID_LOVE, listOf(track), atTop = true)
      return true
    }
  }

  fun recordPlayedTrack(track: MusicTrack) {
    synchronized(stateLock) {
      val existing = tracksCache[LIST_ID_DEFAULT].orEmpty().filterNot { it.id == track.id }
      val updated = (listOf(track) + existing).take(MAX_DEFAULT_HISTORY)
      tracksCache[LIST_ID_DEFAULT] = updated
      if (!initialHydrationDone) locallyMutatedLists.add(LIST_ID_DEFAULT)
      publishFlowsLocked()
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      synchronized(dbWriteLock) {
        storageEngine.removePlaylistTracks(LIST_ID_DEFAULT, listOf(track.id))
        val arr = JSONArray().put(track.toStorageJson()).toString()
        storageEngine.addPlaylistTracks(LIST_ID_DEFAULT, arr, atTop = true)
        val latestOrdered = synchronized(stateLock) { tracksCache[LIST_ID_DEFAULT].orEmpty() }
        if (latestOrdered.size >= MAX_DEFAULT_HISTORY) {
          val keptIds = latestOrdered.mapTo(HashSet()) { it.id }
          val stale = parseTracksArray(storageEngine.getPlaylistTracksJson(LIST_ID_DEFAULT))
            .filter { it.id !in keptIds }
            .map { it.id }
          if (stale.isNotEmpty()) {
            storageEngine.removePlaylistTracks(LIST_ID_DEFAULT, stale)
          }
        }
      }
    }
    onLocalPlaylistMutated?.invoke()
  }

  fun createUserPlaylist(
    name: String,
    source: String? = null,
    sourceListId: String? = null,
    initialTracks: List<MusicTrack> = emptyList(),
  ): UserPlaylistInfo {
    val cleanName = name.trim().ifBlank { "My Playlist" }
    val existing = sourceListId?.let { srcList ->
      _userPlaylists.value.firstOrNull { it.source == source && it.sourceListId == srcList }
    }
    if (existing != null) {
      if (initialTracks.isNotEmpty()) {
        addTracksToPlaylist(existing.id, initialTracks, atTop = false)
      }
      return existing
    }

    val info = UserPlaylistInfo(
      id = "userlist_${UUID.randomUUID().toString().replace("-", "").take(12)}",
      name = cleanName,
      source = source,
      sourceListId = sourceListId,
      locationUpdateTime = if (!sourceListId.isNullOrBlank()) System.currentTimeMillis() else null,
    )
    val distinctInitial = initialTracks.distinctBy { it.id }
    synchronized(stateLock) {
      val next = _userPlaylists.value + info
      _userPlaylists.value = next
      if (!initialHydrationDone) userListsMutated = true
      tracksCache[info.id] = distinctInitial
      if (!initialHydrationDone) {
        locallyMutatedLists.add(info.id)
        preHydrationReplacedLists.add(info.id)
      }
      publishFlowsLocked()
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      // Read latest merged user playlists AFTER init hydration has completed on ioWriteDispatcher.
      val latestLists = synchronized(stateLock) { _userPlaylists.value }
      synchronized(dbWriteLock) {
        storageEngine.setItem(KEY_USER_LIST, serializeUserListJson(latestLists))
        if (distinctInitial.isNotEmpty()) {
          val arr = JSONArray()
          distinctInitial.forEach { arr.put(it.toStorageJson()) }
          storageEngine.overwritePlaylistTracks(info.id, arr.toString())
        }
      }
    }
    onLocalPlaylistMutated?.invoke()
    return info
  }

  fun renameUserPlaylist(listId: String, newName: String) {
    val cleanName = newName.trim()
    if (cleanName.isEmpty() || listId in BUILTIN_IDS) return
    synchronized(stateLock) {
      val next = _userPlaylists.value.map {
        if (it.id == listId) it.copy(name = cleanName) else it
      }
      _userPlaylists.value = next
      if (!initialHydrationDone) userListsMutated = true
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      val latestLists = synchronized(stateLock) { _userPlaylists.value }
      synchronized(dbWriteLock) {
        storageEngine.setItem(KEY_USER_LIST, serializeUserListJson(latestLists))
      }
    }
    onLocalPlaylistMutated?.invoke()
  }

  fun deleteUserPlaylist(listId: String) {
    if (listId in BUILTIN_IDS) return
    synchronized(stateLock) {
      val next = _userPlaylists.value.filterNot { it.id == listId }
      _userPlaylists.value = next
      if (!initialHydrationDone) {
        userListsMutated = true
        preHydrationDeletedUserIds.add(listId)
      }
      tracksCache.remove(listId)
      if (!initialHydrationDone) locallyMutatedLists.add(listId)
      if (_selectedListId.value == listId) {
        _selectedListId.value = LIST_ID_LOVE
      }
      publishFlowsLocked()
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      val latestLists = synchronized(stateLock) { _userPlaylists.value }
      synchronized(dbWriteLock) {
        storageEngine.setItem(KEY_USER_LIST, serializeUserListJson(latestLists))
        storageEngine.clearPlaylistTracks(listOf(listId))
      }
    }
    onLocalPlaylistMutated?.invoke()
  }

  fun moveUserPlaylist(listId: String, moveUp: Boolean) {
    if (listId in BUILTIN_IDS) return
    synchronized(stateLock) {
      val current = _userPlaylists.value.toMutableList()
      val idx = current.indexOfFirst { it.id == listId }
      if (idx < 0) return
      val target = if (moveUp) idx - 1 else idx + 1
      if (target !in current.indices) return
      val item = current.removeAt(idx)
      current.add(target, item)
      _userPlaylists.value = current
      if (!initialHydrationDone) userListsMutated = true
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      val latestLists = synchronized(stateLock) { _userPlaylists.value }
      synchronized(dbWriteLock) {
        storageEngine.setItem(KEY_USER_LIST, serializeUserListJson(latestLists))
      }
    }
    onLocalPlaylistMutated?.invoke()
  }

  fun reorderUserPlaylists(orderedIds: List<String>) {
    synchronized(stateLock) {
      val current = _userPlaylists.value
      val reordered = computeReorderedUserPlaylists(current, orderedIds)
      if (reordered.map { it.id } == current.map { it.id }) return
      _userPlaylists.value = reordered
      if (!initialHydrationDone) userListsMutated = true
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      val latestLists = synchronized(stateLock) { _userPlaylists.value }
      synchronized(dbWriteLock) {
        storageEngine.setItem(KEY_USER_LIST, serializeUserListJson(latestLists))
      }
    }
    onLocalPlaylistMutated?.invoke()
  }

  fun touchPlaylistUpdateTime(
    listId: String,
    updatedTimeMs: Long = System.currentTimeMillis(),
  ) {
    if (listId in BUILTIN_IDS) return
    synchronized(stateLock) {
      val current = _userPlaylists.value
      if (current.none { it.id == listId }) return
      val nextLists = current.map {
        if (it.id == listId) it.copy(locationUpdateTime = updatedTimeMs) else it
      }
      _userPlaylists.value = nextLists
      if (!initialHydrationDone) userListsMutated = true
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      val latestLists = synchronized(stateLock) { _userPlaylists.value }
      synchronized(dbWriteLock) {
        storageEngine.setItem(KEY_USER_LIST, serializeUserListJson(latestLists))
      }
    }
  }

  fun updateOnlinePlaylistTracks(
    listId: String,
    tracks: List<MusicTrack>,
    updatedTimeMs: Long = System.currentTimeMillis(),
  ) {
    if (listId in BUILTIN_IDS) return
    val deduped = tracks.distinctBy { it.id }
    synchronized(stateLock) {
      tracksCache[listId] = deduped
      if (!initialHydrationDone) {
        locallyMutatedLists.add(listId)
        preHydrationReplacedLists.add(listId)
      }
      val nextLists = _userPlaylists.value.map {
        if (it.id == listId) it.copy(locationUpdateTime = updatedTimeMs) else it
      }
      _userPlaylists.value = nextLists
      if (!initialHydrationDone) userListsMutated = true
      publishFlowsLocked()
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      val latestLists = synchronized(stateLock) { _userPlaylists.value }
      synchronized(dbWriteLock) {
        storageEngine.setItem(KEY_USER_LIST, serializeUserListJson(latestLists))
        val arr = JSONArray()
        deduped.forEach { arr.put(it.toStorageJson()) }
        storageEngine.overwritePlaylistTracks(listId, arr.toString())
      }
    }
    onLocalPlaylistMutated?.invoke()
  }

  fun addTracksToPlaylist(
    listId: String,
    tracks: List<MusicTrack>,
    atTop: Boolean = true,
  ): Int {
    if (tracks.isEmpty()) return 0
    val toInsert = synchronized(stateLock) {
      val current = tracksCache[listId].orEmpty()
      val existingIds = current.mapTo(HashSet()) { it.id }
      val fresh = tracks.distinctBy { it.id }.filter { it.id !in existingIds }
      if (fresh.isEmpty()) return 0
      tracksCache[listId] = if (atTop) fresh + current else current + fresh
      if (!initialHydrationDone) locallyMutatedLists.add(listId)
      publishFlowsLocked()
      fresh
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      synchronized(dbWriteLock) {
        val arr = JSONArray()
        toInsert.forEach { arr.put(it.toStorageJson()) }
        storageEngine.addPlaylistTracks(listId, arr.toString(), atTop = atTop)
      }
    }
    if (isSyncablePlaylist(listId)) onLocalPlaylistMutated?.invoke()
    return toInsert.size
  }

  fun replacePlaylistTracks(listId: String, tracks: List<MusicTrack>) {
    val deduped = tracks.distinctBy { it.id }
    synchronized(stateLock) {
      tracksCache[listId] = deduped
      if (!initialHydrationDone) {
        locallyMutatedLists.add(listId)
        preHydrationReplacedLists.add(listId)
      }
      publishFlowsLocked()
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      synchronized(dbWriteLock) {
        val arr = JSONArray()
        deduped.forEach { arr.put(it.toStorageJson()) }
        storageEngine.overwritePlaylistTracks(listId, arr.toString())
      }
    }
    if (isSyncablePlaylist(listId)) onLocalPlaylistMutated?.invoke()
  }

  fun removeTracksFromPlaylist(listId: String, trackIds: Collection<String>) {
    val idSet = trackIds.toHashSet()
    if (idSet.isEmpty()) return
    synchronized(stateLock) {
      val current = tracksCache[listId].orEmpty()
      val filtered = current.filterNot { it.id in idSet }
      if (!initialHydrationDone) {
        locallyMutatedLists.add(listId)
        preHydrationRemovedTracks.getOrPut(listId) { HashSet() }.addAll(idSet)
      }
      if (filtered.size != current.size) {
        tracksCache[listId] = filtered
        publishFlowsLocked()
      } else if (initialHydrationDone) {
        return
      }
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      synchronized(dbWriteLock) {
        storageEngine.removePlaylistTracks(listId, idSet.toList())
      }
    }
    if (isSyncablePlaylist(listId)) onLocalPlaylistMutated?.invoke()
  }

  fun moveTracksBetweenPlaylists(
    fromListId: String,
    toListId: String,
    tracks: List<MusicTrack>,
  ) {
    if (tracks.isEmpty() || fromListId == toListId) return
    addTracksToPlaylist(toListId, tracks, atTop = true)
    removeTracksFromPlaylist(fromListId, tracks.map { it.id })
  }

  fun updateTrackMetadata(track: MusicTrack, listIds: Collection<String> = emptyList()) {
    val updates = synchronized(stateLock) {
      val matched = ArrayList<Pair<String, MusicTrack>>()
      val candidates = if (listIds.isEmpty()) tracksCache.keys.toList() else listIds.toList()
      for (lid in candidates) {
        val list = tracksCache[lid] ?: continue
        var changed = false
        var mergedForList: MusicTrack? = null
        val updated = list.map { item ->
          if (item.id == track.id) {
            changed = true
            val merged = track.copy(
              localFilePath = track.localFilePath?.takeIf { it.isNotBlank() } ?: item.localFilePath,
              localExt = track.localExt?.takeIf { it.isNotBlank() } ?: item.localExt,
              localLyric = if (track.localFilePath.isNullOrBlank() && track.localLyric == null) {
                item.localLyric
              } else {
                track.localLyric
              },
            )
            mergedForList = merged
            merged
          } else {
            item
          }
        }
        if (changed && mergedForList != null) {
          tracksCache[lid] = updated
          if (!initialHydrationDone) locallyMutatedLists.add(lid)
          matched.add(lid to mergedForList!!)
        }
      }
      if (matched.isNotEmpty()) publishFlowsLocked()
      matched
    }
    if (updates.isEmpty()) return
    scope.launch(storageEngine.ioWriteDispatcher) {
      synchronized(dbWriteLock) {
        val arr = JSONArray()
        for ((lid, mergedTrack) in updates) {
          arr.put(JSONObject().apply {
            put("id", lid)
            put("musicInfo", mergedTrack.toStorageJson())
          })
        }
        storageEngine.updatePlaylistTracks(arr.toString())
      }
    }
    if (updates.any { isSyncablePlaylist(it.first) }) onLocalPlaylistMutated?.invoke()
  }

  fun clearDownloadedLocalFilePaths(trackIds: Collection<String>) {
    val idSet = trackIds.toHashSet()
    if (idSet.isEmpty()) return
    val updates = synchronized(stateLock) {
      val matched = ArrayList<Pair<String, MusicTrack>>()
      for (lid in tracksCache.keys.toList()) {
        if (lid == LIST_ID_LOCAL || lid == LIST_ID_DOWNLOAD) continue
        val list = tracksCache[lid] ?: continue
        var changed = false
        val updated = list.map { item ->
          if (item.id in idSet && item.source != "local" && (!item.localFilePath.isNullOrBlank() || !item.localExt.isNullOrBlank())) {
            changed = true
            val cleared = item.copy(localFilePath = null, localExt = null)
            matched.add(lid to cleared)
            cleared
          } else {
            item
          }
        }
        if (changed) {
          tracksCache[lid] = updated
          if (!initialHydrationDone) locallyMutatedLists.add(lid)
        }
      }
      if (matched.isNotEmpty()) publishFlowsLocked()
      matched
    }
    if (updates.isEmpty()) return
    scope.launch(storageEngine.ioWriteDispatcher) {
      synchronized(dbWriteLock) {
        val arr = JSONArray()
        for ((lid, clearedTrack) in updates) {
          arr.put(JSONObject().apply {
            put("id", lid)
            put("musicInfo", clearedTrack.toStorageJson())
          })
        }
        storageEngine.updatePlaylistTracks(arr.toString())
      }
    }
    if (updates.any { isSyncablePlaylist(it.first) }) onLocalPlaylistMutated?.invoke()
  }

  fun updateTrackCover(trackId: String, img: String) {
    if (trackId.isBlank() || img.isBlank()) return
    val updates = synchronized(stateLock) {
      val matched = ArrayList<Pair<String, MusicTrack>>()
      for (lid in tracksCache.keys.toList()) {
        val list = tracksCache[lid] ?: continue
        var changed = false
        var updatedItem: MusicTrack? = null
        val updated = list.map { item ->
          if (item.id == trackId && item.img.isNullOrBlank()) {
            changed = true
            val copy = item.copy(img = img)
            updatedItem = copy
            copy
          } else {
            item
          }
        }
        if (changed && updatedItem != null) {
          tracksCache[lid] = updated
          if (!initialHydrationDone) locallyMutatedLists.add(lid)
          matched.add(lid to updatedItem!!)
        }
      }
      if (matched.isNotEmpty()) publishFlowsLocked()
      matched
    }
    if (updates.isEmpty()) return
    scope.launch(storageEngine.ioWriteDispatcher) {
      synchronized(dbWriteLock) {
        val arr = JSONArray()
        for ((lid, updatedTrack) in updates) {
          arr.put(JSONObject().apply {
            put("id", lid)
            put("musicInfo", updatedTrack.toStorageJson())
          })
        }
        storageEngine.updatePlaylistTracks(arr.toString())
      }
    }
  }

  fun moveTrackOrder(listId: String, trackId: String, delta: Int) {
    val orderedIds = synchronized(stateLock) {
      val current = tracksCache[listId]?.toMutableList() ?: return
      val idx = current.indexOfFirst { it.id == trackId }
      if (idx < 0) return
      val target = if (delta == Int.MIN_VALUE) {
        0
      } else {
        (idx + delta).coerceIn(0, current.lastIndex)
      }
      if (target == idx) return
      val moved = current.removeAt(idx)
      current.add(target, moved)
      tracksCache[listId] = current
      if (!initialHydrationDone) locallyMutatedLists.add(listId)
      publishFlowsLocked()
      current.map { it.id }
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      synchronized(dbWriteLock) {
        storageEngine.reorderPlaylistTracks(listId, orderedIds)
      }
    }
    if (isSyncablePlaylist(listId)) onLocalPlaylistMutated?.invoke()
  }

  fun reorderPlaylistTracks(listId: String, orderedTrackIds: List<String>) {
    val orderedIds = synchronized(stateLock) {
      val current = tracksCache[listId] ?: return
      val reordered = computeReorderedTracks(current, orderedTrackIds)
      if (reordered.map { it.id } == current.map { it.id }) return
      tracksCache[listId] = reordered
      if (!initialHydrationDone) locallyMutatedLists.add(listId)
      publishFlowsLocked()
      reordered.map { it.id }
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      synchronized(dbWriteLock) {
        storageEngine.reorderPlaylistTracks(listId, orderedIds)
      }
    }
    if (isSyncablePlaylist(listId)) onLocalPlaylistMutated?.invoke()
  }

  fun sortPlaylist(
    listId: String,
    field: PlaylistSortField,
    order: PlaylistSortOrder,
  ) {
    val orderedIds = synchronized(stateLock) {
      val current = tracksCache[listId].orEmpty()
      if (current.size <= 1) return
      val sorted = sortTracks(current, field, order)
      tracksCache[listId] = sorted
      if (!initialHydrationDone) locallyMutatedLists.add(listId)
      publishFlowsLocked()
      sorted.map { it.id }
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      synchronized(dbWriteLock) {
        storageEngine.reorderPlaylistTracks(listId, orderedIds)
      }
    }
    if (isSyncablePlaylist(listId)) onLocalPlaylistMutated?.invoke()
  }

  private fun publishFlowsLocked() {
    val love = tracksCache[LIST_ID_LOVE].orEmpty()
    _favoriteTracks.value = love
    _favoriteIds.value = love.mapTo(HashSet()) { it.id }

    val downloads = tracksCache[LIST_ID_DOWNLOAD].orEmpty()
    _downloadedTracks.value = downloads
    _downloadedTrackIds.value = downloads.mapTo(HashSet()) { it.id }

    _localTracks.value = tracksCache[LIST_ID_LOCAL].orEmpty()
    _activeTracks.value = tracksCache[_selectedListId.value].orEmpty()

    val counts = LinkedHashMap<String, Int>(tracksCache.size)
    val covers = LinkedHashMap<String, String?>(tracksCache.size)
    for ((k, v) in tracksCache) {
      counts[k] = v.size
      covers[k] = v.firstOrNull { !it.img.isNullOrBlank() }?.img
    }
    _playlistCounts.value = counts
    _playlistCovers.value = covers
  }

  private fun parseTracksArray(rawJson: String): List<MusicTrack> {
    if (rawJson.isBlank()) return emptyList()
    return try {
      val arr = JSONArray(rawJson)
      val out = ArrayList<MusicTrack>(arr.length())
      for (i in 0 until arr.length()) {
        val t = arr.optJSONObject(i)?.let { MusicTrack.fromStorageJson(it) } ?: continue
        out.add(t)
      }
      out.distinctBy { it.id }
    } catch (_: Exception) {
      emptyList()
    }
  }
}

internal data class OnlinePlaylistFetchResult(
  val info: SongListDetailInfo?,
  val tracks: List<MusicTrack>,
)

internal fun normalizePlaylistSourceListId(
  source: String,
  rawInput: String,
  miguExtractor: (String) -> String? = { null },
): String {
  val trimmed = rawInput.trim()
  if (trimmed.isEmpty()) return ""
  return if (source == "mg") {
    miguExtractor(trimmed)?.takeIf { it.isNotBlank() } ?: trimmed
  } else {
    Regex("""(?:id|disstid|playlistId)=(\d+)""").find(trimmed)?.groupValues?.getOrNull(1)
      ?: Regex("""/playlist/(\d+)""").find(trimmed)?.groupValues?.getOrNull(1)
      ?: trimmed
  }
}

internal suspend fun fetchOnlinePlaylistFull(
  fetchPage: suspend (page: Int) -> SongListDetailResult,
  maxPages: Int = 10,
  maxTracks: Int = 2000,
): OnlinePlaylistFetchResult {
  val seen = LinkedHashSet<String>()
  val all = ArrayList<MusicTrack>()
  var firstInfo: SongListDetailInfo? = null
  var knownTotal = 0
  var page = 1
  while (page <= maxPages && all.size < maxTracks) {
    val res = fetchPage(page)
    if (page == 1) {
      firstInfo = res.info
    }
    if (res.total > knownTotal) {
      knownTotal = res.total
    }
    val before = all.size
    for (track in res.list) {
      if (seen.add(track.id)) {
        all.add(track)
        if (all.size >= maxTracks) break
      }
    }
    val addedThisPage = all.size - before
    val pageLimit = res.limit.coerceAtLeast(1)
    val reachedByCount = if (knownTotal > 0) {
      val totalPages = kotlin.math.ceil(knownTotal.toDouble() / pageLimit.toDouble()).toInt().coerceAtLeast(1)
      all.size >= knownTotal || page >= totalPages
    } else {
      res.list.size < pageLimit
    }
    val reachedEnd = res.list.isEmpty() ||
      addedThisPage == 0 ||
      reachedByCount ||
      (page > 1 && res.page == 1)
    if (reachedEnd) break
    page += 1
  }
  return OnlinePlaylistFetchResult(info = firstInfo, tracks = all)
}

internal suspend fun fetchOnlinePlaylistTracks(
  fetchPage: suspend (page: Int) -> SongListDetailResult,
  maxPages: Int = 10,
  maxTracks: Int = 2000,
): List<MusicTrack> = fetchOnlinePlaylistFull(fetchPage, maxPages, maxTracks).tracks
