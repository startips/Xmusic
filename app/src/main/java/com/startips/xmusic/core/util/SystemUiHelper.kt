package com.startips.xmusic.core.util

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Display
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class HapticType {
  LIGHT,
  TICK,
  SCRUB_TICK,
  CONFIRM,
  HEART,
  HEAVY,
}

class SystemUiHelper(
  context: Context,
) {
  private val appContext = context.applicationContext
  private var screenOnOffReceiver: BroadcastReceiver? = null
  private var displayManager: DisplayManager? = null
  private var displayListener: DisplayManager.DisplayListener? = null
  private var lastDisplayRotation: Int = -1

  private val _screenOn = MutableStateFlow(true)
  val screenOn: StateFlow<Boolean> = _screenOn.asStateFlow()

  private val _displayRotation = MutableStateFlow(0)
  val displayRotation: StateFlow<Int> = _displayRotation.asStateFlow()

  fun registerListeners() {
    registerScreenBroadcastReceiver()
    registerDisplayListener()
  }

  fun unregisterListeners() {
    screenOnOffReceiver?.let {
      try { appContext.unregisterReceiver(it) } catch (_: Exception) {}
      screenOnOffReceiver = null
    }
    val dm = displayManager
    val dl = displayListener
    if (dm != null && dl != null) {
      try { dm.unregisterDisplayListener(dl) } catch (_: Exception) {}
      displayListener = null
    }
  }

  private fun registerDisplayListener() {
    try {
      val dm = appContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return
      displayManager = dm
      dm.getDisplay(Display.DEFAULT_DISPLAY)?.let {
        lastDisplayRotation = it.rotation
        _displayRotation.value = it.rotation
      }
      val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
          if (displayId != Display.DEFAULT_DISPLAY) return
          val display = dm.getDisplay(displayId) ?: return
          val rotation = display.rotation
          if (rotation == lastDisplayRotation) return
          lastDisplayRotation = rotation
          _displayRotation.value = rotation
        }
      }
      displayListener = listener
      dm.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    } catch (_: Exception) {}
  }

  private fun registerScreenBroadcastReceiver() {
    val filter = IntentFilter().apply {
      addAction(Intent.ACTION_SCREEN_ON)
      addAction(Intent.ACTION_SCREEN_OFF)
    }
    val receiver = object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) {
        when (intent?.action) {
          Intent.ACTION_SCREEN_OFF -> _screenOn.value = false
          Intent.ACTION_SCREEN_ON -> _screenOn.value = true
        }
      }
    }
    screenOnOffReceiver = receiver
    ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
  }

  fun screenKeepAwake(activity: Activity?, keep: Boolean) {
    activity ?: return
    activity.runOnUiThread {
      if (keep) {
        activity.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      } else {
        activity.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      }
    }
  }

  fun performHaptic(view: View?, type: HapticType = HapticType.LIGHT) {
    if (type == HapticType.HEART && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
      } else {
        @Suppress("DEPRECATION")
        appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
      }
      if (vibrator != null && vibrator.hasVibrator()) {
        vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK))
        return
      }
    }

    if (view != null) {
      val constant = when (type) {
        HapticType.TICK -> HapticFeedbackConstants.CLOCK_TICK
        HapticType.SCRUB_TICK -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
          HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
        } else {
          HapticFeedbackConstants.CLOCK_TICK
        }
        HapticType.CONFIRM, HapticType.HEART -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          HapticFeedbackConstants.CONFIRM
        } else {
          HapticFeedbackConstants.VIRTUAL_KEY
        }
        HapticType.HEAVY -> HapticFeedbackConstants.LONG_PRESS
        HapticType.LIGHT -> HapticFeedbackConstants.KEYBOARD_TAP
      }
      view.performHapticFeedback(constant)
    }
  }
}
