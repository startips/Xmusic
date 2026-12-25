package com.startips.xmusic.data.radio

import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.storage.XmusicStorageEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class CachedRadioChannel(
  val tracks: List<MusicTrack>,
  val currentIndex: Int = 0,
  val generatedAtMs: Long,
) {
  fun isFresh(
    nowMs: Long,
    ttlMs: Long = PrivateRadioChannelCache.TTL_MS,
    minRemainingTracks: Int = PrivateRadioChannelCache.MIN_REMAINING_TRACKS,
  ): Boolean {
    if (tracks.isEmpty()) return false
    val age = nowMs - generatedAtMs
    if (age < 0L || age > ttlMs) return false
    val safeIdx = currentIndex.coerceIn(0, tracks.lastIndex)
    val remainingIncludingCurrent = tracks.size - safeIdx
    return remainingIncludingCurrent >= minRemainingTracks || tracks.size < minRemainingTracks
  }
}

/**
 * Single-channel Private Radio cache (`@xmusic_private_radio_cache_v2`) with a 2-hour TTL.
 *
 * Keeps the user's current Private Radio stream and playback cursor stable across pausing,
 * switching back from regular playlists, and cold restarts until the 2-hour TTL expires.
 */
class PrivateRadioChannelCache(
  private val storageEngine: XmusicStorageEngine,
  private val scope: CoroutineScope,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
  companion object {
    const val KEY_RADIO_CACHE = "@xmusic_private_radio_cache_v2"
    const val TTL_MS = 2L * 3_600_000L
    const val MIN_REMAINING_TRACKS = 3
    private const val MAX_PERSISTED_TRACKS = 24

    internal fun serializeJson(channel: CachedRadioChannel?): String {
      if (channel == null || channel.tracks.isEmpty()) return ""
      val safeIdx = channel.currentIndex.coerceIn(0, channel.tracks.lastIndex)
      val start = (safeIdx - 4).coerceAtLeast(0)
      val windowed = channel.tracks.subList(start, minOf(channel.tracks.size, start + MAX_PERSISTED_TRACKS))
      val adjustedIdx = (safeIdx - start).coerceIn(0, (windowed.size - 1).coerceAtLeast(0))
      val tracksArr = JSONArray()
      for (track in windowed) {
        tracksArr.put(track.toStorageJson())
      }
      return JSONObject().apply {
        put("generatedAtMs", channel.generatedAtMs)
        put("currentIndex", adjustedIdx)
        put("tracks", tracksArr)
      }.toString()
    }

    internal fun parseJson(raw: String?): CachedRadioChannel? {
      if (raw.isNullOrBlank()) return null
      return try {
        val root = JSONObject(raw)
        val generatedAtMs = root.optLong("generatedAtMs", 0L)
        if (generatedAtMs <= 0L) return null
        val tracksArr = root.optJSONArray("tracks") ?: return null
        val tracks = ArrayList<MusicTrack>(tracksArr.length())
        for (i in 0 until tracksArr.length()) {
          val tObj = tracksArr.optJSONObject(i) ?: continue
          MusicTrack.fromStorageJson(tObj)?.let(tracks::add)
        }
        if (tracks.isEmpty()) return null
        val idx = root.optInt("currentIndex", 0).coerceIn(0, tracks.lastIndex)
        CachedRadioChannel(
          tracks = tracks,
          currentIndex = idx,
          generatedAtMs = generatedAtMs,
        )
      } catch (_: Exception) {
        null
      }
    }
  }

  private val lock = Any()
  private var cached: CachedRadioChannel? = null
  private var locallyMutated = false

  init {
    scope.launch(storageEngine.ioWriteDispatcher) {
      reloadFromStorage(onlyIfUnmutated = true)
    }
  }

  fun reloadFromStorage(onlyIfUnmutated: Boolean = false) {
    val parsed = parseJson(storageEngine.getItem(KEY_RADIO_CACHE))
    val now = clockMs()
    synchronized(lock) {
      if (onlyIfUnmutated && locallyMutated) return@synchronized
      cached = parsed?.takeIf { it.isFresh(now) }
    }
  }

  fun getFresh(): CachedRadioChannel? {
    val now = clockMs()
    val current = synchronized(lock) { cached } ?: return null
    return if (current.isFresh(now)) current else null
  }

  fun put(channel: CachedRadioChannel) {
    val normalized = if (channel.tracks.isEmpty()) {
      null
    } else {
      channel.copy(currentIndex = channel.currentIndex.coerceIn(0, channel.tracks.lastIndex))
    }
    synchronized(lock) {
      cached = normalized
    }
    persistAsync(normalized)
  }

  fun updateProgress(tracks: List<MusicTrack>, currentIndex: Int) {
    if (tracks.isEmpty()) return
    val now = clockMs()
    val updated = synchronized(lock) {
      val prevTs = cached?.generatedAtMs?.takeIf { it > 0L && now - it in 0L..TTL_MS } ?: now
      CachedRadioChannel(
        tracks = tracks,
        currentIndex = currentIndex.coerceIn(0, tracks.lastIndex),
        generatedAtMs = prevTs,
      ).also { cached = it }
    }
    persistAsync(updated)
  }

  fun removeTrack(trackId: String, titleKey: String) {
    if (trackId.isBlank() && titleKey.isBlank()) return
    val updated = synchronized(lock) {
      val ch = cached ?: return
      val filtered = ArrayList<MusicTrack>(ch.tracks.size)
      var removedBeforeCurrent = 0
      for (i in ch.tracks.indices) {
        val t = ch.tracks[i]
        val matches = (trackId.isNotBlank() && t.id == trackId) ||
          (titleKey.isNotBlank() && TasteProfileRepository.trackTitleKey(t) == titleKey)
        if (matches) {
          if (i < ch.currentIndex) removedBeforeCurrent++
        } else {
          filtered.add(t)
        }
      }
      if (filtered.size == ch.tracks.size) return
      val next = if (filtered.isEmpty()) {
        null
      } else {
        ch.copy(
          tracks = filtered,
          currentIndex = (ch.currentIndex - removedBeforeCurrent).coerceIn(0, filtered.lastIndex),
        )
      }
      cached = next
      next
    }
    persistAsync(updated)
  }

  fun clearAll() {
    synchronized(lock) {
      if (cached == null) return
      cached = null
    }
    persistAsync(null)
  }

  private fun persistAsync(@Suppress("UNUSED_PARAMETER") channel: CachedRadioChannel?) {
    synchronized(lock) { locallyMutated = true }
    scope.launch(storageEngine.ioWriteDispatcher) {
      val json = synchronized(lock) { serializeJson(cached) }
      runCatching { storageEngine.setItem(KEY_RADIO_CACHE, json) }
    }
  }
}
