package cn.toside.music.mobile

import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.core.LocaleManager
import cn.toside.music.mobile.splash.XmusicSplashController
import cn.toside.music.mobile.ui.shell.XmusicApp

class MainActivity : AppCompatActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    val splashScreen = installSplashScreen()
    splashScreen.setOnExitAnimationListener { provider ->
      provider.remove()
    }
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)

    AppGraph.init(applicationContext)
    LocaleManager.applyLanguage(AppGraph.settingsRepository.settings.value.langId, fromStartup = true)
    volumeControlStream = AudioManager.STREAM_MUSIC

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      window?.let { win ->
        val lp = win.attributes
        lp.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
          WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        win.attributes = lp
      }
    }

    XmusicSplashController.attachIfColdStart(this, savedInstanceState)

    setContent {
      LaunchedEffect(Unit) {
        XmusicSplashController.requestHide()
      }
      XmusicApp()
    }
  }

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
  }

  override fun onStop() {
    runCatching { AppGraph.playbackManager.persistPlaybackSnapshot(sync = true) }
    super.onStop()
  }

  override fun onDestroy() {
    runCatching { AppGraph.playbackManager.persistPlaybackSnapshot(sync = true) }
    XmusicSplashController.onActivityDestroyed(this)
    super.onDestroy()
  }
}
