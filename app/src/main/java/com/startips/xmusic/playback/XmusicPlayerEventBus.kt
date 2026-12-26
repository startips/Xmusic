package com.startips.xmusic.playback

import android.os.Bundle
import android.support.v4.media.session.PlaybackStateCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

sealed interface XmusicPlayerEvent {
  data class StateChanged(val state: Int) : XmusicPlayerEvent
  data class Error(
    val code: String,
    val message: String,
    val trackId: String = "",
    val cacheKey: String? = null,
    val evictCache: Boolean = false,
  ) : XmusicPlayerEvent
  data class RemoteSeek(val positionSec: Double) : XmusicPlayerEvent
  data class AudioFormatChanged(val format: AudioFormatSnapshot) : XmusicPlayerEvent
  data class AutoAdvanced(val trackId: String) : XmusicPlayerEvent
  data class RemoteDuck(val permanent: Boolean, val paused: Boolean, val ducking: Boolean) : XmusicPlayerEvent
  data class Action(val eventName: String, val params: Bundle? = null) : XmusicPlayerEvent
}

/**
 * Process-wide event stream between [XmusicPlaybackService] / [XmusicPlayerController]
 * and the Compose UI layer.
 */
object XmusicPlayerEventBus {
  private val activeListeners = AtomicInteger(0)

  private val _events = MutableSharedFlow<XmusicPlayerEvent>(
    replay = 0,
    extraBufferCapacity = 64,
  )
  val events: SharedFlow<XmusicPlayerEvent> = _events.asSharedFlow()

  private val _playbackState = MutableStateFlow(PlaybackStateCompat.STATE_NONE)
  val playbackState: StateFlow<Int> = _playbackState.asStateFlow()

  private val _audioFormat = MutableStateFlow<AudioFormatSnapshot?>(null)
  val audioFormat: StateFlow<AudioFormatSnapshot?> = _audioFormat.asStateFlow()

  fun attachNativeListener() {
    activeListeners.incrementAndGet()
  }

  fun detachNativeListener() {
    activeListeners.updateAndGet { current -> if (current > 0) current - 1 else 0 }
  }

  fun hasActiveBridge(): Boolean = activeListeners.get() > 0

  fun emit(eventName: String, params: Bundle? = null) {
    if (eventName == "remote-duck" && params != null) {
      _events.tryEmit(
        XmusicPlayerEvent.RemoteDuck(
          permanent = params.getBoolean("permanent", false),
          paused = params.getBoolean("paused", false),
          ducking = params.getBoolean("ducking", false),
        ),
      )
    } else {
      _events.tryEmit(XmusicPlayerEvent.Action(eventName, params))
    }
  }

  fun emitState(state: Int) {
    _playbackState.value = state
    _events.tryEmit(XmusicPlayerEvent.StateChanged(state))
  }

  fun emitError(
    code: String,
    message: String?,
    trackId: String = "",
    cacheKey: String? = null,
    evictCache: Boolean = false,
  ) {
    _events.tryEmit(XmusicPlayerEvent.Error(code, message ?: "Unknown playback error", trackId, cacheKey, evictCache))
  }

  fun emitSeek(positionSec: Double) {
    _events.tryEmit(XmusicPlayerEvent.RemoteSeek(positionSec))
  }

  fun emitAudioFormat(format: AudioFormatSnapshot) {
    _audioFormat.value = format
    _events.tryEmit(XmusicPlayerEvent.AudioFormatChanged(format))
  }

  fun emitAutoAdvanced(trackId: String) {
    _events.tryEmit(XmusicPlayerEvent.AutoAdvanced(trackId))
  }
}
