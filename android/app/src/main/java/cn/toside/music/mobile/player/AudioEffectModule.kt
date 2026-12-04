package cn.toside.music.mobile.player

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import cn.toside.music.mobile.player.dsp.XmusicDspConfig
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.modules.core.DeviceEventManagerModule

class AudioEffectModule(reactContext: ReactApplicationContext) :
  ReactContextBaseJavaModule(reactContext) {

  companion object {
    const val EVENT_OUTPUT_DEVICE_CHANGED = "audio-output-device-changed"
    private const val DEVICE_SPEAKER = "speaker"
    private const val DEVICE_WIRED = "wired"
    private const val DEVICE_BLUETOOTH = "bluetooth"
  }

  private val bandCount = XmusicDspConfig.CENTER_FREQS_HZ.size

  private var currentSessionId = 0
  private var desiredBandsMb = IntArray(bandCount)
  private var lastDeviceType: String = DEVICE_SPEAKER
  private var audioManager: AudioManager? = null
  private var deviceCallback: AudioDeviceCallback? = null

  override fun getName(): String = "AudioEffectModule"

  override fun initialize() {
    super.initialize()
    val am = reactApplicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
    audioManager = am
    lastDeviceType = resolveOutputDeviceType(am)
    val cb = object : AudioDeviceCallback() {
      override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
        notifyDeviceTypeIfChanged()
      }

      override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
        notifyDeviceTypeIfChanged()
      }
    }
    deviceCallback = cb
    am.registerAudioDeviceCallback(cb, Handler(Looper.getMainLooper()))
  }

  override fun invalidate() {
    val cb = deviceCallback
    if (cb != null) {
      audioManager?.unregisterAudioDeviceCallback(cb)
      deviceCallback = null
    }
    super.invalidate()
  }

  private fun notifyDeviceTypeIfChanged() {
    val am = audioManager ?: return
    val next = resolveOutputDeviceType(am)
    if (next == lastDeviceType) return
    lastDeviceType = next
    if (!reactApplicationContext.hasActiveReactInstance()) return
    try {
      reactApplicationContext
        .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
        .emit(EVENT_OUTPUT_DEVICE_CHANGED, next)
    } catch (_: Throwable) {}
  }

  private fun resolveOutputDeviceType(am: AudioManager): String {
    val devices = try {
      am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    } catch (_: Throwable) {
      return DEVICE_SPEAKER
    }
    var hasWired = false
    for (dev in devices) {
      val type = dev.type
      if (isBluetoothType(type)) {
        return DEVICE_BLUETOOTH
      }
      if (isWiredType(type)) {
        hasWired = true
      }
    }
    return if (hasWired) DEVICE_WIRED else DEVICE_SPEAKER
  }

  private fun isBluetoothType(type: Int): Boolean {
    if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
      type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
      type == AudioDeviceInfo.TYPE_HEARING_AID
    ) {
      return true
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      if (type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
        type == AudioDeviceInfo.TYPE_BLE_SPEAKER
      ) {
        return true
      }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      type == AudioDeviceInfo.TYPE_BLE_BROADCAST
    ) {
      return true
    }
    return false
  }

  private fun isWiredType(type: Int): Boolean {
    if (type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
      type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
      type == AudioDeviceInfo.TYPE_USB_DEVICE ||
      type == AudioDeviceInfo.TYPE_USB_ACCESSORY ||
      type == AudioDeviceInfo.TYPE_AUX_LINE ||
      type == AudioDeviceInfo.TYPE_LINE_ANALOG ||
      type == AudioDeviceInfo.TYPE_LINE_DIGITAL
    ) {
      return true
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
      type == AudioDeviceInfo.TYPE_USB_HEADSET
    ) {
      return true
    }
    return false
  }

  @ReactMethod
  fun bindAudioSession(sessionId: Int, promise: Promise) {
    currentSessionId = sessionId.coerceAtLeast(0)
    promise.resolve(currentSessionId)
  }

  @ReactMethod
  fun setEffectConfig(
    isEnabled: Boolean,
    bandLevels: ReadableArray?,
    bassStrength: Int,
    loudnessGainMb: Int,
    promise: Promise,
  ) {
    val nextBands = IntArray(bandCount) { i ->
      val valMb = if (bandLevels != null && i < bandLevels.size()) bandLevels.getInt(i) else 0
      valMb.coerceIn(-1500, 1500)
    }
    val clampedBass = bassStrength.coerceIn(0, 1000)
    val clampedLoud = loudnessGainMb.coerceIn(0, 1200)

    synchronized(this) {
      desiredBandsMb = nextBands
    }

    XmusicDspConfig.updateConfig(isEnabled, nextBands, clampedBass, clampedLoud)
    promise.resolve(true)
  }

  @ReactMethod
  fun setVolumeNormEnabled(isEnabled: Boolean, promise: Promise) {
    XmusicDspConfig.updateVolumeNorm(isEnabled)
    promise.resolve(true)
  }

  @ReactMethod
  fun getOutputDeviceType(promise: Promise) {
    val am = audioManager ?: (reactApplicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
    val next = if (am != null) resolveOutputDeviceType(am) else DEVICE_SPEAKER
    lastDeviceType = next
    promise.resolve(next)
  }

  @ReactMethod
  fun getEffectInfo(promise: Promise) {
    val snapshotBands: IntArray
    val sessionId: Int
    synchronized(this) {
      snapshotBands = desiredBandsMb.clone()
      sessionId = currentSessionId
    }

    val result = Arguments.createMap().apply {
      putInt("audioSessionId", sessionId)
      putBoolean("supported", true)
      putInt("minLevel", -1500)
      putInt("maxLevel", 1500)
      val bandsArr = Arguments.createArray()
      for (i in 0 until bandCount) {
        val bandMap = Arguments.createMap().apply {
          putInt("index", i)
          putInt("centerFreqHz", XmusicDspConfig.CENTER_FREQS_HZ[i])
          putInt("level", if (i < snapshotBands.size) snapshotBands[i] else 0)
        }
        bandsArr.pushMap(bandMap)
      }
      putArray("bands", bandsArr)
    }
    promise.resolve(result)
  }

  @Suppress("UNUSED_PARAMETER")
  @ReactMethod
  fun addListener(eventName: String) {
    // Required for RN NativeEventEmitter
  }

  @Suppress("UNUSED_PARAMETER")
  @ReactMethod
  fun removeListeners(count: Int) {
    // Required for RN NativeEventEmitter
  }
}
