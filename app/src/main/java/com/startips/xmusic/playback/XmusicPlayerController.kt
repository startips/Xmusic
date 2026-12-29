package com.startips.xmusic.playback

import android.annotation.SuppressLint
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.MdtaMetadataEntry
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.UnrecognizedInputFormatException
import androidx.media3.extractor.metadata.flac.VorbisComment as FlacVorbisComment
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import com.startips.xmusic.playback.cache.PlayerMediaCache
import com.startips.xmusic.playback.dsp.AudioSpectrumEngine
import com.startips.xmusic.playback.dsp.XmusicDspAudioProcessor
import com.startips.xmusic.playback.dsp.XmusicDspConfig
import com.startips.xmusic.playback.session.NowPlayingTrackMetadata
import com.startips.xmusic.playback.session.PlaybackSnapshotForSession
import com.startips.xmusic.playback.session.XmusicMediaNotificationManager
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

data class AudioFormatSnapshot(
  val codec: String,
  val mimeType: String,
  val sampleRate: Int,
  val bitDepth: Int,
  val bitrate: Int,
  val channelCount: Int,
)

/**
 * Main-thread Media3 ExoPlayer controller with 60fps soft play/pause envelope,
 * track-end crossfade attenuation, WakeLock/WifiLock, and session/notification sync.
 */
@UnstableApi
class XmusicPlayerController(
  private val service: Service,
) : Player.Listener {

  companion object {
    private const val ACTION_AUDIO_SESSION_CHANGED = "com.startips.xmusic.AUDIO_SESSION_CHANGED"

    internal fun extractFailedHttpUrl(error: Throwable?): String? {
      var cur = error
      var depth = 0
      while (cur != null && depth < 8) {
        if (cur is HttpDataSource.HttpDataSourceException) {
          val uriStr = cur.dataSpec.uri?.toString()?.trim().orEmpty()
          if (uriStr.isNotEmpty()) return uriStr
        }
        val next = cur.cause
        if (next === cur) break
        cur = next
        depth++
      }
      return null
    }

    internal fun shouldEvictCacheOnError(error: PlaybackException): Boolean {
      var cur: Throwable? = error
      var depth = 0
      while (cur != null && depth < 8) {
        if (cur is HttpDataSource.HttpDataSourceException) {
          // Expired URL (403/410) or transient network failure does not mean cached audio spans are corrupt.
          return false
        }
        if (cur is UnrecognizedInputFormatException ||
          cur is ParserException ||
          cur is androidx.media3.datasource.cache.Cache.CacheException
        ) {
          return true
        }
        val next = cur.cause
        if (next === cur) break
        cur = next
        depth++
      }
      return error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
        error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
        error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
        error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
    }

    internal fun isErrorFromQueuedNextTrack(
      failedPeriodIndex: Int,
      currentMediaItemIndex: Int,
      hasActiveTrack: Boolean,
      queuedNextUrl: String,
      currentTrackUrl: String,
      failedHttpUrl: String?,
    ): Boolean {
      if (!hasActiveTrack || currentMediaItemIndex != 0) return false
      if (failedPeriodIndex > 0) return true
      if (queuedNextUrl.isNotBlank() &&
        !failedHttpUrl.isNullOrBlank() &&
        failedHttpUrl == queuedNextUrl &&
        failedHttpUrl != currentTrackUrl
      ) {
        return true
      }
      return false
    }
  }

  val notificationManager: XmusicMediaNotificationManager =
    XmusicMediaNotificationManager(service) { buildSessionSnapshot() }

  private val mainHandler = Handler(Looper.getMainLooper())
  private var player: ExoPlayer? = null

  private val wakeLock: PowerManager.WakeLock?
  private val wifiLock: WifiManager.WifiLock?

  private var stopWithApp: Boolean = false
  private var requestedAudioOffload: Boolean = false
  private var handleAudioFocusEnabled: Boolean = true
  private var previousState: Int = PlaybackStateCompat.STATE_NONE
  private var lastMetadataPlayState: String? = null
  private var hasActiveTrack: Boolean = false
  private var trackEndedEmitted: Boolean = false
  private var isSwitchingTrack: Boolean = false
  private var isLoadingTrack: Boolean = false
  private var errorGracePending: Boolean = false
  private val errorGraceMs: Long = 5_000L
  private val errorGraceTimeoutTask = Runnable {
    errorGracePending = false
    if (!hasActiveTrack && !isSwitchingTrack && !isLoadingTrack) {
      onStoppedSideEffects()
    }
  }
  private var currentTrackIsLocal: Boolean = false
  private var currentTrackId: String = ""
  private var currentTrackUrl: String = ""
  private var currentCacheKey: String? = null
  private var currentAudioFormat: AudioFormatSnapshot? = null
  private var explicitDurationMs: Long = 0L

  // Native Gapless next-track queue state
  private var queuedNextTrackId: String? = null
  private var queuedNextUrl: String = ""
  private var queuedNextUserAgent: String? = null
  private var queuedNextHeaders: Map<String, String>? = null
  private var queuedNextCacheKey: String? = null
  private var queuedNextIsLocal: Boolean = false
  private var queuedNextDurationMs: Long = 0L

  // 60fps volume envelope state
  private var userVolume: Float = 1.0f
  private var rampFactor: Float = 1.0f
  private var eofFactor: Float = 1.0f
  private var softPlayPause: Boolean = true
  private var crossfadeMs: Int = 2000
  private var pauseRamping: Boolean = false
  private var freshTrack: Boolean = true
  private var pendingPlayRampMs: Int = 0
  private var activeRampTask: Runnable? = null

  private var receivingNoisyEvents: Boolean = false
  private val noisyReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
      XmusicPlayerEventBus.emit("remote-pause")
    }
  }

  private val eofMonitorTask: Runnable = object : Runnable {
    override fun run() {
      mainHandler.removeCallbacks(this)
      val p = player ?: return
      if (crossfadeMs <= 0 || pauseRamping || !p.isPlaying) {
        if (eofFactor != 1.0f) {
          eofFactor = 1.0f
          applyEffectiveVolume()
        }
        return
      }
      val duration = getDurationMsInternal()
      val pos = p.currentPosition
      if (duration > 8000L && pos > 0L) {
        val remaining = duration - pos
        if (remaining in 1..crossfadeMs.toLong()) {
          eofFactor = max(0.05f, min(1.0f, remaining.toFloat() / crossfadeMs.toFloat()))
          applyEffectiveVolume()
        } else if (eofFactor != 1.0f) {
          eofFactor = 1.0f
          applyEffectiveVolume()
        }
      }
      mainHandler.postDelayed(this, 100L)
    }
  }

  private val recoveryCheckpointTask: Runnable = object : Runnable {
    override fun run() {
      mainHandler.removeCallbacks(this)
      val p = player ?: return
      if (!p.isPlaying) return
      persistRecoveryPosition()
      mainHandler.postDelayed(this, 15_000L)
    }
  }

  fun persistRecoveryPosition(sync: Boolean = false) {
    player?.currentPosition?.takeIf { it > 0L }?.let { pos ->
      PlaybackRecoveryStore.savePosition(service, pos, sync = sync)
    }
  }

  init {
    val pm = service.getSystemService(Context.POWER_SERVICE) as? PowerManager
    wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xmusic:player-wake-lock")?.apply {
      setReferenceCounted(false)
    }
    val wm = service.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    @Suppress("DEPRECATION")
    wifiLock = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "xmusic-player-wifi-lock")?.apply {
      setReferenceCounted(false)
    }
    AudioSpectrumEngine.onConsumerPresenceChanged = {
      mainHandler.post {
        player?.let { applyAudioOffloadPreference(it) }
      }
    }
    XmusicDspConfig.onEnabledChanged = {
      mainHandler.post {
        player?.let { applyAudioOffloadPreference(it) }
      }
    }
  }

  private fun applyAudioOffloadPreference(exo: ExoPlayer) {
    val mode = if (requestedAudioOffload && !AudioSpectrumEngine.hasConsumers() && !XmusicDspConfig.isDspActive()) {
      TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
    } else {
      TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
    }
    if (exo.trackSelectionParameters.audioOffloadPreferences.audioOffloadMode == mode) return
    val tsp = exo.trackSelectionParameters.buildUpon()
      .setAudioOffloadPreferences(
        TrackSelectionParameters.AudioOffloadPreferences.Builder()
          .setAudioOffloadMode(mode)
          .setIsSpeedChangeSupportRequired(true)
          .build(),
      )
      .build()
    exo.trackSelectionParameters = tsp
  }

  fun setupPlayer(
    maxCacheSizeKb: Long,
    maxBufferSec: Double,
    handleAudioFocus: Boolean,
    audioOffload: Boolean,
  ) {
    destroyPlayerOnly()
    PlaybackRecoveryStore.saveCacheSizeKb(service, maxCacheSizeKb)
    PlayerMediaCache.init(service, maxCacheSizeKb * 1024L)

    val maxBufferMs = (maxBufferSec * 1000.0).toInt().coerceIn(180_000, 600_000)
    val loadControl = DefaultLoadControl.Builder()
      .setBufferDurationsMs(
        45_000,
        maxBufferMs,
        1_500,
        3_000,
      )
      .setTargetBufferBytes(64 * 1024 * 1024)
      .setPrioritizeTimeOverSizeThresholds(true)
      .setBackBuffer(15_000, false)
      .build()

    val renderersFactory = object : DefaultRenderersFactory(service) {
      override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
      ): AudioSink {
        return DefaultAudioSink.Builder(context)
          .setEnableFloatOutput(enableFloatOutput)
          .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
          .setAudioProcessors(arrayOf(XmusicDspAudioProcessor.instance))
          .build()
      }
    }

    val exo = ExoPlayer.Builder(service, renderersFactory)
      .setLoadControl(loadControl)
      .setWakeMode(C.WAKE_MODE_NONE)
      .build()

    requestedAudioOffload = audioOffload
    handleAudioFocusEnabled = handleAudioFocus
    applyAudioOffloadPreference(exo)

    exo.setAudioAttributes(
      AudioAttributes.Builder()
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .setUsage(C.USAGE_MEDIA)
        .build(),
      handleAudioFocusEnabled,
    )
    exo.addListener(this)

    player = exo
    previousState = PlaybackStateCompat.STATE_NONE
    applyEffectiveVolume()
    broadcastAudioSession(exo.audioSessionId)
  }

  fun setStopWithApp(stopWithApp: Boolean) {
    this.stopWithApp = stopWithApp
  }

  fun setHandleAudioFocus(enabled: Boolean) {
    if (handleAudioFocusEnabled == enabled) return
    handleAudioFocusEnabled = enabled
    player?.setAudioAttributes(
      AudioAttributes.Builder()
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .setUsage(C.USAGE_MEDIA)
        .build(),
      enabled,
    )
    if (!enabled) {
      unregisterNoisyReceiver()
    } else if (isPlayingOrBuffering()) {
      registerNoisyReceiverIfAllowed()
    }
  }

  fun shouldStopWithApp(): Boolean = stopWithApp

  fun isPlayingOrBuffering(): Boolean = isPlayingLikeState(getState())

  fun hasPlayer(): Boolean = player != null

  fun hasActiveTrack(): Boolean = hasActiveTrack && (player?.mediaItemCount ?: 0) > 0

  fun setAudioTransitionConfig(softPlayPause: Boolean, crossfadeMs: Int) {
    this.softPlayPause = softPlayPause
    this.crossfadeMs = crossfadeMs.coerceIn(0, 6000)
    val p = player ?: return
    if (!this.softPlayPause && !pauseRamping && pendingPlayRampMs <= 0 && activeRampTask == null && rampFactor < 1.0f) {
      rampFactor = 1.0f
      applyEffectiveVolume()
    }
    if (this.crossfadeMs <= 0 && eofFactor != 1.0f) {
      eofFactor = 1.0f
      applyEffectiveVolume()
    } else if (this.crossfadeMs > 0 && p.isPlaying && !pauseRamping) {
      mainHandler.post(eofMonitorTask)
    }
  }

  fun getAudioSessionId(): Int = player?.audioSessionId ?: 0

  fun getAudioFormat(): AudioFormatSnapshot? = currentAudioFormat

  fun loadTrack(
    url: String,
    userAgent: String?,
    headers: Map<String, String>?,
    cacheKey: String?,
    durationSec: Double,
    startTimeSec: Double,
    autoPlay: Boolean,
    trackId: String = "",
  ) {
    val p = player ?: return
    cancelErrorGrace()
    cancelActiveRamp()
    clearQueuedNextStateOnly()
    PlayerMediaCache.cancelAllPrefetch()
    mainHandler.removeCallbacks(eofMonitorTask)
    pauseRamping = false
    pendingPlayRampMs = 0
    freshTrack = true
    eofFactor = 1.0f
    rampFactor = 1.0f

    val uri = Uri.parse(url)
    XmusicDspConfig.clearTrackReplayGain()
    currentTrackId = trackId
    currentTrackUrl = url
    currentCacheKey = cacheKey
    currentAudioFormat = null
    currentTrackIsLocal = PlayerMediaCache.isLocalUri(uri)
    explicitDurationMs = if (durationSec > 0.0) (durationSec * 1000.0).toLong() else 0L
    hasActiveTrack = true
    trackEndedEmitted = false
    isSwitchingTrack = false
    isLoadingTrack = autoPlay

    val source = PlayerMediaCache.buildMediaSource(service, uri, userAgent, headers, cacheKey, mediaId = trackId)
    PlaybackRecoveryStore.saveTrackSource(
      context = service,
      trackId = trackId,
      url = url,
      cacheKey = cacheKey,
      userAgent = userAgent,
      headers = headers,
      durationMs = explicitDurationMs,
      isLocal = currentTrackIsLocal,
    )
    p.playWhenReady = false
    if (startTimeSec > 0.0) {
      p.setMediaSource(source, (startTimeSec * 1000.0).toLong())
    } else {
      p.setMediaSource(source)
    }
    p.prepare()
    isLoadingTrack = false
    if (autoPlay) {
      play()
    } else {
      p.playWhenReady = false
      applyEffectiveVolume()
    }
  }

  /**
   * Queues the next track directly onto ExoPlayer's native playlist so transitions happen
   * with zero silence gap and without waiting for a JS round-trip.
   */
  fun setNextTrack(
    trackId: String,
    url: String,
    userAgent: String?,
    headers: Map<String, String>?,
    cacheKey: String?,
    durationSec: Double,
  ) {
    val p = player ?: return
    if (!hasActiveTrack || trackId.isBlank() || url.isBlank()) return
    if (trackId == currentTrackId) return
    if (queuedNextTrackId == trackId && queuedNextUrl == url && p.mediaItemCount > 1) return

    val uri = Uri.parse(url)
    PlayerMediaCache.cancelNextTrackPrefetch()
    val nextSource = PlayerMediaCache.buildMediaSource(service, uri, userAgent, headers, cacheKey, mediaId = trackId)
    if (p.mediaItemCount > 1) {
      p.removeMediaItems(1, p.mediaItemCount)
    }
    p.addMediaSource(nextSource)
    queuedNextTrackId = trackId
    queuedNextUrl = url
    queuedNextUserAgent = userAgent
    queuedNextHeaders = headers
    queuedNextCacheKey = cacheKey
    queuedNextIsLocal = PlayerMediaCache.isLocalUri(uri)
    queuedNextDurationMs = if (durationSec > 0.0) (durationSec * 1000.0).toLong() else 0L
  }

  fun clearNextTrack() {
    clearQueuedNextStateOnly()
    val p = player ?: return
    if (p.mediaItemCount > 1) {
      p.removeMediaItems(1, p.mediaItemCount)
    }
  }

  private fun clearQueuedNextStateOnly() {
    queuedNextTrackId = null
    queuedNextUrl = ""
    queuedNextUserAgent = null
    queuedNextHeaders = null
    queuedNextCacheKey = null
    queuedNextIsLocal = false
    queuedNextDurationMs = 0L
  }

  fun play() {
    val p = player ?: return
    cancelErrorGrace()
    cancelActiveRamp()
    isSwitchingTrack = false
    pauseRamping = false
    pendingPlayRampMs = 0
    eofFactor = 1.0f

    if (p.playbackState == Player.STATE_IDLE && hasActiveTrack) {
      p.prepare()
    } else if (p.playbackState == Player.STATE_ENDED && hasActiveTrack) {
      trackEndedEmitted = false
      p.seekTo(0L)
    }

    val useTrackFadeIn = freshTrack && crossfadeMs > 0
    freshTrack = false
    val durationMs = if (useTrackFadeIn) min(crossfadeMs, 1400) else if (softPlayPause) 110 else 0

    if (durationMs <= 0) {
      rampFactor = 1.0f
      applyEffectiveVolume()
      p.playWhenReady = true
      if (crossfadeMs > 0) {
        mainHandler.removeCallbacks(eofMonitorTask)
        mainHandler.postDelayed(eofMonitorTask, 120L)
      }
      return
    }

    if (p.isPlaying) {
      val startFactor = max(0.0f, rampFactor)
      p.playWhenReady = true
      startFadeInRamp(startFactor, durationMs)
      if (crossfadeMs > 0) {
        mainHandler.removeCallbacks(eofMonitorTask)
        mainHandler.postDelayed(eofMonitorTask, 120L)
      }
      return
    }

    rampFactor = 0.0f
    pendingPlayRampMs = durationMs
    applyEffectiveVolume()
    p.playWhenReady = true
    maybeStartPendingPlayRamp()
  }

  /**
   * Replays the currently loaded track in place from 0 ms without tearing down the MediaSource,
   * re-resolving the URL, or calling `prepare()` on an already-buffered track.
   */
  fun replayFromStart(): Boolean {
    val p = player ?: return false
    if (!hasActiveTrack || p.mediaItemCount <= 0) return false
    cancelErrorGrace()
    cancelActiveRamp()
    isSwitchingTrack = false
    pauseRamping = false
    pendingPlayRampMs = 0
    eofFactor = 1.0f
    rampFactor = 1.0f
    trackEndedEmitted = false
    p.seekTo(0L)
    if (p.playbackState == Player.STATE_IDLE) {
      p.prepare()
    }
    p.playWhenReady = true
    applyEffectiveVolume()
    if (crossfadeMs > 0) {
      mainHandler.removeCallbacks(eofMonitorTask)
      mainHandler.postDelayed(eofMonitorTask, 150L)
    }
    return true
  }

  fun pause() {
    val p = player ?: return
    cancelErrorGrace()
    val wasSwitching = isSwitchingTrack || isLoadingTrack
    isSwitchingTrack = false
    isLoadingTrack = false
    pendingPlayRampMs = 0
    mainHandler.removeCallbacks(eofMonitorTask)
    if (!softPlayPause || !p.isPlaying || !p.playWhenReady) {
      cancelActiveRamp()
      pauseRamping = false
      rampFactor = 1.0f
      eofFactor = 1.0f
      p.playWhenReady = false
      applyEffectiveVolume()
      if (wasSwitching && notificationManager.session.isActive) {
        previousState = PlaybackStateCompat.STATE_PAUSED
        lastMetadataPlayState = "paused"
        notificationManager.updatePlayback(
          PlaybackSnapshotForSession(
            state = PlaybackStateCompat.STATE_PAUSED,
            positionMs = 0L,
            bufferedMs = 0L,
            rate = 0f,
            isPlaying = false,
          )
        )
      }
      return
    }
    if (pauseRamping) return
    cancelActiveRamp()
    pauseRamping = true
    previousState = PlaybackStateCompat.STATE_PAUSED
    onPausedSideEffects()
    XmusicPlayerEventBus.emitState(previousState)
    notificationManager.updatePlayback(buildSessionSnapshot())

    val startFactor = max(0.05f, rampFactor * eofFactor)
    val durationMs = 140
    val startTime = SystemClock.uptimeMillis()
    val task = object : Runnable {
      override fun run() {
        if (!pauseRamping) return
        val elapsed = SystemClock.uptimeMillis() - startTime
        val t = min(1.0f, elapsed.toFloat() / durationMs.toFloat())
        val eased = (1.0f - t) * (1.0f - t)
        rampFactor = startFactor * eased
        applyEffectiveVolume()
        if (t < 1.0f) {
          mainHandler.postDelayed(this, 10L)
        } else {
          activeRampTask = null
          player?.playWhenReady = false
          pauseRamping = false
          rampFactor = 0.0f
          eofFactor = 1.0f
          applyEffectiveVolume()
        }
      }
    }
    activeRampTask = task
    mainHandler.postDelayed(task, 10L)
  }

  fun stop(keepSession: Boolean = false) {
    cancelErrorGrace()
    cancelActiveRamp()
    PlayerMediaCache.cancelAllPrefetch()
    mainHandler.removeCallbacks(eofMonitorTask)
    pendingPlayRampMs = 0
    pauseRamping = false
    freshTrack = true
    rampFactor = 1.0f
    eofFactor = 1.0f
    hasActiveTrack = false
    trackEndedEmitted = false
    currentTrackId = ""
    currentTrackUrl = ""
    currentCacheKey = null
    currentAudioFormat = null
    explicitDurationMs = 0L
    clearQueuedNextStateOnly()

    if (keepSession) {
      isSwitchingTrack = true
      isLoadingTrack = false
      player?.let { p ->
        p.stop()
        p.playWhenReady = false
        p.clearMediaItems()
      }
      applyEffectiveVolume()
      if (notificationManager.session.isActive) {
        previousState = PlaybackStateCompat.STATE_BUFFERING
        lastMetadataPlayState = "playing"
        notificationManager.updatePlayback(
          PlaybackSnapshotForSession(
            state = PlaybackStateCompat.STATE_BUFFERING,
            positionMs = 0L,
            bufferedMs = 0L,
            rate = 0f,
            isPlaying = true,
            keepForeground = true,
          )
        )
      }
      return
    }

    isSwitchingTrack = false
    isLoadingTrack = false
    player?.let { p ->
      p.stop()
      p.playWhenReady = false
      p.clearMediaItems()
    }
    applyEffectiveVolume()
    onStoppedSideEffects()
  }

  fun seekTo(seconds: Double) {
    val p = player ?: return
    if (!hasActiveTrack) return
    val posMs = max(0L, (seconds * 1000.0).toLong())
    trackEndedEmitted = false
    eofFactor = 1.0f
    if (p.playbackState == Player.STATE_IDLE) {
      p.prepare()
    }
    if (!pauseRamping && pendingPlayRampMs <= 0 && activeRampTask == null && rampFactor < 1.0f && p.playWhenReady) {
      rampFactor = 1.0f
    }
    applyEffectiveVolume()
    p.seekTo(posMs)
    if (notificationManager.session.isActive) {
      notificationManager.updatePlayback(buildSessionSnapshot())
    }
  }

  fun setVolume(volume: Float) {
    userVolume = volume.coerceIn(0.0f, 1.0f)
    applyEffectiveVolume()
  }

  fun setRate(rate: Float) {
    val p = player ?: return
    val safeRate = rate.coerceIn(0.25f, 4.0f)
    p.playbackParameters = PlaybackParameters(safeRate, p.playbackParameters.pitch)
  }

  fun getState(): Int {
    if (isSwitchingTrack || isLoadingTrack) {
      return PlaybackStateCompat.STATE_BUFFERING
    }
    val p = player ?: return PlaybackStateCompat.STATE_NONE
    return when (p.playbackState) {
      Player.STATE_BUFFERING -> if (p.playWhenReady) {
        PlaybackStateCompat.STATE_BUFFERING
      } else {
        PlaybackStateCompat.STATE_CONNECTING
      }
      Player.STATE_ENDED -> PlaybackStateCompat.STATE_PAUSED
      Player.STATE_IDLE -> PlaybackStateCompat.STATE_NONE
      Player.STATE_READY -> {
        if (pauseRamping) PlaybackStateCompat.STATE_PAUSED
        else if (p.playWhenReady && p.isPlaying) PlaybackStateCompat.STATE_PLAYING
        else PlaybackStateCompat.STATE_PAUSED
      }
      else -> PlaybackStateCompat.STATE_NONE
    }
  }

  fun getPositionSec(): Double = (player?.currentPosition ?: 0L) / 1000.0

  fun getDurationSec(): Double = getDurationMsInternal() / 1000.0

  fun getBufferedPositionSec(): Double = (player?.bufferedPosition ?: 0L) / 1000.0

  private fun getDecodedPlayerDurationMs(): Long {
    if (isSwitchingTrack || isLoadingTrack || !hasActiveTrack) return 0L
    val p = player ?: return 0L
    if (p.playbackState == Player.STATE_IDLE || p.isCurrentMediaItemLive) return 0L
    val dur = p.duration
    return if (dur == C.TIME_UNSET || dur <= 0L) 0L else dur
  }

  private fun getDurationMsInternal(): Long {
    return XmusicMediaNotificationManager.resolveEffectiveDurationMs(
      explicitDurationMs = explicitDurationMs,
      playerDurationMs = getDecodedPlayerDurationMs(),
      isSwitchingTrack = isSwitchingTrack,
      hasActiveTrack = hasActiveTrack,
    )
  }

  fun updateMetadata(meta: NowPlayingTrackMetadata, isPlayingOverride: Boolean? = null) {
    if (meta.durationMs > 0L) {
      explicitDurationMs = meta.durationMs
    }
    val resolvedDurationMs = XmusicMediaNotificationManager.resolveEffectiveDurationMs(
      explicitDurationMs = meta.durationMs,
      playerDurationMs = getDecodedPlayerDurationMs(),
      isSwitchingTrack = isSwitchingTrack,
      hasActiveTrack = hasActiveTrack,
    )
    val resolvedMeta = if (resolvedDurationMs != meta.durationMs) {
      meta.copy(durationMs = resolvedDurationMs)
    } else {
      meta
    }
    notificationManager.setActive(true)
    val baseSnap = buildSessionSnapshot()
    val snap = if (isPlayingOverride != null) {
      val resolvedState = when {
        isPlayingOverride && !isPlayingLikeState(baseSnap.state) -> PlaybackStateCompat.STATE_BUFFERING
        !isPlayingOverride && (baseSnap.state == PlaybackStateCompat.STATE_NONE || baseSnap.state == PlaybackStateCompat.STATE_STOPPED) -> PlaybackStateCompat.STATE_PAUSED
        else -> baseSnap.state
      }
      baseSnap.copy(
        state = resolvedState,
        rate = if (resolvedState == PlaybackStateCompat.STATE_PLAYING) baseSnap.rate else 0f,
        isPlaying = isPlayingOverride,
        keepForeground = isPlayingOverride || baseSnap.keepForeground,
      )
    } else {
      baseSnap
    }
    notificationManager.updateMetadata(resolvedMeta, snap)
    PlaybackRecoveryStore.saveMetadata(
      context = service,
      title = resolvedMeta.title,
      artist = resolvedMeta.artist,
      album = resolvedMeta.album,
      artwork = resolvedMeta.artwork,
      durationMs = resolvedMeta.durationMs,
    )
  }

  private fun syncDurationToNotificationIfNeeded() {
    if (isSwitchingTrack || !hasActiveTrack || !notificationManager.session.isActive) return
    val durationMs = getDurationMsInternal()
    if (durationMs > 0L) {
      notificationManager.updateDuration(durationMs)
      PlaybackRecoveryStore.saveDuration(service, durationMs)
    }
  }

  fun updateTitles(title: String?, artist: String?, album: String?, lyric: String?) {
    notificationManager.updateTitles(title, artist, album, lyric)
  }

  fun setFavoriteState(favorite: Boolean) {
    notificationManager.setFavoriteState(favorite)
    PlaybackRecoveryStore.saveFavorite(service, favorite)
  }

  /**
   * Attempts cold-start native playback resume (local or cached audio) when triggered
   * by a desktop widget or Bluetooth media key without an active RN JS instance.
   */
  fun tryResumeFromRecovery(): Boolean {
    val savedCacheKb = PlaybackRecoveryStore.loadCacheSizeKb(service)
    PlayerMediaCache.init(service, savedCacheKb * 1024L)
    val track = PlaybackRecoveryStore.load(service) ?: return false
    if (!PlaybackRecoveryStore.canResumeNatively(service, track)) return false
    if (player == null) {
      setupPlayer(
        maxCacheSizeKb = savedCacheKb,
        maxBufferSec = 300.0,
        handleAudioFocus = true,
        audioOffload = false,
      )
    }
    notificationManager.setFavoriteState(track.isFavorite)
    updateMetadata(
      NowPlayingTrackMetadata(
        title = track.title,
        artist = track.artist,
        album = track.album,
        artwork = track.artwork,
        durationMs = track.durationMs,
        lyric = null,
      ),
      isPlayingOverride = true,
    )
    val startSec = if (track.positionMs > 0L && (track.durationMs <= 0L || track.positionMs < track.durationMs - 2000L)) {
      track.positionMs / 1000.0
    } else {
      0.0
    }
    loadTrack(
      url = track.url,
      userAgent = track.userAgent,
      headers = track.headers,
      cacheKey = track.cacheKey,
      durationSec = track.durationMs / 1000.0,
      startTimeSec = startSec,
      autoPlay = true,
      trackId = track.trackId.ifBlank { "recovery_${System.currentTimeMillis()}" },
    )
    return true
  }

  fun destroy() {
    AudioSpectrumEngine.onConsumerPresenceChanged = null
    XmusicDspConfig.onEnabledChanged = null
    destroyPlayerOnly()
    notificationManager.destroy()
    PlayerMediaCache.release()
  }

  private fun destroyPlayerOnly() {
    cancelErrorGrace()
    cancelActiveRamp()
    PlayerMediaCache.cancelAllPrefetch()
    mainHandler.removeCallbacks(eofMonitorTask)
    mainHandler.removeCallbacks(recoveryCheckpointTask)
    val shouldEmitNone = previousState != PlaybackStateCompat.STATE_NONE
    previousState = PlaybackStateCompat.STATE_NONE
    explicitDurationMs = 0L
    lastMetadataPlayState = null
    freshTrack = true
    rampFactor = 1.0f
    eofFactor = 1.0f
    pendingPlayRampMs = 0
    pauseRamping = false
    isSwitchingTrack = false
    isLoadingTrack = false
    hasActiveTrack = false
    trackEndedEmitted = false
    currentTrackId = ""
    currentTrackUrl = ""
    currentCacheKey = null
    currentAudioFormat = null
    clearQueuedNextStateOnly()
    broadcastAudioSession(0)
    onStoppedSideEffects()
    player?.let { p ->
      p.removeListener(this)
      p.release()
    }
    player = null
    AudioSpectrumEngine.reset()
    if (shouldEmitNone) {
      XmusicPlayerEventBus.emitState(PlaybackStateCompat.STATE_NONE)
    }
  }

  // ---- Player.Listener callbacks ----

  override fun onAudioSessionIdChanged(audioSessionId: Int) {
    broadcastAudioSession(audioSessionId)
  }

  override fun onIsPlayingChanged(isPlaying: Boolean) {
    if (isPlaying) {
      if (pendingPlayRampMs > 0) {
        maybeStartPendingPlayRamp()
      } else if (!pauseRamping && activeRampTask == null && rampFactor < 1.0f) {
        rampFactor = 1.0f
        applyEffectiveVolume()
      }
      if (!pauseRamping) {
        if (crossfadeMs > 0) {
          mainHandler.removeCallbacks(eofMonitorTask)
          mainHandler.postDelayed(eofMonitorTask, 120L)
        }
        mainHandler.removeCallbacks(recoveryCheckpointTask)
        mainHandler.postDelayed(recoveryCheckpointTask, 15_000L)
      }
    }
    handlePlaybackStateChange()
  }

  override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
    if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || mediaItem == null) return
    val nextId = queuedNextTrackId ?: return
    if (mediaItem.mediaId != nextId) return

    val wasPauseRamping = pauseRamping
    pendingPlayRampMs = 0
    if (wasPauseRamping) {
      cancelActiveRamp()
      mainHandler.removeCallbacks(eofMonitorTask)
      rampFactor = 1.0f
      eofFactor = 1.0f
      player?.playWhenReady = false
      applyEffectiveVolume()
    }

    XmusicDspConfig.clearTrackReplayGain()
    currentTrackId = nextId
    currentTrackUrl = queuedNextUrl
    currentTrackIsLocal = queuedNextIsLocal
    explicitDurationMs = queuedNextDurationMs
    val nextCacheKey = queuedNextCacheKey
    currentCacheKey = nextCacheKey
    val nextUserAgent = queuedNextUserAgent
    val nextHeaders = queuedNextHeaders
    currentAudioFormat = null
    trackEndedEmitted = false
    freshTrack = false
    eofFactor = 1.0f
    clearQueuedNextStateOnly()

    PlaybackRecoveryStore.saveTrackSource(
      context = service,
      trackId = nextId,
      url = currentTrackUrl,
      cacheKey = nextCacheKey,
      userAgent = nextUserAgent,
      headers = nextHeaders,
      durationMs = explicitDurationMs,
      isLocal = currentTrackIsLocal,
    )

    val p = player
    if (p != null && p.currentMediaItemIndex > 0) {
      p.removeMediaItems(0, p.currentMediaItemIndex)
    }

    if (wasPauseRamping) {
      handlePlaybackStateChange()
      if (notificationManager.session.isActive) {
        notificationManager.updatePlayback(buildSessionSnapshot())
      }
    } else if (crossfadeMs > 0 && p != null && p.isPlaying) {
      startFadeInRamp(0.05f, min(crossfadeMs, 1400))
      mainHandler.postDelayed(eofMonitorTask, 120L)
    } else {
      rampFactor = 1.0f
      applyEffectiveVolume()
    }

    refreshAudioFormat(p?.currentTracks)
    syncDurationToNotificationIfNeeded()
    XmusicPlayerEventBus.emitAutoAdvanced(nextId)
  }

  override fun onTimelineChanged(timeline: Timeline, reason: Int) {
    syncDurationToNotificationIfNeeded()
  }

  override fun onTracksChanged(tracks: Tracks) {
    refreshAudioFormat(tracks)
  }

  override fun onMetadata(metadata: Metadata) {
    extractAndApplyReplayGain(metadata)
  }

  @Suppress("DEPRECATION")
  private fun extractAndApplyReplayGain(metadata: Metadata?) {
    if (metadata == null) return
    var gainDb = Float.NaN
    var peak = Float.NaN
    for (i in 0 until metadata.length()) {
      val entry = metadata.get(i)
      when (entry) {
        is FlacVorbisComment -> {
          when (entry.key.uppercase(Locale.ROOT)) {
            "REPLAYGAIN_TRACK_GAIN" -> {
              val parsed = XmusicDspConfig.parseReplayGainDb(entry.value)
              if (parsed.isFinite()) gainDb = parsed
            }
            "REPLAYGAIN_TRACK_PEAK" -> {
              val parsed = XmusicDspConfig.parseReplayPeak(entry.value)
              if (parsed.isFinite()) peak = parsed
            }
            "R128_TRACK_GAIN" -> if (!gainDb.isFinite()) {
              val parsed = XmusicDspConfig.parseR128GainDb(entry.value)
              if (parsed.isFinite()) gainDb = parsed
            }
          }
        }
        is TextInformationFrame -> {
          val idUpper = entry.id.uppercase(Locale.ROOT)
          val descUpper = entry.description?.uppercase(Locale.ROOT) ?: ""
          val rawVal = entry.values.firstOrNull()
          if (idUpper == "TXXX" || descUpper.contains("REPLAYGAIN")) {
            when (descUpper) {
              "REPLAYGAIN_TRACK_GAIN" -> {
                val parsed = XmusicDspConfig.parseReplayGainDb(rawVal)
                if (parsed.isFinite()) gainDb = parsed
              }
              "REPLAYGAIN_TRACK_PEAK" -> {
                val parsed = XmusicDspConfig.parseReplayPeak(rawVal)
                if (parsed.isFinite()) peak = parsed
              }
            }
          }
        }
        is MdtaMetadataEntry -> {
          if (entry.typeIndicator == MdtaMetadataEntry.TYPE_INDICATOR_STRING) {
            val rawVal = String(entry.value, Charsets.UTF_8)
            when (entry.key.uppercase(Locale.ROOT)) {
              "REPLAYGAIN_TRACK_GAIN" -> {
                val parsed = XmusicDspConfig.parseReplayGainDb(rawVal)
                if (parsed.isFinite()) gainDb = parsed
              }
              "REPLAYGAIN_TRACK_PEAK" -> {
                val parsed = XmusicDspConfig.parseReplayPeak(rawVal)
                if (parsed.isFinite()) peak = parsed
              }
            }
          }
        }
      }
    }
    if (gainDb.isFinite() || peak.isFinite()) {
      XmusicDspConfig.setTrackReplayGain(gainDb, peak)
    }
  }

  override fun onPlaybackStateChanged(playbackState: Int) {
    handlePlaybackStateChange()
    if (playbackState == Player.STATE_READY) {
      refreshAudioFormat(player?.currentTracks)
      syncDurationToNotificationIfNeeded()
    }
    if (playbackState == Player.STATE_ENDED && hasActiveTrack && !trackEndedEmitted) {
      val wasPauseRamping = pauseRamping
      cancelActiveRamp()
      mainHandler.removeCallbacks(eofMonitorTask)
      if (wasPauseRamping) {
        rampFactor = 1.0f
        eofFactor = 1.0f
        applyEffectiveVolume()
        player?.playWhenReady = false
        if (notificationManager.session.isActive) {
          notificationManager.updatePlayback(buildSessionSnapshot())
        }
        return
      }
      trackEndedEmitted = true
      XmusicPlayerEventBus.emit("playback-track-ended")
    }
  }

  private fun refreshAudioFormat(tracks: Tracks?) {
    val p = player ?: return
    var trackFmt: Format? = null
    if (tracks != null) {
      for (group in tracks.groups) {
        if (group.type == C.TRACK_TYPE_AUDIO && group.length > 0) {
          if (group.isSelected) {
            for (i in 0 until group.length) {
              if (group.isTrackSelected(i)) {
                trackFmt = group.getTrackFormat(i)
                break
              }
            }
            if (trackFmt != null) break
          } else if (trackFmt == null) {
            trackFmt = group.getTrackFormat(0)
          }
        }
      }
    }
    val decoderFmt = p.audioFormat
    extractAndApplyReplayGain(trackFmt?.metadata ?: decoderFmt?.metadata)
    val primary = trackFmt ?: decoderFmt ?: return

    val mimeType = primary.sampleMimeType ?: decoderFmt?.sampleMimeType ?: ""
    val containerMime = primary.containerMimeType ?: decoderFmt?.containerMimeType
    val codec = resolveCodecLabel(mimeType, containerMime, primary.codecs, currentTrackUrl)
    val sampleRate = when {
      primary.sampleRate > 0 -> primary.sampleRate
      (decoderFmt?.sampleRate ?: 0) > 0 -> decoderFmt!!.sampleRate
      else -> 0
    }
    val channelCount = when {
      primary.channelCount > 0 -> primary.channelCount
      (decoderFmt?.channelCount ?: 0) > 0 -> decoderFmt!!.channelCount
      else -> 0
    }
    val bitrate = when {
      primary.averageBitrate > 0 -> primary.averageBitrate
      primary.bitrate > 0 -> primary.bitrate
      primary.peakBitrate > 0 -> primary.peakBitrate
      (decoderFmt?.bitrate ?: 0) > 0 -> decoderFmt!!.bitrate
      else -> 0
    }
    val isLossless = codec == "FLAC" || codec == "WAV" || codec == "APE" || codec == "ALAC" || codec == "PCM" || codec == "DSD"
    val rawPcmEncoding = when {
      primary.pcmEncoding != Format.NO_VALUE -> primary.pcmEncoding
      isLossless && (decoderFmt?.pcmEncoding ?: Format.NO_VALUE) != Format.NO_VALUE -> decoderFmt!!.pcmEncoding
      else -> Format.NO_VALUE
    }
    val bitDepth = if (isLossless) pcmEncodingToBitDepth(rawPcmEncoding) else 0

    val snapshot = AudioFormatSnapshot(
      codec = codec,
      mimeType = mimeType,
      sampleRate = sampleRate,
      bitDepth = bitDepth,
      bitrate = bitrate,
      channelCount = channelCount,
    )
    if (snapshot != currentAudioFormat) {
      currentAudioFormat = snapshot
      XmusicPlayerEventBus.emitAudioFormat(snapshot)
    }
  }

  private fun pcmEncodingToBitDepth(encoding: Int): Int = when (encoding) {
    C.ENCODING_PCM_8BIT -> 8
    C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
    C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
    C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
    else -> 0
  }

  private fun resolveCodecLabel(
    mimeType: String,
    containerMime: String?,
    codecs: String?,
    url: String,
  ): String {
    val m = mimeType.lowercase(Locale.ROOT)
    val c = containerMime?.lowercase(Locale.ROOT).orEmpty()
    val u = url.substringBefore('?').lowercase(Locale.ROOT)
    return when {
      m.contains("flac") -> "FLAC"
      m == "audio/mpeg" || m == "audio/mp3" -> "MP3"
      m == "audio/mp4a-latm" || m.contains("aac") -> "AAC"
      m == "audio/alac" -> "ALAC"
      m == "audio/vorbis" -> "OGG"
      m == "audio/opus" -> "OPUS"
      m.contains("ape") -> "APE"
      m.contains("wav") || (m == "audio/raw" && (c.contains("wav") || u.endsWith(".wav"))) -> "WAV"
      m == "audio/raw" -> "PCM"
      m == "audio/ac3" -> "AC3"
      m == "audio/eac3" -> "EAC3"
      m.startsWith("audio/") -> m.removePrefix("audio/").uppercase(Locale.ROOT)
      !codecs.isNullOrBlank() -> codecs.uppercase(Locale.ROOT)
      else -> ""
    }
  }

  override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
    handlePlaybackStateChange()
    when (reason) {
      Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> {
        val b = android.os.Bundle().apply {
          putBoolean("permanent", true)
          putBoolean("paused", true)
          putBoolean("ducking", false)
        }
        XmusicPlayerEventBus.emit("remote-duck", b)
      }
      Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> {
        val b = android.os.Bundle().apply {
          putBoolean("permanent", false)
          putBoolean("paused", true)
          putBoolean("ducking", false)
        }
        XmusicPlayerEventBus.emit("remote-duck", b)
      }
    }
  }

  override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
    val stateBefore = previousState
    handlePlaybackStateChange()
    if (previousState == stateBefore && notificationManager.session.isActive) {
      notificationManager.updatePlayback(buildSessionSnapshot())
    }
    val ducking = playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
    val b = android.os.Bundle().apply {
      putBoolean("permanent", false)
      putBoolean("paused", ducking)
      putBoolean("ducking", ducking)
    }
    XmusicPlayerEventBus.emit("remote-duck", b)
  }

  override fun onPlayerError(error: PlaybackException) {
    val p = player
    val failedPeriodIndex = if (p != null && error is ExoPlaybackException && error.mediaPeriodId != null && !p.currentTimeline.isEmpty) {
      p.currentTimeline.getIndexOfPeriod(error.mediaPeriodId!!.periodUid)
    } else {
      C.INDEX_UNSET
    }
    val failedHttpUrl = extractFailedHttpUrl(error)
    val evictCache = shouldEvictCacheOnError(error)
    if (p != null && isErrorFromQueuedNextTrack(
        failedPeriodIndex = failedPeriodIndex,
        currentMediaItemIndex = p.currentMediaItemIndex,
        hasActiveTrack = hasActiveTrack,
        queuedNextUrl = queuedNextUrl,
        currentTrackUrl = currentTrackUrl,
        failedHttpUrl = failedHttpUrl,
      )
    ) {
      val badKey = queuedNextCacheKey
      val resumePos = p.currentPosition.coerceAtLeast(0L)
      val wasPlaying = p.playWhenReady
      clearNextTrack()
      if (evictCache && !badKey.isNullOrBlank()) {
        PlayerMediaCache.removeResourceAsync(badKey)
      }
      if (p.playbackState == Player.STATE_IDLE) {
        p.seekTo(0, resumePos)
        p.prepare()
        p.playWhenReady = wasPlaying
      }
      return
    }

    val failedTrackId = currentTrackId
    val failedCacheKey = currentCacheKey
    if (notificationManager.session.isActive && (notificationManager.isInForegroundNow() || isPlayingLikeState(previousState))) {
      errorGracePending = true
      mainHandler.removeCallbacks(errorGraceTimeoutTask)
      mainHandler.postDelayed(errorGraceTimeoutTask, errorGraceMs)
    }
    hasActiveTrack = false
    clearQueuedNextStateOnly()
    cancelActiveRamp()
    mainHandler.removeCallbacks(eofMonitorTask)
    mainHandler.removeCallbacks(recoveryCheckpointTask)
    val cause = error.cause
    val isSourceOrParseErr = cause is HttpDataSource.HttpDataSourceException ||
      cause is UnrecognizedInputFormatException ||
      cause is ParserException ||
      error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
      error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
      error.errorCode in PlaybackException.ERROR_CODE_IO_UNSPECIFIED..PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ||
      (error is ExoPlaybackException && error.type == ExoPlaybackException.TYPE_SOURCE)
    val code = when {
      isSourceOrParseErr -> "playback-source"
      error is ExoPlaybackException && error.type == ExoPlaybackException.TYPE_RENDERER -> "playback-renderer"
      else -> "playback"
    }
    XmusicPlayerEventBus.emitError(
      code = code,
      message = cause?.message ?: error.message,
      trackId = failedTrackId,
      cacheKey = failedCacheKey,
      evictCache = evictCache,
    )
  }

  private fun handlePlaybackStateChange() {
    if (isSwitchingTrack || isLoadingTrack) return
    val state = getState()
    if (state != previousState) {
      if (isPlayingLikeState(state) && !isPlayingLikeState(previousState)) {
        onPlayingSideEffects()
      } else if (isPausedLikeState(state) && !isPausedLikeState(previousState)) {
        onPausedSideEffects()
      } else if (isStoppedLikeState(state) && !isStoppedLikeState(previousState)) {
        if (!errorGracePending) {
          onStoppedSideEffects()
        }
      }

      previousState = state
      XmusicPlayerEventBus.emitState(state)

      val playStateStr = if (isPlayingLikeState(state)) "playing" else "paused"
      lastMetadataPlayState = playStateStr
      if (notificationManager.session.isActive) {
        syncDurationToNotificationIfNeeded()
        notificationManager.updatePlayback(buildSessionSnapshot())
      }
    }
  }

  @SuppressLint("WakelockTimeout")
  private fun onPlayingSideEffects() {
    registerNoisyReceiverIfAllowed()
    if (wakeLock != null && !wakeLock.isHeld) {
      try { wakeLock.acquire() } catch (_: Exception) {}
    }
    if (!currentTrackIsLocal && wifiLock != null && !wifiLock.isHeld) {
      try { wifiLock.acquire() } catch (_: Exception) {}
    }
    if (hasActiveTrack) {
      notificationManager.setActive(true)
    }
    mainHandler.removeCallbacks(recoveryCheckpointTask)
    mainHandler.postDelayed(recoveryCheckpointTask, 15_000L)
  }

  private fun onPausedSideEffects() {
    unregisterNoisyReceiver()
    releaseLocks()
    mainHandler.removeCallbacks(recoveryCheckpointTask)
    persistRecoveryPosition()
    if (hasActiveTrack) {
      notificationManager.setActive(true)
    }
  }

  private fun onStoppedSideEffects() {
    unregisterNoisyReceiver()
    releaseLocks()
    mainHandler.removeCallbacks(recoveryCheckpointTask)
    notificationManager.setActive(false)
  }

  private fun registerNoisyReceiverIfAllowed() {
    if (!handleAudioFocusEnabled || receivingNoisyEvents) return
    receivingNoisyEvents = true
    try {
      ContextCompat.registerReceiver(
        service,
        noisyReceiver,
        IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
        ContextCompat.RECEIVER_NOT_EXPORTED,
      )
    } catch (_: Exception) {}
  }

  private fun unregisterNoisyReceiver() {
    if (receivingNoisyEvents) {
      receivingNoisyEvents = false
      try {
        service.unregisterReceiver(noisyReceiver)
      } catch (_: Exception) {}
    }
  }

  private fun releaseLocks() {
    if (wakeLock != null && wakeLock.isHeld) {
      try { wakeLock.release() } catch (_: Exception) {}
    }
    if (wifiLock != null && wifiLock.isHeld) {
      try { wifiLock.release() } catch (_: Exception) {}
    }
  }

  private fun cancelErrorGrace() {
    errorGracePending = false
    mainHandler.removeCallbacks(errorGraceTimeoutTask)
  }

  private fun isTransientAudioFocusSuppressed(): Boolean {
    val p = player ?: return false
    return p.playWhenReady && p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
  }

  private fun cancelActiveRamp() {
    activeRampTask?.let { mainHandler.removeCallbacks(it) }
    activeRampTask = null
    pauseRamping = false
  }

  private fun applyEffectiveVolume() {
    val effective = (userVolume * rampFactor * eofFactor).coerceIn(0.0f, 1.0f)
    player?.volume = effective
  }

  private fun startFadeInRamp(startFactor: Float, durationMs: Int) {
    cancelActiveRamp()
    rampFactor = startFactor
    applyEffectiveVolume()
    val startTime = SystemClock.uptimeMillis()
    val task = object : Runnable {
      override fun run() {
        val elapsed = SystemClock.uptimeMillis() - startTime
        val t = min(1.0f, elapsed.toFloat() / durationMs.toFloat())
        val eased = 1.0f - (1.0f - t) * (1.0f - t) * (1.0f - t)
        rampFactor = startFactor + (1.0f - startFactor) * eased
        applyEffectiveVolume()
        if (t < 1.0f) {
          mainHandler.postDelayed(this, 10L)
        } else {
          activeRampTask = null
        }
      }
    }
    activeRampTask = task
    mainHandler.postDelayed(task, 10L)
  }

  private fun maybeStartPendingPlayRamp() {
    val p = player ?: return
    if (pendingPlayRampMs <= 0 || pauseRamping || !p.isPlaying) return
    val dur = pendingPlayRampMs
    pendingPlayRampMs = 0
    startFadeInRamp(0.0f, dur)
    if (crossfadeMs > 0) {
      mainHandler.removeCallbacks(eofMonitorTask)
      mainHandler.postDelayed(eofMonitorTask, 120L)
    }
  }

  private fun broadcastAudioSession(sessionId: Int) {
    try {
      val intent = Intent(ACTION_AUDIO_SESSION_CHANGED).apply {
        setPackage(service.packageName)
        putExtra("audioSessionId", sessionId)
      }
      service.sendBroadcast(intent)
    } catch (_: Exception) {}
  }

  private fun buildSessionSnapshot(): PlaybackSnapshotForSession {
    val state = getState()
    val p = player
    val rate = if (state == PlaybackStateCompat.STATE_PLAYING) {
      p?.playbackParameters?.speed ?: 1.0f
    } else {
      0f
    }
    return PlaybackSnapshotForSession(
      state = state,
      positionMs = if (isSwitchingTrack) 0L else (p?.currentPosition ?: 0L),
      bufferedMs = if (isSwitchingTrack) 0L else (p?.bufferedPosition ?: 0L),
      rate = rate,
      isPlaying = isPlayingLikeState(state),
      keepForeground = isPlayingLikeState(state) || isTransientAudioFocusSuppressed() || errorGracePending,
    )
  }

  private fun isPlayingLikeState(state: Int): Boolean =
    state == PlaybackStateCompat.STATE_PLAYING || state == PlaybackStateCompat.STATE_BUFFERING

  private fun isPausedLikeState(state: Int): Boolean =
    state == PlaybackStateCompat.STATE_PAUSED || state == PlaybackStateCompat.STATE_CONNECTING

  private fun isStoppedLikeState(state: Int): Boolean =
    state == PlaybackStateCompat.STATE_NONE || state == PlaybackStateCompat.STATE_STOPPED
}
