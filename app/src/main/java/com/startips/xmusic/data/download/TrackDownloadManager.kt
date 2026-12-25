package com.startips.xmusic.data.download

import android.app.DownloadManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Immutable
import com.startips.xmusic.data.local.LocalAudioTagEditor
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.musicsdk.MusicSdkRegistry
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.script.ResolvedMusicUrl
import com.startips.xmusic.data.script.UserApiRepository
import com.startips.xmusic.data.script.UserApiStatus
import com.startips.xmusic.core.util.DownloadRequest
import com.startips.xmusic.core.util.NativeDownloadHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

enum class DownloadStatus {
  QUEUED,
  DOWNLOADING,
  COMPLETED,
  FAILED,
  CANCELLED,
}

@Immutable
data class DownloadTaskItem(
  val taskId: String,
  val track: MusicTrack,
  val quality: String,
  val status: DownloadStatus,
  val progress: Float = 0f,
  val bytesWritten: Long = 0L,
  val totalBytes: Long = 0L,
  val filePath: String? = null,
  val errorMessage: String? = null,
)

/**
 * Coordinates track downloads using [NativeDownloadHelper], embedded metadata/lyric tagging,
 * and persistence into [PlaylistRepository.LIST_ID_DOWNLOAD].
 */
class TrackDownloadManager(
  context: Context,
  private val downloadHelper: NativeDownloadHelper,
  private val userApiRepository: UserApiRepository,
  private val musicSdkRegistry: MusicSdkRegistry,
  private val playlistRepository: PlaylistRepository,
  private val settingsRepository: SettingsRepository,
  private val scope: CoroutineScope,
  private val appLogRepository: AppLogRepository? = null,
) {
  companion object {
    private val INVALID_FILENAME_CHARS = Regex("""[\\/:*?"<>|\r\n\t\u0000]""")
    const val PUBLIC_DOWNLOAD_SUBDIR = "Xmusic"
    const val PUBLIC_DOWNLOAD_RELATIVE_PATH = "Download/Xmusic"
    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    fun resolveDownloadsDir(context: Context): File {
      @Suppress("DEPRECATION")
      val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
      val root = publicDownloads
        ?: context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        ?: context.filesDir
      return File(root, PUBLIC_DOWNLOAD_SUBDIR)
    }

    fun resolveDisplayDownloadPath(): String = PUBLIC_DOWNLOAD_RELATIVE_PATH

    internal fun qualityRank(quality: String?): Int = when (quality?.trim()?.lowercase(Locale.ROOT)) {
      "flac24bit", "flac32bit", "master", "atmos", "hires" -> 4
      "flac", "ape", "wav", "alac" -> 3
      "320k" -> 2
      "128k" -> 1
      else -> 0
    }

    internal fun resolveExistingDownloadQuality(
      recordedQuality: String?,
      ext: String?,
      sizeBytes: Long = 0L,
      durationSec: Double = 0.0,
    ): String {
      if (qualityRank(recordedQuality) > 0) {
        return recordedQuality!!.trim().lowercase(Locale.ROOT)
      }
      val normalizedExt = ext?.trim()?.lowercase(Locale.ROOT).orEmpty()
      if (normalizedExt in setOf("flac", "ape", "wav", "alac")) return "flac"
      if (durationSec >= 10.0 && sizeBytes > 0L) {
        val approxKbps = (sizeBytes * 8.0) / (durationSec * 1000.0)
        if (approxKbps < 220.0) return "128k"
      }
      return "320k"
    }

    internal fun shouldUpgradeExistingDownload(existingQuality: String, targetQuality: String): Boolean =
      qualityRank(targetQuality) > qualityRank(existingQuality)

    internal fun shouldCommitUpgradedDownload(existingQuality: String?, actualQuality: String): Boolean =
      existingQuality == null || qualityRank(actualQuality) > qualityRank(existingQuality)

    internal fun resolveAudioMimeType(ext: String): String = when (ext.lowercase(Locale.ROOT)) {
      "flac" -> "audio/flac"
      "m4a", "mp4" -> "audio/mp4"
      "aac" -> "audio/aac"
      "ogg", "opus" -> "audio/ogg"
      "wav" -> "audio/wav"
      "ape" -> "audio/x-ape"
      else -> "audio/mpeg"
    }

    fun queryDownloadsStats(context: Context): Pair<Long, Int> {
      val appCtx = context.applicationContext
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val mediaStats = queryMediaStoreDownloadsStats(appCtx)
        if (mediaStats != null) return mediaStats
      }
      val dlDir = resolveDownloadsDir(appCtx)
      val dlFiles = if (dlDir.isDirectory) {
        dlDir.listFiles()?.filter {
          it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".tagtmp")
        }.orEmpty()
      } else {
        emptyList()
      }
      val totalBytes = dlFiles.sumOf { it.length() }
      val audioCount = dlFiles.count { !it.name.endsWith(".lrc", ignoreCase = true) }
      return totalBytes to audioCount
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun queryMediaStoreDownloadsStats(context: Context): Pair<Long, Int>? {
      return try {
        var totalBytes = 0L
        var audioCount = 0
        val projection = arrayOf(
          MediaStore.Downloads.DISPLAY_NAME,
          MediaStore.Downloads.SIZE,
        )
        val selection = "${MediaStore.Downloads.RELATIVE_PATH} = ? OR ${MediaStore.Downloads.RELATIVE_PATH} = ?"
        val selectionArgs = arrayOf("$PUBLIC_DOWNLOAD_RELATIVE_PATH/", PUBLIC_DOWNLOAD_RELATIVE_PATH)
        context.contentResolver.query(
          MediaStore.Downloads.EXTERNAL_CONTENT_URI,
          projection,
          selection,
          selectionArgs,
          null,
        )?.use { cursor ->
          val nameCol = cursor.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME)
          val sizeCol = cursor.getColumnIndex(MediaStore.Downloads.SIZE)
          while (cursor.moveToNext()) {
            val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
            if (name.endsWith(".part", ignoreCase = true) || name.endsWith(".tagtmp", ignoreCase = true)) {
              continue
            }
            val size = if (sizeCol >= 0) cursor.getLong(sizeCol).coerceAtLeast(0L) else 0L
            totalBytes += size
            if (!name.endsWith(".lrc", ignoreCase = true)) {
              audioCount++
            }
          }
        }
        totalBytes to audioCount
      } catch (_: Exception) {
        null
      }
    }

    fun hasDownloadsFolderContent(context: Context): Boolean {
      val appCtx = context.applicationContext
      if (resolveDownloadsDir(appCtx).isDirectory) return true
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val stats = queryMediaStoreDownloadsStats(appCtx)
        if (stats != null && (stats.first > 0L || stats.second > 0)) return true
      }
      return false
    }

    fun openDownloadsFolder(context: Context): Boolean {
      val hasSubdir = hasDownloadsFolderContent(context)
      val candidates = buildList {
        if (hasSubdir) {
          val xmusicDocUri = DocumentsContract.buildDocumentUri(
            EXTERNAL_STORAGE_AUTHORITY,
            "primary:$PUBLIC_DOWNLOAD_RELATIVE_PATH",
          )
          add(
            Intent(Intent.ACTION_VIEW).apply {
              setDataAndType(xmusicDocUri, DocumentsContract.Document.MIME_TYPE_DIR)
              addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
          )
        }
        val downloadsDocUri = DocumentsContract.buildDocumentUri(
          EXTERNAL_STORAGE_AUTHORITY,
          "primary:${Environment.DIRECTORY_DOWNLOADS}",
        )
        add(
          Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(downloadsDocUri, DocumentsContract.Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
          },
        )
        add(
          Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          },
        )
      }
      for (intent in candidates) {
        try {
          context.startActivity(intent)
          return true
        } catch (_: Exception) {
        }
      }
      return false
    }

    internal fun buildDownloadFileBaseName(
      name: String,
      singer: String,
      songId: String,
      maxUtf8Bytes: Int = 200,
    ): String {
      val safeSongId = sanitizeFileName(songId, maxUtf8Bytes = 48)
      val suffix = "_$safeSongId"
      val suffixBytes = suffix.toByteArray(StandardCharsets.UTF_8).size
      val baseBudget = (maxUtf8Bytes - suffixBytes).coerceAtLeast(16)
      val rawBase = buildString {
        append(sanitizeFileName(name, baseBudget))
        if (singer.isNotBlank()) {
          append(" - ")
          append(sanitizeFileName(singer, baseBudget))
        }
      }
      val cappedBase = sanitizeFileName(rawBase, maxUtf8Bytes = baseBudget)
      return "$cappedBase$suffix"
    }

    internal fun sanitizeFileName(raw: String, maxUtf8Bytes: Int = 96): String {
      val cleaned = INVALID_FILENAME_CHARS.replace(raw, "_")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .trim('.', ' ')
      val safe = cleaned.ifBlank { "track" }
      if (safe.toByteArray(StandardCharsets.UTF_8).size <= maxUtf8Bytes) return safe
      val sb = StringBuilder()
      var byteCount = 0
      var i = 0
      while (i < safe.length) {
        val cp = Character.codePointAt(safe, i)
        val charLen = Character.charCount(cp)
        val utf8Len = when {
          cp <= 0x7F -> 1
          cp <= 0x7FF -> 2
          cp <= 0xFFFF -> 3
          else -> 4
        }
        if (byteCount + utf8Len > maxUtf8Bytes) break
        sb.append(safe, i, i + charLen)
        byteCount += utf8Len
        i += charLen
      }
      return sb.toString().trim().trim('.', ' ').ifBlank { "track" }
    }

    internal fun resolveAudioExtension(
      quality: String,
      url: String,
      contentType: String?,
    ): String {
      val ct = contentType?.lowercase(Locale.ROOT).orEmpty()
      when {
        "flac" in ct -> return "flac"
        "mp4" in ct || "m4a" in ct || "aac" in ct -> return "m4a"
        "ogg" in ct -> return "ogg"
        "wav" in ct -> return "wav"
        "mpeg" in ct -> return "mp3"
      }
      val urlPath = url.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "")
        .lowercase(Locale.ROOT)
      if (urlPath in setOf("mp3", "flac", "m4a", "ogg", "wav", "ape", "aac")) {
        return urlPath
      }
      return when (quality.lowercase(Locale.ROOT)) {
        "flac", "flac24bit" -> "flac"
        "ape" -> "ape"
        "wav" -> "wav"
        else -> "mp3"
      }
    }

    internal fun isWithinDirectory(candidate: File, rootDir: File): Boolean {
      val candPath = runCatching { candidate.canonicalFile.toPath() }
        .getOrElse { candidate.absoluteFile.toPath().normalize() }
      val rootPath = runCatching { rootDir.canonicalFile.toPath() }
        .getOrElse { rootDir.absoluteFile.toPath().normalize() }
      return candPath.startsWith(rootPath) && candPath != rootPath
    }
  }

  private val appContext = context.applicationContext
  private val downloadsDir: File
    get() = resolveDownloadsDir(appContext)
  private val stagingDir: File
    get() = File(appContext.cacheDir, "download_staging").apply { mkdirs() }

  private val jobIdGen = AtomicInteger(1000)
  private val semaphore = Semaphore(2)
  private val enqueueLock = Any()
  private val activeJobs = ConcurrentHashMap<String, Pair<Job, Int>>()

  private val _tasks = MutableStateFlow<List<DownloadTaskItem>>(emptyList())
  val tasks: StateFlow<List<DownloadTaskItem>> = _tasks.asStateFlow()

  var onDownloadedTracksRemoved: ((Collection<String>) -> Unit)? = null
  var onDownloadFilesChanged: (() -> Unit)? = null

  fun getDownloadsDirectory(): File = downloadsDir

  data class LocalDownloadRef(
    val playablePathOrUri: String,
    val ext: String,
    val sizeBytes: Long,
    val displayName: String? = null,
    val quality: String? = null,
  )

  fun findLocalFileForTrack(track: MusicTrack): File? {
    track.localFilePath?.takeIf { !it.startsWith("content://") }?.let { path ->
      val f = File(path.removePrefix("file://"))
      if (f.isFile && f.length() >= 1024L) return f
    }
    val downloaded = playlistRepository.downloadedTracks.value.firstOrNull { it.id == track.id }
    val dlPath = downloaded?.localFilePath?.takeIf { !it.startsWith("content://") } ?: return null
    val f = File(dlPath.removePrefix("file://"))
    return f.takeIf { it.isFile && it.length() >= 1024L }
  }

  fun findLocalDownloadRefForTrack(track: MusicTrack): LocalDownloadRef? {
    val downloaded = playlistRepository.downloadedTracks.value.firstOrNull { it.id == track.id }
    val recordedQuality = track.localQuality?.takeIf { it.isNotBlank() }
      ?: downloaded?.localQuality?.takeIf { it.isNotBlank() }
    val candidates = listOfNotNull(
      track.localFilePath?.takeIf { it.isNotBlank() },
      downloaded?.localFilePath?.takeIf { it.isNotBlank() },
    ).distinct()
    for (candidate in candidates) {
      if (candidate.startsWith("content://")) {
        val ref = resolveContentDownloadRef(candidate, track.localExt ?: downloaded?.localExt)
        if (ref != null) return ref.copy(quality = recordedQuality)
      } else {
        val f = File(candidate.removePrefix("file://"))
        if (f.isFile && f.length() >= 1024L) {
          return LocalDownloadRef(
            playablePathOrUri = f.absolutePath,
            ext = f.extension.lowercase(Locale.ROOT).ifBlank { track.localExt ?: "mp3" },
            sizeBytes = f.length(),
            displayName = f.name,
            quality = recordedQuality,
          )
        }
      }
    }
    return null
  }

  fun findLocalPlayablePathForTrack(track: MusicTrack): String? =
    findLocalDownloadRefForTrack(track)?.playablePathOrUri

  private fun resolveContentDownloadRef(uriStr: String, fallbackExt: String?): LocalDownloadRef? {
    return try {
      val uri = Uri.parse(uriStr)
      var displayName: String? = null
      var sizeBytes = -1L
      appContext.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
        null,
        null,
        null,
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          val nameCol = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          val sizeCol = cursor.getColumnIndex(OpenableColumns.SIZE)
          if (nameCol >= 0) displayName = cursor.getString(nameCol)
          if (sizeCol >= 0 && !cursor.isNull(sizeCol)) sizeBytes = cursor.getLong(sizeCol)
        }
      }
      if (sizeBytes < 0L) {
        sizeBytes = appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
      }
      if (sizeBytes < 1024L) return null
      val ext = displayName?.substringAfterLast('.', "")
        ?.lowercase(Locale.ROOT)
        ?.takeIf { it.isNotBlank() }
        ?: fallbackExt?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() }
        ?: "mp3"
      LocalDownloadRef(
        playablePathOrUri = uriStr,
        ext = ext,
        sizeBytes = sizeBytes,
        displayName = displayName,
      )
    } catch (_: Exception) {
      null
    }
  }

  fun enqueueDownload(
    track: MusicTrack,
    qualityOverride: String? = null,
  ) {
    if (track.source == "local") return

    val jobToStart: Job = synchronized(enqueueLock) {
      if (activeJobs.containsKey(track.id)) return
      val existingActive = _tasks.value.firstOrNull {
        it.taskId == track.id && (it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING)
      }
      if (existingActive != null) return

      val targetQuality = qualityOverride ?: settingsRepository.settings.value.playQuality
      val existingRef = findLocalDownloadRefForTrack(track)
      val existingQuality = existingRef?.let {
        resolveExistingDownloadQuality(
          recordedQuality = it.quality,
          ext = it.ext,
          sizeBytes = it.sizeBytes,
          durationSec = track.durationSec,
        )
      }
      if (existingRef != null && existingQuality != null && !shouldUpgradeExistingDownload(existingQuality, targetQuality)) {
        val downloadedTrack = track.copy(
          localFilePath = existingRef.playablePathOrUri,
          localExt = existingRef.ext,
          localQuality = existingQuality,
        )
        playlistRepository.addTracksToPlaylist(
          listId = PlaylistRepository.LIST_ID_DOWNLOAD,
          tracks = listOf(downloadedTrack),
          atTop = true,
        )
        upsertTask(
          DownloadTaskItem(
            taskId = track.id,
            track = downloadedTrack,
            quality = existingQuality,
            status = DownloadStatus.COMPLETED,
            progress = 1f,
            bytesWritten = existingRef.sizeBytes,
            totalBytes = existingRef.sizeBytes,
            filePath = existingRef.playablePathOrUri,
          ),
        )
        return
      }

      val initial = DownloadTaskItem(
        taskId = track.id,
        track = track,
        quality = targetQuality,
        status = DownloadStatus.QUEUED,
        progress = 0f,
      )
      upsertTask(initial)

      val nativeJobId = jobIdGen.incrementAndGet()
      var entry: Pair<Job, Int>? = null
      val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
        try {
          semaphore.withPermit {
            executeDownload(
              track = track,
              preferredQuality = targetQuality,
              nativeJobId = nativeJobId,
              existingRef = existingRef,
              existingQuality = existingQuality,
            )
          }
        } finally {
          val e = entry
          if (e != null) {
            activeJobs.remove(track.id, e)
          } else {
            activeJobs.remove(track.id)
          }
        }
      }
      entry = job to nativeJobId
      activeJobs[track.id] = entry
      job
    }
    jobToStart.start()
  }

  fun enqueueBatch(tracks: List<MusicTrack>) {
    val nonLocalCount = tracks.count { it.source != "local" }
    if (nonLocalCount > 0) {
      appLogRepository?.log(
        LogLevel.INFO,
        LogCategory.DATA,
        "Download",
        "Enqueued batch download: $nonLocalCount track(s)",
      )
    }
    for (t in tracks) {
      if (t.source != "local") {
        enqueueDownload(t)
      }
    }
  }

  fun retryDownload(taskId: String) {
    val task = _tasks.value.firstOrNull { it.taskId == taskId } ?: return
    enqueueDownload(task.track, qualityOverride = task.quality)
  }

  fun cancelDownload(taskId: String) {
    val pair = activeJobs.remove(taskId)
    if (pair != null) {
      downloadHelper.stopDownload(pair.second)
      pair.first.cancel()
    }
    updateTask(taskId) {
      it.copy(status = DownloadStatus.CANCELLED)
    }
  }

  fun dismissTask(taskId: String) {
    _tasks.update { list -> list.filterNot { it.taskId == taskId } }
  }

  fun deleteDownloadedTrack(track: MusicTrack, deleteFile: Boolean = true) {
    deleteDownloadedTracks(listOf(track), deleteFile)
  }

  fun deleteDownloadedTracks(tracks: List<MusicTrack>, deleteFile: Boolean = true) {
    val distinctTracks = tracks.distinctBy { it.id }
    if (distinctTracks.isEmpty()) return

    val ids = distinctTracks.map { it.id }
    val idSet = ids.toHashSet()
    val downloadedById = playlistRepository.downloadedTracks.value.associateBy { it.id }

    val targetsToDelete = if (deleteFile) {
      distinctTracks.mapNotNull { track ->
        track.localFilePath?.takeIf { it.isNotBlank() }
          ?: downloadedById[track.id]?.localFilePath?.takeIf { it.isNotBlank() }
      }
    } else {
      emptyList()
    }

    for (id in ids) {
      activeJobs.remove(id)?.let { pair ->
        downloadHelper.stopDownload(pair.second)
        pair.first.cancel()
      }
    }

    playlistRepository.removeTracksFromPlaylist(PlaylistRepository.LIST_ID_DOWNLOAD, ids)
    playlistRepository.clearDownloadedLocalFilePaths(ids)
    _tasks.update { list -> list.filterNot { it.taskId in idSet } }
    onDownloadedTracksRemoved?.invoke(ids)
    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.DATA,
      "Download",
      "Removed ${distinctTracks.size} downloaded track(s) (deleteFile=$deleteFile)",
    )

    if (deleteFile) {
      val rootDir = resolveDownloadsDir(appContext)
      scope.launch(Dispatchers.IO) {
        for (rawTarget in targetsToDelete) {
          if (rawTarget.startsWith("content://")) {
            deleteMediaStoreDownloadAndLyric(rawTarget)
          } else {
            val file = File(rawTarget.removePrefix("file://"))
            if (!isWithinDirectory(file, rootDir)) continue
            try {
              val lrcFile = File(file.parentFile, "${file.nameWithoutExtension}.lrc")
              if (isWithinDirectory(lrcFile, rootDir) && lrcFile.exists()) {
                lrcFile.delete()
              }
              val partFile = File("${file.absolutePath}.part")
              if (isWithinDirectory(partFile, rootDir) && partFile.exists()) {
                partFile.delete()
              }
              if (file.exists()) {
                file.delete()
              }
            } catch (_: Exception) {
            }
          }
        }
        onDownloadFilesChanged?.invoke()
      }
    } else {
      onDownloadFilesChanged?.invoke()
    }
  }

  private fun deleteMediaStoreDownloadAndLyric(uriStr: String) {
    try {
      val uri = Uri.parse(uriStr)
      if (uri.authority != MediaStore.AUTHORITY) return
      var displayName: String? = null
      appContext.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null,
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (idx >= 0) displayName = cursor.getString(idx)
        }
      }
      appContext.contentResolver.delete(uri, null, null)

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !displayName.isNullOrBlank()) {
        val baseName = displayName!!.substringBeforeLast('.')
        if (baseName.isNotBlank()) {
          deleteExistingMediaStoreDownload(displayName = "$baseName.lrc")
        }
      }
    } catch (_: Exception) {
    }
  }

  private suspend fun executeDownload(
    track: MusicTrack,
    preferredQuality: String,
    nativeJobId: Int,
    existingRef: LocalDownloadRef? = null,
    existingQuality: String? = null,
  ) {
    var stagedTempFile: File? = null
    var stagedFinalFile: File? = null
    try {
      updateTask(track.id) { it.copy(status = DownloadStatus.DOWNLOADING, errorMessage = null) }

      val (resolved, effectiveTrack) = resolveDownloadUrl(track, preferredQuality)
      // Downgrade / no-op guard: if source could not supply a strictly higher quality than
      // what is already downloaded, keep the existing file and skip network transfer.
      if (existingRef != null && !shouldCommitUpgradedDownload(existingQuality, resolved.actualQuality)) {
        val keptQuality = existingQuality ?: resolveExistingDownloadQuality(
          existingRef.quality, existingRef.ext, existingRef.sizeBytes, track.durationSec,
        )
        val keptTrack = track.copy(
          localFilePath = existingRef.playablePathOrUri,
          localExt = existingRef.ext,
          localQuality = keptQuality,
        )
        updateTask(track.id) {
          it.copy(
            track = keptTrack,
            quality = keptQuality,
            status = DownloadStatus.COMPLETED,
            progress = 1f,
            bytesWritten = existingRef.sizeBytes,
            totalBytes = existingRef.sizeBytes,
            filePath = existingRef.playablePathOrUri,
            errorMessage = null,
          )
        }
        return
      }
      val fileBaseName = buildDownloadFileBaseName(track.name, track.singer, track.songId)

      var chosenExt = resolveAudioExtension(resolved.actualQuality, resolved.url, contentType = null)
      val tempTarget = File(stagingDir, "${fileBaseName}_${nativeJobId}.$chosenExt")
      stagedTempFile = tempTarget

      val dlResult = downloadHelper.downloadFile(
        request = DownloadRequest(
          jobId = nativeJobId,
          fromUrl = resolved.url,
          toFile = tempTarget.absolutePath,
        ),
        onBegin = { info ->
          val headerCt = info.headers.entries.firstOrNull {
            it.key.equals("Content-Type", ignoreCase = true)
          }?.value
          chosenExt = resolveAudioExtension(resolved.actualQuality, resolved.url, headerCt)
          updateTask(track.id) {
            it.copy(totalBytes = info.contentLength.coerceAtLeast(0L))
          }
        },
        onProgress = { prog ->
          val pct = if (prog.contentLength > 0L) {
            (prog.bytesWritten.toFloat() / prog.contentLength.toFloat()).coerceIn(0f, 0.99f)
          } else {
            0f
          }
          updateTask(track.id) {
            it.copy(
              bytesWritten = prog.bytesWritten,
              totalBytes = prog.contentLength.coerceAtLeast(0L),
              progress = pct,
            )
          }
        },
      )

      currentCoroutineContext().ensureActive()

      if (!tempTarget.isFile || dlResult.bytesWritten < 1024L) {
        tempTarget.delete()
        throw IllegalStateException("Downloaded audio file is empty or too small")
      }

      val taggedFile = if (!chosenExt.equals(tempTarget.extension, ignoreCase = true)) {
        val renamed = File(stagingDir, "${fileBaseName}_${nativeJobId}.$chosenExt")
        if (tempTarget.renameTo(renamed)) renamed else tempTarget
      } else {
        tempTarget
      }
      stagedFinalFile = taggedFile

      val lyricText = try {
        musicSdkRegistry.get(effectiveTrack.source)?.getLyric(effectiveTrack)?.lyric.orEmpty()
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
        ""
      }

      currentCoroutineContext().ensureActive()

      val sniffedExt = LocalAudioTagEditor.sniffAudioContainerExtension(taggedFile)
      val effectiveExt = (sniffedExt ?: taggedFile.extension.lowercase(Locale.ROOT).ifBlank { chosenExt.lowercase(Locale.ROOT) })
      val normalizedFile = if (!effectiveExt.equals(taggedFile.extension, ignoreCase = true)) {
        val renamed = File(stagingDir, "${fileBaseName}_${nativeJobId}.$effectiveExt")
        if (taggedFile.renameTo(renamed)) {
          stagedFinalFile = renamed
          renamed
        } else {
          taggedFile
        }
      } else {
        taggedFile
      }
      if (effectiveExt == "mp3" || effectiveExt == "flac") {
        LocalAudioTagEditor.writeTags(
          filePath = normalizedFile.absolutePath,
          title = track.name,
          artist = track.singer,
          album = track.albumName,
          lyric = lyricText,
        )
      }

      currentCoroutineContext().ensureActive()

      val finalFileName = "$fileBaseName.$effectiveExt"
      val finalBytes = normalizedFile.length()
      val storedPathOrUri = publishDownloadedFiles(
        stagedAudioFile = normalizedFile,
        finalFileName = finalFileName,
        finalBaseName = fileBaseName,
        ext = effectiveExt,
        lyricText = lyricText,
      )

      val downloadedTrack = track.copy(
        localFilePath = storedPathOrUri,
        localExt = effectiveExt,
        localQuality = resolved.actualQuality,
        localLyric = lyricText.ifBlank { null },
      )
      val addedCount = playlistRepository.addTracksToPlaylist(
        listId = PlaylistRepository.LIST_ID_DOWNLOAD,
        tracks = listOf(downloadedTrack),
        atTop = true,
      )
      if (addedCount == 0 || existingRef != null) {
        playlistRepository.updateTrackMetadata(downloadedTrack)
      }
      // Clean up superseded lower-quality audio file only (preserve shared sibling .lrc).
      if (existingRef != null && existingRef.playablePathOrUri != storedPathOrUri) {
        val oldRef = existingRef.playablePathOrUri
        runCatching {
          if (oldRef.startsWith("content://")) {
            appContext.contentResolver.delete(Uri.parse(oldRef), null, null)
          } else {
            val oldFile = File(oldRef.removePrefix("file://"))
            val dlCanonical = downloadsDir.canonicalPath
            val oldCanonical = oldFile.canonicalPath
            if (oldFile.isFile && (oldCanonical == dlCanonical || oldCanonical.startsWith("$dlCanonical${File.separator}"))) {
              oldFile.delete()
            }
          }
        }
      }

      updateTask(track.id) {
        it.copy(
          track = downloadedTrack,
          quality = resolved.actualQuality,
          status = DownloadStatus.COMPLETED,
          progress = 1f,
          bytesWritten = finalBytes,
          totalBytes = finalBytes,
          filePath = storedPathOrUri,
          errorMessage = null,
        )
      }
      val srcTag = if (effectiveTrack.source != track.source) {
        "${track.source}->${effectiveTrack.source}"
      } else {
        track.source
      }
      appLogRepository?.log(
        LogLevel.INFO,
        LogCategory.DATA,
        "Download",
        "Completed [$srcTag] ${track.name} (${resolved.actualQuality}, ${AppLogRepository.formatByteSize(finalBytes)})",
      )
      onDownloadFilesChanged?.invoke()
    } catch (ce: CancellationException) {
      updateTask(track.id) { it.copy(status = DownloadStatus.CANCELLED) }
      throw ce
    } catch (e: Exception) {
      appLogRepository?.log(
        LogLevel.ERROR,
        LogCategory.DATA,
        "Download",
        "Failed [${track.source}] ${track.name} ($preferredQuality): ${e.message ?: e.javaClass.simpleName}",
        e,
      )
      updateTask(track.id) {
        it.copy(
          status = DownloadStatus.FAILED,
          errorMessage = e.message ?: "Download failed",
        )
      }
    } finally {
      listOfNotNull(stagedTempFile, stagedFinalFile).distinct().forEach { f ->
        runCatching {
          File("${f.absolutePath}.part").delete()
          File(f.parentFile, "${f.nameWithoutExtension}.lrc").delete()
          f.delete()
        }
      }
    }
  }

  private fun publishDownloadedFiles(
    stagedAudioFile: File,
    finalFileName: String,
    finalBaseName: String,
    ext: String,
    lyricText: String,
  ): String {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val audioUri = publishToMediaStoreDownloads(
        sourceFile = stagedAudioFile,
        displayName = finalFileName,
        mimeType = resolveAudioMimeType(ext),
      )
      if (lyricText.isNotBlank()) {
        runCatching {
          publishTextToMediaStoreDownloads(
            displayName = "$finalBaseName.lrc",
            content = lyricText,
          )
        }
      }
      return audioUri.toString()
    }

    val targetDir = downloadsDir.apply { mkdirs() }
    val destFile = File(targetDir, finalFileName)
    FileInputStream(stagedAudioFile).use { ins ->
      FileOutputStream(destFile).use { outs ->
        ins.copyTo(outs, bufferSize = 64 * 1024)
      }
    }
    if (lyricText.isNotBlank()) {
      runCatching {
        File(targetDir, "$finalBaseName.lrc").writeText(lyricText, StandardCharsets.UTF_8)
      }
    }
    return destFile.absolutePath
  }

  @RequiresApi(Build.VERSION_CODES.Q)
  private fun publishToMediaStoreDownloads(
    sourceFile: File,
    displayName: String,
    mimeType: String,
  ): Uri {
    deleteExistingMediaStoreDownload(displayName)
    val resolver = appContext.contentResolver
    val values = ContentValues().apply {
      put(MediaStore.Downloads.DISPLAY_NAME, displayName)
      put(MediaStore.Downloads.MIME_TYPE, mimeType)
      put(MediaStore.Downloads.RELATIVE_PATH, PUBLIC_DOWNLOAD_RELATIVE_PATH)
      put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
      ?: throw IllegalStateException("Failed to create download entry in $PUBLIC_DOWNLOAD_RELATIVE_PATH")
    try {
      resolver.openOutputStream(uri, "w")?.use { outs ->
        FileInputStream(sourceFile).use { ins ->
          ins.copyTo(outs, bufferSize = 64 * 1024)
        }
      } ?: throw IllegalStateException("Failed to open output stream for $displayName")
      val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
      resolver.update(uri, done, null, null)
      return uri
    } catch (e: Exception) {
      runCatching { resolver.delete(uri, null, null) }
      throw e
    }
  }

  @RequiresApi(Build.VERSION_CODES.Q)
  private fun publishTextToMediaStoreDownloads(
    displayName: String,
    content: String,
  ) {
    deleteExistingMediaStoreDownload(displayName)
    val resolver = appContext.contentResolver
    val values = ContentValues().apply {
      put(MediaStore.Downloads.DISPLAY_NAME, displayName)
      // Use application/octet-stream so MediaStore preserves the exact .lrc extension instead of appending .txt
      put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
      put(MediaStore.Downloads.RELATIVE_PATH, PUBLIC_DOWNLOAD_RELATIVE_PATH)
      put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
    try {
      resolver.openOutputStream(uri, "w")?.use { outs ->
        outs.write(content.toByteArray(StandardCharsets.UTF_8))
      }
      val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
      resolver.update(uri, done, null, null)
    } catch (_: Exception) {
      runCatching { resolver.delete(uri, null, null) }
    }
  }

  @RequiresApi(Build.VERSION_CODES.Q)
  private fun deleteExistingMediaStoreDownload(displayName: String) {
    try {
      val resolver = appContext.contentResolver
      val selection =
        "(${MediaStore.Downloads.RELATIVE_PATH} = ? OR ${MediaStore.Downloads.RELATIVE_PATH} = ?) AND ${MediaStore.Downloads.DISPLAY_NAME} = ?"
      val selectionArgs = arrayOf("$PUBLIC_DOWNLOAD_RELATIVE_PATH/", PUBLIC_DOWNLOAD_RELATIVE_PATH, displayName)
      resolver.query(
        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.Downloads._ID),
        selection,
        selectionArgs,
        null,
      )?.use { cursor ->
        val idCol = cursor.getColumnIndex(MediaStore.Downloads._ID)
        while (cursor.moveToNext()) {
          if (idCol >= 0) {
            val id = cursor.getLong(idCol)
            val existingUri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
            runCatching { resolver.delete(existingUri, null, null) }
          }
        }
      }
    } catch (_: Exception) {
    }
  }

  private suspend fun resolveDownloadUrl(
    track: MusicTrack,
    preferredQuality: String,
  ): Pair<ResolvedMusicUrl, MusicTrack> {
    val firstErr = try {
      return userApiRepository.resolveMusicUrl(
        track = track,
        preferredQuality = preferredQuality,
        forceRefresh = false,
      ) to track
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      e
    }

    val status = userApiRepository.status.value
    val allowed = if (status is UserApiStatus.Ready) {
      status.sources.filterValues { "musicUrl" in it.actions }.keys.filter { it != track.source }.toSet()
    } else {
      emptySet()
    }
    if (allowed.isEmpty()) throw firstErr

    val alternatives = try {
      musicSdkRegistry.findOtherSources(track, allowedSources = allowed)
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Exception) {
      emptyList()
    }
    for (alt in alternatives) {
      try {
        val resolved = userApiRepository.resolveMusicUrl(
          track = alt,
          preferredQuality = preferredQuality,
          forceRefresh = false,
        )
        return resolved to alt
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
      }
    }
    throw firstErr
  }

  private fun upsertTask(item: DownloadTaskItem) {
    _tasks.update { list ->
      val idx = list.indexOfFirst { it.taskId == item.taskId }
      if (idx >= 0) {
        list.toMutableList().apply { set(idx, item) }
      } else {
        listOf(item) + list
      }
    }
  }

  private fun updateTask(taskId: String, transform: (DownloadTaskItem) -> DownloadTaskItem) {
    _tasks.update { list ->
      list.map { if (it.taskId == taskId) transform(it) else it }
    }
  }
}
