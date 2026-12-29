package com.startips.xmusic.data.log

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.core.content.FileProvider
import com.startips.xmusic.BuildConfig
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.sdk.sdkCoreVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
  SDK("SDK"),
  USER_API("API"),
  RADIO("RADIO"),
  DATA("DATA"),
  SYNC("SYNC"),
  CRASH("CRASH"),
  ;

  companion object {
    fun fromToken(token: String): LogCategory = when (token.trim().uppercase(Locale.ROOT)) {
      "PLAY", "PLAYBACK" -> PLAYBACK
      "SDK", "PLATFORM" -> SDK
      "API", "USER_API" -> USER_API
      "RADIO", "ROAM" -> RADIO
      "DATA", "DOWNLOAD", "LOCAL", "BACKUP", "UPDATE" -> DATA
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
    private val ENTRY_TIME_FMT = object : ThreadLocal<SimpleDateFormat>() {
      override fun initialValue(): SimpleDateFormat =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }
    private val HEADER_TIME_FMT = object : ThreadLocal<SimpleDateFormat>() {
      override fun initialValue(): SimpleDateFormat =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    }
    private val AUTH_HEADER_REGEX = Regex("""(?i)\b(Authorization\s*[:=]\s*(?:Bearer|Basic)\s+)[^\s,;]+""")
    private val BARE_BEARER_REGEX = Regex("""(?i)\b(Bearer\s+)[^\s,;]+""")
    private val URL_USERINFO_REGEX = Regex("""(https?://[^/\s:@]+:)[^@\s/]+(@)""")
    private val QUERY_SECRET_REGEX = Regex("""(?i)([?&](?:password|passwd|pass|token|access_token|authKey|syncKey|pairCode|secret|cookie|vkey|key)=)[^&\s]+""")
    private val JSON_SECRET_REGEX = Regex("""(?i)("(?:password|passwd|pass|token|access_token|authKey|syncKey|pairCode|secret|cookie)"\s*:\s*")[^"]+(")""")

    internal fun redactSensitive(text: String): String {
      if (text.isBlank()) return text
      var out = AUTH_HEADER_REGEX.replace(text, "$1***")
      out = BARE_BEARER_REGEX.replace(out, "$1***")
      out = URL_USERINFO_REGEX.replace(out, "$1***$2")
      out = QUERY_SECRET_REGEX.replace(out, "$1***")
      out = JSON_SECRET_REGEX.replace(out, "$1***$2")
      return out
    }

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
      val ts = ENTRY_TIME_FMT.get()!!.format(Date(entry.timestampMs))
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
          ENTRY_TIME_FMT.get()!!.parse(tsStr)?.time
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

    internal fun appendLogEntryAtomic(
      flow: MutableStateFlow<List<LogEntry>>,
      entry: LogEntry,
      maxEntries: Int = MAX_MEMORY_ENTRIES,
    ) {
      flow.update { cur ->
        if (cur.size >= maxEntries) {
          cur.drop(cur.size - maxEntries + 1) + entry
        } else {
          cur + entry
        }
      }
    }

    internal fun mergeDiskAndMemoryEntries(
      diskEntries: List<LogEntry>,
      memoryEntries: List<LogEntry>,
      flushedMemoryIds: Set<Long>,
      maxEntries: Int = MAX_MEMORY_ENTRIES,
    ): List<LogEntry> {
      if (diskEntries.isEmpty()) return memoryEntries
      val unflushed = memoryEntries.filter { it.id > 0L && it.id !in flushedMemoryIds }
      val combined = diskEntries + unflushed
      return if (combined.size > maxEntries) combined.takeLast(maxEntries) else combined
    }

    internal fun formatCrashMessage(threadName: String, throwable: Throwable): String {
      val rawStack = throwable.stackTraceToString().trim().take(8192)
      val redacted = redactSensitive("Uncaught exception on thread [$threadName]:\n$rawStack")
      return redacted.take(4000)
    }
  }

  private val appContext = context.applicationContext
  private val logFile = File(File(appContext.cacheDir, "logs"), "runtime.log")
  private val ioExecutor = Executors.newSingleThreadExecutor { r ->
    Thread(r, "xmusic-log-io").apply { isDaemon = true }
  }
  private val fileLock = Any()
  private val idSeq = AtomicLong(1L)
  private val diskIdSeq = AtomicLong(-1L)
  private val clearGeneration = AtomicLong(0L)
  private val flushedLiveIds = HashSet<Long>()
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
    alwaysRecord: Boolean = false,
  ) {
    if (!alwaysRecord && !shouldRecord(level, category)) return
    val fullMsg = redactSensitive(
      buildString {
        append(message.trim())
        if (throwable != null) {
          if (isNotEmpty()) append('\n')
          append(throwable.stackTraceToString().trim().take(2400))
        }
      },
    ).ifBlank { return }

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
    val entryId = entry.id
    ioExecutor.execute {
      appendLineToDisk(entryId, line)
    }
  }

  fun recordCrashSync(threadName: String, throwable: Throwable) {
    val msg = formatCrashMessage(threadName, throwable)
    val entry = LogEntry(
      id = idSeq.getAndIncrement(),
      timestampMs = System.currentTimeMillis(),
      level = LogLevel.ERROR,
      category = LogCategory.CRASH,
      tag = "Crash",
      message = msg,
    )
    appendToMemory(entry)
    appendLineToDisk(entry.id, formatEntryLine(entry) + "\n")
  }

  fun refreshFromDisk() {
    val gen = clearGeneration.get()
    ioExecutor.execute {
      val (loaded, flushedSnapshot) = synchronized(fileLock) {
        if (!logFile.exists()) {
          _logFileSizeBytes.value = 0L
          return@execute
        }
        val size = logFile.length()
        _logFileSizeBytes.value = size
        val parsed = runCatching {
          val lines = logFile.readLines(Charsets.UTF_8)
          val tail = if (lines.size > MAX_MEMORY_ENTRIES) lines.takeLast(MAX_MEMORY_ENTRIES) else lines
          tail.mapNotNull { parseLogLine(it, diskIdSeq.getAndDecrement()) }
        }.getOrDefault(emptyList())
        parsed to HashSet(flushedLiveIds)
      }
      if (loaded.isNotEmpty()) {
        _entries.update { cur ->
          if (clearGeneration.get() != gen) cur
          else mergeDiskAndMemoryEntries(loaded, cur, flushedSnapshot, MAX_MEMORY_ENTRIES)
        }
      }
    }
  }

  fun clearLogs() {
    clearGeneration.incrementAndGet()
    _entries.value = emptyList()
    _logFileSizeBytes.value = 0L
    ioExecutor.execute {
      synchronized(fileLock) {
        flushedLiveIds.clear()
        runCatching {
          logFile.parentFile?.mkdirs()
          FileOutputStream(logFile, false).use { it.write(ByteArray(0)) }
        }
        _logFileSizeBytes.value = 0L
      }
    }
  }

  fun flushSync() {
    runCatching { ioExecutor.submit {}.get() }
  }

  fun buildDiagnosticsHeader(activeApiSummary: String? = null): String {
    val st = settingsRepository.settings.value
    val ts = HEADER_TIME_FMT.get()!!.format(Date())
    val sdkVer = runCatching { sdkCoreVersion() }.getOrNull().orEmpty()
    return buildString {
      appendLine("=== Xmusic Runtime Diagnostics ===")
      appendLine("Exported: $ts")
      val sdkPart = if (sdkVer.isNotBlank()) " · SDK v$sdkVer" else ""
      appendLine("App: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})$sdkPart")
      appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
      appendLine("Locale: ${st.langId ?: "system"} · Theme: ${st.themeMode}/${st.themeSeedId} · Quality: ${st.playQuality}")
      appendLine("CarMode: ${st.carMode} (scale=${st.carUiScalePercent}%, keepScreenOn=${st.carKeepScreenOn}, ignoreAudioFocus=${st.carIgnoreAudioFocus})")
      if (!activeApiSummary.isNullOrBlank()) {
        appendLine("UserApis: $activeApiSummary")
      }
      append("==================================")
    }
  }

  fun logStartupEnvironment(activeApiSummary: String? = null) {
    val st = settingsRepository.settings.value
    val apiPart = activeApiSummary?.takeIf { it.isNotBlank() }?.let { " · api=$it" }.orEmpty()
    log(
      LogLevel.INFO,
      LogCategory.APP,
      "App",
      "Xmusic v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) initialized · " +
        "${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · " +
        "lang=${st.langId ?: "system"} · quality=${st.playQuality} · carMode=${st.carMode}(${st.carUiScalePercent}%)$apiPart",
    )
  }

  fun buildExportText(
    items: List<LogEntry> = _entries.value,
    includeHeader: Boolean = true,
    activeApiSummary: String? = null,
  ): String {
    val body = items.joinToString("\n") { formatEntryLine(it) }
    if (!includeHeader) return body
    val header = buildDiagnosticsHeader(activeApiSummary)
    return if (body.isBlank()) header else "$header\n$body"
  }

  fun shareLogFile(context: Context, title: String, activeApiSummary: String? = null) {
    scope.launch(Dispatchers.IO) {
      flushSync()
      val exportFile = File(File(appContext.cacheDir, "logs"), "xmusic-runtime-log.txt")
      synchronized(fileLock) {
        exportFile.parentFile?.mkdirs()
        val diskBody = if (logFile.exists()) {
          runCatching { logFile.readText(Charsets.UTF_8) }.getOrDefault("")
        } else {
          buildExportText(includeHeader = false)
        }
        val content = buildString {
          appendLine(buildDiagnosticsHeader(activeApiSummary))
          if (diskBody.isNotBlank()) append(diskBody)
        }
        runCatching { exportFile.writeText(content, Charsets.UTF_8) }
      }
      if (!exportFile.exists()) return@launch
      val authority = "${appContext.packageName}.provider"
      val uri = runCatching { FileProvider.getUriForFile(appContext, authority, exportFile) }.getOrNull()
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
    if (level == LogLevel.ERROR || level == LogLevel.WARN || category == LogCategory.CRASH) return true
    val st = settingsRepository.settings.value
    return when (category) {
      LogCategory.USER_API -> st.enableUserApiLog
      LogCategory.SYNC -> st.enableSyncLog
      LogCategory.PLAYBACK -> true
      LogCategory.SDK -> true
      LogCategory.RADIO -> true
      LogCategory.DATA -> true
      LogCategory.APP -> true
      LogCategory.CRASH -> true
    }
  }

  private fun appendToMemory(entry: LogEntry) {
    appendLogEntryAtomic(_entries, entry, MAX_MEMORY_ENTRIES)
  }

  private fun appendLineToDisk(entryId: Long, line: String) {
    synchronized(fileLock) {
      runCatching {
        logFile.parentFile?.mkdirs()
        val lineBytes = line.toByteArray(Charsets.UTF_8)
        FileOutputStream(logFile, true).use { fos ->
          fos.write(lineBytes)
        }
        flushedLiveIds.add(entryId)
        if (flushedLiveIds.size > MAX_MEMORY_ENTRIES * 2) {
          flushedLiveIds.removeIf { it < entryId - MAX_MEMORY_ENTRIES }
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
