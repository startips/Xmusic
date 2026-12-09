package com.startips.xmusic.data.log

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Immutable
import androidx.core.content.FileProvider
import com.startips.xmusic.data.storage.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class LogLevel(val code: String) {
  INFO("I"),
  WARN("W"),
  ERROR("E"),
  ;

  companion object {
    fun fromToken(token: String): LogLevel = when (token.trim().uppercase(Locale.ROOT)) {
      "E", "ERROR" -> ERROR
      "W", "WARN", "WARNING" -> WARN
      else -> INFO
    }
  }
}

enum class LogCategory(val id: String) {
  APP("APP"),
  PLAYBACK("PLAY"),
  USER_API("API"),
  SYNC("SYNC"),
  CRASH("CRASH"),
  ;

  companion object {
    fun fromToken(token: String): LogCategory = when (token.trim().uppercase(Locale.ROOT)) {
      "PLAY", "PLAYBACK" -> PLAYBACK
      "API", "USER_API" -> USER_API
      "SYNC", "WEBDAV" -> SYNC
      "CRASH" -> CRASH
      else -> APP
    }
  }
}

@Immutable
data class LogEntry(
  val id: Long,
  val timestampMs: Long,
  val level: LogLevel,
  val category: LogCategory,
  val tag: String,
  val message: String,
)

/**
 * Lightweight on-device runtime log repository backed by `cacheDir/logs/runtime.log`
 * with a strict 5 MB file cap and newline-safe rotation.
 */
class AppLogRepository(
  context: Context,
  private val settingsRepository: SettingsRepository,
  private val scope: CoroutineScope,
) {
  companion object {
    const val MAX_LOG_FILE_BYTES: Long = 5L * 1024L * 1024L
    const val TRIM_TARGET_BYTES: Long = 4L * 1024L * 1024L
    private const val MAX_MEMORY_ENTRIES = 1000
    private val LINE_REGEX = Regex(
      """^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}) \[([IWE])] \[([A-Z_]+)/([^\]]+)] (.*)$""",
    )

    internal fun trimLogBytesIfNeeded(
      bytes: ByteArray,
      maxBytes: Int = MAX_LOG_FILE_BYTES.toInt(),
      targetBytes: Int = TRIM_TARGET_BYTES.toInt(),
    ): ByteArray {
      if (bytes.size <= maxBytes) return bytes
      val safeTarget = targetBytes.coerceIn(1, maxBytes)
      var start = (bytes.size - safeTarget).coerceAtLeast(0)
      if (start > 0) {
        var nl = start
        while (nl < bytes.size && bytes[nl] != '\n'.code.toByte()) {
          nl++
        }
        if (nl + 1 < bytes.size) {
          start = nl + 1
        }
      }
      return bytes.copyOfRange(start, bytes.size)
    }

    internal fun formatEntryLine(entry: LogEntry): String {
      val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date(entry.timestampMs))
      val safeTag = entry.tag.replace(']', '_').replace('\n', ' ').trim().ifEmpty { "Core" }
      val safeMsg = entry.message.replace("\r\n", "\n").replace('\r', '\n').replace("\n", " | ")
      return "$ts [${entry.level.code}] [${entry.category.id}/$safeTag] $safeMsg"
    }

    internal fun parseLogLine(line: String, id: Long): LogEntry? {
      val trimmed = line.trimEnd('\r', '\n')
      if (trimmed.isBlank()) return null
      val match = LINE_REGEX.matchEntire(trimmed)
      if (match != null) {
        val tsStr = match.groupValues[1]
        val level = LogLevel.fromToken(match.groupValues[2])
        val category = LogCategory.fromToken(match.groupValues[3])
        val tag = match.groupValues[4]
        val msg = match.groupValues[5].replace(" | ", "\n")
        val ts = runCatching {
          SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).parse(tsStr)?.time
        }.getOrNull() ?: System.currentTimeMillis()
        return LogEntry(
          id = id,
          timestampMs = ts,
          level = level,
          category = category,
          tag = tag,
          message = msg,
        )
      }
      return LogEntry(
        id = id,
        timestampMs = System.currentTimeMillis(),
        level = LogLevel.INFO,
        category = LogCategory.APP,
        tag = "Raw",
        message = trimmed,
      )
    }

    fun formatByteSize(bytes: Long): String {
      val safe = bytes.coerceAtLeast(0L)
      return when {
        safe < 1024L -> "$safe B"
        safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", safe / (1024.0 * 1024.0))
      }
    }
  }

  private val appContext = context.applicationContext
  private val logFile = File(File(appContext.cacheDir, "logs"), "runtime.log")
  private val ioExecutor = Executors.newSingleThreadExecutor { r ->
    Thread(r, "xmusic-log-io").apply { isDaemon = true }
  }
  private val fileLock = Any()
  private val idSeq = AtomicLong(1L)
  private val crashHandlerInstalled = AtomicBoolean(false)

  private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
  val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

  private val _logFileSizeBytes = MutableStateFlow(0L)
  val logFileSizeBytes: StateFlow<Long> = _logFileSizeBytes.asStateFlow()

  init {
    refreshFromDisk()
  }

  fun installCrashHandler() {
    if (!crashHandlerInstalled.compareAndSet(false, true)) return
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
      runCatching {
        recordCrashSync(thread.name, throwable)
      }
      previous?.uncaughtException(thread, throwable)
    }
  }

  fun log(
    level: LogLevel,
    category: LogCategory,
    tag: String,
    message: String,
    throwable: Throwable? = null,
  ) {
    if (!shouldRecord(level, category)) return
    val fullMsg = buildString {
      append(message.trim())
      if (throwable != null) {
        if (isNotEmpty()) append('\n')
        append(throwable.stackTraceToString().trim().take(2400))
      }
    }.ifBlank { return }

    val entry = LogEntry(
      id = idSeq.getAndIncrement(),
      timestampMs = System.currentTimeMillis(),
      level = level,
      category = category,
      tag = tag,
      message = fullMsg,
    )
    appendToMemory(entry)
    val line = formatEntryLine(entry) + "\n"
    ioExecutor.execute {
      appendLineToDisk(line)
    }
  }

  fun recordCrashSync(threadName: String, throwable: Throwable) {
    val msg = "Uncaught exception on thread [$threadName]:\n${throwable.stackTraceToString().trim().take(4000)}"
    val entry = LogEntry(
      id = idSeq.getAndIncrement(),
      timestampMs = System.currentTimeMillis(),
      level = LogLevel.ERROR,
      category = LogCategory.CRASH,
      tag = "Crash",
      message = msg,
    )
    appendToMemory(entry)
    appendLineToDisk(formatEntryLine(entry) + "\n")
  }

  fun refreshFromDisk() {
    ioExecutor.execute {
      synchronized(fileLock) {
        if (!logFile.exists()) {
          _logFileSizeBytes.value = 0L
          return@execute
        }
        val size = logFile.length()
        _logFileSizeBytes.value = size
        val loaded = runCatching {
          val lines = logFile.readLines(Charsets.UTF_8)
          val tail = if (lines.size > MAX_MEMORY_ENTRIES) lines.takeLast(MAX_MEMORY_ENTRIES) else lines
          tail.mapNotNull { parseLogLine(it, idSeq.getAndIncrement()) }
        }.getOrDefault(emptyList())
        if (loaded.isNotEmpty()) {
          _entries.value = loaded
        }
      }
    }
  }

  fun clearLogs() {
    _entries.value = emptyList()
    _logFileSizeBytes.value = 0L
    ioExecutor.execute {
      synchronized(fileLock) {
        runCatching {
          logFile.parentFile?.mkdirs()
          FileOutputStream(logFile, false).use { it.write(ByteArray(0)) }
        }
        _logFileSizeBytes.value = 0L
      }
    }
  }

  fun buildExportText(items: List<LogEntry> = _entries.value): String {
    if (items.isEmpty()) return ""
    return items.joinToString("\n") { formatEntryLine(it) }
  }

  fun shareLogFile(context: Context, title: String) {
    scope.launch(Dispatchers.IO) {
      val fileToShare = synchronized(fileLock) {
        logFile.parentFile?.mkdirs()
        if (!logFile.exists()) {
          runCatching { logFile.writeText(buildExportText(), Charsets.UTF_8) }
        }
        logFile
      }
      if (!fileToShare.exists()) return@launch
      val authority = "${appContext.packageName}.provider"
      val uri = runCatching { FileProvider.getUriForFile(appContext, authority, fileToShare) }.getOrNull()
        ?: return@launch
      val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, title)
        clipData = ClipData.newRawUri(title, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      val chooser = Intent.createChooser(intent, title).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      runCatching { context.startActivity(chooser) }
    }
  }

  private fun shouldRecord(level: LogLevel, category: LogCategory): Boolean {
    if (level == LogLevel.ERROR || category == LogCategory.CRASH) return true
    val st = settingsRepository.settings.value
    return when (category) {
      LogCategory.USER_API -> st.enableUserApiLog
      LogCategory.SYNC -> st.enableSyncLog
      LogCategory.PLAYBACK -> true
      LogCategory.APP -> true
      LogCategory.CRASH -> true
    }
  }

  private fun appendToMemory(entry: LogEntry) {
    val cur = _entries.value
    val next = if (cur.size >= MAX_MEMORY_ENTRIES) {
      cur.drop(cur.size - MAX_MEMORY_ENTRIES + 1) + entry
    } else {
      cur + entry
    }
    _entries.value = next
  }

  private fun appendLineToDisk(line: String) {
    synchronized(fileLock) {
      runCatching {
        logFile.parentFile?.mkdirs()
        val lineBytes = line.toByteArray(Charsets.UTF_8)
        FileOutputStream(logFile, true).use { fos ->
          fos.write(lineBytes)
        }
        val currentSize = logFile.length()
        if (currentSize > MAX_LOG_FILE_BYTES) {
          val raw = logFile.readBytes()
          val trimmed = trimLogBytesIfNeeded(
            bytes = raw,
            maxBytes = MAX_LOG_FILE_BYTES.toInt(),
            targetBytes = TRIM_TARGET_BYTES.toInt(),
          )
          FileOutputStream(logFile, false).use { fos ->
            fos.write(trimmed)
          }
          _logFileSizeBytes.value = trimmed.size.toLong()
        } else {
          _logFileSizeBytes.value = currentSize
        }
      }
    }
  }
}
