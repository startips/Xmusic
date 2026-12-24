package com.startips.xmusic

import com.startips.xmusic.data.local.LocalMusicRepository
import com.startips.xmusic.data.local.LocalMusicRepository.Companion.LocalTrackPresence
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListDetailInfo
import com.startips.xmusic.data.musicsdk.common.SongListDetailResult
import com.startips.xmusic.data.stats.ListeningStatsRepository
import com.startips.xmusic.data.stats.StatTrackEntry
import com.startips.xmusic.data.storage.PlaylistAutoRefreshManager
import com.startips.xmusic.data.storage.PlaylistAutoRefreshManager.Companion.AutoRefreshOutcome
import com.startips.xmusic.data.storage.UserPlaylistInfo
import com.startips.xmusic.data.storage.fetchOnlinePlaylistFull
import com.startips.xmusic.data.storage.normalizePlaylistSourceListId
import com.startips.xmusic.ui.components.list.sourceDisplayNameRes
import com.startips.xmusic.ui.screen.home.isRefreshablePlaylist
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistRefreshFixesUnitTest {

  private fun mkTrack(id: String, localFilePath: String? = null) = MusicTrack(
    id = id,
    source = if (id.startsWith("local_")) "local" else "wy",
    songId = id,
    name = "Song $id",
    singer = "Singer",
    albumName = "",
    localFilePath = localFilePath,
  )

  @Test
  fun statsPlaylistRefreshabilityAndParsingWorkCorrectly() {
    assertTrue(
      UserPlaylistInfo("u1", "Top", source = ListeningStatsRepository.SOURCE_STATS, sourceListId = "stats_top_20")
        .isRefreshablePlaylist(),
    )
    assertTrue(
      UserPlaylistInfo("u2", "Legacy Top", source = ListeningStatsRepository.SOURCE_STATS, sourceListId = "stats_top_50")
        .isRefreshablePlaylist(),
    )
    assertTrue(
      UserPlaylistInfo("u3", "Jay", source = ListeningStatsRepository.SOURCE_STATS, sourceListId = "stats_artist_周杰伦")
        .isRefreshablePlaylist(),
    )
    assertFalse(
      UserPlaylistInfo("u4", "Bad Artist", source = ListeningStatsRepository.SOURCE_STATS, sourceListId = "stats_artist_  ")
        .isRefreshablePlaylist(),
    )
    assertFalse(
      UserPlaylistInfo("u5", "Bad Stats", source = ListeningStatsRepository.SOURCE_STATS, sourceListId = "unknown_key")
        .isRefreshablePlaylist(),
    )
    assertFalse(
      UserPlaylistInfo("u6", "Unknown Src", source = "foo", sourceListId = "123")
        .isRefreshablePlaylist(),
    )
    assertFalse(
      UserPlaylistInfo("u7", "Manual", source = null, sourceListId = null)
        .isRefreshablePlaylist(),
    )
    assertTrue(
      UserPlaylistInfo("u8", "WY", source = "wy", sourceListId = "999")
        .isRefreshablePlaylist(listOf("wy", "tx")),
    )

    assertNull(ListeningStatsRepository.parseArtistFilterFromSourceListId("stats_top_20"))
    assertNull(ListeningStatsRepository.parseArtistFilterFromSourceListId("stats_top_50"))
    assertEquals("周杰伦", ListeningStatsRepository.parseArtistFilterFromSourceListId("stats_artist_周杰伦"))
    assertEquals("S.H.E", ListeningStatsRepository.parseArtistFilterFromSourceListId("stats_artist_ S.H.E "))
    assertNull(ListeningStatsRepository.parseArtistFilterFromSourceListId("stats_artist_"))
    assertNull(ListeningStatsRepository.parseArtistFilterFromSourceListId("other"))

    assertEquals(R.string.source_alias_stats, sourceDisplayNameRes("xmusic_stats"))

    val entries = listOf(
      StatTrackEntry("wy_1", "A", "周杰伦", "wy", null, 5, 1000L, 100L),
      StatTrackEntry("wy_2", "B", "Avril Lavigne", "wy", null, 9, 1800L, 200L),
      StatTrackEntry("wy_3", "C", "V", "wy", null, 4, 800L, 300L),
    )
    val globalKey = ListeningStatsRepository.parseArtistFilterFromSourceListId("stats_top_20")
    assertEquals(
      listOf("wy_2", "wy_1", "wy_3"),
      ListeningStatsRepository.filterTopTracksForArtist(entries, globalKey).map { it.id },
    )
    val vKey = ListeningStatsRepository.parseArtistFilterFromSourceListId("stats_artist_V")
    assertEquals(
      listOf("wy_3"),
      ListeningStatsRepository.filterTopTracksForArtist(entries, vKey).map { it.id },
    )
  }

  @Test
  fun fetchOnlinePlaylistFullCapturesInfoAndPaginates() = runBlocking {
    var calls = 0
    val fetched = fetchOnlinePlaylistFull(
      fetchPage = { page ->
        calls++
        when (page) {
          1 -> SongListDetailResult(
            list = listOf(mkTrack("wy_1"), mkTrack("wy_2")),
            page = 1,
            limit = 2,
            total = 3,
            source = "wy",
            info = SongListDetailInfo("First Title", "https://example.com/c.jpg", "desc", "author", "100"),
          )
          else -> SongListDetailResult(
            list = listOf(mkTrack("wy_2"), mkTrack("wy_3")),
            page = 2,
            limit = 2,
            total = 3,
            source = "wy",
            info = SongListDetailInfo("Ignored Page 2 Title", null, null, "", null),
          )
        }
      },
    )
    assertEquals(2, calls)
    assertEquals("First Title", fetched.info?.name)
    assertEquals(listOf("wy_1", "wy_2", "wy_3"), fetched.tracks.map { it.id })
  }

  @Test
  fun normalizePlaylistSourceListIdExtractsCanonicalIds() {
    assertEquals(
      "123456",
      normalizePlaylistSourceListId("wy", "https://music.163.com/#/playlist?id=123456&userid=99"),
    )
    assertEquals(
      "78910",
      normalizePlaylistSourceListId("tx", "https://y.qq.com/n/ryqq/playlist/78910"),
    )
    assertEquals(
      "555666",
      normalizePlaylistSourceListId("tx", "https://i.y.qq.com/n2/m/share/details/taoge.html?disstid=555666"),
    )
    assertEquals(
      "444333",
      normalizePlaylistSourceListId("kw", "https://www.kuwo.cn/playlist_detail/444333?playlistId=444333"),
    )
    assertEquals(
      "mg_clean_99",
      normalizePlaylistSourceListId("mg", "https://music.migu.cn/v3/music/playlist/mg_clean_99") { "mg_clean_99" },
    )
    assertEquals(
      "raw_id_1",
      normalizePlaylistSourceListId("mg", "raw_id_1") { null },
    )
    assertEquals("98765", normalizePlaylistSourceListId("wy", "  98765  "))
  }

  @Test
  fun findMissingLocalTrackIdsHandlesPresenceAndSafetyGuards() {
    val existing = listOf(
      mkTrack("local_discovered", "/music/ok.mp3"),
      mkTrack("local_exists", "/music/other.mp3"),
      mkTrack("local_missing", "/music/deleted.mp3"),
      mkTrack("local_unknown", "/music/no_perm.mp3"),
      mkTrack("local_empty", ""),
      mkTrack("local_app_dl", "/storage/emulated/0/Download/Xmusic/app.flac"),
    )
    val missing = LocalMusicRepository.findMissingLocalTrackIds(
      existingTracks = existing,
      discoveredIds = setOf("local_discovered"),
      excludedDownloadsDir = "/storage/emulated/0/Download/Xmusic",
      presenceChecker = { track ->
        when (track.id) {
          "local_exists" -> LocalTrackPresence.EXISTS
          "local_missing" -> LocalTrackPresence.MISSING
          "local_unknown" -> LocalTrackPresence.UNKNOWN
          else -> LocalTrackPresence.UNKNOWN
        }
      },
    )
    assertEquals(listOf("local_missing", "local_empty", "local_app_dl"), missing)
  }

  @Test
  fun autoRefreshDiffEvaluationEnforcesStrategyB() {
    val t1 = mkTrack("wy_1")
    val t2 = mkTrack("wy_2")
    val t3 = mkTrack("wy_3")
    val localExtra = mkTrack("wy_local_extra")

    assertEquals(
      AutoRefreshOutcome.NO_CHANGE,
      PlaylistAutoRefreshManager.evaluateRefreshDiff(listOf(t1, t2), listOf(t1, t2)),
    )
    assertEquals(
      AutoRefreshOutcome.APPLY_SILENTLY,
      PlaylistAutoRefreshManager.evaluateRefreshDiff(listOf(t1, t2), listOf(t1, t2, t3)),
    )
    assertEquals(
      AutoRefreshOutcome.APPLY_SILENTLY,
      PlaylistAutoRefreshManager.evaluateRefreshDiff(listOf(t1, t2), listOf(t2, t1)),
    )
    assertEquals(
      AutoRefreshOutcome.NEEDS_CONFIRM,
      PlaylistAutoRefreshManager.evaluateRefreshDiff(listOf(t1, localExtra), listOf(t1, t2)),
    )
    assertEquals(
      AutoRefreshOutcome.NEEDS_CONFIRM,
      PlaylistAutoRefreshManager.evaluateRefreshDiff(listOf(t1, t2), listOf(t1)),
    )
  }

  @Test
  fun autoRefreshDueSelectionRespectsTtlBackoffOrderingAndCap() {
    val now = 100L * 60L * 60L * 1000L
    val ttl = PlaylistAutoRefreshManager.ONLINE_REFRESH_TTL_MS
    val backoff = PlaylistAutoRefreshManager.FAILURE_BACKOFF_MS
    val supported = setOf("wy", "tx", "kw", "kg", "mg")

    val fresh = UserPlaylistInfo("fresh", "Fresh", "wy", "1", locationUpdateTime = now - ttl + 1L)
    val future = UserPlaylistInfo("future", "Future", "wy", "2", locationUpdateTime = now + 60_000L)
    val stats = UserPlaylistInfo("stats", "Stats", ListeningStatsRepository.SOURCE_STATS, "stats_top_20", locationUpdateTime = 1L)
    val unknown = UserPlaylistInfo("unknown", "Unknown", "other", "3", locationUpdateTime = 1L)
    val manual = UserPlaylistInfo("manual", "Manual", null, null, locationUpdateTime = null)
    val backedOff = UserPlaylistInfo("backoff", "Backoff", "wy", "4", locationUpdateTime = 1L)
    val backoffExpired = UserPlaylistInfo("backoff_ok", "BackoffOk", "wy", "5", locationUpdateTime = now - ttl - 10L)
    val nullTime = UserPlaylistInfo("null_ts", "NullTs", "tx", "6", locationUpdateTime = null)
    val oldest = UserPlaylistInfo("oldest", "Oldest", "kw", "7", locationUpdateTime = 100L)
    val old1 = UserPlaylistInfo("old1", "Old1", "kg", "8", locationUpdateTime = 200L)
    val old2 = UserPlaylistInfo("old2", "Old2", "mg", "9", locationUpdateTime = 300L)
    val old3 = UserPlaylistInfo("old3", "Old3", "wy", "10", locationUpdateTime = 400L)
    val old4 = UserPlaylistInfo("old4", "Old4", "wy", "11", locationUpdateTime = 500L)

    val failures = mapOf(
      "backoff" to (now - backoff + 1000L),
      "backoff_ok" to (now - backoff),
    )

    val all = listOf(fresh, future, stats, unknown, manual, backedOff, backoffExpired, nullTime, oldest, old1, old2, old3, old4)
    val selected = PlaylistAutoRefreshManager.selectDueOnlinePlaylists(
      playlists = all,
      supportedOnlineSources = supported,
      nowMs = now,
      lastFailedAtMs = failures,
    )
    assertEquals(listOf("null_ts", "oldest", "old1", "old2", "old3"), selected.map { it.id })
    assertFalse(
      PlaylistAutoRefreshManager.isOnlinePlaylistDue(fresh, supported, now, failures),
    )
    assertFalse(
      PlaylistAutoRefreshManager.isOnlinePlaylistDue(future, supported, now, failures),
    )
    assertFalse(
      PlaylistAutoRefreshManager.isOnlinePlaylistDue(stats, supported, now, failures),
    )
    assertFalse(
      PlaylistAutoRefreshManager.isOnlinePlaylistDue(backedOff, supported, now, failures),
    )
    assertTrue(
      PlaylistAutoRefreshManager.isOnlinePlaylistDue(backoffExpired, supported, now, failures),
    )
  }
}
