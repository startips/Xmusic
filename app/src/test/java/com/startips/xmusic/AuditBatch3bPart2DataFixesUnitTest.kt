package com.startips.xmusic

import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.backup.WebDavConfig
import com.startips.xmusic.data.backup.WebDavRepository
import com.startips.xmusic.data.download.TrackDownloadManager
import com.startips.xmusic.data.local.LocalAudioTagEditor
import com.startips.xmusic.data.local.LocalMusicRepository
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogEntry
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.storage.BrowseCacheRepository
import com.startips.xmusic.data.storage.PlaylistAutoRefreshManager
import com.startips.xmusic.data.sync.XmusicSyncClient
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong

class AuditBatch3bPart2DataFixesUnitTest {

  @Test
  fun backupRepository_detectRestoredSyncModules_returnsExactSyncedSubset() {
    val fullBackup = JSONObject().apply {
      put("playList", JSONObject().put("loveList", JSONArray().put(JSONObject().put("id", "t1"))))
      put("setting", JSONObject().put("common.themeMode", "dark"))
      put("dislikeRules", "bad")
      put("listeningStats", JSONObject().put("totalSeconds", 10))
      put("eqProfiles", JSONObject().put("customProfiles", JSONArray()))
      put("privateRadioProfile", JSONObject())
    }
    assertEquals(
      setOf(
        XmusicSyncClient.MODULE_PLAYLISTS,
        XmusicSyncClient.MODULE_SETTINGS,
        XmusicSyncClient.MODULE_DISLIKE_RULES,
        XmusicSyncClient.MODULE_LISTENING_STATS,
        XmusicSyncClient.MODULE_EQ_PROFILES,
      ),
      BackupRepository.detectRestoredSyncModules(fullBackup),
    )

    val playlistOnly = JSONObject().apply {
      put("playList", JSONObject().put("defaultList", JSONArray()))
    }
    assertEquals(
      setOf(XmusicSyncClient.MODULE_PLAYLISTS),
      BackupRepository.detectRestoredSyncModules(playlistOnly),
    )
  }

  @Test
  fun playlistAutoRefresh_pendingUpdatesSerializationAndReconciliation() {
    val raw = PlaylistAutoRefreshManager.serializePendingUpdatesJson(setOf("pl_b", "pl_a"))
    assertEquals(setOf("pl_a", "pl_b"), PlaylistAutoRefreshManager.parsePendingUpdatesJson(raw))
    assertEquals(
      setOf("pl_a", "pl_c"),
      PlaylistAutoRefreshManager.reconcilePendingUpdates(
        persisted = setOf("pl_a", "pl_deleted", "pl_cleared"),
        validIds = setOf("pl_a", "pl_c", "pl_cleared"),
        addedInSession = setOf("pl_c"),
        clearedInSession = setOf("pl_cleared"),
      ),
    )
  }

  @Test
  fun trackDownload_qualityUpgradeDecisionAndDowngradeGuard() {
    assertTrue(TrackDownloadManager.shouldUpgradeExistingDownload("128k", "320k"))
    assertTrue(TrackDownloadManager.shouldUpgradeExistingDownload("320k", "flac"))
    assertTrue(TrackDownloadManager.shouldUpgradeExistingDownload("flac", "flac24bit"))
    assertFalse(TrackDownloadManager.shouldUpgradeExistingDownload("flac", "320k"))
    assertFalse(TrackDownloadManager.shouldUpgradeExistingDownload("flac", "flac"))

    assertEquals("flac", TrackDownloadManager.resolveExistingDownloadQuality(null, "flac"))
    assertEquals("128k", TrackDownloadManager.resolveExistingDownloadQuality(null, "mp3", sizeBytes = 1_600_000L, durationSec = 100.0))
    assertEquals("320k", TrackDownloadManager.resolveExistingDownloadQuality(null, "mp3", sizeBytes = 4_000_000L, durationSec = 100.0))
    assertEquals("flac24bit", TrackDownloadManager.resolveExistingDownloadQuality("flac24bit", "flac"))

    assertFalse(TrackDownloadManager.shouldCommitUpgradedDownload("flac", "320k"))
    assertFalse(TrackDownloadManager.shouldCommitUpgradedDownload("flac", "flac"))
    assertTrue(TrackDownloadManager.shouldCommitUpgradedDownload("320k", "flac"))

    val track = MusicTrack(
      id = "wy_1",
      source = "wy",
      songId = "1",
      name = "Song",
      singer = "Artist",
      albumName = "Album",
      localFilePath = "/tmp/song.flac",
      localExt = "flac",
      localQuality = "flac24bit",
    )
    val parsed = MusicTrack.fromStorageJson(track.toStorageJson())
    assertNotNull(parsed)
    assertEquals("flac24bit", parsed!!.localQuality)
  }

  private fun encodeSyncSafe(value: Int): ByteArray = byteArrayOf(
    ((value ushr 21) and 0x7F).toByte(),
    ((value ushr 14) and 0x7F).toByte(),
    ((value ushr 7) and 0x7F).toByte(),
    (value and 0x7F).toByte(),
  )

  private fun buildId3Frame(id: String, payload: ByteArray): ByteArray {
    val bos = ByteArrayOutputStream()
    bos.write(id.toByteArray(StandardCharsets.ISO_8859_1))
    bos.write(encodeSyncSafe(payload.size))
    bos.write(byteArrayOf(0, 0))
    bos.write(payload)
    return bos.toByteArray()
  }

  private fun buildTextPayload(text: String): ByteArray {
    val txt = text.toByteArray(StandardCharsets.UTF_8)
    return byteArrayOf(3) + txt
  }

  private fun buildUsltPayload(text: String): ByteArray {
    val txt = text.toByteArray(StandardCharsets.UTF_8)
    return byteArrayOf(3, 'c'.code.toByte(), 'h'.code.toByte(), 'i'.code.toByte(), 0) + txt
  }

  @Test
  fun localAudioTagEditor_readsTagsAndLyricsAfterOver2MbCover() {
    val bigCover = ByteArray(2_600_000) { 0x42 }

    // 1. MP3 with >2.5 MB APIC frame BEFORE TIT2/TPE1/TALB/USLT
    val mp3Body = ByteArrayOutputStream().apply {
      write(buildId3Frame("APIC", bigCover))
      write(buildId3Frame("TIT2", buildTextPayload("HiRes Song")))
      write(buildId3Frame("TPE1", buildTextPayload("HiRes Artist")))
      write(buildId3Frame("TALB", buildTextPayload("HiRes Album")))
      write(buildId3Frame("USLT", buildUsltPayload("[00:01.00]Hello Big Cover")))
    }.toByteArray()
    val mp3Bytes = ByteArrayOutputStream().apply {
      write("ID3".toByteArray(StandardCharsets.ISO_8859_1))
      write(byteArrayOf(4, 0, 0))
      write(encodeSyncSafe(mp3Body.size))
      write(mp3Body)
      write(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00))
    }.toByteArray()

    val mp3Tmp = File.createTempFile("xmusic_big_cover_", ".mp3")
    try {
      mp3Tmp.writeBytes(mp3Bytes)
      val fromFile = LocalAudioTagEditor.readEmbeddedTagsFromFile(mp3Tmp)
      assertNotNull(fromFile)
      assertEquals("HiRes Song", fromFile!!.title)
      assertEquals("HiRes Artist", fromFile.artist)
      assertEquals("HiRes Album", fromFile.album)
      assertEquals("[00:01.00]Hello Big Cover", fromFile.lyric)

      val fromStream = LocalAudioTagEditor.readEmbeddedTagsFromStream(ByteArrayInputStream(mp3Bytes), "mp3")
      assertNotNull(fromStream)
      assertEquals("HiRes Song", fromStream!!.title)
      assertEquals("[00:01.00]Hello Big Cover", fromStream.lyric)
    } finally {
      mp3Tmp.delete()
    }

    // 2. FLAC with >2.5 MB PICTURE block (type 6) BEFORE VORBIS_COMMENT block (type 4)
    fun le32(v: Int): ByteArray = byteArrayOf(
      (v and 0xFF).toByte(),
      ((v ushr 8) and 0xFF).toByte(),
      ((v ushr 16) and 0xFF).toByte(),
      ((v ushr 24) and 0xFF).toByte(),
    )
    val comments = listOf("TITLE=Flac HiRes", "ARTIST=Flac Artist", "ALBUM=Flac Album", "LYRICS=[00:02.00]Flac Lyric")
    val vorbisData = ByteArrayOutputStream().apply {
      val vendor = "Xmusic".toByteArray(StandardCharsets.UTF_8)
      write(le32(vendor.size))
      write(vendor)
      write(le32(comments.size))
      for (c in comments) {
        val cb = c.toByteArray(StandardCharsets.UTF_8)
        write(le32(cb.size))
        write(cb)
      }
    }.toByteArray()
    val flacBytes = ByteArrayOutputStream().apply {
      write("fLaC".toByteArray(StandardCharsets.ISO_8859_1))
      val picLen = bigCover.size
      write(byteArrayOf(6, ((picLen ushr 16) and 0xFF).toByte(), ((picLen ushr 8) and 0xFF).toByte(), (picLen and 0xFF).toByte()))
      write(bigCover)
      val vLen = vorbisData.size
      write(byteArrayOf(0x84.toByte(), ((vLen ushr 16) and 0xFF).toByte(), ((vLen ushr 8) and 0xFF).toByte(), (vLen and 0xFF).toByte()))
      write(vorbisData)
    }.toByteArray()

    val flacTmp = File.createTempFile("xmusic_big_cover_", ".flac")
    try {
      flacTmp.writeBytes(flacBytes)
      val fromFile = LocalAudioTagEditor.readEmbeddedTagsFromFile(flacTmp)
      assertNotNull(fromFile)
      assertEquals("Flac HiRes", fromFile!!.title)
      assertEquals("Flac Artist", fromFile.artist)
      assertEquals("Flac Album", fromFile.album)
      assertEquals("[00:02.00]Flac Lyric", fromFile.lyric)

      val fromStream = LocalAudioTagEditor.readEmbeddedTagsFromStream(ByteArrayInputStream(flacBytes), "flac")
      assertNotNull(fromStream)
      assertEquals("Flac HiRes", fromStream!!.title)
      assertEquals("[00:02.00]Flac Lyric", fromStream.lyric)
    } finally {
      flacTmp.delete()
    }
  }

  @Test
  fun localMusicRepository_fingerprintCacheReuseAndInvalidation() {
    val track = MusicTrack(
      id = "local_1",
      source = "local",
      songId = "1",
      name = "Local Song",
      singer = "Me",
      albumName = "",
      localFilePath = "/music/a.mp3",
    )
    val fp = LocalMusicRepository.Companion.LocalFileFingerprint(1000L, 5000L, 2000L, 300L)
    assertTrue(LocalMusicRepository.canReuseCachedTrack(track, "/music/a.mp3", fp, fp))
    assertFalse(LocalMusicRepository.canReuseCachedTrack(track, "/music/a.mp3", fp, fp.copy(lrcModifiedMs = 2001L)))
    assertFalse(LocalMusicRepository.canReuseCachedTrack(track, "/music/a.mp3", fp, fp.copy(sizeBytes = 5001L)))
    assertFalse(LocalMusicRepository.canReuseCachedTrack(track, "/music/b.mp3", fp, fp))
    assertFalse(LocalMusicRepository.canReuseCachedTrack(track, "/music/a.mp3", fp, LocalMusicRepository.Companion.LocalFileFingerprint(0L, 5000L)))

    val json = LocalMusicRepository.serializeScanCacheJson(mapOf("local_1" to fp))
    assertEquals(fp, LocalMusicRepository.parseScanCacheJson(json)["local_1"])
  }

  @Test
  fun browseCache_diskEvictionRespectsCountBytesAndTtl() {
    val now = 10_000_000_000L
    val entries = linkedMapOf(
      "expired" to BrowseCacheRepository.Companion.DiskCacheEntryMeta("expired", now - 8L * 86_400_000L, 100),
      "old" to BrowseCacheRepository.Companion.DiskCacheEntryMeta("old", now - 5_000L, 600),
      "mid" to BrowseCacheRepository.Companion.DiskCacheEntryMeta("mid", now - 3_000L, 600),
      "new" to BrowseCacheRepository.Companion.DiskCacheEntryMeta("new", now - 1_000L, 600),
    )
    val evicted = BrowseCacheRepository.computeDiskEvictions(entries, now, maxEntries = 2, maxBytes = 1000L)
    assertTrue("expired" in evicted)
    assertTrue("old" in evicted)
    assertTrue("mid" in evicted)
    assertFalse("new" in evicted)

    val serialized = BrowseCacheRepository.serializeDiskIndexJson(entries)
    assertEquals(4, BrowseCacheRepository.parseDiskIndexJson(serialized).size)
  }

  @Test
  fun appLogRepository_atomicAppendMergeAndCrashRedaction() {
    val flow = MutableStateFlow<List<LogEntry>>(emptyList())
    val seq = AtomicLong(1L)
    val threads = 4
    val perThread = 50
    val latch = CountDownLatch(threads)
    repeat(threads) {
      Thread {
        repeat(perThread) {
          val id = seq.getAndIncrement()
          AppLogRepository.appendLogEntryAtomic(
            flow,
            LogEntry(id, 1000L, LogLevel.INFO, LogCategory.APP, "T", "msg $id"),
            maxEntries = 300,
          )
        }
        latch.countDown()
      }.start()
    }
    latch.await()
    assertEquals(threads * perThread, flow.value.size)

    val disk = listOf(LogEntry(-1L, 900L, LogLevel.INFO, LogCategory.APP, "D", "old"))
    val mem = listOf(
      LogEntry(1L, 950L, LogLevel.INFO, LogCategory.APP, "M", "flushed"),
      LogEntry(2L, 960L, LogLevel.INFO, LogCategory.APP, "M", "early_unflushed"),
    )
    val merged = AppLogRepository.mergeDiskAndMemoryEntries(disk, mem, flushedMemoryIds = setOf(1L))
    assertEquals(listOf(-1L, 2L), merged.map { it.id })

    val crashEx = RuntimeException("Bearer secret_token_123 https://user:pass@example.com/a?vkey=abc999")
    val redacted = AppLogRepository.formatCrashMessage("main", crashEx)
    assertFalse(redacted.contains("secret_token_123"))
    assertFalse(redacted.contains("user:pass"))
    assertFalse(redacted.contains("abc999"))
  }

  @Test
  fun webDavRepository_autoBackupRetriesAfterFailureBackoffAndResets() {
    val cfg = WebDavConfig(url = "https://dav.example.com", autoBackup = true, lastBackupAt = 0L)
    val t0 = 1_000_000L
    assertTrue(WebDavRepository.shouldTriggerAutoBackup(cfg, t0, inFlight = false, lastFailedAtMs = 0L, failureCount = 0))
    assertFalse(WebDavRepository.shouldTriggerAutoBackup(cfg, t0, inFlight = true, lastFailedAtMs = 0L, failureCount = 0))
    // 1st failure backoff is 5m
    assertFalse(WebDavRepository.shouldTriggerAutoBackup(cfg, t0 + 4 * 60_000L, inFlight = false, lastFailedAtMs = t0, failureCount = 1))
    assertTrue(WebDavRepository.shouldTriggerAutoBackup(cfg, t0 + 5 * 60_000L, inFlight = false, lastFailedAtMs = t0, failureCount = 1))
    // 2nd failure backoff is 15m
    assertFalse(WebDavRepository.shouldTriggerAutoBackup(cfg, t0 + 10 * 60_000L, inFlight = false, lastFailedAtMs = t0, failureCount = 2))
    assertTrue(WebDavRepository.shouldTriggerAutoBackup(cfg, t0 + 15 * 60_000L, inFlight = false, lastFailedAtMs = t0, failureCount = 2))
    // Within 12h of last success
    val recentCfg = cfg.copy(lastBackupAt = t0)
    assertFalse(WebDavRepository.shouldTriggerAutoBackup(recentCfg, t0 + 3600_000L, inFlight = false, lastFailedAtMs = 0L, failureCount = 0))
  }
}
