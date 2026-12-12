package com.startips.xmusic.data.download

import android.content.Context
import android.os.Environment
import androidx.compose.runtime.Immutable
import com.startips.xmusic.data.local.LocalAudioTagEditor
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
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
) {
  companion object {
    private val INVALID_FILENAME_CHARS = Regex("""[\\/:*?"<>|\r\n\t\u0000]""")

    fun resolveDownloadsDir(context: Context): File {
      val root = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
      return File(root, "XmusicDownloads")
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
    get() = resolveDownloadsDir(appContext).apply { mkdirs() }

  private val jobIdGen = AtomicInteger(1000)
  private val semaphore = Semaphore(2)
  private val enqueueLock = Any()
  private val activeJobs = ConcurrentHashMap<String, Pair<Job, Int>>()

  private val _tasks = MutableStateFlow<List<DownloadTaskItem>>(emptyList())
  val tasks: StateFlow<List<DownloadTaskItem>> = _tasks.asStateFlow()

  var onDownloadedTracksRemoved: ((Collection<String>) -> Unit)? = null
  var onDownloadFilesChanged: (() -> Unit)? = null

  fun getDownloadsDirectory(): File = downloadsDir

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

      val existingFile = findLocalFileForTrack(track)
      if (existingFile != null) {
        val downloadedTrack = track.copy(
          localFilePath = existingFile.absolutePath,
          localExt = existingFile.extension.lowercase(Locale.ROOT),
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
            quality = qualityOverride ?: settingsRepository.settings.value.playQuality,
            status = DownloadStatus.COMPLETED,
            progress = 1f,
            bytesWritten = existingFile.length(),
            totalBytes = existingFile.length(),
            filePath = existingFile.absolutePath,
          ),
        )
        return
      }

      val targetQuality = qualityOverride ?: settingsRepository.settings.value.playQuality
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
            executeDownload(track, targetQuality, nativeJobId)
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

    val filesToDelete = if (deleteFile) {
      distinctTracks.mapNotNull { track ->
        val rawPath = track.localFilePath?.takeIf { it.isNotBlank() && !it.startsWith("content://") }
          ?: downloadedById[track.id]?.localFilePath?.takeIf { it.isNotBlank() && !it.startsWith("content://") }
        rawPath?.let { File(it.removePrefix("file://")) }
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

    if (deleteFile) {
      val rootDir = resolveDownloadsDir(appContext)
      scope.launch(Dispatchers.IO) {
        for (file in filesToDelete) {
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
        onDownloadFilesChanged?.invoke()
      }
    } else {
      onDownloadFilesChanged?.invoke()
    }
  }

  private suspend fun executeDownload(
    track: MusicTrack,
    preferredQuality: String,
    nativeJobId: Int,
  ) {
    try {
      updateTask(track.id) { it.copy(status = DownloadStatus.DOWNLOADING, errorMessage = null) }

      val (resolved, effectiveTrack) = resolveDownloadUrl(track, preferredQuality)
      val baseName = buildString {
        append(sanitizeFileName(track.name))
        if (track.singer.isNotBlank()) {
          append(" - ")
          append(sanitizeFileName(track.singer))
        }
      }

      var chosenExt = resolveAudioExtension(resolved.actualQuality, resolved.url, contentType = null)
      val tempTarget = File(downloadsDir, "${baseName}_${sanitizeFileName(track.songId)}.$chosenExt")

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

      if (!tempTarget.isFile || dlResult.bytesWritten < 1024L) {
        tempTarget.delete()
        throw IllegalStateException("Downloaded audio file is empty or too small")
      }

      val finalFile = if (!chosenExt.equals(tempTarget.extension, ignoreCase = true)) {
        val renamed = File(downloadsDir, "${baseName}_${sanitizeFileName(track.songId)}.$chosenExt")
        if (tempTarget.renameTo(renamed)) renamed else tempTarget
      } else {
        tempTarget
      }

      val lyricText = try {
        musicSdkRegistry.get(effectiveTrack.source)?.getLyric(effectiveTrack)?.lyric.orEmpty()
      } catch (_: Exception) {
        ""
      }

      val isFlacHeader = runCatching {
        finalFile.inputStream().use { ins ->
          val hdr = ByteArray(4)
          ins.read(hdr) == 4 &&
            hdr[0] == 'f'.code.toByte() &&
            hdr[1] == 'L'.code.toByte() &&
            hdr[2] == 'a'.code.toByte() &&
            hdr[3] == 'C'.code.toByte()
        }
      }.getOrDefault(false)

      if (!(isFlacHeader && !finalFile.extension.equals("flac", ignoreCase = true))) {
        LocalAudioTagEditor.writeTags(
          filePath = finalFile.absolutePath,
          title = track.name,
          artist = track.singer,
          album = track.albumName,
          lyric = lyricText,
        )
      }
      if (lyricText.isNotBlank()) {
        try {
          File(finalFile.parentFile, "${finalFile.nameWithoutExtension}.lrc")
            .writeText(lyricText, StandardCharsets.UTF_8)
        } catch (_: Exception) {
        }
      }

      val downloadedTrack = track.copy(
        localFilePath = finalFile.absolutePath,
        localExt = finalFile.extension.lowercase(Locale.ROOT),
        localLyric = lyricText.ifBlank { null },
      )
      playlistRepository.addTracksToPlaylist(
        listId = PlaylistRepository.LIST_ID_DOWNLOAD,
        tracks = listOf(downloadedTrack),
        atTop = true,
      )

      updateTask(track.id) {
        it.copy(
          track = downloadedTrack,
          quality = resolved.actualQuality,
          status = DownloadStatus.COMPLETED,
          progress = 1f,
          bytesWritten = finalFile.length(),
          totalBytes = finalFile.length(),
          filePath = finalFile.absolutePath,
          errorMessage = null,
        )
      }
      onDownloadFilesChanged?.invoke()
    } catch (ce: CancellationException) {
      updateTask(track.id) { it.copy(status = DownloadStatus.CANCELLED) }
      throw ce
    } catch (e: Exception) {
      updateTask(track.id) {
        it.copy(
          status = DownloadStatus.FAILED,
          errorMessage = e.message ?: "Download failed",
        )
      }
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
