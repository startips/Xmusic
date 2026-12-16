package com.startips.xmusic.watch

import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight JSON protocol shared between Xmusic Android and the
 * Xiaomi Vela watch quick app over `interconnect` / `XMS_WEARABLE_SERVICE`.
 *
 * Step 0 packets: `ping`, `pong`.
 * Step 1 packets:
 *  - Phone -> Watch: `state` (now playing snapshot), `lyric` (synced 3-line window), `queue` (sliding track window).
 *  - Watch -> Phone: `cmd` (`sync`, `toggle`, `prev`, `next`, `fav`, `mode`, `vol_up`, `vol_down`, `get_queue`, `play_index`, `seek`).
 */
object XmusicWatchProtocol {
  const val PROTOCOL_VERSION = 1
  const val TYPE_PING = "ping"
  const val TYPE_PONG = "pong"
  const val TYPE_STATE = "state"
  const val TYPE_LYRIC = "lyric"
  const val TYPE_QUEUE = "queue"
  const val TYPE_CMD = "cmd"

  const val CMD_SYNC = "sync"
  const val CMD_TOGGLE = "toggle"
  const val CMD_PREV = "prev"
  const val CMD_NEXT = "next"
  const val CMD_FAV = "fav"
  const val CMD_MODE = "mode"
  const val CMD_VOL_UP = "vol_up"
  const val CMD_VOL_DOWN = "vol_down"
  const val CMD_GET_QUEUE = "get_queue"
  const val CMD_PLAY_INDEX = "play_index"
  const val CMD_SEEK = "seek"

  data class PlaybackSnapshot(
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val posMs: Long = 0L,
    val durMs: Long = 0L,
    val favorite: Boolean = false,
    val playMode: String = "list_loop",
    val volumePercent: Int = 50,
    val queueIndex: Int = -1,
    val queueSize: Int = 0,
    val accentHex: String? = null,
    val ts: Long = System.currentTimeMillis(),
  )

  data class LyricSnapshot(
    val trackId: String,
    val index: Int,
    val prev: String = "",
    val cur: String = "",
    val trans: String = "",
    val next: String = "",
  )

  data class QueueItem(
    val index: Int,
    val title: String,
    val artist: String,
  )

  data class QueueSnapshot(
    val currentIndex: Int,
    val total: Int,
    val items: List<QueueItem>,
  )

  sealed interface WatchPacket {
    data class Ping(
      val seq: Int,
      val ts: Long,
      val source: String,
      val raw: String,
    ) : WatchPacket

    data class Pong(
      val seq: Int,
      val originTs: Long,
      val remoteTs: Long,
      val source: String,
      val app: String?,
      val track: String?,
      val raw: String,
    ) : WatchPacket

    data class Command(
      val action: String,
      val index: Int? = null,
      val value: Long? = null,
      val raw: String,
    ) : WatchPacket

    data class Raw(
      val text: String,
    ) : WatchPacket
  }

  fun encodePhonePing(seq: Int, ts: Long = System.currentTimeMillis()): String {
    return JSONObject().apply {
      put("v", PROTOCOL_VERSION)
      put("type", TYPE_PING)
      put("seq", seq)
      put("ts", ts)
      put("src", "phone")
    }.toString()
  }

  fun encodePhonePong(
    seq: Int,
    originTs: Long,
    phoneTs: Long = System.currentTimeMillis(),
    trackTitle: String? = null,
  ): String {
    return JSONObject().apply {
      put("v", PROTOCOL_VERSION)
      put("type", TYPE_PONG)
      put("seq", seq)
      put("ts", originTs)
      put("phoneTs", phoneTs)
      put("src", "phone")
      put("app", "Xmusic")
      if (!trackTitle.isNullOrBlank()) {
        put("track", trackTitle.take(48))
      }
    }.toString()
  }

  fun encodePlaybackState(snapshot: PlaybackSnapshot): String {
    return JSONObject().apply {
      put("v", PROTOCOL_VERSION)
      put("type", TYPE_STATE)
      put("id", snapshot.trackId.take(64))
      put("title", snapshot.title.take(48))
      put("artist", snapshot.artist.take(40))
      if (snapshot.album.isNotBlank()) {
        put("album", snapshot.album.take(36))
      }
      put("playing", snapshot.playing)
      if (snapshot.buffering) {
        put("buf", true)
      }
      put("pos", snapshot.posMs.coerceAtLeast(0L))
      put("dur", snapshot.durMs.coerceAtLeast(0L))
      put("fav", snapshot.favorite)
      put("mode", snapshot.playMode)
      put("vol", snapshot.volumePercent.coerceIn(0, 100))
      put("qIdx", snapshot.queueIndex)
      put("qLen", snapshot.queueSize.coerceAtLeast(0))
      if (!snapshot.accentHex.isNullOrBlank()) {
        put("accent", snapshot.accentHex)
      }
      put("ts", snapshot.ts)
    }.toString()
  }

  fun encodeLyric(snapshot: LyricSnapshot): String {
    return JSONObject().apply {
      put("v", PROTOCOL_VERSION)
      put("type", TYPE_LYRIC)
      put("id", snapshot.trackId.take(64))
      put("idx", snapshot.index)
      if (snapshot.prev.isNotBlank()) put("prev", snapshot.prev.take(64))
      put("cur", snapshot.cur.take(80))
      if (snapshot.trans.isNotBlank()) put("trans", snapshot.trans.take(80))
      if (snapshot.next.isNotBlank()) put("next", snapshot.next.take(64))
    }.toString()
  }

  fun encodeQueue(snapshot: QueueSnapshot): String {
    val arr = JSONArray()
    snapshot.items.forEach { item ->
      arr.put(
        JSONObject().apply {
          put("i", item.index)
          put("t", item.title.take(32))
          if (item.artist.isNotBlank()) {
            put("a", item.artist.take(24))
          }
        },
      )
    }
    return JSONObject().apply {
      put("v", PROTOCOL_VERSION)
      put("type", TYPE_QUEUE)
      put("cur", snapshot.currentIndex)
      put("total", snapshot.total.coerceAtLeast(0))
      put("items", arr)
    }.toString()
  }

  fun decode(rawBytes: ByteArray): WatchPacket {
    val text = rawBytes.toString(Charsets.UTF_8).trim()
    return decodeText(text)
  }

  fun decodeText(rawText: String): WatchPacket {
    val trimmed = rawText.trim()
    if (trimmed.equals(TYPE_PING, ignoreCase = true)) {
      return WatchPacket.Ping(
        seq = 0,
        ts = 0L,
        source = "watch",
        raw = trimmed,
      )
    }
    if (trimmed.equals(TYPE_PONG, ignoreCase = true)) {
      return WatchPacket.Pong(
        seq = 0,
        originTs = 0L,
        remoteTs = 0L,
        source = "watch",
        app = null,
        track = null,
        raw = trimmed,
      )
    }
    val json = runCatching { JSONObject(trimmed) }.getOrNull() ?: return WatchPacket.Raw(trimmed)
    val type = json.optString("type", "").lowercase()
    return when (type) {
      TYPE_PING -> WatchPacket.Ping(
        seq = json.optInt("seq", 0),
        ts = json.optLong("ts", 0L),
        source = json.optString("src", "watch").ifBlank { "watch" },
        raw = trimmed,
      )
      TYPE_PONG -> WatchPacket.Pong(
        seq = json.optInt("seq", 0),
        originTs = json.optLong("ts", 0L),
        remoteTs = json.optLong("watchTs", json.optLong("phoneTs", 0L)),
        source = json.optString("src", "watch").ifBlank { "watch" },
        app = json.optString("app", "").takeIf { it.isNotBlank() },
        track = json.optString("track", "").takeIf { it.isNotBlank() },
        raw = trimmed,
      )
      TYPE_CMD -> {
        val action = json.optString("cmd", json.optString("action", "")).trim().lowercase()
        if (action.isEmpty()) {
          WatchPacket.Raw(trimmed)
        } else {
          WatchPacket.Command(
            action = action,
            index = if (json.has("idx") && !json.isNull("idx")) json.optInt("idx") else null,
            value = if (json.has("val") && !json.isNull("val")) json.optLong("val") else null,
            raw = trimmed,
          )
        }
      }
      else -> WatchPacket.Raw(trimmed)
    }
  }

  fun computeRttMs(originTs: Long, nowMs: Long = System.currentTimeMillis()): Long? {
    if (originTs <= 0L) return null
    val delta = nowMs - originTs
    return if (delta in 0L..60_000L) delta else null
  }
}
