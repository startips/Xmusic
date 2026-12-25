package com.startips.xmusic.data.stats

import androidx.compose.runtime.Immutable
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.XmusicStorageEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.roundToLong

@Immutable
data class StatTrackEntry(
  val id: String,
  val name: String,
  val singer: String,
  val source: String,
  val img: String?,
  val playCount: Int,
  val totalSeconds: Long,
  val lastPlayedAt: Long,
  val trackJson: String? = null,
) {
  fun toMusicTrack(): MusicTrack? {
    if (!trackJson.isNullOrBlank()) {
      try {
        MusicTrack.fromStorageJson(JSONObject(trackJson))?.let { return it }
      } catch (_: Exception) {
      }
    }
    if (id.isBlank() || source.isBlank()) return null
    return MusicTrack(
      id = id,
      source = source,
      songId = id.removePrefix("${source}_"),
      name = name,
      singer = singer,
      albumName = "",
      img = img,
    )
  }
}

@Immutable
data class RecentPlayEntry(
  val id: String,
  val name: String,
  val singer: String,
  val source: String,
  val img: String?,
  val playedAt: Long,
) {
  fun toMusicTrack(): MusicTrack? {
    if (id.isBlank() || source.isBlank()) return null
    return MusicTrack(
      id = id,
      source = source,
      songId = id.removePrefix("${source}_"),
      name = name,
      singer = singer,
      albumName = "",
      img = img,
    )
  }
}

@Immutable
data class ArtistStat(
  val singer: String,
  val playCount: Int,
  val totalSeconds: Long,
)

@Immutable
data class DailyTrendPoint(
  val dateKey: String,
  val label: String,
  val seconds: Long,
)

@Immutable
data class ListeningStatsSnapshot(
  val totalSeconds: Long = 0L,
  val totalPlays: Int = 0,
  val todaySeconds: Long = 0L,
  val weekSeconds: Long = 0L,
  val streakDays: Int = 0,
  val periodSeconds: List<Long> = listOf(0L, 0L, 0L, 0L), // morning, afternoon, evening, night
  val dailySeconds: Map<String, Long> = emptyMap(),
  val hourlySeconds: List<Long> = List(24) { 0L },
  val topArtists: List<ArtistStat> = emptyList(),
  val topTracks: List<StatTrackEntry> = emptyList(),
  val recentHistory: List<RecentPlayEntry> = emptyList(),
  val artistTopTracks: Map<String, List<StatTrackEntry>> = emptyMap(),
) {
  fun tracksForArtist(artist: String?): List<StatTrackEntry> {
    if (artist.isNullOrBlank()) return topTracks
    artistTopTracks[artist]?.let { return it }
    val targetKey = ListeningStatsRepository.normalizeArtistKey(artist)
    if (targetKey.isEmpty()) return emptyList()
    artistTopTracks.entries.firstOrNull { (k, _) ->
      ListeningStatsRepository.normalizeArtistKey(k) == targetKey
    }?.value?.let { return it }
    return topTracks.filter {
      ListeningStatsRepository.normalizeArtistKey(it.singer) == targetKey
    }
  }
}

/**
 * Tracks a single active playback session and qualifies it for listening footprint statistics
 * only after actual accumulated playback exceeds [MIN_VALID_PLAY_MS] (15 seconds).
 */
class ListeningStatsSessionTracker(
  private val minValidPlayMs: Long = MIN_VALID_PLAY_MS,
) {
  companion object {
    const val MIN_VALID_PLAY_MS: Long = 15_000L
  }

  data class TickResult(
    val justQualified: Boolean = false,
    val secondsToRecord: Long = 0L,
  )

  private var activeTrackId: String? = null
  private var accumulatedPlayMs: Long = 0L
  private var qualified: Boolean = false
  private var pendingSubSecondMs: Long = 0L

  fun onTrackSessionStarted(trackId: String, preserveIfSameTrack: Boolean = false) {
    if (preserveIfSameTrack && activeTrackId == trackId) return
    activeTrackId = trackId
    accumulatedPlayMs = 0L
    qualified = false
    pendingSubSecondMs = 0L
  }

  fun reset() {
    activeTrackId = null
    accumulatedPlayMs = 0L
    qualified = false
    pendingSubSecondMs = 0L
  }

  fun onPlaybackTick(trackId: String, elapsedMs: Long): TickResult {
    if (elapsedMs <= 0L) return TickResult()
    if (activeTrackId != trackId) {
      onTrackSessionStarted(trackId, preserveIfSameTrack = false)
    }
    if (!qualified) {
      accumulatedPlayMs += elapsedMs
      return if (accumulatedPlayMs > minValidPlayMs) {
        qualified = true
        val wholeSec = accumulatedPlayMs / 1000L
        pendingSubSecondMs = accumulatedPlayMs % 1000L
        TickResult(justQualified = true, secondsToRecord = wholeSec)
      } else {
        TickResult()
      }
    }
    pendingSubSecondMs += elapsedMs
    if (pendingSubSecondMs >= 1000L) {
      val wholeSec = pendingSubSecondMs / 1000L
      pendingSubSecondMs %= 1000L
      return TickResult(justQualified = false, secondsToRecord = wholeSec)
    }
    return TickResult()
  }
}

/**
 * 100% on-device listening footprint repository compatible with `@xmusic_listening_stats_v1`.
 */
class ListeningStatsRepository(
  private val storageEngine: XmusicStorageEngine,
  private val playlistRepository: PlaylistRepository,
  private val scope: CoroutineScope,
) {
  companion object {
    const val KEY_STATS = "@xmusic_listening_stats_v1"
    const val KEY_LOCAL_STATS_SHARD = "@xmusic_listening_stats_local_v1"
    const val SOURCE_STATS = "xmusic_stats"
    const val SOURCE_LIST_ID_TOP_20 = "stats_top_20"
    const val SOURCE_LIST_ID_TOP_50_LEGACY = "stats_top_50"
    const val SOURCE_LIST_ID_ARTIST_PREFIX = "stats_artist_"
    private const val MAX_TRACK_ENTRIES = 500
    private const val MAX_RECENT_HISTORY = 120
    private const val MAX_DAILY_KEYS = 365
    private const val MAX_TOP_ARTISTS = 16
    private const val MAX_TOP_TRACKS = 20
    private val DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE
    private val ARTIST_SPLIT_CHARS = charArrayOf('、', '/', '&', ',', '，', ';', '；')
    private val TRACK_RANK_COMPARATOR = compareByDescending<StatTrackEntry> { it.playCount }
      .thenByDescending { it.totalSeconds }
      .thenByDescending { it.lastPlayedAt }
    private val ARTIST_RANK_COMPARATOR = compareByDescending<ArtistStat> { it.playCount }
      .thenByDescending { it.totalSeconds }

    internal fun extractPrimarySinger(singer: String): String {
      val trimmed = singer.trim()
      if (trimmed.isEmpty()) return ""
      return trimmed.split(*ARTIST_SPLIT_CHARS)
        .firstOrNull()?.trim().orEmpty()
        .ifBlank { trimmed }
    }

    internal fun normalizeArtistKey(artist: String): String =
      extractPrimarySinger(artist).lowercase(Locale.ROOT)

    internal fun isValidStatsSourceListId(sourceListId: String?): Boolean {
      val sid = sourceListId?.trim().orEmpty()
      if (sid == SOURCE_LIST_ID_TOP_20 || sid == SOURCE_LIST_ID_TOP_50_LEGACY) return true
      return sid.startsWith(SOURCE_LIST_ID_ARTIST_PREFIX) &&
        sid.removePrefix(SOURCE_LIST_ID_ARTIST_PREFIX).trim().isNotEmpty()
    }

    internal fun parseArtistFilterFromSourceListId(sourceListId: String?): String? {
      val sid = sourceListId?.trim().orEmpty()
      if (sid == SOURCE_LIST_ID_TOP_20 || sid == SOURCE_LIST_ID_TOP_50_LEGACY) return null
      if (!sid.startsWith(SOURCE_LIST_ID_ARTIST_PREFIX)) return null
      return sid.removePrefix(SOURCE_LIST_ID_ARTIST_PREFIX).trim().ifEmpty { null }
    }

    internal fun filterTopTracksForArtist(
      tracks: Collection<StatTrackEntry>,
      artistFilter: String?,
      limit: Int = MAX_TOP_TRACKS,
    ): List<StatTrackEntry> {
      if (limit <= 0) return emptyList()
      if (artistFilter.isNullOrBlank()) {
        return tracks.sortedWith(TRACK_RANK_COMPARATOR).take(limit)
      }
      val targetKey = normalizeArtistKey(artistFilter)
      if (targetKey.isEmpty()) return emptyList()
      return tracks
        .filter { normalizeArtistKey(it.singer) == targetKey }
        .sortedWith(TRACK_RANK_COMPARATOR)
        .take(limit)
    }

    internal fun deepCopyRawStats(src: RawStatsData): RawStatsData {
      return RawStatsData(
        totalSeconds = src.totalSeconds,
        totalPlays = src.totalPlays,
        dailySeconds = LinkedHashMap(src.dailySeconds),
        hourlySeconds = src.hourlySeconds.copyOf(),
        tracks = LinkedHashMap(src.tracks),
        recentHistory = ArrayList(src.recentHistory),
      )
    }

    internal fun foldStatsInto(target: RawStatsData, delta: RawStatsData) {
      target.totalPlays += delta.totalPlays
      target.totalSeconds += delta.totalSeconds
      for ((k, v) in delta.dailySeconds) {
        target.dailySeconds[k] = (target.dailySeconds[k] ?: 0L) + v
      }
      for (h in 0 until 24) {
        target.hourlySeconds[h] += delta.hourlySeconds[h]
      }
      for ((id, entry) in delta.tracks) {
        val prev = target.tracks[id]
        target.tracks[id] = if (prev == null) entry else prev.copy(
          playCount = prev.playCount + entry.playCount,
          totalSeconds = prev.totalSeconds + entry.totalSeconds,
          lastPlayedAt = max(prev.lastPlayedAt, entry.lastPlayedAt),
          trackJson = entry.trackJson ?: prev.trackJson,
        )
      }
      for (recent in delta.recentHistory.asReversed()) {
        target.recentHistory.removeAll { it.id == recent.id }
        target.recentHistory.add(0, recent)
      }
      if (target.recentHistory.size > MAX_RECENT_HISTORY) {
        target.recentHistory.subList(MAX_RECENT_HISTORY, target.recentHistory.size).clear()
      }
    }

    internal data class RawStatsData(
      var totalSeconds: Long = 0L,
      var totalPlays: Int = 0,
      val dailySeconds: MutableMap<String, Long> = linkedMapOf(),
      val hourlySeconds: LongArray = LongArray(24),
      val tracks: MutableMap<String, StatTrackEntry> = linkedMapOf(),
      val recentHistory: MutableList<RecentPlayEntry> = mutableListOf(),
    )

    internal fun parseStatsJson(raw: String?): RawStatsData {
      if (raw.isNullOrBlank()) return RawStatsData()
      return try {
        val obj = JSONObject(raw)
        val daily = linkedMapOf<String, Long>()
        obj.optJSONObject("dailySeconds")?.let { dObj ->
          val keys = dObj.keys()
          while (keys.hasNext()) {
            val k = keys.next()
            val v = dObj.optLong(k, 0L)
            if (v > 0L) daily[k] = v
          }
        }
        val hourly = LongArray(24)
        obj.optJSONArray("hourlySeconds")?.let { hArr ->
          for (i in 0 until minOf(24, hArr.length())) {
            hourly[i] = max(0L, hArr.optLong(i, 0L))
          }
        }
        val tracks = linkedMapOf<String, StatTrackEntry>()
        obj.optJSONObject("tracks")?.let { tObj ->
          val keys = tObj.keys()
          while (keys.hasNext()) {
            val id = keys.next()
            val item = tObj.optJSONObject(id) ?: continue
            val musicInfoObj = item.optJSONObject("musicInfo")
            tracks[id] = StatTrackEntry(
              id = id,
              name = item.optString("name", musicInfoObj?.optString("name", "") ?: ""),
              singer = item.optString("singer", musicInfoObj?.optString("singer", "") ?: ""),
              source = item.optString("source", musicInfoObj?.optString("source", "") ?: ""),
              img = item.opt("img")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }
                ?: musicInfoObj?.optJSONObject("meta")?.opt("picUrl")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() },
              playCount = max(0, item.optInt("playCount", 0)),
              totalSeconds = max(0L, item.optLong("totalSeconds", 0L)),
              lastPlayedAt = item.optLong("lastPlayedAt", 0L),
              trackJson = musicInfoObj?.toString(),
            )
          }
        }
        val recent = mutableListOf<RecentPlayEntry>()
        obj.optJSONArray("recentHistory")?.let { rArr ->
          for (i in 0 until rArr.length()) {
            val item = rArr.optJSONObject(i) ?: continue
            val id = item.optString("id", "").trim()
            if (id.isEmpty()) continue
            recent.add(
              RecentPlayEntry(
                id = id,
                name = item.optString("name", ""),
                singer = item.optString("singer", ""),
                source = item.optString("source", ""),
                img = item.opt("img")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() },
                playedAt = item.optLong("playedAt", 0L),
              ),
            )
          }
        }
        RawStatsData(
          totalSeconds = max(0L, obj.optLong("totalSeconds", 0L)),
          totalPlays = max(0, obj.optInt("totalPlays", 0)),
          dailySeconds = daily,
          hourlySeconds = hourly,
          tracks = tracks,
          recentHistory = recent,
        )
      } catch (_: Exception) {
        RawStatsData()
      }
    }

    internal fun serializeStatsJson(data: RawStatsData): String {
      val root = JSONObject()
      root.put("totalSeconds", data.totalSeconds)
      root.put("totalPlays", data.totalPlays)
      val dObj = JSONObject()
      for ((k, v) in data.dailySeconds) dObj.put(k, v)
      root.put("dailySeconds", dObj)
      val hArr = JSONArray()
      for (v in data.hourlySeconds) hArr.put(v)
      root.put("hourlySeconds", hArr)
      val tObj = JSONObject()
      for ((id, entry) in data.tracks) {
        tObj.put(id, JSONObject().apply {
          put("id", entry.id)
          put("name", entry.name)
          put("singer", entry.singer)
          put("source", entry.source)
          if (!entry.img.isNullOrBlank()) put("img", entry.img)
          put("playCount", entry.playCount)
          put("totalSeconds", entry.totalSeconds)
          put("lastPlayedAt", entry.lastPlayedAt)
          if (!entry.trackJson.isNullOrBlank()) {
            runCatching { JSONObject(entry.trackJson) }.getOrNull()?.let { put("musicInfo", it) }
          }
        })
      }
      root.put("tracks", tObj)
      val rArr = JSONArray()
      for (item in data.recentHistory) {
        rArr.put(JSONObject().apply {
          put("id", item.id)
          put("name", item.name)
          put("singer", item.singer)
          put("source", item.source)
          if (!item.img.isNullOrBlank()) put("img", item.img)
          put("playedAt", item.playedAt)
        })
      }
      root.put("recentHistory", rArr)
      return root.toString()
    }

    internal fun buildSnapshot(data: RawStatsData, today: LocalDate = LocalDate.now()): ListeningStatsSnapshot {
      val todayKey = today.format(DATE_FMT)
      val todaySec = data.dailySeconds[todayKey] ?: 0L
      var weekSec = 0L
      for (i in 0 until 7) {
        val k = today.minusDays(i.toLong()).format(DATE_FMT)
        weekSec += data.dailySeconds[k] ?: 0L
      }
      var streak = 0
      var cursor = if (todaySec > 0L) today else today.minusDays(1L)
      while (streak < 365) {
        val sec = data.dailySeconds[cursor.format(DATE_FMT)] ?: 0L
        if (sec <= 0L) break
        streak++
        cursor = cursor.minusDays(1L)
      }
      val h = data.hourlySeconds
      val morning = (6..11).sumOf { h[it] }
      val afternoon = (12..17).sumOf { h[it] }
      val evening = (18..23).sumOf { h[it] }
      val night = (0..5).sumOf { h[it] }

      val sortedTracks = data.tracks.values.sortedWith(TRACK_RANK_COMPARATOR)
      val topTracks = sortedTracks.take(MAX_TOP_TRACKS)

      val artistMap = LinkedHashMap<String, ArtistStat>()
      val artistTracksByKey = HashMap<String, MutableList<StatTrackEntry>>()
      for (t in sortedTracks) {
        val primarySinger = extractPrimarySinger(t.singer)
        if (primarySinger.isEmpty()) continue
        val key = primarySinger.lowercase(Locale.ROOT)
        val prev = artistMap[key]
        artistMap[key] = if (prev == null) {
          ArtistStat(primarySinger, t.playCount, t.totalSeconds)
        } else {
          prev.copy(
            playCount = prev.playCount + t.playCount,
            totalSeconds = prev.totalSeconds + t.totalSeconds,
          )
        }
        val bucket = artistTracksByKey.getOrPut(key) { ArrayList() }
        if (bucket.size < MAX_TOP_TRACKS) {
          bucket.add(t)
        }
      }
      val topArtists = artistMap.values
        .sortedWith(ARTIST_RANK_COMPARATOR)
        .take(MAX_TOP_ARTISTS)
      val artistTopTracks = LinkedHashMap<String, List<StatTrackEntry>>(topArtists.size)
      for (artist in topArtists) {
        val key = normalizeArtistKey(artist.singer)
        artistTopTracks[artist.singer] = artistTracksByKey[key]?.toList().orEmpty()
      }

      return ListeningStatsSnapshot(
        totalSeconds = data.totalSeconds,
        totalPlays = data.totalPlays,
        todaySeconds = todaySec,
        weekSeconds = weekSec,
        streakDays = streak,
        periodSeconds = listOf(morning, afternoon, evening, night),
        dailySeconds = data.dailySeconds.toMap(),
        hourlySeconds = data.hourlySeconds.toList(),
        topArtists = topArtists,
        topTracks = topTracks,
        recentHistory = data.recentHistory.toList(),
        artistTopTracks = artistTopTracks,
      )
    }

    internal fun buildTrendPoints(
      dailySeconds: Map<String, Long>,
      days: Int,
      today: LocalDate = LocalDate.now(),
    ): List<DailyTrendPoint> {
      val clampedDays = days.coerceIn(7, 30)
      return (clampedDays - 1 downTo 0).map { offset ->
        val d = today.minusDays(offset.toLong())
        val key = d.format(DATE_FMT)
        DailyTrendPoint(
          dateKey = key,
          label = "${d.monthValue}/${d.dayOfMonth}",
          seconds = dailySeconds[key] ?: 0L,
        )
      }
    }
  }

  private val lock = Any()
  private var hydrated = false
  private var rawData: RawStatsData = RawStatsData()
  private var localShard: RawStatsData = RawStatsData()
  private val _snapshot = MutableStateFlow(ListeningStatsSnapshot())
  val snapshot: StateFlow<ListeningStatsSnapshot> = _snapshot.asStateFlow()

  @Volatile
  var onLocalStatsMutated: (() -> Unit)? = null

  @Volatile
  var onStatsUpdated: (() -> Unit)? = null

  private var pendingWrites = 0
  private var needsPostHydrationFlush = false
  private val flushSeq = AtomicLong(0L)
  private var lastWrittenFlushSeq = 0L

  init {
    scope.launch(storageEngine.ioWriteDispatcher) {
      val loadedRawStr = runCatching { storageEngine.getItem(KEY_STATS) }.getOrNull()
      val loadedShardStr = runCatching { storageEngine.getItem(KEY_LOCAL_STATS_SHARD) }.getOrNull()
      val loaded = parseStatsJson(loadedRawStr)
      val needMigrateShard = loadedShardStr.isNullOrBlank()
      val loadedShard = if (needMigrateShard) deepCopyRawStats(loaded) else parseStatsJson(loadedShardStr)
      var rawToPersist: String? = null
      var shardToPersist: String? = null
      synchronized(lock) {
        if (!hydrated) {
          val hadPreHydrationRaw = rawData.totalPlays > 0 || rawData.totalSeconds > 0L
          val hadPreHydrationShard = localShard.totalPlays > 0 || localShard.totalSeconds > 0L
          if (hadPreHydrationRaw) {
            foldStatsInto(loaded, rawData)
          }
          if (hadPreHydrationShard) {
            foldStatsInto(loadedShard, localShard)
          }
          rawData = loaded
          localShard = loadedShard
          hydrated = true
          pruneTracksLocked(rawData)
          pruneTracksLocked(localShard)
          _snapshot.value = buildSnapshot(rawData)
          if (needsPostHydrationFlush || hadPreHydrationRaw || hadPreHydrationShard) {
            needsPostHydrationFlush = false
            pendingWrites = 0
            rawToPersist = serializeStatsJson(rawData)
            shardToPersist = serializeStatsJson(localShard)
          } else if (needMigrateShard && (localShard.totalPlays > 0 || localShard.totalSeconds > 0L)) {
            shardToPersist = serializeStatsJson(localShard)
          }
        }
      }
      if (rawToPersist != null) {
        runCatching { storageEngine.setItem(KEY_STATS, rawToPersist!!) }
      }
      if (shardToPersist != null) {
        runCatching { storageEngine.setItem(KEY_LOCAL_STATS_SHARD, shardToPersist!!) }
      }
    }
  }

  private fun applyPlayStartedLocked(target: RawStatsData, track: MusicTrack, now: Long) {
    target.totalPlays += 1
    val existing = target.tracks[track.id]
    val trackJsonStr = track.toStorageJson().toString()
    val updated = if (existing == null) {
      StatTrackEntry(
        id = track.id,
        name = track.name,
        singer = track.singer,
        source = track.source,
        img = track.img,
        playCount = 1,
        totalSeconds = 0L,
        lastPlayedAt = now,
        trackJson = trackJsonStr,
      )
    } else {
      existing.copy(
        name = track.name.ifBlank { existing.name },
        singer = track.singer.ifBlank { existing.singer },
        img = track.img ?: existing.img,
        playCount = existing.playCount + 1,
        lastPlayedAt = now,
        trackJson = trackJsonStr,
      )
    }
    target.tracks[track.id] = updated
    target.recentHistory.removeAll { it.id == track.id }
    target.recentHistory.add(
      0,
      RecentPlayEntry(
        id = track.id,
        name = track.name,
        singer = track.singer,
        source = track.source,
        img = track.img,
        playedAt = now,
      ),
    )
    if (target.recentHistory.size > MAX_RECENT_HISTORY) {
      target.recentHistory.subList(MAX_RECENT_HISTORY, target.recentHistory.size).clear()
    }
    pruneTracksLocked(target)
  }

  private fun applyListeningSecondsLocked(
    target: RawStatsData,
    track: MusicTrack,
    addSec: Long,
    todayKey: String,
    hour: Int,
    now: Long,
  ) {
    target.totalSeconds += addSec
    target.dailySeconds[todayKey] = (target.dailySeconds[todayKey] ?: 0L) + addSec
    if (target.dailySeconds.size > MAX_DAILY_KEYS) {
      val oldest = target.dailySeconds.keys.sorted().firstOrNull()
      if (oldest != null) target.dailySeconds.remove(oldest)
    }
    target.hourlySeconds[hour] = target.hourlySeconds[hour] + addSec
    val prevTrack = target.tracks[track.id]
    if (prevTrack != null) {
      target.tracks[track.id] = prevTrack.copy(
        totalSeconds = prevTrack.totalSeconds + addSec,
        lastPlayedAt = now,
      )
    }
  }

  fun recordTrackPlayStarted(track: MusicTrack) {
    val now = System.currentTimeMillis()
    synchronized(lock) {
      applyPlayStartedLocked(rawData, track, now)
      applyPlayStartedLocked(localShard, track, now)
      publishAndFlushLocked(forceFlush = true)
    }
    onLocalStatsMutated?.invoke()
    onStatsUpdated?.invoke()
  }

  fun recordListeningSeconds(track: MusicTrack, deltaSeconds: Double) {
    val addSec = deltaSeconds.roundToLong().coerceIn(0L, 60L)
    if (addSec <= 0L) return
    val todayKey = LocalDate.now().format(DATE_FMT)
    val hour = LocalTime.now().hour.coerceIn(0, 23)
    val now = System.currentTimeMillis()
    var flushed = false
    synchronized(lock) {
      applyListeningSecondsLocked(rawData, track, addSec, todayKey, hour, now)
      applyListeningSecondsLocked(localShard, track, addSec, todayKey, hour, now)
      pendingWrites++
      val flushNow = pendingWrites >= 5
      if (flushNow) pendingWrites = 0
      flushed = flushNow
      publishAndFlushLocked(forceFlush = flushNow)
    }
    if (flushed) {
      onLocalStatsMutated?.invoke()
      onStatsUpdated?.invoke()
    }
  }

  fun resolveRecentTrack(entry: RecentPlayEntry): MusicTrack? {
    val cached = synchronized(lock) { rawData.tracks[entry.id] }
    return cached?.toMusicTrack() ?: entry.toMusicTrack()
  }

  fun resolveTopTracksForArtist(artistFilter: String? = null, limit: Int = MAX_TOP_TRACKS): List<StatTrackEntry> {
    if (limit <= 0) return emptyList()
    val snap = _snapshot.value
    if (artistFilter.isNullOrBlank()) {
      return if (limit <= snap.topTracks.size || limit <= MAX_TOP_TRACKS) {
        snap.topTracks.take(limit)
      } else {
        synchronized(lock) {
          rawData.tracks.values.sortedWith(TRACK_RANK_COMPARATOR).take(limit)
        }
      }
    }
    if (limit <= MAX_TOP_TRACKS) {
      snap.artistTopTracks[artistFilter]?.let { return it.take(limit) }
    }
    val targetKey = normalizeArtistKey(artistFilter)
    if (targetKey.isEmpty()) return emptyList()
    if (limit <= MAX_TOP_TRACKS) {
      snap.artistTopTracks.entries.firstOrNull { (k, _) ->
        normalizeArtistKey(k) == targetKey
      }?.value?.let { return it.take(limit) }
    }
    return synchronized(lock) {
      filterTopTracksForArtist(rawData.tracks.values, artistFilter, limit)
    }
  }

  fun resolveTracksForStatsPlaylist(sourceListId: String): List<MusicTrack> {
    if (!isValidStatsSourceListId(sourceListId)) return emptyList()
    val artistFilter = parseArtistFilterFromSourceListId(sourceListId)
    return resolveTopTracksForArtist(artistFilter, limit = MAX_TOP_TRACKS)
      .mapNotNull { it.toMusicTrack() }
  }

  fun syncTopPlaylist(playlistName: String, artistFilter: String? = null): Int {
    val entries = resolveTopTracksForArtist(artistFilter, limit = MAX_TOP_TRACKS)
    val tracks = entries.mapNotNull { it.toMusicTrack() }
    if (tracks.isEmpty()) return 0
    val isGlobal = artistFilter.isNullOrBlank()
    val sourceKey = if (isGlobal) SOURCE_LIST_ID_TOP_20 else "$SOURCE_LIST_ID_ARTIST_PREFIX$artistFilter"
    val existing = playlistRepository.userPlaylists.value.firstOrNull {
      it.source == SOURCE_STATS && (
        it.sourceListId == sourceKey ||
          (isGlobal && it.sourceListId == SOURCE_LIST_ID_TOP_50_LEGACY)
        )
    }
    if (existing != null) {
      playlistRepository.updateOnlinePlaylistTracks(existing.id, tracks)
      if (existing.name != playlistName) {
        playlistRepository.renameUserPlaylist(existing.id, playlistName)
      }
    } else {
      playlistRepository.createUserPlaylist(
        name = playlistName,
        source = SOURCE_STATS,
        sourceListId = sourceKey,
        initialTracks = tracks,
      )
    }
    return tracks.size
  }

  /**
   * Returns a lightweight thread-safe map of trackId -> lastPlayedAtMs for smart shuffle recency cooling.
   */
  fun getLastPlayedAtSnapshot(): Map<String, Long> = synchronized(lock) {
    val result = HashMap<String, Long>(rawData.tracks.size + rawData.recentHistory.size)
    for ((id, entry) in rawData.tracks) {
      if (entry.lastPlayedAt > 0L) {
        result[id] = entry.lastPlayedAt
      }
    }
    for (recent in rawData.recentHistory) {
      if (recent.playedAt > 0L) {
        val prev = result[recent.id] ?: 0L
        if (recent.playedAt > prev) {
          result[recent.id] = recent.playedAt
        }
      }
    }
    result
  }

  fun exportLocalShardJson(): JSONObject {
    val raw = synchronized(lock) { serializeStatsJson(localShard) }
    return JSONObject(raw)
  }

  /**
   * Resets this device's local sync shard (e.g. after server-side listening_stats rollback
   * increments `statsEpoch`) so pre-rollback deltas are not double-counted onto `__baseline__`.
   */
  fun resetLocalShard() {
    val emptyJson = synchronized(lock) {
      localShard = RawStatsData()
      serializeStatsJson(localShard)
    }
    runCatching { storageEngine.setItem(KEY_LOCAL_STATS_SHARD, emptyJson) }
  }

  fun applySyncedAggregatedStats(aggregatedObj: JSONObject) {
    val parsed = parseStatsJson(aggregatedObj.toString())
    val serialized = synchronized(lock) {
      rawData = parsed
      hydrated = true
      pruneTracksLocked(rawData)
      _snapshot.value = buildSnapshot(rawData)
      serializeStatsJson(rawData)
    }
    runCatching { storageEngine.setItem(KEY_STATS, serialized) }
    onStatsUpdated?.invoke()
  }

  fun reloadFromStorage() {
    val shardJson = synchronized(lock) {
      val loaded = parseStatsJson(storageEngine.getItem(KEY_STATS))
      rawData = loaded
      localShard = deepCopyRawStats(loaded)
      hydrated = true
      pendingWrites = 0
      needsPostHydrationFlush = false
      _snapshot.value = buildSnapshot(rawData)
      serializeStatsJson(localShard)
    }
    runCatching { storageEngine.setItem(KEY_LOCAL_STATS_SHARD, shardJson) }
  }

  fun flushAsync() {
    val snapshotPair = synchronized(lock) {
      if (!hydrated || pendingWrites <= 0) return
      pendingWrites = 0
      val seq = flushSeq.incrementAndGet()
      Triple(seq, deepCopyRawStats(rawData), deepCopyRawStats(localShard))
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      val (seq, rawCopy, shardCopy) = snapshotPair
      val payload = serializeStatsJson(rawCopy)
      val shardPayload = serializeStatsJson(shardCopy)
      val shouldWrite = synchronized(lock) {
        if (seq < lastWrittenFlushSeq) false
        else {
          lastWrittenFlushSeq = seq
          true
        }
      }
      if (!shouldWrite) return@launch
      storageEngine.setItem(KEY_STATS, payload)
      storageEngine.setItem(KEY_LOCAL_STATS_SHARD, shardPayload)
    }
  }

  fun flushSync() {
    val (seq, payload, shardPayload) = synchronized(lock) {
      if (!hydrated || pendingWrites <= 0) return
      pendingWrites = 0
      val nextSeq = flushSeq.incrementAndGet()
      Triple(nextSeq, serializeStatsJson(rawData), serializeStatsJson(localShard))
    }
    runCatching {
      synchronized(lock) {
        if (seq < lastWrittenFlushSeq) return
        lastWrittenFlushSeq = seq
      }
      storageEngine.setItem(KEY_STATS, payload)
      storageEngine.setItem(KEY_LOCAL_STATS_SHARD, shardPayload)
    }
  }

  private fun pruneTracksLocked(target: RawStatsData = rawData) {
    if (target.tracks.size <= MAX_TRACK_ENTRIES) return
    val keepKeys = target.tracks.values
      .sortedWith(compareByDescending<StatTrackEntry> { it.playCount }.thenByDescending { it.lastPlayedAt })
      .take(MAX_TRACK_ENTRIES)
      .mapTo(HashSet()) { it.id }
    target.tracks.keys.retainAll(keepKeys)
  }

  private fun publishAndFlushLocked(forceFlush: Boolean) {
    val snap = buildSnapshot(rawData)
    _snapshot.value = snap
    if (forceFlush) {
      if (!hydrated) {
        // Defer persistence until init finishes folding pre-hydration deltas into disk history,
        // preventing a 1-play cold-start write from wiping historical stats on disk.
        needsPostHydrationFlush = true
        return
      }
      val seq = flushSeq.incrementAndGet()
      val rawCopy = deepCopyRawStats(rawData)
      val shardCopy = deepCopyRawStats(localShard)
      scope.launch(storageEngine.ioWriteDispatcher) {
        val payload = serializeStatsJson(rawCopy)
        val shardPayload = serializeStatsJson(shardCopy)
        val shouldWrite = synchronized(lock) {
          if (seq < lastWrittenFlushSeq) false
          else {
            lastWrittenFlushSeq = seq
            true
          }
        }
        if (!shouldWrite) return@launch
        storageEngine.setItem(KEY_STATS, payload)
        storageEngine.setItem(KEY_LOCAL_STATS_SHARD, shardPayload)
      }
    }
  }
}
