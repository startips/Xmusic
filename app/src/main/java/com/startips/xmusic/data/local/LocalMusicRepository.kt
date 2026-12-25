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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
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
    const val KEY_SCAN_CACHE = "@local_scan_meta_cache_v1"

    internal data class LocalFileFingerprint(
      val lastModifiedMs: Long,
      val sizeBytes: Long,
      val lrcModifiedMs: Long = 0L,
      val lrcSizeBytes: Long = 0L,
    ) {
      val isValid: Boolean get() = lastModifiedMs > 0L && sizeBytes > 0L
    }

    internal data class ScannedCandidate(
      val playablePathOrUri: String,
      val fingerprint: LocalFileFingerprint?,
    )

    internal fun parseScanCacheJson(raw: String?): MutableMap<String, LocalFileFingerprint> {
      val out = HashMap<String, LocalFileFingerprint>()
      if (raw.isNullOrBlank()) return out
      runCatching {
        val obj = JSONObject(raw)
        val keys = obj.keys()
        while (keys.hasNext()) {
          val k = keys.next()
          val item = obj.optJSONObject(k) ?: continue
          out[k] = LocalFileFingerprint(
            lastModifiedMs = item.optLong("m", 0L),
            sizeBytes = item.optLong("s", 0L),
            lrcModifiedMs = item.optLong("lm", 0L),
            lrcSizeBytes = item.optLong("ls", 0L),
          )
        }
      }
      return out
    }

    internal fun serializeScanCacheJson(cache: Map<String, LocalFileFingerprint>): String {
      val obj = JSONObject()
      for ((k, fp) in cache) {
        if (!fp.isValid) continue
        obj.put(
          k,
          JSONObject()
            .put("m", fp.lastModifiedMs)
            .put("s", fp.sizeBytes)
            .put("lm", fp.lrcModifiedMs)
            .put("ls", fp.lrcSizeBytes),
        )
      }
      return obj.toString()
    }

    internal fun canReuseCachedTrack(
      existing: MusicTrack?,
      playablePathOrUri: String,
      cachedFp: LocalFileFingerprint?,
      currentFp: LocalFileFingerprint?,
    ): Boolean {
      return existing != null &&
        existing.localFilePath == playablePathOrUri &&
        cachedFp != null &&
        currentFp != null &&
        currentFp.isValid &&
        cachedFp == currentFp
    }

    private fun computeFileFingerprint(file: File): LocalFileFingerprint {
      val lrcFile = File(file.parentFile, "${file.nameWithoutExtension}.lrc")
      val hasLrc = lrcFile.isFile
      return LocalFileFingerprint(
        lastModifiedMs = file.lastModified(),
        sizeBytes = file.length(),
        lrcModifiedMs = if (hasLrc) lrcFile.lastModified() else 0L,
        lrcSizeBytes = if (hasLrc) lrcFile.length() else 0L,
      )
    }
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
  private val scanMutex = Mutex()
  private val metaLock = Any()
  private var foldersMutated = false
  private var scanCacheLoaded = false
  private val fingerprintCache = HashMap<String, LocalFileFingerprint>()

  private val _scanState = MutableStateFlow(LocalScanState())
  val scanState: StateFlow<LocalScanState> = _scanState.asStateFlow()

  init {
    scope.launch(storageEngine.ioWriteDispatcher) {
      val folders = parseFoldersJson(runCatching { storageEngine.getItem(KEY_MANAGED_FOLDERS) }.getOrNull())
      val cache = parseScanCacheJson(runCatching { storageEngine.getItem(KEY_SCAN_CACHE) }.getOrNull())
      synchronized(metaLock) {
        if (!foldersMutated) {
          _scanState.update { it.copy(managedFolders = folders) }
        }
        if (!scanCacheLoaded) {
          fingerprintCache.putAll(cache)
          scanCacheLoaded = true
        }
      }
    }
  }

  private suspend fun ensureScanCacheLoaded() {
    if (synchronized(metaLock) { scanCacheLoaded }) return
    val loaded = withContext(storageEngine.ioWriteDispatcher) {
      parseScanCacheJson(runCatching { storageEngine.getItem(KEY_SCAN_CACHE) }.getOrNull())
    }
    synchronized(metaLock) {
      if (!scanCacheLoaded) {
        loaded.forEach { (k, v) -> fingerprintCache.putIfAbsent(k, v) }
        scanCacheLoaded = true
      }
    }
  }

  private suspend fun persistFingerprintCacheIfDirty(dirty: Boolean) {
    if (!dirty) return
    val json = synchronized(metaLock) { serializeScanCacheJson(fingerprintCache) }
    withContext(storageEngine.ioWriteDispatcher) {
      runCatching { storageEngine.setItem(KEY_SCAN_CACHE, json) }
    }
  }

  suspend fun scanLocalAudio(
    extraDirectories: List<File> = emptyList(),
    silent: Boolean = false,
  ): Int = withContext(Dispatchers.IO) {
    if (!scanMutex.tryLock()) return@withContext 0
    val startNs = System.nanoTime()
    _scanState.update { it.copy(isScanning = true, errorMessage = null) }
    try {
      playlistRepository.awaitInitialHydration()
      ensureScanCacheLoaded()
      val candidates = LinkedHashMap<String, ScannedCandidate>()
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

      val existingTracks = playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_LOCAL)
      val existingById = existingTracks.associateBy { it.id }
      val discovered = ArrayList<MusicTrack>(candidates.size)
      var cacheDirty = false

      for ((canonicalKey, candidate) in candidates) {
        val trackId = buildLocalTrackId(canonicalKey)
        val existing = existingById[trackId]
        val cachedFp = synchronized(metaLock) { fingerprintCache[trackId] }
        if (canReuseCachedTrack(existing, candidate.playablePathOrUri, cachedFp, candidate.fingerprint)) {
          discovered.add(existing!!)
          continue
        }
        val rebuilt = buildTrackFromAudio(canonicalKey, candidate.playablePathOrUri) ?: continue
        discovered.add(rebuilt)
        if (existing != null && existing != rebuilt) {
          playlistRepository.updateTrackMetadata(rebuilt, listIds = listOf(PlaylistRepository.LIST_ID_LOCAL))
        }
        synchronized(metaLock) {
          val fp = candidate.fingerprint
          if (fp != null && fp.isValid) {
            if (fingerprintCache[trackId] != fp) {
              fingerprintCache[trackId] = fp
              cacheDirty = true
            }
          } else if (fingerprintCache.remove(trackId) != null) {
            cacheDirty = true
          }
        }
      }

      val discoveredIds = discovered.mapTo(HashSet()) { it.id }
      val missingIds = findMissingLocalTrackIds(
        existingTracks = existingTracks,
        discoveredIds = discoveredIds,
        excludedDownloadsDir = excludedDownloadsDir,
        presenceChecker = ::checkLocalTrackPresence,
      )
      if (missingIds.isNotEmpty()) {
        playlistRepository.removeTracksFromPlaylist(PlaylistRepository.LIST_ID_LOCAL, missingIds)
        synchronized(metaLock) {
          for (mid in missingIds) {
            if (fingerprintCache.remove(mid) != null) cacheDirty = true
          }
        }
      }
      persistFingerprintCacheIfDirty(cacheDirty)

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
    } catch (ce: CancellationException) {
      throw ce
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
    } finally {
      _scanState.update { it.copy(isScanning = false) }
      scanMutex.unlock()
    }
  }

  suspend fun scanTreeUri(treeUri: Uri): Int = withContext(Dispatchers.IO) {
    scanMutex.withLock {
      val startNs = System.nanoTime()
      _scanState.update { it.copy(isScanning = true, errorMessage = null) }
      try {
        playlistRepository.awaitInitialHydration()
        ensureScanCacheLoaded()
        try {
          val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
          appContext.contentResolver.takePersistableUriPermission(treeUri, takeFlags)
        } catch (_: Exception) {
        }
        val uriStr = treeUri.toString()
        val updatedFolders = synchronized(metaLock) {
          foldersMutated = true
          val next = (_scanState.value.managedFolders + uriStr).distinct()
          _scanState.update { it.copy(managedFolders = next) }
          next
        }
        val arr = JSONArray()
        updatedFolders.forEach { arr.put(it) }
        withContext(storageEngine.ioWriteDispatcher) {
          storageEngine.setItem(KEY_MANAGED_FOLDERS, arr.toString())
        }

        val excludedDownloadsDir = runCatching { downloadsDirProvider().canonicalPath }
          .getOrElse { downloadsDirProvider().absolutePath }
        val candidates = LinkedHashMap<String, ScannedCandidate>()
        collectSafTreeAudio(treeUri, candidates, maxDepth = 4, excludedDownloadsDir = excludedDownloadsDir)

        val existingTracks = playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_LOCAL)
        val existingById = existingTracks.associateBy { it.id }
        val discovered = ArrayList<MusicTrack>(candidates.size)
        var cacheDirty = false

        for ((canonicalKey, candidate) in candidates) {
          val trackId = buildLocalTrackId(canonicalKey)
          val existing = existingById[trackId]
          val cachedFp = synchronized(metaLock) { fingerprintCache[trackId] }
          if (canReuseCachedTrack(existing, candidate.playablePathOrUri, cachedFp, candidate.fingerprint)) {
            discovered.add(existing!!)
            continue
          }
          val rebuilt = buildTrackFromAudio(canonicalKey, candidate.playablePathOrUri) ?: continue
          discovered.add(rebuilt)
          if (existing != null && existing != rebuilt) {
            playlistRepository.updateTrackMetadata(rebuilt, listIds = listOf(PlaylistRepository.LIST_ID_LOCAL))
          }
          synchronized(metaLock) {
            val fp = candidate.fingerprint
            if (fp != null && fp.isValid) {
              if (fingerprintCache[trackId] != fp) {
                fingerprintCache[trackId] = fp
                cacheDirty = true
              }
            } else if (fingerprintCache.remove(trackId) != null) {
              cacheDirty = true
            }
          }
        }
        val discoveredIds = discovered.mapTo(HashSet()) { it.id }
        val missingIds = findMissingLocalTrackIds(
          existingTracks = existingTracks,
          discoveredIds = discoveredIds,
          excludedDownloadsDir = excludedDownloadsDir,
          presenceChecker = ::checkLocalTrackPresence,
        )
        if (missingIds.isNotEmpty()) {
          playlistRepository.removeTracksFromPlaylist(PlaylistRepository.LIST_ID_LOCAL, missingIds)
          synchronized(metaLock) {
            for (mid in missingIds) {
              if (fingerprintCache.remove(mid) != null) cacheDirty = true
            }
          }
        }
        persistFingerprintCacheIfDirty(cacheDirty)
        val added = playlistRepository.addTracksToPlaylist(
          listId = PlaylistRepository.LIST_ID_LOCAL,
          tracks = discovered,
          atTop = true,
        )
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        _scanState.update {
          it.copy(
            isScanning = false,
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
      } finally {
        _scanState.update { it.copy(isScanning = false) }
      }
    }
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
    if (writeRes.fileUpdated && !path.isNullOrBlank() && !path.startsWith("content://")) {
      val file = File(path.removePrefix("file://"))
      if (file.isFile) {
        val fp = computeFileFingerprint(file)
        if (fp.isValid) {
          synchronized(metaLock) { fingerprintCache[track.id] = fp }
          persistFingerprintCacheIfDirty(true)
        }
      }
    }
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
    out: LinkedHashMap<String, ScannedCandidate>,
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
          MediaStore.Audio.Media.DATE_MODIFIED,
        )
      } else {
        arrayOf(
          MediaStore.Audio.Media._ID,
          MediaStore.Audio.Media.DATA,
          MediaStore.Audio.Media.DISPLAY_NAME,
          MediaStore.Audio.Media.MIME_TYPE,
          MediaStore.Audio.Media.DURATION,
          MediaStore.Audio.Media.SIZE,
          MediaStore.Audio.Media.DATE_MODIFIED,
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
        val sizeCol = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
        val modCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATE_MODIFIED)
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
              out.putIfAbsent(canonical, ScannedCandidate(file.absolutePath, computeFileFingerprint(file)))
              continue
            }
          }
          if (idCol >= 0) {
            val id = cursor.getLong(idCol)
            val contentUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id).toString()
            val rowSize = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else 0L
            val rowModMs = if (modCol >= 0 && !cursor.isNull(modCol)) cursor.getLong(modCol) * 1000L else 0L
            val fp = if (rowSize > 0L && rowModMs > 0L) LocalFileFingerprint(rowModMs, rowSize) else null
            out.putIfAbsent(contentUri, ScannedCandidate(contentUri, fp))
          }
        }
      }
    } catch (_: SecurityException) {
    } catch (_: Exception) {
    }
  }

  private fun collectDirectoryAudioFiles(
    dir: File?,
    out: LinkedHashMap<String, ScannedCandidate>,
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
          out.putIfAbsent(canonical, ScannedCandidate(file.absolutePath, computeFileFingerprint(file)))
        }
      }
    }
  }

  private fun collectSafTreeAudio(
    treeUri: Uri,
    out: LinkedHashMap<String, ScannedCandidate>,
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
    out: LinkedHashMap<String, ScannedCandidate>,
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
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
      )
      appContext.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
        val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
        val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
        val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        while (cursor.moveToNext()) {
          val docId = if (idIdx >= 0) cursor.getString(idIdx).orEmpty() else continue
          if (isExcludedDownloadPath(docId, excludedDownloadsDir)) continue
          val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
          val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
          val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
          val modMs = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
          if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
            walkSafChildren(treeUri, docId, out, depthLeft - 1, excludedDownloadsDir)
          } else {
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val isAudio = mime.startsWith("audio/") || ext in SUPPORTED_EXTS
            if (isAudio && (size <= 0L || size >= 1024L)) {
              val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString()
              val fp = if (size > 0L && modMs > 0L) LocalFileFingerprint(modMs, size) else null
              out.putIfAbsent(docUri, ScannedCandidate(docUri, fp))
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
