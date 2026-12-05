package cn.toside.music.mobile.data.local

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.compose.runtime.Immutable
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.musicsdk.common.QualityInfo
import cn.toside.music.mobile.data.musicsdk.common.formatPlayTime
import cn.toside.music.mobile.data.storage.PlaylistRepository
import cn.toside.music.mobile.storage.XmusicStorageEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

@Immutable
data class LocalScanState(
  val isScanning: Boolean = false,
  val scannedCount: Int = 0,
  val lastSummary: String? = null,
  val managedFolders: List<String> = emptyList(),
  val errorMessage: String? = null,
)

/**
 * Scans device MediaStore, app downloads, standard Music folders, and SAF trees
 * into [PlaylistRepository.LIST_ID_LOCAL] and coordinates tag editing.
 */
class LocalMusicRepository(
  context: Context,
  private val storageEngine: XmusicStorageEngine,
  private val playlistRepository: PlaylistRepository,
  private val downloadsDirProvider: () -> File,
  private val scope: CoroutineScope,
) {
  companion object {
    const val KEY_MANAGED_FOLDERS = "@selected_managed_folder"
    private val SUPPORTED_EXTS = setOf("mp3", "flac", "m4a", "ogg", "wav", "opus", "aac", "ape")

    internal fun buildLocalTrackId(canonicalPathOrUri: String): String {
      val digest = MessageDigest.getInstance("SHA-256")
        .digest(canonicalPathOrUri.toByteArray(StandardCharsets.UTF_8))
      val hex = buildString(16) {
        for (i in 0 until 8) {
          val b = digest[i].toInt() and 0xFF
          append(Character.forDigit((b ushr 4) and 0xF, 16))
          append(Character.forDigit(b and 0xF, 16))
        }
      }
      return "local_$hex"
    }

    internal fun parseFoldersJson(rawJson: String?): List<String> {
      if (rawJson.isNullOrBlank()) return emptyList()
      return try {
        val arr = JSONArray(rawJson)
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
          val item = arr.optString(i, "").trim()
          if (item.isNotEmpty()) out.add(item)
        }
        out.distinct()
      } catch (_: Exception) {
        emptyList()
      }
    }
  }

  private val appContext = context.applicationContext

  private val _scanState = MutableStateFlow(LocalScanState())
  val scanState: StateFlow<LocalScanState> = _scanState.asStateFlow()

  init {
    scope.launch(Dispatchers.IO) {
      val folders = parseFoldersJson(storageEngine.getItem(KEY_MANAGED_FOLDERS))
      _scanState.update { it.copy(managedFolders = folders) }
    }
  }

  suspend fun scanLocalAudio(extraDirectories: List<File> = emptyList()): Int = withContext(Dispatchers.IO) {
    if (_scanState.value.isScanning) return@withContext 0
    _scanState.update { it.copy(isScanning = true, errorMessage = null) }
    try {
      val candidates = LinkedHashMap<String, String>() // canonicalKey -> playablePathOrUri

      // 1. Query MediaStore (gracefully skipped if permission not yet granted)
      queryMediaStoreAudio(candidates)

      // 2. Filesystem scan: Downloads dir + standard Music dir + managed dirs + extras
      val dirs = LinkedHashSet<File>()
      dirs.add(downloadsDirProvider())
      @Suppress("DEPRECATION")
      val publicMusic = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
      if (publicMusic != null) dirs.add(publicMusic)
      @Suppress("DEPRECATION")
      val publicDownload = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
      if (publicDownload != null) dirs.add(publicDownload)
      for (folder in _scanState.value.managedFolders) {
        if (!folder.startsWith("content://")) {
          dirs.add(File(folder))
        }
      }
      dirs.addAll(extraDirectories)

      for (dir in dirs) {
        collectDirectoryAudioFiles(dir, candidates, maxDepth = 4)
      }

      // 3. Managed SAF tree URIs
      for (folder in _scanState.value.managedFolders) {
        if (folder.startsWith("content://")) {
          collectSafTreeAudio(Uri.parse(folder), candidates, maxDepth = 4)
        }
      }

      val discovered = ArrayList<MusicTrack>(candidates.size)
      for ((canonicalKey, playable) in candidates) {
        buildTrackFromAudio(canonicalKey, playable)?.let { discovered.add(it) }
      }

      val added = playlistRepository.addTracksToPlaylist(
        listId = PlaylistRepository.LIST_ID_LOCAL,
        tracks = discovered,
        atTop = true,
      )
      val totalCount = playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_LOCAL).size
      _scanState.update {
        it.copy(
          isScanning = false,
          scannedCount = discovered.size,
          lastSummary = "scanned=${discovered.size}, added=$added, total=$totalCount",
        )
      }
      discovered.size
    } catch (e: Exception) {
      _scanState.update {
        it.copy(
          isScanning = false,
          errorMessage = e.message ?: "Scan failed",
        )
      }
      0
    }
  }

  suspend fun scanTreeUri(treeUri: Uri): Int = withContext(Dispatchers.IO) {
    try {
      val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
      appContext.contentResolver.takePersistableUriPermission(treeUri, takeFlags)
    } catch (_: Exception) {
    }
    val uriStr = treeUri.toString()
    val updatedFolders = (_scanState.value.managedFolders + uriStr).distinct()
    _scanState.update { it.copy(managedFolders = updatedFolders) }
    val arr = JSONArray()
    updatedFolders.forEach { arr.put(it) }
    storageEngine.setItem(KEY_MANAGED_FOLDERS, arr.toString())

    val candidates = LinkedHashMap<String, String>()
    collectSafTreeAudio(treeUri, candidates, maxDepth = 4)
    val discovered = ArrayList<MusicTrack>(candidates.size)
    for ((canonicalKey, playable) in candidates) {
      buildTrackFromAudio(canonicalKey, playable)?.let { discovered.add(it) }
    }
    playlistRepository.addTracksToPlaylist(
      listId = PlaylistRepository.LIST_ID_LOCAL,
      tracks = discovered,
      atTop = true,
    )
    _scanState.update {
      it.copy(
        scannedCount = discovered.size,
        lastSummary = "folder scanned=${discovered.size}",
      )
    }
    discovered.size
  }

  suspend fun saveTrackTags(
    track: MusicTrack,
    title: String,
    artist: String,
    album: String,
    lyric: String,
  ): TagWriteResult = withContext(Dispatchers.IO) {
    val cleanTitle = title.trim().ifBlank { track.name }
    val cleanArtist = artist.trim()
    val cleanAlbum = album.trim()
    val cleanLyric = lyric.trim()

    val path = track.localFilePath
    val writeRes = if (!path.isNullOrBlank()) {
      LocalAudioTagEditor.writeTags(
        filePath = path,
        title = cleanTitle,
        artist = cleanArtist,
        album = cleanAlbum,
        lyric = cleanLyric,
      )
    } else {
      TagWriteResult(fileUpdated = false, message = "metadata updated only")
    }

    val updatedTrack = track.copy(
      name = cleanTitle,
      singer = cleanArtist,
      albumName = cleanAlbum,
      localLyric = cleanLyric.ifBlank { null },
    )
    playlistRepository.updateTrackMetadata(updatedTrack)
    writeRes
  }

  private fun queryMediaStoreAudio(out: LinkedHashMap<String, String>) {
    try {
      val projection = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.DATA,
        MediaStore.Audio.Media.MIME_TYPE,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.SIZE,
      )
      val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.SIZE} > 65536"
      appContext.contentResolver.query(
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        projection,
        selection,
        null,
        "${MediaStore.Audio.Media.DATE_MODIFIED} DESC",
      )?.use { cursor ->
        val idCol = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
        val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
        val durCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
        while (cursor.moveToNext()) {
          val dur = if (durCol >= 0) cursor.getLong(durCol) else 0L
          if (dur in 1L..5_000L) continue
          val rawPath = if (dataCol >= 0) cursor.getString(dataCol).orEmpty().trim() else ""
          if (rawPath.isNotEmpty()) {
            val file = File(rawPath)
            val ext = file.extension.lowercase(Locale.ROOT)
            if (file.isFile && ext in SUPPORTED_EXTS) {
              val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
              out.putIfAbsent(canonical, file.absolutePath)
              continue
            }
          }
          if (idCol >= 0) {
            val id = cursor.getLong(idCol)
            val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString()
            out.putIfAbsent(contentUri, contentUri)
          }
        }
      }
    } catch (_: SecurityException) {
    } catch (_: Exception) {
    }
  }

  private fun collectDirectoryAudioFiles(
    dir: File?,
    out: LinkedHashMap<String, String>,
    maxDepth: Int,
  ) {
    if (dir == null || maxDepth < 0 || !dir.isDirectory || !dir.canRead()) return
    val files = dir.listFiles() ?: return
    for (file in files) {
      if (file.name.startsWith(".")) continue
      if (file.isDirectory) {
        collectDirectoryAudioFiles(file, out, maxDepth - 1)
      } else if (file.isFile && file.length() >= 1024L) {
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext in SUPPORTED_EXTS) {
          val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
          out.putIfAbsent(canonical, file.absolutePath)
        }
      }
    }
  }

  private fun collectSafTreeAudio(
    treeUri: Uri,
    out: LinkedHashMap<String, String>,
    maxDepth: Int,
  ) {
    if (maxDepth < 0) return
    val rootDocId = try {
      DocumentsContract.getTreeDocumentId(treeUri)
    } catch (_: Exception) {
      return
    }
    walkSafChildren(treeUri, rootDocId, out, maxDepth)
  }

  private fun walkSafChildren(
    treeUri: Uri,
    parentDocId: String,
    out: LinkedHashMap<String, String>,
    depthLeft: Int,
  ) {
    if (depthLeft < 0) return
    try {
      val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
      val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
      )
      appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
        val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
        val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
        while (cursor.moveToNext()) {
          val docId = if (idIdx >= 0) cursor.getString(idIdx).orEmpty() else continue
          val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
          val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
          val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
          if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
            walkSafChildren(treeUri, docId, out, depthLeft - 1)
          } else {
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val isAudio = mime.startsWith("audio/") || ext in SUPPORTED_EXTS
            if (isAudio && (size <= 0L || size >= 1024L)) {
              val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString()
              out.putIfAbsent(docUri, docUri)
            }
          }
        }
      }
    } catch (_: Exception) {
    }
  }

  private fun buildTrackFromAudio(canonicalKey: String, playablePathOrUri: String): MusicTrack? {
    val tags = LocalAudioTagEditor.readMetadata(appContext, playablePathOrUri)
    val trackId = buildLocalTrackId(canonicalKey)
    val interval = if (tags.durationSec > 0.0) formatPlayTime(tags.durationSec) else ""
    val ext = tags.ext.ifBlank { LocalAudioTagEditor.extractExtension(playablePathOrUri) }.ifBlank { "mp3" }
    val qualityType = when (ext) {
      "flac", "wav", "ape" -> "flac"
      else -> "320k"
    }
    return MusicTrack(
      id = trackId,
      source = "local",
      songId = playablePathOrUri,
      name = tags.title.ifBlank { "Unknown Track" },
      singer = tags.artist,
      albumName = tags.album,
      interval = interval,
      durationSec = tags.durationSec,
      qualities = listOf(QualityInfo(qualityType)),
      localFilePath = playablePathOrUri,
      localExt = ext,
      localLyric = tags.lyric.ifBlank { null },
    )
  }
}
