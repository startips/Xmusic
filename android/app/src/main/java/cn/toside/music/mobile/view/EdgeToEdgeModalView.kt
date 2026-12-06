package cn.toside.music.mobile.view

import android.content.Context
import android.os.Build
import android.view.View
import android.view.WindowInsetsController
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.ReactContext
import com.facebook.react.bridge.WritableMap
import com.facebook.react.uimanager.UIManagerHelper
import com.facebook.react.uimanager.events.Event

class EdgeToEdgeModalView(context: Context) : View(context) {
  private var darkStatusBarIcons = false
  private var backRegistration: Any? = null
  private val retryRegisterBackRunnable = Runnable {
    if (isAttachedToWindow) {
      registerBackCallback()
    }
  }

  fun setDarkStatusBarIcons(darkStatusBarIcons: Boolean) {
    if (this.darkStatusBarIcons == darkStatusBarIcons) return
    this.darkStatusBarIcons = darkStatusBarIcons
    applySystemUiFlags()
  }

  @Suppress("DEPRECATION")
  private fun applySystemUiFlags() {
    val root = rootView ?: return
    var flags = root.systemUiVisibility or
      SYSTEM_UI_FLAG_LAYOUT_STABLE or
      SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
      SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      flags = if (darkStatusBarIcons) {
        flags or SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
      } else {
        flags and SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
      }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      flags = if (darkStatusBarIcons) {
        flags or SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
      } else {
        flags and SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
      }
    }
    root.systemUiVisibility = flags

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      root.windowInsetsController?.let { controller ->
        val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
          WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        controller.setSystemBarsAppearance(if (darkStatusBarIcons) mask else 0, mask)
      }
    }
    root.requestApplyInsets()
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    applySystemUiFlags()
    registerBackCallback()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && backRegistration == null) {
      post(retryRegisterBackRunnable)
    }
  }

  override fun onDetachedFromWindow() {
    removeCallbacks(retryRegisterBackRunnable)
    unregisterBackCallback()
    super.onDetachedFromWindow()
  }

  private fun registerBackCallback() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || backRegistration != null) return
    backRegistration = Api33BackHelper.register(this) {
      dispatchBackPressEvent()
    }
  }

  private fun unregisterBackCallback() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val registration = backRegistration ?: return
    backRegistration = null
    Api33BackHelper.unregister(registration)
  }

  private fun dispatchBackPressEvent() {
    val reactContext = context as? ReactContext ?: return
    val surfaceId = UIManagerHelper.getSurfaceId(reactContext)
    val dispatcher = UIManagerHelper.getEventDispatcherForReactTag(reactContext, id)
    dispatcher?.dispatchEvent(ModalBackPressEvent(surfaceId, id))
  }

  private class ModalBackPressEvent(surfaceId: Int, viewTag: Int) : Event<ModalBackPressEvent>(surfaceId, viewTag) {
    override fun getEventName(): String = EdgeToEdgeModalViewManager.EVENT_BACK_PRESS

    override fun getEventData(): WritableMap = Arguments.createMap()
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  private object Api33BackHelper {
    data class Registration(
      val dispatcher: OnBackInvokedDispatcher,
      val callback: OnBackInvokedCallback,
    )

    fun register(view: View, onBack: () -> Unit): Registration? {
      val dispatcher = view.findOnBackInvokedDispatcher()
        ?: view.rootView?.findOnBackInvokedDispatcher()
        ?: return null
      val callback = OnBackInvokedCallback { onBack() }
      dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
      return Registration(dispatcher, callback)
    }

    fun unregister(registration: Any) {
      val reg = registration as? Registration ?: return
      reg.dispatcher.unregisterOnBackInvokedCallback(reg.callback)
    }
  }
}
