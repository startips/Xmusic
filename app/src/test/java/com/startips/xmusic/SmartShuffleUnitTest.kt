package com.startips.xmusic

import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.playback.PlayMode
import com.startips.xmusic.playback.PlaybackManager
import com.startips.xmusic.playback.SmartShuffleEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SmartShuffleUnitTest {
  private fun track(
    id: String,
    name: String = "Song $id",
    singer: String = "Artist $id",
    album: String = "Album $id",
    source: String = "wy",
  ): MusicTrack = MusicTrack(
    id = id,
    source = source,
    songId = id,
    name = name,
    singer = singer,
    albumName = album,
    interval = "03:30",
    durationSec = 210.0,
  )

  @Test
  fun fullRoundVisitsEveryTrackExactlyOnceWithoutRepeats() {
    val queue = (0 until 50).map { track("t$it", singer = "Artist ${it % 12}", album = "Album ${it % 20}") }
    val engine = SmartShuffleEngine(random = Random(42L), clockMs = { 1_700_000_000_000L })

    engine.selectIndex(queue, 7)
    val visited = mutableListOf(7)
    var cur = 7
    repeat(queue.size - 1) {
      val peeked = engine.peekNextIndex(queue, cur)
      val next = engine.advanceNext(queue, cur)
      assertNotNull(next)
      assertEquals(peeked, next)
      visited.add(next!!)
      cur = next
    }

    assertEquals(queue.size, visited.size)
    assertEquals((0 until queue.size).toSet(), visited.toSet())
  }

  @Test
  fun crossRoundCooldownPreventsBoundaryRepeatsAcrossMultipleRounds() {
    val queue = (0 until 30).map { track("t$it", singer = "Artist ${it % 10}", album = "Album ${it % 15}") }
    val engine = SmartShuffleEngine(random = Random(12345L), clockMs = { 1_700_000_000_000L })

    val rounds = mutableListOf<List<Int>>()
    var cur = 0
    engine.selectIndex(queue, cur)

    repeat(5) { roundIdx ->
      val round = mutableListOf<Int>()
      if (roundIdx == 0) {
        round.add(cur)
        repeat(queue.size - 1) {
          val peeked = engine.peekNextIndex(queue, cur)!!
          val next = engine.advanceNext(queue, cur)!!
          assertEquals(peeked, next)
          round.add(next)
          cur = next
        }
      } else {
        repeat(queue.size) {
          val peeked = engine.peekNextIndex(queue, cur)!!
          val next = engine.advanceNext(queue, cur)!!
          assertEquals(peeked, next)
          round.add(next)
          cur = next
        }
      }
      assertEquals((0 until queue.size).toSet(), round.toSet())
      rounds.add(round)
    }

    val guard = minOf(queue.size / 3, SmartShuffleEngine.MAX_COOLDOWN_GUARD)
    for (r in 0 until rounds.lastIndex) {
      val prevTail = rounds[r].takeLast(guard).toSet()
      val nextHead = rounds[r + 1].take(guard).toSet()
      assertTrue(
        "Round $r tail $prevTail should not intersect Round ${r + 1} head $nextHead",
        prevTail.intersect(nextHead).isEmpty(),
      )
      assertNotEquals(rounds[r].last(), rounds[r + 1].first())
    }
  }

  @Test
  fun tinyTwoAndThreeTrackQueuesNeverRepeatAcrossBoundary() {
    for (size in listOf(2, 3)) {
      val queue = (0 until size).map { track("t$it") }
      val engine = SmartShuffleEngine(random = Random(99L), clockMs = { 1_700_000_000_000L })
      var cur = 0
      engine.selectIndex(queue, cur)
      repeat(20) {
        val peeked = engine.peekNextIndex(queue, cur)!!
        val next = engine.advanceNext(queue, cur)!!
        assertEquals(peeked, next)
        assertNotEquals("Track should never immediately repeat for size=$size", cur, next)
        cur = next
      }
    }
  }

  @Test
  fun spotifyAntiClumpingSpreadsDominantArtistAlbumsAndDuplicateTitles() {
    val queue = mutableListOf<MusicTrack>()
    // 12 tracks by Jay Chou across 3 albums
    for (i in 0 until 12) {
      queue.add(track("jay_$i", name = "Jay Song $i", singer = if (i % 3 == 0) "周杰伦、费玉清" else "周杰伦", album = "JayAlbum ${i % 3}"))
    }
    // 18 tracks by diverse other artists
    for (i in 0 until 18) {
      queue.add(track("other_$i", name = "Other Song $i", singer = "Artist $i", album = "OtherAlbum $i"))
    }
    // Duplicate title/artist from another source + Live variant
    queue.add(track("dup_tx", name = "晴天", singer = "周杰伦", album = "叶惠美", source = "tx"))
    queue.add(track("dup_wy", name = "晴天 (Live)", singer = "周杰伦", album = "演唱会", source = "wy"))
    // Blank / unknown artist local tracks should not be lumped together as one artist
    queue.add(track("local_1", name = "Track A", singer = "", album = "", source = "local"))
    queue.add(track("local_2", name = "Track B", singer = "未知歌手", album = "", source = "local"))

    for (seed in 1L..20L) {
      val order = SmartShuffleEngine.generateSmartOrder(
        queue = queue,
        anchorIndex = 0,
        random = Random(seed),
      )

      assertEquals(queue.size, order.size)
      assertEquals(0, order.first())

      var adjacentSameArtist = 0
      var adjacentSameAlbum = 0
      for (i in 1 until order.size) {
        val prev = queue[order[i - 1]]
        val cur = queue[order[i]]
        val prevArtist = SmartShuffleEngine.normalizePrimaryArtist(prev.singer)
        val curArtist = SmartShuffleEngine.normalizePrimaryArtist(cur.singer)
        if (prevArtist.isNotEmpty() && prevArtist == curArtist) adjacentSameArtist++
        val prevAlbum = SmartShuffleEngine.normalizeAlbum(prev.albumName)
        val curAlbum = SmartShuffleEngine.normalizeAlbum(cur.albumName)
        if (prevAlbum.isNotEmpty() && prevAlbum == curAlbum) adjacentSameAlbum++
      }
      assertEquals("Seed $seed: dominant artist tracks should be separated cleanly", 0, adjacentSameArtist)
      assertEquals("Seed $seed: same-album tracks should not be adjacent", 0, adjacentSameAlbum)
    }
  }

  @Test
  fun recencySoftDecayPushesRecentlyPlayedTracksTowardBack() {
    val nowMs = 1_700_000_000_000L
    assertEquals(0.0, SmartShuffleEngine.computeRecencyPenalty(0L, nowMs), 1e-6)
    assertEquals(0.0, SmartShuffleEngine.computeRecencyPenalty(nowMs - 72L * 3_600_000L, nowMs), 1e-6)
    assertEquals(
      SmartShuffleEngine.RECENCY_WEIGHT / 2.0,
      SmartShuffleEngine.computeRecencyPenalty(nowMs - 24L * 3_600_000L, nowMs),
      1e-6,
    )
    assertEquals(0.0, SmartShuffleEngine.computeRecencyPenalty(nowMs + 600_000L, nowMs), 1e-6)

    val queue = (0 until 40).map { track("t$it", singer = "Artist $it", album = "Album $it") }
    val recentIds = (1..15).map { "t$it" }.toSet()
    val lastPlayedMap = recentIds.associateWith { nowMs - 3_600_000L } // 1 hour ago

    var recentRankSum = 0.0
    var freshRankSum = 0.0
    val trials = 20
    for (seed in 1..trials) {
      val order = SmartShuffleEngine.generateSmartOrder(
        queue = queue,
        anchorIndex = 0,
        lastPlayedAtByTrackId = lastPlayedMap,
        nowMs = nowMs,
        random = Random(seed.toLong()),
      )
      for (pos in 1 until order.size) {
        val id = queue[order[pos]].id
        if (id in recentIds) {
          recentRankSum += pos
        } else {
          freshRankSum += pos
        }
      }
    }
    val avgRecentRank = recentRankSum / (trials * recentIds.size)
    val avgFreshRank = freshRankSum / (trials * (queue.size - 1 - recentIds.size))
    assertTrue(
      "Recently played tracks ($avgRecentRank) should rank significantly later than fresh tracks ($avgFreshRank)",
      avgRecentRank > avgFreshRank + 7.0,
    )
  }

  @Test
  fun markPlayedIfUpcomingPreventsPlayLaterTrackFromRepeatingInCurrentRound() {
    val queue = (0 until 10).map { track("t$it") }
    val engine = SmartShuffleEngine(random = Random(314L), clockMs = { 1_700_000_000_000L })

    engine.selectIndex(queue, 0)
    // Advance once to index cur1
    val cur1 = engine.advanceNext(queue, 0)!!
    // Find an upcoming track 3 steps ahead
    val snapBefore = engine.snapshotForPersistence(queue, cur1)!!
    val upcomingIdx = snapBefore.order[snapBefore.cursor + 3]
    val upcomingTrackId = queue[upcomingIdx].id

    // Simulate user playing upcomingTrackId via Play Later queue
    assertTrue(engine.markPlayedIfUpcoming(queue, upcomingTrackId))
    // External track not in queue does nothing
    assertFalse(engine.markPlayedIfUpcoming(queue, "external_999"))
    // Anchor must remain cur1
    val snapAfter = engine.snapshotForPersistence(queue, cur1)!!
    assertEquals(cur1, snapAfter.order[snapAfter.cursor])

    // Exhaust the rest of the current round; upcomingIdx must NOT appear again!
    val remainingCount = queue.size - 1 - snapAfter.cursor
    val remainingVisited = mutableListOf<Int>()
    var cur = cur1
    repeat(remainingCount) {
      val next = engine.advanceNext(queue, cur)!!
      remainingVisited.add(next)
      cur = next
    }
    assertFalse("Play-later track $upcomingIdx must not repeat in same round", upcomingIdx in remainingVisited)
    assertEquals(remainingCount, remainingVisited.toSet().size)
  }

  @Test
  fun stepPreviousWalksBackWithinAndAcrossRoundsAndReturnsNullAtOrigin() {
    val queue = (0 until 6).map { track("t$it") }
    val engine = SmartShuffleEngine(random = Random(55L), clockMs = { 1_700_000_000_000L })

    engine.selectIndex(queue, 0)
    // At very beginning of fresh playlist -> null (caller restarts track via seekTo(0.0))
    assertNull(engine.stepPrevious(queue, 0))

    // Complete Round 1 and step 2 tracks into Round 2
    val played = mutableListOf(0)
    var cur = 0
    repeat(queue.size + 1) {
      val next = engine.advanceNext(queue, cur)!!
      played.add(next)
      cur = next
    }
    // played has 8 tracks: [r1_0, r1_1, r1_2, r1_3, r1_4, r1_5, r2_0, r2_1]
    assertEquals(8, played.size)

    // Walk backward across Round 2 -> Round 1 boundary
    val back1 = engine.stepPrevious(queue, cur)!!
    assertEquals(played[6], back1) // r2_0
    val back2 = engine.stepPrevious(queue, back1)!!
    assertEquals(played[5], back2) // r1_5 (crossed back into Round 1!)
    val back3 = engine.stepPrevious(queue, back2)!!
    assertEquals(played[4], back3) // r1_4

    // Prefetch & advance forward from cross-round history should replay exact forward path
    assertEquals(played[5], engine.peekNextIndex(queue, back3))
    assertEquals(played[5], engine.advanceNext(queue, back3))
    assertEquals(played[6], engine.peekNextIndex(queue, played[5]))
    assertEquals(played[6], engine.advanceNext(queue, played[5]))
    assertEquals(played[7], engine.peekNextIndex(queue, played[6]))
    assertEquals(played[7], engine.advanceNext(queue, played[6]))
  }

  @Test
  fun manualSelectionAndSourceSwitchPreserveRoundProgress() {
    val queue = (0 until 8).map { track("t$it") }.toMutableList()
    val engine = SmartShuffleEngine(random = Random(88L), clockMs = { 1_700_000_000_000L })

    engine.selectIndex(queue, 0)
    val t1 = engine.advanceNext(queue, 0)!!
    val t2 = engine.advanceNext(queue, t1)!!
    val snapMid = engine.snapshotForPersistence(queue, t2)!!
    val unplayedBefore = snapMid.order.drop(snapMid.cursor + 1).toSet()

    // 1. User manually clicks an already-played track (0) -> unplayed set stays intact, previous returns to t2
    engine.selectIndex(queue, 0)
    val snapAfterReplay = engine.snapshotForPersistence(queue, 0)!!
    assertEquals(unplayedBefore, snapAfterReplay.order.drop(snapAfterReplay.cursor + 1).toSet())
    assertEquals(t2, engine.stepPrevious(queue, 0))
    // Step forward back to 0
    assertEquals(0, engine.advanceNext(queue, t2))

    // 2. Source switch replaces queue[0] with a new track ID without reshuffling
    queue[0] = track("tx_0_alt", source = "tx")
    engine.onTrackReplacedAt(queue, 0)
    assertTrue(engine.isMatchingQueue(queue))
    val snapAfterSwitch = engine.snapshotForPersistence(queue, 0)!!
    assertEquals(unplayedBefore, snapAfterSwitch.order.drop(snapAfterSwitch.cursor + 1).toSet())
  }

  @Test
  fun autoSkipProbingDoesNotMutateCursorAndCommitAdvanceSyncsCorrectly() {
    val queue = (0 until 6).map { track("t$it") }
    val engine = SmartShuffleEngine(random = Random(2026L), clockMs = { 1_700_000_000_000L })

    engine.selectIndex(queue, 0)
    val snap0 = engine.snapshotForPersistence(queue, 0)!!
    val firstUpcoming = snap0.order[1]
    val secondUpcoming = snap0.order[2]

    // Probe skipping track 0 and firstUpcoming -> should suggest secondUpcoming without moving cursor
    val failed = setOf(queue[0].id, queue[firstUpcoming].id)
    val probed = engine.peekNextValidIndex(queue, 0, failed)
    assertEquals(secondUpcoming, probed)
    assertEquals(0, engine.snapshotForPersistence(queue, 0)!!.cursor)

    // Verify PlaybackManager.resolveAutoSkipDecision honors preferredRandomIndex
    val decision = PlaybackManager.resolveAutoSkipDecision(
      queue = queue,
      currentIndex = 0,
      currentTrack = queue[0],
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = PlayMode.RANDOM,
      consecutiveAutoSkips = 0,
      failedTrackIds = failed,
      isLocalTrack = false,
      isUserApiReadyWithMusicUrl = true,
      preferredRandomIndex = probed,
    )
    assertEquals(secondUpcoming, decision.next?.nextQueueIndex)

    // Commit advance to secondUpcoming -> cursor jumps directly to position 2
    engine.commitAdvanceTo(queue, 0, secondUpcoming)
    assertEquals(2, engine.snapshotForPersistence(queue, secondUpcoming)!!.cursor)
  }

  @Test
  fun playSessionSerializationRemapsShuffleOrderAcross200TrackWindowAndStaysBackwardCompatible() {
    val largeQueue = (0 until 300).map { track("q$it", singer = "Artist ${it % 30}") }
    val engine = SmartShuffleEngine(random = Random(7L), clockMs = { 1_700_000_000_000L })
    val curIdx = 150
    engine.selectIndex(largeQueue, curIdx)
    // Advance 40 times so cursor is mid-round
    var active = curIdx
    repeat(40) {
      active = engine.advanceNext(largeQueue, active)!!
    }
    val snap = engine.snapshotForPersistence(largeQueue, active)!!

    val session = PlaybackManager.Companion.SavedPlaySession(
      queue = largeQueue,
      currentIndex = active,
      playMode = PlayMode.RANDOM,
      positionSec = 33.0,
      durationSec = 210.0,
      activeQuality = "320k",
      resolvedSource = "wy",
      shuffleOrder = snap.order,
      shuffleCursor = snap.cursor,
    )
    val raw = PlaybackManager.serializePlaySession(session)
    val parsed = PlaybackManager.parsePlaySession(raw)!!

    assertEquals(200, parsed.queue.size)
    assertEquals(200, parsed.shuffleOrder.size)
    assertTrue(SmartShuffleEngine.isValidPermutation(parsed.shuffleOrder, parsed.queue.size))
    assertTrue(parsed.shuffleCursor in parsed.shuffleOrder.indices)
    assertEquals(parsed.currentIndex, parsed.shuffleOrder[parsed.shuffleCursor])

    // Restoring into a fresh SmartShuffleEngine succeeds
    val restoredEngine = SmartShuffleEngine(random = Random(8L))
    assertTrue(restoredEngine.restore(parsed.queue, parsed.shuffleOrder, parsed.shuffleCursor))
    val restoredSnap = restoredEngine.snapshotForPersistence(parsed.queue, parsed.currentIndex)!!
    assertEquals(parsed.shuffleOrder, restoredSnap.order)
    assertEquals(parsed.shuffleCursor, restoredSnap.cursor)

    // Corrupted shuffleOrder in JSON falls back gracefully without failing parse
    val corruptedJson = JSONObject(raw).apply {
      put("shuffleCursor", 9999)
    }.toString()
    val parsedFallback = PlaybackManager.parsePlaySession(corruptedJson)!!
    assertTrue(parsedFallback.shuffleOrder.isEmpty())
    assertEquals(-1, parsedFallback.shuffleCursor)
  }
}
