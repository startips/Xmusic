package com.startips.xmusic.data.radio

import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.stats.ListeningStatsRepository
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.SearchHistoryRepository
import com.startips.xmusic.data.storage.XmusicStorageEngine
import com.startips.xmusic.playback.SmartShuffleEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow

/**
 * On-device taste profile repository for Private Radio (`@xmusic_private_radio_profile_v1`).
 *
 * Combines explicit playlists (`love`, user playlists), listening footprint statistics,
 * search history, LX `@dislike_list` rules, and Private Radio feedback signals
 * (completions, early skips, explicit dislikes, cold-start genre tags).
 */
class TasteProfileRepository(
  private val storageEngine: XmusicStorageEngine,
  private val playlistRepository: PlaylistRepository,
  private val listeningStatsRepository: ListeningStatsRepository,
  private val searchHistoryRepository: SearchHistoryRepository,
  private val scope: CoroutineScope,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
  internal data class ArtistFeedbackRecord(
    val displayName: String,
    val delta: Double,
    val updatedAtMs: Long,
  )

  internal data class SkipRecord(
    val titleKey: String,
    val skippedAtMs: Long,
  )

  internal data class PersistedRadioProfile(
    var lastVibeMode: RadioVibeMode = RadioVibeMode.DEFAULT,
    val seedGenreIds: MutableList<String> = mutableListOf(),
    val dislikedTracks: MutableList<DislikedRadioTrack> = mutableListOf(),
    val artistFeedback: MutableMap<String, ArtistFeedbackRecord> = linkedMapOf(),
    val recentSkips: MutableList<SkipRecord> = mutableListOf(),
  )

  companion object {
    const val KEY_RADIO_PROFILE = "@xmusic_private_radio_profile_v1"
    private const val MAX_DISLIKED_TRACKS = 300
    private const val MAX_ARTIST_FEEDBACK = 200
    private const val MAX_RECENT_SKIPS = 80
    internal const val EARLY_SKIP_COOLDOWN_MS = 24L * 3_600_000L
    internal const val NOSTALGIC_THRESHOLD_MS = 14L * 24L * 3_600_000L
    private const val RECENCY_HALF_LIFE_DAYS = 14.0

    internal fun parseDislikeRules(raw: String?): List<DislikeRule> {
      if (raw.isNullOrBlank()) return emptyList()
      val rules = ArrayList<DislikeRule>()
      for (rawLine in raw.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#")) continue
        val atIdx = line.indexOf('@')
        if (atIdx < 0) {
          rules.add(DislikeRule(namePart = line.lowercase(Locale.ROOT), singerPart = null))
        } else {
          val name = line.substring(0, atIdx).trim().lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
          val singer = line.substring(atIdx + 1).trim().lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
          if (name != null || singer != null) {
            rules.add(DislikeRule(namePart = name, singerPart = singer))
          }
        }
      }
      return rules
    }

    internal fun parseProfileJson(raw: String?): PersistedRadioProfile {
      if (raw.isNullOrBlank()) return PersistedRadioProfile()
      return try {
        val root = JSONObject(raw)
        val profile = PersistedRadioProfile(
          lastVibeMode = RadioVibeMode.fromId(root.optString("lastVibeMode", "default")),
        )
        root.optJSONArray("seedGenreIds")?.let { arr ->
          for (i in 0 until arr.length()) {
            val id = arr.optString(i, "").trim()
            if (id.isNotEmpty() && RadioGenreCatalog.find(id) != null && id !in profile.seedGenreIds) {
              profile.seedGenreIds.add(id)
            }
          }
        }
        root.optJSONArray("dislikedTracks")?.let { arr ->
          val seen = HashSet<String>()
          for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val trackId = obj.optString("trackId", "").trim()
            val titleKey = obj.optString("titleKey", "").trim()
            val key = trackId.ifEmpty { titleKey }
            if (key.isEmpty() || !seen.add(key)) continue
            profile.dislikedTracks.add(
              DislikedRadioTrack(
                trackId = trackId,
                titleKey = titleKey,
                name = obj.optString("name", ""),
                singer = obj.optString("singer", ""),
                dislikedAtMs = obj.optLong("dislikedAtMs", 0L),
              ),
            )
          }
        }
        root.optJSONObject("artistFeedback")?.let { mapObj ->
          val keys = mapObj.keys()
          while (keys.hasNext()) {
            val key = keys.next()
            val o = mapObj.optJSONObject(key) ?: continue
            val delta = o.optDouble("delta", 0.0)
            if (delta.isFinite() && delta != 0.0) {
              profile.artistFeedback[key] = ArtistFeedbackRecord(
                displayName = o.optString("displayName", key),
                delta = delta.coerceIn(-12.0, 12.0),
                updatedAtMs = o.optLong("updatedAtMs", 0L),
              )
            }
          }
        }
        root.optJSONArray("recentSkips")?.let { arr ->
          for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val tk = o.optString("titleKey", "").trim()
            val ts = o.optLong("skippedAtMs", 0L)
            if (tk.isNotEmpty() && ts > 0L) {
              profile.recentSkips.add(SkipRecord(tk, ts))
            }
          }
        }
        profile
      } catch (_: Exception) {
        PersistedRadioProfile()
      }
    }

    internal fun serializeProfileJson(profile: PersistedRadioProfile): String {
      val root = JSONObject()
      root.put("lastVibeMode", profile.lastVibeMode.id)
      root.put("seedGenreIds", JSONArray().apply { profile.seedGenreIds.forEach { put(it) } })
      root.put(
        "dislikedTracks",
        JSONArray().apply {
          for (item in profile.dislikedTracks.take(MAX_DISLIKED_TRACKS)) {
            put(
              JSONObject().apply {
                put("trackId", item.trackId)
                put("titleKey", item.titleKey)
                put("name", item.name)
                put("singer", item.singer)
                put("dislikedAtMs", item.dislikedAtMs)
              },
            )
          }
        },
      )
      val fbObj = JSONObject()
      val sortedFb = profile.artistFeedback.entries
        .sortedByDescending { it.value.updatedAtMs }
        .take(MAX_ARTIST_FEEDBACK)
      for ((k, v) in sortedFb) {
        fbObj.put(
          k,
          JSONObject().apply {
            put("displayName", v.displayName)
            put("delta", v.delta)
            put("updatedAtMs", v.updatedAtMs)
          },
        )
      }
      root.put("artistFeedback", fbObj)
      root.put(
        "recentSkips",
        JSONArray().apply {
          for (skip in profile.recentSkips.take(MAX_RECENT_SKIPS)) {
            put(
              JSONObject().apply {
                put("titleKey", skip.titleKey)
                put("skippedAtMs", skip.skippedAtMs)
              },
            )
          }
        },
      )
      return root.toString()
    }

    internal fun computeTimeDecay(timestampMs: Long, nowMs: Long, halfLifeDays: Double = RECENCY_HALF_LIFE_DAYS): Double {
      if (timestampMs <= 0L || timestampMs > nowMs + 300_000L) return 0.65
      val ageDays = (nowMs - timestampMs).coerceAtLeast(0L) / 86_400_000.0
      return 0.35 + 0.65 * 2.0.pow(-ageDays / halfLifeDays)
    }

    internal fun trackTitleKey(track: MusicTrack): String {
      val primaryArtist = SmartShuffleEngine.normalizePrimaryArtist(track.singer)
      return SmartShuffleEngine.normalizeTitleArtistKey(track.name, primaryArtist)
    }
  }

  private val lock = Any()
  private var persisted: PersistedRadioProfile = PersistedRadioProfile()

  private val _summary = MutableStateFlow(TasteProfileSummary())
  val summary: StateFlow<TasteProfileSummary> = _summary.asStateFlow()

  private val _lastVibeMode = MutableStateFlow(RadioVibeMode.DEFAULT)
  val lastVibeMode: StateFlow<RadioVibeMode> = _lastVibeMode.asStateFlow()

  init {
    scope.launch(Dispatchers.IO) {
      reloadFromStorage()
    }
  }

  fun reloadFromStorage() {
    val parsed = parseProfileJson(storageEngine.getItem(KEY_RADIO_PROFILE))
    synchronized(lock) {
      persisted = parsed
    }
    _lastVibeMode.value = parsed.lastVibeMode
    refreshSummary()
  }

  fun refreshSummary() {
    _summary.value = buildTasteProfile().toSummary()
  }

  fun setLastVibeMode(mode: RadioVibeMode) {
    val changed = synchronized(lock) {
      if (persisted.lastVibeMode == mode) return@synchronized false
      persisted.lastVibeMode = mode
      true
    }
    _lastVibeMode.value = mode
    if (changed) persistAsync()
  }

  fun setSeedGenres(genreIds: List<String>) {
    val valid = genreIds.map { it.trim() }
      .filter { RadioGenreCatalog.find(it) != null }
      .distinct()
      .take(4)
    synchronized(lock) {
      persisted.seedGenreIds.clear()
      persisted.seedGenreIds.addAll(valid)
    }
    persistAsync()
    refreshSummary()
  }

  /**
   * Positive signal when a user completes a track (>= 70% listened) or favorites it in radio mode.
   */
  fun recordPositiveSignal(track: MusicTrack, strong: Boolean) {
    val now = clockMs()
    val artistKey = SmartShuffleEngine.normalizePrimaryArtist(track.singer)
    val displayArtist = ListeningStatsRepository.extractPrimarySinger(track.singer)
    val boost = if (strong) 2.2 else 0.75
    synchronized(lock) {
      if (artistKey.isNotEmpty()) {
        val prev = persisted.artistFeedback[artistKey]
        val nextDelta = ((prev?.delta ?: 0.0) + boost).coerceIn(-12.0, 12.0)
        persisted.artistFeedback[artistKey] = ArtistFeedbackRecord(
          displayName = displayArtist.ifBlank { prev?.displayName ?: artistKey },
          delta = nextDelta,
          updatedAtMs = now,
        )
      }
      // If user explicitly liked a previously skipped track, remove its skip cooldown
      val tk = trackTitleKey(track)
      if (tk.isNotEmpty()) {
        persisted.recentSkips.removeAll { it.titleKey == tk }
      }
    }
    persistAsync()
    refreshSummary()
  }

  /**
   * Mild negative signal when user manually skips a radio track within the first 20 seconds.
   */
  fun recordEarlySkip(track: MusicTrack) {
    val now = clockMs()
    val artistKey = SmartShuffleEngine.normalizePrimaryArtist(track.singer)
    val displayArtist = ListeningStatsRepository.extractPrimarySinger(track.singer)
    val tk = trackTitleKey(track)
    synchronized(lock) {
      if (artistKey.isNotEmpty()) {
        val prev = persisted.artistFeedback[artistKey]
        val nextDelta = ((prev?.delta ?: 0.0) - 0.65).coerceIn(-12.0, 12.0)
        persisted.artistFeedback[artistKey] = ArtistFeedbackRecord(
          displayName = displayArtist.ifBlank { prev?.displayName ?: artistKey },
          delta = nextDelta,
          updatedAtMs = now,
        )
      }
      if (tk.isNotEmpty()) {
        persisted.recentSkips.removeAll { it.titleKey == tk }
        persisted.recentSkips.add(0, SkipRecord(tk, now))
        if (persisted.recentSkips.size > MAX_RECENT_SKIPS) {
          persisted.recentSkips.subList(MAX_RECENT_SKIPS, persisted.recentSkips.size).clear()
        }
      }
    }
    persistAsync()
    refreshSummary()
  }

  /**
   * Strong negative signal when user explicitly taps "Dislike" in Private Radio.
   */
  fun recordDislike(track: MusicTrack): DislikedRadioTrack {
    val now = clockMs()
    val tk = trackTitleKey(track)
    val entry = DislikedRadioTrack(
      trackId = track.id,
      titleKey = tk,
      name = track.name,
      singer = track.singer,
      dislikedAtMs = now,
    )
    val artistKey = SmartShuffleEngine.normalizePrimaryArtist(track.singer)
    val displayArtist = ListeningStatsRepository.extractPrimarySinger(track.singer)
    synchronized(lock) {
      persisted.dislikedTracks.removeAll {
        it.trackId == track.id || (tk.isNotEmpty() && it.titleKey == tk)
      }
      persisted.dislikedTracks.add(0, entry)
      if (persisted.dislikedTracks.size > MAX_DISLIKED_TRACKS) {
        persisted.dislikedTracks.subList(MAX_DISLIKED_TRACKS, persisted.dislikedTracks.size).clear()
      }
      if (artistKey.isNotEmpty()) {
        val prev = persisted.artistFeedback[artistKey]
        val nextDelta = ((prev?.delta ?: 0.0) - 2.6).coerceIn(-12.0, 12.0)
        persisted.artistFeedback[artistKey] = ArtistFeedbackRecord(
          displayName = displayArtist.ifBlank { prev?.displayName ?: artistKey },
          delta = nextDelta,
          updatedAtMs = now,
        )
      }
    }
    persistAsync()
    refreshSummary()
    return entry
  }

  fun removeDislike(trackId: String, titleKey: String = "") {
    val removedEntry = synchronized(lock) {
      val idx = persisted.dislikedTracks.indexOfFirst {
        (trackId.isNotEmpty() && it.trackId == trackId) ||
          (titleKey.isNotEmpty() && it.titleKey == titleKey)
      }
      if (idx < 0) return@synchronized null
      val entry = persisted.dislikedTracks.removeAt(idx)
      val artistKey = SmartShuffleEngine.normalizePrimaryArtist(entry.singer)
      if (artistKey.isNotEmpty()) {
        persisted.artistFeedback[artistKey]?.let { prev ->
          val restored = (prev.delta + 2.0).coerceIn(-12.0, 12.0)
          if (kotlin.math.abs(restored) < 0.05) {
            persisted.artistFeedback.remove(artistKey)
          } else {
            persisted.artistFeedback[artistKey] = prev.copy(delta = restored, updatedAtMs = clockMs())
          }
        }
      }
      entry
    }
    if (removedEntry != null) {
      persistAsync()
      refreshSummary()
    }
  }

  fun buildTasteProfile(): TasteProfile {
    val now = clockMs()
    val loveTracks = playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_LOVE)
    val defaultTracks = playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_DEFAULT)
    val userPlaylists = playlistRepository.userPlaylists.value
    val userPlaylistTracks = ArrayList<MusicTrack>()
    for (pl in userPlaylists.take(12)) {
      userPlaylistTracks.addAll(playlistRepository.getTracksSnapshot(pl.id).take(100))
    }

    val statsSnapshot = listeningStatsRepository.snapshot.value
    val lastPlayedMap = listeningStatsRepository.getLastPlayedAtSnapshot()
    val searchHistory = searchHistoryRepository.history.value
    val globalDislikeRules = parseDislikeRules(storageEngine.getItem(BackupRepository.KEY_DISLIKE))

    val explicitGenres: List<String>
    val dislikedList: List<DislikedRadioTrack>
    val artistFbSnapshot: Map<String, ArtistFeedbackRecord>
    val recentSkipKeys: Set<String>
    synchronized(lock) {
      explicitGenres = persisted.seedGenreIds.toList()
      dislikedList = persisted.dislikedTracks.toList()
      artistFbSnapshot = LinkedHashMap(persisted.artistFeedback)
      recentSkipKeys = persisted.recentSkips
        .filter { now - it.skippedAtMs in 0L..EARLY_SKIP_COOLDOWN_MS }
        .mapTo(HashSet()) { it.titleKey }
    }

    val dislikedIds = dislikedList.mapNotNull { it.trackId.takeIf { id -> id.isNotBlank() } }.toHashSet()
    val dislikedTitleKeys = dislikedList.mapNotNull { it.titleKey.takeIf { tk -> tk.isNotBlank() } }.toHashSet()

    fun isTrackBlocked(track: MusicTrack): Boolean {
      if (track.id in dislikedIds) return true
      val tk = trackTitleKey(track)
      if (tk.isNotEmpty() && tk in dislikedTitleKeys) return true
      if (globalDislikeRules.any { it.matches(track.name, track.singer) }) return true
      return false
    }

    val artistScores = LinkedHashMap<String, Double>()
    val artistDisplayNames = LinkedHashMap<String, String>()
    fun addArtistScore(rawSinger: String, points: Double) {
      val key = SmartShuffleEngine.normalizePrimaryArtist(rawSinger)
      if (key.isEmpty()) return
      artistScores[key] = (artistScores[key] ?: 0.0) + points
      if (!artistDisplayNames.containsKey(key)) {
        val display = ListeningStatsRepository.extractPrimarySinger(rawSinger)
        if (display.isNotBlank()) artistDisplayNames[key] = display
      }
    }

    val knownTrackIds = HashSet<String>()
    val knownTitleKeys = HashSet<String>()
    fun markKnown(track: MusicTrack) {
      knownTrackIds.add(track.id)
      val tk = trackTitleKey(track)
      if (tk.isNotEmpty()) knownTitleKeys.add(tk)
    }

    // 1. Love playlist (highest explicit weight)
    for (track in loveTracks) {
      markKnown(track)
      if (!isTrackBlocked(track)) {
        addArtistScore(track.singer, 3.0)
      }
    }

    // 2. User-created playlists
    for (track in userPlaylistTracks) {
      markKnown(track)
      if (!isTrackBlocked(track)) {
        addArtistScore(track.singer, 1.3)
      }
    }

    // 3. Recent listening stats (time-decayed play count + duration)
    for (entry in statsSnapshot.topTracks) {
      knownTrackIds.add(entry.id)
      val tk = SmartShuffleEngine.normalizeTitleArtistKey(
        entry.name,
        SmartShuffleEngine.normalizePrimaryArtist(entry.singer),
      )
      if (tk.isNotEmpty()) knownTitleKeys.add(tk)
      if (entry.id in dislikedIds || (tk.isNotEmpty() && tk in dislikedTitleKeys)) continue
      val decay = computeTimeDecay(entry.lastPlayedAt, now)
      val playScore = ln(1.0 + entry.playCount.toDouble()) * 2.4 + ln(1.0 + entry.totalSeconds / 180.0) * 1.1
      addArtistScore(entry.singer, playScore * decay)
    }
    for (recent in statsSnapshot.recentHistory.take(40)) {
      knownTrackIds.add(recent.id)
      val tk = SmartShuffleEngine.normalizeTitleArtistKey(
        recent.name,
        SmartShuffleEngine.normalizePrimaryArtist(recent.singer),
      )
      if (tk.isNotEmpty()) knownTitleKeys.add(tk)
      if (recent.id in dislikedIds || (tk.isNotEmpty() && tk in dislikedTitleKeys)) continue
      val decay = computeTimeDecay(recent.playedAt, now, halfLifeDays = 7.0)
      addArtistScore(recent.singer, 0.9 * decay)
    }

    // 4. Default trial list (light signal)
    for (track in defaultTracks.take(40)) {
      markKnown(track)
      if (!isTrackBlocked(track)) {
        addArtistScore(track.singer, 0.45)
      }
    }

    // 5. Explicit & implicit radio feedback adjustments (decayed)
    val artistAdjustments = LinkedHashMap<String, Double>()
    for ((artistKey, fb) in artistFbSnapshot) {
      val decay = computeTimeDecay(fb.updatedAtMs, now, halfLifeDays = 21.0)
      val adj = fb.delta * decay
      artistAdjustments[artistKey] = adj
      if (artistScores.containsKey(artistKey) || adj > 0.0) {
        artistScores[artistKey] = (artistScores[artistKey] ?: 0.0) + adj
        if (!artistDisplayNames.containsKey(artistKey) && fb.displayName.isNotBlank()) {
          artistDisplayNames[artistKey] = fb.displayName
        }
      }
    }

    val topArtists = artistScores.entries
      .filter { it.value > 0.4 }
      .sortedByDescending { it.value }
      .take(24)
      .map { (key, score) ->
        ArtistAffinity(
          displayName = artistDisplayNames[key] ?: key,
          normalizedKey = key,
          score = score,
        )
      }

    // Build diverse seed pool (prefer tx/wy online tracks, limit 2 per artist)
    val seedCandidates = ArrayList<Pair<MusicTrack, Double>>()
    val seenSeedKeys = HashSet<String>()
    fun considerSeed(track: MusicTrack, weight: Double) {
      if (track.isLocal || isTrackBlocked(track)) return
      val tk = trackTitleKey(track).ifEmpty { track.id }
      if (!seenSeedKeys.add(tk)) return
      val sourceBonus = when (track.source) {
        "tx" -> 1.25
        "wy" -> 1.15
        else -> 1.0
      }
      seedCandidates.add(track to (weight * sourceBonus))
    }

    for (entry in statsSnapshot.topTracks.take(30)) {
      val track = entry.toMusicTrack() ?: continue
      val decay = computeTimeDecay(entry.lastPlayedAt, now)
      considerSeed(track, (2.0 + ln(1.0 + entry.playCount)) * decay)
    }
    for (track in loveTracks.take(40)) {
      considerSeed(track, 2.8)
    }
    for (recent in statsSnapshot.recentHistory.take(20)) {
      val track = recent.toMusicTrack() ?: continue
      considerSeed(track, 1.8 * computeTimeDecay(recent.playedAt, now, halfLifeDays = 7.0))
    }
    for (track in userPlaylistTracks.take(40)) {
      considerSeed(track, 1.4)
    }

    val artistSeedCount = HashMap<String, Int>()
    val seedTracks = ArrayList<MusicTrack>(20)
    for ((track, _) in seedCandidates.sortedByDescending { it.second }) {
      val aKey = SmartShuffleEngine.normalizePrimaryArtist(track.singer)
      if (aKey.isNotEmpty()) {
        val cnt = artistSeedCount[aKey] ?: 0
        if (cnt >= 2) continue
        artistSeedCount[aKey] = cnt + 1
      }
      seedTracks.add(track)
      if (seedTracks.size >= 20) break
    }

    // Nostalgic favorites: love + topTracks not played in >= 14 days (fallback to older love tracks)
    val nostalgicCandidates = LinkedHashMap<String, Pair<MusicTrack, Long>>()
    for (track in loveTracks) {
      if (isTrackBlocked(track)) continue
      val lastPlayed = lastPlayedMap[track.id] ?: 0L
      nostalgicCandidates[track.id] = track to lastPlayed
    }
    for (entry in statsSnapshot.topTracks) {
      val track = entry.toMusicTrack() ?: continue
      if (isTrackBlocked(track)) continue
      val existing = nostalgicCandidates[track.id]
      if (existing == null) {
        nostalgicCandidates[track.id] = track to entry.lastPlayedAt
      }
    }
    val trulyNostalgic = nostalgicCandidates.values
      .filter { (_, playedAt) -> playedAt == 0L || (now - playedAt) >= NOSTALGIC_THRESHOLD_MS }
      .sortedBy { it.second }
      .map { it.first }
    val nostalgicFavorites = if (trulyNostalgic.size >= 5) {
      trulyNostalgic.take(40)
    } else {
      nostalgicCandidates.values.sortedBy { it.second }.map { it.first }.take(40)
    }

    // Infer preferred genre IDs from explicit choices + playlist names + top artists + search history
    val genreScoreMap = LinkedHashMap<String, Double>()
    for (gid in explicitGenres) {
      genreScoreMap[gid] = (genreScoreMap[gid] ?: 0.0) + 5.0
    }
    val textCorpus = buildList {
      userPlaylists.forEach { add(it.name.lowercase(Locale.ROOT)) }
      topArtists.take(12).forEach { add(it.displayName.lowercase(Locale.ROOT)) }
      searchHistory.take(12).forEach { add(it.lowercase(Locale.ROOT)) }
    }
    for (spec in RadioGenreCatalog.ALL) {
      var hits = 0
      for (text in textCorpus) {
        if (spec.matchKeywords.any { kw -> text.contains(kw) }) {
          hits++
        }
      }
      if (hits > 0) {
        genreScoreMap[spec.id] = (genreScoreMap[spec.id] ?: 0.0) + hits * 1.4
      }
    }
    val preferredGenres = genreScoreMap.entries
      .sortedByDescending { it.value }
      .map { it.key }
      .ifEmpty { listOf("mandopop") }

    val totalSignals = loveTracks.size + statsSnapshot.totalPlays + userPlaylistTracks.size + explicitGenres.size
    val needsColdStart = seedTracks.isEmpty() && topArtists.isEmpty() && explicitGenres.isEmpty()

    return TasteProfile(
      topArtists = topArtists,
      seedTracks = seedTracks,
      nostalgicFavorites = nostalgicFavorites,
      preferredGenres = preferredGenres,
      explicitGenreIds = explicitGenres,
      dislikedTrackIds = dislikedIds,
      dislikedTitleKeys = dislikedTitleKeys,
      dislikedTracks = dislikedList,
      artistScoreAdjustments = artistAdjustments,
      recentSkippedTitleKeys = recentSkipKeys,
      globalDislikeRules = globalDislikeRules,
      lastPlayedAtByTrackId = lastPlayedMap,
      knownTrackIds = knownTrackIds,
      knownTitleKeys = knownTitleKeys,
      needsColdStart = needsColdStart,
      totalSignals = totalSignals,
    )
  }

  private fun persistAsync() {
    val json = synchronized(lock) { serializeProfileJson(persisted) }
    scope.launch(Dispatchers.IO) {
      storageEngine.setItem(KEY_RADIO_PROFILE, json)
    }
  }
}
