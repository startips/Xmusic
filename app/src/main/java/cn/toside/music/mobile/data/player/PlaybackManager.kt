package cn.toside.music.mobile.data.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.support.v4.media.session.PlaybackStateCompat
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.media3.common.util.UnstableApi
import cn.toside.music.mobile.artwork.CoverArtworkRepository
import cn.toside.music.mobile.data.download.TrackDownloadManager
import cn.toside.music.mobile.data.local.LocalAudioTagEditor
import cn.toside.music.mobile.data.musicsdk.MusicSdkRegistry
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.stats.ListeningStatsRepository
import cn.toside.music.mobile.data.storage.PlaylistRepository
import cn.toside.music.mobile.data.storage.SettingsRepository
import cn.toside.music.mobile.data.userapi.ResolvedMusicUrl
import cn.toside.music.mobile.data.userapi.UserApiRepository
import cn.toside.music.mobile.data.userapi.UserApiStatus
import cn.toside.music.mobile.lyric.DesktopLyricOverlay
import cn.toside.music.mobile.lyric.LyricLine
import cn.toside.music.mobile.lyric.LyricPlayer
import cn.toside.music.mobile.player.AudioFormatSnapshot
import cn.toside.music.mobile.player.PlaybackRecoveryStore
import cn.toside.music.mobile.player.XmusicPlaybackService
import cn.toside.music.mobile.player.XmusicPlayerController
import cn.toside.music.mobile.player.XmusicPlayerEvent
import cn.toside.music.mobile.player.XmusicPlayerEventBus
import cn.toside.music.mobile.player.cache.PlayerMediaCache
import cn.toside.music.mobile.player.session.NowPlayingTrackMetadata
import cn.toside.music.mobile.storage.XmusicStorageEngine
import cn.toside.music.mobile.ui.theme.XmusicColorEngine
import cn.toside.music.mobile.ui.theme.XmusicThemeSeeds
import cn.toside.music.mobile.widget.XmusicWidgetUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

enum class PlayMode {
  LIST_LOOP,
  RANDOM,
  LIST,
  SINGLE_LOOP,
}

@Immutable
data class PlaybackProgressState(
  val positionSec: Double = 0.0,
  val durationSec: Double = 0.0,
  val bufferedSec: Double = 0.0,
)

@Immutable
data class PlaybackUiState(
  val queue: List<MusicTrack> = emptyList(),
  val currentIndex: Int = -1,
  val currentTrack: MusicTrack? = null,
  val playMode: PlayMode = PlayMode.LIST_LOOP,
  val isPlaying: Boolean = false,
  val isBuffering: Boolean = false,
  val isLoadingUrl: Boolean = false,
  val isSwitchingQuality: Boolean = false,
  val activeQuality: String? = null,
  val resolvedSource: String? = null,
  val statusHint: String? = null,
  val errorMessage: String? = null,
  val audioFormat: AudioFormatSnapshot? = null,
  val lyrics: List<LyricLine> = emptyList(),
  val lyricOffsetMs: Int = 0,
  val romaLyrics: Map<Int, String> = emptyMap(),
  val activeLyricIndex: Int = -1,
  val coverSeedColor: Color? = null,
  val coverPaletteColors: List<Color>? = null,
  val sleepTimerRemainingSec: Int? = null,
  val sleepTimerTotalMinutes: Int? = null,
  val sleepTimerWaitTrackEnd: Boolean = false,
)

@OptIn(UnstableApi::class)
class PlaybackManager(
  context: Context,
  private val scope: CoroutineScope,
  private val storageEngine: XmusicStorageEngine,
  private val settingsRepository: SettingsRepository,
  private val userApiRepository: UserApiRepository,
  private val playlistRepository: PlaylistRepository,
  private val musicSdkRegistry: MusicSdkRegistry,
  private val trackDownloadManager: TrackDownloadManager,
  private val listeningStatsRepository: ListeningStatsRepository,
  private val desktopLyricOverlay: DesktopLyricOverlay,
) {
  companion object {
    const val KEY_PLAY_SESSION = "@play_info_v4"
    private const val MAX_PERSISTED_QUEUE = 200
    private const val NEXT_TRACK_PREFETCH_DELAY_MS = 2_500L

    internal fun computeNextQueueIndex(
      queueSize: Int,
      currentIndex: Int,
      playMode: PlayMode,
      fromTrackEnd: Boolean,
      plannedRandomIndex: Int? = null,
    ): Int? {
      if (queueSize <= 0) return null
      val safeCur = currentIndex.coerceIn(0, queueSize - 1)
      return when (playMode) {
        PlayMode.SINGLE_LOOP -> if (fromTrackEnd) safeCur else (safeCur + 1) % queueSize
        PlayMode.LIST_LOOP -> (safeCur + 1) % queueSize
        PlayMode.LIST -> {
          val candidate = safeCur + 1
          if (candidate >= queueSize) {
            if (fromTrackEnd) null else 0
          } else {
            candidate
          }
        }
        PlayMode.RANDOM -> {
          if (queueSize <= 1) {
            0
          } else if (plannedRandomIndex != null && plannedRandomIndex in 0 until queueSize && plannedRandomIndex != safeCur) {
            plannedRandomIndex
          } else {
            var r = (0 until queueSize).random()
            if (r == safeCur) r = (r + 1) % queueSize
            r
          }
        }
      }
    }

    internal data class SavedPlaySession(
      val queue: List<MusicTrack>,
      val currentIndex: Int,
      val playMode: PlayMode,
      val positionSec: Double,
      val durationSec: Double,
      val activeQuality: String?,
      val resolvedSource: String?,
    )

    internal fun serializePlaySession(session: SavedPlaySession): String {
      val total = session.queue.size
      val safeIdx = session.currentIndex.coerceIn(0, (total - 1).coerceAtLeast(0))
      val start = if (total <= MAX_PERSISTED_QUEUE) {
        0
      } else {
        (safeIdx - MAX_PERSISTED_QUEUE / 2).coerceIn(0, total - MAX_PERSISTED_QUEUE)
      }
      val end = (start + MAX_PERSISTED_QUEUE).coerceAtMost(total)
      val window = session.queue.subList(start, end)
      val relIdx = (safeIdx - start).coerceIn(0, (window.size - 1).coerceAtLeast(0))
      val arr = JSONArray()
      for (t in window) {
        arr.put(t.toStorageJson())
      }
      return JSONObject().apply {
        put("version", 1)
        put("playMode", session.playMode.name)
        put("currentIndex", relIdx)
        put("positionSec", session.positionSec.coerceAtLeast(0.0))
        put("durationSec", session.durationSec.coerceAtLeast(0.0))
        if (!session.activeQuality.isNullOrBlank()) put("activeQuality", session.activeQuality)
        if (!session.resolvedSource.isNullOrBlank()) put("resolvedSource", session.resolvedSource)
        put("queue", arr)
      }.toString()
    }

    internal fun parsePlaySession(rawJson: String?): SavedPlaySession? {
      if (rawJson.isNullOrBlank()) return null
      val obj = try {
        JSONObject(rawJson)
      } catch (_: Exception) {
        return null
      }
      val arr = obj.optJSONArray("queue") ?: return null
      val queue = ArrayList<MusicTrack>(arr.length())
      for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        MusicTrack.fromStorageJson(item)?.let(queue::add)
      }
      if (queue.isEmpty()) return null
      val idx = obj.optInt("currentIndex", 0).coerceIn(0, queue.lastIndex)
      val mode = runCatching { PlayMode.valueOf(obj.optString("playMode", PlayMode.LIST_LOOP.name)) }
        .getOrDefault(PlayMode.LIST_LOOP)
      val pos = obj.optDouble("positionSec", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
      val dur = obj.optDouble("durationSec", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
      val qual = obj.optString("activeQuality", "").takeIf { it.isNotBlank() }
      val src = obj.optString("resolvedSource", "").takeIf { it.isNotBlank() }
      return SavedPlaySession(
        queue = queue,
        currentIndex = idx,
        playMode = mode,
        positionSec = pos,
        durationSec = dur,
        activeQuality = qual,
        resolvedSource = src,
      )
    }
  }

  private val appContext = context.applicationContext

  private val _state = MutableStateFlow(PlaybackUiState())
  val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

  private val _progress = MutableStateFlow(PlaybackProgressState())
  val progress: StateFlow<PlaybackProgressState> = _progress.asStateFlow()

  private var binder: XmusicPlaybackService.LocalBinder? = null
  private var controllerDeferred = CompletableDeferred<XmusicPlayerController>()
  private val initialSessionRestoreDone = CompletableDeferred<Unit>()
  private var retriedRefreshForTrackId: String? = null
  private var lastWidgetLyric: String? = null
  private var lastStatsRecordedTrackId: String? = null
  private var statsAccumulatedMs: Long = 0L
  private var lastStatsTickMs: Long = 0L
  private var lastThemeAccentKey: Pair<String, Boolean>? = null
  private var lastAppliedCacheMb: Int? = null
  private var lastSyncedFavState: Pair<String, Boolean>? = null
  private val sessionWriteLock = Any()
  private val snapshotSeq = AtomicLong(0L)
  private var lastWrittenSnapshotSeq: Long = 0L
  @Volatile
  private var pendingRestoreTrackId: String? = null
  @Volatile
  private var pendingRestorePositionSec: Double = 0.0
  private var lastPersistedPositionSec: Double = -1.0
  private var lastPersistAtMs: Long = 0L

  private data class PreparedNextTrack(
    val index: Int,
    val track: MusicTrack,
    val effectiveTrack: MusicTrack,
    val resolved: ResolvedMusicUrl,
    val isLocal: Boolean,
  )

  private var playJob: Job? = null
  private var prefetchJob: Job? = null
  private var lyricJob: Job? = null
  private var paletteJob: Job? = null
  private var pollJob: Job? = null
  private var sleepTimerJob: Job? = null
  private var plannedRandomNextIndex: Int? = null
  @Volatile
  private var preparedNextTrack: PreparedNextTrack? = null

  private val serviceConnection = object : ServiceConnection {
    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
      val localBinder = service as? XmusicPlaybackService.LocalBinder ?: return
      binder = localBinder
      val ctrl = localBinder.controller
      val currentSettings = settingsRepository.settings.value
      val cacheMb = currentSettings.cacheMaxSizeMb.coerceIn(0, 65_536)
      lastAppliedCacheMb = cacheMb
      if (!ctrl.hasPlayer()) {
        ctrl.setupPlayer(
          maxCacheSizeKb = cacheMb.toLong() * 1024L,
          maxBufferSec = 300.0,
          handleAudioFocus = true,
          audioOffload = false,
        )
      } else {
        PlaybackRecoveryStore.saveCacheSizeKb(appContext, cacheMb.toLong() * 1024L)
        scope.launch(Dispatchers.IO) {
          PlayerMediaCache.updateMaxCacheSize(appContext, cacheMb.toLong() * 1024L * 1024L)
        }
      }
      ctrl.setAudioTransitionConfig(
        softPlayPause = currentSettings.softPlayPause,
        crossfadeMs = currentSettings.crossfadeDurationSec * 1000,
      )
      if (!controllerDeferred.isCompleted) {
        controllerDeferred.complete(ctrl)
      }
    }

    override fun onServiceDisconnected(name: ComponentName?) {
      binder = null
      controllerDeferred = CompletableDeferred()
    }
  }

  init {
    XmusicPlayerEventBus.attachNativeListener()
    bindPlaybackService()
    scope.launch {
      XmusicPlayerEventBus.events.collect { event ->
        handlePlayerEvent(event)
      }
    }
    scope.launch {
      settingsRepository.settings.collect { s ->
        val cacheMb = s.cacheMaxSizeMb.coerceIn(0, 65_536)
        if (lastAppliedCacheMb != null && lastAppliedCacheMb != cacheMb) {
          PlaybackRecoveryStore.saveCacheSizeKb(appContext, cacheMb.toLong() * 1024L)
          scope.launch(Dispatchers.IO) {
            PlayerMediaCache.updateMaxCacheSize(appContext, cacheMb.toLong() * 1024L * 1024L)
          }
        }
        lastAppliedCacheMb = cacheMb
        binder?.controller?.setAudioTransitionConfig(
          softPlayPause = s.softPlayPause,
          crossfadeMs = s.crossfadeDurationSec * 1000,
        )
        syncDesktopLyricOverlay()
        val accentKey = s.themeSeedId to s.dynamicCoverColor
        if (lastThemeAccentKey != null && lastThemeAccentKey != accentKey) {
          syncWidgetState(partialOnly = false)
        }
        lastThemeAccentKey = accentKey
      }
    }
    scope.launch {
      playlistRepository.favoriteIds.collect { favIds ->
        val cur = _state.value.currentTrack ?: return@collect
        val favState = cur.id to (cur.id in favIds)
        if (favState != lastSyncedFavState) {
          lastSyncedFavState = favState
          withContext(Dispatchers.Main) {
            binder?.controller?.setFavoriteState(favState.second)
          }
          syncWidgetState(partialOnly = false)
        }
      }
    }
    restoreLastPlaybackSession()
  }

  private fun buildMediaCacheKey(effectiveTrack: MusicTrack, actualQuality: String): String {
    val apiId = userApiRepository.currentActiveApiId.takeIf { it.isNotBlank() } ?: "default"
    return "${apiId}_${effectiveTrack.id}_${actualQuality}"
  }

  private fun restoreLastPlaybackSession() {
    scope.launch(storageEngine.ioWriteDispatcher) {
      try {
        val session = parsePlaySession(runCatching { storageEngine.getItem(KEY_PLAY_SESSION) }.getOrNull()) ?: return@launch
        if (_state.value.currentTrack != null) return@launch
        val track = session.queue.getOrNull(session.currentIndex) ?: return@launch
        val effectiveDur = session.durationSec.takeIf { it > 0.0 } ?: track.durationSec
        val saveEnabled = settingsRepository.settings.value.savePlayTime
        val restoredPos = if (saveEnabled && session.positionSec > 0.0 && (effectiveDur <= 5.0 || session.positionSec < effectiveDur - 2.0)) {
          session.positionSec
        } else {
          0.0
        }
        pendingRestoreTrackId = track.id
        pendingRestorePositionSec = restoredPos
        lastPersistedPositionSec = restoredPos
        var applied = false
        _state.update { cur ->
          if (cur.currentTrack != null) {
            cur
          } else {
            applied = true
            cur.copy(
              queue = session.queue,
              currentIndex = session.currentIndex,
              currentTrack = track,
              playMode = session.playMode,
              isPlaying = false,
              isBuffering = false,
              isLoadingUrl = false,
              activeQuality = session.activeQuality,
              resolvedSource = session.resolvedSource ?: track.source,
            )
          }
        }
        if (!applied || _state.value.currentTrack?.id != track.id) return@launch
        _progress.value = PlaybackProgressState(
          positionSec = restoredPos,
          durationSec = effectiveDur,
          bufferedSec = 0.0,
        )
        syncWidgetState(partialOnly = false)
        lyricJob = scope.launch(Dispatchers.IO) { loadLyricsForTrack(track) }
        paletteJob = scope.launch(Dispatchers.IO) { loadCoverPaletteForTrack(track) }
      } finally {
        initialSessionRestoreDone.complete(Unit)
      }
    }
  }

  fun persistPlaybackSnapshot(
    sync: Boolean = false,
    forcePositionSec: Double? = null,
  ) {
    val st = _state.value
    val prog = _progress.value
    val track = st.currentTrack ?: return
    if (st.currentIndex !in st.queue.indices) return
    val livePos = forcePositionSec ?: prog.positionSec
    val posToSave = if (settingsRepository.settings.value.savePlayTime) livePos.coerceAtLeast(0.0) else 0.0
    val session = SavedPlaySession(
      queue = st.queue,
      currentIndex = st.currentIndex,
      playMode = st.playMode,
      positionSec = posToSave,
      durationSec = prog.durationSec.takeIf { it > 0.0 } ?: track.durationSec,
      activeQuality = st.activeQuality,
      resolvedSource = st.resolvedSource,
    )
    lastPersistedPositionSec = posToSave
    lastPersistAtMs = System.currentTimeMillis()
    val seq = snapshotSeq.incrementAndGet()
    if (sync) {
      val payload = serializePlaySession(session)
      synchronized(sessionWriteLock) {
        if (seq >= lastWrittenSnapshotSeq) {
          runCatching { storageEngine.setItem(KEY_PLAY_SESSION, payload) }
          lastWrittenSnapshotSeq = seq
        }
      }
    } else {
      scope.launch(storageEngine.ioWriteDispatcher) {
        val payload = serializePlaySession(session)
        synchronized(sessionWriteLock) {
          if (seq >= lastWrittenSnapshotSeq) {
            runCatching { storageEngine.setItem(KEY_PLAY_SESSION, payload) }
            lastWrittenSnapshotSeq = seq
          }
        }
      }
    }
  }

  private fun bindPlaybackService() {
    val intent = Intent(appContext, XmusicPlaybackService::class.java)
    appContext.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
  }

  private suspend fun awaitController(): XmusicPlayerController {
    binder?.let { return it.controller }
    bindPlaybackService()
    return withTimeout(5_000L) { controllerDeferred.await() }
  }

  fun playTrack(track: MusicTrack, queue: List<MusicTrack> = listOf(track)) {
    val normalizedQueue = if (queue.any { it.id == track.id }) queue else listOf(track) + queue
    val idx = normalizedQueue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
    playAtIndex(normalizedQueue, idx, forceRefreshUrl = false)
  }

  fun playFromQueueIndex(index: Int) {
    val q = _state.value.queue
    if (index !in q.indices) return
    playAtIndex(q, index, forceRefreshUrl = false)
  }

  fun enqueueNext(track: MusicTrack) {
    val s = _state.value
    if (s.queue.isEmpty() || s.currentTrack == null) {
      playTrack(track, listOf(track))
      return
    }
    if (s.currentTrack.id == track.id) return
    val currentId = s.currentTrack.id
    val filtered = s.queue.filterNot { it.id == track.id }.toMutableList()
    val curIdx = filtered.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
    val insertIdx = (curIdx + 1).coerceAtMost(filtered.size)
    filtered.add(insertIdx, track)
    plannedRandomNextIndex = null
    _state.update { it.copy(queue = filtered, currentIndex = curIdx) }
    scheduleNextTrackPrefetch()
  }

  fun switchTrackSource(originalTrack: MusicTrack, targetTrack: MusicTrack) {
    val s = _state.value
    val cur = s.currentTrack
    if (cur != null && cur.id == originalTrack.id && s.currentIndex in s.queue.indices) {
      val updatedQueue = s.queue.toMutableList()
      updatedQueue[s.currentIndex] = targetTrack
      playAtIndex(updatedQueue, s.currentIndex, forceRefreshUrl = true)
    } else {
      playTrack(targetTrack, listOf(targetTrack))
    }
  }

  fun switchPlayQuality(targetQuality: String) {
    settingsRepository.update { it.copy(playQuality = targetQuality) }
    val st = _state.value
    val track = st.currentTrack ?: return
    if (track.isLocal || resolveLocalPlayableUri(track) != null) return

    playJob?.cancel()
    _state.update { it.copy(isSwitchingQuality = true) }
    playJob = scope.launch {
      try {
        val ctrl = awaitController()
        val (resolved, effectiveTrack) = resolveWithCrossSourceFallback(
          track = track,
          preferredQuality = targetQuality,
          forceRefresh = true,
        )
        if (_state.value.currentTrack?.id != track.id) return@launch
        if (resolved.actualQuality == _state.value.activeQuality && effectiveTrack.source == _state.value.resolvedSource) {
          _state.update { it.copy(isSwitchingQuality = false) }
          return@launch
        }
        val cacheKey = buildMediaCacheKey(effectiveTrack, resolved.actualQuality)
        PlayerMediaCache.removeResource(cacheKey)
        withContext(Dispatchers.Main) {
          if (_state.value.currentTrack?.id != track.id) return@withContext
          val resumePosSec = ctrl.getPositionSec().takeIf { it > 0.0 } ?: _progress.value.positionSec
          val wasPlaying = _state.value.isPlaying
          ctrl.loadTrack(
            url = resolved.url,
            userAgent = null,
            headers = null,
            cacheKey = cacheKey,
            durationSec = track.durationSec,
            startTimeSec = resumePosSec.coerceAtLeast(0.0),
            autoPlay = wasPlaying,
            trackId = track.id,
          )
          _state.update {
            it.copy(
              isSwitchingQuality = false,
              activeQuality = resolved.actualQuality,
              resolvedSource = effectiveTrack.source,
              audioFormat = null,
              errorMessage = null,
            )
          }
        }
        scheduleNextTrackPrefetch()
      } catch (e: TimeoutCancellationException) {
        _state.update {
          it.copy(
            isSwitchingQuality = false,
            errorMessage = e.message ?: "Quality switch timeout",
          )
        }
      } catch (ce: CancellationException) {
        _state.update { it.copy(isSwitchingQuality = false) }
        throw ce
      } catch (_: Exception) {
        _state.update { it.copy(isSwitchingQuality = false) }
      }
    }
  }

  fun startSleepTimer(minutes: Int, waitTrackEnd: Boolean = false) {
    val clampedMin = minutes.coerceIn(1, 240)
    val totalSec = clampedMin * 60
    sleepTimerJob?.cancel()
    _state.update {
      it.copy(
        sleepTimerRemainingSec = totalSec,
        sleepTimerTotalMinutes = clampedMin,
        sleepTimerWaitTrackEnd = waitTrackEnd,
      )
    }
    sleepTimerJob = scope.launch {
      var left = totalSec
      while (left > 0 && isActive) {
        delay(1_000L)
        left--
        _state.update { it.copy(sleepTimerRemainingSec = left) }
      }
      if (!isActive) return@launch
      val st = _state.value
      if (st.sleepTimerWaitTrackEnd && st.isPlaying) {
        // Hold at 0s until playback-track-ended arrives; clear gapless next track so ExoPlayer stops at EOF
        cancelNextTrackPrefetchAndClearQueue()
        return@launch
      }
      _state.update {
        it.copy(sleepTimerRemainingSec = null, sleepTimerTotalMinutes = null, sleepTimerWaitTrackEnd = false)
      }
      withContext(Dispatchers.Main) {
        binder?.controller?.pause()
      }
    }
  }

  fun setSleepTimerWaitTrackEnd(wait: Boolean) {
    _state.update { it.copy(sleepTimerWaitTrackEnd = wait) }
    if (wait && _state.value.sleepTimerRemainingSec == 0) {
      cancelNextTrackPrefetchAndClearQueue()
    }
  }

  fun cancelSleepTimer() {
    sleepTimerJob?.cancel()
    sleepTimerJob = null
    _state.update {
      it.copy(sleepTimerRemainingSec = null, sleepTimerTotalMinutes = null, sleepTimerWaitTrackEnd = false)
    }
  }

  private fun playAtIndex(
    queue: List<MusicTrack>,
    index: Int,
    forceRefreshUrl: Boolean,
    startTimeSec: Double = 0.0,
  ) {
    val track = queue.getOrNull(index) ?: return
    val initialPos = startTimeSec.coerceAtLeast(0.0)
    pendingRestoreTrackId = null
    pendingRestorePositionSec = 0.0
    plannedRandomNextIndex = null
    cancelNextTrackPrefetchAndClearQueue()
    playJob?.cancel()
    lyricJob?.cancel()
    paletteJob?.cancel()
    if (!forceRefreshUrl) {
      retriedRefreshForTrackId = null
    }
    playlistRepository.recordPlayedTrack(track)
    lastWidgetLyric = ""

    _state.update {
      it.copy(
        queue = queue,
        currentIndex = index,
        currentTrack = track,
        isLoadingUrl = true,
        isSwitchingQuality = false,
        activeQuality = null,
        resolvedSource = track.source,
        statusHint = null,
        errorMessage = null,
        audioFormat = null,
        lyrics = emptyList(),
        lyricOffsetMs = 0,
        romaLyrics = emptyMap(),
        activeLyricIndex = -1,
        coverSeedColor = null,
        coverPaletteColors = null,
      )
    }
    _progress.value = PlaybackProgressState(
      positionSec = initialPos,
      durationSec = track.durationSec,
      bufferedSec = 0.0,
    )
    persistPlaybackSnapshot(sync = false, forcePositionSec = initialPos)

    lyricJob = scope.launch(Dispatchers.IO) {
      loadLyricsForTrack(track)
    }
    paletteJob = scope.launch(Dispatchers.IO) {
      loadCoverPaletteForTrack(track)
    }

    playJob = scope.launch {
      try {
        val ctrl = awaitController()
        val preferredQuality = settingsRepository.settings.value.playQuality
        val localPlayable = resolveLocalPlayableUri(track)
        var recoveryCacheKeyOverride: String? = null
        val (resolved, effectiveTrack) = if (localPlayable != null) {
          ResolvedMusicUrl(
            url = localPlayable,
            actualQuality = track.localExt?.uppercase(Locale.ROOT)?.ifBlank { null } ?: "LOCAL",
          ) to track.copy(source = if (track.source == "local") "local" else track.source)
        } else {
          try {
            resolveWithCrossSourceFallback(
              track = track,
              preferredQuality = preferredQuality,
              forceRefresh = forceRefreshUrl,
            )
          } catch (resolveErr: Exception) {
            if (resolveErr is CancellationException && resolveErr !is TimeoutCancellationException) throw resolveErr
            val rec = if (!forceRefreshUrl) PlaybackRecoveryStore.load(appContext) else null
            if (rec != null && rec.trackId == track.id && PlaybackRecoveryStore.canResumeNatively(appContext, rec)) {
              recoveryCacheKeyOverride = rec.cacheKey
              ResolvedMusicUrl(
                url = rec.url,
                actualQuality = _state.value.activeQuality ?: preferredQuality,
              ) to track
            } else {
              throw resolveErr
            }
          }
        }
        val artUrl = track.img?.takeIf { it.isNotBlank() }
          ?: effectiveTrack.img?.takeIf { it.isNotBlank() }
          ?: _state.value.currentTrack?.takeIf { it.id == track.id }?.img?.takeIf { it.isNotBlank() }
        val mediaCacheKey = when {
          localPlayable != null -> null
          recoveryCacheKeyOverride != null -> recoveryCacheKeyOverride
          else -> buildMediaCacheKey(effectiveTrack, resolved.actualQuality)
        }
        if (forceRefreshUrl && !mediaCacheKey.isNullOrBlank()) {
          PlayerMediaCache.removeResource(mediaCacheKey)
        }

        withContext(Dispatchers.Main) {
          if (_state.value.currentTrack?.id != track.id) return@withContext
          ctrl.loadTrack(
            url = resolved.url,
            userAgent = null,
            headers = null,
            cacheKey = mediaCacheKey,
            durationSec = track.durationSec,
            startTimeSec = initialPos,
            autoPlay = true,
            trackId = track.id,
          )
          ctrl.updateMetadata(
            meta = NowPlayingTrackMetadata(
              title = track.name,
              artist = track.singer,
              album = track.albumName.takeIf { it.isNotBlank() },
              artwork = artUrl,
              durationMs = (track.durationSec * 1000.0).toLong(),
              lyric = null,
            ),
            isPlayingOverride = true,
          )
          ctrl.setFavoriteState(playlistRepository.isFavorite(track.id))
          if (!forceRefreshUrl || lastStatsRecordedTrackId != track.id) {
            lastStatsRecordedTrackId = track.id
            listeningStatsRepository.recordTrackPlayStarted(track)
          }
          _state.update {
            val updatedTrack = if (it.currentTrack?.id == track.id && it.currentTrack.img.isNullOrBlank() && !artUrl.isNullOrBlank()) {
              it.currentTrack.copy(img = artUrl)
            } else {
              it.currentTrack
            }
            it.copy(
              currentTrack = updatedTrack,
              isLoadingUrl = false,
              activeQuality = resolved.actualQuality,
              resolvedSource = if (localPlayable != null && track.isLocal) "local" else effectiveTrack.source,
              statusHint = if (localPlayable == null && effectiveTrack.source != track.source) "${track.source} -> ${effectiveTrack.source}" else null,
              errorMessage = null,
            )
          }
          syncWidgetState(partialOnly = false)
        }
        scheduleNextTrackPrefetch()
        if (track.img.isNullOrBlank() && !artUrl.isNullOrBlank()) {
          scope.launch(Dispatchers.IO) {
            loadCoverPaletteForTrack(track.copy(img = artUrl))
          }
        }
      } catch (e: TimeoutCancellationException) {
        if (_state.value.currentTrack?.id == track.id) {
          _state.update {
            it.copy(
              isLoadingUrl = false,
              isSwitchingQuality = false,
              isPlaying = false,
              isBuffering = false,
              errorMessage = e.message ?: "Playback timeout",
            )
          }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        if (_state.value.currentTrack?.id == track.id) {
          _state.update {
            it.copy(
              isLoadingUrl = false,
              isSwitchingQuality = false,
              isPlaying = false,
              isBuffering = false,
              errorMessage = e.message ?: "Playback failed",
            )
          }
        }
      }
    }
  }

  private suspend fun resolveWithCrossSourceFallback(
    track: MusicTrack,
    preferredQuality: String,
    forceRefresh: Boolean,
  ): Pair<ResolvedMusicUrl, MusicTrack> {
    val firstError = try {
      val primary = userApiRepository.resolveMusicUrl(
        track = track,
        preferredQuality = preferredQuality,
        forceRefresh = forceRefresh,
      )
      return primary to track
    } catch (e: TimeoutCancellationException) {
      e
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      e
    }

    val status = userApiRepository.status.value
    val allowedOtherSources = if (status is UserApiStatus.Ready) {
      status.sources.filterValues { "musicUrl" in it.actions }.keys.filter { it != track.source }.toSet()
    } else {
      emptySet()
    }
    if (allowedOtherSources.isEmpty()) throw firstError

    val alternatives = try {
      musicSdkRegistry.findOtherSources(track, allowedSources = allowedOtherSources)
    } catch (_: TimeoutCancellationException) {
      emptyList()
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Exception) {
      emptyList()
    }

    for (alt in alternatives) {
      try {
        val altResolved = userApiRepository.resolveMusicUrl(
          track = alt,
          preferredQuality = preferredQuality,
          forceRefresh = forceRefresh,
        )
        return altResolved to alt
      } catch (_: TimeoutCancellationException) {
        // Try next matched source
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
        // Try next matched source
      }
    }
    throw firstError
  }

  private suspend fun loadLyricsForTrack(track: MusicTrack) {
    try {
      if (track.isLocal || trackDownloadManager.findLocalFileForTrack(track) != null) {
        val localLrc = loadLocalOrSiblingLyric(track)
        if (localLrc.isNotBlank()) {
          val (parsed, offsetMs) = parseLyricLines(localLrc, "")
          if (parsed.isNotEmpty() && _state.value.currentTrack?.id == track.id) {
            val activeIdx = findActiveLyricIndex(parsed, (_progress.value.positionSec * 1000.0).toInt() + offsetMs)
            _state.update {
              it.copy(lyrics = parsed, lyricOffsetMs = offsetMs, romaLyrics = emptyMap(), activeLyricIndex = activeIdx)
            }
            return
          }
        }
        if (track.source == "local") {
          val alts = musicSdkRegistry.findOtherSources(track, limit = 10)
          for (alt in alts) {
            val sdk = musicSdkRegistry.get(alt.source) ?: continue
            val info = runCatching { sdk.getLyric(alt) }.getOrNull() ?: continue
            if (info.lyric.isNotBlank()) {
              val (parsed, offsetMs) = parseLyricLines(info.lyric, info.tlyric)
              val romaMap = if (info.rlyric.isNotBlank()) {
                parseLyricLines(info.rlyric, "").first.associate { it.time to it.text }
              } else {
                emptyMap()
              }
              if (_state.value.currentTrack?.id == track.id) {
                val activeIdx = findActiveLyricIndex(parsed, (_progress.value.positionSec * 1000.0).toInt() + offsetMs)
                _state.update {
                  it.copy(lyrics = parsed, lyricOffsetMs = offsetMs, romaLyrics = romaMap, activeLyricIndex = activeIdx)
                }
              }
              return
            }
          }
          return
        }
      }

      val sdk = musicSdkRegistry.get(track.source) ?: return
      val info = sdk.getLyric(track)
      val (parsed, offsetMs) = parseLyricLines(info.lyric, info.tlyric)
      val romaMap = if (info.rlyric.isNotBlank()) {
        parseLyricLines(info.rlyric, "").first.associate { it.time to it.text }
      } else {
        emptyMap()
      }
      if (_state.value.currentTrack?.id == track.id) {
        val activeIdx = findActiveLyricIndex(parsed, (_progress.value.positionSec * 1000.0).toInt() + offsetMs)
        _state.update {
          it.copy(lyrics = parsed, lyricOffsetMs = offsetMs, romaLyrics = romaMap, activeLyricIndex = activeIdx)
        }
      }
    } catch (_: Exception) {
    }
  }

  private fun resolveLocalPlayableUri(track: MusicTrack): String? {
    val rawPath = track.localFilePath
    if (!rawPath.isNullOrBlank()) {
      if (rawPath.startsWith("content://")) return rawPath
      val clean = rawPath.removePrefix("file://")
      val f = File(clean)
      if (f.isFile && f.canRead() && f.length() >= 1024L) {
        return Uri.fromFile(f).toString()
      }
    }
    val downloaded = trackDownloadManager.findLocalFileForTrack(track) ?: return null
    return Uri.fromFile(downloaded).toString()
  }

  private fun loadLocalOrSiblingLyric(track: MusicTrack): String {
    track.localLyric?.takeIf { it.isNotBlank() }?.let { return it }
    val path = track.localFilePath ?: trackDownloadManager.findLocalFileForTrack(track)?.absolutePath ?: return ""
    if (path.startsWith("content://")) {
      return LocalAudioTagEditor.readMetadata(appContext, path).lyric
    }
    val file = File(path.removePrefix("file://"))
    if (file.isFile) {
      LocalAudioTagEditor.readEmbeddedTagsFromFile(file)?.lyric?.takeIf { it.isNotBlank() }?.let { return it }
      val lrcFile = File(file.parentFile, "${file.nameWithoutExtension}.lrc")
      if (lrcFile.isFile && lrcFile.canRead() && lrcFile.length() <= 512_000L) {
        return runCatching { lrcFile.readText() }.getOrDefault("")
      }
    }
    return ""
  }

  private suspend fun loadCoverPaletteForTrack(track: MusicTrack) {
    var img = track.img
    if (img.isNullOrBlank()) {
      if (track.source == "local" && !track.localFilePath.isNullOrBlank()) {
        val embedded = LocalAudioTagEditor.readEmbeddedArtwork(appContext, track.localFilePath)
        if (embedded != null && embedded.isNotEmpty()) {
          val coverDir = File(appContext.cacheDir, "local_covers").apply { mkdirs() }
          val coverFile = File(coverDir, "${track.id}.jpg")
          runCatching {
            FileOutputStream(coverFile).use { it.write(embedded) }
            img = Uri.fromFile(coverFile).toString()
          }
        }
      } else {
        img = try {
          musicSdkRegistry.get(track.source)?.getPicUrl(track)
        } catch (_: Exception) {
          null
        }
      }
      if (!img.isNullOrBlank() && _state.value.currentTrack?.id == track.id) {
        val resolvedImg = img
        if (!resolvedImg.isNullOrBlank()) {
          playlistRepository.updateTrackCover(track.id, resolvedImg)
        }
        _state.update { state ->
          if (state.currentTrack?.id == track.id && state.currentTrack.img.isNullOrBlank()) {
            val updatedCur = state.currentTrack.copy(img = img)
            val updatedQueue = state.queue.map { qItem ->
              if (qItem.id == track.id && qItem.img.isNullOrBlank()) qItem.copy(img = img) else qItem
            }
            state.copy(currentTrack = updatedCur, queue = updatedQueue)
          } else {
            state
          }
        }
        scope.launch(Dispatchers.Main) {
          val cur = _state.value.currentTrack ?: return@launch
          if (cur.id == track.id) {
            binder?.controller?.updateMetadata(
              meta = NowPlayingTrackMetadata(
                title = cur.name,
                artist = cur.singer,
                album = cur.albumName.takeIf { it.isNotBlank() },
                artwork = img,
                durationMs = (cur.durationSec * 1000.0).toLong(),
                lyric = null,
              ),
              isPlayingOverride = _state.value.isPlaying,
            )
          }
        }
      }
    }
    if (img.isNullOrBlank()) {
      _state.update { it.copy(coverSeedColor = null, coverPaletteColors = null) }
      syncWidgetState(partialOnly = false)
      return
    }
    try {
      val result = CoverArtworkRepository.extractCoverPalette(appContext, img)
      if (_state.value.currentTrack?.id != track.id) return
      if (result.isNeutral || result.seedRgb == null || result.colors.isEmpty()) {
        _state.update { it.copy(coverSeedColor = null, coverPaletteColors = null) }
      } else {
        val seed = XmusicColorEngine.parseColor(result.seedRgb)
        val colors = result.colors.map { XmusicColorEngine.parseColor(it, seed) }
        _state.update { it.copy(coverSeedColor = seed, coverPaletteColors = colors) }
      }
      syncWidgetState(partialOnly = false)
    } catch (_: Exception) {
    }
  }

  private fun parseLyricLines(lrc: String, tlyric: String): Pair<List<LyricLine>, Int> {
    var result: List<LyricLine> = emptyList()
    val parser = object : LyricPlayer() {
      override fun onSetLyric(lines: List<LyricLine>) {
        result = lines
      }
    }
    val ext = if (tlyric.isNotBlank()) listOf(tlyric) else emptyList()
    parser.setLyric(lrc, ext)
    return result to parser.tagOffsetMs
  }

  fun togglePlayPause() {
    val current = _state.value
    val track = current.currentTrack ?: return
    if (pendingRestoreTrackId == track.id && !current.isPlaying) {
      playAtIndex(current.queue, current.currentIndex, forceRefreshUrl = false, startTimeSec = pendingRestorePositionSec)
      return
    }
    if (current.errorMessage != null && !current.isPlaying) {
      playAtIndex(current.queue, current.currentIndex, forceRefreshUrl = true)
      return
    }
    scope.launch(Dispatchers.Main) {
      val ctrl = binder?.controller ?: try {
        awaitController()
      } catch (_: TimeoutCancellationException) {
        null
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
        null
      } ?: return@launch
      if (current.isPlaying) {
        ctrl.pause()
        persistPlaybackSnapshot(sync = false)
      } else if (!ctrl.hasActiveTrack()) {
        val prog = _progress.value
        val resumePos = prog.positionSec.takeIf {
          it > 0.0 && (prog.durationSec <= 5.0 || it < prog.durationSec - 2.0)
        } ?: 0.0
        playAtIndex(current.queue, current.currentIndex, forceRefreshUrl = false, startTimeSec = resumePos)
      } else {
        ctrl.play()
      }
    }
  }

  fun playNext(fromTrackEnd: Boolean = false) {
    val s = _state.value
    if (s.queue.isEmpty()) return
    val nextIdx = computeNextQueueIndex(
      queueSize = s.queue.size,
      currentIndex = s.currentIndex,
      playMode = s.playMode,
      fromTrackEnd = fromTrackEnd,
      plannedRandomIndex = plannedRandomNextIndex,
    ) ?: return
    plannedRandomNextIndex = null
    playAtIndex(s.queue, nextIdx, forceRefreshUrl = false)
  }

  private fun cancelNextTrackPrefetchAndClearQueue() {
    prefetchJob?.cancel()
    prefetchJob = null
    preparedNextTrack = null
    PlayerMediaCache.cancelNextTrackPrefetch()
    scope.launch(Dispatchers.Main) {
      binder?.controller?.clearNextTrack()
    }
  }

  private fun scheduleNextTrackPrefetch() {
    prefetchJob?.cancel()
    prefetchJob = null
    preparedNextTrack = null
    PlayerMediaCache.cancelNextTrackPrefetch()
    scope.launch(Dispatchers.Main) { binder?.controller?.clearNextTrack() }

    val st = _state.value
    val anchorTrack = st.currentTrack
    if (anchorTrack == null || st.queue.isEmpty() || (st.sleepTimerWaitTrackEnd && st.sleepTimerRemainingSec == 0)) {
      return
    }
    if (st.playMode == PlayMode.SINGLE_LOOP) {
      // Single-loop replays the current track from SimpleCache on playback-track-ended
      return
    }
    if (st.playMode == PlayMode.RANDOM) {
      val currentPlanned = plannedRandomNextIndex
      if (currentPlanned == null || currentPlanned !in st.queue.indices || currentPlanned == st.currentIndex) {
        plannedRandomNextIndex = computeNextQueueIndex(
          queueSize = st.queue.size,
          currentIndex = st.currentIndex,
          playMode = PlayMode.RANDOM,
          fromTrackEnd = true,
          plannedRandomIndex = null,
        )
      }
    } else {
      plannedRandomNextIndex = null
    }

    val nextIdx = computeNextQueueIndex(
      queueSize = st.queue.size,
      currentIndex = st.currentIndex,
      playMode = st.playMode,
      fromTrackEnd = true,
      plannedRandomIndex = plannedRandomNextIndex,
    )
    if (nextIdx == null) {
      scope.launch(Dispatchers.Main) { binder?.controller?.clearNextTrack() }
      return
    }
    val nextTrack = st.queue.getOrNull(nextIdx) ?: return
    if (nextTrack.id == anchorTrack.id) {
      scope.launch(Dispatchers.Main) { binder?.controller?.clearNextTrack() }
      return
    }

    val anchorTrackId = anchorTrack.id
    prefetchJob = scope.launch(Dispatchers.IO) {
      try {
        delay(NEXT_TRACK_PREFETCH_DELAY_MS)
        if (_state.value.currentTrack?.id != anchorTrackId) return@launch
        val preferredQuality = settingsRepository.settings.value.playQuality
        val localPlayable = resolveLocalPlayableUri(nextTrack)
        val (resolved, effectiveTrack) = if (localPlayable != null) {
          ResolvedMusicUrl(
            url = localPlayable,
            actualQuality = nextTrack.localExt?.uppercase(Locale.ROOT)?.ifBlank { null } ?: "LOCAL",
          ) to nextTrack.copy(source = if (nextTrack.source == "local") "local" else nextTrack.source)
        } else {
          resolveWithCrossSourceFallback(
            track = nextTrack,
            preferredQuality = preferredQuality,
            forceRefresh = false,
          )
        }
        if (_state.value.currentTrack?.id != anchorTrackId) return@launch
        val cacheKey = if (localPlayable != null) null else buildMediaCacheKey(effectiveTrack, resolved.actualQuality)
        preparedNextTrack = PreparedNextTrack(
          index = nextIdx,
          track = nextTrack,
          effectiveTrack = effectiveTrack,
          resolved = resolved,
          isLocal = localPlayable != null,
        )
        if (localPlayable == null) {
          PlayerMediaCache.prefetchNextTrack(
            context = appContext,
            url = resolved.url,
            userAgent = null,
            headers = null,
            cacheKey = cacheKey,
          )
        }
        withContext(Dispatchers.Main) {
          val live = _state.value
          if (live.currentTrack?.id != anchorTrackId) return@withContext
          if (live.sleepTimerWaitTrackEnd && live.sleepTimerRemainingSec == 0) {
            binder?.controller?.clearNextTrack()
            return@withContext
          }
          awaitController().setNextTrack(
            trackId = nextTrack.id,
            url = resolved.url,
            userAgent = null,
            headers = null,
            cacheKey = cacheKey,
            durationSec = nextTrack.durationSec,
          )
        }
      } catch (_: TimeoutCancellationException) {
        // Best-effort background prefetch; never disturb active playback
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
        // Best-effort background prefetch; never disturb active playback
      }
    }
  }

  private fun handleAutoAdvanced(nextTrackId: String) {
    val st = _state.value
    val prepared = preparedNextTrack?.takeIf { it.track.id == nextTrackId }
    val nextIdx = when {
      prepared != null && prepared.index in st.queue.indices && st.queue[prepared.index].id == nextTrackId -> prepared.index
      else -> st.queue.indexOfFirst { it.id == nextTrackId }
    }
    if (nextIdx !in st.queue.indices) return
    val track = st.queue[nextIdx]

    lyricJob?.cancel()
    paletteJob?.cancel()
    prefetchJob?.cancel()
    prefetchJob = null
    preparedNextTrack = null
    plannedRandomNextIndex = null
    retriedRefreshForTrackId = null
    lastWidgetLyric = ""

    playlistRepository.recordPlayedTrack(track)
    lastStatsRecordedTrackId = track.id
    listeningStatsRepository.recordTrackPlayStarted(track)

    val effectiveSource = when {
      prepared == null -> track.source
      prepared.isLocal && track.isLocal -> "local"
      else -> prepared.effectiveTrack.source
    }
    val artUrl = track.img?.takeIf { it.isNotBlank() }
      ?: prepared?.effectiveTrack?.img?.takeIf { it.isNotBlank() }

    _state.update {
      it.copy(
        currentIndex = nextIdx,
        currentTrack = if (track.img.isNullOrBlank() && !artUrl.isNullOrBlank()) track.copy(img = artUrl) else track,
        isLoadingUrl = false,
        isSwitchingQuality = false,
        activeQuality = prepared?.resolved?.actualQuality ?: it.activeQuality,
        resolvedSource = effectiveSource,
        audioFormat = binder?.controller?.getAudioFormat(),
        statusHint = if (prepared != null && !prepared.isLocal && prepared.effectiveTrack.source != track.source) {
          "${track.source} -> ${prepared.effectiveTrack.source}"
        } else null,
        errorMessage = null,
        lyrics = emptyList(),
        lyricOffsetMs = 0,
        romaLyrics = emptyMap(),
        activeLyricIndex = -1,
        coverSeedColor = null,
        coverPaletteColors = null,
      )
    }
    _progress.value = PlaybackProgressState(
      positionSec = 0.0,
      durationSec = track.durationSec,
      bufferedSec = 0.0,
    )

    persistPlaybackSnapshot(sync = false, forcePositionSec = 0.0)
    lyricJob = scope.launch(Dispatchers.IO) { loadLyricsForTrack(track) }
    paletteJob = scope.launch(Dispatchers.IO) {
      loadCoverPaletteForTrack(if (track.img.isNullOrBlank() && !artUrl.isNullOrBlank()) track.copy(img = artUrl) else track)
    }

    scope.launch(Dispatchers.Main) {
      val ctrl = binder?.controller ?: return@launch
      ctrl.updateMetadata(
        meta = NowPlayingTrackMetadata(
          title = track.name,
          artist = track.singer,
          album = track.albumName.takeIf { it.isNotBlank() },
          artwork = artUrl,
          durationMs = (track.durationSec * 1000.0).toLong(),
          lyric = null,
        ),
        isPlayingOverride = true,
      )
      ctrl.setFavoriteState(playlistRepository.isFavorite(track.id))
      syncWidgetState(partialOnly = false)
    }
    scheduleNextTrackPrefetch()
  }

  fun playPrevious() {
    val s = _state.value
    if (s.queue.isEmpty()) return
    val prevIdx = if (s.currentIndex <= 0) s.queue.lastIndex else s.currentIndex - 1
    playAtIndex(s.queue, prevIdx, forceRefreshUrl = false)
  }

  fun seekTo(seconds: Double) {
    val clamped = seconds.coerceAtLeast(0.0)
    val st = _state.value
    val activeIdx = findActiveLyricIndex(st.lyrics, (clamped * 1000.0).toInt() + st.lyricOffsetMs)
    if (pendingRestoreTrackId != null && pendingRestoreTrackId == st.currentTrack?.id) {
      pendingRestorePositionSec = clamped
    }
    _progress.update { it.copy(positionSec = clamped) }
    if (st.activeLyricIndex != activeIdx) {
      _state.update { it.copy(activeLyricIndex = activeIdx) }
    }
    persistPlaybackSnapshot(sync = false, forcePositionSec = clamped)
    scope.launch(Dispatchers.Main) {
      val ctrl = binder?.controller
      if (ctrl != null && ctrl.hasActiveTrack()) {
        ctrl.seekTo(clamped)
      } else if (st.currentTrack != null) {
        pendingRestoreTrackId = st.currentTrack.id
        pendingRestorePositionSec = clamped
      }
    }
  }

  fun cyclePlayMode() {
    var nextMode = PlayMode.LIST_LOOP
    _state.update {
      nextMode = when (it.playMode) {
        PlayMode.LIST_LOOP -> PlayMode.RANDOM
        PlayMode.RANDOM -> PlayMode.LIST
        PlayMode.LIST -> PlayMode.SINGLE_LOOP
        PlayMode.SINGLE_LOOP -> PlayMode.LIST_LOOP
      }
      it.copy(playMode = nextMode)
    }
    plannedRandomNextIndex = null
    persistPlaybackSnapshot(sync = false)
    scheduleNextTrackPrefetch()
  }

  fun toggleCurrentFavorite() {
    val track = _state.value.currentTrack ?: return
    val fav = playlistRepository.toggleFavorite(track)
    scope.launch(Dispatchers.Main) {
      binder?.controller?.setFavoriteState(fav)
    }
    syncWidgetState(partialOnly = false)
  }

  private fun syncWidgetState(
    partialOnly: Boolean,
    forceLyric: String? = null,
  ) {
    val st = _state.value
    val s = settingsRepository.settings.value
    val track = st.currentTrack
    val lyricText = forceLyric ?: st.lyrics.getOrNull(st.activeLyricIndex)?.text.orEmpty()
    val seedArgb = (
      if (s.dynamicCoverColor && st.coverSeedColor != null) {
        st.coverSeedColor
      } else {
        s.customSeedColor?.takeIf { it.isNotBlank() }?.let { XmusicColorEngine.parseColor(it) }
          ?: XmusicThemeSeeds.findById(s.themeSeedId).seed
      }
      ).toArgb()
    val isFav = track?.id?.let { playlistRepository.isFavorite(it) } ?: false
    XmusicWidgetUpdater.saveStateAndRefresh(
      context = appContext,
      title = track?.name ?: "",
      artist = track?.singer ?: "",
      lyric = lyricText,
      isPlaying = st.isPlaying,
      isFavorite = isFav,
      accentColor = seedArgb,
      partialOnly = partialOnly,
    )
  }

  private fun handlePlayerEvent(event: XmusicPlayerEvent) {
    when (event) {
      is XmusicPlayerEvent.StateChanged -> {
        val playing = event.state == PlaybackStateCompat.STATE_PLAYING
        val buffering = event.state == PlaybackStateCompat.STATE_BUFFERING
        _state.update {
          it.copy(
            isPlaying = playing,
            isBuffering = buffering,
            errorMessage = if (playing) null else it.errorMessage,
          )
        }
        syncPolling(playing || buffering)
        if (!playing && !buffering) {
          persistPlaybackSnapshot(sync = false)
        }
        syncDesktopLyricOverlay()
        syncWidgetState(partialOnly = false)
      }
      is XmusicPlayerEvent.AudioFormatChanged -> {
        _state.update { it.copy(audioFormat = event.format) }
      }
      is XmusicPlayerEvent.RemoteSeek -> {
        seekTo(event.positionSec)
      }
      is XmusicPlayerEvent.Error -> {
        val s = _state.value
        val track = s.currentTrack
        if (event.trackId.isNotBlank() && track?.id != event.trackId) {
          return
        }
        if (!event.cacheKey.isNullOrBlank()) {
          PlayerMediaCache.removeResource(event.cacheKey)
        }
        val canAutoRefresh = event.code == "playback-source" &&
          track != null &&
          !track.isLocal &&
          resolveLocalPlayableUri(track) == null &&
          retriedRefreshForTrackId != track.id
        if (canAutoRefresh) {
          retriedRefreshForTrackId = track!!.id
          playAtIndex(s.queue, s.currentIndex, forceRefreshUrl = true)
        } else {
          _state.update {
            it.copy(
              isPlaying = false,
              isBuffering = false,
              isLoadingUrl = false,
              errorMessage = event.message,
            )
          }
          syncPolling(false)
          syncWidgetState(partialOnly = false)
        }
      }
      is XmusicPlayerEvent.Action -> {
        when (event.eventName) {
          "remote-play" -> {
            if (_state.value.currentTrack == null && !initialSessionRestoreDone.isCompleted) {
              scope.launch {
                withTimeoutOrNull(3_000L) { initialSessionRestoreDone.await() }
                handleRemotePlayNow()
              }
            } else {
              handleRemotePlayNow()
            }
          }
          "remote-pause" -> scope.launch(Dispatchers.Main) { binder?.controller?.pause() }
          "remote-stop" -> scope.launch(Dispatchers.Main) { binder?.controller?.stop() }
          "remote-next" -> {
            if (_state.value.queue.isEmpty()) {
              val fallbackList = playlistRepository.favoriteTracks.value.ifEmpty {
                playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_DEFAULT)
              }
              if (fallbackList.isNotEmpty()) playTrack(fallbackList.first(), fallbackList)
            } else {
              playNext(fromTrackEnd = false)
            }
          }
          "remote-previous" -> {
            if (_state.value.queue.isEmpty()) {
              val fallbackList = playlistRepository.favoriteTracks.value.ifEmpty {
                playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_DEFAULT)
              }
              if (fallbackList.isNotEmpty()) playTrack(fallbackList.first(), fallbackList)
            } else {
              playPrevious()
            }
          }
          "remote-toggle-favorite" -> {
            if (_state.value.currentTrack == null && !initialSessionRestoreDone.isCompleted) {
              scope.launch {
                withTimeoutOrNull(3_000L) { initialSessionRestoreDone.await() }
                toggleCurrentFavorite()
              }
            } else {
              toggleCurrentFavorite()
            }
          }
          "playback-track-ended" -> {
            val st = _state.value
            if (st.sleepTimerWaitTrackEnd && st.sleepTimerRemainingSec == 0) {
              cancelSleepTimer()
              scope.launch(Dispatchers.Main) { binder?.controller?.pause() }
            } else {
              playNext(fromTrackEnd = true)
            }
          }
        }
      }
      is XmusicPlayerEvent.RemoteDuck -> Unit
      is XmusicPlayerEvent.AutoAdvanced -> handleAutoAdvanced(event.trackId)
    }
  }

  private fun handleRemotePlayNow() {
    val st = _state.value
    val cur = st.currentTrack
    if (cur == null) {
      val fallbackList = playlistRepository.favoriteTracks.value.ifEmpty {
        playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_DEFAULT)
      }
      if (fallbackList.isNotEmpty()) {
        playTrack(fallbackList.first(), fallbackList)
      } else {
        scope.launch(Dispatchers.Main) { binder?.controller?.stop() }
      }
    } else if (st.errorMessage != null) {
      playAtIndex(st.queue, st.currentIndex, forceRefreshUrl = true)
    } else if (pendingRestoreTrackId == cur.id) {
      playAtIndex(st.queue, st.currentIndex, forceRefreshUrl = false, startTimeSec = pendingRestorePositionSec)
    } else {
      scope.launch(Dispatchers.Main) {
        val ctrl = binder?.controller
        if (ctrl != null && ctrl.hasActiveTrack()) {
          ctrl.play()
        } else {
          val prog = _progress.value
          val resumePos = prog.positionSec.takeIf {
            it > 0.0 && (prog.durationSec <= 5.0 || it < prog.durationSec - 2.0)
          } ?: 0.0
          playAtIndex(st.queue, st.currentIndex, forceRefreshUrl = false, startTimeSec = resumePos)
        }
      }
    }
  }

  private fun syncDesktopLyricOverlay() {
    val s = settingsRepository.settings.value
    val st = _state.value
    val line = st.lyrics.getOrNull(st.activeLyricIndex)
    val accentArgb = (
      if (s.dynamicCoverColor && st.coverSeedColor != null) {
        st.coverSeedColor
      } else {
        s.customSeedColor?.takeIf { it.isNotBlank() }?.let { XmusicColorEngine.parseColor(it) }
          ?: XmusicThemeSeeds.findById(s.themeSeedId).seed
      }
      ).toArgb()
    desktopLyricOverlay.update(
      enabled = s.desktopLyricEnabled && (st.isPlaying || st.isBuffering),
      locked = s.desktopLyricLocked,
      fontSizeSp = s.desktopLyricFontSize,
      primaryLyric = line?.text.orEmpty(),
      translation = if (s.showLyricTranslation) line?.extendedLyrics?.firstOrNull().orEmpty() else "",
      accentArgb = accentArgb,
    )
  }

  private fun syncPolling(active: Boolean) {
    if (!active) {
      pollJob?.cancel()
      pollJob = null
      lastStatsTickMs = 0L
      return
    }
    if (pollJob?.isActive == true) return
    lastStatsTickMs = System.currentTimeMillis()
    pollJob = scope.launch(Dispatchers.Main) {
      while (isActive) {
        val ctrl = binder?.controller
        if (ctrl != null) {
          val nowMs = System.currentTimeMillis()
          val currentTrack = _state.value.currentTrack
          if (_state.value.isPlaying && currentTrack != null && lastStatsTickMs > 0L) {
            val elapsed = (nowMs - lastStatsTickMs).coerceIn(0L, 5000L)
            statsAccumulatedMs += elapsed
            if (statsAccumulatedMs >= 1000L) {
              val wholeSec = statsAccumulatedMs / 1000L
              statsAccumulatedMs %= 1000L
              listeningStatsRepository.recordListeningSeconds(currentTrack, wholeSec.toDouble())
            }
          }
          lastStatsTickMs = nowMs

          val pos = ctrl.getPositionSec()
          val dur = ctrl.getDurationSec().let { if (it > 0.0) it else _progress.value.durationSec }
          val buf = ctrl.getBufferedPositionSec()
          _progress.value = PlaybackProgressState(
            positionSec = pos,
            durationSec = dur,
            bufferedSec = buf,
          )
          val stSnapshot = _state.value
          val lyricsSnapshot = stSnapshot.lyrics
          val idx = findActiveLyricIndex(lyricsSnapshot, (pos * 1000.0).toInt() + stSnapshot.lyricOffsetMs)
          if (stSnapshot.activeLyricIndex != idx) {
            _state.update { it.copy(activeLyricIndex = idx) }
          }
          if (settingsRepository.settings.value.savePlayTime &&
            abs(pos - lastPersistedPositionSec) >= 2.0 &&
            nowMs - lastPersistAtMs >= 2500L
          ) {
            persistPlaybackSnapshot(sync = false, forcePositionSec = pos)
          }
          val activeLyricText = lyricsSnapshot.getOrNull(idx)?.text.orEmpty()
          if (activeLyricText != lastWidgetLyric) {
            lastWidgetLyric = activeLyricText
            syncDesktopLyricOverlay()
            if (settingsRepository.settings.value.showBluetoothLyric && currentTrack != null) {
              ctrl.updateTitles(
                title = currentTrack.name,
                artist = currentTrack.singer,
                album = currentTrack.albumName.takeIf { it.isNotBlank() },
                lyric = activeLyricText.takeIf { it.isNotBlank() },
              )
            }
            if (XmusicWidgetUpdater.hasActiveWidgets(appContext)) {
              syncWidgetState(partialOnly = true, forceLyric = activeLyricText)
            }
          }
        }
        delay(200L)
      }
    }
  }

  private fun findActiveLyricIndex(lines: List<LyricLine>, posMs: Int): Int {
    if (lines.isEmpty() || posMs < 0) return -1
    var lo = 0
    var hi = lines.lastIndex
    var ans = -1
    while (lo <= hi) {
      val mid = (lo + hi) ushr 1
      if (lines[mid].time <= posMs) {
        ans = mid
        lo = mid + 1
      } else {
        hi = mid - 1
      }
    }
    return ans
  }
}
