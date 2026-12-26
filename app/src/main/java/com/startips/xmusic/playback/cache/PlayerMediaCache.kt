package com.startips.xmusic.playback.cache

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import com.startips.xmusic.core.network.XmusicHttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.InterruptedIOException
import java.util.TreeSet
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

/**
 * Manages Media3 SimpleCache at files/TrackPlayer (preserving legacy cache compatibility),
 * builds cached/local MediaSource instances, and drives low-priority next-track leading
 * audio prefetching via CacheWriter without competing with active playback connections.
 */
@UnstableApi
object PlayerMediaCache {
  private const val TAG = "PlayerMediaCache"
  private const val CACHE_DIR_NAME = "TrackPlayer"
  private const val DEFAULT_NEXT_PREFETCH_BYTES = 4L * 1024L * 1024L
  private const val CACHE_WRITER_BUF_BYTES = 64 * 1024
  internal const val FULL_CACHE_TAIL_TOLERANCE_BYTES = 256L
  internal const val FULL_CACHE_MIN_TOLERANCE_LENGTH_BYTES = 4096L

  internal fun requiredPrefixLength(knownLength: Long): Long {
    if (knownLength <= 0L) return 0L
    return if (knownLength > FULL_CACHE_MIN_TOLERANCE_LENGTH_BYTES) {
      knownLength - FULL_CACHE_TAIL_TOLERANCE_BYTES
    } else {
      knownLength
    }
  }

  internal fun isSpanPrefixComplete(knownLength: Long, cachedPrefixBytes: Long): Boolean {
    if (knownLength <= 0L) return false
    val required = requiredPrefixLength(knownLength)
    return required > 0L && cachedPrefixBytes >= required
  }

  internal class XmusicLoadErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
      val cause = loadErrorInfo.exception
      val responseCode = (cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
      if (responseCode != null && isFastFailHttpStatus(responseCode)) {
        return C.TIME_UNSET
      }
      return super.getRetryDelayMsFor(loadErrorInfo)
    }

    companion object {
      internal fun isFastFailHttpStatus(code: Int): Boolean =
        code == 400 || code == 401 || code == 403 || code == 404 || code == 410 || code == 416
    }
  }

  private val loadErrorHandlingPolicy = XmusicLoadErrorHandlingPolicy()

  private class DynamicLruCacheEvictor(initialMaxBytes: Long) : CacheEvictor {
    @Volatile
    var maxBytes: Long = initialMaxBytes.coerceAtLeast(0L)
    private val leastRecentlyUsed = TreeSet<CacheSpan> { lhs, rhs ->
      val d = lhs.lastTouchTimestamp - rhs.lastTouchTimestamp
      if (d == 0L) lhs.compareTo(rhs) else if (d < 0L) -1 else 1
    }
    private var currentSize: Long = 0L

    override fun requiresCacheSpanTouches(): Boolean = true

    override fun onCacheInitialized() {}

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
      if (length != C.LENGTH_UNSET.toLong()) {
        evictCache(cache, length)
      }
    }

    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
      synchronized(this) {
        if (leastRecentlyUsed.add(span)) {
          currentSize += span.length
        }
      }
      evictCache(cache, 0L)
    }

    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
      synchronized(this) {
        if (leastRecentlyUsed.remove(span)) {
          currentSize = (currentSize - span.length).coerceAtLeast(0L)
        }
      }
    }

    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
      onSpanRemoved(cache, oldSpan)
      onSpanAdded(cache, newSpan)
    }

    fun updateMaxBytes(cache: Cache, nextMaxBytes: Long) {
      maxBytes = nextMaxBytes.coerceAtLeast(0L)
      evictCache(cache, 0L)
    }

    private fun evictCache(cache: Cache, requiredSpace: Long) {
      while (true) {
        val candidate = synchronized(this) {
          if (currentSize + requiredSpace <= maxBytes || leastRecentlyUsed.isEmpty()) null
          else leastRecentlyUsed.first()
        } ?: break
        try {
          cache.removeSpan(candidate)
        } catch (_: Exception) {
          break
        }
        val stillFirst = synchronized(this) {
          leastRecentlyUsed.isNotEmpty() && leastRecentlyUsed.first() === candidate
        }
        if (stillFirst) break
      }
    }
  }

  private class PrefetchHandle {
    val cancelled = AtomicBoolean(false)
    @Volatile
    var writer: CacheWriter? = null
    @Volatile
    var activeCall: Call? = null

    fun cancel() {
      if (cancelled.compareAndSet(false, true)) {
        try {
          activeCall?.cancel()
        } catch (_: Exception) {}
        try {
          writer?.cancel()
        } catch (_: Exception) {}
      }
    }
  }

  private val lock = Any()
  private var cache: SimpleCache? = null
  private var evictor: DynamicLruCacheEvictor? = null
  private var maxCacheBytes: Long = 0L

  fun getCacheDir(context: Context): File = File(context.applicationContext.filesDir, CACHE_DIR_NAME)

  private val prefetchExecutorInitialized = AtomicBoolean(false)
  private val prefetchExecutor by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
    prefetchExecutorInitialized.set(true)
    Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "XmusicCachePrefetch").apply {
        priority = Thread.MIN_PRIORITY
        isDaemon = true
      }
    }
  }
  private val cacheMaintenanceDispatcher = Dispatchers.IO.limitedParallelism(1)
  private val cacheMaintenanceExecutor = Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "XmusicCacheMaintenance").apply {
      priority = Thread.MIN_PRIORITY
      isDaemon = true
    }
  }
  private val nextJobSeq = AtomicInteger(0)
  @Volatile
  private var nextTrackJob: PrefetchHandle? = null

  fun init(context: Context, maxBytes: Long) {
    synchronized(lock) {
      if (cache != null) {
        updateMaxCacheSizeLocked(context, maxBytes)
        return
      }
      if (maxBytes <= 0L) {
        maxCacheBytes = 0L
        return
      }
      maxCacheBytes = maxBytes
      val cacheDir = getCacheDir(context)
      val nextEvictor = DynamicLruCacheEvictor(maxBytes)
      val created = createSimpleCacheSafely(context.applicationContext, cacheDir, nextEvictor)
      cache = created
      evictor = if (created != null) nextEvictor else null
    }
  }

  fun updateMaxCacheSize(context: Context, maxBytes: Long) {
    synchronized(lock) {
      updateMaxCacheSizeLocked(context, maxBytes)
    }
  }

  private fun updateMaxCacheSizeLocked(context: Context, maxBytes: Long) {
    val safeBytes = maxBytes.coerceAtLeast(0L)
    maxCacheBytes = safeBytes
    if (safeBytes <= 0L) {
      cancelAllPrefetch()
      val existing = cache
      evictor?.let { ev ->
        if (existing != null) ev.updateMaxBytes(existing, 0L) else ev.maxBytes = 0L
      }
      if (existing != null) {
        clearCacheEntriesLocked()
      } else {
        clearCacheDirFiles(context)
      }
      return
    }
    val existing = cache
    if (existing != null) {
      evictor?.updateMaxBytes(existing, safeBytes)
    } else {
      val cacheDir = getCacheDir(context)
      val nextEvictor = DynamicLruCacheEvictor(safeBytes)
      val created = createSimpleCacheSafely(context.applicationContext, cacheDir, nextEvictor)
      cache = created
      evictor = if (created != null) nextEvictor else null
    }
  }

  private fun createSimpleCacheSafely(
    appContext: Context,
    cacheDir: File,
    cacheEvictor: DynamicLruCacheEvictor,
  ): SimpleCache? {
    return try {
      if (!cacheDir.exists()) cacheDir.mkdirs()
      SimpleCache(
        cacheDir,
        cacheEvictor,
        StandaloneDatabaseProvider(appContext),
      )
    } catch (e: Exception) {
      Log.w(TAG, "SimpleCache init failed, resetting cache dir", e)
      try {
        cacheDir.deleteRecursively()
        cacheDir.mkdirs()
        SimpleCache(
          cacheDir,
          cacheEvictor,
          StandaloneDatabaseProvider(appContext),
        )
      } catch (retryEx: Exception) {
        Log.e(TAG, "SimpleCache recovery failed", retryEx)
        null
      }
    }
  }

  /**
   * Returns true when the media payload for [keyOrUrl] is completely cached for playback
   * (known content length > 0 and all bytes in [0, requiredPrefix) are present in SimpleCache,
   * tolerating up to [FULL_CACHE_TAIL_TOLERANCE_BYTES] at the very tail for MP3 ID3v1 trailers
   * that ExoPlayer stops before reading).
   */
  fun isCached(keyOrUrl: String): Boolean {
    synchronized(lock) {
      if (maxCacheBytes <= 0L) return false
      val c = cache ?: return false
      return try {
        val knownLength = ContentMetadata.getContentLength(c.getContentMetadata(keyOrUrl))
        if (knownLength <= 0L) return false
        val required = requiredPrefixLength(knownLength)
        isSpanPrefixComplete(knownLength, c.getCachedBytes(keyOrUrl, 0L, required))
      } catch (_: Exception) {
        false
      }
    }
  }

  /**
   * Returns true if at least [minBytes] (or full content if shorter) from position 0 are cached.
   */
  fun isLeadingCached(keyOrUrl: String, minBytes: Long = 64L * 1024L): Boolean {
    synchronized(lock) {
      val c = cache ?: return false
      return try {
        val knownLength = ContentMetadata.getContentLength(c.getContentMetadata(keyOrUrl))
        val target = if (knownLength > 0L) min(knownLength, minBytes) else minBytes
        target > 0L && c.getCachedBytes(keyOrUrl, 0L, target) >= target
      } catch (_: Exception) {
        false
      }
    }
  }

  fun getCacheSizeBytes(): Double {
    synchronized(lock) {
      return (cache?.cacheSpace ?: 0L).toDouble()
    }
  }

  fun removeResource(key: String?) {
    if (key.isNullOrBlank()) return
    synchronized(lock) {
      runCatching { cache?.removeResource(key) }
    }
  }

  /**
   * Enqueues cache eviction onto a single-thread FIFO lane so callers on the main thread
   * never block on SimpleCache locks/SQLite/file deletion while preserving ordering with
   * [removeResourceSuspending].
   */
  fun removeResourceAsync(key: String?) {
    if (key.isNullOrBlank()) return
    cacheMaintenanceExecutor.execute {
      removeResource(key)
    }
  }

  suspend fun removeResourceSuspending(key: String?) {
    if (key.isNullOrBlank()) return
    withContext(cacheMaintenanceDispatcher) {
      val latch = java.util.concurrent.CountDownLatch(1)
      cacheMaintenanceExecutor.execute {
        try {
          removeResource(key)
        } finally {
          latch.countDown()
        }
      }
      runCatching { latch.await(5L, TimeUnit.SECONDS) }
    }
  }

  private fun clearCacheDirFiles(context: Context) {
    val dir = getCacheDir(context)
    if (dir.isDirectory) {
      dir.listFiles()?.forEach { child ->
        runCatching {
          if (child.isDirectory) child.deleteRecursively() else child.delete()
        }
      }
    }
  }

  fun clearCache(context: Context? = null) {
    cancelAllPrefetch()
    synchronized(lock) {
      if (cache != null) {
        clearCacheEntriesLocked()
      } else if (context != null) {
        clearCacheDirFiles(context)
      }
    }
  }

  private fun clearCacheEntriesLocked() {
    val c = cache ?: return
    val keys = try {
      c.keys.toList()
    } catch (_: Exception) {
      emptyList()
    }
    for (key in keys) {
      try {
        c.removeResource(key)
      } catch (e: Exception) {
        Log.w(TAG, "Failed to remove cached key: $key", e)
      }
    }
  }

  fun release() {
    cancelAllPrefetch()
    if (prefetchExecutorInitialized.get()) {
      runCatching {
        prefetchExecutor.submit {}.get(1_500L, TimeUnit.MILLISECONDS)
      }
    }
    synchronized(lock) {
      releaseLocked()
      evictor = null
    }
  }

  private fun releaseLocked() {
    try {
      cache?.release()
    } catch (e: Exception) {
      Log.w(TAG, "Failed to release SimpleCache", e)
    } finally {
      cache = null
    }
  }

  fun isLocalUri(uri: Uri?): Boolean {
    if (uri == null) return false
    val scheme = uri.scheme
    val host = uri.host
    return scheme == null ||
      scheme == ContentResolver.SCHEME_FILE ||
      scheme == ContentResolver.SCHEME_ANDROID_RESOURCE ||
      scheme == ContentResolver.SCHEME_CONTENT ||
      scheme == "res" ||
      host == null ||
      host == "localhost" ||
      host == "127.0.0.1" ||
      host == "[::1]"
  }

  private fun buildHttpDataSourceFactory(
    context: Context,
    userAgent: String?,
    headers: Map<String, String>?,
    callFactory: Call.Factory = XmusicHttpClients.mediaClient,
  ): OkHttpDataSource.Factory {
    val ua = if (!userAgent.isNullOrEmpty()) userAgent else Util.getUserAgent(context, "Xmusic")
    val httpFactory = OkHttpDataSource.Factory(callFactory)
      .setUserAgent(ua)
    if (!headers.isNullOrEmpty()) {
      httpFactory.setDefaultRequestProperties(headers)
    }
    return httpFactory
  }

  private fun buildCacheDataSourceFactory(
    activeCache: SimpleCache,
    context: Context,
    userAgent: String?,
    headers: Map<String, String>?,
    callFactory: Call.Factory = XmusicHttpClients.mediaClient,
  ): CacheDataSource.Factory {
    val httpFactory = buildHttpDataSourceFactory(context, userAgent, headers, callFactory)
    val sinkFactory = CacheDataSink.Factory()
      .setCache(activeCache)
      .setFragmentSize(CacheDataSink.DEFAULT_FRAGMENT_SIZE)
    return CacheDataSource.Factory()
      .setCache(activeCache)
      .setUpstreamDataSourceFactory(httpFactory)
      .setCacheWriteDataSinkFactory(sinkFactory)
      .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
  }

  /**
   * Resolves a legacy raw filesystem path (e.g. /sdcard/... or /storage/emulated/0/...)
   * to its MediaStore content:// URI when direct POSIX reads are restricted by Scoped Storage.
   */
  fun resolvePlayableLocalUri(context: Context, uri: Uri): Uri {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return uri
    val scheme = uri.scheme
    if (scheme != null && scheme != ContentResolver.SCHEME_FILE) return uri
    val rawPath = uri.path ?: return uri
    val file = File(rawPath)
    if (file.exists() && file.canRead()) return uri

    val normalizedPath = if (rawPath.startsWith("/sdcard/")) {
      "/storage/emulated/0/" + rawPath.removePrefix("/sdcard/")
    } else {
      rawPath
    }
    return try {
      context.applicationContext.contentResolver.query(
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        arrayOf(MediaStore.Audio.Media._ID),
        "${MediaStore.Audio.Media.DATA} = ?",
        arrayOf(normalizedPath),
        null,
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          val id = cursor.getLong(0)
          ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
        } else {
          uri
        }
      } ?: uri
    } catch (_: Exception) {
      uri
    }
  }

  fun buildMediaSource(
    context: Context,
    uri: Uri,
    userAgent: String?,
    headers: Map<String, String>?,
    cacheKey: String? = null,
    mediaId: String? = null,
  ): MediaSource {
    val isLocal = isLocalUri(uri)
    val effectiveUri = if (isLocal) resolvePlayableLocalUri(context, uri) else uri
    val dsFactory: DataSource.Factory = if (isLocal) {
      DefaultDataSource.Factory(context)
    } else {
      val activeCache = synchronized(lock) { if (maxCacheBytes > 0L) cache else null }
      if (activeCache != null) {
        buildCacheDataSourceFactory(activeCache, context, userAgent, headers)
      } else {
        buildHttpDataSourceFactory(context, userAgent, headers)
      }
    }

    val mediaItemBuilder = MediaItem.Builder().setUri(effectiveUri)
    if (!mediaId.isNullOrBlank()) {
      mediaItemBuilder.setMediaId(mediaId)
    }
    if (!isLocal && !cacheKey.isNullOrBlank()) {
      mediaItemBuilder.setCustomCacheKey(cacheKey)
    }
    val extractorsFactory = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
    return ProgressiveMediaSource.Factory(dsFactory, extractorsFactory)
      .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
      .createMediaSource(mediaItemBuilder.build())
  }

  fun cancelNextTrackPrefetch() {
    nextJobSeq.incrementAndGet()
    nextTrackJob?.cancel()
    nextTrackJob = null
  }

  fun cancelAllPrefetch() {
    cancelNextTrackPrefetch()
  }

  /**
   * Pre-caches the leading bytes (default 4 MiB) of the upcoming track into SimpleCache
   * for instant zero-rebuffer track transitions.
   */
  fun prefetchNextTrack(
    context: Context,
    url: String,
    userAgent: String?,
    headers: Map<String, String>?,
    cacheKey: String?,
    maxBytes: Long = DEFAULT_NEXT_PREFETCH_BYTES,
  ) {
    val appCtx = context.applicationContext
    val uri = Uri.parse(url)
    if (isLocalUri(uri)) return

    val activeCache: SimpleCache
    val budget: Long
    synchronized(lock) {
      if (maxCacheBytes <= 0L) return
      activeCache = cache ?: return
      budget = min(maxBytes.coerceIn(512L * 1024L, 12L * 1024L * 1024L), maxCacheBytes / 4L)
    }
    if (budget <= 0L) return

    val key = cacheKey?.takeIf { it.isNotBlank() } ?: url
    val seq = nextJobSeq.incrementAndGet()
    nextTrackJob?.cancel()
    val handle = PrefetchHandle()
    nextTrackJob = handle

    prefetchExecutor.execute {
      if (handle.cancelled.get() || seq != nextJobSeq.get()) return@execute
      runCacheWriter(
        appContext = appCtx,
        activeCache = activeCache,
        uri = uri,
        key = key,
        userAgent = userAgent,
        headers = headers,
        targetLength = budget,
        maxBudgetBytes = budget,
        handle = handle,
        isStillActive = { !handle.cancelled.get() && seq == nextJobSeq.get() },
      )
    }
  }

  private fun runCacheWriter(
    appContext: Context,
    activeCache: SimpleCache,
    uri: Uri,
    key: String,
    userAgent: String?,
    headers: Map<String, String>?,
    targetLength: Long,
    maxBudgetBytes: Long,
    handle: PrefetchHandle,
    isStillActive: () -> Boolean,
  ) {
    try {
      synchronized(lock) {
        if (cache !== activeCache || !isStillActive()) return
      }
      val knownLength = try {
        ContentMetadata.getContentLength(activeCache.getContentMetadata(key))
      } catch (_: Exception) {
        C.LENGTH_UNSET.toLong()
      }
      if (knownLength > 0L) {
        val checkLen = if (targetLength > 0L) min(knownLength, targetLength) else knownLength
        val alreadyCached = try {
          activeCache.getCachedBytes(key, 0L, checkLen)
        } catch (_: Exception) {
          0L
        }
        if (alreadyCached >= checkLen) return
      }

      val specLength = if (targetLength > 0L) {
        if (knownLength > 0L) min(knownLength, targetLength) else targetLength
      } else {
        C.LENGTH_UNSET.toLong()
      }

      val cancellableCallFactory = Call.Factory { req: Request ->
        val call = XmusicHttpClients.mediaClient.newCall(req)
        handle.activeCall = call
        if (handle.cancelled.get() || !isStillActive()) {
          call.cancel()
        }
        call
      }
      val ds = buildCacheDataSourceFactory(activeCache, appContext, userAgent, headers, cancellableCallFactory)
        .createDataSourceForDownloading()
      val dataSpec = DataSpec.Builder()
        .setUri(uri)
        .setPosition(0L)
        .setLength(specLength)
        .setKey(key)
        .build()
      val writer = CacheWriter(
        ds,
        dataSpec,
        ByteArray(CACHE_WRITER_BUF_BYTES),
      ) { _, bytesCached, _ ->
        if (!isStillActive() || bytesCached > maxBudgetBytes) {
          handle.cancel()
          throw InterruptedIOException("Prefetch cancelled or over budget")
        }
      }
      handle.writer = writer
      if (!isStillActive()) return
      writer.cache()
    } catch (_: InterruptedIOException) {
    } catch (_: InterruptedException) {
    } catch (e: Exception) {
      if (isStillActive()) {
        Log.d(TAG, "Background prefetch skipped/incomplete for $key: ${e.message}")
      }
    } finally {
      handle.activeCall = null
      handle.writer = null
    }
  }
}
