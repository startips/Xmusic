package com.startips.xmusic.data.local

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.QualityInfo
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.XmusicStorageEngine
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
import java.io.FileNotFoundException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

@Immutable
data class LocalScanState(
  val isScanning: Boolean = false,
  val scannedCount: Int = 0,
  val removedCount: Int = 0,
  val scanSeq: Long = 0L,
  val lastScanSilent: Boolean = false,
  val lastSummary: String? = null,
  val managedFolders: List<String> = emptyList(),
  val errorMessage: String? = null,
)

/**
 * Scans device MediaStore, standard Music/Download folders (excluding app downloads in Download/Xmusic),
 * and SAF trees into [PlaylistRepository.LIST_ID_LOCAL] and coordinates tag editing.
 */
class LocalMusicRepository(
  context: Context,
  private val storageEngine: XmusicStorageEngine,
  private val playlistRepository: PlaylistRepository,
  private val downloadsDirProvider: () -> File,
  private val scope: CoroutineScope,
  private val appLogRepository: AppLogRepository? = null,
) {
  companion object {
    const val KEY_MANAGED_FOLDERS = "@selected_managed_folder"
    private val SUPPORTED_EXTS = setOf("mp3", "flac", "m4a", "ogg", "wav", "opus", "aac", "ape")
    private val SUPPORTED_AUDIO_MIMES = setOf(
      "audio/mpeg", "audio/mp3", "audio/flac", "audio/x-flac",
      "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/aac",
      "audio/ogg", "application/ogg", "audio/opus",
      "audio/wav", "audio/x-wav", "audio/wave",
      "audio/x-ape", "audio/ape",
    )

    internal fun isSupportedMediaStoreAudio(ext: String, mimeType: String): Boolean {
      val cleanExt = ext.trim().lowercase(Locale.ROOT)
      if (cleanExt.isNotEmpty()) return cleanExt in SUPPORTED_EXTS
      val cleanMime = mimeType.trim().lowercase(Locale.ROOT)
      return cleanMime in SUPPORTED_AUDIO_MIMES
    }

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

    internal fun isExcludedDownloadPath(
      pathOrRelativePath: String,
      downloadsDirPath: String? = null,
    ): Boolean {
      val norm = pathOrRelativePath
        .replace('\\', '/')
        .trim()
        .trimEnd('/')
        .lowercase(Locale.ROOT)
      if (norm.isEmpty()) return false

      if (!downloadsDirPath.isNullOrBlank()) {
        val dlNorm = downloadsDirPath
          .replace('\\', '/')
          .trim()
          .trimEnd('/')
          .lowercase(Locale.ROOT)
        if (dlNorm.isNotEmpty() && (norm == dlNorm || norm.startsWith("$dlNorm/"))) {
          return true
        }
      }

      val stripped = norm
        .removePrefix("primary:")
        .trim('/')
      return stripped == "download/xmusic" ||
        stripped.startsWith("download/xmusic/") ||
        stripped.endsWith("/download/xmusic") ||
        stripped.contains("/download/xmusic/")
    }

    internal enum class LocalTrackPresence {
      EXISTS,
      MISSING,
      UNKNOWN,
    }

    internal fun findMissingLocalTrackIds(
      existingTracks: List<MusicTrack>,
      discoveredIds: Set<String>,
      excludedDownloadsDir: String? = null,
      presenceChecker: (MusicTrack) -> LocalTrackPresence,
    ): List<String> {
      val missing = ArrayList<String>()
      for (track in existingTracks) {
        if (track.id in discoveredIds) continue
        val path = track.localFilePath?.trim().orEmpty()
        if (path.isEmpty() || isExcludedDownloadPath(path, excludedDownloadsDir)) {
          missing.add(track.id)
          continue
        }
        if (presenceChecker(track) == LocalTrackPresence.MISSING) {
          missing.add(track.id)
        }
      }
      return missing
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

  suspend fun scanLocalAudio(
    extraDirectories: List<File> = emptyList(),
    silent: Boolean = false,
  ): Int = withContext(Dispatchers.IO) {
    if (_scanState.value.isScanning) return@withContext 0
    val startNs = System.nanoTime()
    _scanState.update { it.copy(isScanning = true, errorMessage = null) }
    try {
      val candidates = LinkedHashMap<String, String>() // canonicalKey -> playablePathOrUri
      val excludedDownloadsDir = runCatching { downloadsDirProvider().canonicalPath }
        .getOrElse { downloadsDirProvider().absolutePath }

      // 1. Query MediaStore (gracefully skipped if permission not yet granted)
      queryMediaStoreAudio(candidates, excludedDownloadsDir)

      // 2. Filesystem scan: standard Music/Download dirs (excluding Download/Xmusic) + managed dirs + extras
      val dirs = LinkedHashSet<File>()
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
        collectDirectoryAudioFiles(dir, candidates, maxDepth = 4, excludedDownloadsDir = excludedDownloadsDir)
      }

      // 3. Managed SAF tree URIs
      for (folder in _scanState.value.managedFolders) {
        if (folder.startsWith("content://")) {
          collectSafTreeAudio(Uri.parse(folder), candidates, maxDepth = 4, excludedDownloadsDir = excludedDownloadsDir)
        }
      }

      val discovered = ArrayList<MusicTrack>(candidates.size)
      for ((canonicalKey, playable) in candidates) {
        buildTrackFromAudio(canonicalKey, playable)?.let { discovered.add(it) }
      }

      val discoveredIds = discovered.mapTo(HashSet()) { it.id }
      val existingTracks = playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_LOCAL)
      val missingIds = findMissingLocalTrackIds(
        existingTracks = existingTracks,
        discoveredIds = discoveredIds,
        excludedDownloadsDir = excludedDownloadsDir,
        presenceChecker = ::checkLocalTrackPresence,
      )
      if (missingIds.isNotEmpty()) {
        playlistRepository.removeTracksFromPlaylist(PlaylistRepository.LIST_ID_LOCAL, missingIds)
      }

      val added = playlistRepository.addTracksToPlaylist(
        listId = PlaylistRepository.LIST_ID_LOCAL,
        tracks = discovered,
        atTop = true,
      )
      val totalCount = playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_LOCAL).size
      val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
      _scanState.update {
        it.copy(
          isScanning = false,
          scannedCount = discovered.size,
          removedCount = missingIds.size,
          scanSeq = it.scanSeq + 1L,
          lastScanSilent = silent,
          lastSummary = "scanned=${discovered.size}, added=$added, removed=${missingIds.size}, total=$totalCount",
        )
      }
      appLogRepository?.log(
        LogLevel.INFO,
        LogCategory.DATA,
        "Local",
        "Scan finished: scanned=${discovered.size}, added=$added, removed=${missingIds.size}, total=$totalCount (${elapsedMs}ms)",
      )
      discovered.size
    } catch (e: Exception) {
      appLogRepository?.log(
        LogLevel.ERROR,
        LogCategory.DATA,
        "Local",
        "Scan failed: ${e.message ?: e.javaClass.simpleName}",
        e,
      )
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
    val startNs = System.nanoTime()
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

    val excludedDownloadsDir = runCatching { downloadsDirProvider().canonicalPath }
      .getOrElse { downloadsDirProvider().absolutePath }
    val candidates = LinkedHashMap<String, String>()
    collectSafTreeAudio(treeUri, candidates, maxDepth = 4, excludedDownloadsDir = excludedDownloadsDir)
    val discovered = ArrayList<MusicTrack>(candidates.size)
    for ((canonicalKey, playable) in candidates) {
      buildTrackFromAudio(canonicalKey, playable)?.let { discovered.add(it) }
    }
    val discoveredIds = discovered.mapTo(HashSet()) { it.id }
    val existingTracks = playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_LOCAL)
    val missingIds = findMissingLocalTrackIds(
      existingTracks = existingTracks,
      discoveredIds = discoveredIds,
      excludedDownloadsDir = excludedDownloadsDir,
      presenceChecker = ::checkLocalTrackPresence,
    )
    if (missingIds.isNotEmpty()) {
      playlistRepository.removeTracksFromPlaylist(PlaylistRepository.LIST_ID_LOCAL, missingIds)
    }
    val added = playlistRepository.addTracksToPlaylist(
      listId = PlaylistRepository.LIST_ID_LOCAL,
      tracks = discovered,
      atTop = true,
    )
    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
    _scanState.update {
      it.copy(
        scannedCount = discovered.size,
        removedCount = missingIds.size,
        scanSeq = it.scanSeq + 1L,
        lastScanSilent = false,
        lastSummary = "folder scanned=${discovered.size}, removed=${missingIds.size}",
      )
    }
    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.DATA,
      "Local",
      "SAF folder scan finished: scanned=${discovered.size}, added=$added, removed=${missingIds.size} (${elapsedMs}ms)",
    )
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
        context = appContext,
        filePath = path,
        title = cleanTitle,
        artist = cleanArtist,
        album = cleanAlbum,
        lyric = cleanLyric,
        extHint = track.localExt.orEmpty(),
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
    appLogRepository?.log(
      if (writeRes.fileUpdated) LogLevel.INFO else LogLevel.WARN,
      LogCategory.DATA,
      "Local",
      "Tag edit [${cleanTitle}]: fileUpdated=${writeRes.fileUpdated} (${writeRes.message})",
    )
    writeRes
  }

  private fun checkLocalTrackPresence(track: MusicTrack): LocalTrackPresence {
    val path = track.localFilePath?.trim().orEmpty()
    if (path.isEmpty()) return LocalTrackPresence.MISSING
    if (path.startsWith("content://")) {
      val uri = runCatching { Uri.parse(path) }.getOrNull() ?: return LocalTrackPresence.MISSING
      return try {
        val afd = appContext.contentResolver.openAssetFileDescriptor(uri, "r")
        if (afd != null) {
          afd.use { LocalTrackPresence.EXISTS }
        } else {
          LocalTrackPresence.MISSING
        }
      } catch (_: FileNotFoundException) {
        LocalTrackPresence.MISSING
      } catch (_: IllegalArgumentException) {
        LocalTrackPresence.MISSING
      } catch (_: SecurityException) {
        LocalTrackPresence.UNKNOWN
      } catch (_: Exception) {
        try {
          appContext.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
          )?.use { cursor ->
            if (cursor.moveToFirst()) LocalTrackPresence.EXISTS else LocalTrackPresence.MISSING
          } ?: LocalTrackPresence.UNKNOWN
        } catch (_: SecurityException) {
          LocalTrackPresence.UNKNOWN
        } catch (_: Exception) {
          LocalTrackPresence.UNKNOWN
        }
      }
    }

    val file = File(path)
    if (file.exists() && file.isFile) return LocalTrackPresence.EXISTS

    val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
    val privateRoots = listOfNotNull(
      appContext.filesDir,
      appContext.cacheDir,
      appContext.getExternalFilesDir(null),
      appContext.externalCacheDir,
    ).map { root -> runCatching { root.canonicalPath }.getOrDefault(root.absolutePath).trimEnd('/') }
    val isPrivateStorage = privateRoots.any { root ->
      canonical == root || canonical.startsWith("$root/")
    }
    if (!isPrivateStorage) {
      val mounted = Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED
      val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
      } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
      }
      val hasPermission = ContextCompat.checkSelfPermission(appContext, perm) ==
        PackageManager.PERMISSION_GRANTED
      if (!mounted || !hasPermission) {
        return LocalTrackPresence.UNKNOWN
      }
    }
    return LocalTrackPresence.MISSING
  }

  private fun queryMediaStoreAudio(
    out: LinkedHashMap<String, String>,
    excludedDownloadsDir: String,
  ) {
    try {
      val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        arrayOf(
          MediaStore.Audio.Media._ID,
          MediaStore.Audio.Media.DATA,
          MediaStore.Audio.Media.DISPLAY_NAME,
          MediaStore.Audio.Media.RELATIVE_PATH,
          MediaStore.Audio.Media.MIME_TYPE,
          MediaStore.Audio.Media.DURATION,
          MediaStore.Audio.Media.SIZE,
        )
      } else {
        arrayOf(
          MediaStore.Audio.Media._ID,
          MediaStore.Audio.Media.DATA,
          MediaStore.Audio.Media.DISPLAY_NAME,
          MediaStore.Audio.Media.MIME_TYPE,
          MediaStore.Audio.Media.DURATION,
          MediaStore.Audio.Media.SIZE,
        )
      }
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
        val displayNameCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
        val mimeCol = cursor.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
        val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
        } else {
          -1
        }
        val durCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
        while (cursor.moveToNext()) {
          val dur = if (durCol >= 0) cursor.getLong(durCol) else 0L
          if (dur in 1L..5_000L) continue
          val relPath = if (relPathCol >= 0) cursor.getString(relPathCol).orEmpty().trim() else ""
          if (relPath.isNotEmpty() && isExcludedDownloadPath(relPath, excludedDownloadsDir)) continue
          val rawPath = if (dataCol >= 0) cursor.getString(dataCol).orEmpty().trim() else ""
          if (rawPath.isNotEmpty() && isExcludedDownloadPath(rawPath, excludedDownloadsDir)) continue
          val displayName = if (displayNameCol >= 0) cursor.getString(displayNameCol).orEmpty().trim() else ""
          val mimeType = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty().trim() else ""
          val ext = (if (rawPath.isNotEmpty()) File(rawPath).extension else "")
            .ifBlank { displayName.substringAfterLast('.', "") }
            .lowercase(Locale.ROOT)
          if (!isSupportedMediaStoreAudio(ext, mimeType)) continue
          if (rawPath.isNotEmpty()) {
            val file = File(rawPath)
            if (file.isFile) {
              val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
              if (isExcludedDownloadPath(canonical, excludedDownloadsDir)) continue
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
    excludedDownloadsDir: String,
  ) {
    if (dir == null || maxDepth < 0 || !dir.isDirectory || !dir.canRead()) return
    val dirCanonical = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
    if (isExcludedDownloadPath(dirCanonical, excludedDownloadsDir)) return
    val files = dir.listFiles() ?: return
    for (file in files) {
      if (file.name.startsWith(".")) continue
      val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
      if (isExcludedDownloadPath(canonical, excludedDownloadsDir)) continue
      if (file.isDirectory) {
        collectDirectoryAudioFiles(file, out, maxDepth - 1, excludedDownloadsDir)
      } else if (file.isFile && file.length() >= 1024L) {
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext in SUPPORTED_EXTS) {
          out.putIfAbsent(canonical, file.absolutePath)
        }
      }
    }
  }

  private fun collectSafTreeAudio(
    treeUri: Uri,
    out: LinkedHashMap<String, String>,
    maxDepth: Int,
    excludedDownloadsDir: String,
  ) {
    if (maxDepth < 0) return
    val rootDocId = try {
      DocumentsContract.getTreeDocumentId(treeUri)
    } catch (_: Exception) {
      return
    }
    if (isExcludedDownloadPath(rootDocId, excludedDownloadsDir)) return
    walkSafChildren(treeUri, rootDocId, out, maxDepth, excludedDownloadsDir)
  }

  private fun walkSafChildren(
    treeUri: Uri,
    parentDocId: String,
    out: LinkedHashMap<String, String>,
    depthLeft: Int,
    excludedDownloadsDir: String,
  ) {
    if (depthLeft < 0) return
    if (isExcludedDownloadPath(parentDocId, excludedDownloadsDir)) return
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
          if (isExcludedDownloadPath(docId, excludedDownloadsDir)) continue
          val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
          val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
          val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
          if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
            walkSafChildren(treeUri, docId, out, depthLeft - 1, excludedDownloadsDir)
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
