package com.startips.xmusic.data.backup

import androidx.compose.runtime.Immutable
import com.startips.xmusic.core.network.XmusicHttpClients
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.storage.XmusicStorageEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

@Immutable
data class WebDavConfig(
  val url: String = "",
  val username: String = "",
  val password: String = "",
  val remoteDir: String = "/Xmusic/",
  val autoBackup: Boolean = false,
  val maxSnapshots: Int = 7,
  val lastBackupAt: Long = 0L,
)

@Immutable
data class WebDavSnapshot(
  val name: String,
  val href: String,
  val lastModified: String = "",
  val contentLength: Long = 0L,
)

/**
 * WebDAV cloud backup & snapshot restore client storing configuration in `@xmusic_webdav_config_v1`.
 */
class WebDavRepository(
  private val storageEngine: XmusicStorageEngine,
  private val backupRepository: BackupRepository,
  private val scope: CoroutineScope,
  private val appLogRepository: AppLogRepository? = null,
) {
  companion object {
    const val KEY_WEBDAV = "@xmusic_webdav_config_v1"
    private const val AUTO_BACKUP_INTERVAL_MS = 12L * 3600_000L
    internal val AUTO_BACKUP_RETRY_BACKOFFS_MS = longArrayOf(
      5L * 60_000L,
      15L * 60_000L,
      30L * 60_000L,
      60L * 60_000L,
    )
    private val MANAGED_BACKUP_FILE_RXP = Regex("""^xmusic-backup-\d{8}-\d{6}\.json$""", RegexOption.IGNORE_CASE)

    internal fun shouldTriggerAutoBackup(
      cfg: WebDavConfig,
      nowMs: Long,
      inFlight: Boolean,
      lastFailedAtMs: Long,
      failureCount: Int,
      intervalMs: Long = AUTO_BACKUP_INTERVAL_MS,
      retryBackoffsMs: LongArray = AUTO_BACKUP_RETRY_BACKOFFS_MS,
    ): Boolean {
      if (!cfg.autoBackup || cfg.url.isBlank() || inFlight) return false
      if (cfg.lastBackupAt > 0L && (nowMs - cfg.lastBackupAt) < intervalMs) return false
      if (lastFailedAtMs > 0L && failureCount > 0) {
        val backoff = retryBackoffsMs[(failureCount - 1).coerceIn(0, retryBackoffsMs.lastIndex)]
        val elapsed = nowMs - lastFailedAtMs
        if (elapsed in 0L until backoff) return false
      }
      return true
    }

    internal fun normalizeRemoteDir(dir: String?): String {
      val trimmed = dir?.trim().orEmpty().ifEmpty { "/Xmusic/" }
      val withLeading = if (trimmed.startsWith('/')) trimmed else "/$trimmed"
      return if (withLeading.endsWith('/')) withLeading else "$withLeading/"
    }

    internal fun buildTargetUrl(baseUrl: String, remoteDir: String, fileName: String = ""): String {
      val base = baseUrl.trim().toHttpUrlOrNull()
        ?: throw IllegalArgumentException("Invalid WebDAV URL")
      val builder = base.newBuilder()
      var segCount = base.pathSegments.size
      while (segCount > 0 && base.pathSegments[segCount - 1].isEmpty()) {
        builder.removePathSegment(segCount - 1)
        segCount--
      }
      val dirParts = normalizeRemoteDir(remoteDir).trim('/').split('/').filter { it.isNotEmpty() }
      for (seg in dirParts) {
        require(seg != "." && seg != ".." && '/' !in seg && '\\' !in seg && '\u0000' !in seg) {
          "Invalid WebDAV directory segment"
        }
        builder.addPathSegment(seg)
      }
      if (fileName.isBlank()) {
        builder.addPathSegment("")
      } else {
        require(
          fileName != "." &&
            fileName != ".." &&
            '/' !in fileName &&
            '\\' !in fileName &&
            '\u0000' !in fileName,
        ) {
          "Invalid WebDAV file name"
        }
        builder.addPathSegment(fileName)
      }
      return builder.build().toString()
    }

    internal fun parsePropfindXml(xml: String, baseUriPath: String = ""): List<WebDavSnapshot> {
      if (xml.isBlank()) return emptyList()
      return try {
        val factory = DocumentBuilderFactory.newInstance().apply {
          isNamespaceAware = true
          isExpandEntityReferences = false
          isXIncludeAware = false
          runCatching { setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true) }
          runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
          runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
          runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
          runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        val responses = doc.getElementsByTagNameNS("*", "response")
        val results = mutableListOf<WebDavSnapshot>()
        val cleanBasePath = baseUriPath.trimEnd('/')
        for (i in 0 until responses.length) {
          val el = responses.item(i) as? Element ?: continue
          val href = firstTagText(el, "href").trim()
          val cleanHref = href.substringBefore('?').substringBefore('#')
          if (cleanHref.isEmpty() || cleanHref.endsWith('/')) continue
          val rawSegment = cleanHref.substringAfterLast('/')
          val decodedName = runCatching {
            URLDecoder.decode(rawSegment.replace("+", "%2B"), "UTF-8")
          }.getOrNull() ?: continue
          if (decodedName.isBlank() ||
            decodedName == "." ||
            decodedName == ".." ||
            '/' in decodedName ||
            '\\' in decodedName ||
            '\u0000' in decodedName
          ) continue
          if (!decodedName.endsWith(".json", ignoreCase = true)) continue
          if (cleanBasePath.isNotEmpty() && cleanHref.trimEnd('/') == cleanBasePath) continue
          val lastMod = firstTagText(el, "getlastmodified").trim()
          val len = firstTagText(el, "getcontentlength").trim().toLongOrNull() ?: 0L
          results.add(
            WebDavSnapshot(
              name = decodedName,
              href = href,
              lastModified = lastMod,
              contentLength = len,
            ),
          )
        }
        results.sortedByDescending { it.name }
      } catch (_: Exception) {
        emptyList()
      }
    }

    private fun firstTagText(parent: Element, localName: String): String {
      val list = parent.getElementsByTagNameNS("*", localName)
      if (list.length > 0) return list.item(0)?.textContent.orEmpty()
      val fallback = parent.getElementsByTagName(localName)
      return if (fallback.length > 0) fallback.item(0)?.textContent.orEmpty() else ""
    }

    internal fun parseConfigJson(raw: String?): WebDavConfig {
      if (raw.isNullOrBlank()) return WebDavConfig()
      return try {
        val obj = JSONObject(raw)
        WebDavConfig(
          url = obj.optString("url", ""),
          username = obj.optString("username", ""),
          password = obj.optString("password", ""),
          remoteDir = normalizeRemoteDir(obj.optString("remoteDir", "/Xmusic/")),
          autoBackup = obj.optBoolean("autoBackup", false),
          maxSnapshots = obj.optInt("maxSnapshots", 7).coerceIn(1, 30),
          lastBackupAt = obj.optLong("lastBackupAt", 0L),
        )
      } catch (_: Exception) {
        WebDavConfig()
      }
    }

    internal fun serializeConfigJson(cfg: WebDavConfig): String = JSONObject().apply {
      put("url", cfg.url.trim())
      put("username", cfg.username.trim())
      put("password", cfg.password)
      put("remoteDir", normalizeRemoteDir(cfg.remoteDir))
      put("autoBackup", cfg.autoBackup)
      put("maxSnapshots", cfg.maxSnapshots.coerceIn(1, 30))
      put("lastBackupAt", cfg.lastBackupAt)
    }.toString()
  }

  private val configLock = Any()
  private var localMutated = false
  private val _config = MutableStateFlow(WebDavConfig())
  val config: StateFlow<WebDavConfig> = _config.asStateFlow()

  private val _snapshots = MutableStateFlow<List<WebDavSnapshot>>(emptyList())
  val snapshots: StateFlow<List<WebDavSnapshot>> = _snapshots.asStateFlow()

  private var autoBackupInFlight = false
  private var lastAutoBackupFailedAtMs = 0L
  private var autoBackupFailureCount = 0
  @Volatile
  private var startupDelayCompleted = false

  init {
    scope.launch(storageEngine.ioWriteDispatcher) {
      val loaded = parseConfigJson(runCatching { storageEngine.getItem(KEY_WEBDAV) }.getOrNull())
      synchronized(configLock) {
        if (!localMutated) {
          _config.value = loaded
        }
      }
      scope.launch(Dispatchers.IO) {
        delay(10_000L)
        startupDelayCompleted = true
        maybeTriggerAutoBackup()
      }
    }
  }

  fun onAppForeground() {
    if (startupDelayCompleted) {
      maybeTriggerAutoBackup()
    }
  }

  fun maybeTriggerAutoBackup() {
    val now = System.currentTimeMillis()
    val cfg: WebDavConfig = synchronized(configLock) {
      val current = _config.value
      if (!shouldTriggerAutoBackup(current, now, autoBackupInFlight, lastAutoBackupFailedAtMs, autoBackupFailureCount)) {
        return
      }
      autoBackupInFlight = true
      current
    }
    scope.launch(Dispatchers.IO) {
      try {
        val res = uploadBackup(cfg)
        synchronized(configLock) {
          if (res.isSuccess) {
            lastAutoBackupFailedAtMs = 0L
            autoBackupFailureCount = 0
          } else {
            lastAutoBackupFailedAtMs = System.currentTimeMillis()
            autoBackupFailureCount++
          }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
        synchronized(configLock) {
          lastAutoBackupFailedAtMs = System.currentTimeMillis()
          autoBackupFailureCount++
        }
      } finally {
        synchronized(configLock) {
          autoBackupInFlight = false
        }
      }
    }
  }

  fun updateConfig(transform: (WebDavConfig) -> WebDavConfig) {
    val next = synchronized(configLock) {
      val prev = _config.value
      val updated = transform(prev)
      if (updated.url != prev.url ||
        updated.username != prev.username ||
        updated.password != prev.password ||
        updated.remoteDir != prev.remoteDir ||
        (updated.autoBackup && !prev.autoBackup)
      ) {
        lastAutoBackupFailedAtMs = 0L
        autoBackupFailureCount = 0
      }
      _config.value = updated
      localMutated = true
      updated
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      storageEngine.setItem(KEY_WEBDAV, serializeConfigJson(next))
    }
  }

  private fun authHeader(cfg: WebDavConfig): String {
    return Credentials.basic(cfg.username.trim(), cfg.password, Charsets.UTF_8)
  }

  suspend fun testConnection(cfg: WebDavConfig = _config.value): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
      require(cfg.url.isNotBlank()) { "WebDAV URL is empty" }
      val url = buildTargetUrl(cfg.url, cfg.remoteDir)
      ensureDirectory(cfg)
      val req = Request.Builder()
        .url(url)
        .header("Authorization", authHeader(cfg))
        .header("Depth", "0")
        .method(
          "PROPFIND",
          "<?xml version=\"1.0\" encoding=\"utf-8\"?><propfind xmlns=\"DAV:\"><prop><resourcetype/></prop></propfind>"
            .toRequestBody("application/xml; charset=utf-8".toMediaType()),
        )
        .build()
      XmusicHttpClients.baseClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful && resp.code != 207) {
          error("HTTP ${resp.code}")
        }
      }
      appLogRepository?.log(LogLevel.INFO, LogCategory.SYNC, "WebDAV", "Connection test succeeded", alwaysRecord = true)
      Unit
    }.onFailure { e ->
      appLogRepository?.log(LogLevel.ERROR, LogCategory.SYNC, "WebDAV", "Connection test failed: ${e.message}", e)
    }
  }

  suspend fun uploadBackup(cfg: WebDavConfig = _config.value): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
      require(cfg.url.isNotBlank()) { "WebDAV URL is empty" }
      ensureDirectory(cfg)
      val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
      val fileName = "xmusic-backup-$stamp.json"
      val targetUrl = buildTargetUrl(cfg.url, cfg.remoteDir, fileName)
      val json = backupRepository.exportAllBackupJson()
      val req = Request.Builder()
        .url(targetUrl)
        .header("Authorization", authHeader(cfg))
        .put(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
        .build()
      XmusicHttpClients.baseClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) error("PUT failed HTTP ${resp.code}")
      }
      updateConfig { it.copy(lastBackupAt = System.currentTimeMillis()) }
      synchronized(configLock) {
        lastAutoBackupFailedAtMs = 0L
        autoBackupFailureCount = 0
      }
      pruneOldSnapshots(cfg)
      listSnapshots(cfg)
      appLogRepository?.log(LogLevel.INFO, LogCategory.SYNC, "WebDAV", "Uploaded backup $fileName", alwaysRecord = true)
      fileName
    }.onFailure { e ->
      appLogRepository?.log(LogLevel.ERROR, LogCategory.SYNC, "WebDAV", "Upload backup failed: ${e.message}", e)
    }
  }

  suspend fun listSnapshots(cfg: WebDavConfig = _config.value): Result<List<WebDavSnapshot>> = withContext(Dispatchers.IO) {
    runCatching {
      require(cfg.url.isNotBlank()) { "WebDAV URL is empty" }
      val targetUrl = buildTargetUrl(cfg.url, cfg.remoteDir)
      val req = Request.Builder()
        .url(targetUrl)
        .header("Authorization", authHeader(cfg))
        .header("Depth", "1")
        .method(
          "PROPFIND",
          "<?xml version=\"1.0\" encoding=\"utf-8\"?><propfind xmlns=\"DAV:\"><prop><getlastmodified/><getcontentlength/></prop></propfind>"
            .toRequestBody("application/xml; charset=utf-8".toMediaType()),
        )
        .build()
      val xml = XmusicHttpClients.baseClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful && resp.code != 207) error("PROPFIND failed HTTP ${resp.code}")
        resp.body?.byteStream()?.use { stream ->
          String(BackupRepository.readCappedBytes(stream, 4 * 1024 * 1024), Charsets.UTF_8)
        }.orEmpty()
      }
      val basePath = runCatching { URI(targetUrl).path.orEmpty() }.getOrDefault("")
      val list = parsePropfindXml(xml, basePath)
      _snapshots.value = list
      list
    }
  }

  suspend fun restoreSnapshot(snapshot: WebDavSnapshot, cfg: WebDavConfig = _config.value): Result<BackupRestoreSummary> =
    withContext(Dispatchers.IO) {
      runCatching {
        val url = buildTargetUrl(cfg.url, cfg.remoteDir, snapshot.name)
        val req = Request.Builder()
          .url(url)
          .header("Authorization", authHeader(cfg))
          .get()
          .build()
        val body = XmusicHttpClients.baseClient.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) error("GET failed HTTP ${resp.code}")
          resp.body?.byteStream()?.use { stream ->
            String(BackupRepository.readCappedBytes(stream, BackupRepository.MAX_BACKUP_BYTES), Charsets.UTF_8)
          }.orEmpty()
        }
        backupRepository.restoreAllBackupJson(body)
      }.onSuccess { summary ->
        appLogRepository?.log(
          LogLevel.INFO,
          LogCategory.SYNC,
          "WebDAV",
          "Restored snapshot ${snapshot.name} (playlists=${summary.restoredPlaylistCount}, tracks=${summary.restoredTrackCount})",
          alwaysRecord = true,
        )
      }.onFailure { e ->
        appLogRepository?.log(LogLevel.ERROR, LogCategory.SYNC, "WebDAV", "Restore snapshot ${snapshot.name} failed: ${e.message}", e)
      }
    }

  private fun ensureDirectory(cfg: WebDavConfig) {
    val parts = normalizeRemoteDir(cfg.remoteDir).trim('/').split('/').filter { it.isNotEmpty() }
    val acc = ArrayList<String>(parts.size)
    for (p in parts) {
      acc.add(p)
      val dirUrl = buildTargetUrl(cfg.url, "/${acc.joinToString("/")}/")
      val req = Request.Builder()
        .url(dirUrl)
        .header("Authorization", authHeader(cfg))
        .method("MKCOL", ByteArray(0).toRequestBody(null))
        .build()
      runCatching {
        XmusicHttpClients.baseClient.newCall(req).execute().close()
      }
    }
  }

  private suspend fun pruneOldSnapshots(cfg: WebDavConfig) {
    val maxKeep = cfg.maxSnapshots.coerceIn(1, 30)
    val list = listSnapshots(cfg).getOrNull() ?: return
    val managed = list.filter { MANAGED_BACKUP_FILE_RXP.matches(it.name) }
    if (managed.size <= maxKeep) return
    for (stale in managed.drop(maxKeep)) {
      val delUrl = buildTargetUrl(cfg.url, cfg.remoteDir, stale.name)
      val req = Request.Builder()
        .url(delUrl)
        .header("Authorization", authHeader(cfg))
        .delete()
        .build()
      runCatching { XmusicHttpClients.baseClient.newCall(req).execute().close() }
    }
  }
}
