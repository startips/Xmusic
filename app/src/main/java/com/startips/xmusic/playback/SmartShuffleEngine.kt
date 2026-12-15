package com.startips.xmusic.playback

import com.startips.xmusic.data.musicsdk.common.MusicTrack
import java.util.Locale
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Background smart shuffle state machine for [PlayMode.RANDOM].
 *
 * Combines three layers without mutating the visible playlist order:
 * 1. Fisher-Yates / permutation round management (zero repeats within a round + cross-round cooldown + cross-round back history).
 * 2. Spotify-style stratified artist & album anti-clumping with local adjacent-clash polish.
 * 3. Soft exponential recency cooling using listening history timestamps so recently heard tracks naturally sink toward the back.
 */
internal class SmartShuffleEngine(
  private val random: Random = Random.Default,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
  companion object {
    internal const val RECENCY_WINDOW_HOURS = 72.0
    internal const val RECENCY_HALF_LIFE_HOURS = 24.0
    internal const val RECENCY_WEIGHT = 0.55
    internal const val MAX_COOLDOWN_GUARD = 10
    internal const val MAX_CROSS_ROUND_HISTORY = 20
    private const val JITTER_AMPLITUDE = 0.15

    private val UNKNOWN_ARTISTS = setOf(
      "unknown",
      "unknown artist",
      "未知",
      "未知歌手",
      "群星",
      "various artists",
      "v.a.",
      "va",
    )

    private val UNKNOWN_ALBUMS = setOf(
      "unknown",
      "unknown album",
      "未知",
      "未知专辑",
    )

    private val ARTIST_SPLIT_REGEX = Regex("\\s*(?:[、/,;&×]|\\bfeat\\.?|\\bft\\.?)\\s*")
    private val TITLE_SUFFIX_REGEX = Regex("\\s*[(\\[（【][^)\\]）】]*[)\\]）】]\\s*$")

    internal fun normalizePrimaryArtist(singer: String): String {
      val trimmed = singer.trim()
      if (trimmed.isEmpty()) return ""
      val lower = trimmed.lowercase(Locale.ROOT)
      if (lower in UNKNOWN_ARTISTS) return ""
      val primary = ARTIST_SPLIT_REGEX.split(lower).firstOrNull()?.trim().orEmpty()
      return if (primary in UNKNOWN_ARTISTS) "" else primary
    }

    internal fun normalizeAlbum(albumName: String): String {
      val lower = albumName.trim().lowercase(Locale.ROOT)
      return if (lower.isEmpty() || lower in UNKNOWN_ALBUMS) "" else lower
    }

    internal fun normalizeTitleArtistKey(name: String, primaryArtist: String): String {
      val cleanedTitle = name.trim().lowercase(Locale.ROOT)
        .replace(TITLE_SUFFIX_REGEX, "")
        .trim()
      if (cleanedTitle.isEmpty()) return ""
      return "$cleanedTitle::$primaryArtist"
    }

    internal fun computeRecencyPenalty(playedAtMs: Long, nowMs: Long): Double {
      if (playedAtMs <= 0L) return 0.0
      // Ignore implausible far-future clock skew (> 5 minutes ahead)
      if (playedAtMs > nowMs + 300_000L) return 0.0
      val ageHours = (nowMs - playedAtMs).coerceAtLeast(0L) / 3_600_000.0
      if (ageHours >= RECENCY_WINDOW_HOURS) return 0.0
      return RECENCY_WEIGHT * 2.0.pow(-ageHours / RECENCY_HALF_LIFE_HOURS)
    }

    internal fun isValidPermutation(order: List<Int>, queueSize: Int): Boolean {
      if (queueSize <= 0 || order.size != queueSize) return false
      val seen = BooleanArray(queueSize)
      for (idx in order) {
        if (idx !in 0 until queueSize || seen[idx]) return false
        seen[idx] = true
      }
      return true
    }

    /**
     * Generates a smart shuffled permutation of `0 until queue.size`.
     *
     * When [anchorIndex] is specified, it is pinned at index 0 of the returned list.
     * When [avoidFirstIndex] is specified (and [anchorIndex] is null), index 0 will not equal [avoidFirstIndex]
     * whenever `queue.size > 1`.
     */
    internal fun generateSmartOrder(
      queue: List<MusicTrack>,
      anchorIndex: Int? = null,
      lastPlayedAtByTrackId: Map<String, Long> = emptyMap(),
      nowMs: Long = System.currentTimeMillis(),
      cooldownTrackIds: Set<String> = emptySet(),
      avoidFirstIndex: Int? = null,
      random: Random = Random.Default,
    ): List<Int> {
      val n = queue.size
      if (n == 0) return emptyList()
      val validAnchor = anchorIndex?.takeIf { it in 0 until n }
      if (n == 1) return listOf(0)

      val artists = Array(n) { normalizePrimaryArtist(queue[it].singer) }
      val albums = Array(n) { normalizeAlbum(queue[it].albumName) }
      val titleKeys = Array(n) { normalizeTitleArtistKey(queue[it].name, artists[it]) }

      val candidates = ArrayList<Int>(if (validAnchor != null) n - 1 else n)
      for (i in 0 until n) {
        if (i != validAnchor) candidates.add(i)
      }

      // 1. Group by primary artist (tracks without a known artist form singleton groups).
      val artistGroups = LinkedHashMap<String, MutableList<Int>>()
      for (idx in candidates) {
        val artistKey = artists[idx].ifEmpty { "__solo_$idx" }
        artistGroups.getOrPut(artistKey) { mutableListOf() }.add(idx)
      }

      // 2. Within each artist group, spread albums apart and assign stratified [0, 1) base positions.
      data class ScoredCandidate(
        val index: Int,
        val score: Double,
        val tieBreaker: Double,
      )

      val scored = ArrayList<ScoredCandidate>(candidates.size)
      for ((_, groupIndices) in artistGroups) {
        val orderedInGroup = spreadAlbumsWithinArtist(groupIndices, albums, random)
        val k = orderedInGroup.size
        val phase = random.nextDouble()
        for (j in 0 until k) {
          val idx = orderedInGroup[j]
          val basePos = if (k == 1) {
            random.nextDouble()
          } else {
            val jitter = (random.nextDouble() * 2.0 - 1.0) * JITTER_AMPLITUDE
            val raw = (j + phase + jitter) / k.toDouble()
            raw - floor(raw)
          }
          val playedAt = lastPlayedAtByTrackId[queue[idx].id] ?: 0L
          val penalty = computeRecencyPenalty(playedAt, nowMs)
          scored.add(
            ScoredCandidate(
              index = idx,
              score = basePos + penalty,
              tieBreaker = random.nextDouble(),
            ),
          )
        }
      }

      scored.sortWith(compareBy<ScoredCandidate> { it.score }.thenBy { it.tieBreaker })

      val result = ArrayList<Int>(n)
      if (validAnchor != null) result.add(validAnchor)
      for (item in scored) result.add(item.index)

      val startOffset = if (validAnchor != null) 1 else 0
      val tailSize = result.size - startOffset

      // 3. Cross-round cooldown guard: keep previous round tail tracks out of the opening prefix.
      val guardCount = if (cooldownTrackIds.isNotEmpty() && tailSize >= 4) {
        min(tailSize / 3, MAX_COOLDOWN_GUARD)
      } else {
        0
      }

      fun clashes(aIdx: Int, bIdx: Int): Boolean {
        if (artists[aIdx].isNotEmpty() && artists[aIdx] == artists[bIdx]) return true
        if (albums[aIdx].isNotEmpty() && albums[aIdx] == albums[bIdx]) return true
        if (titleKeys[aIdx].isNotEmpty() && titleKeys[aIdx] == titleKeys[bIdx]) return true
        return false
      }

      if (guardCount > 0) {
        val prefixEnd = startOffset + guardCount
        val availableDonors = ArrayList<Int>()
        for (d in prefixEnd until result.size) {
          if (queue[result[d]].id !in cooldownTrackIds) {
            availableDonors.add(d)
          }
        }
        var donorPtr = 0
        for (p in startOffset until prefixEnd) {
          if (queue[result[p]].id !in cooldownTrackIds) continue
          if (donorPtr >= availableDonors.size) break
          // Prefer a donor within a small lookahead window that avoids clashing with neighbors at p.
          var chosenSlot = donorPtr
          val searchLimit = min(availableDonors.size, donorPtr + 16)
          for (s in donorPtr until searchLimit) {
            val d = availableDonors[s]
            val candidateIdx = result[d]
            val prevOk = p == 0 || !clashes(result[p - 1], candidateIdx)
            val nextOk = p + 1 >= result.size || p + 1 == d || !clashes(candidateIdx, result[p + 1])
            if (prevOk && nextOk) {
              chosenSlot = s
              break
            }
          }
          val donorPos = availableDonors[chosenSlot]
          val tmp = result[p]
          result[p] = result[donorPos]
          result[donorPos] = tmp
          // Remove used donor slot in O(1) by moving donorPtr forward.
          if (chosenSlot != donorPtr) {
            availableDonors[chosenSlot] = availableDonors[donorPtr]
          }
          donorPtr++
        }
      }

      // Enforce avoidFirstIndex for round transitions (e.g., 2-3 track playlists where guardCount == 0).
      if (validAnchor == null && avoidFirstIndex != null && result.size > 1 && result[0] == avoidFirstIndex) {
        var swapPos = -1
        for (j in 1 until result.size) {
          if (result[j] != avoidFirstIndex && queue[result[j]].id !in cooldownTrackIds) {
            swapPos = j
            break
          }
        }
        if (swapPos < 0) {
          for (j in 1 until result.size) {
            if (result[j] != avoidFirstIndex) {
              swapPos = j
              break
            }
          }
        }
        if (swapPos > 0) {
          val tmp = result[0]
          result[0] = result[swapPos]
          result[swapPos] = tmp
        }
      }

      // 4. Local adjacent-clash polish pass (searches outward forward and backward).
      val protectedEnd = startOffset + guardCount

      fun canSwapCleanly(i: Int, j: Int): Boolean {
        if (j !in startOffset until result.size || j == i) return false
        if (j == 0 && validAnchor == null && avoidFirstIndex != null && result[i] == avoidFirstIndex) return false
        if (i == 0 && validAnchor == null && avoidFirstIndex != null && result[j] == avoidFirstIndex) return false
        if (cooldownTrackIds.isNotEmpty()) {
          if (i in startOffset until protectedEnd && queue[result[j]].id in cooldownTrackIds) return false
          if (j in startOffset until protectedEnd && queue[result[i]].id in cooldownTrackIds) return false
        }
        fun at(p: Int): Int = when (p) {
          i -> result[j]
          j -> result[i]
          else -> result[p]
        }
        fun cleanAt(pos: Int): Boolean {
          if (pos > 0 && clashes(at(pos - 1), at(pos))) return false
          if (pos + 1 < result.size && clashes(at(pos), at(pos + 1))) return false
          return true
        }
        return cleanAt(i) && cleanAt(j)
      }

      for (i in 1 until result.size) {
        if (!clashes(result[i - 1], result[i])) continue
        var swapTarget = -1
        val maxDelta = min(result.size, 64)
        for (delta in 1 until maxDelta) {
          val fwd = i + delta
          if (fwd < result.size && canSwapCleanly(i, fwd)) {
            swapTarget = fwd
            break
          }
          val bwd = i - delta
          if (bwd >= startOffset && canSwapCleanly(i, bwd)) {
            swapTarget = bwd
            break
          }
        }
        if (swapTarget >= startOffset) {
          val tmp = result[i]
          result[i] = result[swapTarget]
          result[swapTarget] = tmp
        }
      }

      return result
    }

    private fun spreadAlbumsWithinArtist(
      indices: List<Int>,
      albums: Array<String>,
      random: Random,
    ): List<Int> {
      if (indices.size <= 1) return indices
      val byAlbum = LinkedHashMap<String, MutableList<Int>>()
      for (idx in indices) {
        val key = albums[idx].ifEmpty { "__noalbum_$idx" }
        byAlbum.getOrPut(key) { mutableListOf() }.add(idx)
      }
      if (byAlbum.size <= 1) {
        return indices.shuffled(random)
      }
      val scored = ArrayList<Pair<Int, Double>>(indices.size)
      for ((_, albumTracks) in byAlbum) {
        albumTracks.shuffle(random)
        val m = albumTracks.size
        val phase = random.nextDouble()
        for (j in 0 until m) {
          val pos = if (m == 1) {
            random.nextDouble()
          } else {
            val raw = (j + phase + (random.nextDouble() * 2.0 - 1.0) * 0.1) / m.toDouble()
            raw - floor(raw)
          }
          scored.add(albumTracks[j] to pos)
        }
      }
      scored.sortBy { it.second }
      return scored.map { it.first }
    }
  }

  data class PersistableSnapshot(
    val order: List<Int>,
    val cursor: Int,
  )

  private var queueIds: List<String> = emptyList()
  private var order: MutableList<Int> = mutableListOf()
  private var cursor: Int = -1
  private var nextRoundOrder: MutableList<Int>? = null
  private val previousHistory: MutableList<Int> = mutableListOf()
  private var historyOffset: Int = 0

  fun isMatchingQueue(queue: List<MusicTrack>): Boolean {
    if (queue.size != queueIds.size || order.size != queue.size || cursor !in order.indices) return false
    for (i in queue.indices) {
      if (queue[i].id != queueIds[i]) return false
    }
    return true
  }

  fun clear() {
    queueIds = emptyList()
    order.clear()
    cursor = -1
    nextRoundOrder = null
    previousHistory.clear()
    historyOffset = 0
  }

  /**
   * Updates the tracked track ID in-place when a single queue slot changes source without altering queue structure.
   */
  fun onTrackReplacedAt(queue: List<MusicTrack>, index: Int) {
    if (queue.size != queueIds.size || index !in queue.indices) return
    val updated = queueIds.toMutableList()
    updated[index] = queue[index].id
    queueIds = updated
  }

  /**
   * Restores a previously persisted shuffle order & cursor if valid for [queue].
   */
  fun restore(
    queue: List<MusicTrack>,
    savedOrder: List<Int>,
    savedCursor: Int,
  ): Boolean {
    if (queue.isEmpty() || !isValidPermutation(savedOrder, queue.size) || savedCursor !in savedOrder.indices) {
      return false
    }
    queueIds = queue.map { it.id }
    order = savedOrder.toMutableList()
    cursor = savedCursor
    nextRoundOrder = null
    previousHistory.clear()
    historyOffset = 0
    return true
  }

  fun snapshotForPersistence(queue: List<MusicTrack>, currentIndex: Int): PersistableSnapshot? {
    if (historyOffset != 0 || !isMatchingQueue(queue) || order.isEmpty() || cursor !in order.indices) return null
    if (order[cursor] != currentIndex) return null
    return PersistableSnapshot(
      order = order.toList(),
      cursor = cursor,
    )
  }

  /**
   * Ensures the engine is initialized and aligned for [queue] and [currentIndex].
   * Reuses the existing round when [queue] is unchanged; otherwise creates a fresh smart shuffle.
   */
  fun ensureInitialized(
    queue: List<MusicTrack>,
    currentIndex: Int,
    lastPlayedAtByTrackId: Map<String, Long> = emptyMap(),
  ) {
    if (queue.isEmpty()) {
      clear()
      return
    }
    val safeCur = currentIndex.coerceIn(0, queue.lastIndex)
    if (isMatchingQueue(queue)) {
      if (currentActiveIndex() != safeCur) {
        selectIndex(queue, safeCur, lastPlayedAtByTrackId)
      }
      return
    }
    rebuildForNewQueue(queue, safeCur, lastPlayedAtByTrackId)
  }

  /**
   * Synchronizes the engine when the user selects a track (either from a new playlist or within the current queue).
   * - Different queue -> builds a brand-new smart shuffle anchored at [selectedIndex].
   * - Same queue -> preserves current round progress and moves [selectedIndex] to the active cursor position.
   */
  fun selectIndex(
    queue: List<MusicTrack>,
    selectedIndex: Int,
    lastPlayedAtByTrackId: Map<String, Long> = emptyMap(),
  ) {
    if (queue.isEmpty()) {
      clear()
      return
    }
    val safeIdx = selectedIndex.coerceIn(0, queue.lastIndex)
    if (!isMatchingQueue(queue)) {
      rebuildForNewQueue(queue, safeIdx, lastPlayedAtByTrackId)
      return
    }

    // If we were stepped back into cross-round history, commit back to the active round before moving.
    historyOffset = 0
    nextRoundOrder = null

    if (order[cursor] == safeIdx) return
    val pos = order.indexOf(safeIdx)
    if (pos < 0) {
      rebuildForNewQueue(queue, safeIdx, lastPlayedAtByTrackId)
      return
    }

    if (pos > cursor) {
      // Pull an upcoming track to cursor + 1 and advance cursor.
      order.removeAt(pos)
      order.add(cursor + 1, safeIdx)
      cursor += 1
    } else {
      // User re-selected an already-played track: place it at current cursor right after the previously active track.
      order.removeAt(pos)
      order.add(cursor, safeIdx)
      // cursor index itself now points to safeIdx; played prefix stays 0..cursor and upcoming stays cursor+1..lastIndex.
    }
  }

  /**
   * Marks an upcoming track matching [trackId] (e.g., played via play-later queue) as already played
   * in the current round so it will not be randomly picked again before the round completes.
   * Keeps the anchored current index (`order[cursor]`) intact.
   */
  fun markPlayedIfUpcoming(queue: List<MusicTrack>, trackId: String): Boolean {
    if (historyOffset != 0 || trackId.isBlank() || !isMatchingQueue(queue) || cursor !in order.indices) return false
    var foundPos = -1
    for (p in (cursor + 1) until order.size) {
      if (queue[order[p]].id == trackId) {
        foundPos = p
        break
      }
    }
    if (foundPos < 0) return false
    val trackIdx = order.removeAt(foundPos)
    order.add(cursor, trackIdx)
    cursor += 1
    nextRoundOrder = null
    return true
  }

  /**
   * Peeks the next queue index without mutating the active cursor.
   * Lazily prepares [nextRoundOrder] at the end of a round so gapless prefetch matches the actual next track.
   */
  fun peekNextIndex(
    queue: List<MusicTrack>,
    currentIndex: Int,
    lastPlayedAtByTrackId: Map<String, Long> = emptyMap(),
  ): Int? {
    if (queue.isEmpty()) return null
    if (queue.size == 1) return 0
    ensureInitialized(queue, currentIndex, lastPlayedAtByTrackId)

    if (historyOffset > 0) {
      return if (historyOffset > 1) {
        previousHistory[previousHistory.size - (historyOffset - 1)]
      } else {
        order[0]
      }
    }
    if (cursor + 1 < order.size) {
      return order[cursor + 1]
    }
    val nextRound = ensureNextRoundPrepared(queue, lastPlayedAtByTrackId)
    return nextRound.firstOrNull()
  }

  /**
   * Peeks the next non-failed queue index for auto-skip probing without mutating cursor state.
   */
  fun peekNextValidIndex(
    queue: List<MusicTrack>,
    currentIndex: Int,
    failedTrackIds: Set<String>,
    lastPlayedAtByTrackId: Map<String, Long> = emptyMap(),
  ): Int? {
    if (queue.isEmpty()) return null
    val safeCur = currentIndex.coerceIn(0, queue.lastIndex)
    if (queue.size == 1) {
      return if (queue[0].id !in failedTrackIds) 0 else null
    }
    ensureInitialized(queue, safeCur, lastPlayedAtByTrackId)

    if (historyOffset > 0) {
      for (step in (historyOffset - 1) downTo 1) {
        val idx = previousHistory[previousHistory.size - step]
        if (idx in queue.indices && idx != safeCur && queue[idx].id !in failedTrackIds) {
          return idx
        }
      }
      for (p in order.indices) {
        val idx = order[p]
        if (idx != safeCur && queue[idx].id !in failedTrackIds) return idx
      }
      return null
    }

    for (p in (cursor + 1) until order.size) {
      val idx = order[p]
      if (idx != safeCur && queue[idx].id !in failedTrackIds) return idx
    }
    val nextRound = ensureNextRoundPrepared(queue, lastPlayedAtByTrackId)
    for (idx in nextRound) {
      if (idx != safeCur && queue[idx].id !in failedTrackIds) return idx
    }
    return null
  }

  /**
   * Advances to the next track in the shuffle sequence and returns its queue index.
   */
  fun advanceNext(
    queue: List<MusicTrack>,
    currentIndex: Int,
    lastPlayedAtByTrackId: Map<String, Long> = emptyMap(),
  ): Int? {
    if (queue.isEmpty()) return null
    if (queue.size == 1) return 0
    ensureInitialized(queue, currentIndex, lastPlayedAtByTrackId)

    if (historyOffset > 0) {
      historyOffset -= 1
      return if (historyOffset > 0) {
        previousHistory[previousHistory.size - historyOffset]
      } else {
        cursor = 0
        order[0]
      }
    }

    if (cursor + 1 < order.size) {
      cursor += 1
      return order[cursor]
    }

    val nextRound = ensureNextRoundPrepared(queue, lastPlayedAtByTrackId)
    promoteNextRound(queue, nextRound)
    return order.getOrNull(cursor)
  }

  /**
   * Commits cursor progression after an external transition (gapless auto-advance or auto-skip)
   * landed on [targetIndex].
   */
  fun commitAdvanceTo(
    queue: List<MusicTrack>,
    currentIndex: Int,
    targetIndex: Int,
    lastPlayedAtByTrackId: Map<String, Long> = emptyMap(),
  ) {
    if (queue.isEmpty() || targetIndex !in queue.indices) return
    ensureInitialized(queue, currentIndex, lastPlayedAtByTrackId)

    // 1. Check if landing matches the normal next track.
    val peeked = peekNextIndex(queue, currentIndex, lastPlayedAtByTrackId)
    if (peeked == targetIndex) {
      advanceNext(queue, currentIndex, lastPlayedAtByTrackId)
      return
    }

    // 2. If stepping forward while in cross-round history.
    if (historyOffset > 0) {
      for (step in (historyOffset - 1) downTo 1) {
        if (previousHistory[previousHistory.size - step] == targetIndex) {
          historyOffset = step
          return
        }
      }
      historyOffset = 0
      val posInCurrent = order.indexOf(targetIndex)
      if (posInCurrent >= 0) {
        cursor = posInCurrent
        nextRoundOrder = null
        return
      }
    }

    // 3. Check if target is later in the current round (e.g., auto-skip jumped over failed tracks).
    for (p in (cursor + 1) until order.size) {
      if (order[p] == targetIndex) {
        cursor = p
        nextRoundOrder = null
        return
      }
    }

    // 4. Check if target is inside the prepared next round (e.g., auto-skip crossed the round boundary).
    val prepared = nextRoundOrder
    if (prepared != null) {
      val posInNext = prepared.indexOf(targetIndex)
      if (posInNext >= 0) {
        promoteNextRound(queue, prepared)
        cursor = posInNext
        return
      }
    }

    // 5. Fallback: pull target into the active position without losing round state.
    selectIndex(queue, targetIndex, lastPlayedAtByTrackId)
  }

  /**
   * Steps backward along the shuffle playback history (including cross-round tail history).
   * Returns `null` when already at the very beginning with no prior history (caller should restart current track).
   */
  fun stepPrevious(
    queue: List<MusicTrack>,
    currentIndex: Int,
    lastPlayedAtByTrackId: Map<String, Long> = emptyMap(),
  ): Int? {
    if (queue.isEmpty()) return null
    if (queue.size == 1) return null
    ensureInitialized(queue, currentIndex, lastPlayedAtByTrackId)

    if (historyOffset == 0 && cursor > 0) {
      cursor -= 1
      nextRoundOrder = null
      return order[cursor]
    }
    if (historyOffset < previousHistory.size) {
      historyOffset += 1
      val idx = previousHistory[previousHistory.size - historyOffset]
      return if (idx in queue.indices) idx else null
    }
    return null
  }

  private fun currentActiveIndex(): Int? {
    if (historyOffset > 0 && historyOffset <= previousHistory.size) {
      return previousHistory[previousHistory.size - historyOffset]
    }
    return order.getOrNull(cursor)
  }

  private fun rebuildForNewQueue(
    queue: List<MusicTrack>,
    anchorIndex: Int,
    lastPlayedAtByTrackId: Map<String, Long>,
  ) {
    queueIds = queue.map { it.id }
    order = generateSmartOrder(
      queue = queue,
      anchorIndex = anchorIndex,
      lastPlayedAtByTrackId = lastPlayedAtByTrackId,
      nowMs = clockMs(),
      cooldownTrackIds = emptySet(),
      avoidFirstIndex = null,
      random = random,
    ).toMutableList()
    cursor = 0
    nextRoundOrder = null
    previousHistory.clear()
    historyOffset = 0
  }

  private fun ensureNextRoundPrepared(
    queue: List<MusicTrack>,
    lastPlayedAtByTrackId: Map<String, Long>,
  ): MutableList<Int> {
    val existing = nextRoundOrder
    if (existing != null && existing.size == queue.size) return existing

    val cooldownCount = min(queue.size / 3, MAX_COOLDOWN_GUARD).coerceAtLeast(1)
    val tailStart = (order.size - cooldownCount).coerceAtLeast(0)
    val cooldownIds = LinkedHashSet<String>(cooldownCount)
    for (p in tailStart until order.size) {
      cooldownIds.add(queue[order[p]].id)
    }
    val lastIdx = order.lastOrNull()
    val generated = generateSmartOrder(
      queue = queue,
      anchorIndex = null,
      lastPlayedAtByTrackId = lastPlayedAtByTrackId,
      nowMs = clockMs(),
      cooldownTrackIds = cooldownIds,
      avoidFirstIndex = lastIdx,
      random = random,
    ).toMutableList()
    nextRoundOrder = generated
    return generated
  }

  private fun promoteNextRound(queue: List<MusicTrack>, prepared: MutableList<Int>) {
    // Archive tail of completed round into cross-round back history.
    val historyTake = min(order.size, MAX_CROSS_ROUND_HISTORY)
    val start = (order.size - historyTake).coerceAtLeast(0)
    for (p in start until order.size) {
      previousHistory.add(order[p])
    }
    if (previousHistory.size > MAX_CROSS_ROUND_HISTORY) {
      previousHistory.subList(0, previousHistory.size - MAX_CROSS_ROUND_HISTORY).clear()
    }
    order = prepared
    cursor = 0
    historyOffset = 0
    nextRoundOrder = null
    queueIds = queue.map { it.id }
  }
}
