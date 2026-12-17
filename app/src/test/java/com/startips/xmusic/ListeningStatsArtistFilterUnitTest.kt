package com.startips.xmusic

import com.startips.xmusic.data.stats.ListeningStatsRepository
import com.startips.xmusic.data.stats.ListeningStatsSnapshot
import com.startips.xmusic.data.stats.StatTrackEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ListeningStatsArtistFilterUnitTest {

  @Test
  fun nonTop20ArtistsStillResolveAllTheirTracksConsistently() {
    val raw = ListeningStatsRepository.Companion.RawStatsData(
      totalPlays = 283,
      totalSeconds = 60_000L,
    )

    // Dominant artist occupies all 20 slots of global topTracks (plus 5 extra tracks).
    for (i in 1..25) {
      raw.tracks["kg_jay_$i"] = StatTrackEntry(
        id = "kg_jay_$i",
        name = "Jay Song $i",
        singer = if (i % 5 == 0) "周杰伦、梁心颐" else "周杰伦",
        source = "kg",
        img = null,
        playCount = 5 + i,
        totalSeconds = (5 + i) * 200L,
        lastPlayedAt = 1_000L + i,
      )
    }

    // Secondary artists have substantial total plays across tracks that do NOT make global Top 20.
    val sheCounts = listOf(4, 4, 3, 3, 2, 2, 2, 2, 1, 1) // sum = 24
    sheCounts.forEachIndexed { idx, count ->
      raw.tracks["tx_she_$idx"] = StatTrackEntry(
        id = "tx_she_$idx",
        name = "SHE Song $idx",
        singer = if (idx == 9) "s.h.e" else "S.H.E",
        source = "tx",
        img = null,
        playCount = count,
        totalSeconds = count * 180L + (10 - idx),
        lastPlayedAt = 2_000L + idx,
      )
    }

    val easonCounts = listOf(4, 3, 3, 2, 2) // sum = 14
    easonCounts.forEachIndexed { idx, count ->
      raw.tracks["mg_eason_$idx"] = StatTrackEntry(
        id = "mg_eason_$idx",
        name = "Eason Song $idx",
        singer = "陈奕迅",
        source = "mg",
        img = null,
        playCount = count,
        totalSeconds = count * 210L,
        lastPlayedAt = 3_000L + idx,
      )
    }

    val sinanCounts = listOf(3, 2, 2, 1, 1) // sum = 9
    sinanCounts.forEachIndexed { idx, count ->
      raw.tracks["wy_sinan_$idx"] = StatTrackEntry(
        id = "wy_sinan_$idx",
        name = "Sinan Song $idx",
        singer = "司南",
        source = "wy",
        img = null,
        playCount = count,
        totalSeconds = count * 190L,
        lastPlayedAt = 4_000L + idx,
      )
    }

    val snap = ListeningStatsRepository.buildSnapshot(raw, LocalDate.of(2026, 12, 17))

    // Global topTracks remains capped at 20 and contains only the globally highest tracks.
    assertEquals(20, snap.topTracks.size)
    assertTrue(snap.topTracks.all { it.singer.startsWith("周杰伦") })

    // Top artists ordering & counts match all recorded tracks (case-insensitively merged).
    assertEquals(listOf("周杰伦", "S.H.E", "陈奕迅", "司南"), snap.topArtists.map { it.singer })
    assertEquals(24, snap.topArtists[1].playCount)
    assertEquals(14, snap.topArtists[2].playCount)
    assertEquals(9, snap.topArtists[3].playCount)

    // Filtering by null returns global Top 20.
    assertEquals(snap.topTracks, snap.tracksForArtist(null))

    // Filtering by dominant artist returns top 20 tracks for that artist.
    val jayTracks = snap.tracksForArtist("周杰伦")
    assertEquals(20, jayTracks.size)
    assertEquals("kg_jay_25", jayTracks.first().id)
    assertEquals("kg_jay_6", jayTracks.last().id)

    // Filtering by other artists returns all their tracks (never 0!), properly ranked.
    val sheTracks = snap.tracksForArtist("S.H.E")
    assertEquals(10, sheTracks.size)
    assertEquals(24, sheTracks.sumOf { it.playCount })
    assertEquals("tx_she_0", sheTracks.first().id)
    assertEquals(sheTracks, snap.tracksForArtist("s.h.e"))

    val easonTracks = snap.tracksForArtist("陈奕迅")
    assertEquals(5, easonTracks.size)
    assertEquals(14, easonTracks.sumOf { it.playCount })
    assertEquals("mg_eason_0", easonTracks.first().id)

    val sinanTracks = snap.tracksForArtist("司南")
    assertEquals(5, sinanTracks.size)
    assertEquals(9, sinanTracks.sumOf { it.playCount })
    assertEquals("wy_sinan_0", sinanTracks.first().id)

    // Every artist in topArtists has non-empty tracks AND matches filterTopTracksForArtist used by syncTopPlaylist.
    for (artist in snap.topArtists) {
      val fromSnap = snap.tracksForArtist(artist.singer)
      val fromRepoFilter = ListeningStatsRepository.filterTopTracksForArtist(raw.tracks.values, artist.singer)
      assertTrue("Expected non-empty tracks for ${artist.singer}", fromSnap.isNotEmpty())
      assertEquals(fromRepoFilter, fromSnap)
    }
  }

  @Test
  fun artistMatchingAvoidsFalseSubstringsAndHandlesSeparators() {
    val raw = ListeningStatsRepository.Companion.RawStatsData(
      totalPlays = 30,
      totalSeconds = 6_000L,
    )
    raw.tracks["wy_v"] = StatTrackEntry("wy_v", "Slow Dancing", "V", "wy", null, 5, 900L, 100L)
    raw.tracks["wy_avril"] = StatTrackEntry("wy_avril", "Complicated", "Avril Lavigne", "wy", null, 10, 2_000L, 200L)
    raw.tracks["wy_david"] = StatTrackEntry("wy_david", "爱很简单", "David Tao", "wy", null, 8, 1_600L, 300L)
    raw.tracks["wy_lin"] = StatTrackEntry("wy_lin", "Solo", "林", "wy", null, 2, 300L, 400L)
    raw.tracks["wy_jj"] = StatTrackEntry("wy_jj", "江南", "林俊杰，蔡卓妍", "wy", null, 4, 800L, 500L)
    raw.tracks["wy_jj2"] = StatTrackEntry("wy_jj2", "小酒窝", "林俊杰 / 蔡卓妍", "wy", null, 1, 400L, 600L)

    val snap = ListeningStatsRepository.buildSnapshot(raw, LocalDate.of(2026, 12, 17))

    assertEquals(listOf("wy_v"), snap.tracksForArtist("V").map { it.id })
    assertEquals(listOf("wy_avril"), snap.tracksForArtist("Avril Lavigne").map { it.id })
    assertEquals(listOf("wy_lin"), snap.tracksForArtist("林").map { it.id })
    assertEquals(listOf("wy_jj", "wy_jj2"), snap.tracksForArtist("林俊杰").map { it.id })
    assertEquals(5, snap.topArtists.first { it.singer == "林俊杰" }.playCount)
  }

  @Test
  fun artistBeyondTop16StillResolvesViaRepoFilterAndManualSnapshotFallbackWorks() {
    val raw = ListeningStatsRepository.Companion.RawStatsData(totalPlays = 200, totalSeconds = 20_000L)
    for (artistIdx in 1..18) {
      raw.tracks["wy_a_$artistIdx"] = StatTrackEntry(
        id = "wy_a_$artistIdx",
        name = "Track $artistIdx",
        singer = "Artist $artistIdx",
        source = "wy",
        img = null,
        playCount = 20 - artistIdx,
        totalSeconds = (20 - artistIdx) * 100L,
        lastPlayedAt = artistIdx.toLong(),
      )
    }

    val snap = ListeningStatsRepository.buildSnapshot(raw, LocalDate.of(2026, 12, 17))
    assertEquals(16, snap.topArtists.size)
    assertEquals(16, snap.artistTopTracks.size)

    // Artist 18 is outside top 16 pills, yet repository filter still finds its track.
    val artist18Tracks = ListeningStatsRepository.filterTopTracksForArtist(raw.tracks.values, "Artist 18")
    assertEquals(listOf("wy_a_18"), artist18Tracks.map { it.id })

    // Snapshot created without precomputed artistTopTracks falls back cleanly to topTracks.
    val manualSnap = ListeningStatsSnapshot(
      topTracks = listOf(
        StatTrackEntry("t1", "Song 1", "S.H.E", "tx", null, 3, 500L, 10L),
        StatTrackEntry("t2", "Song 2", "周杰伦", "kg", null, 5, 900L, 20L),
      ),
    )
    assertEquals(listOf("t1"), manualSnap.tracksForArtist("S.H.E").map { it.id })
  }
}
