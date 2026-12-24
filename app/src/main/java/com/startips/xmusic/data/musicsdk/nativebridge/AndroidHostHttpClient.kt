package com.startips.xmusic.data.musicsdk.nativebridge

import com.startips.xmusic.core.network.XmusicHttpClients
import com.startips.xmusic.data.musicsdk.common.SdkHttp
import com.startips.xmusic.sdk.NativeHttpClient
import com.startips.xmusic.sdk.NativeHttpHeader
import com.startips.xmusic.sdk.NativeHttpMethod
import com.startips.xmusic.sdk.NativeHttpRequest
import com.startips.xmusic.sdk.NativeHttpResponse
import com.startips.xmusic.sdk.NativeSdkException
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Host-injected OkHttp implementation of [NativeHttpClient] for `xmusic-sdk` (Rust `wasmi` + QuickJS-NG).
 * Shares Xmusic's global [XmusicHttpClients.baseClient] connection pool & system proxy, enforces a
 * 16 MB response cap, and applies strict DNS + connected-peer SSRF validation when [NativeHttpRequest.enforceSsrf]
 * is enabled (UserApi custom sources).
 */
class AndroidHostHttpClient(
  private val baseClient: OkHttpClient = XmusicHttpClients.baseClient,
) : NativeHttpClient {

  companion object {
    private const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024
    private const val SLOW_REQUEST_WARN_MS = 3_500L

    @Volatile
    internal var allowLoopbackForTest: Boolean = false

    internal fun isDisallowedAddress(addr: InetAddress): Boolean {
      if (addr.isAnyLocalAddress ||
        addr.isLoopbackAddress ||
        addr.isLinkLocalAddress ||
        addr.isSiteLocalAddress ||
        addr.isMulticastAddress
      ) {
        return true
      }
      val bytes = addr.address
      if (bytes.size == 4) {
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        if (b0 == 0 || (b0 == 100 && (b1 and 0xC0) == 64)) return true
      } else if (bytes.size == 16) {
        val b0 = bytes[0].toInt() and 0xFF
        if ((b0 and 0xFE) == 0xFC) return true
      }
      return false
    }

    internal fun isDisallowedHostOrIp(host: String): Boolean {
      val clean = host.trim().trim('[', ']').lowercase(Locale.US)
      if (clean.isEmpty()) return true
      if (clean == "localhost" ||
        clean.endsWith(".localhost") ||
        clean.endsWith(".local") ||
        clean.endsWith(".internal")
      ) {
        return true
      }
      val isNumericLiteral = clean.all { it in '0'..'9' || it == '.' } || clean.contains(':')
      if (isNumericLiteral) {
        val addr = runCatching { InetAddress.getByName(clean) }.getOrNull() ?: return true
        return isDisallowedAddress(addr)
      }
      return false
    }

    internal fun validateSsrfUrl(url: String) {
      val parsed = url.toHttpUrlOrNull()
        ?: throw NativeSdkException.InvalidInput("Invalid HTTP(S) URL")
      if (parsed.scheme != "http" && parsed.scheme != "https") {
        throw NativeSdkException.SsrfBlocked("Unsupported URL scheme: ${parsed.scheme}")
      }
      if (!allowLoopbackForTest && isDisallowedHostOrIp(parsed.host)) {
        throw NativeSdkException.SsrfBlocked("Blocked local/private network request")
      }
    }

    private val sharedSsrfClientInstance: AndroidHostHttpClient by lazy { AndroidHostHttpClient() }

    /**
     * Fetches UTF-8 text from an untrusted URL (e.g. external script import) with full DNS +
     * redirect + connected-peer SSRF validation and a strict response byte cap.
     */
    internal fun fetchTextWithSsrf(
      url: String,
      maxBytes: Int = 2 * 1024 * 1024,
      timeoutMs: Long = 15_000L,
    ): Pair<Int, String> {
      validateSsrfUrl(url)
      val client = sharedSsrfClientInstance.ssrfBaseClient.newBuilder()
        .connectTimeout(timeoutMs.coerceAtMost(15_000L), TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(timeoutMs + 2_000L, TimeUnit.MILLISECONDS)
        .build()
      val req = Request.Builder()
        .url(url)
        .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
        .get()
        .build()
      client.newCall(req).execute().use { resp ->
        val bytes = resp.body?.byteStream()?.use { sharedSsrfClientInstance.readCappedBytes(it, maxBytes) }
          ?: ByteArray(0)
        return resp.code to String(bytes, Charsets.UTF_8)
      }
    }
  }

  private val ssrfDns = object : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
      val addresses = Dns.SYSTEM.lookup(hostname)
      if (!allowLoopbackForTest) {
        for (addr in addresses) {
          if (isDisallowedAddress(addr)) {
            throw IOException("SSRF_BLOCKED: Blocked private/local IP resolution for $hostname")
          }
        }
      }
      return addresses
    }
  }

  private val ssrfBaseClient: OkHttpClient by lazy {
    baseClient.newBuilder()
      .dns(ssrfDns)
      .addNetworkInterceptor { chain ->
        val req = chain.request()
        if (!allowLoopbackForTest) {
          val scheme = req.url.scheme.lowercase(Locale.US)
          if (scheme != "http" && scheme != "https") {
            throw IOException("SSRF_BLOCKED: Unsupported redirect scheme $scheme")
          }
          if (isDisallowedHostOrIp(req.url.host)) {
            throw IOException("SSRF_BLOCKED: Blocked redirect to local/private host")
          }
          val route = chain.connection()?.route()
          val isDirectConnection = route == null || route.proxy.type() == java.net.Proxy.Type.DIRECT
          val peer = chain.connection()?.socket()?.inetAddress
          if (isDirectConnection && peer != null && isDisallowedAddress(peer)) {
            throw IOException("SSRF_BLOCKED: Blocked connection to private/local IP")
          }
        }
        chain.proceed(req)
      }
      .build()
  }

  override fun execute(request: NativeHttpRequest): NativeHttpResponse {
    if (request.enforceSsrf) {
      validateSsrfUrl(request.url)
    }

    val timeoutMs = request.timeoutMs.toLong().coerceIn(2_000L, 60_000L)
    val selectedBase = if (request.enforceSsrf) ssrfBaseClient else baseClient
    val client = selectedBase.newBuilder()
      .connectTimeout(timeoutMs.coerceAtMost(15_000L), TimeUnit.MILLISECONDS)
      .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
      .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
      .callTimeout(timeoutMs + 2_000L, TimeUnit.MILLISECONDS)
      .build()

    val contentType = request.headers
      .firstOrNull { it.name.equals("Content-Type", ignoreCase = true) }
      ?.value
      ?.toMediaTypeOrNull()

    val methodStr = when (request.method) {
      NativeHttpMethod.GET -> "GET"
      NativeHttpMethod.POST -> "POST"
      NativeHttpMethod.PUT -> "PUT"
      NativeHttpMethod.DELETE -> "DELETE"
      NativeHttpMethod.PATCH -> "PATCH"
      NativeHttpMethod.HEAD -> "HEAD"
    }

    val reqBody = when {
      request.body != null -> request.body!!.toRequestBody(contentType)
      methodStr == "POST" || methodStr == "PUT" || methodStr == "PATCH" -> ByteArray(0).toRequestBody(contentType)
      else -> null
    }

    val okReq = try {
      val reqBuilder = Request.Builder().url(request.url).method(methodStr, reqBody)
      for (h in request.headers) {
        if (h.name.isNotBlank()) {
          reqBuilder.addHeader(h.name, h.value)
        }
      }
      reqBuilder.build()
    } catch (e: IllegalArgumentException) {
      throw NativeSdkException.InvalidInput(e.message ?: "Invalid URL or header")
    }
    val startNs = System.nanoTime()
    try {
      client.newCall(okReq).execute().use { resp ->
        val bodyBytes = resp.body?.byteStream()?.use { readCappedBytes(it, MAX_RESPONSE_BYTES) }
          ?: ByteArray(0)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        val endpoint = "${okReq.url.host}${okReq.url.encodedPath}"
        if (resp.code !in 200..299) {
          SdkHttp.onDiagnostic?.invoke(
            false,
            "HTTP",
            "$methodStr $endpoint -> HTTP ${resp.code} (${elapsedMs}ms)",
            null,
          )
        } else if (elapsedMs >= SLOW_REQUEST_WARN_MS) {
          SdkHttp.onDiagnostic?.invoke(
            false,
            "HTTP",
            "Slow $methodStr $endpoint -> HTTP ${resp.code} (${elapsedMs}ms)",
            null,
          )
        }
        val headers = ArrayList<NativeHttpHeader>(resp.headers.size)
        for (i in 0 until resp.headers.size) {
          headers.add(NativeHttpHeader(resp.headers.name(i), resp.headers.value(i)))
        }
        return NativeHttpResponse(
          statusCode = resp.code.toUShort(),
          statusMessage = resp.message,
          headers = headers,
          body = bodyBytes,
          finalUrl = resp.request.url.toString(),
        )
      }
    } catch (e: NativeSdkException) {
      throw e
    } catch (e: IOException) {
      val msg = e.message ?: e.javaClass.simpleName
      if (msg.startsWith("SSRF_BLOCKED:")) {
        throw NativeSdkException.SsrfBlocked(msg.removePrefix("SSRF_BLOCKED:").trim())
      }
      val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
      val endpoint = "${okReq.url.host}${okReq.url.encodedPath}"
      SdkHttp.onDiagnostic?.invoke(
        true,
        "HTTP",
        "$methodStr $endpoint failed (${elapsedMs}ms): $msg",
        e,
      )
      throw NativeSdkException.Network(msg)
    } catch (e: Exception) {
      throw NativeSdkException.Network(e.message ?: e.javaClass.simpleName)
    }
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
