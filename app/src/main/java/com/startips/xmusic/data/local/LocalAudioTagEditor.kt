package com.startips.xmusic.data.local

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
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
  private const val MAX_METADATA_BYTES = 32 * 1024 * 1024
  internal const val MAX_SINGLE_TEXT_FRAME_BYTES = 2 * 1024 * 1024

  private data class PreservedId3Frame(
    val id: String,
    val flag0: Byte,
    val flag1: Byte,
    val payload: ByteArray,
  )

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

  internal fun queryContentDisplayName(context: Context, uri: Uri): String? {
    return try {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
          val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (idx >= 0) cursor.getString(idx)?.trim()?.takeIf { it.isNotEmpty() } else null
        } else {
          null
        }
      }
    } catch (_: Exception) {
      null
    }
  }

  fun readMetadata(context: Context, pathOrUri: String): AudioTagData {
    val contentDisplayName = if (pathOrUri.startsWith("content://")) {
      queryContentDisplayName(context, Uri.parse(pathOrUri))
    } else {
      null
    }
    var ext = extractExtension(pathOrUri).ifBlank {
      contentDisplayName?.let { extractExtension(it) }.orEmpty()
    }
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
    if (pathOrUri.startsWith("content://")) {
      val embedded = readEmbeddedTagsFromContentUri(context, Uri.parse(pathOrUri), ext)
      if (embedded != null) {
        if (title.isBlank()) title = embedded.title
        if (artist.isBlank()) artist = embedded.artist
        if (album.isBlank()) album = embedded.album
        if (lyric.isBlank()) lyric = embedded.lyric
        if (ext.isBlank() && embedded.ext.isNotBlank()) ext = embedded.ext
      }
    } else {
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
      val fallbackName = contentDisplayName?.takeIf { it.isNotBlank() }
        ?: pathOrUri.substringAfterLast('/').substringAfterLast('\\')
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

  private fun readExact(ins: InputStream, buf: ByteArray, offset: Int = 0, len: Int = buf.size): Int {
    var total = 0
    while (total < len) {
      val n = ins.read(buf, offset + total, len - total)
      if (n <= 0) break
      total += n
    }
    return total
  }

  private fun skipFully(ins: InputStream, count: Long, scratch: ByteArray): Boolean {
    var remaining = count
    while (remaining > 0L) {
      val skipped = ins.skip(remaining)
      if (skipped > 0L) {
        remaining -= skipped
      } else {
        val toRead = minOf(scratch.size.toLong(), remaining).toInt()
        val n = ins.read(scratch, 0, toRead)
        if (n <= 0) return false
        remaining -= n
      }
    }
    return true
  }

  private fun readId3v2FromFile(file: File): AudioTagData? {
    RandomAccessFile(file, "r").use { raf ->
      if (raf.length() < 10L) return null
      val hdr = ByteArray(10)
      raf.readFully(hdr)
      if (hdr[0] != 'I'.code.toByte() || hdr[1] != 'D'.code.toByte() || hdr[2] != '3'.code.toByte()) {
        return null
      }
      val major = hdr[3].toInt() and 0xFF
      if (major != 3 && major != 4) return null
      val flags = hdr[5].toInt() and 0xFF
      val tagSize = decodeSyncSafeInt(hdr, 6)
      if (tagSize <= 0 || tagSize > MAX_METADATA_BYTES) return null
      val tagEnd = minOf(raf.length(), 10L + tagSize.toLong())
      if ((flags and 0x80) != 0) {
        // Global unsynchronization requires decoding the full tag before seeking frame lengths.
        val bytes = ByteArray(tagEnd.toInt())
        System.arraycopy(hdr, 0, bytes, 0, 10)
        raf.readFully(bytes, 10, bytes.size - 10)
        return readId3v2Tags(bytes)
      }
      var offset = 10L
      if ((flags and 0x40) != 0) {
        if (offset + 4L > tagEnd) return null
        val extHdr = ByteArray(4)
        raf.readFully(extHdr)
        val extSize = if (major == 4) decodeSyncSafeInt(extHdr, 0) else decodeBigEndianInt(extHdr, 0) + 4
        if (extSize < 4 || offset + extSize.toLong() > tagEnd) return null
        offset += extSize.toLong()
        raf.seek(offset)
      }
      var title = ""
      var artist = ""
      var album = ""
      var lyric = ""
      val frameHdr = ByteArray(10)
      while (offset + 10L <= tagEnd) {
        raf.seek(offset)
        raf.readFully(frameHdr)
        if (frameHdr[0] == 0.toByte()) break
        val frameId = String(frameHdr, 0, 4, StandardCharsets.ISO_8859_1)
        if (!isValidFrameId(frameId)) break
        val frameSize = if (major == 4) {
          decodeSyncSafeInt(frameHdr, 4)
        } else {
          decodeBigEndianInt(frameHdr, 4)
        }
        val nextOffset = offset + 10L + frameSize.toLong()
        if (frameSize <= 0 || nextOffset > tagEnd) break
        val frameFlags1 = frameHdr[9].toInt() and 0xFF
        if (frameId in MANAGED_ID3_FRAMES && frameSize <= MAX_SINGLE_TEXT_FRAME_BYTES) {
          val rawPayload = ByteArray(frameSize)
          raf.readFully(rawPayload)
          val payload = if (major == 4 && (frameFlags1 and 0x02) != 0) {
            deUnsync(rawPayload, 0, rawPayload.size)
          } else {
            rawPayload
          }
          var payloadStart = 0
          var payloadLen = payload.size
          if (major == 4 && (frameFlags1 and 0x01) != 0 && payloadLen > 4) {
            payloadStart += 4
            payloadLen -= 4
          }
          when (frameId) {
            "TIT2" -> title = decodeId3TextPayload(payload, payloadStart, payloadLen)
            "TPE1" -> artist = decodeId3TextPayload(payload, payloadStart, payloadLen)
            "TALB" -> album = decodeId3TextPayload(payload, payloadStart, payloadLen)
            "USLT" -> lyric = decodeId3UsltPayload(payload, payloadStart, payloadLen)
          }
        }
        offset = nextOffset
      }
      return AudioTagData(title = title, artist = artist, album = album, lyric = lyric, ext = "mp3")
    }
  }

  private fun readFlacVorbisFromFile(file: File): AudioTagData? {
    RandomAccessFile(file, "r").use { raf ->
      val fileLen = raf.length()
      if (fileLen < 8L) return null
      val magic = ByteArray(4)
      raf.readFully(magic)
      if (magic[0] != 'f'.code.toByte() || magic[1] != 'L'.code.toByte() ||
        magic[2] != 'a'.code.toByte() || magic[3] != 'C'.code.toByte()
      ) {
        return null
      }
      var title = ""
      var artist = ""
      var album = ""
      var lyric = ""
      var offset = 4L
      val blkHdr = ByteArray(4)
      while (offset + 4L <= fileLen && offset <= MAX_METADATA_BYTES.toLong()) {
        raf.seek(offset)
        raf.readFully(blkHdr)
        val header = blkHdr[0].toInt() and 0xFF
        val isLast = (header and 0x80) != 0
        val blockType = header and 0x7F
        val blockLen = ((blkHdr[1].toInt() and 0xFF) shl 16) or
          ((blkHdr[2].toInt() and 0xFF) shl 8) or
          (blkHdr[3].toInt() and 0xFF)
        val blockStart = offset + 4L
        val nextOffset = blockStart + blockLen.toLong()
        if (blockLen < 0 || nextOffset > fileLen) break
        if (blockType == 4 && blockLen <= MAX_SINGLE_TEXT_FRAME_BYTES * 2) {
          val data = ByteArray(blockLen)
          raf.readFully(data)
          val comments = parseVorbisComments(data, 0, blockLen)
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
        offset = nextOffset
        if (isLast) break
      }
      return AudioTagData(title = title, artist = artist, album = album, lyric = lyric, ext = "flac")
    }
  }

  internal fun readEmbeddedTagsFromStream(ins: InputStream, extHint: String = ""): AudioTagData? {
    val magic = ByteArray(4)
    if (readExact(ins, magic, 0, 4) < 4) return null
    val ext = extHint.lowercase(Locale.ROOT)
    val scratch = ByteArray(16 * 1024)

    if (magic[0] == 'I'.code.toByte() && magic[1] == 'D'.code.toByte() && magic[2] == '3'.code.toByte()) {
      val restHdr = ByteArray(6)
      if (readExact(ins, restHdr, 0, 6) < 6) return null
      val hdr = ByteArray(10)
      System.arraycopy(magic, 0, hdr, 0, 4)
      System.arraycopy(restHdr, 0, hdr, 4, 6)
      val major = hdr[3].toInt() and 0xFF
      if (major != 3 && major != 4) return null
      val flags = hdr[5].toInt() and 0xFF
      val tagSize = decodeSyncSafeInt(hdr, 6)
      if (tagSize <= 0 || tagSize > MAX_METADATA_BYTES) return null
      val tagEnd = 10L + tagSize.toLong()
      if ((flags and 0x80) != 0) {
        val bytes = ByteArray(10 + tagSize)
        System.arraycopy(hdr, 0, bytes, 0, 10)
        val n = readExact(ins, bytes, 10, tagSize)
        val actual = if (n == tagSize) bytes else bytes.copyOf(10 + n)
        return readId3v2Tags(actual)?.copy(ext = ext.ifBlank { "mp3" })
      }
      var offset = 10L
      if ((flags and 0x40) != 0) {
        if (offset + 4L > tagEnd) return null
        val extHdr = ByteArray(4)
        if (readExact(ins, extHdr, 0, 4) < 4) return null
        val extSize = if (major == 4) decodeSyncSafeInt(extHdr, 0) else decodeBigEndianInt(extHdr, 0) + 4
        if (extSize < 4 || offset + extSize.toLong() > tagEnd) return null
        if (!skipFully(ins, (extSize - 4).toLong(), scratch)) return null
        offset += extSize.toLong()
      }
      var title = ""
      var artist = ""
      var album = ""
      var lyric = ""
      val frameHdr = ByteArray(10)
      while (offset + 10L <= tagEnd) {
        if (readExact(ins, frameHdr, 0, 10) < 10) break
        if (frameHdr[0] == 0.toByte()) break
        val frameId = String(frameHdr, 0, 4, StandardCharsets.ISO_8859_1)
        if (!isValidFrameId(frameId)) break
        val frameSize = if (major == 4) {
          decodeSyncSafeInt(frameHdr, 4)
        } else {
          decodeBigEndianInt(frameHdr, 4)
        }
        val nextOffset = offset + 10L + frameSize.toLong()
        if (frameSize <= 0 || nextOffset > tagEnd) break
        val frameFlags1 = frameHdr[9].toInt() and 0xFF
        if (frameId in MANAGED_ID3_FRAMES && frameSize <= MAX_SINGLE_TEXT_FRAME_BYTES) {
          val rawPayload = ByteArray(frameSize)
          if (readExact(ins, rawPayload, 0, frameSize) < frameSize) break
          val payload = if (major == 4 && (frameFlags1 and 0x02) != 0) {
            deUnsync(rawPayload, 0, rawPayload.size)
          } else {
            rawPayload
          }
          var payloadStart = 0
          var payloadLen = payload.size
          if (major == 4 && (frameFlags1 and 0x01) != 0 && payloadLen > 4) {
            payloadStart += 4
            payloadLen -= 4
          }
          when (frameId) {
            "TIT2" -> title = decodeId3TextPayload(payload, payloadStart, payloadLen)
            "TPE1" -> artist = decodeId3TextPayload(payload, payloadStart, payloadLen)
            "TALB" -> album = decodeId3TextPayload(payload, payloadStart, payloadLen)
            "USLT" -> lyric = decodeId3UsltPayload(payload, payloadStart, payloadLen)
          }
        } else {
          if (!skipFully(ins, frameSize.toLong(), scratch)) break
        }
        offset = nextOffset
      }
      return AudioTagData(title = title, artist = artist, album = album, lyric = lyric, ext = ext.ifBlank { "mp3" })
    }

    if (magic[0] == 'f'.code.toByte() && magic[1] == 'L'.code.toByte() &&
      magic[2] == 'a'.code.toByte() && magic[3] == 'C'.code.toByte()
    ) {
      var title = ""
      var artist = ""
      var album = ""
      var lyric = ""
      var offset = 4L
      val blkHdr = ByteArray(4)
      while (offset <= MAX_METADATA_BYTES.toLong()) {
        if (readExact(ins, blkHdr, 0, 4) < 4) break
        val header = blkHdr[0].toInt() and 0xFF
        val isLast = (header and 0x80) != 0
        val blockType = header and 0x7F
        val blockLen = ((blkHdr[1].toInt() and 0xFF) shl 16) or
          ((blkHdr[2].toInt() and 0xFF) shl 8) or
          (blkHdr[3].toInt() and 0xFF)
        if (blockLen < 0) break
        val nextOffset = offset + 4L + blockLen.toLong()
        if (blockType == 4 && blockLen <= MAX_SINGLE_TEXT_FRAME_BYTES * 2) {
          val data = ByteArray(blockLen)
          if (readExact(ins, data, 0, blockLen) < blockLen) break
          val comments = parseVorbisComments(data, 0, blockLen)
          for ((k, v) in comments) {
            when (k.uppercase(Locale.ROOT)) {
              "TITLE" -> title = v
              "ARTIST" -> artist = v
              "ALBUM" -> album = v
              "LYRICS", "UNSYNCEDLYRICS" -> if (lyric.isBlank()) lyric = v
            }
          }
          break
        } else {
          if (!skipFully(ins, blockLen.toLong(), scratch)) break
        }
        offset = nextOffset
        if (isLast) break
      }
      return AudioTagData(title = title, artist = artist, album = album, lyric = lyric, ext = ext.ifBlank { "flac" })
    }
    return null
  }

  fun readEmbeddedTagsFromFile(file: File): AudioTagData? {
    if (!file.isFile || !file.canRead()) return null
    val ext = file.extension.lowercase(Locale.ROOT)
    return try {
      when (ext) {
        "mp3" -> readId3v2FromFile(file)?.copy(ext = ext)
        "flac" -> readFlacVorbisFromFile(file)?.copy(ext = ext)
        else -> {
          readId3v2FromFile(file)?.copy(ext = ext) ?: readFlacVorbisFromFile(file)?.copy(ext = ext)
        }
      }
    } catch (_: Exception) {
      null
    }
  }

  fun readEmbeddedTagsFromContentUri(context: Context, uri: Uri, extHint: String = ""): AudioTagData? {
    val ext = extHint.lowercase(Locale.ROOT)
    return try {
      context.contentResolver.openInputStream(uri)?.use { ins ->
        readEmbeddedTagsFromStream(ins, ext)
      }
    } catch (_: Exception) {
      null
    }
  }

  fun writeTags(
    context: Context,
    filePath: String,
    title: String,
    artist: String,
    album: String,
    lyric: String,
    extHint: String = "",
  ): TagWriteResult {
    if (!filePath.startsWith("content://")) {
      return writeTags(filePath, title, artist, album, lyric)
    }
    val uri = Uri.parse(filePath)
    val ext = extHint.lowercase(Locale.ROOT)
      .ifBlank { extractExtension(filePath) }
      .ifBlank { queryContentDisplayName(context, uri)?.let { extractExtension(it) }.orEmpty() }
    if (ext != "mp3" && ext != "flac") {
      return TagWriteResult(false, "metadata updated only")
    }
    var tempFile: File? = null
    return try {
      tempFile = File.createTempFile("xmusic_tag_", ".$ext", context.cacheDir)
      context.contentResolver.openInputStream(uri)?.use { ins ->
        FileOutputStream(tempFile).use { outs ->
          ins.copyTo(outs, bufferSize = 64 * 1024)
        }
      } ?: return TagWriteResult(false, "content URI unreadable")

      val ok = when (ext) {
        "mp3" -> writeId3v2Tags(tempFile, title, artist, album, lyric)
        "flac" -> writeFlacVorbisTags(tempFile, title, artist, album, lyric)
        else -> false
      }
      if (!ok) {
        return TagWriteResult(false, "metadata updated only")
      }
      context.contentResolver.openOutputStream(uri, "wt")?.use { outs ->
        FileInputStream(tempFile).use { ins ->
          ins.copyTo(outs, bufferSize = 64 * 1024)
        }
      } ?: return TagWriteResult(false, "content URI is read-only")
      TagWriteResult(fileUpdated = true, message = "updated")
    } catch (_: Exception) {
      TagWriteResult(false, "metadata updated only")
    } finally {
      tempFile?.delete()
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
    val rawTagEnd = minOf(bytes.size, 10 + tagSize)
    val tagBody: ByteArray
    var offset: Int
    val tagEnd: Int
    if ((flags and 0x80) != 0) {
      tagBody = deUnsync(bytes, 10, rawTagEnd)
      offset = 0
      tagEnd = tagBody.size
    } else {
      tagBody = bytes
      offset = 10
      tagEnd = rawTagEnd
    }

    if ((flags and 0x40) != 0 && offset + 4 <= tagEnd) {
      if (major == 4) {
        val extSize = decodeSyncSafeInt(tagBody, offset)
        offset += extSize.coerceAtLeast(4)
      } else {
        val extSize = decodeBigEndianInt(tagBody, offset)
        offset += 4 + extSize.coerceAtLeast(0)
      }
    }

    var title = ""
    var artist = ""
    var album = ""
    var lyric = ""

    while (offset + 10 <= tagEnd) {
      if (tagBody[offset] == 0.toByte()) break
      val frameId = String(tagBody, offset, 4, StandardCharsets.ISO_8859_1)
      if (!isValidFrameId(frameId)) break
      val frameSize = if (major == 4) {
        decodeSyncSafeInt(tagBody, offset + 4)
      } else {
        decodeBigEndianInt(tagBody, offset + 4)
      }
      if (frameSize <= 0 || offset + 10 + frameSize > tagEnd) break
      val frameFlags1 = tagBody[offset + 9].toInt() and 0xFF
      var payloadStart = offset + 10
      var payloadLen = frameSize
      if (major == 4 && (frameFlags1 and 0x01) != 0 && payloadLen > 4) {
        payloadStart += 4
        payloadLen -= 4
      }
      when (frameId) {
        "TIT2" -> title = decodeId3TextPayload(tagBody, payloadStart, payloadLen)
        "TPE1" -> artist = decodeId3TextPayload(tagBody, payloadStart, payloadLen)
        "TALB" -> album = decodeId3TextPayload(tagBody, payloadStart, payloadLen)
        "USLT" -> lyric = decodeId3UsltPayload(tagBody, payloadStart, payloadLen)
      }
      offset += 10 + frameSize
    }
    return AudioTagData(title = title, artist = artist, album = album, lyric = lyric, ext = "mp3")
  }

  /**
   * Sniffs the actual audio container format from the file's leading magic bytes.
   * Returns canonical lowercase extension (`"flac"`, `"m4a"`, `"ogg"`, `"wav"`, `"mp3"`) or `null` if unknown.
   */
  fun sniffAudioContainerExtension(file: File): String? {
    if (!file.isFile || file.length() < 4L) return null
    val hdr = ByteArray(12)
    val n = runCatching {
      file.inputStream().use { it.read(hdr) }
    }.getOrDefault(-1)
    if (n < 4) return null
    if (hdr[0] == 'f'.code.toByte() && hdr[1] == 'L'.code.toByte() &&
      hdr[2] == 'a'.code.toByte() && hdr[3] == 'C'.code.toByte()
    ) {
      return "flac"
    }
    if (n >= 8 && hdr[4] == 'f'.code.toByte() && hdr[5] == 't'.code.toByte() &&
      hdr[6] == 'y'.code.toByte() && hdr[7] == 'p'.code.toByte()
    ) {
      return "m4a"
    }
    if (hdr[0] == 'O'.code.toByte() && hdr[1] == 'g'.code.toByte() &&
      hdr[2] == 'g'.code.toByte() && hdr[3] == 'S'.code.toByte()
    ) {
      return "ogg"
    }
    if (n >= 12 && hdr[0] == 'R'.code.toByte() && hdr[1] == 'I'.code.toByte() &&
      hdr[2] == 'F'.code.toByte() && hdr[3] == 'F'.code.toByte() &&
      hdr[8] == 'W'.code.toByte() && hdr[9] == 'A'.code.toByte() &&
      hdr[10] == 'V'.code.toByte() && hdr[11] == 'E'.code.toByte()
    ) {
      return "wav"
    }
    if (hdr[0] == 'I'.code.toByte() && hdr[1] == 'D'.code.toByte() && hdr[2] == '3'.code.toByte()) {
      return "mp3"
    }
    if (isMpegAudioFrameSync(hdr[0], hdr[1])) {
      return "mp3"
    }
    return null
  }

  private fun isMpegAudioFrameSync(b0: Byte, b1: Byte): Boolean {
    val u0 = b0.toInt() and 0xFF
    val u1 = b1.toInt() and 0xFF
    // 11-bit frame sync (0xFF + top 3 bits 111), MPEG version != reserved (01), layer != reserved (00)
    return u0 == 0xFF && (u1 and 0xE0) == 0xE0 && (u1 and 0x18) != 0x08 && (u1 and 0x06) != 0x00
  }

  internal fun writeId3v2Tags(
    file: File,
    title: String,
    artist: String,
    album: String,
    lyric: String,
  ): Boolean {
    if (!file.isFile) return false
    val tmp = File(file.parentFile, "${file.name}.tagtmp")
    return try {
      val preservedFrames = ArrayList<PreservedId3Frame>()
      var outMajor = 3
      var audioStart = 0L
      val fileLen = file.length()
      if (fileLen < 4L) return false

      RandomAccessFile(file, "r").use { raf ->
        val probeLen = minOf(fileLen, 12L).toInt()
        val hdr = ByteArray(probeLen)
        raf.readFully(hdr)
        if (probeLen >= 10 && hdr[0] == 'I'.code.toByte() && hdr[1] == 'D'.code.toByte() && hdr[2] == '3'.code.toByte()) {
          val major = hdr[3].toInt() and 0xFF
          val flags = hdr[5].toInt() and 0xFF
          if (major !in 3..4 || (flags and 0x80) != 0) {
            return false
          }
          val tagSize = decodeSyncSafeInt(hdr, 6)
          if (tagSize < 0 || tagSize > MAX_METADATA_BYTES || 10L + tagSize > fileLen) {
            return false
          }
          val hasFooter = major == 4 && (flags and 0x10) != 0
          audioStart = minOf(fileLen, 10L + tagSize.toLong() + if (hasFooter) 10L else 0L)
          outMajor = major

          val tagBytes = readExactBytes(raf, 0L, 10 + tagSize)
          val tagEnd = tagBytes.size
          var offset = 10
          if ((flags and 0x40) != 0 && offset + 4 <= tagEnd) {
            if (major == 4) {
              val extSize = decodeSyncSafeInt(tagBytes, offset)
              offset += extSize.coerceAtLeast(4)
            } else {
              val extSize = decodeBigEndianInt(tagBytes, offset)
              offset += 4 + extSize.coerceAtLeast(0)
            }
          }
          while (offset + 10 <= tagEnd) {
            if (tagBytes[offset] == 0.toByte()) break
            val frameId = String(tagBytes, offset, 4, StandardCharsets.ISO_8859_1)
            if (!isValidFrameId(frameId)) break
            val frameSize = if (major == 4) {
              decodeSyncSafeInt(tagBytes, offset + 4)
            } else {
              decodeBigEndianInt(tagBytes, offset + 4)
            }
            if (frameSize <= 0 || offset + 10 + frameSize > tagEnd) break
            if (frameId !in MANAGED_ID3_FRAMES) {
              preservedFrames.add(
                PreservedId3Frame(
                  id = frameId,
                  flag0 = tagBytes[offset + 8],
                  flag1 = tagBytes[offset + 9],
                  payload = tagBytes.copyOfRange(offset + 10, offset + 10 + frameSize),
                ),
              )
            }
            offset += 10 + frameSize
          }
        } else if (!isMpegAudioFrameSync(hdr[0], hdr[1])) {
          // Refuse to prepend an ID3v2 header onto non-MP3 containers (M4A/MP4, OGG, WAV, FLAC, etc.)
          // to prevent permanently corrupting container headers.
          return false
        }
      }

      val framesOut = ByteArrayOutputStream()
      if (title.isNotEmpty()) writeId3TextFrame(framesOut, "TIT2", title, outMajor)
      if (artist.isNotEmpty()) writeId3TextFrame(framesOut, "TPE1", artist, outMajor)
      if (album.isNotEmpty()) writeId3TextFrame(framesOut, "TALB", album, outMajor)
      if (lyric.isNotEmpty()) writeId3UsltFrame(framesOut, lyric, outMajor)
      for (frame in preservedFrames) {
        framesOut.write(frame.id.toByteArray(StandardCharsets.ISO_8859_1))
        writeId3FrameSize(framesOut, frame.payload.size, outMajor)
        framesOut.write(frame.flag0.toInt() and 0xFF)
        framesOut.write(frame.flag1.toInt() and 0xFF)
        framesOut.write(frame.payload)
      }

      val framesBytes = framesOut.toByteArray()
      FileOutputStream(tmp).use { fos ->
        fos.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), outMajor.toByte(), 0x00, 0x00))
        fos.write(encodeSyncSafeInt(framesBytes.size))
        fos.write(framesBytes)
        if (audioStart < fileLen) {
          streamCopyFromOffset(file, audioStart, fos)
        }
        fos.flush()
        runCatching { fos.fd.sync() }
      }
      replaceFileAtomic(tmp, file)
    } catch (_: Exception) {
      runCatching { tmp.delete() }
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
    val tmp = File(file.parentFile, "${file.name}.tagtmp")
    return try {
      val fileLen = file.length()
      if (fileLen < 8L) return false

      data class MetaBlock(val type: Int, val data: ByteArray)
      val preservedBlocks = ArrayList<MetaBlock>()
      var vendor = "Xmusic"
      val preservedComments = ArrayList<Pair<String, String>>()
      var sawLast = false
      var audioStart = fileLen

      RandomAccessFile(file, "r").use { raf ->
        val magic = ByteArray(4)
        raf.readFully(magic)
        if (magic[0] != 'f'.code.toByte() || magic[1] != 'L'.code.toByte() ||
          magic[2] != 'a'.code.toByte() || magic[3] != 'C'.code.toByte()
        ) {
          return false
        }

        val blkHdr = ByteArray(4)
        var offset = 4L
        var totalMetaBytes = 0L
        while (offset + 4L <= fileLen) {
          raf.seek(offset)
          raf.readFully(blkHdr)
          val header = blkHdr[0].toInt() and 0xFF
          val isLast = (header and 0x80) != 0
          val blockType = header and 0x7F
          val blockLen = ((blkHdr[1].toInt() and 0xFF) shl 16) or
            ((blkHdr[2].toInt() and 0xFF) shl 8) or
            (blkHdr[3].toInt() and 0xFF)
          val blockStart = offset + 4L
          if (blockLen < 0 || blockStart + blockLen.toLong() > fileLen) return false
          if (blockType != 1) {
            totalMetaBytes += blockLen.toLong()
            if (totalMetaBytes > MAX_METADATA_BYTES) return false
            val blockData = ByteArray(blockLen)
            if (blockLen > 0) raf.readFully(blockData)
            if (blockType == 4) {
              val parsed = parseVorbisBlockWithVendor(blockData, 0, blockLen)
              if (parsed.first.isNotBlank()) vendor = parsed.first
              for ((k, v) in parsed.second) {
                if (k.uppercase(Locale.ROOT) !in MANAGED_VORBIS_KEYS) {
                  preservedComments.add(k to v)
                }
              }
            } else {
              preservedBlocks.add(MetaBlock(blockType, blockData))
            }
          }
          offset = blockStart + blockLen.toLong()
          if (isLast) {
            sawLast = true
            audioStart = offset
            break
          }
        }
      }

      if (!sawLast || preservedBlocks.isEmpty() || preservedBlocks.first().type != 0) {
        return false
      }

      val newComments = ArrayList<Pair<String, String>>()
      if (title.isNotEmpty()) newComments.add("TITLE" to title)
      if (artist.isNotEmpty()) newComments.add("ARTIST" to artist)
      if (album.isNotEmpty()) newComments.add("ALBUM" to album)
      if (lyric.isNotEmpty()) newComments.add("LYRICS" to lyric)
      newComments.addAll(preservedComments)

      val vorbisPayload = encodeVorbisCommentBlock(vendor, newComments)
      val outBlocks = ArrayList<MetaBlock>(preservedBlocks.size + 1)
      outBlocks.add(preservedBlocks.first())
      outBlocks.add(MetaBlock(4, vorbisPayload))
      for (i in 1 until preservedBlocks.size) {
        outBlocks.add(preservedBlocks[i])
      }
      if (outBlocks.any { it.data.size > 0xFFFFFF }) {
        return false
      }

      FileOutputStream(tmp).use { fos ->
        fos.write("fLaC".toByteArray(StandardCharsets.US_ASCII))
        for (i in outBlocks.indices) {
          val block = outBlocks[i]
          val isLast = i == outBlocks.lastIndex
          val hdr = ((if (isLast) 0x80 else 0) or (block.type and 0x7F)).toByte()
          val len = block.data.size
          fos.write(hdr.toInt() and 0xFF)
          fos.write((len ushr 16) and 0xFF)
          fos.write((len ushr 8) and 0xFF)
          fos.write(len and 0xFF)
          fos.write(block.data)
        }
        if (audioStart < fileLen) {
          streamCopyFromOffset(file, audioStart, fos)
        }
        fos.flush()
        runCatching { fos.fd.sync() }
      }
      replaceFileAtomic(tmp, file)
    } catch (_: Exception) {
      runCatching { tmp.delete() }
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

  private fun writeId3FrameSize(out: ByteArrayOutputStream, size: Int, major: Int) {
    if (major == 4) {
      out.write(encodeSyncSafeInt(size))
    } else {
      writeBigEndianInt(out, size)
    }
  }

  private fun writeId3TextFrame(out: ByteArrayOutputStream, frameId: String, text: String, major: Int) {
    val textBytes = text.toByteArray(Charsets.UTF_16LE)
    val payloadSize = 1 + 2 + textBytes.size
    out.write(frameId.toByteArray(StandardCharsets.ISO_8859_1))
    writeId3FrameSize(out, payloadSize, major)
    out.write(0)
    out.write(0)
    out.write(0x01) // UTF-16 with BOM
    out.write(0xFF)
    out.write(0xFE)
    out.write(textBytes)
  }

  private fun writeId3UsltFrame(out: ByteArrayOutputStream, lyric: String, major: Int) {
    val lyricBytes = lyric.toByteArray(Charsets.UTF_16LE)
    val payloadSize = 1 + 3 + 2 + 2 + lyricBytes.size
    out.write("USLT".toByteArray(StandardCharsets.ISO_8859_1))
    writeId3FrameSize(out, payloadSize, major)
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

  private fun deUnsync(bytes: ByteArray, start: Int, end: Int): ByteArray {
    val out = ByteArrayOutputStream((end - start).coerceAtLeast(0))
    var i = start
    while (i < end) {
      val b = bytes[i]
      out.write(b.toInt() and 0xFF)
      if (b == 0xFF.toByte() && i + 1 < end && bytes[i + 1] == 0x00.toByte()) {
        i += 2
      } else {
        i++
      }
    }
    return out.toByteArray()
  }

  private fun readExactBytes(raf: RandomAccessFile, offset: Long, length: Int): ByteArray {
    if (length <= 0) return ByteArray(0)
    val buf = ByteArray(length)
    raf.seek(offset)
    raf.readFully(buf)
    return buf
  }

  private fun streamCopyFromOffset(src: File, startOffset: Long, out: OutputStream) {
    FileInputStream(src).use { fis ->
      if (startOffset > 0L) {
        fis.channel.position(startOffset)
      }
      val buf = ByteArray(65536)
      while (true) {
        val read = fis.read(buf)
        if (read <= 0) break
        out.write(buf, 0, read)
      }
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
    if (tmp.renameTo(target)) {
      return true
    }
    return try {
      FileInputStream(tmp).use { inp ->
        FileOutputStream(target).use { out ->
          val buf = ByteArray(65536)
          while (true) {
            val read = inp.read(buf)
            if (read <= 0) break
            out.write(buf, 0, read)
          }
          out.flush()
          runCatching { out.fd.sync() }
        }
      }
      runCatching { tmp.delete() }
      true
    } catch (_: Exception) {
      runCatching { tmp.delete() }
      false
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
