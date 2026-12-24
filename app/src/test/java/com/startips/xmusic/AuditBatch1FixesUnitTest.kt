package com.startips.xmusic

import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.local.LocalAudioTagEditor
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.nativebridge.AndroidHostHttpClient
import com.startips.xmusic.data.sync.XmusicSyncClient
import com.startips.xmusic.playback.PlayMode
import com.startips.xmusic.playback.PlaybackManager
import com.startips.xmusic.sdk.NativeHttpHeader
import com.startips.xmusic.sdk.NativeHttpMethod
import com.startips.xmusic.sdk.NativeHttpRequest
import com.startips.xmusic.sdk.NativeSdkException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class AuditBatch1FixesUnitTest {

  @Test
  fun sniffAudioContainerExtensionDetectsCommonFormatsAndRejectsCorruptingNonMp3WithId3() {
    val cases = listOf(
      "flac" to byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte(), 0, 0, 0, 34, 0, 0, 0, 0),
      "m4a" to byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'M'.code.toByte(), '4'.code.toByte(), 'A'.code.toByte(), ' '.code.toByte()),
      "ogg" to byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte(), 0, 2, 0, 0, 0, 0, 0, 0),
      "wav" to byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(), 36, 0, 0, 0, 'W'.code.toByte(), 'A'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte()),
    )
    for ((expectedExt, payload) in cases) {
      val tmp = File.createTempFile("xmusic_sniff_${expectedExt}_", ".mp3")
      try {
        tmp.writeBytes(payload)
        assertEquals(expectedExt, LocalAudioTagEditor.sniffAudioContainerExtension(tmp))
        // Writing ID3v2 tags onto a non-MP3 file mislabeled as .mp3 must fail safely without altering bytes.
        assertFalse(
          "writeId3v2Tags must refuse $expectedExt container",
          LocalAudioTagEditor.writeId3v2Tags(tmp, "Title", "Artist", "Album", ""),
        )
        assertArrayEquals(payload, tmp.readBytes())
      } finally {
        tmp.delete()
      }
    }

    // Valid raw MPEG Layer III audio (0xFF 0xFB) must be detected as mp3 and accept ID3v2 tagging.
    val rawMp3 = File.createTempFile("xmusic_raw_mp3_", ".mp3")
    try {
      val audioFrames = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00, 1, 2, 3, 4, 5, 6, 7, 8)
      rawMp3.writeBytes(audioFrames)
      assertEquals("mp3", LocalAudioTagEditor.sniffAudioContainerExtension(rawMp3))
      assertTrue(LocalAudioTagEditor.writeId3v2Tags(rawMp3, "Hello", "Singer", "Album", "[00:01.00]Lyric"))
      val written = rawMp3.readBytes()
      val parsed = LocalAudioTagEditor.readId3v2Tags(written)
      assertNotNull(parsed)
      assertEquals("Hello", parsed!!.title)
      assertEquals("Singer", parsed.artist)
      assertArrayEquals(audioFrames, written.copyOfRange(written.size - audioFrames.size, written.size))
    } finally {
      rawMp3.delete()
    }
  }

  @Test
  fun syncConfigRoundTripsStatsEpoch() {
    val cfg = XmusicSyncClient.Companion.StoredSyncConfig(
      serverUrl = "https://sync.example.com",
      deviceId = "dev_abc123",
      token = "xms_token",
      statsEpoch = 7L,
    )
    val parsed = XmusicSyncClient.parseConfigJson(XmusicSyncClient.serializeConfigJson(cfg))
    assertEquals(7L, parsed.statsEpoch)
  }

  @Test
  fun isFullBackupJsonDistinguishesFullBackupFromSinglePlaylist() {
    val fullBackup = """{"type":"lx-music-request-data","playList":{"defaultList":[],"loveList":[],"userList":[]},"setting":{"common.themeMode":"dark"}}"""
    val singlePart = """{"type":"playListPart_v2","data":{"name":"MyList","list":[{"id":"wy_1","name":"Song"}]}}"""
    val genericList = """{"name":"Imported","tracks":[{"id":"wy_1","name":"Song"}]}"""

    assertTrue(BackupRepository.isFullBackupJson(fullBackup))
    assertFalse(BackupRepository.isFullBackupJson(singlePart))
    assertFalse(BackupRepository.isFullBackupJson(genericList))
  }

  @Test
  fun androidHostHttpClientBlocksSsrfAndWrapsInvalidHeadersAsInvalidInput() {
    val blockedUrls = listOf(
      "http://127.0.0.1:8787/api",
      "http://localhost/test",
      "http://169.254.169.254/latest/meta-data",
      "http://[::1]:8080/",
      "file:///etc/passwd",
    )
    for (url in blockedUrls) {
      try {
        AndroidHostHttpClient.validateSsrfUrl(url)
        fail("Expected SSRF block for $url")
      } catch (_: NativeSdkException) {
        // expected
      }
    }

    val client = AndroidHostHttpClient()
    try {
      client.execute(
        NativeHttpRequest(
          method = NativeHttpMethod.GET,
          url = "https://example.com/",
          headers = listOf(NativeHttpHeader(name = "X-Test", value = "中文非法头\nInjected")),
          body = null,
          timeoutMs = 5_000u,
          enforceSsrf = false,
        ),
      )
      fail("Expected NativeSdkException.InvalidInput for illegal header")
    } catch (_: NativeSdkException.InvalidInput) {
      // expected: must NOT leak raw IllegalArgumentException across JNI
    }
  }

  @Test
  fun singleLoopAndSingleTrackQueueResolveToSameTrackForInPlaceReplay() {
    val trackA = MusicTrack(id = "wy_1", songId = "1", source = "wy", name = "A", singer = "S", albumName = "")
    val trackB = MusicTrack(id = "wy_2", songId = "2", source = "wy", name = "B", singer = "S", albumName = "")

    // SINGLE_LOOP on track end -> same track, unchanged playLaterQueue
    val resSingle = PlaybackManager.resolveNextTrack(
      queue = listOf(trackA, trackB),
      currentIndex = 0,
      currentTrack = trackA,
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = PlayMode.SINGLE_LOOP,
      fromTrackEnd = true,
    )
    assertNotNull(resSingle)
    assertEquals(trackA.id, resSingle!!.track.id)
    assertEquals(emptyList<MusicTrack>(), resSingle.nextPlayLaterQueue)

    // SINGLE_LOOP with a queued play-later track -> must advance to play-later track
    val resWithPlayLater = PlaybackManager.resolveNextTrack(
      queue = listOf(trackA, trackB),
      currentIndex = 0,
      currentTrack = trackA,
      isPlayingPlayLater = false,
      playLaterQueue = listOf(trackB),
      playMode = PlayMode.SINGLE_LOOP,
      fromTrackEnd = true,
    )
    assertNotNull(resWithPlayLater)
    assertEquals(trackB.id, resWithPlayLater!!.track.id)
    assertTrue(resWithPlayLater.fromPlayLater)

    // LIST_LOOP with 1-song queue -> resolves to same track
    val resSingleQueue = PlaybackManager.resolveNextTrack(
      queue = listOf(trackA),
      currentIndex = 0,
      currentTrack = trackA,
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = PlayMode.LIST_LOOP,
      fromTrackEnd = true,
    )
    assertNotNull(resSingleQueue)
    assertEquals(trackA.id, resSingleQueue!!.track.id)

    // LIST mode with 1-song queue on track end -> stops (null)
    val resListEnd = PlaybackManager.resolveNextTrack(
      queue = listOf(trackA),
      currentIndex = 0,
      currentTrack = trackA,
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = PlayMode.LIST,
      fromTrackEnd = true,
    )
    assertNull(resListEnd)
  }
}
