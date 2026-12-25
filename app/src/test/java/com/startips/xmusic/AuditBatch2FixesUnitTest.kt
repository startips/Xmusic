package com.startips.xmusic

import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.backup.WebDavRepository
import com.startips.xmusic.data.download.TrackDownloadManager
import com.startips.xmusic.data.local.LocalMusicRepository
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SongListDetailInfo
import com.startips.xmusic.data.musicsdk.common.SongListDetailResult
import com.startips.xmusic.data.storage.PlaylistAutoRefreshManager
import com.startips.xmusic.data.storage.PlaylistAutoRefreshManager.Companion.AutoRefreshOutcome
import com.startips.xmusic.data.storage.fetchOnlinePlaylistFull
import com.startips.xmusic.data.sync.LxSyncClient
import com.startips.xmusic.playback.dsp.AudioSpectrumEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin

class AuditBatch2FixesUnitTest {

  private fun track(id: String, name: String = "Song $id", singer: String = "Artist"): MusicTrack =
    MusicTrack(
      id = id,
      source = "wy",
      songId = id,
      name = name,
      singer = singer,
      albumName = "",
    )

  @Test
  fun spectrumEngine_concurrentPushResetAndSampleStayBoundedAndResetImmediately() {
    AudioSpectrumEngine.reset()
    val stop = AtomicBoolean(false)
    val badValue = AtomicBoolean(false)

    val writer = Thread {
      val sr = 48000
      var i = 0
      var ts = 1_000_000_000L
      while (!stop.get()) {
        val sample = (0.7 * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
        AudioSpectrumEngine.pushMonoSample(sample, sr, ts)
        i++
        ts += 20_833L
      }
    }
    val reader = Thread {
      val bands = FloatArray(AudioSpectrumEngine.BAND_COUNT)
      val energies = FloatArray(3)
      while (!stop.get()) {
        if (AudioSpectrumEngine.sampleSpectrum(bands, energies, nowNs = 2_000_000_000L)) {
          for (b in bands) {
            if (!b.isFinite() || b < 0f || b > 1f) {
              badValue.set(true)
            }
          }
          for (e in energies) {
            if (!e.isFinite() || e < 0f || e > 1f) {
              badValue.set(true)
            }
          }
        }
      }
    }
    writer.start()
    reader.start()
    Thread.sleep(60L)
    AudioSpectrumEngine.reset()
    Thread.sleep(20L)
    stop.set(true)
    writer.join(2_000L)
    reader.join(2_000L)
    assertFalse("Expected zero negative/out-of-range/NaN spectrum values", badValue.get())

    AudioSpectrumEngine.reset()
    val bands = FloatArray(AudioSpectrumEngine.BAND_COUNT)
    val energies = FloatArray(3)
    assertFalse(AudioSpectrumEngine.sampleSpectrum(bands, energies))
  }

  @Test
  fun playlistRefresh_statsAllowSilentRemovalAndShortPageContinuesWhenTotalKnown() = runBlocking {
    val existing = listOf(track("1"), track("2"), track("3"))
    val fresh = listOf(track("2"), track("3"), track("4"))

    assertEquals(
      AutoRefreshOutcome.NEEDS_CONFIRM,
      PlaylistAutoRefreshManager.evaluateRefreshDiff(existing, fresh, allowSilentRemoval = false),
    )
    assertEquals(
      AutoRefreshOutcome.APPLY_SILENTLY,
      PlaylistAutoRefreshManager.evaluateRefreshDiff(existing, fresh, allowSilentRemoval = true),
    )
    assertEquals(
      AutoRefreshOutcome.NO_CHANGE,
      PlaylistAutoRefreshManager.evaluateRefreshDiff(existing, existing, allowSilentRemoval = true),
    )

    // Page 1 returns 2 tracks even though limit=3 and total=4 (unavailable track dropped on page 1).
    val fetched = fetchOnlinePlaylistFull(
      fetchPage = { page ->
        when (page) {
          1 -> SongListDetailResult(
            list = listOf(track("a"), track("b")),
            page = 1,
            limit = 3,
            total = 4,
            source = "wy",
            info = SongListDetailInfo(name = "Mixed List", img = null, desc = null, author = "X", playCount = null),
          )
          2 -> SongListDetailResult(
            list = listOf(track("c"), track("d")),
            page = 2,
            limit = 3,
            total = 4,
            source = "wy",
            info = SongListDetailInfo(name = "Mixed List", img = null, desc = null, author = "X", playCount = null),
          )
          else -> SongListDetailResult(
            list = emptyList(),
            page = page,
            limit = 3,
            total = 4,
            source = "wy",
            info = SongListDetailInfo(name = "Mixed List", img = null, desc = null, author = "X", playCount = null),
          )
        }
      },
    )
    assertEquals(listOf("a", "b", "c", "d"), fetched.tracks.map { it.id })
  }

  @Test
  fun downloadFileBaseName_capsCombinedUtf8BytesUnder200() {
    val longName = "中文测试歌曲标题超级无敌特别长".repeat(6)
    val longSinger = "很长的歌手名称合集乐队组合".repeat(6)
    val longId = "track_id_1234567890_".repeat(5)
    val base = TrackDownloadManager.buildDownloadFileBaseName(longName, longSinger, longId)
    val byteLen = base.toByteArray(StandardCharsets.UTF_8).size
    assertTrue("Expected <= 200 UTF-8 bytes, got $byteLen ($base)", byteLen <= 200)
    assertTrue(base.contains("_"))
  }

  @Test
  fun webDavAndBackup_hardenUrlsXmlTraversalPlusAndStreamCaps() {
    assertEquals(
      "https://dav.example.com/Xmusic/snap.json",
      WebDavRepository.buildTargetUrl("https://dav.example.com/", "Xmusic", "snap.json"),
    )
    assertEquals(
      "https://dav.example.com/Xmusic/",
      WebDavRepository.buildTargetUrl("https://dav.example.com/", "Xmusic"),
    )
    val encoded = WebDavRepository.buildTargetUrl("https://dav.example.com/dav/", "我的 备份", "a+b #1.json")
    assertTrue(encoded.contains("a+b%20%231.json") || encoded.contains("a%2Bb%20%231.json"))

    for (badName in listOf("../evil.json", "sub/evil.json", "a\\b.json", "..")) {
      try {
        WebDavRepository.buildTargetUrl("https://dav.example.com/", "Xmusic", badName)
        fail("Expected rejection for unsafe WebDAV filename: $badName")
      } catch (_: IllegalArgumentException) {
      }
    }
    try {
      WebDavRepository.buildTargetUrl("https://dav.example.com/", "/Xmusic/../etc/", "snap.json")
      fail("Expected rejection for traversal in WebDAV remoteDir")
    } catch (_: IllegalArgumentException) {
    }

    val xml = """
      <D:multistatus xmlns:D="DAV:">
        <D:response><D:href>/Xmusic/..%2F..%2Fsecret.json</D:href><D:propstat><D:prop><D:getcontentlength>10</D:getcontentlength></D:prop></D:propstat></D:response>
        <D:response><D:href>/Xmusic/bad%ZZ.json</D:href><D:propstat><D:prop><D:getcontentlength>10</D:getcontentlength></D:prop></D:propstat></D:response>
        <D:response><D:href>/Xmusic/list+v1.json</D:href><D:propstat><D:prop><D:getcontentlength>42</D:getcontentlength></D:prop></D:propstat></D:response>
      </D:multistatus>
    """.trimIndent()
    val parsed = WebDavRepository.parsePropfindXml(xml, "/Xmusic/")
    assertEquals(listOf("list+v1.json"), parsed.map { it.name })

    val small = BackupRepository.readCappedBytes(ByteArrayInputStream("ok".toByteArray()), 4)
    assertEquals("ok", String(small, StandardCharsets.UTF_8))
    try {
      BackupRepository.readCappedBytes(ByteArrayInputStream(ByteArray(16)), 8)
      fail("Expected IOException when stream exceeds cap")
    } catch (_: IOException) {
    }
  }

  @Test
  fun localMediaStoreFilterAndLxSyncListGuard() {
    assertTrue(LocalMusicRepository.isSupportedMediaStoreAudio("flac", "application/octet-stream"))
    assertTrue(LocalMusicRepository.isSupportedMediaStoreAudio("", "audio/mpeg"))
    assertFalse(LocalMusicRepository.isSupportedMediaStoreAudio("amr", "audio/amr"))
    assertFalse(LocalMusicRepository.isSupportedMediaStoreAudio("3gp", "audio/3gpp"))
    assertFalse(LocalMusicRepository.isSupportedMediaStoreAudio("", "audio/midi"))

    assertFalse(LxSyncClient.isAllowedRemoteListId(""))
    assertFalse(LxSyncClient.isAllowedRemoteListId("  "))
    assertFalse(LxSyncClient.isAllowedRemoteListId("local"))
    assertFalse(LxSyncClient.isAllowedRemoteListId("download"))
    assertTrue(LxSyncClient.isAllowedRemoteListId("love"))
    assertTrue(LxSyncClient.isAllowedRemoteListId("default"))
    assertTrue(LxSyncClient.isAllowedRemoteListId("userlist_123"))
  }
}
