package cn.toside.music.mobile.data.storage

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.util.UnstableApi
import cn.toside.music.mobile.cache.CacheUtils
import cn.toside.music.mobile.player.cache.PlayerMediaCache
import cn.toside.music.mobile.storage.XmusicStorageEngine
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
        File(appContext.cacheDir, "widget_cover.png").let { if (it.isFile) it.length() else 0L }
      val appOtherBytes = (internalCache + externalCache - preservedBytes).coerceAtLeast(0L)

      val allKeys = storageEngine.getAllKeys()
      val metaKeysCount = allKeys.count {
        it.startsWith("@music_url__") ||
          it.startsWith("@lyric__") ||
          it.startsWith("@music_other_source__") ||
          it.startsWith(BrowseCacheRepository.KEY_PREFIX)
      }

      val dlDir = downloadsDirProvider()
      val dlFiles = if (dlDir.isDirectory) {
        dlDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".tagtmp") }.orEmpty()
      } else {
        emptyList()
      }
      val dlBytes = dlFiles.sumOf { it.length() }

      _stats.value = CacheStats(
        mediaCacheBytes = mediaBytes,
        appCacheBytes = appOtherBytes,
        metaCacheKeysCount = metaKeysCount,
        downloadsBytes = dlBytes,
        downloadsCount = dlFiles.size,
        isCalculating = false,
        isClearing = false,
      )
    }
  }

  fun clearAllCaches() {
    if (_stats.value.isClearing) return
    _stats.update { it.copy(isClearing = true) }
    scope.launch(Dispatchers.IO) {
      try {
        PlayerMediaCache.clearCache(appContext)
        clearDirectoryChildren(appContext.cacheDir, preserveNames = setOf("widget_cover.png", "local_covers", "updates"))
        appContext.externalCacheDir?.let { ext ->
          clearDirectoryChildren(ext, preserveNames = emptySet())
        }
        val metaKeys = storageEngine.getAllKeys().filter {
          it.startsWith("@music_url__") ||
            it.startsWith("@lyric__") ||
            it.startsWith("@music_other_source__") ||
            it.startsWith(BrowseCacheRepository.KEY_PREFIX)
        }
        if (metaKeys.isNotEmpty()) {
          storageEngine.multiRemove(metaKeys)
        }
        onClearExtraCaches()
      } catch (_: Exception) {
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
