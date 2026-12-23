package com.startips.xmusic

import com.startips.xmusic.data.musicsdk.MusicSdkRegistry
import com.startips.xmusic.sdk.NativeHttpClient
import com.startips.xmusic.sdk.NativeHttpHeader
import com.startips.xmusic.sdk.NativeHttpRequest
import com.startips.xmusic.sdk.NativeHttpResponse
import com.startips.xmusic.sdk.NativeSdkConfig
import com.startips.xmusic.sdk.NativeXmusicSdk
import java.nio.charset.StandardCharsets

internal class MockNativeHttpClient(
  private val handler: (NativeHttpRequest) -> NativeHttpResponse,
) : NativeHttpClient {
  val requests = mutableListOf<NativeHttpRequest>()

  override fun execute(request: NativeHttpRequest): NativeHttpResponse {
    requests.add(request)
    return handler(request)
  }

  companion object {
    fun jsonOk(
      url: String,
      json: String,
      statusCode: Int = 200,
    ): NativeHttpResponse = NativeHttpResponse(
      statusCode = statusCode.toUShort(),
      statusMessage = "OK",
      headers = listOf(NativeHttpHeader("Content-Type", "application/json")),
      body = json.toByteArray(StandardCharsets.UTF_8),
      finalUrl = url,
    )

    fun bytesOk(
      url: String,
      bytes: ByteArray,
      statusCode: Int = 200,
    ): NativeHttpResponse = NativeHttpResponse(
      statusCode = statusCode.toUShort(),
      statusMessage = "OK",
      headers = emptyList(),
      body = bytes,
      finalUrl = url,
    )

    fun registryFor(handler: (NativeHttpRequest) -> NativeHttpResponse): Pair<MusicSdkRegistry, MockNativeHttpClient> {
      val mock = MockNativeHttpClient(handler)
      val nativeSdk = NativeXmusicSdk(
        http = mock,
        config = NativeSdkConfig(
          cacheDir = null,
          hotUpdatePublicKeyB64 = null,
          hotUpdateManifestUrl = null,
        ),
      )
      return MusicSdkRegistry(nativeSdk = nativeSdk) to mock
    }
  }
}
