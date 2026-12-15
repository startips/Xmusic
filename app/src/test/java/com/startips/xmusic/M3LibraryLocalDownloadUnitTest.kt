package com.startips.xmusic

import com.startips.xmusic.data.download.TrackDownloadManager
import com.startips.xmusic.data.local.LocalAudioTagEditor
import com.startips.xmusic.data.local.LocalMusicRepository
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.QualityInfo
import com.startips.xmusic.data.storage.CacheManagerRepository
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.PlaylistSortField
import com.startips.xmusic.data.storage.PlaylistSortOrder
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.storage.UserPlaylistInfo
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class M3LibraryLocalDownloadUnitTest {

  @Test
  fun playlistSortTracks_supportsAllFieldsOrdersAndLargePlaylists() {
    val t1 = MusicTrack(
      id = "wy_1",
      source = "wy",
      songId = "1",
      name = "Beta",
      singer = "Zed",
      albumName = "Album B",
      durationSec = 240.0,
    )
    val t2 = MusicTrack(
      id = "kw_2",
      source = "kw",
      songId = "2",
      name = "Alpha",
      singer = "Amy",
      albumName = "Album A",
      durationSec = 180.0,
    )
    val t3 = MusicTrack(
      id = "tx_3",
      source = "tx",
      songId = "3",
      name = "Gamma",
      singer = "Max",
      albumName = "Album C",
      durationSec = 310.0,
    )
    val tracks = listOf(t1, t2, t3)

    assertEquals(
      listOf("kw_2", "wy_1", "tx_3"),
      PlaylistRepository.sortTracks(tracks, PlaylistSortField.NAME, PlaylistSortOrder.ASC).map { it.id },
    )
    assertEquals(
      listOf("tx_3", "wy_1", "kw_2"),
      PlaylistRepository.sortTracks(tracks, PlaylistSortField.NAME, PlaylistSortOrder.DESC).map { it.id },
    )
    assertEquals(
      listOf("kw_2", "tx_3", "wy_1"),
      PlaylistRepository.sortTracks(tracks, PlaylistSortField.SINGER, PlaylistSortOrder.ASC).map { it.id },
    )
    assertEquals(
      listOf("kw_2", "wy_1", "tx_3"),
      PlaylistRepository.sortTracks(tracks, PlaylistSortField.ALBUM, PlaylistSortOrder.ASC).map { it.id },
    )
    assertEquals(
      listOf("kw_2", "wy_1", "tx_3"),
      PlaylistRepository.sortTracks(tracks, PlaylistSortField.DURATION, PlaylistSortOrder.ASC).map { it.id },
    )
    assertEquals(
      listOf("tx_3", "wy_1", "kw_2"),
      PlaylistRepository.sortTracks(tracks, PlaylistSortField.DURATION, PlaylistSortOrder.DESC).map { it.id },
    )
    assertEquals(
      listOf("kw_2", "tx_3", "wy_1"),
      PlaylistRepository.sortTracks(tracks, PlaylistSortField.SOURCE, PlaylistSortOrder.ASC).map { it.id },
    )
    assertEquals(
      setOf("wy_1", "kw_2", "tx_3"),
      PlaylistRepository.sortTracks(tracks, PlaylistSortField.NAME, PlaylistSortOrder.RANDOM).map { it.id }.toSet(),
    )

    // Performance check on 3,000 tracks
    val large = List(3000) { idx ->
      MusicTrack(
        id = "wy_$idx",
        source = "wy",
        songId = "$idx",
        name = "Track ${(3000 - idx)}",
        singer = "Artist ${(idx % 50)}",
        albumName = "Album ${(idx % 30)}",
        durationSec = (120 + (idx % 200)).toDouble(),
      )
    }
    val tStart = System.nanoTime()
    val sortedLarge = PlaylistRepository.sortTracks(large, PlaylistSortField.NAME, PlaylistSortOrder.ASC)
    val elapsedMs = (System.nanoTime() - tStart) / 1_000_000.0
    assertEquals(3000, sortedLarge.size)
    assertEquals("Track 1", sortedLarge.first().name)
    assertTrue("Sort took too long: $elapsedMs ms", elapsedMs < 2_500.0)
  }

  @Test
  fun userPlaylistInfo_roundTripsLegacyUserListSchema() {
    val lists = listOf(
      UserPlaylistInfo(id = "userlist_abc", name = "开车歌单", source = null, sourceListId = null, locationUpdateTime = null),
      UserPlaylistInfo(id = "userlist_wy1", name = "热歌精选", source = "wy", sourceListId = "19723756", locationUpdateTime = 1710000000000L),
    )
    val raw = PlaylistRepository.serializeUserListJson(lists)
    // Inject a builtin id that must be ignored
    val parsed = PlaylistRepository.parseUserListJson(
      raw.dropLast(1) + """,{"id":"love","name":"Duplicate Love"}]""",
    )
    assertEquals(2, parsed.size)
    assertEquals("开车歌单", parsed[0].name)
    assertEquals("wy", parsed[1].source)
    assertEquals("19723756", parsed[1].sourceListId)
    assertEquals(1710000000000L, parsed[1].locationUpdateTime)
  }

  @Test
  fun musicTrack_localFieldsRoundTripStorageJson() {
    val localTrack = MusicTrack(
      id = "local_12345678",
      source = "local",
      songId = "/storage/emulated/0/Music/Mojito.flac",
      name = "Mojito",
      singer = "周杰伦",
      albumName = "最伟大的作品",
      interval = "03:05",
      durationSec = 185.0,
      qualities = listOf(QualityInfo("flac")),
      localFilePath = "/storage/emulated/0/Music/Mojito.flac",
      localExt = "flac",
      localLyric = "[00:01.00]麻烦给我的爱人来一杯Mojito",
    )
    val json = localTrack.toStorageJson()
    assertEquals("/storage/emulated/0/Music/Mojito.flac", json.getJSONObject("meta").getString("filePath"))
    val restored = MusicTrack.fromStorageJson(json)!!
    assertEquals(true, restored.isLocal)
    assertEquals("/storage/emulated/0/Music/Mojito.flac", restored.localFilePath)
    assertEquals("flac", restored.localExt)
    assertEquals("[00:01.00]麻烦给我的爱人来一杯Mojito", restored.localLyric)
  }

  @Test
  fun localAudioTagEditor_mp3Id3v2WriteReadPreservesPayloadAndExtraFrames() {
    val dir = Files.createTempDirectory("xmusic_mp3_test").toFile()
    try {
      val mp3 = File(dir, "sample.mp3")
      // Construct an MP3 with an existing ID3v2.3 COMM frame + fake MPEG frame payload
      val commPayload = byteArrayOf(0x00, 'e'.code.toByte(), 'n'.code.toByte(), 'g'.code.toByte(), 0x00) +
        "keep_me".toByteArray(StandardCharsets.ISO_8859_1)
      val initFrames = ByteArrayOutputStream().apply {
        write("COMM".toByteArray(StandardCharsets.ISO_8859_1))
        write(byteArrayOf(0, 0, 0, commPayload.size.toByte()))
        write(byteArrayOf(0, 0))
        write(commPayload)
      }.toByteArray()
      val tagLen = initFrames.size
      val fakeAudio = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64.toByte(), 0x12, 0x34, 0x56, 0x78)
      mp3.writeBytes(
        byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 0x03, 0x00, 0x00) +
          byteArrayOf(
            ((tagLen ushr 21) and 0x7F).toByte(),
            ((tagLen ushr 14) and 0x7F).toByte(),
            ((tagLen ushr 7) and 0x7F).toByte(),
            (tagLen and 0x7F).toByte(),
          ) +
          initFrames +
          fakeAudio,
      )

      val ok = LocalAudioTagEditor.writeId3v2Tags(
        file = mp3,
        title = "晴天",
        artist = "周杰伦",
        album = "叶惠美",
        lyric = "[00:28.00]故事的小黄花",
      )
      assertTrue(ok)
      val raw = mp3.readBytes()
      val parsed = LocalAudioTagEditor.readId3v2Tags(raw)!!
      assertEquals("晴天", parsed.title)
      assertEquals("周杰伦", parsed.artist)
      assertEquals("叶惠美", parsed.album)
      assertEquals("[00:28.00]故事的小黄花", parsed.lyric)

      // Check COMM preserved and audio tail preserved verbatim
      val rawAsAscii = String(raw, StandardCharsets.ISO_8859_1)
      assertTrue(rawAsAscii.contains("COMM"))
      assertTrue(rawAsAscii.contains("keep_me"))
      assertArrayEquals(fakeAudio, raw.copyOfRange(raw.size - fakeAudio.size, raw.size))
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun localAudioTagEditor_flacVorbisWriteReadPreservesStreamInfoAndAudio() {
    val dir = Files.createTempDirectory("xmusic_flac_test").toFile()
    try {
      val flac = File(dir, "sample.flac")
      val streamInfo = ByteArray(34) { (it + 1).toByte() }
      val fakeFlacAudio = byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x69, 0x01, 0x42)
      flac.writeBytes(
        "fLaC".toByteArray(StandardCharsets.US_ASCII) +
          byteArrayOf(0x80.toByte(), 0x00, 0x00, 34) + // last block = true, type = 0, len = 34
          streamInfo +
          fakeFlacAudio,
      )

      val ok = LocalAudioTagEditor.writeFlacVorbisTags(
        file = flac,
        title = "稻香",
        artist = "周杰伦",
        album = "魔杰座",
        lyric = "[00:10.00]对这个世界如果你有太多的抱怨",
      )
      assertTrue(ok)
      val raw = flac.readBytes()
      val parsed = LocalAudioTagEditor.readFlacVorbisTags(raw)!!
      assertEquals("稻香", parsed.title)
      assertEquals("周杰伦", parsed.artist)
      assertEquals("魔杰座", parsed.album)
      assertEquals("[00:10.00]对这个世界如果你有太多的抱怨", parsed.lyric)

      // STREAMINFO must still be immediately after fLaC and audio tail untouched
      assertArrayEquals(streamInfo, raw.copyOfRange(8, 8 + 34))
      assertArrayEquals(fakeFlacAudio, raw.copyOfRange(raw.size - fakeFlacAudio.size, raw.size))
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun filenameParseDownloadSanitizeAndCacheSettingsWork() {
    val p1 = LocalAudioTagEditor.parseFilename("Mojito - 周杰伦.mp3", artistFirst = false)
    assertEquals("Mojito", p1.first)
    assertEquals("周杰伦", p1.second)

    val p2 = LocalAudioTagEditor.parseFilename("周杰伦 - 晴天.flac", artistFirst = true)
    assertEquals("晴天", p2.first)
    assertEquals("周杰伦", p2.second)

    assertEquals("Song _ Live _ Test_", TrackDownloadManager.sanitizeFileName("Song / Live : Test?"))
    assertEquals("flac", TrackDownloadManager.resolveAudioExtension("flac", "https://cdn.example.com/a.bin", "audio/flac"))
    assertEquals("1.5 MB", CacheManagerRepository.formatBytes((1.5 * 1024 * 1024).toLong()))

    val raw = JSONObject().put("player.cacheSize", "2048").toString()
    val parsed = SettingsRepository.parseSettingsJson(raw)
    assertEquals(2048, parsed.cacheMaxSizeMb)
    val merged = JSONObject(SettingsRepository.mergeSettingsJson(raw, parsed.copy(cacheMaxSizeMb = 4096)))
    assertEquals("4096", merged.getString("player.cacheSize"))
  }

  @Test
  fun isWithinDirectory_guardsDownloadDeletionScope() {
    val baseDir = Files.createTempDirectory("xmusic_dl_guard").toFile()
    try {
      val rootDir = File(baseDir, "XmusicDownloads").apply { mkdirs() }
      val childFile = File(rootDir, "track_1.flac")
      val nestedDir = File(rootDir, "nested").apply { mkdirs() }
      val nestedFile = File(nestedDir, "track_2.mp3")
      val siblingDir = File(baseDir, "XmusicDownloads2").apply { mkdirs() }
      val siblingFile = File(siblingDir, "other.mp3")
      val traversalFile = File(rootDir, "../XmusicDownloads2/other.mp3")
      val parentEscape = File(rootDir, "../outside.mp3")

      assertTrue(TrackDownloadManager.isWithinDirectory(childFile, rootDir))
      assertTrue(TrackDownloadManager.isWithinDirectory(nestedFile, rootDir))
      assertFalse(TrackDownloadManager.isWithinDirectory(rootDir, rootDir))
      assertFalse(TrackDownloadManager.isWithinDirectory(siblingFile, rootDir))
      assertFalse(TrackDownloadManager.isWithinDirectory(traversalFile, rootDir))
      assertFalse(TrackDownloadManager.isWithinDirectory(parentEscape, rootDir))
    } finally {
      baseDir.deleteRecursively()
    }
  }

  @Test
  fun publicDownloadPathAndLocalScanExclusionWorkCorrectly() {
    assertEquals("Download/Xmusic", TrackDownloadManager.resolveDisplayDownloadPath())
    assertEquals("audio/flac", TrackDownloadManager.resolveAudioMimeType("flac"))
    assertEquals("audio/mpeg", TrackDownloadManager.resolveAudioMimeType("mp3"))
    assertEquals("audio/mp4", TrackDownloadManager.resolveAudioMimeType("m4a"))
    assertEquals("audio/ogg", TrackDownloadManager.resolveAudioMimeType("ogg"))
    assertEquals("audio/wav", TrackDownloadManager.resolveAudioMimeType("wav"))

    val dlDir = "/storage/emulated/0/Download/Xmusic"
    assertTrue(LocalMusicRepository.isExcludedDownloadPath("/storage/emulated/0/Download/Xmusic", dlDir))
    assertTrue(LocalMusicRepository.isExcludedDownloadPath("/storage/emulated/0/Download/Xmusic/song.flac", dlDir))
    assertTrue(LocalMusicRepository.isExcludedDownloadPath("/storage/emulated/0/Download/Xmusic/sub/song.mp3", dlDir))
    assertTrue(LocalMusicRepository.isExcludedDownloadPath("/sdcard/Download/Xmusic/song.mp3", dlDir))
    assertTrue(LocalMusicRepository.isExcludedDownloadPath("Download/Xmusic/", dlDir))
    assertTrue(LocalMusicRepository.isExcludedDownloadPath("Download/Xmusic", dlDir))
    assertTrue(LocalMusicRepository.isExcludedDownloadPath("download/xmusic/nested/", dlDir))
    assertTrue(LocalMusicRepository.isExcludedDownloadPath("primary:Download/Xmusic/track.mp3", dlDir))

    assertFalse(LocalMusicRepository.isExcludedDownloadPath("/storage/emulated/0/Download/other.mp3", dlDir))
    assertFalse(LocalMusicRepository.isExcludedDownloadPath("/storage/emulated/0/Download/Xmusic2/song.mp3", dlDir))
    assertFalse(LocalMusicRepository.isExcludedDownloadPath("/storage/emulated/0/Music/Xmusic/song.mp3", dlDir))
    assertFalse(LocalMusicRepository.isExcludedDownloadPath("Music/Xmusic/", dlDir))
    assertFalse(LocalMusicRepository.isExcludedDownloadPath("primary:Download/Other/song.mp3", dlDir))
  }
}
