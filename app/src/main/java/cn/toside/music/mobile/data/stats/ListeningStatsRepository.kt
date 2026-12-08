package cn.toside.music.mobile.data.stats

import androidx.compose.runtime.Immutable
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.storage.PlaylistRepository
import cn.toside.music.mobile.storage.XmusicStorageEngine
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
)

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
    private const val MAX_TRACK_ENTRIES = 500
    private const val MAX_RECENT_HISTORY = 120
    private const val MAX_DAILY_KEYS = 365
    private val DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE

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

      val artistMap = LinkedHashMap<String, ArtistStat>()
      for (t in data.tracks.values) {
        val primarySinger = t.singer.split('、', '/', '&', ',').firstOrNull()?.trim().orEmpty()
          .ifBlank { t.singer.trim() }
        if (primarySinger.isEmpty()) continue
        val prev = artistMap[primarySinger]
        artistMap[primarySinger] = if (prev == null) {
          ArtistStat(primarySinger, t.playCount, t.totalSeconds)
        } else {
          prev.copy(
            playCount = prev.playCount + t.playCount,
            totalSeconds = prev.totalSeconds + t.totalSeconds,
          )
        }
      }
      val topArtists = artistMap.values
        .sortedWith(compareByDescending<ArtistStat> { it.playCount }.thenByDescending { it.totalSeconds })
        .take(16)
      val topTracks = data.tracks.values
        .sortedWith(compareByDescending<StatTrackEntry> { it.playCount }.thenByDescending { it.totalSeconds })
        .take(20)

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
  private val _snapshot = MutableStateFlow(ListeningStatsSnapshot())
  val snapshot: StateFlow<ListeningStatsSnapshot> = _snapshot.asStateFlow()

  private var pendingWrites = 0

  init {
    scope.launch(storageEngine.ioWriteDispatcher) {
      val loaded = parseStatsJson(runCatching { storageEngine.getItem(KEY_STATS) }.getOrNull())
      synchronized(lock) {
        if (!hydrated) {
          if (rawData.totalPlays > 0 || rawData.totalSeconds > 0L) {
            loaded.totalPlays += rawData.totalPlays
            loaded.totalSeconds += rawData.totalSeconds
            for ((k, v) in rawData.dailySeconds) {
              loaded.dailySeconds[k] = (loaded.dailySeconds[k] ?: 0L) + v
            }
            for (h in 0 until 24) {
              loaded.hourlySeconds[h] += rawData.hourlySeconds[h]
            }
            for ((id, entry) in rawData.tracks) {
              val prev = loaded.tracks[id]
              loaded.tracks[id] = if (prev == null) entry else prev.copy(
                playCount = prev.playCount + entry.playCount,
                totalSeconds = prev.totalSeconds + entry.totalSeconds,
                lastPlayedAt = max(prev.lastPlayedAt, entry.lastPlayedAt),
                trackJson = entry.trackJson ?: prev.trackJson,
              )
            }
            for (recent in rawData.recentHistory.asReversed()) {
              loaded.recentHistory.removeAll { it.id == recent.id }
              loaded.recentHistory.add(0, recent)
            }
            if (loaded.recentHistory.size > MAX_RECENT_HISTORY) {
              loaded.recentHistory.subList(MAX_RECENT_HISTORY, loaded.recentHistory.size).clear()
            }
          }
          rawData = loaded
          hydrated = true
          pruneTracksLocked()
          _snapshot.value = buildSnapshot(rawData)
        }
      }
    }
  }

  fun recordTrackPlayStarted(track: MusicTrack) {
    val now = System.currentTimeMillis()
    synchronized(lock) {
      rawData.totalPlays += 1
      val existing = rawData.tracks[track.id]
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
      rawData.tracks[track.id] = updated
      rawData.recentHistory.removeAll { it.id == track.id }
      rawData.recentHistory.add(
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
      if (rawData.recentHistory.size > MAX_RECENT_HISTORY) {
        rawData.recentHistory.subList(MAX_RECENT_HISTORY, rawData.recentHistory.size).clear()
      }
      pruneTracksLocked()
      publishAndFlushLocked(forceFlush = true)
    }
  }

  fun recordListeningSeconds(track: MusicTrack, deltaSeconds: Double) {
    val addSec = deltaSeconds.roundToLong().coerceIn(0L, 60L)
    if (addSec <= 0L) return
    val todayKey = LocalDate.now().format(DATE_FMT)
    val hour = LocalTime.now().hour.coerceIn(0, 23)
    val now = System.currentTimeMillis()
    synchronized(lock) {
      val nextRawTotal = rawData.totalSeconds + addSec
      val updatedDaily = (rawData.dailySeconds[todayKey] ?: 0L) + addSec
      rawData.dailySeconds[todayKey] = updatedDaily
      if (rawData.dailySeconds.size > MAX_DAILY_KEYS) {
        val oldest = rawData.dailySeconds.keys.sorted().firstOrNull()
        if (oldest != null) rawData.dailySeconds.remove(oldest)
      }
      rawData.hourlySeconds[hour] = rawData.hourlySeconds[hour] + addSec
      val prevTrack = rawData.tracks[track.id]
      if (prevTrack != null) {
        rawData.tracks[track.id] = prevTrack.copy(
          totalSeconds = prevTrack.totalSeconds + addSec,
          lastPlayedAt = now,
        )
      }
      rawData = rawData.copy(totalSeconds = nextRawTotal)
      pendingWrites++
      val flushNow = pendingWrites >= 5
      if (flushNow) pendingWrites = 0
      publishAndFlushLocked(forceFlush = flushNow)
    }
  }

  fun resolveRecentTrack(entry: RecentPlayEntry): MusicTrack? {
    val cached = synchronized(lock) { rawData.tracks[entry.id] }
    return cached?.toMusicTrack() ?: entry.toMusicTrack()
  }

  fun syncTopPlaylist(playlistName: String, artistFilter: String? = null): Int {
    val entries = _snapshot.value.topTracks.let { all ->
      if (artistFilter.isNullOrBlank()) all
      else all.filter { it.singer.contains(artistFilter, ignoreCase = true) }
    }.take(20)
    val tracks = entries.mapNotNull { it.toMusicTrack() }
    if (tracks.isEmpty()) return 0
    val isGlobal = artistFilter.isNullOrBlank()
    val sourceKey = if (isGlobal) "stats_top_20" else "stats_artist_$artistFilter"
    val existing = playlistRepository.userPlaylists.value.firstOrNull {
      it.source == "xmusic_stats" && (
        it.sourceListId == sourceKey ||
          (isGlobal && it.sourceListId == "stats_top_50")
        )
    }
    if (existing != null) {
      playlistRepository.replacePlaylistTracks(existing.id, tracks)
      if (existing.name != playlistName) {
        playlistRepository.renameUserPlaylist(existing.id, playlistName)
      }
    } else {
      playlistRepository.createUserPlaylist(
        name = playlistName,
        source = "xmusic_stats",
        sourceListId = sourceKey,
        initialTracks = tracks,
      )
    }
    return tracks.size
  }

  fun reloadFromStorage() {
    synchronized(lock) {
      rawData = parseStatsJson(storageEngine.getItem(KEY_STATS))
      hydrated = true
      pendingWrites = 0
      _snapshot.value = buildSnapshot(rawData)
    }
  }

  fun flushSync() {
    val payload = synchronized(lock) {
      if (pendingWrites <= 0) return
      pendingWrites = 0
      serializeStatsJson(rawData)
    }
    runCatching { storageEngine.setItem(KEY_STATS, payload) }
  }

  private fun pruneTracksLocked() {
    if (rawData.tracks.size <= MAX_TRACK_ENTRIES) return
    val keepKeys = rawData.tracks.values
      .sortedWith(compareByDescending<StatTrackEntry> { it.playCount }.thenByDescending { it.lastPlayedAt })
      .take(MAX_TRACK_ENTRIES)
      .mapTo(HashSet()) { it.id }
    rawData.tracks.keys.retainAll(keepKeys)
  }

  private fun publishAndFlushLocked(forceFlush: Boolean) {
    val snap = buildSnapshot(rawData)
    _snapshot.value = snap
    if (forceFlush) {
      val payload = serializeStatsJson(rawData)
      scope.launch(storageEngine.ioWriteDispatcher) {
        storageEngine.setItem(KEY_STATS, payload)
      }
    }
  }
}
