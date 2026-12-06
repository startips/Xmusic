package cn.toside.music.mobile.view

import com.facebook.react.common.MapBuilder
import com.facebook.react.uimanager.SimpleViewManager
import com.facebook.react.uimanager.ThemedReactContext
import com.facebook.react.uimanager.annotations.ReactProp

class EdgeToEdgeModalViewManager : SimpleViewManager<EdgeToEdgeModalView>() {
  companion object {
    const val REACT_CLASS = "XmusicEdgeToEdgeModalView"
    const val EVENT_BACK_PRESS = "topModalBackPress"
  }

  override fun getName(): String = REACT_CLASS

  override fun createViewInstance(reactContext: ThemedReactContext): EdgeToEdgeModalView =
    EdgeToEdgeModalView(reactContext)

  override fun getExportedCustomDirectEventTypeConstants(): MutableMap<String, Any> =
    MapBuilder.of(
      EVENT_BACK_PRESS,
      MapBuilder.of("registrationName", "onBackPress"),
    )

  @ReactProp(name = "darkStatusBarIcons", defaultBoolean = false)
  fun setDarkStatusBarIcons(view: EdgeToEdgeModalView, darkStatusBarIcons: Boolean) {
    view.setDarkStatusBarIcons(darkStatusBarIcons)
  }
}
