package com.startips.xmusic.data.storage

import com.startips.xmusic.data.musicsdk.MusicSdkRegistry
import com.startips.xmusic.data.musicsdk.common.LeaderboardDetailResult
import com.startips.xmusic.data.musicsdk.common.LeaderboardItem
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListDetailInfo
import com.startips.xmusic.data.musicsdk.common.SongListDetailResult
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.musicsdk.common.SongListTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

data class CachedEntry<out T>(
  val value: T,
  val cachedAtMs: Long,
) {
  fun isFresh(ttlMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
    val age = nowMs - cachedAtMs
    return age in 0L..ttlMs
  }
}

data class CachedSongListPage(
  val list: List<SongListItem>,
  val total: Int,
  val loadedPage: Int,
  val hasMore: Boolean,
)

data class CacheLookup<T>(
  val data: T,
  val isStale: Boolean,
)

data class PaginatedDetailResult<T>(
  val data: T,
  val hasMore: Boolean,
)

/**
 * Two-tier (in-memory + disk KV) browse cache for SongList, Leaderboard, and Hot Search,
 * supporting zero-frame instant tab/source switching and Stale-While-Revalidate (SWR).
 */
class BrowseCacheRepository(
  private val storageEngine: XmusicStorageEngine,
  private val musicSdkRegistry: MusicSdkRegistry,
  private val scope: CoroutineScope,
) {
  companion object {
    const val KEY_PREFIX = "@browse_cache__"
    const val KEY_INDEX = "${KEY_PREFIX}index_v1"
    const val TTL_META_MS = 6L * 60L * 60L * 1000L
    const val TTL_LIST_MS = 30L * 60L * 1000L
    private const val MAX_MEM_ENTRIES = 60
    internal const val MAX_DISK_ENTRIES = 120
    internal const val MAX_DISK_BYTES = 16L * 1024L * 1024L
    internal const val DISK_EXPIRE_MS = 7L * 24L * 60L * 60L * 1000L

    internal data class DiskCacheEntryMeta(
      val key: String,
      val touchedAtMs: Long,
      val sizeBytes: Int,
    )

    internal fun parseDiskIndexJson(raw: String?): MutableMap<String, DiskCacheEntryMeta> {
      val out = LinkedHashMap<String, DiskCacheEntryMeta>()
      if (raw.isNullOrBlank()) return out
      runCatching {
        val obj = JSONObject(raw)
        val keys = obj.keys()
        while (keys.hasNext()) {
          val k = keys.next()
          val item = obj.optJSONObject(k) ?: continue
          val ts = item.optLong("t", 0L)
          val sz = item.optInt("s", 0).coerceAtLeast(0)
          out[k] = DiskCacheEntryMeta(key = k, touchedAtMs = ts, sizeBytes = sz)
        }
      }
      return out
    }

    internal fun serializeDiskIndexJson(entries: Map<String, DiskCacheEntryMeta>): String {
      val obj = JSONObject()
      for ((k, meta) in entries) {
        obj.put(k, JSONObject().put("t", meta.touchedAtMs).put("s", meta.sizeBytes))
      }
      return obj.toString()
    }

    internal fun computeDiskEvictions(
      entries: Map<String, DiskCacheEntryMeta>,
      nowMs: Long,
      maxEntries: Int = MAX_DISK_ENTRIES,
      maxBytes: Long = MAX_DISK_BYTES,
      expireMs: Long = DISK_EXPIRE_MS,
    ): List<String> {
      val evict = ArrayList<String>()
      val remaining = ArrayList<DiskCacheEntryMeta>(entries.size)
      for (meta in entries.values) {
        val age = nowMs - meta.touchedAtMs
        if (age > expireMs || meta.touchedAtMs > nowMs + 86_400_000L) {
          evict.add(meta.key)
        } else {
          remaining.add(meta)
        }
      }
      remaining.sortWith(compareBy<DiskCacheEntryMeta>({ it.touchedAtMs }, { it.key }))
      var totalBytes = remaining.sumOf { it.sizeBytes.toLong() }
      var count = remaining.size
      var idx = 0
      while (idx < remaining.size && (count > maxEntries || (count > 1 && totalBytes > maxBytes))) {
        val victim = remaining[idx++]
        evict.add(victim.key)
        totalBytes -= victim.sizeBytes.toLong()
        count--
      }
      return evict
    }

    internal fun computeDetailHasMore(
      loadedPage: Int,
      limit: Int,
      total: Int,
      mergedCount: Int,
      lastPageCount: Int,
      addedCount: Int,
    ): Boolean {
      if (lastPageCount <= 0) return false
      if (loadedPage > 1 && addedCount <= 0) return false
      if (total <= 0 || mergedCount >= total) return false
      val effectiveLimit = limit.coerceAtLeast(1)
      val totalPages = kotlin.math.ceil(total.toDouble() / effectiveLimit).toInt().coerceAtLeast(1)
      return loadedPage < totalPages
    }

    internal fun mergeUniqueTracks(
      existing: List<MusicTrack>,
      incoming: List<MusicTrack>,
    ): Pair<List<MusicTrack>, Int> {
      if (existing.isEmpty()) {
        val seen = HashSet<String>(incoming.size)
        val unique = ArrayList<MusicTrack>(incoming.size)
        for (item in incoming) {
          if (seen.add(item.id)) unique.add(item)
        }
        return unique to unique.size
      }
      val seen = HashSet<String>(existing.size + incoming.size)
      val combined = ArrayList<MusicTrack>(existing.size + incoming.size)
      for (item in existing) {
        if (seen.add(item.id)) combined.add(item)
      }
      val baseSize = combined.size
      for (item in incoming) {
        if (seen.add(item.id)) combined.add(item)
      }
      return combined to (combined.size - baseSize)
    }

    internal fun safeKeySegment(raw: String): String {
      val trimmed = raw.trim()
      if (trimmed.isEmpty()) return "all"
      val safe = trimmed.replace(Regex("[^A-Za-z0-9._-]"), "_")
      if (safe.length <= 40 && safe == trimmed) return safe
      val digest = MessageDigest.getInstance("SHA-1")
        .digest(trimmed.toByteArray(Charsets.UTF_8))
        .take(10)
        .joinToString("") { "%02x".format(it) }
      val prefix = safe.take(16).trim('_')
      return if (prefix.isEmpty()) digest else "${prefix}_$digest"
    }

    internal fun serializeTags(entry: CachedEntry<List<SongListTag>>): String {
      val arr = JSONArray()
      for (tag in entry.value) {
        arr.put(JSONObject().apply {
          put("id", tag.id)
          put("name", tag.name)
          put("parentId", tag.parentId)
          put("parentName", tag.parentName)
          put("source", tag.source)
        })
      }
      return JSONObject().apply {
        put("ts", entry.cachedAtMs)
        put("items", arr)
      }.toString()
    }

    internal fun parseTags(raw: String?): CachedEntry<List<SongListTag>>? {
      if (raw.isNullOrBlank()) return null
      return runCatching {
        val root = JSONObject(raw)
        val ts = root.optLong("ts", 0L)
        val arr = root.optJSONArray("items") ?: return null
        val list = ArrayList<SongListTag>(arr.length())
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          val name = o.optString("name", "")
          if (name.isBlank()) continue
          list.add(
            SongListTag(
              id = o.optString("id", ""),
              name = name,
              parentId = o.optString("parentId", ""),
              parentName = o.optString("parentName", ""),
              source = o.optString("source", ""),
            ),
          )
        }
        if (list.isEmpty()) null else CachedEntry(list, ts)
      }.getOrNull()
    }

    internal fun serializeSongListPage(entry: CachedEntry<CachedSongListPage>): String {
      val arr = JSONArray()
      for (item in entry.value.list) {
        arr.put(JSONObject().apply {
          put("id", item.id)
          put("name", item.name)
          put("author", item.author)
          put("img", item.img ?: JSONObject.NULL)
          put("playCount", item.playCount ?: JSONObject.NULL)
          put("time", item.time)
          put("total", item.total)
          put("desc", item.desc ?: JSONObject.NULL)
          put("source", item.source)
        })
      }
      return JSONObject().apply {
        put("ts", entry.cachedAtMs)
        put("total", entry.value.total)
        put("loadedPage", entry.value.loadedPage)
        put("hasMore", entry.value.hasMore)
        put("items", arr)
      }.toString()
    }

    internal fun parseSongListPage(raw: String?): CachedEntry<CachedSongListPage>? {
      if (raw.isNullOrBlank()) return null
      return runCatching {
        val root = JSONObject(raw)
        val ts = root.optLong("ts", 0L)
        val arr = root.optJSONArray("items") ?: return null
        val list = ArrayList<SongListItem>(arr.length())
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          val id = o.optString("id", "")
          if (id.isBlank()) continue
          list.add(
            SongListItem(
              id = id,
              name = o.optString("name", ""),
              author = o.optString("author", ""),
              img = o.opt("img")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() },
              playCount = o.opt("playCount")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() },
              time = o.optString("time", ""),
              total = o.optInt("total", 0),
              desc = o.opt("desc")?.takeIf { it !== JSONObject.NULL }?.toString(),
              source = o.optString("source", ""),
            ),
          )
        }
        if (list.isEmpty()) return null
        CachedEntry(
          value = CachedSongListPage(
            list = list,
            total = root.optInt("total", list.size),
            loadedPage = root.optInt("loadedPage", 1).coerceAtLeast(1),
            hasMore = root.optBoolean("hasMore", false),
          ),
          cachedAtMs = ts,
        )
      }.getOrNull()
    }

    internal fun serializeSongListDetail(entry: CachedEntry<SongListDetailResult>): String {
      val tracksArr = JSONArray()
      for (t in entry.value.list) {
        tracksArr.put(t.toStorageJson())
      }
      val info = entry.value.info
      val infoObj = JSONObject().apply {
        put("name", info.name)
        put("img", info.img ?: JSONObject.NULL)
        put("desc", info.desc ?: JSONObject.NULL)
        put("author", info.author)
        put("playCount", info.playCount ?: JSONObject.NULL)
      }
      return JSONObject().apply {
        put("ts", entry.cachedAtMs)
        put("page", entry.value.page)
        put("limit", entry.value.limit)
        put("total", entry.value.total)
        put("source", entry.value.source)
        put("info", infoObj)
        put("list", tracksArr)
      }.toString()
    }

    internal fun parseSongListDetail(raw: String?): CachedEntry<SongListDetailResult>? {
      if (raw.isNullOrBlank()) return null
      return runCatching {
        val root = JSONObject(raw)
        val ts = root.optLong("ts", 0L)
        val arr = root.optJSONArray("list") ?: return null
        val tracks = ArrayList<MusicTrack>(arr.length())
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          MusicTrack.fromStorageJson(obj)?.let { tracks.add(it) }
        }
        if (tracks.isEmpty()) return null
        val infoObj = root.optJSONObject("info")
        val info = SongListDetailInfo(
          name = infoObj?.optString("name", "").orEmpty(),
          img = infoObj?.opt("img")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() },
          desc = infoObj?.opt("desc")?.takeIf { it !== JSONObject.NULL }?.toString(),
          author = infoObj?.optString("author", "").orEmpty(),
          playCount = infoObj?.opt("playCount")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() },
        )
        CachedEntry(
          value = SongListDetailResult(
            list = tracks,
            page = root.optInt("page", 1),
            limit = root.optInt("limit", tracks.size),
            total = root.optInt("total", tracks.size),
            source = root.optString("source", ""),
            info = info,
          ),
          cachedAtMs = ts,
        )
      }.getOrNull()
    }

    internal fun serializeLeaderboards(entry: CachedEntry<List<LeaderboardItem>>): String {
      val arr = JSONArray()
      for (b in entry.value) {
        arr.put(JSONObject().apply {
          put("id", b.id)
          put("name", b.name)
          put("bangId", b.bangId)
          put("source", b.source)
        })
      }
      return JSONObject().apply {
        put("ts", entry.cachedAtMs)
        put("items", arr)
      }.toString()
    }

    internal fun parseLeaderboards(raw: String?): CachedEntry<List<LeaderboardItem>>? {
      if (raw.isNullOrBlank()) return null
      return runCatching {
        val root = JSONObject(raw)
        val ts = root.optLong("ts", 0L)
        val arr = root.optJSONArray("items") ?: return null
        val list = ArrayList<LeaderboardItem>(arr.length())
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          val id = o.optString("id", "")
          val bangId = o.optString("bangId", "")
          if (id.isBlank() || bangId.isBlank()) continue
          list.add(
            LeaderboardItem(
              id = id,
              name = o.optString("name", ""),
              bangId = bangId,
              source = o.optString("source", ""),
            ),
          )
        }
        if (list.isEmpty()) null else CachedEntry(list, ts)
      }.getOrNull()
    }

    internal fun serializeLeaderboardDetail(entry: CachedEntry<LeaderboardDetailResult>): String {
      val arr = JSONArray()
      for (t in entry.value.list) {
        arr.put(t.toStorageJson())
      }
      return JSONObject().apply {
        put("ts", entry.cachedAtMs)
        put("source", entry.value.source)
        put("total", entry.value.total)
        put("page", entry.value.page)
        put("limit", entry.value.limit)
        put("list", arr)
      }.toString()
    }

    internal fun parseLeaderboardDetail(raw: String?): CachedEntry<LeaderboardDetailResult>? {
      if (raw.isNullOrBlank()) return null
      return runCatching {
        val root = JSONObject(raw)
        val ts = root.optLong("ts", 0L)
        val arr = root.optJSONArray("list") ?: return null
        val tracks = ArrayList<MusicTrack>(arr.length())
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          MusicTrack.fromStorageJson(obj)?.let { tracks.add(it) }
        }
        if (tracks.isEmpty()) return null
        CachedEntry(
          value = LeaderboardDetailResult(
            source = root.optString("source", ""),
            list = tracks,
            total = root.optInt("total", tracks.size),
            page = root.optInt("page", 1),
            limit = root.optInt("limit", tracks.size),
          ),
          cachedAtMs = ts,
        )
      }.getOrNull()
    }
  }

  private val tagsCache = ConcurrentHashMap<String, CachedEntry<List<SongListTag>>>()
  private val songListCache = ConcurrentHashMap<String, CachedEntry<CachedSongListPage>>()
  private val songListDetailCache = ConcurrentHashMap<String, CachedEntry<SongListDetailResult>>()
  private val boardsCache = ConcurrentHashMap<String, CachedEntry<List<LeaderboardItem>>>()
  private val boardDetailCache = ConcurrentHashMap<String, CachedEntry<LeaderboardDetailResult>>()
  private val hotSearchCache = ConcurrentHashMap<String, CachedEntry<List<String>>>()

  @Volatile
  var lastSongListSource: String = "wy"

  private val lastSongListTagBySource = ConcurrentHashMap<String, String>()

  @Volatile
  var lastLeaderboardSource: String = "wy"

  private val lastLeaderboardIdBySource = ConcurrentHashMap<String, String>()

  fun getLastSongListTag(source: String): String = lastSongListTagBySource[source] ?: ""

  fun setLastSongListTag(source: String, tagId: String) {
    lastSongListTagBySource[source] = tagId
  }

  fun getLastLeaderboardId(source: String): String? = lastLeaderboardIdBySource[source]

  fun setLastLeaderboardId(source: String, boardId: String) {
    lastLeaderboardIdBySource[source] = boardId
  }

  // ---- Synchronous memory peekers (0ms tab switch restoration) ----

  fun peekTags(source: String): CachedEntry<List<SongListTag>>? = tagsCache[source]

  fun peekSongList(source: String, tagId: String, sortId: String = "hot"): CachedEntry<CachedSongListPage>? =
    songListCache[songListMemKey(source, sortId, tagId)]

  fun peekSongListDetail(source: String, playlistId: String): CachedEntry<SongListDetailResult>? =
    songListDetailCache[detailMemKey(source, playlistId)]

  fun peekLeaderboards(source: String): CachedEntry<List<LeaderboardItem>>? = boardsCache[source]

  fun peekLeaderboardDetail(source: String, bangId: String): CachedEntry<LeaderboardDetailResult>? =
    boardDetailCache[detailMemKey(source, bangId)]

  fun peekHotSearch(source: String): CachedEntry<List<String>>? = hotSearchCache[source]

  // ---- Disk-fallback cache readers ----

  suspend fun readCachedTags(source: String): CacheLookup<List<SongListTag>>? {
    tagsCache[source]?.let { return CacheLookup(it.value, isStale = !it.isFresh(TTL_META_MS)) }
    val diskEntry = withContext(Dispatchers.IO) {
      parseTags(storageEngine.getItem(tagsDiskKey(source)))
    } ?: return null
    tagsCache[source] = diskEntry
    return CacheLookup(diskEntry.value, isStale = !diskEntry.isFresh(TTL_META_MS))
  }

  suspend fun readCachedSongList(
    source: String,
    tagId: String,
    sortId: String = "hot",
  ): CacheLookup<CachedSongListPage>? {
    val mKey = songListMemKey(source, sortId, tagId)
    songListCache[mKey]?.let { return CacheLookup(it.value, isStale = !it.isFresh(TTL_LIST_MS)) }
    val diskEntry = withContext(Dispatchers.IO) {
      parseSongListPage(storageEngine.getItem(songListDiskKey(source, sortId, tagId)))
    } ?: return null
    putBounded(songListCache, mKey, diskEntry)
    return CacheLookup(diskEntry.value, isStale = !diskEntry.isFresh(TTL_LIST_MS))
  }

  suspend fun readCachedSongListDetail(
    source: String,
    playlistId: String,
  ): CacheLookup<SongListDetailResult>? {
    val mKey = detailMemKey(source, playlistId)
    songListDetailCache[mKey]?.let { return CacheLookup(it.value, isStale = !it.isFresh(TTL_LIST_MS)) }
    val diskEntry = withContext(Dispatchers.IO) {
      parseSongListDetail(storageEngine.getItem(songListDetailDiskKey(source, playlistId)))
    } ?: return null
    putBounded(songListDetailCache, mKey, diskEntry)
    return CacheLookup(diskEntry.value, isStale = !diskEntry.isFresh(TTL_LIST_MS))
  }

  suspend fun readCachedLeaderboards(source: String): CacheLookup<List<LeaderboardItem>>? {
    boardsCache[source]?.let { return CacheLookup(it.value, isStale = !it.isFresh(TTL_META_MS)) }
    val diskEntry = withContext(Dispatchers.IO) {
      parseLeaderboards(storageEngine.getItem(boardsDiskKey(source)))
    } ?: return null
    boardsCache[source] = diskEntry
    return CacheLookup(diskEntry.value, isStale = !diskEntry.isFresh(TTL_META_MS))
  }

  suspend fun readCachedLeaderboardDetail(
    source: String,
    bangId: String,
  ): CacheLookup<LeaderboardDetailResult>? {
    val mKey = detailMemKey(source, bangId)
    boardDetailCache[mKey]?.let { return CacheLookup(it.value, isStale = !it.isFresh(TTL_LIST_MS)) }
    val diskEntry = withContext(Dispatchers.IO) {
      parseLeaderboardDetail(storageEngine.getItem(boardDetailDiskKey(source, bangId)))
    } ?: return null
    putBounded(boardDetailCache, mKey, diskEntry)
    return CacheLookup(diskEntry.value, isStale = !diskEntry.isFresh(TTL_LIST_MS))
  }

  // ---- Network fetchers with write-through memory + async disk persistence ----

  suspend fun fetchTags(source: String, forceRefresh: Boolean = false): List<SongListTag> {
    if (!forceRefresh) {
      readCachedTags(source)?.takeIf { !it.isStale }?.let { return it.data }
    }
    val sdk = musicSdkRegistry.get(source) ?: musicSdkRegistry.wy
    val tags = sdk.getSongListTags().hotTags
    if (tags.isNotEmpty()) {
      val entry = CachedEntry(tags, System.currentTimeMillis())
      tagsCache[source] = entry
      saveDiskAsync(tagsDiskKey(source)) { serializeTags(entry) }
    }
    return tags
  }

  suspend fun fetchSongListPage(
    source: String,
    tagId: String,
    page: Int,
    sortId: String = "hot",
    forceRefresh: Boolean = false,
  ): CachedSongListPage {
    val mKey = songListMemKey(source, sortId, tagId)
    if (page == 1 && !forceRefresh) {
      readCachedSongList(source, tagId, sortId)?.takeIf { !it.isStale }?.let { return it.data }
    }
    val sdk = musicSdkRegistry.get(source) ?: musicSdkRegistry.wy
    val res = sdk.getSongLists(sortId = sortId, tagId = tagId, page = page)
    val prevSize = if (page <= 1) 0 else songListCache[mKey]?.value?.list?.size ?: 0
    val mergedList = if (page <= 1) {
      res.list
    } else {
      val prev = songListCache[mKey]?.value?.list.orEmpty()
      val seen = HashSet<String>(prev.size + res.list.size)
      val combined = ArrayList<SongListItem>(prev.size + res.list.size)
      for (item in prev) {
        if (seen.add(item.id)) combined.add(item)
      }
      for (item in res.list) {
        if (seen.add(item.id)) combined.add(item)
      }
      combined
    }
    val addedCount = mergedList.size - prevSize
    val pageState = CachedSongListPage(
      list = mergedList,
      total = res.total,
      loadedPage = page,
      hasMore = mergedList.size < res.total && res.list.isNotEmpty() && (page <= 1 || addedCount > 0),
    )
    if (mergedList.isNotEmpty()) {
      val entry = CachedEntry(pageState, System.currentTimeMillis())
      putBounded(songListCache, mKey, entry)
      saveDiskAsync(songListDiskKey(source, sortId, tagId)) { serializeSongListPage(entry) }
    }
    return pageState
  }

  suspend fun fetchSongListDetailPage(
    source: String,
    playlistId: String,
    page: Int = 1,
    forceRefresh: Boolean = false,
  ): PaginatedDetailResult<SongListDetailResult> {
    val mKey = detailMemKey(source, playlistId)
    if (page <= 1 && !forceRefresh) {
      readCachedSongListDetail(source, playlistId)?.takeIf { !it.isStale }?.let { hit ->
        val d = hit.data
        return PaginatedDetailResult(
          data = d,
          hasMore = computeDetailHasMore(
            loadedPage = d.page,
            limit = d.limit,
            total = d.total,
            mergedCount = d.list.size,
            lastPageCount = d.list.size,
            addedCount = d.list.size,
          ),
        )
      }
    }
    val sdk = musicSdkRegistry.get(source) ?: musicSdkRegistry.wy
    val res = sdk.getSongListDetail(playlistId, page = page)
    val prev = if (page <= 1) null else songListDetailCache[mKey]?.value
    val (merged, addedCount) = if (page <= 1) {
      mergeUniqueTracks(emptyList(), res.list)
    } else {
      mergeUniqueTracks(prev?.list.orEmpty(), res.list)
    }
    val effectiveLimit = (if (res.limit > 0) res.limit else prev?.limit ?: merged.size).coerceAtLeast(1)
    val effectiveTotal = maxOf(res.total, prev?.total ?: 0, merged.size)
    val mergedInfo = if (res.info.name.isBlank() && prev != null) prev.info else res.info
    val mergedResult = SongListDetailResult(
      list = merged,
      page = page.coerceAtLeast(1),
      limit = effectiveLimit,
      total = effectiveTotal,
      source = res.source.ifBlank { source },
      info = mergedInfo,
    )
    if (merged.isNotEmpty()) {
      val entry = CachedEntry(mergedResult, System.currentTimeMillis())
      putBounded(songListDetailCache, mKey, entry)
      saveDiskAsync(songListDetailDiskKey(source, playlistId)) { serializeSongListDetail(entry) }
    }
    val hasMore = computeDetailHasMore(
      loadedPage = mergedResult.page,
      limit = effectiveLimit,
      total = effectiveTotal,
      mergedCount = merged.size,
      lastPageCount = res.list.size,
      addedCount = addedCount,
    )
    return PaginatedDetailResult(data = mergedResult, hasMore = hasMore)
  }

  suspend fun fetchSongListDetail(
    source: String,
    playlistId: String,
    forceRefresh: Boolean = false,
  ): SongListDetailResult = fetchSongListDetailPage(
    source = source,
    playlistId = playlistId,
    page = 1,
    forceRefresh = forceRefresh,
  ).data

  suspend fun fetchLeaderboards(source: String, forceRefresh: Boolean = false): List<LeaderboardItem> {
    if (!forceRefresh) {
      readCachedLeaderboards(source)?.takeIf { !it.isStale }?.let { return it.data }
    }
    val sdk = musicSdkRegistry.get(source) ?: musicSdkRegistry.wy
    val boards = sdk.getLeaderboards()
    if (boards.isNotEmpty()) {
      val entry = CachedEntry(boards, System.currentTimeMillis())
      boardsCache[source] = entry
      saveDiskAsync(boardsDiskKey(source)) { serializeLeaderboards(entry) }
    }
    return boards
  }

  suspend fun fetchLeaderboardDetailPage(
    source: String,
    bangId: String,
    page: Int = 1,
    forceRefresh: Boolean = false,
  ): PaginatedDetailResult<LeaderboardDetailResult> {
    val mKey = detailMemKey(source, bangId)
    if (page <= 1 && !forceRefresh) {
      readCachedLeaderboardDetail(source, bangId)?.takeIf { !it.isStale }?.let { hit ->
        val d = hit.data
        return PaginatedDetailResult(
          data = d,
          hasMore = computeDetailHasMore(
            loadedPage = d.page,
            limit = d.limit,
            total = d.total,
            mergedCount = d.list.size,
            lastPageCount = d.list.size,
            addedCount = d.list.size,
          ),
        )
      }
    }
    val sdk = musicSdkRegistry.get(source) ?: musicSdkRegistry.wy
    val res = sdk.getLeaderboardDetail(bangId, page = page)
    val prev = if (page <= 1) null else boardDetailCache[mKey]?.value
    val (merged, addedCount) = if (page <= 1) {
      mergeUniqueTracks(emptyList(), res.list)
    } else {
      mergeUniqueTracks(prev?.list.orEmpty(), res.list)
    }
    val effectiveLimit = (if (res.limit > 0) res.limit else prev?.limit ?: merged.size).coerceAtLeast(1)
    val effectiveTotal = maxOf(res.total, prev?.total ?: 0, merged.size)
    val mergedResult = LeaderboardDetailResult(
      source = res.source.ifBlank { source },
      list = merged,
      total = effectiveTotal,
      page = page.coerceAtLeast(1),
      limit = effectiveLimit,
    )
    if (merged.isNotEmpty()) {
      val entry = CachedEntry(mergedResult, System.currentTimeMillis())
      putBounded(boardDetailCache, mKey, entry)
      saveDiskAsync(boardDetailDiskKey(source, bangId)) { serializeLeaderboardDetail(entry) }
    }
    val hasMore = computeDetailHasMore(
      loadedPage = mergedResult.page,
      limit = effectiveLimit,
      total = effectiveTotal,
      mergedCount = merged.size,
      lastPageCount = res.list.size,
      addedCount = addedCount,
    )
    return PaginatedDetailResult(data = mergedResult, hasMore = hasMore)
  }

  suspend fun fetchLeaderboardDetail(
    source: String,
    bangId: String,
    forceRefresh: Boolean = false,
  ): LeaderboardDetailResult = fetchLeaderboardDetailPage(
    source = source,
    bangId = bangId,
    page = 1,
    forceRefresh = forceRefresh,
  ).data

  suspend fun fetchHotSearch(source: String, forceRefresh: Boolean = false): List<String> {
    if (!forceRefresh) {
      hotSearchCache[source]?.takeIf { it.isFresh(TTL_META_MS) }?.let { return it.value }
    }
    val sdk = musicSdkRegistry.get(source) ?: musicSdkRegistry.wy
    val words = sdk.getHotSearch()
    if (words.isNotEmpty()) {
      hotSearchCache[source] = CachedEntry(words, System.currentTimeMillis())
    }
    return words
  }

  private val diskIndexLock = Any()
  private var diskIndex: MutableMap<String, DiskCacheEntryMeta>? = null

  fun clearMemory() {
    tagsCache.clear()
    songListCache.clear()
    songListDetailCache.clear()
    boardsCache.clear()
    boardDetailCache.clear()
    hotSearchCache.clear()
    synchronized(diskIndexLock) {
      diskIndex = null
    }
  }

  /**
   * Clears both in-memory browse caches and persisted `@browse_cache__*` SQLite entries.
   * Serialized on [XmusicStorageEngine.ioWriteDispatcher] with [saveDiskAsync].
   */
  suspend fun clearAll() {
    clearMemory()
    withContext(storageEngine.ioWriteDispatcher) {
      runCatching {
        val keys = storageEngine.getAllKeys().filter { it.startsWith(KEY_PREFIX) }
        if (keys.isNotEmpty()) {
          storageEngine.multiRemove(keys)
        }
        synchronized(diskIndexLock) {
          diskIndex = null
        }
      }
    }
  }

  private fun songListMemKey(source: String, sortId: String, tagId: String): String = "$source|$sortId|$tagId"
  private fun detailMemKey(source: String, id: String): String = "$source|$id"

  private fun tagsDiskKey(source: String): String = "${KEY_PREFIX}tags__${safeKeySegment(source)}"
  private fun songListDiskKey(source: String, sortId: String, tagId: String): String =
    "${KEY_PREFIX}songlist__${safeKeySegment(source)}__${safeKeySegment(sortId)}__${safeKeySegment(tagId)}"

  private fun songListDetailDiskKey(source: String, playlistId: String): String =
    "${KEY_PREFIX}sdetail__${safeKeySegment(source)}__${safeKeySegment(playlistId)}"

  private fun boardsDiskKey(source: String): String = "${KEY_PREFIX}boards__${safeKeySegment(source)}"
  private fun boardDetailDiskKey(source: String, bangId: String): String =
    "${KEY_PREFIX}bdetail__${safeKeySegment(source)}__${safeKeySegment(bangId)}"

  private fun <V> putBounded(map: ConcurrentHashMap<String, CachedEntry<V>>, key: String, entry: CachedEntry<V>) {
    if (map.size >= MAX_MEM_ENTRIES && !map.containsKey(key)) {
      val oldestKey = map.entries.minByOrNull { it.value.cachedAtMs }?.key
      if (oldestKey != null) map.remove(oldestKey)
    }
    map[key] = entry
  }

  private fun saveDiskAsync(key: String, serializer: () -> String) {
    scope.launch(storageEngine.ioWriteDispatcher) {
      runCatching {
        val payload = serializer()
        val nowMs = System.currentTimeMillis()
        storageEngine.setItem(key, payload)
        val (toEvict, indexJson) = synchronized(diskIndexLock) {
          val index = diskIndex ?: run {
            val loaded = parseDiskIndexJson(runCatching { storageEngine.getItem(KEY_INDEX) }.getOrNull())
            if (loaded.isEmpty()) {
              runCatching { storageEngine.getAllKeys() }.getOrDefault(emptyList()).forEach { existingKey ->
                if (existingKey.startsWith(KEY_PREFIX) && existingKey != KEY_INDEX && existingKey !in loaded) {
                  loaded[existingKey] = DiskCacheEntryMeta(existingKey, nowMs - (DISK_EXPIRE_MS / 2L), 0)
                }
              }
            }
            diskIndex = loaded
            loaded
          }
          index[key] = DiskCacheEntryMeta(
            key = key,
            touchedAtMs = nowMs,
            sizeBytes = payload.toByteArray(Charsets.UTF_8).size,
          )
          val evictions = computeDiskEvictions(index, nowMs)
          evictions.forEach { index.remove(it) }
          evictions to serializeDiskIndexJson(index)
        }
        if (toEvict.isNotEmpty()) {
          storageEngine.multiRemove(toEvict)
        }
        storageEngine.setItem(KEY_INDEX, indexJson)
      }
    }
  }
}
