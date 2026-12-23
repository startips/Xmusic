package com.startips.xmusic.data.musicsdk.nativebridge

import android.content.Context
import com.startips.xmusic.sdk.NativeHotUpdateOutcome
import com.startips.xmusic.sdk.NativeHttpClient
import com.startips.xmusic.sdk.NativeSdkConfig
import com.startips.xmusic.sdk.NativeSourcesBundleInfo
import com.startips.xmusic.sdk.NativeXmusicSdk
import java.io.File

/**
 * Owns a configured [NativeXmusicSdk] instance backed by `startips/xmusic-sdk`
 * (pure-interpreter `wasmi` WASM sources + Ed25519 hot-update + zero-JIT QuickJS-NG UserApi).
 */
class XmusicNativeSdkHolder(
  val sdk: NativeXmusicSdk,
  val httpClient: NativeHttpClient,
) {
  fun currentSourcesInfo(): NativeSourcesBundleInfo = sdk.currentSourcesInfo()

  fun checkAndApplyHotUpdate(manifestUrlOverride: String? = null): NativeHotUpdateOutcome =
    sdk.checkAndApplyHotUpdate(manifestUrlOverride)

  fun rollbackToBuiltin(): NativeSourcesBundleInfo = sdk.rollbackToBuiltin()

  companion object {
    fun createForApp(context: Context): XmusicNativeSdkHolder {
      val cacheDir = File(context.filesDir, "xmusic-sdk-cache").apply { mkdirs() }
      val http = AndroidHostHttpClient()
      val sdk = NativeXmusicSdk(
        http = http,
        config = NativeSdkConfig(
          cacheDir = cacheDir.absolutePath,
          hotUpdatePublicKeyB64 = null,
          hotUpdateManifestUrl = null,
        ),
      )
      return XmusicNativeSdkHolder(sdk = sdk, httpClient = http)
    }

    fun createStandalone(
      httpClient: NativeHttpClient = AndroidHostHttpClient(),
      cacheDir: File? = null,
    ): XmusicNativeSdkHolder {
      val sdk = NativeXmusicSdk(
        http = httpClient,
        config = NativeSdkConfig(
          cacheDir = cacheDir?.absolutePath,
          hotUpdatePublicKeyB64 = null,
          hotUpdateManifestUrl = null,
        ),
      )
      return XmusicNativeSdkHolder(sdk = sdk, httpClient = httpClient)
    }
  }
}
