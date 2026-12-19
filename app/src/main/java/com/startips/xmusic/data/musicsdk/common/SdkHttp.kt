package com.startips.xmusic.data.musicsdk.common

import com.startips.xmusic.core.network.XmusicHttpClients
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class HttpResponseData(
  val statusCode: Int,
  val body: String,
  val finalUrl: String,
)

data class HttpBytesResponse(
  val statusCode: Int,
  val body: ByteArray,
  val finalUrl: String,
)

/**
 * Coroutine-friendly OkHttp wrapper with immediate `call.cancel()` on coroutine cancellation.
 */
object SdkHttp {
  private const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024
  private const val SLOW_REQUEST_WARN_MS = 3_500L
  private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
  private val client: OkHttpClient by lazy {
    XmusicHttpClients.baseClient.newBuilder()
      .connectTimeout(12_000L, TimeUnit.MILLISECONDS)
      .readTimeout(15_000L, TimeUnit.MILLISECONDS)
      .build()
  }

  /**
   * Optional diagnostic callback wired by [com.startips.xmusic.core.AppGraph] to surface
   * HTTP failures, non-2xx responses, and slow requests into the runtime log without logging query secrets.
   */
  @Volatile
  var onDiagnostic: ((isError: Boolean, tag: String, message: String, err: Throwable?) -> Unit)? = null

  private fun sanitizeEndpoint(request: Request): String =
    "${request.url.host}${request.url.encodedPath}"

  suspend fun getText(
    url: String,
    headers: Map<String, String> = emptyMap(),
  ): HttpResponseData {
    val builder = Request.Builder().url(url).get()
    for ((k, v) in headers) builder.addHeader(k, v)
    return execute(builder.build())
  }

  suspend fun getBytes(
    url: String,
    headers: Map<String, String> = emptyMap(),
  ): HttpBytesResponse {
    val builder = Request.Builder().url(url).get()
    for ((k, v) in headers) builder.addHeader(k, v)
    return executeBytes(builder.build())
  }

  suspend fun postJson(
    url: String,
    jsonBody: String,
    headers: Map<String, String> = emptyMap(),
  ): HttpResponseData {
    val body = jsonBody.toRequestBody(JSON_MEDIA_TYPE)
    val builder = Request.Builder().url(url).post(body)
    for ((k, v) in headers) builder.addHeader(k, v)
    return execute(builder.build())
  }

  suspend fun postForm(
    url: String,
    form: Map<String, String>,
    headers: Map<String, String> = emptyMap(),
  ): HttpResponseData {
    val formBody = FormBody.Builder().apply {
      for ((k, v) in form) add(k, v)
    }.build()
    val builder = Request.Builder().url(url).post(formBody)
    for ((k, v) in headers) builder.addHeader(k, v)
    return execute(builder.build())
  }

  private suspend fun execute(request: Request): HttpResponseData = suspendCancellableCoroutine { cont ->
    val startNs = System.nanoTime()
    val call = client.newCall(request)
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
      override fun onFailure(call: Call, e: IOException) {
        if (!call.isCanceled()) {
          val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
          onDiagnostic?.invoke(
            true,
            "HTTP",
            "${request.method} ${sanitizeEndpoint(request)} failed (${elapsedMs}ms): ${e.message ?: e.javaClass.simpleName}",
            e,
          )
        }
        if (cont.isActive) cont.resumeWithException(e)
      }

      override fun onResponse(call: Call, response: Response) {
        response.use { resp ->
          val bodyText = try {
            val body = resp.body
            if (body == null) {
              ""
            } else {
              val bytes = body.byteStream().use { readCappedBytes(it, MAX_RESPONSE_BYTES) }
              val charset = body.contentType()?.charset(StandardCharsets.UTF_8) ?: StandardCharsets.UTF_8
              String(bytes, charset)
            }
          } catch (e: IOException) {
            if (!call.isCanceled()) {
              val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
              onDiagnostic?.invoke(
                true,
                "HTTP",
                "${request.method} ${sanitizeEndpoint(request)} read failed (${elapsedMs}ms): ${e.message ?: e.javaClass.simpleName}",
                e,
              )
            }
            if (cont.isActive) cont.resumeWithException(e)
            return
          }
          val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
          if (resp.code !in 200..299) {
            onDiagnostic?.invoke(
              false,
              "HTTP",
              "${request.method} ${sanitizeEndpoint(request)} -> HTTP ${resp.code} (${elapsedMs}ms)",
              null,
            )
          } else if (elapsedMs >= SLOW_REQUEST_WARN_MS) {
            onDiagnostic?.invoke(
              false,
              "HTTP",
              "Slow ${request.method} ${sanitizeEndpoint(request)} -> HTTP ${resp.code} (${elapsedMs}ms)",
              null,
            )
          }
          if (cont.isActive) {
            cont.resume(
              HttpResponseData(
                statusCode = resp.code,
                body = bodyText,
                finalUrl = resp.request.url.toString(),
              ),
            )
          }
        }
      }
    })
  }

  private suspend fun executeBytes(request: Request): HttpBytesResponse = suspendCancellableCoroutine { cont ->
    val startNs = System.nanoTime()
    val call = client.newCall(request)
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
      override fun onFailure(call: Call, e: IOException) {
        if (!call.isCanceled()) {
          val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
          onDiagnostic?.invoke(
            true,
            "HTTP",
            "${request.method} ${sanitizeEndpoint(request)} failed (${elapsedMs}ms): ${e.message ?: e.javaClass.simpleName}",
            e,
          )
        }
        if (cont.isActive) cont.resumeWithException(e)
      }

      override fun onResponse(call: Call, response: Response) {
        response.use { resp ->
          val bytes = try {
            resp.body?.byteStream()?.use { readCappedBytes(it, MAX_RESPONSE_BYTES) } ?: ByteArray(0)
          } catch (e: IOException) {
            if (!call.isCanceled()) {
              val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
              onDiagnostic?.invoke(
                true,
                "HTTP",
                "${request.method} ${sanitizeEndpoint(request)} read failed (${elapsedMs}ms): ${e.message ?: e.javaClass.simpleName}",
                e,
              )
            }
            if (cont.isActive) cont.resumeWithException(e)
            return
          }
          val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
          if (resp.code !in 200..299) {
            onDiagnostic?.invoke(
              false,
              "HTTP",
              "${request.method} ${sanitizeEndpoint(request)} -> HTTP ${resp.code} (${elapsedMs}ms)",
              null,
            )
          } else if (elapsedMs >= SLOW_REQUEST_WARN_MS) {
            onDiagnostic?.invoke(
              false,
              "HTTP",
              "Slow ${request.method} ${sanitizeEndpoint(request)} -> HTTP ${resp.code} (${elapsedMs}ms)",
              null,
            )
          }
          if (cont.isActive) {
            cont.resume(
              HttpBytesResponse(
                statusCode = resp.code,
                body = bytes,
                finalUrl = resp.request.url.toString(),
              ),
            )
          }
        }
      }
    })
  }

  private fun readCappedBytes(stream: InputStream, maxBytes: Int): ByteArray {
    val out = ByteArrayOutputStream(8192)
    val buf = ByteArray(16 * 1024)
    var total = 0
    while (true) {
      val read = stream.read(buf)
      if (read < 0) break
      if (read == 0) continue
      total += read
      if (total > maxBytes) {
        throw IOException("Response body exceeds limit ($maxBytes bytes)")
      }
      out.write(buf, 0, read)
    }
    return out.toByteArray()
  }
}
