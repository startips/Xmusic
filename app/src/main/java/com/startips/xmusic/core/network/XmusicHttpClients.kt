package com.startips.xmusic.core.network

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Shared process-wide OkHttp connection pool and dispatcher derived across:
 * - ExoPlayer (`OkHttpDataSource`)
 * - Rust `xmusic-sdk` host HTTP bridge (`AndroidHostHttpClient`)
 * - Native downloader (`NativeDownloadHelper`)
 * - Coil 3 artwork loading
 */
object XmusicHttpClients {
  private val sharedPool = ConnectionPool(16, 5, TimeUnit.MINUTES)
  private val sharedDispatcher = Dispatcher()

  val baseClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectionPool(sharedPool)
      .dispatcher(sharedDispatcher)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  // Dedicated playback client sharing the socket pool without HTTP disk cache
  val mediaClient: OkHttpClient by lazy {
    baseClient.newBuilder()
      .connectTimeout(12_000L, TimeUnit.MILLISECONDS)
      .readTimeout(15_000L, TimeUnit.MILLISECONDS)
      .build()
  }

  val quickJsClient: OkHttpClient
    get() = baseClient

  val downloadClient: OkHttpClient
    get() = baseClient

  private const val ARTWORK_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36"

  val artworkClient: OkHttpClient by lazy {
    baseClient.newBuilder()
      .connectTimeout(4_500L, TimeUnit.MILLISECONDS)
      .readTimeout(6_000L, TimeUnit.MILLISECONDS)
      .addInterceptor { chain ->
        val req = chain.request()
        if (req.header("User-Agent") != null) {
          chain.proceed(req)
        } else {
          chain.proceed(
            req.newBuilder()
              .header("User-Agent", ARTWORK_USER_AGENT)
              .build(),
          )
        }
      }
      .build()
  }
}
