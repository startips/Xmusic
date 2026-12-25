package com.startips.xmusic.core.util

import com.startips.xmusic.core.network.XmusicHttpClients
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Headers
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class DownloadRequest(
  val jobId: Int,
  val fromUrl: String,
  val toFile: String,
  val headers: Map<String, String> = emptyMap(),
  val connectTimeoutMs: Long = 15_000L,
  val readTimeoutMs: Long = 30_000L,
  val progressIntervalMs: Long = 500L,
  val progressDivider: Double = 0.0,
)

data class DownloadBeginInfo(
  val jobId: Int,
  val statusCode: Int,
  val contentLength: Long,
  val headers: Map<String, String>,
)

data class DownloadProgress(
  val jobId: Int,
  val contentLength: Long,
  val bytesWritten: Long,
)

data class DownloadResult(
  val jobId: Int,
  val statusCode: Int,
  val bytesWritten: Long,
)

/**
 * Native OkHttp file downloader backed by coroutine IO.
 */
class NativeDownloadHelper {
  private data class ActiveDownload(
    val job: Job?,
    @Volatile var call: Call? = null,
  )

  private val activeDownloads = ConcurrentHashMap<Int, ActiveDownload>()

  suspend fun downloadFile(
    request: DownloadRequest,
    onBegin: (DownloadBeginInfo) -> Unit = {},
    onProgress: (DownloadProgress) -> Unit = {},
  ): DownloadResult = withContext(Dispatchers.IO) {
    require(request.jobId > 0 && request.fromUrl.isNotBlank() && request.toFile.isNotBlank()) {
      "Invalid download parameters (jobId/fromUrl/toFile)"
    }

    val connectTimeoutMs = request.connectTimeoutMs.coerceAtLeast(1_000L)
    val readTimeoutMs = request.readTimeoutMs.coerceAtLeast(1_000L)
    val progressIntervalMs = request.progressIntervalMs.coerceAtLeast(0L)

    val headersBuilder = Headers.Builder()
    for ((k, v) in request.headers) {
      headersBuilder.add(k, v)
    }

    activeDownloads.remove(request.jobId)?.let { prev ->
      prev.call?.cancel()
      prev.job?.cancel()
    }

    val entry = ActiveDownload(job = currentCoroutineContext()[Job])
    activeDownloads[request.jobId] = entry

    val targetFile = File(request.toFile)
    val partFile = File("${targetFile.absolutePath}.part")
    var call: Call? = null
    val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
      if (cause != null) call?.cancel()
    }

    try {
      targetFile.parentFile?.mkdirs()
      if (partFile.exists()) partFile.delete()

      val client = XmusicHttpClients.downloadClient.newBuilder()
        .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
        .build()
      val httpRequest = Request.Builder()
        .url(request.fromUrl)
        .headers(headersBuilder.build())
        .get()
        .build()

      call = client.newCall(httpRequest)
      entry.call = call
      ensureActive()

      call.execute().use { response ->
        val statusCode = response.code
        val body = response.body
        val contentLength = body?.contentLength() ?: -1L

        if (!response.isSuccessful) {
          throw IOException("HTTP error status code: $statusCode")
        }
        if (body == null) {
          throw IOException("Empty response body")
        }

        val respHeaders = LinkedHashMap<String, String>()
        for (name in response.headers.names()) {
          response.headers[name]?.let { value -> respHeaders[name] = value }
        }
        onBegin(
          DownloadBeginInfo(
            jobId = request.jobId,
            statusCode = statusCode,
            contentLength = contentLength,
            headers = respHeaders,
          ),
        )

        var bytesWritten = 0L
        var lastNotifyMs = 0L
        var lastDividerStep = -1L
        val buffer = ByteArray(16 * 1024)

        body.byteStream().use { input ->
          FileOutputStream(partFile).use { output ->
            while (true) {
              ensureActive()
              val read = input.read(buffer)
              if (read < 0) break
              if (read == 0) continue
              output.write(buffer, 0, read)
              bytesWritten += read

              val now = System.currentTimeMillis()
              var shouldEmit = progressIntervalMs <= 0L || now - lastNotifyMs >= progressIntervalMs
              if (shouldEmit && request.progressDivider > 0.0 && contentLength > 0L) {
                val step = ((bytesWritten * 100.0 / contentLength) / request.progressDivider).toLong()
                if (step == lastDividerStep && bytesWritten < contentLength) {
                  shouldEmit = false
                } else {
                  lastDividerStep = step
                }
              }
              if (shouldEmit) {
                lastNotifyMs = now
                onProgress(DownloadProgress(request.jobId, contentLength, bytesWritten))
              }
            }
            output.flush()
          }
        }

        ensureActive()
        if (bytesWritten > 0L) {
          onProgress(DownloadProgress(request.jobId, contentLength, bytesWritten))
        }

        if (targetFile.exists()) {
          targetFile.delete()
        }
        if (!partFile.renameTo(targetFile)) {
          partFile.copyTo(targetFile, overwrite = true)
          partFile.delete()
        }

        DownloadResult(
          jobId = request.jobId,
          statusCode = statusCode,
          bytesWritten = bytesWritten,
        )
      }
    } catch (ce: CancellationException) {
      if (partFile.exists()) partFile.delete()
      throw ce
    } catch (ioe: IOException) {
      if (partFile.exists()) partFile.delete()
      if (!isActive || call?.isCanceled() == true) {
        throw CancellationException("Download canceled", ioe)
      }
      throw ioe
    } catch (t: Throwable) {
      if (partFile.exists()) partFile.delete()
      throw t
    } finally {
      cancelHandle?.dispose()
      activeDownloads.remove(request.jobId, entry)
    }
  }

  fun stopDownload(jobId: Int) {
    val active = activeDownloads.remove(jobId) ?: return
    active.call?.cancel()
    active.job?.cancel()
  }

  fun cancelAll() {
    val keys = activeDownloads.keys.toList()
    for (jobId in keys) {
      stopDownload(jobId)
    }
  }
}
