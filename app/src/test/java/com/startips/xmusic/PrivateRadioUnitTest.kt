package com.startips.xmusic

import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.musicsdk.tx.TxMusicSdk
import com.startips.xmusic.data.musicsdk.tx.TxTrackRelationResult
import com.startips.xmusic.data.musicsdk.wy.WyMusicSdk
import com.startips.xmusic.data.radio.ArtistAffinity
import com.startips.xmusic.data.radio.CachedRadioChannel
import com.startips.xmusic.data.radio.DislikeRule
import com.startips.xmusic.data.radio.DislikedRadioTrack
import com.startips.xmusic.data.radio.PrivateRadioChannelCache
import com.startips.xmusic.data.radio.PrivateRadioEngine
import com.startips.xmusic.data.radio.RadioCatalogClient
import com.startips.xmusic.data.radio.RadioReasonType
import com.startips.xmusic.data.radio.RadioTrackReason
import com.startips.xmusic.data.radio.RadioVibeMode
import com.startips.xmusic.data.radio.TasteProfile
import com.startips.xmusic.data.radio.TasteProfileRepository
import com.startips.xmusic.playback.PlaybackManager
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PrivateRadioUnitTest {

  private fun track(
    id: String,
    source: String = "tx",
    name: String = "Song $id",
    singer: String = "Artist $id",
    album: String = "Album $id",
    durationSec: Double = 220.0,
    txSongId: String? = null,
  ): MusicTrack = MusicTrack(
    id = "${source}_$id",
    source = source,
    songId = id,
    name = name,
    singer = singer,
    albumName = album,
    interval = "03:40",
    durationSec = durationSec,
    txSongId = txSongId,
  )

  private class FakeCatalogClient(
    private val txRelations: Map<String, TxTrackRelationResult> = emptyMap(),
    private val wyPlaylists: Map<String, List<SongListItem>> = emptyMap(),
    private val searchResults: Map<String, List<MusicTrack>> = emptyMap(),
    private val songListSearches: List<SongListItem> = emptyList(),
    private val playlistTracks: Map<String, List<MusicTrack>> = emptyMap(),
    private val leaderboardTracks: List<MusicTrack> = emptyList(),
  ) : RadioCatalogClient {
    override suspend fun getTxTrackRelations(track: MusicTrack): TxTrackRelationResult =
      txRelations[track.songId] ?: TxTrackRelationResult(emptyList(), emptyList())

    override suspend fun getWyRelatedPlaylists(track: MusicTrack): List<SongListItem> =
      wyPlaylists[track.songId].orEmpty()

    override suspend fun searchMusic(source: String, keyword: String, page: Int, limit: Int): List<MusicTrack> =
      searchResults[keyword].orEmpty()

    override suspend fun searchSongLists(source: String, keyword: String, limit: Int): List<SongListItem> =
      songListSearches

    override suspend fun getSongListTracks(source: String, playlistId: String): List<MusicTrack> =
      playlistTracks["$source:$playlistId"].orEmpty()

    override suspend fun getLeaderboardTracks(source: String, bangId: String): List<MusicTrack> =
      leaderboardTracks
  }

  @Test
  fun parseQqSimilarSongsAndRelatedPlaylistsMatchesLiveSchema() {
    val rawJson = """
      {
        "code": 0,
        "simiSongs": {
          "code": 0,
          "data": {
            "vecSong": [
              {
                "track": {
                  "id": 5646,
                  "mid": "003PSWcB4EDl6P",
                  "title": "开始懂了",
                  "singer": [{"name": "孙燕姿", "mid": "001pWERg3vFgg8"}],
                  "album": {"name": "我要的幸福", "mid": "004KRIQr1oCp2A"},
                  "interval": 271,
                  "file": {"media_mid": "003PSWcB4EDl6P", "size_128mp3": 4336000, "size_320mp3": 10840000}
                }
              },
              {
                "track": {
                  "id": 5646,
                  "mid": "003PSWcB4EDl6P",
                  "title": "开始懂了",
                  "singer": [{"name": "孙燕姿", "mid": "001pWERg3vFgg8"}],
                  "album": {"name": "我要的幸福", "mid": "004KRIQr1oCp2A"},
                  "interval": 271,
                  "file": {"media_mid": "003PSWcB4EDl6P", "size_128mp3": 4336000}
                }
              }
            ]
          }
        },
        "relPlaylists": {
          "code": 0,
          "data": {
            "vecPlaylist": [
              {
                "tid": 8085346588,
                "songNum": 263,
                "cover": "http://qpic.y.qq.com/cover.jpg",
                "title": "华语流行丨借晴天之笔吟颂青春",
                "creator": "考拉",
                "playCnt": "120万"
              }
            ]
          }
        }
      }
    """.trimIndent()
    val root = JSONObject(rawJson)

    val songs = TxMusicSdk.parseSimilarSongsResponse(root)
    assertEquals(1, songs.size)
    assertEquals("tx_003PSWcB4EDl6P", songs[0].id)
    assertEquals("开始懂了", songs[0].name)
    assertEquals("孙燕姿", songs[0].singer)
    assertEquals("5646", songs[0].txSongId)

    val playlists = TxMusicSdk.parseRelatedPlaylistsResponse(root)
    assertEquals(1, playlists.size)
    assertEquals("8085346588", playlists[0].id)
    assertEquals("tx", playlists[0].source)
    assertTrue(playlists[0].img!!.startsWith("https://"))
    assertEquals(263, playlists[0].total)
  }

  @Test
  fun parseWySimiPlaylistsExtractsValidPlaylists() {
    val rawJson = """
      {
        "code": 200,
        "playlists": [
          {
            "id": 156934569,
            "name": "这些充满画面感的音乐",
            "coverImgUrl": "https://p1.music.126.net/test.jpg",
            "playCount": 74097440,
            "trackCount": 120,
            "creator": {"nickname": "云音乐精选"}
          }
        ]
      }
    """.trimIndent()
    val wy = WyMusicSdk()
    val parsed = wy.parseSimiPlaylistsResponse(JSONObject(rawJson))
    assertEquals(1, parsed.size)
    assertEquals("156934569", parsed[0].id)
    assertEquals("wy", parsed[0].source)
    assertEquals("这些充满画面感的音乐", parsed[0].name)
  }

  @Test
  fun parseDislikeRulesAndProfileJsonRoundtrip() {
    val rules = TasteProfileRepository.parseDislikeRules(
      """
      # comment line
      晴天@周杰伦
      @某噪音歌手
      某个单曲名
      """.trimIndent(),
    )
    assertEquals(3, rules.size)
    assertTrue(rules[0].matches("晴天", "周杰伦"))
    assertFalse(rules[0].matches("晴天", "林俊杰"))
    assertTrue(rules[1].matches("任意歌", "某噪音歌手"))
    assertTrue(rules[2].matches("某个单曲名", "任意人"))

    val persisted = TasteProfileRepository.PersistedRadioProfile(
      lastVibeMode = RadioVibeMode.LATE_NIGHT,
      seedGenreIds = mutableListOf("folk", "light"),
      dislikedTracks = mutableListOf(
        DislikedRadioTrack("tx_1", "bad::singer", "Bad Song", "Singer", 1_700_000_000_000L),
      ),
      artistFeedback = linkedMapOf(
        "周杰伦" to TasteProfileRepository.ArtistFeedbackRecord("周杰伦", 4.5, 1_700_000_000_000L),
      ),
      recentSkips = mutableListOf(
        TasteProfileRepository.SkipRecord("skip::a", 1_700_000_000_000L),
      ),
    )
    val json = TasteProfileRepository.serializeProfileJson(persisted)
    val restored = TasteProfileRepository.parseProfileJson(json)
    assertEquals(RadioVibeMode.LATE_NIGHT, restored.lastVibeMode)
    assertEquals(listOf("folk", "light"), restored.seedGenreIds)
    assertEquals(1, restored.dislikedTracks.size)
    assertEquals("Bad Song", restored.dislikedTracks[0].name)
    assertEquals(4.5, restored.artistFeedback["周杰伦"]?.delta ?: 0.0, 0.001)
    assertEquals(1, restored.recentSkips.size)

    // Backup integration check
    val backupObj = BackupRepository.buildAllBackupObject(
      defaultTracks = emptyList(),
      loveTracks = emptyList(),
      userLists = emptyList(),
      userListTracks = emptyMap(),
      rawSettingsJson = null,
      rawDislike = null,
      rawStatsJson = null,
      rawEqProfilesJson = null,
      rawRadioProfileJson = json,
    )
    assertNotNull(backupObj.optJSONObject("privateRadioProfile"))
    assertEquals("late_night", backupObj.getJSONObject("privateRadioProfile").getString("lastVibeMode"))
  }

  @Test
  fun noiseFilterRejectsKaraokeDjShortClipsAndLateNightLoudTracks() {
    assertTrue(PrivateRadioEngine.isNoiseTrack(track("1", name = "晴天 (伴奏)"), RadioVibeMode.DEFAULT))
    assertTrue(PrivateRadioEngine.isNoiseTrack(track("2", name = "夜曲 DJ版"), RadioVibeMode.DEFAULT))
    assertTrue(PrivateRadioEngine.isNoiseTrack(track("3", name = "片段", durationSec = 25.0), RadioVibeMode.DEFAULT))
    assertFalse(PrivateRadioEngine.isNoiseTrack(track("4", name = "晴天", durationSec = 269.0), RadioVibeMode.DEFAULT))

    val edm = track("5", name = "Night Club Remix", singer = "DJ Test")
    assertTrue(PrivateRadioEngine.isNoiseTrack(edm, RadioVibeMode.LATE_NIGHT))
    assertFalse(PrivateRadioEngine.isNoiseTrack(track("6", name = "晴天 (伴奏)"), RadioVibeMode.FAMILIAR, allowFromNostalgic = true))
  }

  @Test
  fun multiRecallEngineCombinesChannelsFiltersDislikesAndDeduplicates() = runBlocking {
    val seedTx = track("seed1", source = "tx", name = "晴天", singer = "周杰伦", txSongId = "97773")
    val seedWy = track("seed2", source = "wy", name = "十年", singer = "陈奕迅")

    val disliked = track("bad1", source = "tx", name = "讨厌的歌", singer = "某人")
    val skipped = track("skip1", source = "tx", name = "刚切过的歌", singer = "歌手B")
    val noise = track("noise1", source = "tx", name = "七里香 (伴奏)", singer = "周杰伦")

    val simiGood1 = track("sim1", source = "tx", name = "开始懂了", singer = "孙燕姿")
    val simiGood2 = track("sim2", source = "tx", name = "怎样", singer = "戴佩妮")
    val coTrackA = track("co1", source = "wy", name = "红豆", singer = "王菲")
    val coTrackATxDup = track("co1_tx", source = "tx", name = "红豆", singer = "王菲")
    val coTrackB = track("co2", source = "wy", name = "安静", singer = "周杰伦")
    val artistGem = track("art1", source = "wy", name = "反方向的钟", singer = "周杰伦")
    val nostalgic = track("nos1", source = "wy", name = "富士山下", singer = "陈奕迅")
    val explore = track("exp1", source = "wy", name = "孤勇者", singer = "陈奕迅")
    val explore2 = track("exp2", source = "wy", name = "起风了", singer = "买辣椒也用券")

    val fakeClient = FakeCatalogClient(
      txRelations = mapOf(
        "seed1" to TxTrackRelationResult(
          similarSongs = listOf(simiGood1, simiGood2, disliked, skipped, noise),
          relatedPlaylists = listOf(SongListItem("pl1", "华语精选1", "u1", null, null, source = "tx")),
        ),
      ),
      wyPlaylists = mapOf(
        "seed2" to listOf(SongListItem("pl2", "华语精选2", "u2", null, null, source = "wy")),
      ),
      searchResults = mapOf(
        "周杰伦" to listOf(artistGem, noise),
        "陈奕迅" to listOf(explore),
      ),
      songListSearches = listOf(SongListItem("pl3", "华语热歌", "u3", null, null, source = "wy")),
      playlistTracks = mapOf(
        "tx:pl1" to listOf(coTrackATxDup, coTrackB),
        "wy:pl2" to listOf(coTrackA, disliked),
        "wy:pl3" to listOf(coTrackA, explore2),
      ),
      leaderboardTracks = listOf(explore, explore2),
    )

    val profile = TasteProfile(
      topArtists = listOf(
        ArtistAffinity("周杰伦", "周杰伦", 8.0),
        ArtistAffinity("陈奕迅", "陈奕迅", 6.0),
      ),
      seedTracks = listOf(seedTx, seedWy),
      nostalgicFavorites = listOf(nostalgic),
      preferredGenres = listOf("mandopop"),
      explicitGenreIds = emptyList(),
      dislikedTrackIds = setOf(disliked.id),
      dislikedTitleKeys = setOf(TasteProfileRepository.trackTitleKey(disliked)),
      dislikedTracks = emptyList(),
      artistScoreAdjustments = emptyMap(),
      recentSkippedTitleKeys = setOf(TasteProfileRepository.trackTitleKey(skipped)),
      globalDislikeRules = listOf(DislikeRule(namePart = "屏蔽词曲目", singerPart = null)),
      lastPlayedAtByTrackId = emptyMap(),
      knownTrackIds = setOf(seedTx.id, seedWy.id, nostalgic.id),
      knownTitleKeys = setOf(
        TasteProfileRepository.trackTitleKey(seedTx),
        TasteProfileRepository.trackTitleKey(seedWy),
        TasteProfileRepository.trackTitleKey(nostalgic),
      ),
      needsColdStart = false,
      totalSignals = 20,
    )

    val engine = PrivateRadioEngine(
      catalogClient = fakeClient,
      profileProvider = { profile },
      supportedSourcesProvider = { setOf("wy", "tx") },
      random = Random(42L),
      clockMs = { 1_700_000_000_000L },
    )

    val batch = engine.generateBatchForProfile(
      profile = profile,
      vibe = RadioVibeMode.DEFAULT,
      batchSize = 10,
      excludeTrackIds = emptySet(),
      excludeTitleKeys = emptySet(),
      supportedSources = setOf("wy", "tx"),
    )

    assertTrue("Expected recalled tracks", batch.tracks.size >= 5)
    val resultIds = batch.tracks.map { it.id }.toSet()
    assertFalse("Disliked track must be filtered", disliked.id in resultIds)
    assertFalse("Recently skipped track must be filtered", skipped.id in resultIds)
    assertFalse("Noise track must be filtered", noise.id in resultIds)

    // Cross-source duplicate "红豆" (tx vs wy) should appear at most once
    val redBeanCount = batch.tracks.count { it.name == "红豆" }
    assertTrue("Cross-source duplicate must be deduped (found $redBeanCount)", redBeanCount <= 1)

    // Reasons should exist for every track
    assertEquals(batch.tracks.size, batch.reasons.size)

    // DISCOVER mode must not pull nostalgic favorites
    val discoverBatch = engine.generateBatchForProfile(
      profile = profile,
      vibe = RadioVibeMode.DISCOVER,
      batchSize = 10,
      excludeTrackIds = emptySet(),
      excludeTitleKeys = emptySet(),
      supportedSources = setOf("wy", "tx"),
    )
    assertTrue(
      "Discover mode should not emit NOSTALGIC_FAVORITE reasons",
      discoverBatch.reasons.values.none { it.type == RadioReasonType.NOSTALGIC_FAVORITE },
    )
  }

  @Test
  fun playbackManagerRadioRefillFeedbackAndTrimHelpers() {
    // Refill trigger when remaining <= 5
    assertFalse(PlaybackManager.shouldRefillRadioQueue(isActive = false, isLoading = false, queueSize = 10, currentIndex = 8))
    assertFalse(PlaybackManager.shouldRefillRadioQueue(isActive = true, isLoading = true, queueSize = 10, currentIndex = 8))
    assertFalse(PlaybackManager.shouldRefillRadioQueue(isActive = true, isLoading = false, queueSize = 16, currentIndex = 5))
    assertTrue(PlaybackManager.shouldRefillRadioQueue(isActive = true, isLoading = false, queueSize = 16, currentIndex = 10))
    assertTrue(PlaybackManager.shouldRefillRadioQueue(isActive = true, isLoading = false, queueSize = 16, currentIndex = 15))

    // Implicit feedback classification
    assertEquals(
      PlaybackManager.RadioImplicitFeedback.COMPLETION,
      PlaybackManager.classifyRadioFeedback(fromTrackEnd = true, positionSec = 10.0, durationSec = 200.0),
    )
    assertEquals(
      PlaybackManager.RadioImplicitFeedback.COMPLETION,
      PlaybackManager.classifyRadioFeedback(fromTrackEnd = false, positionSec = 150.0, durationSec = 200.0),
    )
    assertEquals(
      PlaybackManager.RadioImplicitFeedback.EARLY_SKIP,
      PlaybackManager.classifyRadioFeedback(fromTrackEnd = false, positionSec = 8.0, durationSec = 200.0),
    )
    assertEquals(
      PlaybackManager.RadioImplicitFeedback.NEUTRAL,
      PlaybackManager.classifyRadioFeedback(fromTrackEnd = false, positionSec = 60.0, durationSec = 200.0),
    )

    // Merge + trim queue keeps history bounded and adjusts currentIndex accurately
    val existing = (0 until 40).map { track("old_$it") }
    val existingReasons = existing.associate { it.id to RadioTrackReason(RadioReasonType.STYLE_EXPLORE, "华语") }
    val incoming = listOf(existing[39], track("new_1"), track("new_2"))
    val incomingReasons = incoming.associate { it.id to RadioTrackReason(RadioReasonType.SIMILAR_TRACK, "晴天") }

    val merged = PlaybackManager.mergeAndTrimRadioQueue(
      existingQueue = existing,
      currentIndex = 36,
      existingReasons = existingReasons,
      incomingTracks = incoming,
      incomingReasons = incomingReasons,
      maxHistoryBeforeCurrent = 30,
    )
    // Dropped 6 old tracks (36 - 30), added 2 unique new tracks -> 40 - 6 + 2 = 36
    assertEquals(36, merged.queue.size)
    assertEquals(30, merged.currentIndex)
    assertEquals("tx_old_36", merged.queue[merged.currentIndex].id)
    assertEquals("tx_new_2", merged.queue.last().id)
    assertEquals(RadioReasonType.SIMILAR_TRACK, merged.reasons["tx_new_1"]?.type)
  }

  @Test
  fun channelCacheTtlAndJsonRoundtripAndWindowing() {
    val t0 = 1_700_000_000_000L
    val tracks = (0 until 12).map { track("c$it", name = "Track $it", singer = "Singer $it") }
    val reasons = mapOf(
      tracks[0].id to RadioTrackReason(RadioReasonType.SIMILAR_TRACK, "晴天"),
      tracks[5].id to RadioTrackReason(RadioReasonType.PLAYLIST_COOCCURRENCE, "3"),
    )
    val channel = CachedRadioChannel(
      vibe = RadioVibeMode.DISCOVER,
      tracks = tracks,
      reasons = reasons,
      currentIndex = 5,
      generatedAtMs = t0,
    )

    // Fresh within 2h TTL when >= 3 tracks remain
    assertTrue(channel.isFresh(t0 + PrivateRadioChannelCache.TTL_MS - 1_000L))
    // Expired past 2h TTL
    assertFalse(channel.isFresh(t0 + PrivateRadioChannelCache.TTL_MS + 1_000L))
    // Stale when fewer than 3 tracks remain at the tail
    val nearEnd = channel.copy(currentIndex = 10)
    assertFalse(nearEnd.isFresh(t0 + 1_000L))

    // Serialize / parse roundtrip preserves tracks, reasons, currentIndex, and timestamp
    val raw = PrivateRadioChannelCache.serializeJson(mapOf(RadioVibeMode.DISCOVER to channel))
    val parsed = PrivateRadioChannelCache.parseJson(raw)
    val restored = parsed[RadioVibeMode.DISCOVER]
    assertNotNull(restored)
    assertEquals(t0, restored!!.generatedAtMs)
    assertEquals(tracks[5].id, restored.tracks[restored.currentIndex].id)
    assertEquals(RadioReasonType.PLAYLIST_COOCCURRENCE, restored.reasons[tracks[5].id]?.type)
    assertEquals("3", restored.reasons[tracks[5].id]?.detail)
  }
}
