package com.startips.xmusic.data.radio

import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.storage.XmusicStorageEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class CachedRadioChannel(
  val vibe: RadioVibeMode,
  val tracks: List<MusicTrack>,
  val reasons: Map<String, RadioTrackReason>,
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
 * Per-vibe Private Radio channel cache (`@xmusic_private_radio_cache_v1`) with a 2-hour TTL.
 *
 * Keeps each vibe's recalled playlist, reasons, and playback cursor stable across tab switches
 * and app restarts until the TTL expires or the user explicitly taps "Refresh Mix".
 */
class PrivateRadioChannelCache(
  private val storageEngine: XmusicStorageEngine,
  private val scope: CoroutineScope,
  private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
  companion object {
    const val KEY_RADIO_CACHE = "@xmusic_private_radio_cache_v1"
    const val TTL_MS = 2L * 3_600_000L
    const val MIN_REMAINING_TRACKS = 3
    private const val MAX_PERSISTED_TRACKS_PER_VIBE = 24

    internal fun serializeJson(channels: Map<RadioVibeMode, CachedRadioChannel>): String {
      val root = JSONObject()
      for ((vibe, ch) in channels) {
        if (ch.tracks.isEmpty()) continue
        val safeIdx = ch.currentIndex.coerceIn(0, ch.tracks.lastIndex)
        // Window around currentIndex so storage stays compact while preserving recent back-history
        val start = (safeIdx - 4).coerceAtLeast(0)
        val windowed = ch.tracks.subList(start, minOf(ch.tracks.size, start + MAX_PERSISTED_TRACKS_PER_VIBE))
        val adjustedIdx = (safeIdx - start).coerceIn(0, (windowed.size - 1).coerceAtLeast(0))
        val tracksArr = JSONArray()
        val reasonsObj = JSONObject()
        for (track in windowed) {
          tracksArr.put(track.toStorageJson())
          ch.reasons[track.id]?.let { r ->
            reasonsObj.put(
              track.id,
              JSONObject().apply {
                put("type", r.type.name)
                if (r.detail.isNotEmpty()) put("detail", r.detail)
              },
            )
          }
        }
        root.put(
          vibe.id,
          JSONObject().apply {
            put("generatedAtMs", ch.generatedAtMs)
            put("currentIndex", adjustedIdx)
            put("tracks", tracksArr)
            put("reasons", reasonsObj)
          },
        )
      }
      return root.toString()
    }

    internal fun parseJson(raw: String?): Map<RadioVibeMode, CachedRadioChannel> {
      if (raw.isNullOrBlank()) return emptyMap()
      return try {
        val root = JSONObject(raw)
        val out = LinkedHashMap<RadioVibeMode, CachedRadioChannel>()
        for (vibe in RadioVibeMode.entries) {
          val obj = root.optJSONObject(vibe.id) ?: continue
          val generatedAtMs = obj.optLong("generatedAtMs", 0L)
          if (generatedAtMs <= 0L) continue
          val tracksArr = obj.optJSONArray("tracks") ?: continue
          val tracks = ArrayList<MusicTrack>(tracksArr.length())
          for (i in 0 until tracksArr.length()) {
            val tObj = tracksArr.optJSONObject(i) ?: continue
            MusicTrack.fromStorageJson(tObj)?.let(tracks::add)
          }
          if (tracks.isEmpty()) continue
          val reasons = LinkedHashMap<String, RadioTrackReason>()
          obj.optJSONObject("reasons")?.let { rObj ->
            val keys = rObj.keys()
            while (keys.hasNext()) {
              val id = keys.next()
              val item = rObj.optJSONObject(id) ?: continue
              val typeName = item.optString("type", "")
              val type = runCatching { RadioReasonType.valueOf(typeName) }.getOrNull() ?: continue
              reasons[id] = RadioTrackReason(type, item.optString("detail", ""))
            }
          }
          val idx = obj.optInt("currentIndex", 0).coerceIn(0, tracks.lastIndex)
          out[vibe] = CachedRadioChannel(
            vibe = vibe,
            tracks = tracks,
            reasons = reasons,
            currentIndex = idx,
            generatedAtMs = generatedAtMs,
          )
        }
        out
      } catch (_: Exception) {
        emptyMap()
      }
    }
  }

  private val lock = Any()
  private val store = LinkedHashMap<RadioVibeMode, CachedRadioChannel>()

  private val _channels = MutableStateFlow<Map<RadioVibeMode, CachedRadioChannel>>(emptyMap())
  val channels: StateFlow<Map<RadioVibeMode, CachedRadioChannel>> = _channels.asStateFlow()

  init {
    scope.launch(Dispatchers.IO) {
      reloadFromStorage()
    }
  }

  fun reloadFromStorage() {
    val parsed = parseJson(storageEngine.getItem(KEY_RADIO_CACHE))
    val now = clockMs()
    val validOnly = parsed.filterValues { it.isFresh(now) }
    synchronized(lock) {
      store.clear()
      store.putAll(validOnly)
      _channels.value = LinkedHashMap(store)
    }
  }

  fun getFresh(vibe: RadioVibeMode): CachedRadioChannel? {
    val now = clockMs()
    val candidate = synchronized(lock) { store[vibe] } ?: return null
    return if (candidate.isFresh(now)) candidate else null
  }

  fun put(channel: CachedRadioChannel) {
    val snapshot = synchronized(lock) {
      if (channel.tracks.isEmpty()) {
        store.remove(channel.vibe)
      } else {
        store[channel.vibe] = channel.copy(
          currentIndex = channel.currentIndex.coerceIn(0, channel.tracks.lastIndex),
        )
      }
      LinkedHashMap(store)
    }
    _channels.value = snapshot
    persistAsync(snapshot)
  }

  /**
   * Synchronizes the active radio queue/cursor back into the cached channel while preserving
   * the original [CachedRadioChannel.generatedAtMs] so the 2-hour TTL remains accurate.
   */
  fun updateProgress(
    vibe: RadioVibeMode,
    tracks: List<MusicTrack>,
    reasons: Map<String, RadioTrackReason>,
    currentIndex: Int,
  ) {
    if (tracks.isEmpty()) return
    val now = clockMs()
    val snapshot = synchronized(lock) {
      val prevTs = store[vibe]?.generatedAtMs?.takeIf { it > 0L && now - it in 0L..TTL_MS } ?: now
      store[vibe] = CachedRadioChannel(
        vibe = vibe,
        tracks = tracks,
        reasons = reasons,
        currentIndex = currentIndex.coerceIn(0, tracks.lastIndex),
        generatedAtMs = prevTs,
      )
      LinkedHashMap(store)
    }
    _channels.value = snapshot
    persistAsync(snapshot)
  }

  /**
   * Removes a disliked track from every cached vibe so it never reappears when switching tabs.
   */
  fun removeTrackFromAll(trackId: String, titleKey: String) {
    if (trackId.isBlank() && titleKey.isBlank()) return
    var changed = false
    val snapshot = synchronized(lock) {
      val iter = store.entries.iterator()
      while (iter.hasNext()) {
        val entry = iter.next()
        val ch = entry.value
        val filtered = ArrayList<MusicTrack>(ch.tracks.size)
        var removedBeforeCurrent = 0
        for (i in ch.tracks.indices) {
          val t = ch.tracks[i]
          val matches = (trackId.isNotBlank() && t.id == trackId) ||
            (titleKey.isNotBlank() && TasteProfileRepository.trackTitleKey(t) == titleKey)
          if (matches) {
            changed = true
            if (i < ch.currentIndex) removedBeforeCurrent++
          } else {
            filtered.add(t)
          }
        }
        if (filtered.isEmpty()) {
          iter.remove()
        } else if (filtered.size != ch.tracks.size) {
          val newIdx = (ch.currentIndex - removedBeforeCurrent).coerceIn(0, filtered.lastIndex)
          val keepIds = filtered.mapTo(HashSet(filtered.size)) { it.id }
          entry.setValue(
            ch.copy(
              tracks = filtered,
              reasons = ch.reasons.filterKeys { it in keepIds },
              currentIndex = newIdx,
            ),
          )
        }
      }
      LinkedHashMap(store)
    }
    if (changed) {
      _channels.value = snapshot
      persistAsync(snapshot)
    }
  }

  fun invalidate(vibe: RadioVibeMode) {
    val snapshot = synchronized(lock) {
      if (store.remove(vibe) == null) return
      LinkedHashMap(store)
    }
    _channels.value = snapshot
    persistAsync(snapshot)
  }

  fun clearAll() {
    val snapshot = synchronized(lock) {
      if (store.isEmpty()) return
      store.clear()
      LinkedHashMap(store)
    }
    _channels.value = snapshot
    persistAsync(snapshot)
  }

  private fun persistAsync(snapshot: Map<RadioVibeMode, CachedRadioChannel>) {
    val json = serializeJson(snapshot)
    scope.launch(Dispatchers.IO) {
      storageEngine.setItem(KEY_RADIO_CACHE, json)
    }
  }
}
