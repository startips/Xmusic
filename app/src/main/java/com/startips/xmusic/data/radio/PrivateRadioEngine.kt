package com.startips.xmusic.data.radio

import com.startips.xmusic.data.musicsdk.CrossSourceMatcher
import com.startips.xmusic.data.musicsdk.MusicSdkRegistry
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.musicsdk.tx.TxTrackRelationResult
import com.startips.xmusic.playback.SmartShuffleEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Abstraction over domestic music SDK calls for Private Radio recall, enabling
 * both 12-hour in-memory TTL caching in production and deterministic unit tests.
 */
interface RadioCatalogClient {
  suspend fun getTxTrackRelations(track: MusicTrack): TxTrackRelationResult
  suspend fun getWyRelatedPlaylists(track: MusicTrack): List<SongListItem>
  suspend fun searchMusic(source: String, keyword: String, page: Int = 1, limit: Int = 20): List<MusicTrack>
  suspend fun searchSongLists(source: String, keyword: String, limit: Int = 6): List<SongListItem>
  suspend fun getSongListTracks(source: String, playlistId: String): List<MusicTrack>
  suspend fun getLeaderboardTracks(source: String, bangId: String): List<MusicTrack>
}

class CachedMusicSdkRadioClient(
  private val registry: MusicSdkRegistry,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
) : RadioCatalogClient {
  companion object {
    private const val TTL_MS = 12L * 3_600_000L
    private const val MAX_CACHE_ENTRIES = 120
    private const val REQUEST_TIMEOUT_MS = 6_500L
  }

  private data class Entry<T>(val value: T, val tsMs: Long)

  private val txRelCache = ConcurrentHashMap<String, Entry<TxTrackRelationResult>>()
  private val wyRelCache = ConcurrentHashMap<String, Entry<List<SongListItem>>>()
  private val playlistTracksCache = ConcurrentHashMap<String, Entry<List<MusicTrack>>>()
  private val leaderboardCache = ConcurrentHashMap<String, Entry<List<MusicTrack>>>()

  private fun <T> pruneIfNeeded(map: ConcurrentHashMap<String, Entry<T>>) {
    if (map.size <= MAX_CACHE_ENTRIES) return
    val oldest = map.entries.sortedBy { it.value.tsMs }.take(map.size - MAX_CACHE_ENTRIES / 2)
    for ((k, _) in oldest) map.remove(k)
  }

  override suspend fun getTxTrackRelations(track: MusicTrack): TxTrackRelationResult {
    val key = track.txSongId?.takeIf { it.isNotBlank() } ?: track.songId
    val now = clockMs()
    txRelCache[key]?.takeIf { now - it.tsMs in 0L..TTL_MS }?.let { return it.value }
    val res = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
      runCatching { registry.tx.getTrackRelations(track, songNum = 16, playlistNum = 4) }.getOrNull()
    } ?: TxTrackRelationResult(emptyList(), emptyList())
    if (res.similarSongs.isNotEmpty() || res.relatedPlaylists.isNotEmpty()) {
      txRelCache[key] = Entry(res, now)
      pruneIfNeeded(txRelCache)
    }
    return res
  }

  override suspend fun getWyRelatedPlaylists(track: MusicTrack): List<SongListItem> {
    val key = track.songId
    val now = clockMs()
    wyRelCache[key]?.takeIf { now - it.tsMs in 0L..TTL_MS }?.let { return it.value }
    val res = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
      runCatching { registry.wy.getRelatedPlaylists(track, limit = 4) }.getOrNull()
    }.orEmpty()
    if (res.isNotEmpty()) {
      wyRelCache[key] = Entry(res, now)
      pruneIfNeeded(wyRelCache)
    }
    return res
  }

  override suspend fun searchMusic(source: String, keyword: String, page: Int, limit: Int): List<MusicTrack> {
    val sdk = registry.get(source) ?: return emptyList()
    return withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
      runCatching { sdk.searchMusic(keyword, page = page, limit = limit).list }.getOrNull()
    }.orEmpty()
  }

  override suspend fun searchSongLists(source: String, keyword: String, limit: Int): List<SongListItem> {
    val sdk = registry.get(source) ?: return emptyList()
    return withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
      runCatching { sdk.searchSongLists(keyword, page = 1, limit = limit).list }.getOrNull()
    }.orEmpty()
  }

  override suspend fun getSongListTracks(source: String, playlistId: String): List<MusicTrack> {
    val key = "$source:$playlistId"
    val now = clockMs()
    playlistTracksCache[key]?.takeIf { now - it.tsMs in 0L..TTL_MS }?.let { return it.value }
    val sdk = registry.get(source) ?: return emptyList()
    val res = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
      runCatching { sdk.getSongListDetail(playlistId, page = 1).list.take(80) }.getOrNull()
    }.orEmpty()
    if (res.isNotEmpty()) {
      playlistTracksCache[key] = Entry(res, now)
      pruneIfNeeded(playlistTracksCache)
    }
    return res
  }

  override suspend fun getLeaderboardTracks(source: String, bangId: String): List<MusicTrack> {
    val key = "$source:$bangId"
    val now = clockMs()
    leaderboardCache[key]?.takeIf { now - it.tsMs in 0L..TTL_MS }?.let { return it.value }
    val sdk = registry.get(source) ?: return emptyList()
    val res = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
      runCatching { sdk.getLeaderboardDetail(bangId, page = 1).list.take(60) }.getOrNull()
    }.orEmpty()
    if (res.isNotEmpty()) {
      leaderboardCache[key] = Entry(res, now)
      pruneIfNeeded(leaderboardCache)
    }
    return res
  }

  fun clearCache() {
    txRelCache.clear()
    wyRelCache.clear()
    playlistTracksCache.clear()
    leaderboardCache.clear()
  }
}

/**
 * Pure domestic 5-source multi-recall + ranking engine for Xmusic Private Radio.
 *
 * Recall channels:
 * 1. Similar tracks via QQ Music anonymous TrackRelationServer (`GetSimilarSongs`).
 * 2. Playlist co-occurrence via QQ/WY related playlists + 5-source playlist search (local ItemCF proxy).
 * 3. Favorite artist deep dive (unheard tracks from top affinity artists).
 * 4. Nostalgic favorites (loved / top tracks unheard for >= 14 days).
 * 5. Style/genre leaderboard exploration (anti-filter-bubble discovery).
 */
class PrivateRadioEngine(
  private val catalogClient: RadioCatalogClient,
  private val profileProvider: () -> TasteProfile,
  private val supportedSourcesProvider: () -> Set<String> = { emptySet() },
  private val random: Random = Random.Default,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
  companion object {
    const val DEFAULT_BATCH_SIZE = 16
    const val REFILL_THRESHOLD = 5

    private val NOISE_VERSION_TOKENS = listOf(
      "伴奏", "伴唱", "卡拉ok", "无人声", "去人声", "消音", "纯伴奏",
      "instrumental", "karaoke", "off vocal", "minus one", "backing track",
      "dj版", "dj舞曲", "慢摇", "串烧", "喊麦", "抖音完整版", "热播版",
      "slowed", "sped up", "speed up", "nightcore", "0.8x", "1.2x",
      "铃声", "来电铃声", "试听版", "片段", "preview", "demo",
      "翻唱", "cover",
    )

    private val LATE_NIGHT_LOUD_TOKENS = listOf(
      "dj", "电音", "蹦迪", "夜店", "狂欢", "嗨曲", "舞曲", "重金属",
      "hardstyle", "edm", "trap", "club", "rave", "remix", "说唱", "rap",
    )

    private val LATE_NIGHT_KEYWORDS = listOf(
      "深夜治愈", "晚安民谣", "睡前轻音乐", "安静抒情", "夜色爵士",
    )

    internal data class ChannelQuotas(
      val similar: Int,
      val cooccurrence: Int,
      val artistDive: Int,
      val nostalgic: Int,
      val explore: Int,
    )

    internal fun quotasForVibe(vibe: RadioVibeMode, batchSize: Int): ChannelQuotas {
      val n = batchSize.coerceAtLeast(6)
      return when (vibe) {
        RadioVibeMode.DEFAULT -> {
          val sim = (n * 0.31).toInt().coerceAtLeast(2)
          val co = (n * 0.25).toInt().coerceAtLeast(2)
          val art = (n * 0.19).toInt().coerceAtLeast(1)
          val nos = (n * 0.18).toInt().coerceAtLeast(1)
          val exp = (n - sim - co - art - nos).coerceAtLeast(1)
          ChannelQuotas(sim, co, art, nos, exp)
        }
        RadioVibeMode.DISCOVER -> {
          val sim = (n * 0.35).toInt().coerceAtLeast(2)
          val co = (n * 0.35).toInt().coerceAtLeast(2)
          val art = (n * 0.15).toInt().coerceAtLeast(1)
          val exp = (n - sim - co - art).coerceAtLeast(2)
          ChannelQuotas(sim, co, art, nostalgic = 0, explore = exp)
        }
        RadioVibeMode.FAMILIAR -> {
          val nos = (n * 0.55).toInt().coerceAtLeast(3)
          val art = (n * 0.25).toInt().coerceAtLeast(2)
          val sim = (n - nos - art).coerceAtLeast(1)
          ChannelQuotas(sim, cooccurrence = 1, artistDive = art, nostalgic = nos, explore = 0)
        }
        RadioVibeMode.LATE_NIGHT -> {
          val co = (n * 0.40).toInt().coerceAtLeast(2)
          val sim = (n * 0.25).toInt().coerceAtLeast(2)
          val nos = (n * 0.20).toInt().coerceAtLeast(1)
          val exp = (n - co - sim - nos).coerceAtLeast(1)
          ChannelQuotas(sim, co, artistDive = 1, nostalgic = nos, explore = exp)
        }
      }
    }

    internal fun isNoiseTrack(track: MusicTrack, vibe: RadioVibeMode, allowFromNostalgic: Boolean = false): Boolean {
      if (allowFromNostalgic) return false
      val combined = "${track.name} ${track.albumName}".lowercase(Locale.ROOT)
      if (NOISE_VERSION_TOKENS.any { combined.contains(it) }) return true
      if (vibe == RadioVibeMode.LATE_NIGHT) {
        val withSinger = "$combined ${track.singer}".lowercase(Locale.ROOT)
        if (LATE_NIGHT_LOUD_TOKENS.any { withSinger.contains(it) }) return true
      }
      if (track.durationSec in 1.0..45.0) return true
      return false
    }

    internal fun temperatureSample(
      scored: List<ScoredCandidate>,
      count: Int,
      temperature: Double = 0.85,
      random: Random = Random.Default,
    ): List<ScoredCandidate> {
      if (count <= 0 || scored.isEmpty()) return emptyList()
      if (scored.size <= count) return scored
      val pool = scored.toMutableList()
      val picked = ArrayList<ScoredCandidate>(count)
      val safeTemp = temperature.coerceAtLeast(0.15)
      repeat(count) {
        if (pool.isEmpty()) return@repeat
        val maxScore = pool.maxOf { it.score }
        val weights = DoubleArray(pool.size)
        var sum = 0.0
        for (i in pool.indices) {
          val w = exp(((pool[i].score - maxScore) / safeTemp).coerceIn(-20.0, 0.0))
          weights[i] = w
          sum += w
        }
        var r = random.nextDouble() * sum
        var chosenIdx = pool.lastIndex
        for (i in weights.indices) {
          r -= weights[i]
          if (r <= 0.0) {
            chosenIdx = i
            break
          }
        }
        picked.add(pool.removeAt(chosenIdx))
      }
      return picked
    }
  }

  internal data class ScoredCandidate(
    val track: MusicTrack,
    val titleKey: String,
    val channel: RadioReasonType,
    val reason: RadioTrackReason,
    val score: Double,
  )

  suspend fun generateBatch(
    vibe: RadioVibeMode = RadioVibeMode.DEFAULT,
    batchSize: Int = DEFAULT_BATCH_SIZE,
    excludeTrackIds: Set<String> = emptySet(),
    excludeTitleKeys: Set<String> = emptySet(),
  ): RadioBatchResult = withContext(Dispatchers.IO) {
    val profile = profileProvider()
    generateBatchForProfile(
      profile = profile,
      vibe = vibe,
      batchSize = batchSize,
      excludeTrackIds = excludeTrackIds,
      excludeTitleKeys = excludeTitleKeys,
      supportedSources = supportedSourcesProvider(),
    )
  }

  internal suspend fun generateBatchForProfile(
    profile: TasteProfile,
    vibe: RadioVibeMode,
    batchSize: Int,
    excludeTrackIds: Set<String>,
    excludeTitleKeys: Set<String>,
    supportedSources: Set<String>,
  ): RadioBatchResult = coroutineScope {
    val now = clockMs()
    val quotas = quotasForVibe(vibe, batchSize)

    val blockedIds = HashSet<String>(profile.dislikedTrackIds.size + excludeTrackIds.size).apply {
      addAll(profile.dislikedTrackIds)
      addAll(excludeTrackIds)
    }
    val blockedTitleKeys = HashSet<String>(
      profile.dislikedTitleKeys.size + profile.recentSkippedTitleKeys.size + excludeTitleKeys.size,
    ).apply {
      addAll(profile.dislikedTitleKeys)
      addAll(profile.recentSkippedTitleKeys)
      addAll(excludeTitleKeys)
    }

    fun isEligible(track: MusicTrack, fromNostalgic: Boolean = false): Boolean {
      if (track.id.isBlank() || track.name.isBlank()) return false
      if (track.id in blockedIds) return false
      val tk = TasteProfileRepository.trackTitleKey(track)
      if (tk.isNotEmpty() && tk in blockedTitleKeys) return false
      if (profile.globalDislikeRules.any { it.matches(track.name, track.singer) }) return false
      if (isNoiseTrack(track, vibe, allowFromNostalgic = fromNostalgic)) return false
      return true
    }

    // Pick diverse seeds for this batch (rotate randomly across top 12 seeds so refreshes feel fresh)
    val selectedSeeds = pickRandomSubset(profile.seedTracks.take(14), count = 3)
    val txSeeds = selectedSeeds.filter { it.source == "tx" }.toMutableList()
    val wySeeds = selectedSeeds.filter { it.source == "wy" }

    // If user has no direct tx seed, map 1 non-tx seed to tx so QQ GetSimilarSongs can work for all 5 sources
    val mappedTxSeedPair: Pair<MusicTrack, String>? = if (txSeeds.isEmpty() && selectedSeeds.isNotEmpty()) {
      val anchor = selectedSeeds.first()
      val searchHits = runCatching {
        catalogClient.searchMusic("tx", "${anchor.name} ${anchor.singer}", page = 1, limit = 8)
      }.getOrDefault(emptyList())
      val matched = if (searchHits.isNotEmpty()) {
        CrossSourceMatcher.findMatchingTracks(
          anchor,
          listOf(
            com.startips.xmusic.data.musicsdk.common.SearchMusicResult(
              source = "tx",
              list = searchHits,
              total = searchHits.size,
              page = 1,
              limit = 8,
              allPage = 1,
            ),
          ),
        ).firstOrNull() ?: searchHits.firstOrNull()
      } else {
        null
      }
      matched?.let { it to anchor.name }
    } else {
      null
    }

    // Channel 1 + Related Playlist discovery (concurrent)
    val txRelationSeeds: List<Pair<MusicTrack, String>> = buildList {
      txSeeds.take(2).forEach { add(it to it.name) }
      if (size < 2 && mappedTxSeedPair != null) add(mappedTxSeedPair)
    }

    val txRelationsDeferred = txRelationSeeds.map { (seed, label) ->
      async {
        try {
          label to catalogClient.getTxTrackRelations(seed)
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Exception) {
          label to TxTrackRelationResult(emptyList(), emptyList())
        }
      }
    }

    val wyRelatedDeferred = wySeeds.take(2).map { seed ->
      async {
        try {
          catalogClient.getWyRelatedPlaylists(seed)
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Exception) {
          emptyList()
        }
      }
    }

    // Channel 3: Favorite artist deep dive
    val artistPool = profile.topArtists.take(12)
    val chosenArtists = pickRandomSubset(artistPool, count = if (quotas.artistDive >= 3) 2 else 1)
    val preferredSearchSource = choosePreferredSource(supportedSources, listOf("wy", "tx", "kw", "kg", "mg"))
    val artistDiveDeferred = chosenArtists.map { artist ->
      async {
        try {
          val page = if (random.nextDouble() < 0.45) 2 else 1
          artist to catalogClient.searchMusic(preferredSearchSource, artist.displayName, page = page, limit = 20)
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Exception) {
          artist to emptyList()
        }
      }
    }

    // Channel 5: Genre/leaderboard exploration + Genre playlist search
    val activeGenres = if (vibe == RadioVibeMode.LATE_NIGHT) {
      listOf("light", "folk") + profile.preferredGenres.take(2)
    } else {
      profile.preferredGenres.ifEmpty { listOf("mandopop") }
    }
    val chosenGenreSpec = RadioGenreCatalog.find(activeGenres.random(random))
      ?: RadioGenreCatalog.ALL.first()

    val exploreDeferred = async {
      if (quotas.explore <= 0 && !profile.needsColdStart) return@async emptyList<Pair<MusicTrack, String>>()
      val useWy = ("wy" in supportedSources || supportedSources.isEmpty()) &&
        (chosenGenreSpec.wyBangIds.isNotEmpty() && (random.nextBoolean() || chosenGenreSpec.txBangIds.isEmpty()))
      val (src, bangId) = if (useWy) {
        "wy" to chosenGenreSpec.wyBangIds.random(random)
      } else {
        "tx" to chosenGenreSpec.txBangIds.random(random)
      }
      try {
        catalogClient.getLeaderboardTracks(src, bangId).map { it to chosenGenreSpec.wyTagName }
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
        emptyList()
      }
    }

    val genrePlaylistKeyword = if (vibe == RadioVibeMode.LATE_NIGHT) {
      LATE_NIGHT_KEYWORDS.random(random)
    } else {
      chosenGenreSpec.searchKeywords.random(random)
    }
    val playlistSearchSource = choosePreferredSource(supportedSources, listOf("wy", "tx", "kg", "kw", "mg"))
    val genrePlaylistsDeferred = async {
      try {
        catalogClient.searchSongLists(playlistSearchSource, genrePlaylistKeyword, limit = 4)
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
        emptyList()
      }
    }

    // Await first wave
    val txRelations = txRelationsDeferred.awaitAll()
    val wyRelatedPlaylists = wyRelatedDeferred.awaitAll().flatten()
    val artistDiveResults = artistDiveDeferred.awaitAll()
    val exploreTracks = exploreDeferred.await()
    val genrePlaylists = genrePlaylistsDeferred.await()

    // Collect 3–4 playlists for Co-occurrence recall (Channel 2)
    val playlistTargets = LinkedHashMap<String, SongListItem>()
    fun addPlaylistTarget(item: SongListItem) {
      val key = "${item.source}:${item.id}"
      if (item.id.isNotBlank() && !playlistTargets.containsKey(key)) {
        playlistTargets[key] = item
      }
    }
    if (vibe == RadioVibeMode.LATE_NIGHT) {
      genrePlaylists.take(2).forEach(::addPlaylistTarget)
    }
    txRelations.flatMap { it.second.relatedPlaylists }.take(2).forEach(::addPlaylistTarget)
    wyRelatedPlaylists.take(2).forEach(::addPlaylistTarget)
    genrePlaylists.take(3).forEach(::addPlaylistTarget)

    val fetchedPlaylists = playlistTargets.values.take(4).map { pl ->
      async {
        try {
          pl to catalogClient.getSongListTracks(pl.source, pl.id)
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Exception) {
          pl to emptyList()
        }
      }
    }.awaitAll()

    // Build scored candidate pools per channel
    val artistAffinityByKey = profile.topArtists.associate { it.normalizedKey to it.score }

    fun baseTrackScore(track: MusicTrack, base: Double, fromNostalgic: Boolean = false): Double {
      var s = base
      val artistKey = SmartShuffleEngine.normalizePrimaryArtist(track.singer)
      val affinity = artistAffinityByKey[artistKey] ?: 0.0
      if (affinity > 0.0) {
        s += min(2.2, ln(1.0 + affinity) * 0.75)
      }
      val fbAdj = profile.artistScoreAdjustments[artistKey] ?: 0.0
      if (fbAdj < 0.0) {
        s += max(-3.5, fbAdj * 0.85)
      } else if (fbAdj > 0.0) {
        s += min(1.8, fbAdj * 0.45)
      }
      if (supportedSources.isNotEmpty()) {
        s += if (track.source in supportedSources) 1.15 else -0.75
      }
      val tk = TasteProfileRepository.trackTitleKey(track)
      val isNew = track.id !in profile.knownTrackIds && (tk.isEmpty() || tk !in profile.knownTitleKeys)
      if (!fromNostalgic) {
        s += when {
          isNew && vibe == RadioVibeMode.DISCOVER -> 1.35
          isNew && vibe != RadioVibeMode.FAMILIAR -> 0.75
          !isNew && vibe == RadioVibeMode.DISCOVER -> -1.4
          else -> 0.0
        }
      }
      val playedAt = profile.lastPlayedAtByTrackId[track.id] ?: 0L
      val recencyPenalty = SmartShuffleEngine.computeRecencyPenalty(playedAt, now)
      s -= recencyPenalty * 2.4
      return s
    }

    // 1. Similar tracks candidates
    val similarPool = ArrayList<ScoredCandidate>()
    for ((seedName, rel) in txRelations) {
      for (track in rel.similarSongs) {
        if (!isEligible(track)) continue
        val tk = TasteProfileRepository.trackTitleKey(track).ifEmpty { track.id }
        similarPool.add(
          ScoredCandidate(
            track = track,
            titleKey = tk,
            channel = RadioReasonType.SIMILAR_TRACK,
            reason = RadioTrackReason(RadioReasonType.SIMILAR_TRACK, seedName),
            score = baseTrackScore(track, base = 3.2),
          ),
        )
      }
    }

    // 2. Playlist co-occurrence candidates (count how many distinct fetched playlists contain each titleKey)
    val coCountMap = HashMap<String, Int>()
    val coRepresentative = LinkedHashMap<String, Pair<MusicTrack, String>>()
    for ((pl, tracks) in fetchedPlaylists) {
      val seenInThisPlaylist = HashSet<String>()
      for (track in tracks) {
        if (!isEligible(track)) continue
        val tk = TasteProfileRepository.trackTitleKey(track).ifEmpty { track.id }
        if (!seenInThisPlaylist.add(tk)) continue
        coCountMap[tk] = (coCountMap[tk] ?: 0) + 1
        val existing = coRepresentative[tk]
        if (existing == null || (supportedSources.isNotEmpty() && track.source in supportedSources && existing.first.source !in supportedSources)) {
          coRepresentative[tk] = track to pl.name
        }
      }
    }
    val cooccurrencePool = ArrayList<ScoredCandidate>(coRepresentative.size)
    for ((tk, pair) in coRepresentative) {
      val (track, plName) = pair
      val count = coCountMap[tk] ?: 1
      val coBonus = if (count >= 2) ln(1.0 + count.toDouble()) * 1.85 else 0.0
      val detail = if (count >= 2) "$count" else plName.trim().take(10)
      cooccurrencePool.add(
        ScoredCandidate(
          track = track,
          titleKey = tk,
          channel = RadioReasonType.PLAYLIST_COOCCURRENCE,
          reason = RadioTrackReason(RadioReasonType.PLAYLIST_COOCCURRENCE, detail),
          score = baseTrackScore(track, base = 2.6 + coBonus),
        ),
      )
    }

    // 3. Favorite artist deep dive candidates
    val artistDivePool = ArrayList<ScoredCandidate>()
    for ((artist, tracks) in artistDiveResults) {
      for (track in tracks) {
        if (!isEligible(track)) continue
        val trackArtistKey = SmartShuffleEngine.normalizePrimaryArtist(track.singer)
        if (trackArtistKey != artist.normalizedKey) continue
        val tk = TasteProfileRepository.trackTitleKey(track).ifEmpty { track.id }
        val isUnheard = track.id !in profile.knownTrackIds && tk !in profile.knownTitleKeys
        artistDivePool.add(
          ScoredCandidate(
            track = track,
            titleKey = tk,
            channel = RadioReasonType.FAVORITE_ARTIST,
            reason = RadioTrackReason(RadioReasonType.FAVORITE_ARTIST, artist.displayName),
            score = baseTrackScore(track, base = if (isUnheard) 3.0 else 1.8),
          ),
        )
      }
    }

    // 4. Nostalgic favorites candidates
    val nostalgicPool = ArrayList<ScoredCandidate>()
    if (quotas.nostalgic > 0) {
      for (track in profile.nostalgicFavorites) {
        if (!isEligible(track, fromNostalgic = true)) continue
        val tk = TasteProfileRepository.trackTitleKey(track).ifEmpty { track.id }
        nostalgicPool.add(
          ScoredCandidate(
            track = track,
            titleKey = tk,
            channel = RadioReasonType.NOSTALGIC_FAVORITE,
            reason = RadioTrackReason(RadioReasonType.NOSTALGIC_FAVORITE),
            score = baseTrackScore(track, base = 2.9, fromNostalgic = true),
          ),
        )
      }
    }

    // 5. Explore leaderboard candidates
    val explorePool = ArrayList<ScoredCandidate>()
    for ((track, genreLabel) in exploreTracks) {
      if (!isEligible(track)) continue
      val tk = TasteProfileRepository.trackTitleKey(track).ifEmpty { track.id }
      explorePool.add(
        ScoredCandidate(
          track = track,
          titleKey = tk,
          channel = RadioReasonType.STYLE_EXPLORE,
          reason = RadioTrackReason(RadioReasonType.STYLE_EXPLORE, genreLabel),
          score = baseTrackScore(track, base = 2.2),
        ),
      )
    }

    // Quota-guided temperature sampling with global deduplication by titleKey
    val picked = ArrayList<ScoredCandidate>(batchSize)
    val usedKeys = HashSet<String>()
    val artistCounts = HashMap<String, Int>()
    val maxPerArtist = if (vibe == RadioVibeMode.FAMILIAR) 3 else 2

    fun takeFromPool(pool: List<ScoredCandidate>, quota: Int, temp: Double) {
      if (quota <= 0 || pool.isEmpty() || picked.size >= batchSize) return
      val filtered = pool.filter { cand ->
        if (cand.titleKey in usedKeys) return@filter false
        val aKey = SmartShuffleEngine.normalizePrimaryArtist(cand.track.singer)
        if (aKey.isNotEmpty() && (artistCounts[aKey] ?: 0) >= maxPerArtist) return@filter false
        true
      }
      val sampled = temperatureSample(filtered, quota * 2, temperature = temp, random = random)
      var added = 0
      for (cand in sampled) {
        if (added >= quota || picked.size >= batchSize) break
        val aKey = SmartShuffleEngine.normalizePrimaryArtist(cand.track.singer)
        if (aKey.isNotEmpty() && (artistCounts[aKey] ?: 0) >= maxPerArtist) continue
        if (usedKeys.add(cand.titleKey)) {
          picked.add(cand)
          if (aKey.isNotEmpty()) artistCounts[aKey] = (artistCounts[aKey] ?: 0) + 1
          added++
        }
      }
    }

    val sampleTemp = when (vibe) {
      RadioVibeMode.DISCOVER -> 1.05
      RadioVibeMode.FAMILIAR -> 0.70
      else -> 0.85
    }
    takeFromPool(similarPool, quotas.similar, sampleTemp)
    takeFromPool(cooccurrencePool, quotas.cooccurrence, sampleTemp)
    takeFromPool(artistDivePool, quotas.artistDive, sampleTemp)
    takeFromPool(nostalgicPool, quotas.nostalgic, sampleTemp)
    takeFromPool(explorePool, quotas.explore, sampleTemp)

    // Spillover fill if any channel came up short
    if (picked.size < batchSize) {
      val spillover = (similarPool + cooccurrencePool + artistDivePool + nostalgicPool + explorePool)
        .filter { it.titleKey !in usedKeys }
      val remain = batchSize - picked.size
      val extra = temperatureSample(spillover, remain * 2, temperature = sampleTemp, random = random)
      for (cand in extra) {
        if (picked.size >= batchSize) break
        if (usedKeys.add(cand.titleKey)) {
          picked.add(cand)
        }
      }
    }

    if (picked.isEmpty()) {
      return@coroutineScope RadioBatchResult(emptyList(), emptyMap())
    }

    // Anti-clumping order via SmartShuffleEngine (spread artists & albums cleanly)
    val rawTracks = picked.map { it.track }
    val order = SmartShuffleEngine.generateSmartOrder(
      queue = rawTracks,
      lastPlayedAtByTrackId = profile.lastPlayedAtByTrackId,
      nowMs = now,
      random = random,
    )
    val orderedTracks = order.map { rawTracks[it] }
    val reasonByTrackId = LinkedHashMap<String, RadioTrackReason>(orderedTracks.size)
    for (idx in order) {
      val item = picked[idx]
      reasonByTrackId[item.track.id] = item.reason
    }

    RadioBatchResult(
      tracks = orderedTracks,
      reasons = reasonByTrackId,
    )
  }

  private fun <T> pickRandomSubset(items: List<T>, count: Int): List<T> {
    if (items.size <= count) return items
    return items.shuffled(random).take(count)
  }

  private fun choosePreferredSource(supported: Set<String>, preferenceOrder: List<String>): String {
    if (supported.isNotEmpty()) {
      preferenceOrder.firstOrNull { it in supported }?.let { return it }
    }
    return preferenceOrder.first()
  }
}
