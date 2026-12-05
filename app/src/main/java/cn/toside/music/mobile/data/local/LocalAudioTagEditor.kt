package cn.toside.music.mobile.data.local

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale

data class AudioTagData(
  val title: String = "",
  val artist: String = "",
  val album: String = "",
  val durationSec: Double = 0.0,
  val lyric: String = "",
  val ext: String = "",
)

data class TagWriteResult(
  val fileUpdated: Boolean,
  val message: String,
)

/**
 * Pure-Kotlin audio tag reader/writer supporting MP3 (ID3v2.3/v2.4) and FLAC (VorbisComment),
 * combined with Android [MediaMetadataRetriever] for universal metadata extraction.
 */
object LocalAudioTagEditor {

  private val MANAGED_ID3_FRAMES = setOf("TIT2", "TPE1", "TALB", "USLT")
  private val MANAGED_VORBIS_KEYS = setOf("TITLE", "ARTIST", "ALBUM", "LYRICS", "UNSYNCEDLYRICS")

  fun parseFilename(fileName: String, artistFirst: Boolean): Pair<String, String> {
    val base = fileName.substringBeforeLast('.').trim()
    val sepIdx = base.indexOf(" - ")
    val rawParts = if (sepIdx >= 0) {
      base.substring(0, sepIdx).trim() to base.substring(sepIdx + 3).trim()
    } else {
      val dashIdx = base.indexOf('-')
      if (dashIdx > 0 && dashIdx < base.length - 1) {
        base.substring(0, dashIdx).trim() to base.substring(dashIdx + 1).trim()
      } else {
        return base to ""
      }
    }
    return if (artistFirst) {
      rawParts.second to rawParts.first
    } else {
      rawParts.first to rawParts.second
    }
  }

  fun readMetadata(context: Context, pathOrUri: String): AudioTagData {
    val ext = extractExtension(pathOrUri)
    var title = ""
    var artist = ""
    var album = ""
    var durationSec = 0.0

    val mmr = MediaMetadataRetriever()
    try {
      if (pathOrUri.startsWith("content://")) {
        mmr.setDataSource(context, Uri.parse(pathOrUri))
      } else {
        val cleanPath = pathOrUri.removePrefix("file://")
        mmr.setDataSource(cleanPath)
      }
      title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty().trim()
      artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().trim()
      album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty().trim()
      val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
      if (durMs > 0L) durationSec = durMs / 1000.0
    } catch (_: Exception) {
    } finally {
      try {
        mmr.release()
      } catch (_: Exception) {
      }
    }

    var lyric = ""
    if (!pathOrUri.startsWith("content://")) {
      val file = File(pathOrUri.removePrefix("file://"))
      if (file.isFile && file.canRead()) {
        val embedded = readEmbeddedTagsFromFile(file)
        if (embedded != null) {
          if (title.isBlank()) title = embedded.title
          if (artist.isBlank()) artist = embedded.artist
          if (album.isBlank()) album = embedded.album
          if (lyric.isBlank()) lyric = embedded.lyric
        }
        if (lyric.isBlank()) {
          val siblingLrc = File(file.parentFile, "${file.nameWithoutExtension}.lrc")
          if (siblingLrc.isFile && siblingLrc.canRead() && siblingLrc.length() <= 512_000L) {
            lyric = try {
              siblingLrc.readText(StandardCharsets.UTF_8)
            } catch (_: Exception) {
              ""
            }
          }
        }
      }
    }

    if (title.isBlank()) {
      val fallbackName = pathOrUri.substringAfterLast('/').substringAfterLast('\\')
      val parsed = parseFilename(fallbackName, artistFirst = false)
      title = parsed.first.ifBlank { fallbackName.substringBeforeLast('.') }
      if (artist.isBlank() && parsed.second.isNotBlank()) {
        artist = parsed.second
      }
    }

    return AudioTagData(
      title = title,
      artist = artist,
      album = album,
      durationSec = durationSec,
      lyric = lyric,
      ext = ext,
    )
  }

  fun readEmbeddedArtwork(context: Context, pathOrUri: String): ByteArray? {
    val mmr = MediaMetadataRetriever()
    return try {
      if (pathOrUri.startsWith("content://")) {
        mmr.setDataSource(context, Uri.parse(pathOrUri))
      } else {
        mmr.setDataSource(pathOrUri.removePrefix("file://"))
      }
      mmr.embeddedPicture
    } catch (_: Exception) {
      null
    } finally {
      try {
        mmr.release()
      } catch (_: Exception) {
      }
    }
  }

  fun readEmbeddedTagsFromFile(file: File): AudioTagData? {
    if (!file.isFile || !file.canRead()) return null
    val ext = file.extension.lowercase(Locale.ROOT)
    return try {
      val bytes = readHeaderBytes(file, maxBytes = 2 * 1024 * 1024)
      when (ext) {
        "mp3" -> readId3v2Tags(bytes)?.copy(ext = ext)
        "flac" -> readFlacVorbisTags(bytes)?.copy(ext = ext)
        else -> {
          readId3v2Tags(bytes)?.copy(ext = ext) ?: readFlacVorbisTags(bytes)?.copy(ext = ext)
        }
      }
    } catch (_: Exception) {
      null
    }
  }

  fun writeTags(
    filePath: String,
    title: String,
    artist: String,
    album: String,
    lyric: String,
  ): TagWriteResult {
    if (filePath.startsWith("content://")) {
      return TagWriteResult(false, "content URI is read-only")
    }
    val file = File(filePath.removePrefix("file://"))
    if (!file.isFile || !file.canWrite()) {
      return TagWriteResult(false, "file not writable")
    }
    val ext = file.extension.lowercase(Locale.ROOT)
    val ok = when (ext) {
      "mp3" -> writeId3v2Tags(file, title, artist, album, lyric)
      "flac" -> writeFlacVorbisTags(file, title, artist, album, lyric)
      else -> false
    }
    if (lyric.isNotBlank() && file.parentFile?.canWrite() == true) {
      try {
        File(file.parentFile, "${file.nameWithoutExtension}.lrc").writeText(lyric, StandardCharsets.UTF_8)
      } catch (_: Exception) {
      }
    }
    return TagWriteResult(
      fileUpdated = ok,
      message = if (ok) "updated" else "metadata updated only",
    )
  }

  internal fun readId3v2Tags(bytes: ByteArray): AudioTagData? {
    if (bytes.size < 10) return null
    if (bytes[0] != 'I'.code.toByte() || bytes[1] != 'D'.code.toByte() || bytes[2] != '3'.code.toByte()) {
      return null
    }
    val major = bytes[3].toInt() and 0xFF
    if (major < 3 || major > 4) return null
    val flags = bytes[5].toInt() and 0xFF
    val tagSize = decodeSyncSafeInt(bytes, 6)
    val tagEnd = minOf(bytes.size, 10 + tagSize)
    var offset = 10
    if ((flags and 0x40) != 0 && offset + 4 <= tagEnd) {
      val extSize = if (major == 4) decodeSyncSafeInt(bytes, offset) else decodeBigEndianInt(bytes, offset)
      offset += extSize.coerceAtLeast(0)
    }

    var title = ""
    var artist = ""
    var album = ""
    var lyric = ""

    while (offset + 10 <= tagEnd) {
      if (bytes[offset] == 0.toByte()) break
      val frameId = String(bytes, offset, 4, StandardCharsets.ISO_8859_1)
      if (!isValidFrameId(frameId)) break
      val frameSize = if (major == 4) {
        decodeSyncSafeInt(bytes, offset + 4)
      } else {
        decodeBigEndianInt(bytes, offset + 4)
      }
      if (frameSize <= 0 || offset + 10 + frameSize > tagEnd) break
      val payloadStart = offset + 10
      when (frameId) {
        "TIT2" -> title = decodeId3TextPayload(bytes, payloadStart, frameSize)
        "TPE1" -> artist = decodeId3TextPayload(bytes, payloadStart, frameSize)
        "TALB" -> album = decodeId3TextPayload(bytes, payloadStart, frameSize)
        "USLT" -> lyric = decodeId3UsltPayload(bytes, payloadStart, frameSize)
      }
      offset += 10 + frameSize
    }
    return AudioTagData(title = title, artist = artist, album = album, lyric = lyric, ext = "mp3")
  }

  internal fun writeId3v2Tags(
    file: File,
    title: String,
    artist: String,
    album: String,
    lyric: String,
  ): Boolean {
    if (!file.isFile) return false
    return try {
      val allBytes = file.readBytes()
      val preservedFrames = ArrayList<Pair<String, ByteArray>>()
      var audioStart = 0

      if (allBytes.size >= 10 &&
        allBytes[0] == 'I'.code.toByte() &&
        allBytes[1] == 'D'.code.toByte() &&
        allBytes[2] == '3'.code.toByte()
      ) {
        val major = allBytes[3].toInt() and 0xFF
        val flags = allBytes[5].toInt() and 0xFF
        val tagSize = decodeSyncSafeInt(allBytes, 6)
        audioStart = minOf(allBytes.size, 10 + tagSize)
        if (major in 3..4) {
          var offset = 10
          if ((flags and 0x40) != 0 && offset + 4 <= audioStart) {
            val extSize = if (major == 4) decodeSyncSafeInt(allBytes, offset) else decodeBigEndianInt(allBytes, offset)
            offset += extSize.coerceAtLeast(0)
          }
          while (offset + 10 <= audioStart) {
            if (allBytes[offset] == 0.toByte()) break
            val frameId = String(allBytes, offset, 4, StandardCharsets.ISO_8859_1)
            if (!isValidFrameId(frameId)) break
            val frameSize = if (major == 4) {
              decodeSyncSafeInt(allBytes, offset + 4)
            } else {
              decodeBigEndianInt(allBytes, offset + 4)
            }
            if (frameSize <= 0 || offset + 10 + frameSize > audioStart) break
            if (frameId !in MANAGED_ID3_FRAMES) {
              preservedFrames.add(frameId to allBytes.copyOfRange(offset + 10, offset + 10 + frameSize))
            }
            offset += 10 + frameSize
          }
        }
      }

      val framesOut = ByteArrayOutputStream()
      if (title.isNotEmpty()) writeId3TextFrame(framesOut, "TIT2", title)
      if (artist.isNotEmpty()) writeId3TextFrame(framesOut, "TPE1", artist)
      if (album.isNotEmpty()) writeId3TextFrame(framesOut, "TALB", album)
      if (lyric.isNotEmpty()) writeId3UsltFrame(framesOut, lyric)
      for ((frameId, payload) in preservedFrames) {
        framesOut.write(frameId.toByteArray(StandardCharsets.ISO_8859_1))
        writeBigEndianInt(framesOut, payload.size)
        framesOut.write(0)
        framesOut.write(0)
        framesOut.write(payload)
      }

      val framesBytes = framesOut.toByteArray()
      val tmp = File(file.parentFile, "${file.name}.tagtmp")
      FileOutputStream(tmp).use { fos ->
        fos.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 0x03, 0x00, 0x00))
        fos.write(encodeSyncSafeInt(framesBytes.size))
        fos.write(framesBytes)
        if (audioStart < allBytes.size) {
          fos.write(allBytes, audioStart, allBytes.size - audioStart)
        }
        fos.flush()
      }
      replaceFileAtomic(tmp, file)
    } catch (_: Exception) {
      false
    }
  }

  internal fun readFlacVorbisTags(bytes: ByteArray): AudioTagData? {
    if (bytes.size < 8) return null
    if (bytes[0] != 'f'.code.toByte() || bytes[1] != 'L'.code.toByte() ||
      bytes[2] != 'a'.code.toByte() || bytes[3] != 'C'.code.toByte()
    ) {
      return null
    }
    var offset = 4
    var title = ""
    var artist = ""
    var album = ""
    var lyric = ""

    while (offset + 4 <= bytes.size) {
      val header = bytes[offset].toInt() and 0xFF
      val isLast = (header and 0x80) != 0
      val blockType = header and 0x7F
      val blockLen = ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
        (bytes[offset + 3].toInt() and 0xFF)
      val blockStart = offset + 4
      if (blockLen < 0 || blockStart + blockLen > bytes.size) break
      if (blockType == 4) {
        val comments = parseVorbisComments(bytes, blockStart, blockLen)
        for ((k, v) in comments) {
          when (k.uppercase(Locale.ROOT)) {
            "TITLE" -> title = v
            "ARTIST" -> artist = v
            "ALBUM" -> album = v
            "LYRICS", "UNSYNCEDLYRICS" -> if (lyric.isBlank()) lyric = v
          }
        }
        break
      }
      offset = blockStart + blockLen
      if (isLast) break
    }
    return AudioTagData(title = title, artist = artist, album = album, lyric = lyric, ext = "flac")
  }

  internal fun writeFlacVorbisTags(
    file: File,
    title: String,
    artist: String,
    album: String,
    lyric: String,
  ): Boolean {
    if (!file.isFile) return false
    return try {
      val allBytes = file.readBytes()
      if (allBytes.size < 8 ||
        allBytes[0] != 'f'.code.toByte() || allBytes[1] != 'L'.code.toByte() ||
        allBytes[2] != 'a'.code.toByte() || allBytes[3] != 'C'.code.toByte()
      ) {
        return false
      }

      data class MetaBlock(val type: Int, val data: ByteArray)
      val preservedBlocks = ArrayList<MetaBlock>()
      var vendor = "Xmusic"
      val preservedComments = ArrayList<Pair<String, String>>()

      var offset = 4
      var audioStart = allBytes.size
      while (offset + 4 <= allBytes.size) {
        val header = allBytes[offset].toInt() and 0xFF
        val isLast = (header and 0x80) != 0
        val blockType = header and 0x7F
        val blockLen = ((allBytes[offset + 1].toInt() and 0xFF) shl 16) or
          ((allBytes[offset + 2].toInt() and 0xFF) shl 8) or
          (allBytes[offset + 3].toInt() and 0xFF)
        val blockStart = offset + 4
        if (blockLen < 0 || blockStart + blockLen > allBytes.size) return false
        if (blockType == 4) {
          val parsed = parseVorbisBlockWithVendor(allBytes, blockStart, blockLen)
          if (parsed.first.isNotBlank()) vendor = parsed.first
          for ((k, v) in parsed.second) {
            if (k.uppercase(Locale.ROOT) !in MANAGED_VORBIS_KEYS) {
              preservedComments.add(k to v)
            }
          }
        } else if (blockType != 1) { // skip padding; keep STREAMINFO, PICTURE, etc.
          preservedBlocks.add(MetaBlock(blockType, allBytes.copyOfRange(blockStart, blockStart + blockLen)))
        }
        offset = blockStart + blockLen
        if (isLast) {
          audioStart = offset
          break
        }
      }

      val newComments = ArrayList<Pair<String, String>>()
      if (title.isNotEmpty()) newComments.add("TITLE" to title)
      if (artist.isNotEmpty()) newComments.add("ARTIST" to artist)
      if (album.isNotEmpty()) newComments.add("ALBUM" to album)
      if (lyric.isNotEmpty()) newComments.add("LYRICS" to lyric)
      newComments.addAll(preservedComments)

      val vorbisPayload = encodeVorbisCommentBlock(vendor, newComments)
      val outBlocks = ArrayList<MetaBlock>(preservedBlocks.size + 1)
      if (preservedBlocks.isNotEmpty()) {
        outBlocks.add(preservedBlocks.first())
        outBlocks.add(MetaBlock(4, vorbisPayload))
        for (i in 1 until preservedBlocks.size) {
          outBlocks.add(preservedBlocks[i])
        }
      } else {
        outBlocks.add(MetaBlock(4, vorbisPayload))
      }

      val tmp = File(file.parentFile, "${file.name}.tagtmp")
      FileOutputStream(tmp).use { fos ->
        fos.write("fLaC".toByteArray(StandardCharsets.US_ASCII))
        for (i in outBlocks.indices) {
          val block = outBlocks[i]
          val isLast = i == outBlocks.lastIndex
          val hdr = ((if (isLast) 0x80 else 0) or (block.type and 0x7F)).toByte()
          val len = block.data.size
          fos.write(hdr.toInt())
          fos.write((len ushr 16) and 0xFF)
          fos.write((len ushr 8) and 0xFF)
          fos.write(len and 0xFF)
          fos.write(block.data)
        }
        if (audioStart < allBytes.size) {
          fos.write(allBytes, audioStart, allBytes.size - audioStart)
        }
        fos.flush()
      }
      replaceFileAtomic(tmp, file)
    } catch (_: Exception) {
      false
    }
  }

  private fun parseVorbisComments(bytes: ByteArray, start: Int, len: Int): List<Pair<String, String>> {
    return parseVorbisBlockWithVendor(bytes, start, len).second
  }

  private fun parseVorbisBlockWithVendor(
    bytes: ByteArray,
    start: Int,
    len: Int,
  ): Pair<String, List<Pair<String, String>>> {
    val end = start + len
    if (start + 4 > end) return "" to emptyList()
    var pos = start
    val vendorLen = decodeLittleEndianInt(bytes, pos).coerceAtLeast(0)
    pos += 4
    if (pos + vendorLen + 4 > end) return "" to emptyList()
    val vendor = String(bytes, pos, vendorLen, StandardCharsets.UTF_8)
    pos += vendorLen
    val count = decodeLittleEndianInt(bytes, pos).coerceIn(0, 1024)
    pos += 4
    val out = ArrayList<Pair<String, String>>(count)
    for (i in 0 until count) {
      if (pos + 4 > end) break
      val entryLen = decodeLittleEndianInt(bytes, pos)
      pos += 4
      if (entryLen < 0 || pos + entryLen > end) break
      val entry = String(bytes, pos, entryLen, StandardCharsets.UTF_8)
      pos += entryLen
      val eq = entry.indexOf('=')
      if (eq > 0) {
        out.add(entry.substring(0, eq) to entry.substring(eq + 1))
      }
    }
    return vendor to out
  }

  private fun encodeVorbisCommentBlock(vendor: String, comments: List<Pair<String, String>>): ByteArray {
    val out = ByteArrayOutputStream()
    val vendorBytes = vendor.toByteArray(StandardCharsets.UTF_8)
    writeLittleEndianInt(out, vendorBytes.size)
    out.write(vendorBytes)
    writeLittleEndianInt(out, comments.size)
    for ((k, v) in comments) {
      val entryBytes = "$k=$v".toByteArray(StandardCharsets.UTF_8)
      writeLittleEndianInt(out, entryBytes.size)
      out.write(entryBytes)
    }
    return out.toByteArray()
  }

  private fun writeId3TextFrame(out: ByteArrayOutputStream, frameId: String, text: String) {
    val textBytes = text.toByteArray(Charsets.UTF_16LE)
    val payloadSize = 1 + 2 + textBytes.size
    out.write(frameId.toByteArray(StandardCharsets.ISO_8859_1))
    writeBigEndianInt(out, payloadSize)
    out.write(0)
    out.write(0)
    out.write(0x01) // UTF-16 with BOM
    out.write(0xFF)
    out.write(0xFE)
    out.write(textBytes)
  }

  private fun writeId3UsltFrame(out: ByteArrayOutputStream, lyric: String) {
    val lyricBytes = lyric.toByteArray(Charsets.UTF_16LE)
    val payloadSize = 1 + 3 + 2 + 2 + lyricBytes.size
    out.write("USLT".toByteArray(StandardCharsets.ISO_8859_1))
    writeBigEndianInt(out, payloadSize)
    out.write(0)
    out.write(0)
    out.write(0x01) // UTF-16 with BOM
    out.write("eng".toByteArray(StandardCharsets.ISO_8859_1))
    out.write(0x00) // empty description (UTF-16 null terminator)
    out.write(0x00)
    out.write(0xFF) // lyrics UTF-16LE BOM
    out.write(0xFE)
    out.write(lyricBytes)
  }

  private fun decodeId3TextPayload(bytes: ByteArray, start: Int, len: Int): String {
    if (len <= 1) return ""
    val encoding = bytes[start].toInt() and 0xFF
    return decodeId3String(bytes, start + 1, len - 1, encoding)
      .trimEnd('\u0000')
      .trim()
  }

  private fun decodeId3UsltPayload(bytes: ByteArray, start: Int, len: Int): String {
    if (len <= 4) return ""
    val encoding = bytes[start].toInt() and 0xFF
    var pos = start + 4 // skip encoding + 3-byte lang
    val end = start + len
    if (encoding == 1 || encoding == 2) {
      while (pos + 1 < end) {
        if (bytes[pos] == 0.toByte() && bytes[pos + 1] == 0.toByte()) {
          pos += 2
          break
        }
        pos += 2
      }
    } else {
      while (pos < end) {
        if (bytes[pos] == 0.toByte()) {
          pos += 1
          break
        }
        pos++
      }
    }
    if (pos >= end) return ""
    return decodeId3String(bytes, pos, end - pos, encoding)
      .trimEnd('\u0000')
      .trim()
  }

  private fun decodeId3String(bytes: ByteArray, start: Int, len: Int, encoding: Int): String {
    if (len <= 0) return ""
    return when (encoding) {
      0 -> String(bytes, start, len, StandardCharsets.ISO_8859_1)
      1 -> {
        if (len >= 2 && bytes[start] == 0xFF.toByte() && bytes[start + 1] == 0xFE.toByte()) {
          String(bytes, start + 2, len - 2, Charsets.UTF_16LE)
        } else if (len >= 2 && bytes[start] == 0xFE.toByte() && bytes[start + 1] == 0xFF.toByte()) {
          String(bytes, start + 2, len - 2, Charsets.UTF_16BE)
        } else {
          String(bytes, start, len, Charsets.UTF_16LE)
        }
      }
      2 -> String(bytes, start, len, Charset.forName("UTF-16BE"))
      3 -> String(bytes, start, len, StandardCharsets.UTF_8)
      else -> String(bytes, start, len, StandardCharsets.UTF_8)
    }
  }

  private fun readHeaderBytes(file: File, maxBytes: Int): ByteArray {
    val toRead = minOf(file.length(), maxBytes.toLong()).toInt()
    if (toRead <= 0) return ByteArray(0)
    val buf = ByteArray(toRead)
    RandomAccessFile(file, "r").use { raf ->
      raf.readFully(buf)
    }
    return buf
  }

  private fun replaceFileAtomic(tmp: File, target: File): Boolean {
    if (target.exists() && !target.delete()) {
      // Fall back to direct overwrite if delete blocked
      return try {
        tmp.copyTo(target, overwrite = true)
        tmp.delete()
        true
      } catch (_: Exception) {
        tmp.delete()
        false
      }
    }
    return if (tmp.renameTo(target)) {
      true
    } else {
      try {
        tmp.copyTo(target, overwrite = true)
        tmp.delete()
        true
      } catch (_: Exception) {
        tmp.delete()
        false
      }
    }
  }

  private fun isValidFrameId(id: String): Boolean {
    if (id.length != 4) return false
    return id.all { (it in 'A'..'Z') || (it in '0'..'9') }
  }

  private fun decodeSyncSafeInt(b: ByteArray, offset: Int): Int {
    return ((b[offset].toInt() and 0x7F) shl 21) or
      ((b[offset + 1].toInt() and 0x7F) shl 14) or
      ((b[offset + 2].toInt() and 0x7F) shl 7) or
      (b[offset + 3].toInt() and 0x7F)
  }

  private fun encodeSyncSafeInt(value: Int): ByteArray {
    return byteArrayOf(
      ((value ushr 21) and 0x7F).toByte(),
      ((value ushr 14) and 0x7F).toByte(),
      ((value ushr 7) and 0x7F).toByte(),
      (value and 0x7F).toByte(),
    )
  }

  private fun decodeBigEndianInt(b: ByteArray, offset: Int): Int {
    return ((b[offset].toInt() and 0xFF) shl 24) or
      ((b[offset + 1].toInt() and 0xFF) shl 16) or
      ((b[offset + 2].toInt() and 0xFF) shl 8) or
      (b[offset + 3].toInt() and 0xFF)
  }

  private fun writeBigEndianInt(out: ByteArrayOutputStream, v: Int) {
    out.write((v ushr 24) and 0xFF)
    out.write((v ushr 16) and 0xFF)
    out.write((v ushr 8) and 0xFF)
    out.write(v and 0xFF)
  }

  private fun decodeLittleEndianInt(b: ByteArray, offset: Int): Int {
    return (b[offset].toInt() and 0xFF) or
      ((b[offset + 1].toInt() and 0xFF) shl 8) or
      ((b[offset + 2].toInt() and 0xFF) shl 16) or
      ((b[offset + 3].toInt() and 0xFF) shl 24)
  }

  private fun writeLittleEndianInt(out: ByteArrayOutputStream, v: Int) {
    out.write(v and 0xFF)
    out.write((v ushr 8) and 0xFF)
    out.write((v ushr 16) and 0xFF)
    out.write((v ushr 24) and 0xFF)
  }

  internal fun extractExtension(pathOrUri: String): String {
    val clean = pathOrUri.substringBefore('?').substringAfterLast('/').substringAfterLast('\\')
    return clean.substringAfterLast('.', "").lowercase(Locale.ROOT)
  }
}
