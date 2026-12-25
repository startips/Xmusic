package com.startips.xmusic.playback.session

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaButtonReceiver
import androidx.media3.common.util.UnstableApi
import com.startips.xmusic.R
import com.startips.xmusic.playback.artwork.CoverArtworkRepository
import com.startips.xmusic.playback.XmusicPlaybackService
import com.startips.xmusic.playback.XmusicPlayerEventBus
import com.startips.xmusic.widget.XmusicWidgetUpdater
import coil3.SingletonImageLoader
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.bitmapConfig
import coil3.size.Scale
import coil3.toBitmap
import kotlinx.coroutines.runBlocking
import java.util.Locale
import java.util.concurrent.Executors

data class NowPlayingTrackMetadata(
  val title: String,
  val artist: String,
  val album: String?,
  val artwork: String?,
  val durationMs: Long,
  val lyric: String?,
)

data class PlaybackSnapshotForSession(
  val state: Int,
  val positionMs: Long,
  val bufferedMs: Long,
  val rate: Float,
  val isPlaying: Boolean,
  val keepForeground: Boolean = false,
)

/**
 * Manages [MediaSessionCompat], M3/HyperOS Super Island artwork & favorite action,
 * Bluetooth full lyrics metadata, and foreground media notification.
 */
@OptIn(UnstableApi::class)
class XmusicMediaNotificationManager(
  private val service: Service,
  private val snapshotProvider: () -> PlaybackSnapshotForSession,
) {
  companion object {
    const val NOTIFICATION_ID = 1
    const val CHANNEL_ID = "com.startips.xmusic.playback"
    const val ACTION_TOGGLE_FAVORITE = "xmusic_toggle_favorite"
    const val ACTION_SLOT_SPACER = "xmusic_slot_spacer"
    private const val ACTION_WIDGET_STATE_CHANGED = "com.startips.xmusic.WIDGET_STATE_CHANGED"
    private const val METADATA_KEY_LYRICS = "android.media.metadata.LYRICS"

    internal fun isXiaomiHyperOsDevice(
      manufacturer: String = Build.MANUFACTURER.orEmpty(),
      brand: String = Build.BRAND.orEmpty(),
    ): Boolean {
      val m = manufacturer.lowercase(Locale.ROOT)
      val b = brand.lowercase(Locale.ROOT)
      return "xiaomi" in m || "redmi" in m || "poco" in m ||
        "xiaomi" in b || "redmi" in b || "poco" in b
    }

    internal fun resolveCustomActionOrder(useLeadingSpacer: Boolean): List<String> =
      if (useLeadingSpacer) listOf(ACTION_SLOT_SPACER, ACTION_TOGGLE_FAVORITE)
      else listOf(ACTION_TOGGLE_FAVORITE)

    private const val SUPPORTED_ACTIONS: Long =
      PlaybackStateCompat.ACTION_PLAY or
        PlaybackStateCompat.ACTION_PAUSE or
        PlaybackStateCompat.ACTION_PLAY_PAUSE or
        PlaybackStateCompat.ACTION_SEEK_TO or
        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS

    fun resolveEffectiveDurationMs(
      explicitDurationMs: Long,
      playerDurationMs: Long,
      isSwitchingTrack: Boolean,
      hasActiveTrack: Boolean,
    ): Long {
      if (!isSwitchingTrack && hasActiveTrack && playerDurationMs > 0L) return playerDurationMs
      if (explicitDurationMs > 0L) return explicitDurationMs
      return 0L
    }

    fun shouldSyncDurationUpdate(lastReportedDurationMs: Long, nextDurationMs: Long): Boolean {
      return nextDurationMs > 0L && nextDurationMs != lastReportedDurationMs
    }
  }

  val session: MediaSessionCompat
  private val builder: NotificationCompat.Builder
  private val mainHandler = Handler(Looper.getMainLooper())
  private val widgetCoverExecutor = Executors.newSingleThreadExecutor()

  private var prevMetadata: MediaMetadataCompat.Builder? = null
  private var prevArtworkUrl: String? = null
  private var prevArtResource: Bitmap? = null
  private var artworkDisposable: Disposable? = null

  private val useLeadingSpacer: Boolean = isXiaomiHyperOsDevice()

  private var isFavorite: Boolean = false
  private var lastPlaying: Boolean = false
  private var lastKeepForeground: Boolean = false
  private var isInForeground: Boolean = false
  private var lastBroadcastWidgetKey: String? = null
  private var lastReportedDurationMs: Long = 0L
  private var lastWidgetTitle: String = ""
  private var lastWidgetArtist: String = ""

  private val prevAction: NotificationCompat.Action
  private val playAction: NotificationCompat.Action
  private val pauseAction: NotificationCompat.Action
  private val nextAction: NotificationCompat.Action

  init {
    ensureNotificationChannel()
    builder = NotificationCompat.Builder(service, CHANNEL_ID)
    session = MediaSessionCompat(service, "XmusicPlayer", null, null)
    session.setFlags(MediaSessionCompat.FLAG_HANDLES_QUEUE_COMMANDS)
    session.setCallback(object : MediaSessionCompat.Callback() {
      override fun onPlay() {
        XmusicPlayerEventBus.emit("remote-play")
      }

      override fun onPause() {
        XmusicPlayerEventBus.emit("remote-pause")
      }

      override fun onStop() {
        XmusicPlayerEventBus.emit("remote-stop")
      }

      override fun onSkipToNext() {
        XmusicPlayerEventBus.emit("remote-next")
      }

      override fun onSkipToPrevious() {
        XmusicPlayerEventBus.emit("remote-previous")
      }

      override fun onSeekTo(pos: Long) {
        XmusicPlayerEventBus.emitSeek(pos / 1000.0)
      }

      override fun onCustomAction(action: String?, extras: Bundle?) {
        if (ACTION_TOGGLE_FAVORITE == action) {
          XmusicPlayerEventBus.emit("remote-toggle-favorite")
        }
      }
    })

    val appContext = service.applicationContext
    val packageName = appContext.packageName
    val openApp = (appContext.packageManager.getLaunchIntentForPackage(packageName) ?: Intent().apply {
      setPackage(packageName)
      addCategory(Intent.CATEGORY_LAUNCHER)
    }).apply {
      flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
      action = Intent.ACTION_VIEW
    }

    val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    } else {
      PendingIntent.FLAG_UPDATE_CURRENT
    }

    builder.setContentIntent(PendingIntent.getActivity(appContext, 0, openApp, pendingFlags))
    builder.setSmallIcon(R.drawable.ic_stat_xmusic)
    builder.setCategory(NotificationCompat.CATEGORY_TRANSPORT)
    builder.setDeleteIntent(
      MediaButtonReceiver.buildMediaButtonPendingIntent(service, PlaybackStateCompat.ACTION_STOP)
    )
    builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
    builder.setShowWhen(false)
    builder.setOnlyAlertOnce(true)

    prevAction = NotificationCompat.Action(
      R.drawable.ic_notif_prev,
      appContext.getString(R.string.widget_action_prev),
      MediaButtonReceiver.buildMediaButtonPendingIntent(service, PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS),
    )
    playAction = NotificationCompat.Action(
      R.drawable.ic_notif_play,
      appContext.getString(R.string.widget_action_play),
      MediaButtonReceiver.buildMediaButtonPendingIntent(service, PlaybackStateCompat.ACTION_PLAY),
    )
    pauseAction = NotificationCompat.Action(
      R.drawable.ic_notif_pause,
      appContext.getString(R.string.widget_action_pause),
      MediaButtonReceiver.buildMediaButtonPendingIntent(service, PlaybackStateCompat.ACTION_PAUSE),
    )
    nextAction = NotificationCompat.Action(
      R.drawable.ic_notif_next,
      appContext.getString(R.string.widget_action_next),
      MediaButtonReceiver.buildMediaButtonPendingIntent(service, PlaybackStateCompat.ACTION_SKIP_TO_NEXT),
    )
  }

  fun ensureNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val mgr = service.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      val existing = mgr.getNotificationChannel(CHANNEL_ID)
      if (existing == null) {
        val channel = NotificationChannel(
          CHANNEL_ID,
          "Xmusic Playback",
          NotificationManager.IMPORTANCE_LOW,
        ).apply {
          setShowBadge(false)
          setSound(null, null)
        }
        mgr.createNotificationChannel(channel)
      }
    }
  }

  fun buildPlaceholderNotification(): Notification {
    ensureNotificationChannel()
    return NotificationCompat.Builder(service, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_stat_xmusic)
      .setContentTitle("Xmusic")
      .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .build()
  }

  fun markPromotedToForeground() {
    isInForeground = true
  }

  fun setActive(active: Boolean) {
    if (session.isActive == active) return
    session.isActive = active
    updateNotification()
  }

  fun setFavoriteState(favorite: Boolean) {
    if (isFavorite == favorite) return
    isFavorite = favorite
    if (!session.isActive) return
    val snap = snapshotProvider()
    lastKeepForeground = snap.keepForeground
    updatePlaybackActions(snap.isPlaying)
    updatePlaybackState(snap)
    updateNotification()
  }

  private fun putArtworkBitmap(md: MediaMetadataCompat.Builder, art: Bitmap) {
    md.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, art)
    md.putBitmap(MediaMetadataCompat.METADATA_KEY_ART, art)
    md.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, art)
  }

  private fun applyLoadedArtwork(
    artUrl: String,
    sourceBitmap: Bitmap,
    alreadyOwned: Boolean = false,
  ) {
    if (prevArtworkUrl != artUrl || sourceBitmap.isRecycled) return
    val owned = if (alreadyOwned && sourceBitmap.config == Bitmap.Config.ARGB_8888 && !sourceBitmap.isMutable) {
      sourceBitmap
    } else {
      sourceBitmap.copy(Bitmap.Config.ARGB_8888, false) ?: sourceBitmap
    }
    prevArtResource = owned
    prevMetadata?.let { md ->
      putArtworkBitmap(md, owned)
      session.setMetadata(md.build())
    }
    builder.setLargeIcon(owned)
    updateNotification()
    persistWidgetArtworkAsync(owned)
  }

  fun updateMetadata(meta: NowPlayingTrackMetadata, snapshotOverride: PlaybackSnapshotForSession? = null) {
    lastReportedDurationMs = if (meta.durationMs > 0L) meta.durationMs else 0L
    val artUrl = meta.artwork?.takeIf { it.isNotBlank() }
    val mdBuilder = MediaMetadataCompat.Builder().apply {
      putString(MediaMetadataCompat.METADATA_KEY_TITLE, meta.title)
      putString(MediaMetadataCompat.METADATA_KEY_ARTIST, meta.artist)
      if (!meta.album.isNullOrEmpty()) {
        putString(MediaMetadataCompat.METADATA_KEY_ALBUM, meta.album)
      }
      if (!meta.lyric.isNullOrEmpty()) {
        putString(METADATA_KEY_LYRICS, meta.lyric)
      }
      if (meta.durationMs > 0L) {
        putLong(MediaMetadataCompat.METADATA_KEY_DURATION, meta.durationMs)
      }
      if (artUrl != null && artUrl.startsWith("https://", ignoreCase = true)) {
        putString(MediaMetadataCompat.METADATA_KEY_ART_URI, artUrl)
        putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI, artUrl)
      }
    }
    prevMetadata = mdBuilder

    val cachedBmp = prevArtResource
    val keepInFlight = artUrl != null && artUrl == prevArtworkUrl && artworkDisposable != null && cachedBmp == null
    if (!keepInFlight) {
      artworkDisposable?.dispose()
      artworkDisposable = null
    }

    if (artUrl == null) {
      prevArtworkUrl = null
      prevArtResource = null
      builder.setLargeIcon(null as Bitmap?)
    } else if (artUrl == prevArtworkUrl && cachedBmp != null && !cachedBmp.isRecycled) {
      putArtworkBitmap(mdBuilder, cachedBmp)
      builder.setLargeIcon(cachedBmp)
    } else if (!keepInFlight) {
      prevArtworkUrl = artUrl
      prevArtResource = null

      val req = ImageRequest.Builder(service.applicationContext)
        .data(artUrl)
        .size(512, 512)
        .scale(Scale.FILL)
        .allowHardware(false)
        .bitmapConfig(Bitmap.Config.ARGB_8888)
        .target(
          onSuccess = { image ->
            if (prevArtworkUrl != artUrl) return@target
            artworkDisposable = null
            val bmp = runCatching { image.toBitmap() }.getOrNull()
            if (bmp != null && !bmp.isRecycled) {
              applyLoadedArtwork(artUrl, bmp)
            }
          },
          onError = {
            if (prevArtworkUrl != artUrl) return@target
            artworkDisposable = null
            if (!widgetCoverExecutor.isShutdown) {
              widgetCoverExecutor.execute {
                val (bmp, shouldRecycle) = runCatching {
                  runBlocking { CoverArtworkRepository.loadBitmapForWidget(service.applicationContext, artUrl, 512) }
                }.getOrDefault(null to false)
                if (bmp != null && !bmp.isRecycled) {
                  val ownedCopy = if (shouldRecycle && bmp.config == Bitmap.Config.ARGB_8888 && !bmp.isMutable) {
                    bmp
                  } else {
                    val copied = bmp.copy(Bitmap.Config.ARGB_8888, false)
                    if (shouldRecycle && !bmp.isRecycled) bmp.recycle()
                    copied
                  }
                  if (ownedCopy != null && !ownedCopy.isRecycled) {
                    mainHandler.post {
                      if (prevArtworkUrl == artUrl) {
                        applyLoadedArtwork(artUrl, ownedCopy, alreadyOwned = true)
                      } else if (!ownedCopy.isRecycled) {
                        ownedCopy.recycle()
                      }
                    }
                  }
                }
              }
            }
          },
        )
        .build()
      artworkDisposable = SingletonImageLoader.get(service.applicationContext).enqueue(req)
    }

    lastWidgetTitle = meta.title
    lastWidgetArtist = meta.artist
    builder.setContentTitle(meta.title)
    builder.setContentText(meta.artist)
    builder.setSubText(meta.album)

    session.setMetadata(mdBuilder.build())
    val snap = snapshotOverride ?: snapshotProvider()
    lastKeepForeground = snap.keepForeground
    updatePlaybackActions(snap.isPlaying)
    updatePlaybackState(snap)
    updateNotification()
  }

  fun updateDuration(durationMs: Long) {
    if (!shouldSyncDurationUpdate(lastReportedDurationMs, durationMs)) return
    val md = prevMetadata ?: return
    lastReportedDurationMs = durationMs
    md.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs)
    val art = prevArtResource
    if (art != null && !art.isRecycled) {
      putArtworkBitmap(md, art)
    }
    session.setMetadata(md.build())
    updatePlaybackState(snapshotProvider())
    updateNotification()
  }

  fun updateTitles(title: String?, artist: String?, album: String?, lyric: String?) {
    val md = prevMetadata ?: return
    if (title != null) md.putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
    if (artist != null) md.putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist)
    if (album != null) md.putString(MediaMetadataCompat.METADATA_KEY_ALBUM, album)
    if (lyric != null) md.putString(METADATA_KEY_LYRICS, lyric)

    val art = prevArtResource
    if (art != null && !art.isRecycled) {
      putArtworkBitmap(md, art)
    }
    session.setMetadata(md.build())
    updatePlaybackState(snapshotProvider())
  }

  fun updatePlayback(snap: PlaybackSnapshotForSession) {
    val stateOrFgChanged = snap.isPlaying != lastPlaying ||
      snap.keepForeground != lastKeepForeground ||
      isInForeground != (snap.isPlaying || snap.keepForeground)
    lastKeepForeground = snap.keepForeground
    updatePlaybackActions(snap.isPlaying)
    updatePlaybackState(snap)
    if (stateOrFgChanged) {
      updateNotification()
    }
  }

  fun destroy() {
    mainHandler.removeCallbacksAndMessages(null)
    artworkDisposable?.dispose()
    artworkDisposable = null
    prevMetadata = null
    prevArtResource = null
    lastReportedDurationMs = 0L
    widgetCoverExecutor.shutdownNow()
    stopServiceForeground()
    session.isActive = false
    session.release()
  }

  fun isInForegroundNow(): Boolean = isInForeground

  fun buildCurrentOrPlaceholderNotification(): android.app.Notification {
    return if (session.isActive) builder.build() else buildPlaceholderNotification()
  }

  fun detachForegroundIfNotPlaying() {
    if (isInForeground && !lastPlaying && !lastKeepForeground) {
      detachServiceForeground()
    }
  }

  private fun detachServiceForeground() {
    isInForeground = false
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        service.stopForeground(Service.STOP_FOREGROUND_DETACH)
      } else {
        @Suppress("DEPRECATION")
        service.stopForeground(false)
      }
    } catch (_: Exception) {}
  }

  private fun stopServiceForeground() {
    isInForeground = false
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
      } else {
        @Suppress("DEPRECATION")
        service.stopForeground(true)
      }
    } catch (_: Exception) {}
    try {
      (service.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(NOTIFICATION_ID)
    } catch (_: Exception) {}
  }

  @SuppressLint("RestrictedApi")
  private fun updatePlaybackActions(playing: Boolean) {
    lastPlaying = playing
    broadcastWidgetState()

    builder.mActions.clear()
    if (useLeadingSpacer) {
      builder.mActions.add(createSpacerAction()) // index 0 (HyperOS left spacer)
      builder.mActions.add(prevAction) // index 1
      builder.mActions.add(if (playing) pauseAction else playAction) // index 2
      builder.mActions.add(nextAction) // index 3
      builder.mActions.add(createFavoriteAction()) // index 4 (HyperOS right favorite)
    } else {
      builder.mActions.add(prevAction) // index 0
      builder.mActions.add(if (playing) pauseAction else playAction) // index 1
      builder.mActions.add(nextAction) // index 2
      builder.mActions.add(createFavoriteAction()) // index 3
    }

    if (!Build.MANUFACTURER.lowercase(Locale.ROOT).contains("huawei") || Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      val style = MediaStyle()
      style.setMediaSession(session.sessionToken)
      if (useLeadingSpacer) {
        style.setShowActionsInCompactView(1, 2, 3)
      } else {
        style.setShowActionsInCompactView(0, 1, 2)
      }
      style.setShowCancelButton(false)
      builder.setStyle(style)
    }
  }

  @SuppressLint("UnspecifiedImmutableFlag")
  private fun createSpacerAction(): NotificationCompat.Action {
    val spacerIntent = Intent(service, XmusicPlaybackService::class.java).apply {
      action = ACTION_SLOT_SPACER
      putExtra("started_as_fgs", true)
    }
    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    } else {
      PendingIntent.FLAG_UPDATE_CURRENT
    }
    val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      PendingIntent.getForegroundService(service, 1003, spacerIntent, flags)
    } else {
      PendingIntent.getService(service, 1003, spacerIntent, flags)
    }
    return NotificationCompat.Action(R.drawable.ic_notif_spacer, " ", pi)
  }

  @SuppressLint("UnspecifiedImmutableFlag")
  private fun createFavoriteAction(): NotificationCompat.Action {
    val favIcon = if (isFavorite) R.drawable.ic_media_favorite_on else R.drawable.ic_media_favorite_off
    val favIntent = Intent(service, XmusicPlaybackService::class.java).apply {
      action = ACTION_TOGGLE_FAVORITE
      putExtra("started_as_fgs", true)
    }
    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    } else {
      PendingIntent.FLAG_UPDATE_CURRENT
    }
    val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      PendingIntent.getForegroundService(service, 1001, favIntent, flags)
    } else {
      PendingIntent.getService(service, 1001, favIntent, flags)
    }
    val favLabel = service.getString(
      if (isFavorite) R.string.notification_favorited else R.string.notification_favorite
    )
    return NotificationCompat.Action(favIcon, favLabel, pi)
  }

  private fun updatePlaybackState(snap: PlaybackSnapshotForSession) {
    val pb = PlaybackStateCompat.Builder()
      .setActions(SUPPORTED_ACTIONS)
      .setState(snap.state, snap.positionMs, snap.rate)
      .setBufferedPosition(snap.bufferedMs)

    if (useLeadingSpacer) {
      pb.addCustomAction(
        PlaybackStateCompat.CustomAction.Builder(
          ACTION_SLOT_SPACER,
          " ",
          R.drawable.ic_notif_spacer,
        ).build()
      )
    }

    val favIcon = if (isFavorite) R.drawable.ic_media_favorite_on else R.drawable.ic_media_favorite_off
    val extras = Bundle().apply { putBoolean("isFavorite", isFavorite) }
    val favLabel = service.getString(
      if (isFavorite) R.string.notification_favorited else R.string.notification_favorite
    )
    pb.addCustomAction(
      PlaybackStateCompat.CustomAction.Builder(
        ACTION_TOGGLE_FAVORITE,
        favLabel,
        favIcon,
      ).setExtras(extras).build()
    )
    session.setPlaybackState(pb.build())
  }

  private fun updateNotification() {
    if (session.isActive) {
      val notification = builder.build()
      val nm = service.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      if (lastPlaying || lastKeepForeground) {
        if (!isInForeground) {
          try {
            service.startService(Intent(service, XmusicPlaybackService::class.java))
          } catch (_: Exception) {}
          try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
              service.startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
              )
            } else {
              service.startForeground(NOTIFICATION_ID, notification)
            }
            isInForeground = true
          } catch (_: Exception) {
            try {
              nm?.notify(NOTIFICATION_ID, notification)
            } catch (_: Exception) {}
          }
        } else {
          try {
            nm?.notify(NOTIFICATION_ID, notification)
          } catch (_: Exception) {}
        }
      } else {
        if (isInForeground) {
          detachServiceForeground()
        }
        try {
          nm?.notify(NOTIFICATION_ID, notification)
        } catch (_: Exception) {}
      }
    } else {
      stopServiceForeground()
    }
  }

  private fun broadcastWidgetState(force: Boolean = false) {
    if (prevMetadata == null || lastWidgetTitle.isBlank()) return
    val key = "$lastWidgetTitle|$lastWidgetArtist|$lastPlaying|$isFavorite"
    if (!force && key == lastBroadcastWidgetKey) return
    lastBroadcastWidgetKey = key
    try {
      val intent = Intent(ACTION_WIDGET_STATE_CHANGED).apply {
        setPackage(service.packageName)
        putExtra("title", lastWidgetTitle)
        putExtra("artist", lastWidgetArtist)
        putExtra("isPlaying", lastPlaying)
        putExtra("isFavorite", isFavorite)
      }
      service.sendBroadcast(intent)
    } catch (_: Exception) {}
  }

  private fun persistWidgetArtworkAsync(src: Bitmap) {
    if (src.isRecycled || widgetCoverExecutor.isShutdown) return
    if (!XmusicWidgetUpdater.hasActiveWidgets(service.applicationContext)) return
    try {
      val scaled = Bitmap.createScaledBitmap(src, 192, 192, true)
      widgetCoverExecutor.execute {
        try {
          if (XmusicWidgetUpdater.persistCoverBitmap(service.applicationContext, scaled)) {
            mainHandler.post { broadcastWidgetState(force = true) }
          }
        } catch (_: Exception) {
        } finally {
          if (scaled != src && !scaled.isRecycled) {
            scaled.recycle()
          }
        }
      }
    } catch (_: Exception) {}
  }
}
