package com.startips.xmusic.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.startips.xmusic.core.util.PowerSaveMonitor

internal tailrec fun Context.findActivity(): Activity? = when (this) {
  is Activity -> this
  is ContextWrapper -> baseContext.findActivity()
  else -> null
}

internal fun applyWindowSystemBarAppearance(window: Window, isDark: Boolean) {
  val controller = WindowCompat.getInsetsController(window, window.decorView)
  controller.isAppearanceLightStatusBars = !isDark
  controller.isAppearanceLightNavigationBars = !isDark
}

/**
 * Keeps ModalBottomSheet / Dialog system bar icon contrast aligned with the active light/dark theme
 * and enables subtle native cross-window backdrop blur on supported Android 12+ devices.
 */
@Composable
fun SyncDialogSystemBars() {
  val view = LocalView.current
  val context = LocalContext.current
  val isDark = LocalXmusicExtraColors.current.isDark
  val reducedMotion = PowerSaveMonitor.isPowerSaveMode(context)
  LaunchedEffect(view, isDark, reducedMotion) {
    val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
    applyWindowSystemBarAppearance(window, isDark)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      runCatching {
        val blurSupported = window.windowManager?.isCrossWindowBlurEnabled == true
        if (blurSupported && !reducedMotion) {
          window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
          window.attributes = window.attributes.apply {
            blurBehindRadius = 32
          }
        } else {
          window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        }
      }
    }
  }
}
