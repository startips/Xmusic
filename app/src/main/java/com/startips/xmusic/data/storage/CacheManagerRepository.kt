package com.startips.xmusic.data.storage

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.util.UnstableApi
import com.startips.xmusic.core.util.CacheUtils
import com.startips.xmusic.data.download.TrackDownloadManager
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.playback.cache.PlayerMediaCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

@Immutable
data class CacheStats(
  val mediaCacheBytes: Long = 0L,
  val appCacheBytes: Long = 0L,
  val metaCacheKeysCount: Int = 0,
  val downloadsBytes: Long = 0L,
  val downloadsCount: Int = 0,
  val isCalculating: Boolean = false,
  val isClearing: Boolean = false,
) {
  val totalCacheBytes: Long
    get() = mediaCacheBytes + appCacheBytes
}

/**
 * Computes and cleans Media3 streaming cache, app/image cache, metadata KV keys,
 * and reports downloaded music storage usage.
 */
@OptIn(UnstableApi::class)
class CacheManagerRepository(
  context: Context,
  private val storageEngine: XmusicStorageEngine,
  private val downloadsDirProvider: () -> File,
  private val scope: CoroutineScope,
  private val onClearExtraCaches: () -> Unit = {},
  private val appLogRepository: AppLogRepository? = null,
) {
  private val appContext = context.applicationContext

  private val _stats = MutableStateFlow(CacheStats())
  val stats: StateFlow<CacheStats> = _stats.asStateFlow()

  companion object {
    internal fun formatBytes(bytes: Long): String {
      val safe = bytes.coerceAtLeast(0L)
      return when {
        safe < 1024L -> "$safe B"
        safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
        safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
      }
    }
  }

  fun refreshStats() {
    _stats.update { it.copy(isCalculating = true) }
    scope.launch(Dispatchers.IO) {
      val mediaDir = resolveMediaCacheDir()
      val mediaBytes = CacheUtils.getDirSize(mediaDir)
      val internalCache = CacheUtils.getDirSize(appContext.cacheDir)
      val externalCache = CacheUtils.getDirSize(appContext.externalCacheDir)
      val preservedBytes = CacheUtils.getDirSize(File(appContext.cacheDir, "local_covers")) +
        CacheUtils.getDirSize(File(appContext.cacheDir, "updates")) +
        CacheUtils.getDirSize(File(appContext.cacheDir, "download_staging")) +
        CacheUtils.getDirSize(File(appContext.cacheDir, "logs")) +
        File(appContext.cacheDir, "widget_cover.png").let { if (it.isFile) it.length() else 0L }
      val appOtherBytes = (internalCache + externalCache - preservedBytes).coerceAtLeast(0L)

      val allKeys = storageEngine.getAllKeys()
      val metaKeysCount = allKeys.count {
        it.startsWith("@music_url__") ||
          it.startsWith("@lyric__") ||
          it.startsWith("@music_other_source__") ||
          it.startsWith(BrowseCacheRepository.KEY_PREFIX) ||
          it == "@media_cache_index_v1"
      }

      val (dlBytes, dlCount) = TrackDownloadManager.queryDownloadsStats(appContext)

      _stats.value = CacheStats(
        mediaCacheBytes = mediaBytes,
        appCacheBytes = appOtherBytes,
        metaCacheKeysCount = metaKeysCount,
        downloadsBytes = dlBytes,
        downloadsCount = dlCount,
        isCalculating = false,
        isClearing = false,
      )
    }
  }

  fun clearAllCaches() {
    if (_stats.value.isClearing) return
    val beforeStats = _stats.value
    _stats.update { it.copy(isClearing = true) }
    scope.launch(Dispatchers.IO) {
      try {
        PlayerMediaCache.clearCache(appContext)
        clearDirectoryChildren(
          appContext.cacheDir,
          preserveNames = setOf("widget_cover.png", "local_covers", "updates", "download_staging", "logs"),
        )
        appContext.externalCacheDir?.let { ext ->
          clearDirectoryChildren(ext, preserveNames = emptySet())
        }
        val metaKeys = storageEngine.getAllKeys().filter {
          it.startsWith("@music_url__") ||
            it.startsWith("@lyric__") ||
            it.startsWith("@music_other_source__") ||
            it.startsWith(BrowseCacheRepository.KEY_PREFIX) ||
            it == "@media_cache_index_v1"
        }
        if (metaKeys.isNotEmpty()) {
          storageEngine.multiRemove(metaKeys)
        }
        onClearExtraCaches()
        appLogRepository?.log(
          LogLevel.INFO,
          LogCategory.DATA,
          "Cache",
          "Cleared caches: media=${formatBytes(beforeStats.mediaCacheBytes)}, app=${formatBytes(beforeStats.appCacheBytes)}, metaKeys=${metaKeys.size}",
        )
      } catch (e: Exception) {
        appLogRepository?.log(
          LogLevel.ERROR,
          LogCategory.DATA,
          "Cache",
          "Clear caches failed: ${e.message ?: e.javaClass.simpleName}",
          e,
        )
      }
      refreshStats()
    }
  }

  private fun resolveMediaCacheDir(): File = PlayerMediaCache.getCacheDir(appContext)

  private fun clearDirectoryChildren(dir: File?, preserveNames: Set<String>) {
    if (dir == null || !dir.isDirectory) return
    val children = dir.listFiles() ?: return
    for (child in children) {
      if (child.name in preserveNames) continue
      if (child.isDirectory) {
        child.deleteRecursively()
      } else {
        child.delete()
      }
    }
  }
}
