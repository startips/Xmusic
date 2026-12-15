package com.startips.xmusic.watch

import org.json.JSONObject

/**
 * Step 0 lightweight JSON protocol shared between Xmusic Android and the
 * Xiaomi Vela watch quick app over `interconnect` / `XMS_WEARABLE_SERVICE`.
 */
object XmusicWatchProtocol {
  const val PROTOCOL_VERSION = 1
  const val TYPE_PING = "ping"
  const val TYPE_PONG = "pong"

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
      else -> WatchPacket.Raw(trimmed)
    }
  }

  fun computeRttMs(originTs: Long, nowMs: Long = System.currentTimeMillis()): Long? {
    if (originTs <= 0L) return null
    val delta = nowMs - originTs
    return if (delta in 0L..60_000L) delta else null
  }
}
