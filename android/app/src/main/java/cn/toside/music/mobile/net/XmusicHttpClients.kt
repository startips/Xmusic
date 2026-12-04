package cn.toside.music.mobile.net

import android.content.Context
import com.bumptech.glide.Priority
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.data.DataFetcher
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.load.model.ModelLoaderFactory
import com.bumptech.glide.load.model.MultiModelLoaderFactory
import com.facebook.react.modules.network.ReactCookieJarContainer
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * Shared process-wide OkHttp connection pool and dispatcher derived across:
 * - ExoPlayer (`OkHttpDataSource`)
 * - QuickJS UserApi sandbox (`QuickJsHttpClient`)
 * - Native downloader (`NativeDownloadHelper`)
 * - Glide & CoverPalette artwork fallback
 * - React Native networking & Fresco (`OkHttpClientProvider`)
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

  // Dedicated playback client sharing the socket pool without RN cookie jar or HTTP disk cache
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

  val artworkClient: OkHttpClient by lazy {
    baseClient.newBuilder()
      .connectTimeout(4_500L, TimeUnit.MILLISECONDS)
      .readTimeout(6_000L, TimeUnit.MILLISECONDS)
      .build()
  }

  /**
   * Builds the React Native networking client sharing our socket pool while preserving
   * `ReactCookieJarContainer` (required by RN `NetworkingModule`) and RN's 10 MiB HTTP cache.
   */
  fun createReactNativeClient(context: Context?): OkHttpClient {
    val builder = baseClient.newBuilder()
      .connectTimeout(0L, TimeUnit.MILLISECONDS)
      .readTimeout(0L, TimeUnit.MILLISECONDS)
      .writeTimeout(0L, TimeUnit.MILLISECONDS)
      .cookieJar(ReactCookieJarContainer())
    if (context != null) {
      val cacheDir = File(context.applicationContext.cacheDir, "http-cache")
      builder.cache(Cache(cacheDir, 10L * 1024L * 1024L))
    }
    return builder.build()
  }
}

class OkHttpGlideModelLoaderFactory(
  private val client: Call.Factory = XmusicHttpClients.artworkClient,
) : ModelLoaderFactory<GlideUrl, InputStream> {
  override fun build(multiFactory: MultiModelLoaderFactory): ModelLoader<GlideUrl, InputStream> =
    OkHttpGlideUrlLoader(client)

  override fun teardown() {}
}

private class OkHttpGlideUrlLoader(
  private val client: Call.Factory,
) : ModelLoader<GlideUrl, InputStream> {
  override fun buildLoadData(
    model: GlideUrl,
    width: Int,
    height: Int,
    options: Options,
  ): ModelLoader.LoadData<InputStream> {
    return ModelLoader.LoadData(model, OkHttpGlideDataFetcher(client, model))
  }

  override fun handles(model: GlideUrl): Boolean = true
}

private class OkHttpGlideDataFetcher(
  private val client: Call.Factory,
  private val url: GlideUrl,
) : DataFetcher<InputStream> {
  @Volatile
  private var call: Call? = null
  private var stream: InputStream? = null
  private var responseBody: ResponseBody? = null

  override fun loadData(priority: Priority, callback: DataFetcher.DataCallback<in InputStream>) {
    val requestBuilder = Request.Builder().url(url.toStringUrl())
    for ((key, value) in url.headers) {
      requestBuilder.addHeader(key, value)
    }
    val nextCall = client.newCall(requestBuilder.build())
    call = nextCall
    nextCall.enqueue(object : Callback {
      override fun onFailure(call: Call, e: IOException) {
        callback.onLoadFailed(e)
      }

      override fun onResponse(call: Call, response: Response) {
        val body = response.body
        responseBody = body
        if (!response.isSuccessful || body == null) {
          val code = response.code
          response.close()
          callback.onLoadFailed(IOException("Glide HTTP error $code"))
          return
        }
        stream = body.byteStream()
        callback.onDataReady(stream)
      }
    })
  }

  override fun cleanup() {
    try { stream?.close() } catch (_: Exception) {}
    try { responseBody?.close() } catch (_: Exception) {}
    stream = null
    responseBody = null
  }

  override fun cancel() {
    call?.cancel()
  }

  override fun getDataClass(): Class<InputStream> = InputStream::class.java

  override fun getDataSource(): DataSource = DataSource.REMOTE
}
