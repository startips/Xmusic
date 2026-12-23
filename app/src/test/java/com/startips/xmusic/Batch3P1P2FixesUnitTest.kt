package com.startips.xmusic

import com.startips.xmusic.data.backup.WebDavRepository
import com.startips.xmusic.data.download.TrackDownloadManager
import com.startips.xmusic.data.musicsdk.nativebridge.AndroidHostHttpClient
import com.startips.xmusic.data.update.AppUpdateRepository
import com.startips.xmusic.sdk.NativeHttpMethod
import com.startips.xmusic.sdk.NativeHttpRequest
import com.startips.xmusic.sdk.NativeSdkException
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.nio.charset.StandardCharsets

class Batch3P1P2FixesUnitTest {

  @Test
  fun webDavPropfindParser_blocksXxeDoctypePayloads() {
    val xxeXml = """
      <?xml version="1.0" encoding="UTF-8"?>
      <!DOCTYPE foo [
        <!ENTITY xxe SYSTEM "file:///etc/passwd">
      ]>
      <d:multistatus xmlns:d="DAV:">
        <d:response>
          <d:href>/Xmusic/&xxe;.json</d:href>
        </d:response>
      </d:multistatus>
    """.trimIndent()
    val parsed = WebDavRepository.parsePropfindXml(xxeXml)
    assertTrue("XXE payload with DOCTYPE must be rejected", parsed.isEmpty())
  }

  @Test
  fun androidHostHttpClient_blocksSsrfPrivateAndLoopbackTargets() {
    AndroidHostHttpClient.allowLoopbackForTest = false
    val blocked = listOf(
      "http://127.0.0.1:8080/secret",
      "http://localhost/admin",
      "http://10.0.0.1/internal",
      "http://192.168.1.1/router",
      "http://169.254.169.254/latest/meta-data/",
      "http://100.64.0.1/cgnat",
      "http://[::1]:8080/loopback",
      "file:///etc/passwd",
    )
    for (url in blocked) {
      try {
        AndroidHostHttpClient.validateSsrfUrl(url)
        fail("Expected SSRF URL to be blocked: $url")
      } catch (_: NativeSdkException) {
        // expected
      }
    }
    // Public HTTPS URL must be allowed
    AndroidHostHttpClient.validateSsrfUrl("https://api.example.com/v1/track")
  }

  @Test
  fun appUpdateSelectApkUrl_rejectsMismatchedAbiAndSupportsUniversalFallback() {
    val mismatchedAssets = JSONArray().apply {
      put(JSONObject().apply {
        put("name", "xmusic-v4.0.1-x86_64.apk")
        put("browser_download_url", "https://example.com/x86_64.apk")
      })
    }
    assertNull(
      "Must not pick x86_64 APK on an arm64-v8a-only device",
      AppUpdateRepository.selectApkDownloadUrl(mismatchedAssets, listOf("arm64-v8a")),
    )

    val withUniversal = JSONArray().apply {
      put(JSONObject().apply {
        put("name", "xmusic-v4.0.1-x86_64.apk")
        put("browser_download_url", "https://example.com/x86_64.apk")
      })
      put(JSONObject().apply {
        put("name", "xmusic-v4.0.1-universal.apk")
        put("browser_download_url", "https://example.com/universal.apk")
      })
    }
    assertEquals(
      "https://example.com/universal.apk",
      AppUpdateRepository.selectApkDownloadUrl(withUniversal, listOf("arm64-v8a")),
    )

    val withAbiNeutral = JSONArray().apply {
      put(JSONObject().apply {
        put("name", "xmusic-v4.0.1.apk")
        put("browser_download_url", "https://example.com/neutral.apk")
      })
    }
    assertEquals(
      "https://example.com/neutral.apk",
      AppUpdateRepository.selectApkDownloadUrl(withAbiNeutral, listOf("arm64-v8a")),
    )
  }

  @Test
  fun trackDownloadManagerSanitizeFileName_enforcesUtf8ByteCapWithoutSplittingSurrogates() {
    val longCjkAndEmoji = "音乐歌名测试".repeat(12) + "\uD83C\uDFB5".repeat(10)
    val sanitized = TrackDownloadManager.sanitizeFileName(longCjkAndEmoji)
    val utf8Bytes = sanitized.toByteArray(StandardCharsets.UTF_8)
    assertTrue("UTF-8 byte length must be <= 96, got ${utf8Bytes.size}", utf8Bytes.size <= 96)
    assertTrue(sanitized.isNotBlank())
    for (i in sanitized.indices) {
      val ch = sanitized[i]
      if (Character.isHighSurrogate(ch)) {
        assertTrue("High surrogate at $i must be paired", i + 1 < sanitized.length && Character.isLowSurrogate(sanitized[i + 1]))
      } else if (Character.isLowSurrogate(ch)) {
        assertTrue("Low surrogate at $i must be paired", i > 0 && Character.isHighSurrogate(sanitized[i - 1]))
      }
    }
    assertFalse(sanitized.contains('\uFFFD'))
  }

  @Test
  fun mainActivityClassifyIncomingUri_routesAudioScriptBackupAndDeepLink() {
    assertEquals(
      MainActivity.IncomingIntentKind.AUDIO,
      MainActivity.classifyIncomingUri("content://media/external/audio/media/42", "audio/flac", "song.flac"),
    )
    assertEquals(
      MainActivity.IncomingIntentKind.SCRIPT_JS,
      MainActivity.classifyIncomingUri("content://downloads/12", "application/octet-stream", "custom-source.js"),
    )
    assertEquals(
      MainActivity.IncomingIntentKind.BACKUP_OR_LIST,
      MainActivity.classifyIncomingUri("content://downloads/15", "application/octet-stream", "playlist.lxmc"),
    )
    assertEquals(
      MainActivity.IncomingIntentKind.BACKUP_OR_LIST,
      MainActivity.classifyIncomingUri("content://downloads/16", "application/json", "xmusic-backup.json"),
    )
    assertEquals(
      MainActivity.IncomingIntentKind.DEEPLINK_LXMUSIC,
      MainActivity.classifyIncomingUri("lxmusic://script/import?url=https%3A%2F%2Fexample.com%2Fsource.js", null, null),
    )
    assertEquals(
      MainActivity.IncomingIntentKind.NONE,
      MainActivity.classifyIncomingUri("content://downloads/99", "image/png", "cover.png"),
    )
  }

  @Test
  fun androidHostHttpClient_allowsLocalHttpProxyWhileStillBlockingPrivateRedirects() {
    val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    val port = server.localPort
    val proxyThread = Thread {
      try {
        while (!server.isClosed) {
          val sock = server.accept()
          try {
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.US_ASCII))
            val requestLine = reader.readLine().orEmpty()
            while (true) {
              val headerLine = reader.readLine()
              if (headerLine.isNullOrEmpty()) break
            }
            val resp = if (requestLine.contains("/redirect-private")) {
              "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:$port/secret\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            } else {
              val body = """{"ok":true}"""
              "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
            }
            sock.getOutputStream().write(resp.toByteArray(StandardCharsets.UTF_8))
            sock.getOutputStream().flush()
          } catch (_: Exception) {
          } finally {
            try { sock.close() } catch (_: Exception) {}
          }
        }
      } catch (_: Exception) {}
    }
    proxyThread.isDaemon = true
    proxyThread.start()

    val proxiedOkHttp = OkHttpClient.Builder()
      .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
      .build()
    val client = AndroidHostHttpClient(baseClient = proxiedOkHttp)
    AndroidHostHttpClient.allowLoopbackForTest = false
    try {
      val resp1 = client.execute(
        NativeHttpRequest(
          method = NativeHttpMethod.GET,
          url = "http://api.example.com/ok",
          headers = emptyList(),
          body = null,
          timeoutMs = 5_000u,
          enforceSsrf = true,
        ),
      )
      assertEquals(200u.toUShort(), resp1.statusCode)
      assertTrue(JSONObject(String(resp1.body, StandardCharsets.UTF_8)).getBoolean("ok"))

      try {
        client.execute(
          NativeHttpRequest(
            method = NativeHttpMethod.GET,
            url = "http://api.example.com/redirect-private",
            headers = emptyList(),
            body = null,
            timeoutMs = 5_000u,
            enforceSsrf = true,
          ),
        )
        fail("Private redirect must be blocked even through a local HTTP proxy")
      } catch (e: NativeSdkException.SsrfBlocked) {
        assertTrue(e.message.orEmpty().contains("local/private", ignoreCase = true))
      }
    } finally {
      try { server.close() } catch (_: Exception) {}
    }
  }
}
