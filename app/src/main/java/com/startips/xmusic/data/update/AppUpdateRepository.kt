package com.startips.xmusic.data.update

import android.content.Context
import androidx.compose.runtime.Immutable
import com.startips.xmusic.BuildConfig
import com.startips.xmusic.core.network.XmusicHttpClients
import com.startips.xmusic.core.util.DevicePermissionHelper
import com.startips.xmusic.core.util.DownloadRequest
import com.startips.xmusic.core.util.NativeDownloadHelper
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

@Immutable
data class UpdateCheckResult(
  val currentVersion: String = BuildConfig.VERSION_NAME,
  val latestVersion: String = "",
  val releaseNotes: String = "",
  val downloadUrl: String? = null,
  val fallbackDownloadUrl: String? = null,
  val isDevRelease: Boolean = false,
  val hasUpdate: Boolean = false,
  val isChecking: Boolean = false,
  val isDownloading: Boolean = false,
  val downloadProgress: Float = 0f,
  val errorMessage: String? = null,
  val downloadedApkPath: String? = null,
)

/**
 * In-app version checker and APK downloader against `startips/Xmusic` (Stable + Dev prerelease channels).
 */
class AppUpdateRepository(
  context: Context,
  private val downloadHelper: NativeDownloadHelper,
  private val permissionHelper: DevicePermissionHelper,
  private val scope: CoroutineScope,
  private val appLogRepository: AppLogRepository? = null,
) {
  private val appContext = context.applicationContext
  companion object {
    internal const val UPDATE_CDN_ORIGIN = "https://update.444888444.xyz"
    private const val CDN_STABLE_JSON = "$UPDATE_CDN_ORIGIN/android/stable.json"
    private const val CDN_DEV_JSON = "$UPDATE_CDN_ORIGIN/android/dev.json"
    private const val GITHUB_DOWNLOAD_PREFIX =
      "https://github.com/startips/Xmusic/releases/download/"
    private const val CDN_DOWNLOAD_PREFIX =
      "$UPDATE_CDN_ORIGIN/releases/download/"
    private const val RAW_GITHUB_VERSION_JSON =
      "https://raw.githubusercontent.com/startips/Xmusic/master/publish/version.json"
    private const val JSDELIVR_VERSION_JSON =
      "https://cdn.jsdelivr.net/gh/startips/Xmusic@master/publish/version.json"
    private const val GITHUB_LATEST_RELEASE =
      "https://api.github.com/repos/startips/Xmusic/releases/latest"
    private const val GITHUB_RELEASES_LIST =
      "https://api.github.com/repos/startips/Xmusic/releases?per_page=50"
    private val SEMVER_TAG_REGEX = Regex("""^\d+\.\d+""")
    private val USER_AGENT = "Xmusic/${BuildConfig.VERSION_NAME}"
    internal const val AUTO_CHECK_STALE_INTERVAL_MS = 6L * 60L * 60L * 1000L
    internal const val SHEET_OPEN_STALE_INTERVAL_MS = 5L * 60L * 1000L
    internal const val FAILURE_RETRY_COOLDOWN_MS = 60L * 1000L
    internal const val CDN_MANIFEST_MAX_AGE_MS = 6L * 60L * 60L * 1000L
    private val APK_ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

    /**
     * Validates a freshly downloaded APK before triggering system installation.
     * Throws [IOException] on empty files, truncated bodies, HTML/JSON error pages returned
     * with HTTP 200 by a CDN proxy, or files missing the ZIP/APK `PK\x03\x04` magic header
     * so the caller falls back to the next download mirror.
     */
    internal fun validateDownloadedApk(
      file: File,
      contentType: String? = null,
      expectedContentLength: Long = -1L,
    ) {
      if (!file.exists()) {
        throw IOException("Downloaded APK file does not exist")
      }
      val length = file.length()
      if (length <= 0L) {
        throw IOException("Downloaded APK file is empty")
      }
      if (expectedContentLength > 0L && length != expectedContentLength) {
        throw IOException("Downloaded APK truncated: expected $expectedContentLength bytes, got $length")
      }
      val mime = contentType
        ?.substringBefore(';')
        ?.trim()
        ?.lowercase(Locale.US)
        .orEmpty()
      if (
        mime.startsWith("text/") ||
        mime == "application/json" ||
        mime == "application/xml" ||
        mime == "application/xhtml+xml"
      ) {
        throw IOException("Unexpected APK response Content-Type: $mime")
      }
      val header = ByteArray(APK_ZIP_MAGIC.size)
      val read = FileInputStream(file).use { input ->
        var total = 0
        while (total < header.size) {
          val n = input.read(header, total, header.size - total)
          if (n <= 0) break
          total += n
        }
        total
      }
      if (read < APK_ZIP_MAGIC.size || !header.contentEquals(APK_ZIP_MAGIC)) {
        throw IOException("Downloaded file is not a valid APK archive (invalid magic header)")
      }
    }

    /**
     * Parses an optional timestamp field on a CDN manifest (`updatedAt`, `generatedAt`,
     * `publishedAt`, `timestamp`) and returns `true` if the manifest is older than [maxAgeMs].
     */
    internal fun isCdnManifestStale(
      json: JSONObject,
      nowMs: Long = System.currentTimeMillis(),
      maxAgeMs: Long = CDN_MANIFEST_MAX_AGE_MS,
    ): Boolean {
      val keys = listOf("updatedAt", "generatedAt", "publishedAt", "timestamp")
      for (key in keys) {
        if (!json.has(key) || json.isNull(key)) continue
        val raw = json.opt(key) ?: continue
        val parsedMs = parseManifestTimestampMs(raw) ?: continue
        return (nowMs - parsedMs) > maxAgeMs
      }
      return false
    }

    private fun parseManifestTimestampMs(raw: Any): Long? {
      when (raw) {
        is Number -> {
          val v = raw.toLong()
          if (v <= 0L) return null
          return if (v < 10_000_000_000L) v * 1000L else v
        }
        is String -> {
          val trimmed = raw.trim()
          if (trimmed.isEmpty()) return null
          trimmed.toLongOrNull()?.let { n ->
            if (n <= 0L) return null
            return if (n < 10_000_000_000L) n * 1000L else n
          }
          val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
          )
          for (pattern in patterns) {
            runCatching {
              val fmt = SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
              }
              fmt.parse(trimmed)?.time
            }.getOrNull()?.let { return it }
          }
        }
      }
      return null
    }

    internal fun shouldVerifyFallbackOnNoUpdate(silent: Boolean, manifestStale: Boolean): Boolean {
      return !silent || manifestStale
    }

    internal fun shouldSkipCheck(
      requestedChannel: String,
      activeCheckChannel: String?,
      lastCheckedChannel: String?,
      lastCheckedAtMs: Long,
      lastCheckSucceeded: Boolean,
      nowMs: Long,
      minIntervalMs: Long,
      failureCooldownMs: Long = FAILURE_RETRY_COOLDOWN_MS,
    ): Boolean {
      if (activeCheckChannel == requestedChannel) return true
      if (lastCheckedChannel != requestedChannel || lastCheckedAtMs <= 0L) return false
      val elapsed = (nowMs - lastCheckedAtMs).coerceAtLeast(0L)
      val effectiveWindow = if (lastCheckSucceeded) minIntervalMs else minOf(minIntervalMs, failureCooldownMs)
      return elapsed < effectiveWindow
    }

    /**
     * Compares semver strings (including optional `-dev.N` / `-alpha.N` suffix).
     * Returns >0 when `remote > current`, 0 when equal, <0 when `remote < current`.
     */
    internal fun compareVersions(remoteRaw: String, currentRaw: String): Int {
      val (rBase, rPre) = splitVersion(remoteRaw)
      val (cBase, cPre) = splitVersion(currentRaw)
      val rParts = rBase.split('.').map { it.toIntOrNull() ?: 0 }
      val cParts = cBase.split('.').map { it.toIntOrNull() ?: 0 }
      val len = maxOf(rParts.size, cParts.size)
      for (i in 0 until len) {
        val diff = rParts.getOrElse(i) { 0 } - cParts.getOrElse(i) { 0 }
        if (diff != 0) return diff
      }
      if (rPre == null && cPre == null) return 0
      if (rPre == null) return 1
      if (cPre == null) return -1
      val rNum = rPre.substringAfterLast('.', "").toIntOrNull()
      val cNum = cPre.substringAfterLast('.', "").toIntOrNull()
      val rTag = rPre.substringBeforeLast('.', rPre)
      val cTag = cPre.substringBeforeLast('.', cPre)
      return if (rTag == cTag && rNum != null && cNum != null) {
        rNum.compareTo(cNum)
      } else {
        rPre.compareTo(cPre)
      }
    }

    private fun splitVersion(raw: String): Pair<String, String?> {
      val trimmed = raw.trim().removePrefix("v").removePrefix("V")
      val dash = trimmed.indexOf('-')
      return if (dash < 0) trimmed to null else trimmed.substring(0, dash) to trimmed.substring(dash + 1)
    }

    internal fun fallbackApkUrl(version: String): String {
      val cleanVer = version.trim().removePrefix("v").removePrefix("V")
      return "${GITHUB_DOWNLOAD_PREFIX}v$cleanVer/xmusic-v$cleanVer-arm64-v8a.apk"
    }

    internal fun toCdnDownloadUrl(url: String): String {
      val trimmed = url.trim()
      return if (trimmed.startsWith(GITHUB_DOWNLOAD_PREFIX)) {
        CDN_DOWNLOAD_PREFIX + trimmed.removePrefix(GITHUB_DOWNLOAD_PREFIX)
      } else {
        trimmed
      }
    }

    internal fun toGitHubDownloadUrl(url: String): String {
      val trimmed = url.trim()
      return if (trimmed.startsWith(CDN_DOWNLOAD_PREFIX)) {
        GITHUB_DOWNLOAD_PREFIX + trimmed.removePrefix(CDN_DOWNLOAD_PREFIX)
      } else {
        trimmed
      }
    }

    internal fun buildDownloadCandidates(primaryUrl: String, fallbackUrl: String? = null): List<String> {
      val ordered = LinkedHashSet<String>()
      primaryUrl.trim().takeIf { it.isNotEmpty() }?.let { ordered.add(it) }
      fallbackUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { ordered.add(it) }
      toGitHubDownloadUrl(primaryUrl).takeIf { it.isNotEmpty() }?.let { ordered.add(it) }
      return ordered.toList()
    }

    internal fun parseCdnReleaseJson(
      json: JSONObject,
      supportedAbis: List<String>,
      currentVersion: String = BuildConfig.VERSION_NAME,
      defaultIsDev: Boolean = false,
    ): UpdateCheckResult? {
      val ver = json.optString("version", "")
        .ifBlank { json.optString("tag", "") }
        .trim()
        .removePrefix("v")
        .removePrefix("V")
      if (ver.isBlank() || !SEMVER_TAG_REGEX.containsMatchIn(ver)) return null
      val desc = json.optString("desc", "")
      val assets = json.optJSONArray("assets")
      val selectedPrimary = selectApkDownloadUrl(assets, supportedAbis)
        ?: json.optString("url", "").trim().takeIf { it.isNotBlank() }
        ?: toCdnDownloadUrl(fallbackApkUrl(ver))
      val selectedFallback = selectApkFallbackUrl(assets, supportedAbis)
        ?: json.optString("fallbackUrl", "").trim().takeIf { it.isNotBlank() }
        ?: toGitHubDownloadUrl(selectedPrimary)
      val isDev = if (json.has("isDev")) {
        json.optBoolean("isDev", defaultIsDev)
      } else {
        defaultIsDev || ver.contains("-")
      }
      return UpdateCheckResult(
        currentVersion = currentVersion,
        latestVersion = ver,
        releaseNotes = desc,
        downloadUrl = selectedPrimary,
        fallbackDownloadUrl = selectedFallback,
        isDevRelease = isDev,
        hasUpdate = compareVersions(ver, currentVersion) > 0,
      )
    }

    internal fun pickHighestRelease(releases: JSONArray): JSONObject? {
      var bestRelease: JSONObject? = null
      var bestVersion = ""
      for (i in 0 until releases.length()) {
        val rel = releases.optJSONObject(i) ?: continue
        if (rel.optBoolean("draft", false)) continue
        val ver = rel.optString("tag_name", "").trim().removePrefix("v").removePrefix("V")
        if (ver.isBlank() || !SEMVER_TAG_REGEX.containsMatchIn(ver)) continue
        if (bestRelease == null || compareVersions(ver, bestVersion) > 0) {
          bestRelease = rel
          bestVersion = ver
        }
      }
      return bestRelease
    }

    internal fun selectApkDownloadUrl(assets: JSONArray?, supportedAbis: List<String>): String? {
      return selectApkUrlByField(assets, supportedAbis, primaryField = "browser_download_url", secondaryField = "url")
    }

    private fun selectApkFallbackUrl(assets: JSONArray?, supportedAbis: List<String>): String? {
      return selectApkUrlByField(assets, supportedAbis, primaryField = "fallbackUrl", secondaryField = null)
    }

    private fun selectApkUrlByField(
      assets: JSONArray?,
      supportedAbis: List<String>,
      primaryField: String,
      secondaryField: String?,
    ): String? {
      if (assets == null) return null
      val apkAssets = buildList {
        for (i in 0 until assets.length()) {
          val asset = assets.optJSONObject(i) ?: continue
          val name = asset.optString("name", "")
          val url = asset.optString(primaryField, "").ifBlank {
            secondaryField?.let { asset.optString(it, "") }.orEmpty()
          }
          if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
            add(name to url)
          }
        }
      }
      if (apkAssets.isEmpty()) return null
      val abisToTry = supportedAbis.ifEmpty { listOf("arm64-v8a") }
      for (abi in abisToTry) {
        val exact = apkAssets.firstOrNull { (name, _) -> name.contains(abi, ignoreCase = true) }
        if (exact != null) return exact.second
      }
      val knownAbiTokens = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
      val universal = apkAssets.firstOrNull { (name, _) ->
        name.contains("universal", ignoreCase = true) ||
          knownAbiTokens.none { token -> name.contains(token, ignoreCase = true) }
      }
      return universal?.second
    }
  }

  private val _state = MutableStateFlow(UpdateCheckResult())
  val state: StateFlow<UpdateCheckResult> = _state.asStateFlow()

  private val updateHttpClient by lazy {
    XmusicHttpClients.baseClient.newBuilder()
      .connectTimeout(8_000L, TimeUnit.MILLISECONDS)
      .readTimeout(8_000L, TimeUnit.MILLISECONDS)
      .build()
  }

  private val checkLock = Any()
  private var checkJob: Job? = null
  private var downloadJob: Job? = null
  private var checkSeq: Long = 0L
  private var activeCheckSeq: Long = 0L
  private var activeCheckShowsSpinner: Boolean = false
  private var activeCheckChannel: String? = null
  private var lastCheckedChannel: String? = null
  private var lastCheckedAtMs: Long = 0L
  private var lastCheckSucceeded: Boolean = false

  fun startCheckForUpdates(channel: String) {
    val normalizedChannel = if (channel == "dev") "dev" else "stable"
    synchronized(checkLock) {
      val prev = checkJob
      val seq = ++checkSeq
      activeCheckSeq = seq
      activeCheckChannel = normalizedChannel
      activeCheckShowsSpinner = true
      checkJob = scope.launch {
        checkForUpdates(normalizedChannel, silent = false, requestSeq = seq)
      }
      prev?.cancel()
    }
  }

  /**
   * Runs a background or sheet-open update check unless the same channel is already being checked
   * or was checked recently within [minIntervalMs] (or [failureCooldownMs] after a failed check).
   */
  fun startCheckForUpdatesIfStale(
    channel: String,
    minIntervalMs: Long = AUTO_CHECK_STALE_INTERVAL_MS,
    failureCooldownMs: Long = FAILURE_RETRY_COOLDOWN_MS,
    silent: Boolean = true,
  ): Boolean {
    val normalizedChannel = if (channel == "dev") "dev" else "stable"
    synchronized(checkLock) {
      val nowMs = System.currentTimeMillis()
      val inFlightChannel = if (checkJob?.isActive == true) activeCheckChannel else null
      if (
        shouldSkipCheck(
          requestedChannel = normalizedChannel,
          activeCheckChannel = inFlightChannel,
          lastCheckedChannel = lastCheckedChannel,
          lastCheckedAtMs = lastCheckedAtMs,
          lastCheckSucceeded = lastCheckSucceeded,
          nowMs = nowMs,
          minIntervalMs = minIntervalMs,
          failureCooldownMs = failureCooldownMs,
        )
      ) {
        return false
      }
      val prev = checkJob
      val seq = ++checkSeq
      activeCheckSeq = seq
      activeCheckChannel = normalizedChannel
      activeCheckShowsSpinner = !silent
      checkJob = scope.launch {
        checkForUpdates(normalizedChannel, silent = silent, requestSeq = seq)
      }
      prev?.cancel()
      return true
    }
  }

  fun startDownloadAndInstall() {
    if (_state.value.isDownloading || downloadJob?.isActive == true) return
    downloadJob = scope.launch {
      downloadAndInstallUpdate()
    }
  }

  suspend fun checkForUpdates(channel: String, silent: Boolean = false, requestSeq: Long? = null) {
    val normalizedChannel = if (channel == "dev") "dev" else "stable"
    val seq = requestSeq ?: synchronized(checkLock) {
      val next = ++checkSeq
      activeCheckSeq = next
      activeCheckChannel = normalizedChannel
      activeCheckShowsSpinner = !silent
      next
    }
    if (!silent) {
      _state.update {
        it.copy(
          currentVersion = BuildConfig.VERSION_NAME,
          isChecking = true,
          errorMessage = null,
        )
      }
    }
    try {
      val result = withContext(Dispatchers.IO) {
        val verifyFallbackOnNoUpdate = !silent
        if (normalizedChannel == "dev") {
          fetchDevRelease(allowFallbackOnNoUpdate = verifyFallbackOnNoUpdate)
        } else {
          fetchStableRelease(allowFallbackOnNoUpdate = verifyFallbackOnNoUpdate)
        }
      }
      val isCurrent = synchronized(checkLock) {
        if (activeCheckSeq != seq) {
          false
        } else {
          lastCheckedChannel = normalizedChannel
          lastCheckedAtMs = System.currentTimeMillis()
          lastCheckSucceeded = true
          activeCheckChannel = null
          activeCheckShowsSpinner = false
          true
        }
      }
      if (!isCurrent) return
      _state.update { prev ->
        result.copy(
          isChecking = false,
          isDownloading = prev.isDownloading,
          downloadProgress = prev.downloadProgress,
          downloadedApkPath = prev.downloadedApkPath,
        )
      }
      appLogRepository?.log(
        LogLevel.INFO,
        LogCategory.DATA,
        "Update",
        "Checked updates (channel=$normalizedChannel, silent=$silent): current=${result.currentVersion}, latest=${result.latestVersion}, hasUpdate=${result.hasUpdate}",
      )
    } catch (ce: CancellationException) {
      val shouldClearChecking = synchronized(checkLock) {
        if (activeCheckSeq == seq) {
          activeCheckChannel = null
          activeCheckShowsSpinner = false
          true
        } else {
          !activeCheckShowsSpinner
        }
      }
      if (shouldClearChecking) {
        _state.update { it.copy(isChecking = false) }
      }
      throw ce
    } catch (e: Exception) {
      val isCurrent = synchronized(checkLock) {
        if (activeCheckSeq != seq) {
          false
        } else {
          lastCheckedChannel = normalizedChannel
          lastCheckedAtMs = System.currentTimeMillis()
          lastCheckSucceeded = false
          activeCheckChannel = null
          activeCheckShowsSpinner = false
          true
        }
      }
      if (!isCurrent) return
      appLogRepository?.log(
        LogLevel.WARN,
        LogCategory.DATA,
        "Update",
        "Update check failed (channel=$normalizedChannel, silent=$silent): ${e.message ?: e.javaClass.simpleName}",
        e,
      )
      _state.update {
        if (!silent) {
          it.copy(isChecking = false, errorMessage = e.message ?: "Network error")
        } else if (it.isChecking) {
          it.copy(isChecking = false)
        } else {
          it
        }
      }
    }
  }

  suspend fun downloadAndInstallUpdate() {
    val cur = _state.value
    val url = cur.downloadUrl ?: return
    if (cur.isDownloading) return
    val outFile = File(appContext.cacheDir, "updates/Xmusic-update.apk").apply {
      parentFile?.mkdirs()
    }
    val candidates = buildDownloadCandidates(url, cur.fallbackDownloadUrl)
    _state.update { it.copy(isDownloading = true, downloadProgress = 0f, errorMessage = null) }
    var lastError: Exception? = null
    for ((idx, candidateUrl) in candidates.withIndex()) {
      try {
        if (outFile.exists()) outFile.delete()
        if (idx > 0) {
          _state.update { it.copy(downloadProgress = 0f) }
        }
        var responseContentType: String? = null
        var expectedContentLength = -1L
        downloadHelper.downloadFile(
          request = DownloadRequest(
            jobId = 9001,
            fromUrl = candidateUrl,
            toFile = outFile.absolutePath,
          ),
          onBegin = { begin ->
            expectedContentLength = begin.contentLength
            responseContentType = begin.headers.entries
              .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
              ?.value
          },
          onProgress = { progress ->
            if (progress.contentLength > 0L) {
              val pct = (progress.bytesWritten.toFloat() / progress.contentLength.toFloat()).coerceIn(0f, 1f)
              _state.update { it.copy(downloadProgress = pct) }
            }
          },
        )
        validateDownloadedApk(
          file = outFile,
          contentType = responseContentType,
          expectedContentLength = expectedContentLength,
        )
        _state.update {
          it.copy(
            isDownloading = false,
            downloadProgress = 1f,
            downloadedApkPath = outFile.absolutePath,
          )
        }
        appLogRepository?.log(
          LogLevel.INFO,
          LogCategory.DATA,
          "Update",
          "Downloaded update APK v${cur.latestVersion} (${AppLogRepository.formatByteSize(outFile.length())}) via ${if (idx == 0) "primary" else "fallback"}",
        )
        permissionHelper.installApk(outFile.absolutePath)
        return
      } catch (ce: CancellationException) {
        if (outFile.exists()) outFile.delete()
        _state.update { it.copy(isDownloading = false) }
        throw ce
      } catch (e: Exception) {
        if (outFile.exists()) outFile.delete()
        lastError = e
        if (idx + 1 < candidates.size) {
          appLogRepository?.log(
            LogLevel.WARN,
            LogCategory.DATA,
            "Update",
            "Primary update download failed (v${cur.latestVersion}), falling back to mirror: ${e.message ?: e.javaClass.simpleName}",
          )
        }
      }
    }
    val err = lastError
    appLogRepository?.log(
      LogLevel.ERROR,
      LogCategory.DATA,
      "Update",
      "Update APK download failed (v${cur.latestVersion}): ${err?.message ?: err?.javaClass?.simpleName ?: "Unknown"}",
      err,
    )
    _state.update {
      it.copy(
        isDownloading = false,
        errorMessage = err?.message ?: "Download failed",
      )
    }
  }

  private fun fetchStableRelease(allowFallbackOnNoUpdate: Boolean = false): UpdateCheckResult {
    val abis = permissionHelper.getSupportedAbis()
    val cdn = runCatching { fetchJson(CDN_STABLE_JSON, bustCache = false) }.getOrNull()
    val cdnResult = cdn?.let { parseCdnReleaseJson(it, abis, defaultIsDev = false) }
    if (cdnResult != null) {
      val stale = isCdnManifestStale(cdn)
      if (cdnResult.hasUpdate || !shouldVerifyFallbackOnNoUpdate(silent = !allowFallbackOnNoUpdate, manifestStale = stale)) {
        return cdnResult
      }
      val verified = runCatching { fetchStableReleaseFromOrigin(abis) }.getOrNull()
      if (verified != null && compareVersions(verified.latestVersion, cdnResult.latestVersion) > 0) {
        appLogRepository?.log(
          LogLevel.WARN,
          LogCategory.DATA,
          "Update",
          "CDN stable manifest lagged behind GitHub (cdn=${cdnResult.latestVersion}, github=${verified.latestVersion}); using GitHub result",
        )
        return verified
      }
      return cdnResult
    }
    return fetchStableReleaseFromOrigin(abis)
  }

  private fun fetchStableReleaseFromOrigin(abis: List<String>): UpdateCheckResult {
    val gh = runCatching { fetchJson(GITHUB_LATEST_RELEASE, bustCache = false) }.getOrNull()
    if (gh != null && gh.optString("tag_name").isNotBlank()) {
      val ver = gh.optString("tag_name").trim().removePrefix("v").removePrefix("V")
      val desc = gh.optString("body", "")
      val ghApkUrl = selectApkDownloadUrl(gh.optJSONArray("assets"), abis) ?: fallbackApkUrl(ver)
      return UpdateCheckResult(
        currentVersion = BuildConfig.VERSION_NAME,
        latestVersion = ver,
        releaseNotes = desc,
        downloadUrl = toCdnDownloadUrl(ghApkUrl),
        fallbackDownloadUrl = ghApkUrl,
        isDevRelease = false,
        hasUpdate = compareVersions(ver, BuildConfig.VERSION_NAME) > 0,
      )
    }
    val jsonManifest = runCatching { fetchJson(JSDELIVR_VERSION_JSON, bustCache = true) }.getOrNull()
      ?: fetchJson(RAW_GITHUB_VERSION_JSON, bustCache = true)
    val ver = jsonManifest.optString("version", "").trim().removePrefix("v").removePrefix("V")
    val desc = jsonManifest.optString("desc", "")
    val ghApkUrl = if (ver.isNotBlank()) fallbackApkUrl(ver) else null
    return UpdateCheckResult(
      currentVersion = BuildConfig.VERSION_NAME,
      latestVersion = ver,
      releaseNotes = desc,
      downloadUrl = ghApkUrl?.let { toCdnDownloadUrl(it) },
      fallbackDownloadUrl = ghApkUrl,
      isDevRelease = false,
      hasUpdate = ver.isNotBlank() && compareVersions(ver, BuildConfig.VERSION_NAME) > 0,
    )
  }

  private fun fetchDevRelease(allowFallbackOnNoUpdate: Boolean = false): UpdateCheckResult {
    val abis = permissionHelper.getSupportedAbis()
    val cdn = runCatching { fetchJson(CDN_DEV_JSON, bustCache = false) }.getOrNull()
    val cdnResult = cdn?.let { parseCdnReleaseJson(it, abis, defaultIsDev = true) }
    if (cdnResult != null) {
      val stale = isCdnManifestStale(cdn)
      if (cdnResult.hasUpdate || !shouldVerifyFallbackOnNoUpdate(silent = !allowFallbackOnNoUpdate, manifestStale = stale)) {
        return cdnResult
      }
      val verified = runCatching { fetchDevReleaseFromOrigin(abis) }.getOrNull()
      if (verified != null && compareVersions(verified.latestVersion, cdnResult.latestVersion) > 0) {
        appLogRepository?.log(
          LogLevel.WARN,
          LogCategory.DATA,
          "Update",
          "CDN dev manifest lagged behind GitHub (cdn=${cdnResult.latestVersion}, github=${verified.latestVersion}); using GitHub result",
        )
        return verified
      }
      return cdnResult
    }
    return fetchDevReleaseFromOrigin(abis)
  }

  private fun fetchDevReleaseFromOrigin(abis: List<String>): UpdateCheckResult {
    val req = Request.Builder()
      .url(GITHUB_RELEASES_LIST)
      .header("User-Agent", USER_AGENT)
      .header("Accept", "application/vnd.github+json")
      .header("Cache-Control", "no-cache, no-store, max-age=0")
      .header("Pragma", "no-cache")
      .get()
      .build()
    val arr = updateHttpClient.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) error("HTTP ${resp.code}")
      JSONArray(resp.body?.string().orEmpty())
    }
    val rel = pickHighestRelease(arr)
    if (rel != null) {
      val ver = rel.optString("tag_name", "").trim().removePrefix("v").removePrefix("V")
      val ghApkUrl = selectApkDownloadUrl(rel.optJSONArray("assets"), abis) ?: fallbackApkUrl(ver)
      return UpdateCheckResult(
        currentVersion = BuildConfig.VERSION_NAME,
        latestVersion = ver,
        releaseNotes = rel.optString("body", ""),
        downloadUrl = toCdnDownloadUrl(ghApkUrl),
        fallbackDownloadUrl = ghApkUrl,
        isDevRelease = rel.optBoolean("prerelease", false) || ver.contains("-"),
        hasUpdate = compareVersions(ver, BuildConfig.VERSION_NAME) > 0,
      )
    }
    return fetchStableReleaseFromOrigin(abis)
  }

  private fun fetchJson(url: String, bustCache: Boolean = true): JSONObject {
    val targetUrl = if (bustCache) {
      val sep = if ('?' in url) '&' else '?'
      "$url${sep}t=${System.currentTimeMillis()}"
    } else {
      url
    }
    val req = Request.Builder()
      .url(targetUrl)
      .header("User-Agent", USER_AGENT)
      .header("Accept", "application/json")
      .header("Cache-Control", "no-cache, no-store, max-age=0")
      .header("Pragma", "no-cache")
      .get()
      .build()
    return updateHttpClient.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) error("HTTP ${resp.code}")
      JSONObject(resp.body?.string().orEmpty())
    }
  }
}
