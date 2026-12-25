package com.startips.xmusic.playback

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.session.MediaButtonReceiver
import androidx.media3.common.util.UnstableApi
import com.startips.xmusic.MainActivity
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.playback.session.XmusicMediaNotificationManager

/**
 * Foreground media playback service owning [XmusicPlayerController] and MediaSession.
 * Supports lazy foreground promotion (no placeholder notification while idle-bound) and
 * native cold-start resume for local or cached tracks via desktop widgets / media keys.
 */
@UnstableApi
class XmusicPlaybackService : Service() {

  inner class LocalBinder : Binder() {
    val controller: XmusicPlayerController
      get() = ensureController()

    fun post(action: () -> Unit) {
      mainHandler.post(action)
    }
  }

  private val mainHandler = Handler(Looper.getMainLooper())
  private val binder = LocalBinder()
  private var controller: XmusicPlayerController? = null

  private val coldStartCleanupTask = Runnable {
    val ctrl = controller
    val sessionActive = ctrl?.notificationManager?.session?.isActive == true
    val hasTrack = ctrl?.hasActiveTrack() == true
    val isLoading = runCatching { AppGraph.playbackManager.state.value.isLoadingUrl }.getOrDefault(false)
    if (!sessionActive && !hasTrack && !isLoading) {
      stopIfColdStart()
    }
  }

  private fun ensureController(): XmusicPlayerController {
    return controller ?: XmusicPlayerController(this).also { controller = it }
  }

  override fun onCreate() {
    super.onCreate()
    ensureController()
  }

  override fun onBind(intent: Intent?): IBinder {
    ensureController()
    return binder
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val action = intent?.action
    val startedAsFgs = intent?.getBooleanExtra("started_as_fgs", false) == true
    val needsForegroundPromotion = startedAsFgs ||
      (action == Intent.ACTION_MEDIA_BUTTON && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
    if (needsForegroundPromotion) {
      val ctrl = ensureController()
      if (!ctrl.notificationManager.isInForegroundNow()) {
        promoteForegroundForStartCommand(ctrl)
      }
    }
    if (action == XmusicMediaNotificationManager.ACTION_SLOT_SPACER) {
      if (needsForegroundPromotion) {
        controller?.notificationManager?.detachForegroundIfNotPlaying()
      }
      return START_NOT_STICKY
    }
    val serviceEvent = when (action) {
      XmusicMediaNotificationManager.ACTION_TOGGLE_FAVORITE, "xmusic_toggle_favorite" -> "remote-toggle-favorite"
      else -> null
    }
    if (serviceEvent != null) {
      val ctrl = ensureController()
      XmusicPlayerEventBus.emit(serviceEvent)
      if (!ctrl.notificationManager.session.isActive) {
        stopIfColdStart()
      } else if (needsForegroundPromotion) {
        ctrl.notificationManager.detachForegroundIfNotPlaying()
      }
      return START_NOT_STICKY
    }

    if (action != null && action.startsWith("xmusic_widget_")) {
      val ctrl = ensureController()
      if (!ctrl.notificationManager.session.isActive) {
        if (action == "xmusic_widget_play_pause") {
          handleColdStartPlayRequest(ctrl)
        } else {
          launchMainActivityFallback()
          stopIfColdStart()
        }
        return START_NOT_STICKY
      }
      when (action) {
        "xmusic_widget_play_pause" -> {
          val playing = ctrl.getState() == PlaybackStateCompat.STATE_PLAYING
          if (XmusicPlayerEventBus.hasActiveBridge()) {
            XmusicPlayerEventBus.emit(if (playing) "remote-pause" else "remote-play")
          } else {
            if (playing) ctrl.pause() else ctrl.play()
          }
        }
        "xmusic_widget_prev" -> XmusicPlayerEventBus.emit("remote-previous")
        "xmusic_widget_next" -> XmusicPlayerEventBus.emit("remote-next")
      }
      return START_NOT_STICKY
    }

    if (action == Intent.ACTION_MEDIA_BUTTON) {
      val ctrl = ensureController()
      if (!ctrl.notificationManager.session.isActive) {
        handleColdStartPlayRequest(ctrl)
      } else {
        MediaButtonReceiver.handleIntent(ctrl.notificationManager.session, intent)
      }
      return START_NOT_STICKY
    }

    val ctrl = ensureController()
    if (!ctrl.notificationManager.session.isActive && startedAsFgs) {
      stopIfColdStart()
    }
    return START_NOT_STICKY
  }

  private fun handleColdStartPlayRequest(ctrl: XmusicPlayerController) {
    mainHandler.removeCallbacks(coldStartCleanupTask)
    if (XmusicPlayerEventBus.hasActiveBridge()) {
      XmusicPlayerEventBus.emit("remote-play")
      mainHandler.postDelayed(coldStartCleanupTask, 5_000L)
      return
    }
    if (ctrl.tryResumeFromRecovery()) {
      return
    }
    launchMainActivityFallback()
    stopIfColdStart()
  }

  private fun launchMainActivityFallback() {
    try {
      val launch = Intent(this, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      }
      startActivity(launch)
    } catch (_: Exception) {}
  }

  private fun promoteForegroundForStartCommand(ctrl: XmusicPlayerController) {
    val notification = ctrl.notificationManager.buildCurrentOrPlaceholderNotification()
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        startForeground(
          XmusicMediaNotificationManager.NOTIFICATION_ID,
          notification,
          ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
      } else {
        startForeground(XmusicMediaNotificationManager.NOTIFICATION_ID, notification)
      }
      ctrl.notificationManager.markPromotedToForeground()
    } catch (_: Exception) {}
  }

  private fun stopIfColdStart() {
    val active = controller?.notificationManager?.session?.isActive == true
    if (!active) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        stopForeground(STOP_FOREGROUND_REMOVE)
      } else {
        @Suppress("DEPRECATION")
        stopForeground(true)
      }
      stopSelf()
    }
  }

  override fun onDestroy() {
    mainHandler.removeCallbacksAndMessages(null)
    if (AppGraph.isInitialized()) {
      runCatching { AppGraph.desktopLyricOverlay.hide() }
    }
    controller?.destroy()
    controller = null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      stopForeground(STOP_FOREGROUND_REMOVE)
    } else {
      @Suppress("DEPRECATION")
      stopForeground(true)
    }
    super.onDestroy()
  }

  override fun onTaskRemoved(rootIntent: Intent?) {
    super.onTaskRemoved(rootIntent)
    mainHandler.removeCallbacks(coldStartCleanupTask)
    val ctrl = controller
    ctrl?.persistRecoveryPosition(sync = true)
    runCatching { AppGraph.playbackManager.persistPlaybackSnapshot(sync = true) }
    runCatching { AppGraph.listeningStatsRepository.flushSync() }
    if (ctrl != null && ctrl.isPlayingOrBuffering() && !ctrl.shouldStopWithApp()) {
      return
    }
    ctrl?.stop()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
      stopForeground(STOP_FOREGROUND_REMOVE)
    } else {
      @Suppress("DEPRECATION")
      stopForeground(true)
    }
    stopSelf()
  }
}
