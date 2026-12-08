package cn.toside.music.mobile

import cn.toside.music.mobile.data.backup.BackupRepository
import cn.toside.music.mobile.data.local.LocalAudioTagEditor
import cn.toside.music.mobile.data.storage.SettingsRepository
import cn.toside.music.mobile.storage.XmusicStorageEngine
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets

class Batch1P0FixesUnitTest {

  private fun encodeSyncSafe(v: Int): ByteArray = byteArrayOf(
    ((v ushr 21) and 0x7F).toByte(),
    ((v ushr 14) and 0x7F).toByte(),
    ((v ushr 7) and 0x7F).toByte(),
    (v and 0x7F).toByte(),
  )

  private fun encodeBigEndian(v: Int): ByteArray = byteArrayOf(
    ((v ushr 24) and 0xFF).toByte(),
    ((v ushr 16) and 0xFF).toByte(),
    ((v ushr 8) and 0xFF).toByte(),
    (v and 0xFF).toByte(),
  )

  private fun buildId3Frame(id: String, payload: ByteArray, major: Int, f0: Int = 0, f1: Int = 0): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(id.toByteArray(StandardCharsets.ISO_8859_1))
    out.write(if (major == 4) encodeSyncSafe(payload.size) else encodeBigEndian(payload.size))
    out.write(f0)
    out.write(f1)
    out.write(payload)
    return out.toByteArray()
  }

  @Test
  fun id3v23ExtendedHeaderPreservesApicAndReadsWritesCleanly() {
    val tmp = File.createTempFile("xmusic_id3v23_ext_", ".mp3")
    try {
      val audioPayload = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00, 0x11, 0x22, 0x33, 0x44)
      val apicPayload = byteArrayOf(0x00, 'i'.code.toByte(), 'm'.code.toByte(), 'g'.code.toByte(), 0x00, 0x03, 0x00, 0x55, 0x66)
      val origTitlePayload = byteArrayOf(0x03) + "OldTitle".toByteArray(StandardCharsets.UTF_8)

      // ID3v2.3 extended header: 4-byte size (6) + 6 bytes body (excludes the 4 size bytes!)
      val body = ByteArrayOutputStream().apply {
        write(encodeBigEndian(6))
        write(ByteArray(6) { 0 })
        write(buildId3Frame("TIT2", origTitlePayload, major = 3))
        write(buildId3Frame("APIC", apicPayload, major = 3))
      }.toByteArray()

      val raw = ByteArrayOutputStream().apply {
        write("ID3".toByteArray(StandardCharsets.ISO_8859_1))
        write(byteArrayOf(0x03, 0x00, 0x40)) // v2.3 with extended header flag
        write(encodeSyncSafe(body.size))
        write(body)
        write(audioPayload)
      }.toByteArray()
      tmp.writeBytes(raw)

      val readBefore = LocalAudioTagEditor.readId3v2Tags(raw)
      assertNotNull(readBefore)
      assertEquals("OldTitle", readBefore!!.title)

      val ok = LocalAudioTagEditor.writeId3v2Tags(tmp, "NewTitle", "SingerA", "AlbumA", "[00:01.00]Line")
      assertTrue(ok)

      val rewritten = tmp.readBytes()
      assertEquals(3, rewritten[3].toInt() and 0xFF)
      val readAfter = LocalAudioTagEditor.readId3v2Tags(rewritten)
      assertNotNull(readAfter)
      assertEquals("NewTitle", readAfter!!.title)
      assertEquals("SingerA", readAfter.artist)
      assertEquals("AlbumA", readAfter.album)
      assertEquals("[00:01.00]Line", readAfter.lyric)
      assertTrue("APIC frame must be preserved", String(rewritten, StandardCharsets.ISO_8859_1).contains("APIC"))
      assertArrayEquals(audioPayload, rewritten.copyOfRange(rewritten.size - audioPayload.size, rewritten.size))
    } finally {
      tmp.delete()
    }
  }

  @Test
  fun id3v24WithFooterStripsFooterAndPreservesVersionAndAudioPayload() {
    val tmp = File.createTempFile("xmusic_id3v24_footer_", ".mp3")
    try {
      val audioPayload = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x50, 0x60, 0x70, 0x80.toByte())
      val tpe1Payload = byteArrayOf(0x03) + "Artist24".toByteArray(StandardCharsets.UTF_8)
      val customFrame = buildId3Frame("TDRC", byteArrayOf(0x03) + "2026".toByteArray(StandardCharsets.UTF_8), major = 4, f0 = 0x00, f1 = 0x00)
      val body = ByteArrayOutputStream().apply {
        write(buildId3Frame("TPE1", tpe1Payload, major = 4))
        write(customFrame)
      }.toByteArray()
      val footer = ByteArrayOutputStream().apply {
        write("3DI".toByteArray(StandardCharsets.ISO_8859_1))
        write(byteArrayOf(0x04, 0x00, 0x10))
        write(encodeSyncSafe(body.size))
      }.toByteArray()

      val raw = ByteArrayOutputStream().apply {
        write("ID3".toByteArray(StandardCharsets.ISO_8859_1))
        write(byteArrayOf(0x04, 0x00, 0x10)) // v2.4 + footer bit
        write(encodeSyncSafe(body.size))
        write(body)
        write(footer)
        write(audioPayload)
      }.toByteArray()
      tmp.writeBytes(raw)

      val ok = LocalAudioTagEditor.writeId3v2Tags(tmp, "Song24", "Artist24New", "Alb24", "")
      assertTrue(ok)

      val rewritten = tmp.readBytes()
      assertEquals("Must stay ID3v2.4", 4, rewritten[3].toInt() and 0xFF)
      val parsed = LocalAudioTagEditor.readId3v2Tags(rewritten)
      assertNotNull(parsed)
      assertEquals("Song24", parsed!!.title)
      assertEquals("Artist24New", parsed.artist)
      assertTrue("TDRC preserved", String(rewritten, StandardCharsets.ISO_8859_1).contains("TDRC"))
      assertFalse("3DI footer must be stripped before audio", String(rewritten, StandardCharsets.ISO_8859_1).contains("3DI"))
      assertArrayEquals(audioPayload, rewritten.copyOfRange(rewritten.size - audioPayload.size, rewritten.size))
    } finally {
      tmp.delete()
    }
  }

  @Test
  fun id3v22RefusesDestructiveRewrite() {
    val tmp = File.createTempFile("xmusic_id3v22_", ".mp3")
    try {
      val orig = ByteArrayOutputStream().apply {
        write("ID3".toByteArray(StandardCharsets.ISO_8859_1))
        write(byteArrayOf(0x02, 0x00, 0x00))
        write(encodeSyncSafe(6))
        write(ByteArray(6) { 0x41 })
        write(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x01, 0x02))
      }.toByteArray()
      tmp.writeBytes(orig)

      assertFalse(LocalAudioTagEditor.writeId3v2Tags(tmp, "T", "A", "B", ""))
      assertArrayEquals(orig, tmp.readBytes())
    } finally {
      tmp.delete()
    }
  }

  @Test
  fun flacMissingIsLastRefusesTruncationAndValidFlacStreamsIntact() {
    val truncated = File.createTempFile("xmusic_flac_bad_", ".flac")
    val valid = File.createTempFile("xmusic_flac_ok_", ".flac")
    try {
      // Malformed FLAC without isLast bit
      val badBytes = ByteArrayOutputStream().apply {
        write("fLaC".toByteArray(StandardCharsets.US_ASCII))
        write(byteArrayOf(0x00, 0x00, 0x00, 34)) // STREAMINFO, isLast = false
        write(ByteArray(34) { 0x11 })
      }.toByteArray()
      truncated.writeBytes(badBytes)
      assertFalse(LocalAudioTagEditor.writeFlacVorbisTags(truncated, "T", "A", "B", ""))
      assertArrayEquals(badBytes, truncated.readBytes())

      // Valid FLAC with STREAMINFO + PICTURE + audio payload
      val streamInfo = ByteArray(34) { 0x22 }
      val picture = ByteArray(12) { 0x33 }
      val audioPayload = byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x69, 0x18, 0x00, 0x7A)
      val goodBytes = ByteArrayOutputStream().apply {
        write("fLaC".toByteArray(StandardCharsets.US_ASCII))
        write(byteArrayOf(0x00, 0x00, 0x00, 34))
        write(streamInfo)
        write(byteArrayOf(0x86.toByte(), 0x00, 0x00, 12)) // isLast + PICTURE (type 6)
        write(picture)
        write(audioPayload)
      }.toByteArray()
      valid.writeBytes(goodBytes)

      assertTrue(LocalAudioTagEditor.writeFlacVorbisTags(valid, "FlacTitle", "FlacArtist", "FlacAlbum", "[00:02.00]Hi"))
      val outBytes = valid.readBytes()
      val parsed = LocalAudioTagEditor.readFlacVorbisTags(outBytes)
      assertNotNull(parsed)
      assertEquals("FlacTitle", parsed!!.title)
      assertEquals("FlacArtist", parsed.artist)
      assertEquals("FlacAlbum", parsed.album)
      assertEquals("[00:02.00]Hi", parsed.lyric)
      assertArrayEquals(audioPayload, outBytes.copyOfRange(outBytes.size - audioPayload.size, outBytes.size))
    } finally {
      truncated.delete()
      valid.delete()
    }
  }

  @Test
  fun storageStrictPlaylistParseThrowsOnMalformedJson() {
    try {
      XmusicStorageEngine.parsePlaylistJsonEntriesStrict("{not-an-array")
      fail("Expected JSONException on malformed playlist JSON")
    } catch (_: Exception) {
      // Expected: migration will keep legacy key instead of deleting it
    }
  }

  @Test
  fun backupPayloadAndSettingsParseSanity() {
    val emptyBackup = JSONObject("""{"type":"xmusic_all_v1","playList":{"defaultList":[],"loveList":[],"userList":[]}}""")
    val (def, love, users) = BackupRepository.parsePlaylistPayload(emptyBackup)
    assertTrue(def.isEmpty())
    assertTrue(love.isEmpty())
    assertTrue(users.isEmpty())

    val settings = SettingsRepository.parseSettingsJson("""{"player.playQuality":"flac","common.themeMode":"dark"}""")
    assertEquals("flac", settings.playQuality)
  }
}
