package cn.toside.music.mobile.data.update

import android.content.Context
import androidx.compose.runtime.Immutable
import cn.toside.music.mobile.BuildConfig
import cn.toside.music.mobile.net.XmusicHttpClients
import cn.toside.music.mobile.utils.DevicePermissionHelper
import cn.toside.music.mobile.utils.DownloadRequest
import cn.toside.music.mobile.utils.NativeDownloadHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

@Immutable
data class UpdateCheckResult(
  val currentVersion: String = BuildConfig.VERSION_NAME,
  val latestVersion: String = "",
  val releaseNotes: String = "",
  val downloadUrl: String? = null,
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
  private val context: Context,
  private val downloadHelper: NativeDownloadHelper,
  private val permissionHelper: DevicePermissionHelper,
) {
  companion object {
    private const val JSDELIVR_VERSION_JSON =
      "https://cdn.jsdelivr.net/gh/startips/Xmusic@master/publish/version.json"
    private const val GITHUB_LATEST_RELEASE =
      "https://api.github.com/repos/startips/Xmusic/releases/latest"
    private const val GITHUB_RELEASES_LIST =
      "https://api.github.com/repos/startips/Xmusic/releases?per_page=10"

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

    internal fun selectApkDownloadUrl(assets: JSONArray?, supportedAbis: List<String>): String? {
      if (assets == null) return null
      val preferred = supportedAbis.firstOrNull { it == "arm64-v8a" || it == "armeabi-v7a" || it == "x86_64" }
        ?: "arm64-v8a"
      var fallbackApk: String? = null
      for (i in 0 until assets.length()) {
        val asset = assets.optJSONObject(i) ?: continue
        val name = asset.optString("name", "")
        val url = asset.optString("browser_download_url", "")
        if (!name.endsWith(".apk", ignoreCase = true) || url.isBlank()) continue
        if (name.contains(preferred, ignoreCase = true)) return url
        if (fallbackApk == null) fallbackApk = url
      }
      return fallbackApk
    }
  }

  private val _state = MutableStateFlow(UpdateCheckResult())
  val state: StateFlow<UpdateCheckResult> = _state.asStateFlow()

  suspend fun checkForUpdates(channel: String) {
    _state.update {
      it.copy(
        currentVersion = BuildConfig.VERSION_NAME,
        isChecking = true,
        errorMessage = null,
      )
    }
    try {
      val result = withContext(Dispatchers.IO) {
        if (channel == "dev") fetchDevRelease() else fetchStableRelease()
      }
      _state.value = result
    } catch (e: Exception) {
      _state.update {
        it.copy(
          isChecking = false,
          errorMessage = e.message ?: "Network error",
        )
      }
    }
  }

  suspend fun downloadAndInstallUpdate() {
    val cur = _state.value
    val url = cur.downloadUrl ?: return
    if (cur.isDownloading) return
    val outFile = File(context.cacheDir, "updates/Xmusic-update.apk").apply {
      parentFile?.mkdirs()
    }
    _state.update { it.copy(isDownloading = true, downloadProgress = 0f, errorMessage = null) }
    try {
      downloadHelper.downloadFile(
        request = DownloadRequest(
          jobId = 9001,
          fromUrl = url,
          toFile = outFile.absolutePath,
        ),
        onProgress = { progress ->
          if (progress.contentLength > 0L) {
            val pct = (progress.bytesWritten.toFloat() / progress.contentLength.toFloat()).coerceIn(0f, 1f)
            _state.update { it.copy(downloadProgress = pct) }
          }
        },
      )
      _state.update {
        it.copy(
          isDownloading = false,
          downloadProgress = 1f,
          downloadedApkPath = outFile.absolutePath,
        )
      }
      permissionHelper.installApk(outFile.absolutePath)
    } catch (e: Exception) {
      _state.update {
        it.copy(
          isDownloading = false,
          errorMessage = e.message ?: "Download failed",
        )
      }
    }
  }

  private fun fetchStableRelease(): UpdateCheckResult {
    val abis = permissionHelper.getSupportedAbis()
    val gh = runCatching { fetchJson(GITHUB_LATEST_RELEASE) }.getOrNull()
    if (gh != null && gh.optString("tag_name").isNotBlank()) {
      val ver = gh.optString("tag_name").removePrefix("v")
      val desc = gh.optString("body", "")
      val apkUrl = selectApkDownloadUrl(gh.optJSONArray("assets"), abis)
      return UpdateCheckResult(
        currentVersion = BuildConfig.VERSION_NAME,
        latestVersion = ver,
        releaseNotes = desc,
        downloadUrl = apkUrl,
        isDevRelease = false,
        hasUpdate = compareVersions(ver, BuildConfig.VERSION_NAME) > 0,
      )
    }
    val jsd = fetchJson(JSDELIVR_VERSION_JSON)
    val ver = jsd.optString("version", "").removePrefix("v")
    val desc = jsd.optString("desc", "")
    return UpdateCheckResult(
      currentVersion = BuildConfig.VERSION_NAME,
      latestVersion = ver,
      releaseNotes = desc,
      downloadUrl = if (ver.isNotBlank()) {
        "https://github.com/startips/Xmusic/releases/download/v$ver/Xmusic-$ver-arm64-v8a.apk"
      } else null,
      isDevRelease = false,
      hasUpdate = ver.isNotBlank() && compareVersions(ver, BuildConfig.VERSION_NAME) > 0,
    )
  }

  private fun fetchDevRelease(): UpdateCheckResult {
    val abis = permissionHelper.getSupportedAbis()
    val req = Request.Builder().url(GITHUB_RELEASES_LIST).header("Accept", "application/vnd.github+json").get().build()
    val arr = XmusicHttpClients.baseClient.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) error("HTTP ${resp.code}")
      JSONArray(resp.body?.string().orEmpty())
    }
    for (i in 0 until arr.length()) {
      val rel = arr.optJSONObject(i) ?: continue
      if (rel.optBoolean("draft", false)) continue
      val ver = rel.optString("tag_name", "").removePrefix("v")
      if (ver.isBlank()) continue
      return UpdateCheckResult(
        currentVersion = BuildConfig.VERSION_NAME,
        latestVersion = ver,
        releaseNotes = rel.optString("body", ""),
        downloadUrl = selectApkDownloadUrl(rel.optJSONArray("assets"), abis),
        isDevRelease = rel.optBoolean("prerelease", false) || ver.contains("-dev"),
        hasUpdate = compareVersions(ver, BuildConfig.VERSION_NAME) > 0,
      )
    }
    return fetchStableRelease()
  }

  private fun fetchJson(url: String): JSONObject {
    val req = Request.Builder().url(url).header("Accept", "application/json").get().build()
    return XmusicHttpClients.baseClient.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) error("HTTP ${resp.code}")
      JSONObject(resp.body?.string().orEmpty())
    }
  }
}
