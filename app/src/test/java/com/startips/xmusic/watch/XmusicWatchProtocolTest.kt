package com.startips.xmusic.watch

import org.junit.Assert.assertEquals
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
  fun computeRttGuardsBounds() {
    assertEquals(125L, XmusicWatchProtocol.computeRttMs(1000L, 1125L))
    assertNull(XmusicWatchProtocol.computeRttMs(0L, 1125L))
    assertNull(XmusicWatchProtocol.computeRttMs(2000L, 1125L))
    assertNull(XmusicWatchProtocol.computeRttMs(1000L, 90_000L))
  }
}
