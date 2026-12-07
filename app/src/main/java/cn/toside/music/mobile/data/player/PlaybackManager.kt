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
import cn.toside.music.mobile.player.XmusicPlaybackService
import cn.toside.music.mobile.player.XmusicPlayerController
import cn.toside.music.mobile.player.XmusicPlayerEvent
import cn.toside.music.mobile.player.XmusicPlayerEventBus
import cn.toside.music.mobile.player.session.NowPlayingTrackMetadata
import cn.toside.music.mobile.ui.theme.XmusicColorEngine
import cn.toside.music.mobile.ui.theme.XmusicThemeSeeds
import cn.toside.music.mobile.widget.XmusicWidgetUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

enum class PlayMode {
  LIST_LOOP,
  RANDOM,
  LIST,
  SINGLE_LOOP,
}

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
  val positionSec: Double = 0.0,
  val durationSec: Double = 0.0,
  val bufferedSec: Double = 0.0,
  val audioFormat: AudioFormatSnapshot? = null,
  val lyrics: List<LyricLine> = emptyList(),
  val romaLyrics: Map<Int, String> = emptyMap(),
  val activeLyricIndex: Int = -1,
  val coverSeedColor: Color? = null,
  val coverPaletteColors: List<Color>? = null,
  val sleepTimerRemainingSec: Int? = null,
  val sleepTimerWaitTrackEnd: Boolean = false,
)

@OptIn(UnstableApi::class)
class PlaybackManager(
  context: Context,
  private val scope: CoroutineScope,
  private val settingsRepository: SettingsRepository,
  private val userApiRepository: UserApiRepository,
  private val playlistRepository: PlaylistRepository,
  private val musicSdkRegistry: MusicSdkRegistry,
  private val trackDownloadManager: TrackDownloadManager,
  private val listeningStatsRepository: ListeningStatsRepository,
  private val desktopLyricOverlay: DesktopLyricOverlay,
) {
  private val appContext = context.applicationContext

  private val _state = MutableStateFlow(PlaybackUiState())
  val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

  private var binder: XmusicPlaybackService.LocalBinder? = null
  private var controllerDeferred = CompletableDeferred<XmusicPlayerController>()
  private var retriedRefreshForTrackId: String? = null
  private var lastWidgetLyric: String? = null
  private var lastStatsRecordedTrackId: String? = null
  private var statsAccumulatedMs: Long = 0L
  private var lastStatsTickMs: Long = 0L
  private var lastThemeAccentKey: Pair<String, Boolean>? = null

  private var playJob: Job? = null
  private var lyricJob: Job? = null
  private var paletteJob: Job? = null
  private var pollJob: Job? = null
  private var sleepTimerJob: Job? = null

  private val serviceConnection = object : ServiceConnection {
    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
      val localBinder = service as? XmusicPlaybackService.LocalBinder ?: return
      binder = localBinder
      val ctrl = localBinder.controller
      val currentSettings = settingsRepository.settings.value
      val cacheMb = currentSettings.cacheMaxSizeMb.coerceIn(0, 65_536)
      ctrl.setupPlayer(
        maxCacheSizeKb = cacheMb.toLong() * 1024L,
        maxBufferSec = 300.0,
        handleAudioFocus = true,
        audioOffload = false,
      )
      ctrl.setAudioTransitionConfig(
        softPlayPause = true,
        crossfadeMs = currentSettings.crossfadeDurationSec * 1000,
      )
      ctrl.setPlayMode(_state.value.playMode.name)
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
        binder?.controller?.setAudioTransitionConfig(
          softPlayPause = true,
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
    _state.update { it.copy(queue = filtered, currentIndex = curIdx) }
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
        val resumePosSec = withContext(Dispatchers.Main) {
          ctrl.getPositionSec().takeIf { it > 0.0 } ?: _state.value.positionSec
        }
        val wasPlaying = _state.value.isPlaying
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
        withContext(Dispatchers.Main) {
          if (_state.value.currentTrack?.id != track.id) return@withContext
          ctrl.loadTrack(
            url = resolved.url,
            userAgent = null,
            headers = null,
            cacheKey = "${effectiveTrack.id}_${resolved.actualQuality}",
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
      } catch (ce: CancellationException) {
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
        // Hold at 0s until playback-track-ended arrives
        return@launch
      }
      _state.update {
        it.copy(sleepTimerRemainingSec = null, sleepTimerWaitTrackEnd = false)
      }
      withContext(Dispatchers.Main) {
        binder?.controller?.pause()
      }
    }
  }

  fun cancelSleepTimer() {
    sleepTimerJob?.cancel()
    sleepTimerJob = null
    _state.update {
      it.copy(sleepTimerRemainingSec = null, sleepTimerWaitTrackEnd = false)
    }
  }

  private fun playAtIndex(
    queue: List<MusicTrack>,
    index: Int,
    forceRefreshUrl: Boolean,
  ) {
    val track = queue.getOrNull(index) ?: return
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
        resolvedSource = track.source,
        statusHint = null,
        errorMessage = null,
        positionSec = 0.0,
        durationSec = track.durationSec,
        bufferedSec = 0.0,
        audioFormat = null,
        lyrics = emptyList(),
        romaLyrics = emptyMap(),
        activeLyricIndex = -1,
        coverSeedColor = null,
        coverPaletteColors = null,
      )
    }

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
        val (resolved, effectiveTrack) = if (localPlayable != null) {
          ResolvedMusicUrl(
            url = localPlayable,
            actualQuality = track.localExt?.uppercase(Locale.ROOT)?.ifBlank { null } ?: "LOCAL",
          ) to track.copy(source = if (track.source == "local") "local" else track.source)
        } else {
          resolveWithCrossSourceFallback(
            track = track,
            preferredQuality = preferredQuality,
            forceRefresh = forceRefreshUrl,
          )
        }
        val artUrl = track.img?.takeIf { it.isNotBlank() }
          ?: effectiveTrack.img?.takeIf { it.isNotBlank() }
          ?: _state.value.currentTrack?.takeIf { it.id == track.id }?.img?.takeIf { it.isNotBlank() }

        withContext(Dispatchers.Main) {
          if (_state.value.currentTrack?.id != track.id) return@withContext
          ctrl.loadTrack(
            url = resolved.url,
            userAgent = null,
            headers = null,
            cacheKey = if (localPlayable != null) null else "${effectiveTrack.id}_${resolved.actualQuality}",
            durationSec = track.durationSec,
            startTimeSec = 0.0,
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
          ctrl.setPlayMode(_state.value.playMode.name)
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
        if (track.img.isNullOrBlank() && !artUrl.isNullOrBlank()) {
          scope.launch(Dispatchers.IO) {
            loadCoverPaletteForTrack(track.copy(img = artUrl))
          }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        _state.update {
          it.copy(
            isLoadingUrl = false,
            isPlaying = false,
            isBuffering = false,
            errorMessage = e.message ?: "Playback failed",
          )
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
          val parsed = parseLyricLines(localLrc, "")
          if (parsed.isNotEmpty() && _state.value.currentTrack?.id == track.id) {
            _state.update { it.copy(lyrics = parsed, romaLyrics = emptyMap()) }
            return
          }
        }
        if (track.source == "local") {
          val alts = musicSdkRegistry.findOtherSources(track, limit = 10)
          for (alt in alts) {
            val sdk = musicSdkRegistry.get(alt.source) ?: continue
            val info = runCatching { sdk.getLyric(alt) }.getOrNull() ?: continue
            if (info.lyric.isNotBlank()) {
              val parsed = parseLyricLines(info.lyric, info.tlyric)
              val romaMap = if (info.rlyric.isNotBlank()) {
                parseLyricLines(info.rlyric, "").associate { it.time to it.text }
              } else {
                emptyMap()
              }
              if (_state.value.currentTrack?.id == track.id) {
                _state.update { it.copy(lyrics = parsed, romaLyrics = romaMap) }
              }
              return
            }
          }
          return
        }
      }

      val sdk = musicSdkRegistry.get(track.source) ?: return
      val info = sdk.getLyric(track)
      val parsed = parseLyricLines(info.lyric, info.tlyric)
      val romaMap = if (info.rlyric.isNotBlank()) {
        parseLyricLines(info.rlyric, "").associate { it.time to it.text }
      } else {
        emptyMap()
      }
      if (_state.value.currentTrack?.id == track.id) {
        _state.update { it.copy(lyrics = parsed, romaLyrics = romaMap) }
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
        _state.update { state ->
          if (state.currentTrack?.id == track.id && state.currentTrack.img.isNullOrBlank()) {
            state.copy(currentTrack = state.currentTrack.copy(img = img))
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

  private fun parseLyricLines(lrc: String, tlyric: String): List<LyricLine> {
    var result: List<LyricLine> = emptyList()
    val parser = object : LyricPlayer() {
      override fun onSetLyric(lines: List<LyricLine>) {
        result = lines
      }
    }
    val ext = if (tlyric.isNotBlank()) listOf(tlyric) else emptyList()
    parser.setLyric(lrc, ext)
    return result
  }

  fun togglePlayPause() {
    val current = _state.value
    if (current.currentTrack == null) return
    if (current.errorMessage != null && !current.isPlaying) {
      playAtIndex(current.queue, current.currentIndex, forceRefreshUrl = true)
      return
    }
    scope.launch(Dispatchers.Main) {
      val ctrl = binder?.controller ?: return@launch
      if (current.isPlaying) ctrl.pause() else ctrl.play()
    }
  }

  fun playNext(fromTrackEnd: Boolean = false) {
    val s = _state.value
    if (s.queue.isEmpty()) return
    val nextIdx = when (s.playMode) {
      PlayMode.SINGLE_LOOP -> if (fromTrackEnd) s.currentIndex else (s.currentIndex + 1) % s.queue.size
      PlayMode.RANDOM -> if (s.queue.size <= 1) 0 else {
        var r = s.queue.indices.random()
        if (r == s.currentIndex) r = (r + 1) % s.queue.size
        r
      }
      PlayMode.LIST_LOOP -> (s.currentIndex + 1) % s.queue.size
      PlayMode.LIST -> {
        val candidate = s.currentIndex + 1
        if (candidate >= s.queue.size) {
          if (fromTrackEnd) return else 0
        } else {
          candidate
        }
      }
    }
    playAtIndex(s.queue, nextIdx, forceRefreshUrl = false)
  }

  fun playPrevious() {
    val s = _state.value
    if (s.queue.isEmpty()) return
    val prevIdx = if (s.currentIndex <= 0) s.queue.lastIndex else s.currentIndex - 1
    playAtIndex(s.queue, prevIdx, forceRefreshUrl = false)
  }

  fun seekTo(seconds: Double) {
    val clamped = seconds.coerceAtLeast(0.0)
    val activeIdx = findActiveLyricIndex(_state.value.lyrics, (clamped * 1000.0).toInt())
    _state.update { it.copy(positionSec = clamped, activeLyricIndex = activeIdx) }
    scope.launch(Dispatchers.Main) {
      binder?.controller?.seekTo(clamped)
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
    scope.launch(Dispatchers.Main) {
      binder?.controller?.setPlayMode(nextMode.name)
    }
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
        if (event.code == "playback-source" && track != null && retriedRefreshForTrackId != track.id) {
          retriedRefreshForTrackId = track.id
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
            val cur = _state.value.currentTrack
            if (cur == null) {
              val fallbackList = playlistRepository.favoriteTracks.value.ifEmpty {
                playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_DEFAULT)
              }
              if (fallbackList.isNotEmpty()) {
                playTrack(fallbackList.first(), fallbackList)
              }
            } else {
              scope.launch(Dispatchers.Main) { binder?.controller?.play() }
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
          "remote-toggle-favorite" -> toggleCurrentFavorite()
          "remote-cycle-play-mode" -> cyclePlayMode()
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
      is XmusicPlayerEvent.AutoAdvanced -> Unit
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
      enabled = s.desktopLyricEnabled,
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
          val dur = ctrl.getDurationSec().let { if (it > 0.0) it else _state.value.durationSec }
          val buf = ctrl.getBufferedPositionSec()
          val lyricsSnapshot = _state.value.lyrics
          val idx = findActiveLyricIndex(lyricsSnapshot, (pos * 1000.0).toInt())
          _state.update {
            it.copy(
              positionSec = pos,
              durationSec = dur,
              bufferedSec = buf,
              activeLyricIndex = idx,
            )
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
            } else {
              appContext.getSharedPreferences(XmusicWidgetUpdater.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString("lyric", activeLyricText)
                .apply()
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
