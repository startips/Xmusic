package com.startips.xmusic.watch

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XmusicWatchProtocolTest {

  @Test
  fun encodeAndDecodePhonePingRoundTrip() {
    val encoded = XmusicWatchProtocol.encodePhonePing(seq = 7, ts = 1_700_000_000_000L)
    val decoded = XmusicWatchProtocol.decode(encoded.toByteArray(Charsets.UTF_8))
    assertTrue(decoded is XmusicWatchProtocol.WatchPacket.Ping)
    val ping = decoded as XmusicWatchProtocol.WatchPacket.Ping
    assertEquals(7, ping.seq)
    assertEquals(1_700_000_000_000L, ping.ts)
    assertEquals("phone", ping.source)
  }

  @Test
  fun encodeAndDecodePhonePongWithTrackTitle() {
    val encoded = XmusicWatchProtocol.encodePhonePong(
      seq = 3,
      originTs = 1_700_000_000_100L,
      phoneTs = 1_700_000_000_250L,
      trackTitle = "稻香 - 周杰伦",
    )
    val decoded = XmusicWatchProtocol.decodeText(encoded)
    assertTrue(decoded is XmusicWatchProtocol.WatchPacket.Pong)
    val pong = decoded as XmusicWatchProtocol.WatchPacket.Pong
    assertEquals(3, pong.seq)
    assertEquals(1_700_000_000_100L, pong.originTs)
    assertEquals(1_700_000_000_250L, pong.remoteTs)
    assertEquals("Xmusic", pong.app)
    assertEquals("稻香 - 周杰伦", pong.track)
  }

  @Test
  fun decodePlainTextPingAndPongFallback() {
    val ping = XmusicWatchProtocol.decodeText("ping")
    assertTrue(ping is XmusicWatchProtocol.WatchPacket.Ping)
    val pong = XmusicWatchProtocol.decodeText("PONG")
    assertTrue(pong is XmusicWatchProtocol.WatchPacket.Pong)
    val raw = XmusicWatchProtocol.decodeText("hello watch")
    assertTrue(raw is XmusicWatchProtocol.WatchPacket.Raw)
    assertEquals("hello watch", (raw as XmusicWatchProtocol.WatchPacket.Raw).text)
  }

  @Test
  fun decodeWatchCommandsWithOptionalIndexAndValue() {
    val toggle = XmusicWatchProtocol.decodeText("""{"v":1,"type":"cmd","cmd":"toggle"}""")
    assertTrue(toggle is XmusicWatchProtocol.WatchPacket.Command)
    val toggleCmd = toggle as XmusicWatchProtocol.WatchPacket.Command
    assertEquals(XmusicWatchProtocol.CMD_TOGGLE, toggleCmd.action)
    assertNull(toggleCmd.index)
    assertNull(toggleCmd.value)

    val playIdx = XmusicWatchProtocol.decodeText("""{"v":1,"type":"cmd","cmd":"play_index","idx":12}""")
    assertTrue(playIdx is XmusicWatchProtocol.WatchPacket.Command)
    val idxCmd = playIdx as XmusicWatchProtocol.WatchPacket.Command
    assertEquals(XmusicWatchProtocol.CMD_PLAY_INDEX, idxCmd.action)
    assertEquals(12, idxCmd.index)

    val seek = XmusicWatchProtocol.decodeText("""{"v":1,"type":"cmd","cmd":"seek","val":95000}""")
    assertTrue(seek is XmusicWatchProtocol.WatchPacket.Command)
    assertEquals(95000L, (seek as XmusicWatchProtocol.WatchPacket.Command).value)
  }

  @Test
  fun encodePlaybackStateLyricAndQueueStayCompact() {
    val stateJson = JSONObject(
      XmusicWatchProtocol.encodePlaybackState(
        XmusicWatchProtocol.PlaybackSnapshot(
          trackId = "wy_12345",
          title = "Always Online",
          artist = "林俊杰",
          album = "JJ陆",
          playing = true,
          buffering = false,
          posMs = 42_500L,
          durMs = 225_000L,
          favorite = true,
          playMode = "random",
          volumePercent = 120,
          queueIndex = 2,
          queueSize = 38,
          accentHex = "#FF6B81",
          ts = 1_700_000_000_000L,
        ),
      ),
    )
    assertEquals("state", stateJson.getString("type"))
    assertEquals("Always Online", stateJson.getString("title"))
    assertEquals(100, stateJson.getInt("vol"))
    assertTrue(stateJson.getBoolean("playing"))
    assertTrue(stateJson.getBoolean("fav"))
    assertFalse(stateJson.has("buf"))

    val lyricJson = JSONObject(
      XmusicWatchProtocol.encodeLyric(
        XmusicWatchProtocol.LyricSnapshot(
          trackId = "wy_12345",
          index = 5,
          prev = "上一句歌词",
          cur = "当前高亮歌词",
          trans = "Current highlighted lyric",
          next = "下一句歌词",
        ),
      ),
    )
    assertEquals("lyric", lyricJson.getString("type"))
    assertEquals(5, lyricJson.getInt("idx"))
    assertEquals("当前高亮歌词", lyricJson.getString("cur"))
    assertEquals("Current highlighted lyric", lyricJson.getString("trans"))

    val queueStr = XmusicWatchProtocol.encodeQueue(
      XmusicWatchProtocol.QueueSnapshot(
        currentIndex = 2,
        total = 38,
        items = listOf(
          XmusicWatchProtocol.QueueItem(1, "晴天", "周杰伦"),
          XmusicWatchProtocol.QueueItem(2, "Always Online", "林俊杰"),
        ),
      ),
    )
    val queueJson = JSONObject(queueStr)
    assertEquals("queue", queueJson.getString("type"))
    assertEquals(2, queueJson.getInt("cur"))
    assertEquals(2, queueJson.getJSONArray("items").length())
  }

  @Test
  fun computeRttGuardsBounds() {
    assertEquals(125L, XmusicWatchProtocol.computeRttMs(1000L, 1125L))
    assertNull(XmusicWatchProtocol.computeRttMs(0L, 1125L))
    assertNull(XmusicWatchProtocol.computeRttMs(2000L, 1125L))
    assertNull(XmusicWatchProtocol.computeRttMs(1000L, 90_000L))
  }
}
