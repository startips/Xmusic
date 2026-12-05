package cn.toside.music.mobile.data.musicsdk.common

import cn.toside.music.mobile.net.XmusicHttpClients
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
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
  private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
  private val client: OkHttpClient by lazy {
    XmusicHttpClients.baseClient.newBuilder()
      .connectTimeout(12_000L, TimeUnit.MILLISECONDS)
      .readTimeout(15_000L, TimeUnit.MILLISECONDS)
      .build()
  }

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
    val call = client.newCall(request)
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
      override fun onFailure(call: Call, e: IOException) {
        if (cont.isActive) cont.resumeWithException(e)
      }

      override fun onResponse(call: Call, response: Response) {
        response.use { resp ->
          val bodyText = try {
            resp.body?.string().orEmpty()
          } catch (e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
            return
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
    val call = client.newCall(request)
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
      override fun onFailure(call: Call, e: IOException) {
        if (cont.isActive) cont.resumeWithException(e)
      }

      override fun onResponse(call: Call, response: Response) {
        response.use { resp ->
          val bytes = try {
            resp.body?.bytes() ?: ByteArray(0)
          } catch (e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
            return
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
}
