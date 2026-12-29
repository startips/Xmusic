package com.startips.xmusic.playback

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.session.PlaybackStateCompat
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.media3.common.util.UnstableApi
import com.startips.xmusic.playback.artwork.CoverArtworkRepository
import com.startips.xmusic.data.download.TrackDownloadManager
import com.startips.xmusic.data.local.LocalAudioTagEditor
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.musicsdk.MusicSdkRegistry
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.radio.CachedRadioChannel
import com.startips.xmusic.data.radio.DislikedRadioTrack
import com.startips.xmusic.data.radio.PrivateRadioChannelCache
import com.startips.xmusic.data.radio.PrivateRadioEngine
import com.startips.xmusic.data.radio.TasteProfileRepository
import com.startips.xmusic.data.stats.ListeningStatsRepository
import com.startips.xmusic.data.stats.ListeningStatsSessionTracker
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.script.ResolvedMusicUrl
import com.startips.xmusic.data.script.ResolvedTrackStream
import com.startips.xmusic.data.script.UserApiRepository
import com.startips.xmusic.data.script.UserApiStatus
import com.startips.xmusic.playback.lyric.DesktopLyricOverlay
import com.startips.xmusic.playback.lyric.LyricLine
import com.startips.xmusic.playback.lyric.LyricPlayer
import com.startips.xmusic.playback.cache.PlayerMediaCache
import com.startips.xmusic.playback.session.NowPlayingTrackMetadata
import com.startips.xmusic.data.storage.XmusicStorageEngine
import com.startips.xmusic.ui.theme.XmusicColorEngine
import com.startips.xmusic.ui.theme.XmusicThemeSeeds
import com.startips.xmusic.widget.XmusicWidgetUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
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
  val playLaterQueue: List<MusicTrack> = emptyList(),
  val isPlayingPlayLater: Boolean = false,
  val currentTrack: MusicTrack? = null,
  val playMode: PlayMode = PlayMode.LIST_LOOP,
  val isPlaying: Boolean = false,
  val isBuffering: Boolean = false,
  val isLoadingUrl: Boolean = false,
  val isSwitchingQuality: Boolean = false,
  val isAutoSkipping: Boolean = false,
  val activeQuality: String? = null,
  val resolvedSource: String? = null,
  val resolvedApiId: String? = null,
  val resolvedApiName: String? = null,
  val statusHint: String? = null,
  val errorMessage: String? = null,
  val audioFormat: AudioFormatSnapshot? = null,
  val lyrics: List<LyricLine> = emptyList(),
  val lyricOffsetMs: Int = 0,
  val romaLyrics: Map<Int, String> = emptyMap(),
  val coverSeedColor: Color? = null,
  val coverPaletteColors: List<Color>? = null,
  val sleepTimerTotalMinutes: Int? = null,
  val sleepTimerWaitTrackEnd: Boolean = false,
  val isPrivateRadioActive: Boolean = false,
  val privateRadioLoading: Boolean = false,
  val privateRadioError: String? = null,
)

sealed interface PlaybackNotice {
  data class AutoSkipping(
    val trackName: String,
    val reason: String?,
  ) : PlaybackNotice

  data class AutoSkipStopped(
    val reason: String?,
  ) : PlaybackNotice
}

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
  private val appLogRepository: AppLogRepository? = null,
  private val tasteProfileRepository: TasteProfileRepository? = null,
  private val privateRadioEngine: PrivateRadioEngine? = null,
  private val privateRadioChannelCache: PrivateRadioChannelCache? = null,
) {
  internal enum class RadioImplicitFeedback {
    COMPLETION,
    EARLY_SKIP,
    NEUTRAL,
  }

  internal data class MergedRadioQueue(
    val queue: List<MusicTrack>,
    val currentIndex: Int,
  )

  companion object {
    const val KEY_PLAY_SESSION = "@play_info_v4"
    const val KEY_PLAY_PROGRESS = "@play_progress_v1"
    const val KEY_MEDIA_CACHE_INDEX = "@media_cache_index_v1"
    private const val MAX_MEDIA_CACHE_INDEX_ENTRIES = 500
    internal const val CACHE_ONLY_PLACEHOLDER_PREFIX = "https://cache.xmusic.local/"
    private const val MAX_PERSISTED_QUEUE = 200
    private const val NEXT_TRACK_PREFETCH_DELAY_MS = 2_500L
    private const val AUTO_SKIP_DELAY_MS = 1_500L
    internal const val MAX_CONSECUTIVE_AUTO_SKIPS = 5
    private const val MAX_RADIO_PLAYED_HISTORY = 30

    internal data class CachedTrackEntry(
      val trackId: String,
      val apiId: String,
      val apiName: String? = null,
      val requestedQuality: String,
      val actualQuality: String,
      val effectiveTrackId: String,
      val effectiveSource: String,
      val effectiveImg: String? = null,
      val cacheKey: String,
      val lastUrl: String,
      val updatedAtMs: Long = 0L,
    )

    internal fun mediaCacheIndexEntryKey(trackId: String, apiId: String, requestedQuality: String): String =
      "$trackId|$apiId|$requestedQuality"

    internal fun serializeMediaCacheIndex(entries: Collection<CachedTrackEntry>): String {
      val trimmed = entries
        .sortedByDescending { it.updatedAtMs }
        .take(MAX_MEDIA_CACHE_INDEX_ENTRIES)
      val arr = JSONArray()
      for (e in trimmed) {
        arr.put(
          JSONObject().apply {
            put("trackId", e.trackId)
            put("apiId", e.apiId)
            if (!e.apiName.isNullOrBlank()) put("apiName", e.apiName)
            put("requestedQuality", e.requestedQuality)
            put("actualQuality", e.actualQuality)
            put("effectiveTrackId", e.effectiveTrackId)
            put("effectiveSource", e.effectiveSource)
            if (!e.effectiveImg.isNullOrBlank()) put("effectiveImg", e.effectiveImg)
            put("cacheKey", e.cacheKey)
            put("lastUrl", e.lastUrl)
            put("updatedAtMs", e.updatedAtMs)
          },
        )
      }
      return arr.toString()
    }

    internal fun parseMediaCacheIndex(rawJson: String?): List<CachedTrackEntry> {
      if (rawJson.isNullOrBlank()) return emptyList()
      val arr = runCatching { JSONArray(rawJson) }.getOrNull() ?: return emptyList()
      val out = ArrayList<CachedTrackEntry>(arr.length())
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val trackId = o.optString("trackId", "").trim()
        val apiId = o.optString("apiId", "").trim()
        val requestedQuality = o.optString("requestedQuality", "").trim()
        val actualQuality = o.optString("actualQuality", "").trim()
        val effectiveTrackId = o.optString("effectiveTrackId", "").trim()
        val effectiveSource = o.optString("effectiveSource", "").trim()
        val cacheKey = o.optString("cacheKey", "").trim()
        val lastUrl = o.optString("lastUrl", "").trim()
        if (trackId.isEmpty() || apiId.isEmpty() || actualQuality.isEmpty() || cacheKey.isEmpty()) continue
        out.add(
          CachedTrackEntry(
            trackId = trackId,
            apiId = apiId,
            apiName = o.optString("apiName", "").trim().takeIf { it.isNotEmpty() },
            requestedQuality = requestedQuality.ifEmpty { actualQuality },
            actualQuality = actualQuality,
            effectiveTrackId = effectiveTrackId.ifEmpty { trackId },
            effectiveSource = effectiveSource,
            effectiveImg = o.optString("effectiveImg", "").trim().takeIf { it.isNotEmpty() },
            cacheKey = cacheKey,
            lastUrl = lastUrl.ifEmpty { "$CACHE_ONLY_PLACEHOLDER_PREFIX$cacheKey" },
            updatedAtMs = o.optLong("updatedAtMs", 0L).coerceAtLeast(0L),
          ),
        )
      }
      return out
    }

    internal fun selectCachedTrackEntry(
      entries: Collection<CachedTrackEntry>,
      trackId: String,
      activeApiId: String,
      preferredQuality: String,
      isKeyCached: (String) -> Boolean,
    ): CachedTrackEntry? {
      val matching = entries
        .asSequence()
        .filter { it.trackId == trackId && it.apiId == activeApiId && it.cacheKey.isNotBlank() }
        .sortedByDescending { it.updatedAtMs }
        .toList()
      if (matching.isEmpty()) return null
      // Priority 1: exact actualQuality match that is fully cached on disk
      matching.firstOrNull { it.actualQuality == preferredQuality && isKeyCached(it.cacheKey) }?.let { return it }
      // Priority 2: entry resolved for the same preferredQuality (e.g. flac downgraded to 320k)
      return matching.firstOrNull { it.requestedQuality == preferredQuality && isKeyCached(it.cacheKey) }
    }

    internal data class SavedPlayProgress(
      val trackId: String,
      val positionSec: Double,
      val durationSec: Double,
    )

    internal fun serializePlayProgress(progress: SavedPlayProgress): String {
      return JSONObject().apply {
        put("trackId", progress.trackId)
        put("positionSec", progress.positionSec.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0)
        put("durationSec", progress.durationSec.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0)
      }.toString()
    }

    internal fun parsePlayProgress(rawJson: String?): SavedPlayProgress? {
      if (rawJson.isNullOrBlank()) return null
      val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
      val trackId = obj.optString("trackId", "").trim()
      if (trackId.isEmpty()) return null
      val pos = obj.optDouble("positionSec", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
      val dur = obj.optDouble("durationSec", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
      return SavedPlayProgress(trackId = trackId, positionSec = pos, durationSec = dur)
    }

    internal fun resolveRestoredPositionAndDuration(
      session: SavedPlaySession,
      track: MusicTrack,
      progress: SavedPlayProgress?,
    ): Pair<Double, Double> {
      val matchingProgress = progress?.takeIf { it.trackId == track.id }
      val dur = (matchingProgress?.durationSec?.takeIf { it > 0.0 })
        ?: session.durationSec.takeIf { it > 0.0 }
        ?: track.durationSec
      val pos = (matchingProgress?.positionSec) ?: session.positionSec
      return pos.coerceAtLeast(0.0) to dur.coerceAtLeast(0.0)
    }

    internal fun shouldReuseCoverPalette(
      previousUrl: String?,
      nextUrl: String?,
      hasActivePalette: Boolean,
    ): Boolean {
      return hasActivePalette && !previousUrl.isNullOrBlank() && previousUrl == nextUrl
    }

    internal fun computePollIntervalMs(
      isScreenInteractive: Boolean,
      showBluetoothLyric: Boolean,
      hasLyrics: Boolean,
    ): Long {
      return when {
        isScreenInteractive -> 200L
        showBluetoothLyric && hasLyrics -> 500L
        else -> 2_000L
      }
    }

    internal fun shouldRefillRadioQueue(
      isActive: Boolean,
      isLoading: Boolean,
      queueSize: Int,
      currentIndex: Int,
      threshold: Int = PrivateRadioEngine.REFILL_THRESHOLD,
    ): Boolean {
      if (!isActive || isLoading || queueSize <= 0) return false
      val remaining = (queueSize - 1) - currentIndex.coerceIn(0, queueSize - 1)
      return remaining <= threshold
    }

    internal fun classifyRadioFeedback(
      fromTrackEnd: Boolean,
      positionSec: Double,
      durationSec: Double,
    ): RadioImplicitFeedback {
      if (fromTrackEnd) return RadioImplicitFeedback.COMPLETION
      if (durationSec > 30.0 && positionSec / durationSec >= 0.70) {
        return RadioImplicitFeedback.COMPLETION
      }
      if (positionSec in 1.0..20.0) {
        return RadioImplicitFeedback.EARLY_SKIP
      }
      return RadioImplicitFeedback.NEUTRAL
    }

    internal fun mergeAndTrimRadioQueue(
      existingQueue: List<MusicTrack>,
      currentIndex: Int,
      incomingTracks: List<MusicTrack>,
      maxHistoryBeforeCurrent: Int = MAX_RADIO_PLAYED_HISTORY,
    ): MergedRadioQueue {
      val seenIds = existingQueue.mapTo(HashSet(existingQueue.size)) { it.id }
      val appended = ArrayList<MusicTrack>(existingQueue.size + incomingTracks.size)
      appended.addAll(existingQueue)
      for (t in incomingTracks) {
        if (seenIds.add(t.id)) {
          appended.add(t)
        }
      }
      val safeIdx = currentIndex.coerceIn(0, (appended.size - 1).coerceAtLeast(0))
      val dropCount = (safeIdx - maxHistoryBeforeCurrent).coerceAtLeast(0)
      val trimmedQueue = if (dropCount > 0) appended.drop(dropCount) else appended
      val trimmedIdx = (safeIdx - dropCount).coerceIn(0, (trimmedQueue.size - 1).coerceAtLeast(0))
      return MergedRadioQueue(trimmedQueue, trimmedIdx)
    }

    internal enum class AutoSkipStopReason {
      NONE,
      API_NOT_READY,
      NO_NEXT_TRACK,
      REACHED_LIMIT,
      ALL_CANDIDATES_FAILED,
    }

    internal data class AutoSkipDecision(
      val next: NextTrackResolution? = null,
      val stopReason: AutoSkipStopReason = AutoSkipStopReason.NONE,
    )

    internal fun computeSourceErrorResumeSec(
      controllerPositionSec: Double,
      uiPositionSec: Double,
      durationSec: Double,
    ): Double {
      val bestPos = maxOf(
        controllerPositionSec.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
        uiPositionSec.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
      )
      if (bestPos < 1.0) return 0.0
      if (durationSec.isFinite() && durationSec > 5.0 && bestPos >= durationSec - 2.0) {
        return (durationSec - 2.0).coerceAtLeast(0.0)
      }
      return bestPos
    }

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

    internal fun appendPlayLaterTrack(
      playLaterQueue: List<MusicTrack>,
      track: MusicTrack,
    ): List<MusicTrack> {
      if (playLaterQueue.any { it.id == track.id }) return playLaterQueue
      return playLaterQueue + track
    }

    internal data class NextTrackResolution(
      val track: MusicTrack,
      val nextQueueIndex: Int,
      val nextPlayLaterQueue: List<MusicTrack>,
      val fromPlayLater: Boolean,
    )

    internal fun resolveNextTrack(
      queue: List<MusicTrack>,
      currentIndex: Int,
      currentTrack: MusicTrack?,
      isPlayingPlayLater: Boolean,
      playLaterQueue: List<MusicTrack>,
      playMode: PlayMode,
      fromTrackEnd: Boolean,
      plannedRandomIndex: Int? = null,
    ): NextTrackResolution? {
      if (playLaterQueue.isNotEmpty()) {
        return NextTrackResolution(
          track = playLaterQueue.first(),
          nextQueueIndex = currentIndex,
          nextPlayLaterQueue = playLaterQueue.drop(1),
          fromPlayLater = true,
        )
      }
      if (playMode == PlayMode.SINGLE_LOOP && fromTrackEnd && isPlayingPlayLater && currentTrack != null) {
        return NextTrackResolution(
          track = currentTrack,
          nextQueueIndex = currentIndex,
          nextPlayLaterQueue = emptyList(),
          fromPlayLater = true,
        )
      }
      if (queue.isEmpty()) return null
      val nextIdx = computeNextQueueIndex(
        queueSize = queue.size,
        currentIndex = currentIndex,
        playMode = playMode,
        fromTrackEnd = fromTrackEnd,
        plannedRandomIndex = plannedRandomIndex,
      ) ?: return null
      val track = queue.getOrNull(nextIdx) ?: return null
      return NextTrackResolution(
        track = track,
        nextQueueIndex = nextIdx,
        nextPlayLaterQueue = emptyList(),
        fromPlayLater = false,
      )
    }

    internal fun resolveAutoSkipDecision(
      queue: List<MusicTrack>,
      currentIndex: Int,
      currentTrack: MusicTrack,
      isPlayingPlayLater: Boolean,
      playLaterQueue: List<MusicTrack>,
      playMode: PlayMode,
      consecutiveAutoSkips: Int,
      failedTrackIds: Set<String>,
      maxConsecutiveAutoSkips: Int = MAX_CONSECUTIVE_AUTO_SKIPS,
      isLocalTrack: Boolean,
      isUserApiReadyWithMusicUrl: Boolean,
      randomSelector: (List<Int>) -> Int = { it.random() },
      preferredRandomIndex: Int? = null,
    ): AutoSkipDecision {
      if (!isLocalTrack && !isUserApiReadyWithMusicUrl) {
        return AutoSkipDecision(next = null, stopReason = AutoSkipStopReason.API_NOT_READY)
      }
      if (consecutiveAutoSkips >= maxConsecutiveAutoSkips) {
        return AutoSkipDecision(next = null, stopReason = AutoSkipStopReason.REACHED_LIMIT)
      }
      val effectiveFailed = if (currentTrack.id in failedTrackIds) {
        failedTrackIds
      } else {
        failedTrackIds + currentTrack.id
      }
      val laterIdx = playLaterQueue.indexOfFirst { it.id !in effectiveFailed }
      if (laterIdx >= 0) {
        return AutoSkipDecision(
          next = NextTrackResolution(
            track = playLaterQueue[laterIdx],
            nextQueueIndex = currentIndex,
            nextPlayLaterQueue = playLaterQueue.drop(laterIdx + 1),
            fromPlayLater = true,
          ),
        )
      }
      if (queue.isEmpty()) {
        return AutoSkipDecision(next = null, stopReason = AutoSkipStopReason.NO_NEXT_TRACK)
      }
      if (queue.size == 1) {
        return if (queue[0].id !in effectiveFailed) {
          AutoSkipDecision(
            next = NextTrackResolution(
              track = queue[0],
              nextQueueIndex = 0,
              nextPlayLaterQueue = emptyList(),
              fromPlayLater = false,
            ),
          )
        } else {
          AutoSkipDecision(next = null, stopReason = AutoSkipStopReason.NO_NEXT_TRACK)
        }
      }
      val safeCur = currentIndex.coerceIn(0, queue.lastIndex)
      return when (playMode) {
        PlayMode.LIST -> {
          for (i in (safeCur + 1)..queue.lastIndex) {
            if (queue[i].id !in effectiveFailed) {
              return AutoSkipDecision(
                next = NextTrackResolution(
                  track = queue[i],
                  nextQueueIndex = i,
                  nextPlayLaterQueue = emptyList(),
                  fromPlayLater = false,
                ),
              )
            }
          }
          AutoSkipDecision(next = null, stopReason = AutoSkipStopReason.NO_NEXT_TRACK)
        }
        PlayMode.LIST_LOOP, PlayMode.SINGLE_LOOP -> {
          for (offset in 1 until queue.size) {
            val candIdx = (safeCur + offset) % queue.size
            if (queue[candIdx].id !in effectiveFailed) {
              return AutoSkipDecision(
                next = NextTrackResolution(
                  track = queue[candIdx],
                  nextQueueIndex = candIdx,
                  nextPlayLaterQueue = emptyList(),
                  fromPlayLater = false,
                ),
              )
            }
          }
          if (isPlayingPlayLater && queue[safeCur].id !in effectiveFailed) {
            AutoSkipDecision(
              next = NextTrackResolution(
                track = queue[safeCur],
                nextQueueIndex = safeCur,
                nextPlayLaterQueue = emptyList(),
                fromPlayLater = false,
              ),
            )
          } else {
            AutoSkipDecision(next = null, stopReason = AutoSkipStopReason.ALL_CANDIDATES_FAILED)
          }
        }
        PlayMode.RANDOM -> {
          val candidates = queue.indices.filter { it != safeCur && queue[it].id !in effectiveFailed }
          val effectiveCandidates = if (candidates.isEmpty() && isPlayingPlayLater && queue[safeCur].id !in effectiveFailed) {
            listOf(safeCur)
          } else {
            candidates
          }
          if (effectiveCandidates.isEmpty()) {
            AutoSkipDecision(next = null, stopReason = AutoSkipStopReason.ALL_CANDIDATES_FAILED)
          } else {
            val chosen = if (preferredRandomIndex != null && preferredRandomIndex in effectiveCandidates) {
              preferredRandomIndex
            } else {
              randomSelector(effectiveCandidates)
            }
            AutoSkipDecision(
              next = NextTrackResolution(
                track = queue[chosen],
                nextQueueIndex = chosen,
                nextPlayLaterQueue = emptyList(),
                fromPlayLater = false,
              ),
            )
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
      val resolvedApiId: String? = null,
      val resolvedApiName: String? = null,
      val playLaterQueue: List<MusicTrack> = emptyList(),
      val playingPlayLaterTrack: MusicTrack? = null,
      val shuffleOrder: List<Int> = emptyList(),
      val shuffleCursor: Int = -1,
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
      val laterArr = JSONArray()
      for (t in session.playLaterQueue.take(MAX_PERSISTED_QUEUE)) {
        laterArr.put(t.toStorageJson())
      }
      var shuffleArr: JSONArray? = null
      var mappedShuffleCursor = -1
      if (session.shuffleOrder.size == total &&
        session.shuffleCursor in session.shuffleOrder.indices &&
        SmartShuffleEngine.isValidPermutation(session.shuffleOrder, total)
      ) {
        val mapped = ArrayList<Int>(window.size)
        var cursorPos = -1
        for (pos in session.shuffleOrder.indices) {
          val origIdx = session.shuffleOrder[pos]
          if (origIdx in start until end) {
            val rel = origIdx - start
            if (pos <= session.shuffleCursor) {
              cursorPos = mapped.size
            }
            mapped.add(rel)
          }
        }
        if (mapped.size == window.size && cursorPos in mapped.indices && mapped[cursorPos] == relIdx) {
          shuffleArr = JSONArray().apply {
            for (v in mapped) put(v)
          }
          mappedShuffleCursor = cursorPos
        }
      }
      return JSONObject().apply {
        put("version", 1)
        put("playMode", session.playMode.name)
        put("currentIndex", relIdx)
        put("positionSec", session.positionSec.coerceAtLeast(0.0))
        put("durationSec", session.durationSec.coerceAtLeast(0.0))
        if (!session.activeQuality.isNullOrBlank()) put("activeQuality", session.activeQuality)
        if (!session.resolvedSource.isNullOrBlank()) put("resolvedSource", session.resolvedSource)
        if (!session.resolvedApiId.isNullOrBlank()) put("resolvedApiId", session.resolvedApiId)
        if (!session.resolvedApiName.isNullOrBlank()) put("resolvedApiName", session.resolvedApiName)
        put("queue", arr)
        if (laterArr.length() > 0) put("playLaterQueue", laterArr)
        session.playingPlayLaterTrack?.let { put("playingPlayLaterTrack", it.toStorageJson()) }
        if (shuffleArr != null && mappedShuffleCursor >= 0) {
          put("shuffleOrder", shuffleArr)
          put("shuffleCursor", mappedShuffleCursor)
        }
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
      val apiId = obj.optString("resolvedApiId", "").takeIf { it.isNotBlank() }
      val apiName = obj.optString("resolvedApiName", "").takeIf { it.isNotBlank() }
      val laterQueue = ArrayList<MusicTrack>()
      val laterArr = obj.optJSONArray("playLaterQueue")
      if (laterArr != null) {
        for (i in 0 until laterArr.length()) {
          val item = laterArr.optJSONObject(i) ?: continue
          MusicTrack.fromStorageJson(item)?.let(laterQueue::add)
        }
      }
      val playingLater = obj.optJSONObject("playingPlayLaterTrack")?.let(MusicTrack::fromStorageJson)
      var shuffleOrder: List<Int> = emptyList()
      var shuffleCursor = -1
      val shuffleArr = obj.optJSONArray("shuffleOrder")
      if (shuffleArr != null && shuffleArr.length() == queue.size) {
        val parsedOrder = ArrayList<Int>(shuffleArr.length())
        for (i in 0 until shuffleArr.length()) {
          parsedOrder.add(shuffleArr.optInt(i, -1))
        }
        val parsedCursor = obj.optInt("shuffleCursor", -1)
        if (SmartShuffleEngine.isValidPermutation(parsedOrder, queue.size) &&
          parsedCursor in parsedOrder.indices &&
          parsedOrder[parsedCursor] == idx
        ) {
          shuffleOrder = parsedOrder
          shuffleCursor = parsedCursor
        }
      }
      return SavedPlaySession(
        queue = queue,
        currentIndex = idx,
        playMode = mode,
        positionSec = pos,
        durationSec = dur,
        activeQuality = qual,
        resolvedSource = src,
        resolvedApiId = apiId,
        resolvedApiName = apiName,
        playLaterQueue = laterQueue,
        playingPlayLaterTrack = playingLater,
        shuffleOrder = shuffleOrder,
        shuffleCursor = shuffleCursor,
      )
    }
  }

  private val appContext = context.applicationContext

  private val _state = MutableStateFlow(PlaybackUiState())
  val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

  private val _progress = MutableStateFlow(PlaybackProgressState())
  val progress: StateFlow<PlaybackProgressState> = _progress.asStateFlow()

  private val _activeLyricIndex = MutableStateFlow(-1)
  val activeLyricIndex: StateFlow<Int> = _activeLyricIndex.asStateFlow()

  private val _sleepTimerRemainingSec = MutableStateFlow<Int?>(null)
  val sleepTimerRemainingSec: StateFlow<Int?> = _sleepTimerRemainingSec.asStateFlow()

  private val _notices = MutableSharedFlow<PlaybackNotice>(extraBufferCapacity = 4)
  val notices: SharedFlow<PlaybackNotice> = _notices.asSharedFlow()

  private var binder: XmusicPlaybackService.LocalBinder? = null
  private var controllerDeferred = CompletableDeferred<XmusicPlayerController>()
  private val initialSessionRestoreDone = CompletableDeferred<Unit>()
  private var retriedRefreshForTrackId: String? = null
  private val failedPlaybackPairsByTrackId = HashMap<String, MutableSet<Pair<String, String>>>()
  private var lastWidgetLyric: String? = null
  private val statsSessionTracker = ListeningStatsSessionTracker()
  private var lastStatsTickMs: Long = 0L
  private var lastThemeAccentKey: Pair<String, Boolean>? = null
  private var lastAppliedCacheMb: Int? = null
  private var lastAppliedHandleAudioFocus: Boolean? = null
  private var lastSyncedFavState: Pair<String, Boolean>? = null
  private val sessionWriteLock = Any()
  private val playRequestSeq = AtomicLong(0L)
  private val snapshotSeq = AtomicLong(0L)
  private var lastWrittenSnapshotSeq: Long = 0L
  private val progressSeq = AtomicLong(0L)
  private var lastWrittenProgressSeq: Long = 0L
  private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
  @Volatile
  private var isScreenInteractive: Boolean = powerManager?.isInteractive != false
  private val screenWakeSignal = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
  private val screenStateReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
      when (intent?.action) {
        Intent.ACTION_SCREEN_ON -> {
          isScreenInteractive = true
          lastWidgetLyric = null
          screenWakeSignal.trySend(Unit)
        }
        Intent.ACTION_SCREEN_OFF -> {
          isScreenInteractive = false
        }
      }
    }
  }
  @Volatile
  private var pendingRestoreTrackId: String? = null
  @Volatile
  private var pendingRestorePositionSec: Double = 0.0
  private var lastPersistedPositionSec: Double = -1.0
  private var lastPersistAtMs: Long = 0L

  private val mediaCacheIndexLock = Any()
  private val mediaCacheIndex = LinkedHashMap<String, CachedTrackEntry>()
  private val mediaCacheIndexHydrated = CompletableDeferred<Unit>()
  private val mediaCacheIndexWriteSeq = AtomicLong(0L)
  private var lastWrittenMediaCacheIndexSeq: Long = 0L

  private data class CachedPlaybackHit(
    val resolved: ResolvedMusicUrl,
    val effectiveTrack: MusicTrack,
    val cacheKey: String,
  )

  private data class PreparedNextTrack(
    val index: Int,
    val track: MusicTrack,
    val effectiveTrack: MusicTrack,
    val resolved: ResolvedMusicUrl,
    val isLocal: Boolean,
    val fromPlayLater: Boolean = false,
    val cacheKey: String? = null,
    val requestedQuality: String = "",
  )

  private enum class ShuffleSyncMode {
    USER_SELECT,
    ALREADY_ALIGNED,
  }

  private var playJob: Job? = null
  private var autoSkipJob: Job? = null
  private var prefetchJob: Job? = null
  private var lyricJob: Job? = null
  private var paletteJob: Job? = null
  @Volatile
  private var lastPaletteCoverUrl: String? = null
  private var pollJob: Job? = null
  private var sleepTimerJob: Job? = null
  private var privateRadioJob: Job? = null
  private val radioSessionSeenIds = LinkedHashSet<String>()
  private val radioSessionSeenTitleKeys = LinkedHashSet<String>()
  private val shuffleEngine = SmartShuffleEngine()
  private var consecutiveAutoSkips: Int = 0
  private val failedTrackIdsInStreak = LinkedHashSet<String>()
  @Volatile
  private var preparedNextTrack: PreparedNextTrack? = null

  private fun currentLastPlayedAtMap(): Map<String, Long> =
    listeningStatsRepository.getLastPlayedAtSnapshot()

  private val serviceConnection = object : ServiceConnection {
    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
      val localBinder = service as? XmusicPlaybackService.LocalBinder ?: return
      binder = localBinder
      val ctrl = localBinder.controller
      val currentSettings = settingsRepository.settings.value
      val cacheMb = currentSettings.cacheMaxSizeMb.coerceIn(0, 65_536)
      val handleFocus = !(currentSettings.carMode && currentSettings.carIgnoreAudioFocus)
      lastAppliedCacheMb = cacheMb
      lastAppliedHandleAudioFocus = handleFocus
      appLogRepository?.log(
        LogLevel.INFO,
        LogCategory.PLAYBACK,
        "Service",
        "PlaybackService connected (cache=${cacheMb}MB, handleAudioFocus=$handleFocus)",
      )
      if (!ctrl.hasPlayer()) {
        ctrl.setupPlayer(
          maxCacheSizeKb = cacheMb.toLong() * 1024L,
          maxBufferSec = 300.0,
          handleAudioFocus = handleFocus,
          audioOffload = false,
        )
      } else {
        ctrl.setHandleAudioFocus(handleFocus)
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
    runCatching {
      val filter = IntentFilter().apply {
        addAction(Intent.ACTION_SCREEN_ON)
        addAction(Intent.ACTION_SCREEN_OFF)
      }
      ContextCompat.registerReceiver(appContext, screenStateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }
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
          if (cacheMb <= 0) {
            clearMediaCacheIndex()
          }
          scope.launch(Dispatchers.IO) {
            PlayerMediaCache.updateMaxCacheSize(appContext, cacheMb.toLong() * 1024L * 1024L)
          }
        }
        lastAppliedCacheMb = cacheMb
        val handleFocus = !(s.carMode && s.carIgnoreAudioFocus)
        if (lastAppliedHandleAudioFocus != null && lastAppliedHandleAudioFocus != handleFocus) {
          appLogRepository?.log(
            LogLevel.INFO,
            LogCategory.PLAYBACK,
            "AudioFocus",
            "Audio focus policy changed: handleAudioFocus=$handleFocus (carMode=${s.carMode}, ignoreFocus=${s.carIgnoreAudioFocus})",
          )
        }
        lastAppliedHandleAudioFocus = handleFocus
        binder?.controller?.let { ctrl ->
          scope.launch(Dispatchers.Main) {
            ctrl.setAudioTransitionConfig(
              softPlayPause = s.softPlayPause,
              crossfadeMs = s.crossfadeDurationSec * 1000,
            )
            ctrl.setHandleAudioFocus(handleFocus)
          }
        }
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
    hydrateMediaCacheIndex()
    restoreLastPlaybackSession()
    userApiRepository.onAutoPromotedPrimary = { fromName, toName ->
      appLogRepository?.log(
        LogLevel.WARN,
        LogCategory.PLAYBACK,
        "AutoSwitch",
        "Primary source unavailable (${fromName ?: "?"}); promoted standby -> $toName",
      )
    }
  }

  private fun currentEffectiveApiId(): String {
    return userApiRepository.currentActiveApiId.takeIf { it.isNotBlank() }
      ?: settingsRepository.settings.value.apiSource.takeIf { it.isNotBlank() }
      ?: "default"
  }

  private fun buildMediaCacheKey(
    effectiveTrack: MusicTrack,
    actualQuality: String,
    apiIdOverride: String? = null,
  ): String {
    val apiId = apiIdOverride?.takeIf { it.isNotBlank() } ?: currentEffectiveApiId()
    return "${apiId}_${effectiveTrack.id}_${actualQuality}"
  }

  private fun hydrateMediaCacheIndex() {
    scope.launch(storageEngine.ioWriteDispatcher) {
      try {
        val parsed = parseMediaCacheIndex(runCatching { storageEngine.getItem(KEY_MEDIA_CACHE_INDEX) }.getOrNull())
        if (parsed.isEmpty()) return@launch
        synchronized(mediaCacheIndexLock) {
          for (entry in parsed) {
            val mapKey = mediaCacheIndexEntryKey(entry.trackId, entry.apiId, entry.requestedQuality)
            if (!mediaCacheIndex.containsKey(mapKey)) {
              mediaCacheIndex[mapKey] = entry
            }
          }
        }
      } finally {
        mediaCacheIndexHydrated.complete(Unit)
      }
    }
  }

  private fun persistMediaCacheIndexAsync() {
    val seq = mediaCacheIndexWriteSeq.incrementAndGet()
    scope.launch(storageEngine.ioWriteDispatcher) {
      val payload = synchronized(mediaCacheIndexLock) {
        if (seq < lastWrittenMediaCacheIndexSeq) return@launch
        lastWrittenMediaCacheIndexSeq = seq
        serializeMediaCacheIndex(mediaCacheIndex.values)
      }
      runCatching { storageEngine.setItem(KEY_MEDIA_CACHE_INDEX, payload) }
    }
  }

  private fun recordMediaCacheEntry(
    track: MusicTrack,
    requestedQuality: String,
    resolved: ResolvedMusicUrl,
    effectiveTrack: MusicTrack,
    cacheKey: String?,
  ) {
    if (cacheKey.isNullOrBlank()) return
    if (settingsRepository.settings.value.cacheMaxSizeMb <= 0) return
    val apiId = resolved.apiId.takeIf { it.isNotBlank() } ?: currentEffectiveApiId()
    val apiName = resolved.apiName.takeIf { it.isNotBlank() }
      ?: userApiRepository.apis.value.firstOrNull { it.id == apiId }?.name
    val entry = CachedTrackEntry(
      trackId = track.id,
      apiId = apiId,
      apiName = apiName,
      requestedQuality = requestedQuality,
      actualQuality = resolved.actualQuality,
      effectiveTrackId = effectiveTrack.id,
      effectiveSource = effectiveTrack.source,
      effectiveImg = effectiveTrack.img?.takeIf { it.isNotBlank() },
      cacheKey = cacheKey,
      lastUrl = resolved.url,
      updatedAtMs = System.currentTimeMillis(),
    )
    synchronized(mediaCacheIndexLock) {
      val mapKey = mediaCacheIndexEntryKey(entry.trackId, entry.apiId, entry.requestedQuality)
      mediaCacheIndex.remove(mapKey)
      mediaCacheIndex[mapKey] = entry
      while (mediaCacheIndex.size > MAX_MEDIA_CACHE_INDEX_ENTRIES) {
        val oldestKey = mediaCacheIndex.entries.firstOrNull()?.key ?: break
        mediaCacheIndex.remove(oldestKey)
      }
    }
    persistMediaCacheIndexAsync()
  }

  private fun removeMediaCacheIndexByCacheKey(cacheKey: String?) {
    if (cacheKey.isNullOrBlank()) return
    var removed = false
    synchronized(mediaCacheIndexLock) {
      val it = mediaCacheIndex.entries.iterator()
      while (it.hasNext()) {
        if (it.next().value.cacheKey == cacheKey) {
          it.remove()
          removed = true
        }
      }
    }
    if (removed) {
      persistMediaCacheIndexAsync()
    }
  }

  fun clearMediaCacheIndex() {
    synchronized(mediaCacheIndexLock) {
      mediaCacheIndex.clear()
      mediaCacheIndexWriteSeq.incrementAndGet()
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      runCatching { storageEngine.removeItem(KEY_MEDIA_CACHE_INDEX) }
    }
  }

  private suspend fun findCachedPlaybackHit(
    track: MusicTrack,
    preferredQuality: String,
  ): CachedPlaybackHit? {
    if (settingsRepository.settings.value.cacheMaxSizeMb <= 0) return null
    if (!mediaCacheIndexHydrated.isCompleted) {
      withTimeoutOrNull(300L) { mediaCacheIndexHydrated.await() }
    }
    val activeApiId = currentEffectiveApiId()
    val snapshot = synchronized(mediaCacheIndexLock) { mediaCacheIndex.values.toList() }
    val matched = selectCachedTrackEntry(
      entries = snapshot,
      trackId = track.id,
      activeApiId = activeApiId,
      preferredQuality = preferredQuality,
      isKeyCached = { PlayerMediaCache.isCached(it) },
    )
    if (matched != null) {
      val effectiveTrack = if (matched.effectiveTrackId == track.id && matched.effectiveSource == track.source) {
        if (track.img.isNullOrBlank() && !matched.effectiveImg.isNullOrBlank()) {
          track.copy(img = matched.effectiveImg)
        } else {
          track
        }
      } else {
        track.copy(
          id = matched.effectiveTrackId,
          source = matched.effectiveSource.ifBlank { track.source },
          img = track.img?.takeIf { it.isNotBlank() } ?: matched.effectiveImg,
        )
      }
      val url = matched.lastUrl.ifBlank { "$CACHE_ONLY_PLACEHOLDER_PREFIX${matched.cacheKey}" }
      val resolvedName = matched.apiName?.takeIf { it.isNotBlank() }
        ?: userApiRepository.apis.value.firstOrNull { it.id == matched.apiId }?.name.orEmpty()
      return CachedPlaybackHit(
        resolved = ResolvedMusicUrl(
          url = url,
          actualQuality = matched.actualQuality,
          apiId = matched.apiId,
          apiName = resolvedName,
        ),
        effectiveTrack = effectiveTrack,
        cacheKey = matched.cacheKey,
      )
    }

    // Fallback probe for tracks cached before the persistent index existed.
    val directKey = buildMediaCacheKey(track, preferredQuality)
    if (PlayerMediaCache.isCached(directKey)) {
      val directName = userApiRepository.apis.value.firstOrNull { it.id == activeApiId }?.name.orEmpty()
      return CachedPlaybackHit(
        resolved = ResolvedMusicUrl(
          url = "$CACHE_ONLY_PLACEHOLDER_PREFIX$directKey",
          actualQuality = preferredQuality,
          apiId = activeApiId,
          apiName = directName,
        ),
        effectiveTrack = track,
        cacheKey = directKey,
      )
    }
    return null
  }

  private fun restoreLastPlaybackSession() {
    scope.launch(storageEngine.ioWriteDispatcher) {
      try {
        val session = parsePlaySession(runCatching { storageEngine.getItem(KEY_PLAY_SESSION) }.getOrNull()) ?: return@launch
        val savedProgress = parsePlayProgress(runCatching { storageEngine.getItem(KEY_PLAY_PROGRESS) }.getOrNull())
        val track = session.playingPlayLaterTrack ?: session.queue.getOrNull(session.currentIndex) ?: return@launch
        val restoredFromPlayLater = session.playingPlayLaterTrack != null
        val (rawRestoredPos, effectiveDur) = resolveRestoredPositionAndDuration(session, track, savedProgress)
        val saveEnabled = settingsRepository.settings.value.savePlayTime
        val restoredPos = if (saveEnabled && rawRestoredPos > 0.0 && (effectiveDur <= 5.0 || rawRestoredPos < effectiveDur - 2.0)) {
          rawRestoredPos
        } else {
          0.0
        }
        withContext(Dispatchers.Main.immediate) {
          if (_state.value.currentTrack != null) return@withContext
          pendingRestoreTrackId = track.id
          pendingRestorePositionSec = restoredPos
          lastPersistedPositionSec = restoredPos
          var applied = false
          _state.update { cur ->
            if (cur.currentTrack != null) {
              applied = false
              cur
            } else {
              applied = true
              cur.copy(
                queue = session.queue,
                currentIndex = session.currentIndex,
                playLaterQueue = session.playLaterQueue,
                isPlayingPlayLater = restoredFromPlayLater,
                currentTrack = track,
                playMode = session.playMode,
                isPlaying = false,
                isBuffering = false,
                isLoadingUrl = false,
                activeQuality = session.activeQuality,
                resolvedSource = session.resolvedSource ?: track.source,
                resolvedApiId = session.resolvedApiId,
                resolvedApiName = session.resolvedApiName
                  ?: session.resolvedApiId?.let { id -> userApiRepository.apis.value.firstOrNull { it.id == id }?.name },
              )
            }
          }
          if (!applied || _state.value.currentTrack?.id != track.id) return@withContext
          if (session.shuffleOrder.isNotEmpty() && session.shuffleCursor in session.shuffleOrder.indices) {
            shuffleEngine.restore(session.queue, session.shuffleOrder, session.shuffleCursor)
          }
          _progress.value = PlaybackProgressState(
            positionSec = restoredPos,
            durationSec = effectiveDur,
            bufferedSec = 0.0,
          )
          syncWidgetState(partialOnly = false)
          lyricJob?.cancel()
          lyricJob = scope.launch(Dispatchers.IO) { loadLyricsForTrack(track) }
          paletteJob?.cancel()
          paletteJob = scope.launch(Dispatchers.IO) { loadCoverPaletteForTrack(track) }
        }
      } finally {
        initialSessionRestoreDone.complete(Unit)
      }
    }
  }

  fun persistPlaybackProgress(
    sync: Boolean = false,
    forcePositionSec: Double? = null,
  ) {
    val st = _state.value
    val prog = _progress.value
    val track = st.currentTrack ?: return
    val livePos = forcePositionSec ?: prog.positionSec
    val posToSave = if (settingsRepository.settings.value.savePlayTime) livePos.coerceAtLeast(0.0) else 0.0
    val durToSave = prog.durationSec.takeIf { it > 0.0 } ?: track.durationSec
    val progress = SavedPlayProgress(trackId = track.id, positionSec = posToSave, durationSec = durToSave)
    lastPersistedPositionSec = posToSave
    lastPersistAtMs = SystemClock.elapsedRealtime()
    val pSeq = progressSeq.incrementAndGet()
    if (sync) {
      val payload = serializePlayProgress(progress)
      synchronized(sessionWriteLock) {
        if (pSeq >= lastWrittenProgressSeq) {
          runCatching { storageEngine.setItem(KEY_PLAY_PROGRESS, payload) }
          lastWrittenProgressSeq = pSeq
        }
      }
    } else {
      scope.launch(storageEngine.ioWriteDispatcher) {
        val payload = serializePlayProgress(progress)
        synchronized(sessionWriteLock) {
          if (pSeq >= lastWrittenProgressSeq) {
            runCatching { storageEngine.setItem(KEY_PLAY_PROGRESS, payload) }
            lastWrittenProgressSeq = pSeq
          }
        }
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
    if (!st.isPlayingPlayLater && st.currentIndex !in st.queue.indices) return
    val livePos = forcePositionSec ?: prog.positionSec
    val posToSave = if (settingsRepository.settings.value.savePlayTime) livePos.coerceAtLeast(0.0) else 0.0
    val durToSave = prog.durationSec.takeIf { it > 0.0 } ?: track.durationSec
    val progress = SavedPlayProgress(trackId = track.id, positionSec = posToSave, durationSec = durToSave)
    lastPersistedPositionSec = posToSave
    lastPersistAtMs = SystemClock.elapsedRealtime()
    // On background sync, skip re-serializing the full 200-track queue if the latest structural
    // snapshot has already been flushed to disk.
    if (sync && lastWrittenSnapshotSeq > 0L && snapshotSeq.get() == lastWrittenSnapshotSeq && forcePositionSec == null) {
      persistPlaybackProgress(sync = true, forcePositionSec = posToSave)
      return
    }
    val shuffleSnap = shuffleEngine.snapshotForPersistence(st.queue, st.currentIndex)
    val session = SavedPlaySession(
      queue = st.queue,
      currentIndex = st.currentIndex,
      playMode = st.playMode,
      positionSec = posToSave,
      durationSec = durToSave,
      activeQuality = st.activeQuality,
      resolvedSource = st.resolvedSource,
      resolvedApiId = st.resolvedApiId,
      resolvedApiName = st.resolvedApiName,
      playLaterQueue = st.playLaterQueue,
      playingPlayLaterTrack = if (st.isPlayingPlayLater) track else null,
      shuffleOrder = shuffleSnap?.order.orEmpty(),
      shuffleCursor = shuffleSnap?.cursor ?: -1,
    )
    val seq = snapshotSeq.incrementAndGet()
    val pSeq = progressSeq.incrementAndGet()
    if (sync) {
      val payload = serializePlaySession(session)
      val progressPayload = serializePlayProgress(progress)
      synchronized(sessionWriteLock) {
        if (seq >= lastWrittenSnapshotSeq) {
          runCatching { storageEngine.setItem(KEY_PLAY_SESSION, payload) }
          lastWrittenSnapshotSeq = seq
        }
        if (pSeq >= lastWrittenProgressSeq) {
          runCatching { storageEngine.setItem(KEY_PLAY_PROGRESS, progressPayload) }
          lastWrittenProgressSeq = pSeq
        }
      }
    } else {
      scope.launch(storageEngine.ioWriteDispatcher) {
        val payload = serializePlaySession(session)
        val progressPayload = serializePlayProgress(progress)
        synchronized(sessionWriteLock) {
          if (seq >= lastWrittenSnapshotSeq) {
            runCatching { storageEngine.setItem(KEY_PLAY_SESSION, payload) }
            lastWrittenSnapshotSeq = seq
          }
          if (pSeq >= lastWrittenProgressSeq) {
            runCatching { storageEngine.setItem(KEY_PLAY_PROGRESS, progressPayload) }
            lastWrittenProgressSeq = pSeq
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
    exitPrivateRadioMode()
    val normalizedQueue = if (queue.any { it.id == track.id }) queue else listOf(track) + queue
    val idx = normalizedQueue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
    playAtIndex(normalizedQueue, idx, forceRefreshUrl = false)
  }

  private fun effectivePlayMode(state: PlaybackUiState): PlayMode =
    if (state.isPrivateRadioActive) PlayMode.LIST_LOOP else state.playMode

  private fun syncActiveRadioChannelCache() {
    val st = _state.value
    if (!st.isPrivateRadioActive || st.queue.isEmpty()) return
    privateRadioChannelCache?.updateProgress(
      tracks = st.queue,
      currentIndex = st.currentIndex.coerceIn(0, st.queue.lastIndex),
    )
  }

  private fun exitPrivateRadioMode() {
    syncActiveRadioChannelCache()
    privateRadioJob?.cancel()
    privateRadioJob = null
    if (_state.value.isPrivateRadioActive || _state.value.privateRadioLoading) {
      _state.update {
        it.copy(
          isPrivateRadioActive = false,
          privateRadioLoading = false,
          privateRadioError = null,
        )
      }
    }
  }

  private fun rememberRadioSessionTracks(tracks: List<MusicTrack>) {
    for (t in tracks) {
      radioSessionSeenIds.add(t.id)
      val tk = TasteProfileRepository.trackTitleKey(t)
      if (tk.isNotEmpty()) radioSessionSeenTitleKeys.add(tk)
    }
    while (radioSessionSeenIds.size > 160) {
      val first = radioSessionSeenIds.firstOrNull() ?: break
      radioSessionSeenIds.remove(first)
    }
    while (radioSessionSeenTitleKeys.size > 160) {
      val first = radioSessionSeenTitleKeys.firstOrNull() ?: break
      radioSessionSeenTitleKeys.remove(first)
    }
  }

  /**
   * Starts (or resumes) an endless Private Radio session.
   * Reuses the 2-hour cached stream unless [forceRefresh] is true or the cache is absent/expired.
   */
  fun startPrivateRadio(forceRefresh: Boolean = false) {
    val engine = privateRadioEngine ?: return
    syncActiveRadioChannelCache()
    if (!forceRefresh) {
      val cached = privateRadioChannelCache?.getFresh()
      if (cached != null) {
        privateRadioJob?.cancel()
        privateRadioJob = null
        appLogRepository?.log(
          LogLevel.INFO,
          LogCategory.RADIO,
          "Radio",
          "Resumed cached Private Radio (${cached.tracks.size} tracks, index=${cached.currentIndex})",
        )
        launchRadioBatch(
          tracks = cached.tracks,
          startIndex = cached.currentIndex,
          persistNewCacheEntry = false,
        )
        return
      }
    }
    privateRadioJob?.cancel()
    val excludeIds = HashSet<String>(radioSessionSeenIds)
    val excludeKeys = HashSet<String>(radioSessionSeenTitleKeys)
    if (forceRefresh) {
      privateRadioChannelCache?.getFresh()?.tracks?.forEach { t ->
        excludeIds.add(t.id)
        val tk = TasteProfileRepository.trackTitleKey(t)
        if (tk.isNotEmpty()) excludeKeys.add(tk)
      }
    }
    _state.update {
      it.copy(
        privateRadioLoading = true,
        privateRadioError = null,
      )
    }
    privateRadioJob = scope.launch {
      val startNs = System.nanoTime()
      try {
        var batch = engine.generateBatch(
          batchSize = PrivateRadioEngine.DEFAULT_BATCH_SIZE,
          excludeTrackIds = excludeIds,
          excludeTitleKeys = excludeKeys,
        )
        if (batch.tracks.isEmpty() && excludeIds.isNotEmpty()) {
          radioSessionSeenIds.clear()
          radioSessionSeenTitleKeys.clear()
          batch = engine.generateBatch(batchSize = PrivateRadioEngine.DEFAULT_BATCH_SIZE)
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        if (batch.tracks.isEmpty()) {
          appLogRepository?.log(
            LogLevel.WARN,
            LogCategory.RADIO,
            "Radio",
            "Private Radio returned empty batch (${elapsedMs}ms)",
          )
          _state.update {
            it.copy(
              privateRadioLoading = false,
              privateRadioError = "empty",
            )
          }
          return@launch
        }
        val srcMix = batch.tracks.groupingBy { it.source }.eachCount()
        appLogRepository?.log(
          LogLevel.INFO,
          LogCategory.RADIO,
          "Radio",
          "Started Private Radio (${batch.tracks.size} tracks, sources=$srcMix, ${elapsedMs}ms)",
        )
        launchRadioBatch(batch.tracks, startIndex = 0, persistNewCacheEntry = true)
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        appLogRepository?.log(
          LogLevel.ERROR,
          LogCategory.RADIO,
          "Radio",
          "Private Radio start failed: ${e.message ?: e.javaClass.simpleName}",
          e,
        )
        _state.update {
          it.copy(
            privateRadioLoading = false,
            privateRadioError = e.message ?: "error",
          )
        }
      }
    }
  }

  private fun launchRadioBatch(
    tracks: List<MusicTrack>,
    startIndex: Int = 0,
    persistNewCacheEntry: Boolean = true,
  ) {
    val safeStart = startIndex.coerceIn(0, (tracks.size - 1).coerceAtLeast(0))
    rememberRadioSessionTracks(tracks)
    if (persistNewCacheEntry) {
      privateRadioChannelCache?.put(
        CachedRadioChannel(
          tracks = tracks,
          currentIndex = safeStart,
          generatedAtMs = System.currentTimeMillis(),
        ),
      )
    } else {
      privateRadioChannelCache?.updateProgress(tracks, safeStart)
    }
    _state.update {
      it.copy(
        isPrivateRadioActive = true,
        privateRadioLoading = false,
        privateRadioError = null,
      )
    }
    playAtIndex(tracks, safeStart, forceRefreshUrl = false)
  }

  /**
   * One-tap Private Radio toggle:
   * - If Private Radio is already active: toggles play/pause immediately.
   * - Otherwise starts Private Radio (0-latency via 2-hour cache when fresh, or generates a fresh batch).
   */
  fun togglePrivateRadio() {
    val st = _state.value
    if (st.isPrivateRadioActive) {
      togglePlayPause()
      return
    }
    if (st.privateRadioLoading) return
    startPrivateRadio(forceRefresh = false)
  }

  /**
   * Explicitly dislikes the active Private Radio track (or a specific track),
   * records strong negative feedback, removes it from the radio cache, and advances if playing.
   */
  fun dislikeRadioTrack(targetTrack: MusicTrack? = null): DislikedRadioTrack? {
    val st = _state.value
    val track = targetTrack ?: st.currentTrack ?: return null
    val entry = tasteProfileRepository?.recordDislike(track)
    privateRadioChannelCache?.removeTrack(track.id, TasteProfileRepository.trackTitleKey(track))
    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.RADIO,
      "Radio",
      "Disliked [${track.source}] ${track.name} (activeRadio=${st.isPrivateRadioActive})",
    )
    if (!st.isPrivateRadioActive) return entry

    val removedIdx = st.queue.indexOfFirst { it.id == track.id }
    val updatedQueue = if (removedIdx >= 0) {
      st.queue.toMutableList().apply { removeAt(removedIdx) }
    } else {
      st.queue
    }
    val isDislikingCurrent = st.currentTrack?.id == track.id

    if (isDislikingCurrent) {
      if (updatedQueue.isEmpty()) {
        _state.update { it.copy(queue = emptyList(), currentIndex = -1) }
        startPrivateRadio(forceRefresh = true)
      } else {
        val nextIdx = (if (removedIdx >= 0) removedIdx else st.currentIndex).coerceIn(0, updatedQueue.lastIndex)
        playAtIndex(updatedQueue, nextIdx, forceRefreshUrl = false)
      }
    } else if (removedIdx >= 0) {
      val adjustedCurrentIdx = when {
        removedIdx < st.currentIndex -> (st.currentIndex - 1).coerceAtLeast(0)
        else -> st.currentIndex.coerceIn(0, (updatedQueue.size - 1).coerceAtLeast(0))
      }
      _state.update {
        it.copy(
          queue = updatedQueue,
          currentIndex = adjustedCurrentIdx,
        )
      }
      syncActiveRadioChannelCache()
      scheduleNextTrackPrefetch()
      maybeRefillPrivateRadioQueue()
    }
    return entry
  }

  fun onTrackFavoritedInUi(track: MusicTrack, nowFavorite: Boolean) {
    if (nowFavorite && _state.value.isPrivateRadioActive) {
      tasteProfileRepository?.recordPositiveSignal(track, strong = true)
    }
  }

  private fun reportRadioImplicitFeedback(previousTrack: MusicTrack?, fromTrackEnd: Boolean) {
    val repo = tasteProfileRepository ?: return
    val st = _state.value
    if (!st.isPrivateRadioActive || st.isPlayingPlayLater || previousTrack == null) return
    val prog = _progress.value
    val dur = if (prog.durationSec > 0.0) prog.durationSec else previousTrack.durationSec
    when (classifyRadioFeedback(fromTrackEnd, prog.positionSec, dur)) {
      RadioImplicitFeedback.COMPLETION -> repo.recordPositiveSignal(previousTrack, strong = false)
      RadioImplicitFeedback.EARLY_SKIP -> repo.recordEarlySkip(previousTrack)
      RadioImplicitFeedback.NEUTRAL -> Unit
    }
  }

  private fun maybeRefillPrivateRadioQueue() {
    val engine = privateRadioEngine ?: return
    val st = _state.value
    if (!shouldRefillRadioQueue(st.isPrivateRadioActive, st.privateRadioLoading, st.queue.size, st.currentIndex)) {
      return
    }
    if (privateRadioJob?.isActive == true) return
    _state.update { it.copy(privateRadioLoading = true) }
    privateRadioJob = scope.launch {
      try {
        val excludeIds = HashSet<String>(radioSessionSeenIds.size + st.queue.size).apply {
          addAll(radioSessionSeenIds)
          st.queue.forEach { add(it.id) }
        }
        val excludeKeys = HashSet<String>(radioSessionSeenTitleKeys.size + st.queue.size).apply {
          addAll(radioSessionSeenTitleKeys)
          st.queue.forEach { t ->
            val tk = TasteProfileRepository.trackTitleKey(t)
            if (tk.isNotEmpty()) add(tk)
          }
        }
        val batch = engine.generateBatch(
          batchSize = PrivateRadioEngine.DEFAULT_BATCH_SIZE,
          excludeTrackIds = excludeIds,
          excludeTitleKeys = excludeKeys,
        )
        val live = _state.value
        if (!live.isPrivateRadioActive) {
          _state.update { it.copy(privateRadioLoading = false) }
          return@launch
        }
        if (batch.tracks.isNotEmpty()) {
          rememberRadioSessionTracks(batch.tracks)
          val merged = mergeAndTrimRadioQueue(
            existingQueue = live.queue,
            currentIndex = live.currentIndex,
            incomingTracks = batch.tracks,
          )
          _state.update {
            it.copy(
              queue = merged.queue,
              currentIndex = merged.currentIndex,
              privateRadioLoading = false,
            )
          }
          syncActiveRadioChannelCache()
          scheduleNextTrackPrefetch()
          appLogRepository?.log(
            LogLevel.INFO,
            LogCategory.RADIO,
            "Radio",
            "Refilled Private Radio queue (+${batch.tracks.size}, total=${merged.queue.size})",
          )
        } else {
          _state.update { it.copy(privateRadioLoading = false) }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        appLogRepository?.log(
          LogLevel.WARN,
          LogCategory.RADIO,
          "Radio",
          "Private Radio refill failed: ${e.message ?: e.javaClass.simpleName}",
          e,
        )
        _state.update { it.copy(privateRadioLoading = false) }
      }
    }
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
    val updatedLater = appendPlayLaterTrack(s.playLaterQueue, track)
    _state.update { it.copy(playLaterQueue = updatedLater) }
    persistPlaybackSnapshot(sync = false)
    scheduleNextTrackPrefetch()
  }

  fun playFromPlayLaterIndex(index: Int) {
    val s = _state.value
    val target = s.playLaterQueue.getOrNull(index) ?: return
    val remaining = s.playLaterQueue.toMutableList().apply { removeAt(index) }
    playTrackInternal(
      queue = s.queue,
      index = s.currentIndex,
      track = target,
      playLaterQueue = remaining,
      isPlayingPlayLater = true,
      forceRefreshUrl = false,
    )
  }

  fun removeFromPlayLater(trackId: String) {
    val s = _state.value
    val updated = s.playLaterQueue.filterNot { it.id == trackId }
    if (updated.size == s.playLaterQueue.size) return
    _state.update { it.copy(playLaterQueue = updated) }
    persistPlaybackSnapshot(sync = false)
    scheduleNextTrackPrefetch()
  }

  fun clearPlayLater() {
    if (_state.value.playLaterQueue.isEmpty()) return
    _state.update { it.copy(playLaterQueue = emptyList()) }
    persistPlaybackSnapshot(sync = false)
    scheduleNextTrackPrefetch()
  }

  fun switchTrackSource(originalTrack: MusicTrack, targetTrack: MusicTrack) {
    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.PLAYBACK,
      "Source",
      "Manual source switch: [${originalTrack.source}] ${originalTrack.name} -> [${targetTrack.source}]",
    )
    val s = _state.value
    val cur = s.currentTrack
    if (cur != null && cur.id == originalTrack.id) {
      if (s.isPlayingPlayLater) {
        playTrackInternal(
          queue = s.queue,
          index = s.currentIndex,
          track = targetTrack,
          playLaterQueue = s.playLaterQueue,
          isPlayingPlayLater = true,
          forceRefreshUrl = true,
        )
        return
      }
      if (s.currentIndex in s.queue.indices) {
        val updatedQueue = s.queue.toMutableList()
        updatedQueue[s.currentIndex] = targetTrack
        shuffleEngine.onTrackReplacedAt(updatedQueue, s.currentIndex)
        playAtIndex(
          updatedQueue,
          s.currentIndex,
          forceRefreshUrl = true,
          shuffleSyncMode = ShuffleSyncMode.ALREADY_ALIGNED,
        )
        return
      }
    }
    playTrack(targetTrack, listOf(targetTrack))
  }

  fun switchPlayQuality(targetQuality: String) {
    settingsRepository.update { it.copy(playQuality = targetQuality) }
    val st = _state.value
    val track = st.currentTrack ?: return
    if (track.isLocal || resolveLocalPlayableUri(track) != null) return

    val shouldAutoPlay = st.isPlaying || st.isBuffering || st.isLoadingUrl
    val mySeq = playRequestSeq.incrementAndGet()
    playJob?.cancel()
    cancelAutoSkip(clearUiFlag = true)
    _state.update { it.copy(isSwitchingQuality = true, isLoadingUrl = false) }
    playJob = scope.launch {
      val loadStartNs = System.nanoTime()
      try {
        val ctrl = awaitController()
        val stream = resolveWithCrossSourceFallback(
          track = track,
          preferredQuality = targetQuality,
          forceRefresh = true,
          reasonTag = "quality",
        )
        val resolved = stream.resolved
        val effectiveTrack = stream.effectiveTrack
        if (playRequestSeq.get() != mySeq || _state.value.currentTrack?.id != track.id) return@launch
        if (resolved.actualQuality == _state.value.activeQuality &&
          effectiveTrack.source == _state.value.resolvedSource &&
          resolved.apiId == _state.value.resolvedApiId.orEmpty()
        ) {
          return@launch
        }
        val cacheKey = buildMediaCacheKey(effectiveTrack, resolved.actualQuality, resolved.apiId)
        PlayerMediaCache.removeResourceSuspending(cacheKey)
        recordMediaCacheEntry(track, targetQuality, resolved, effectiveTrack, cacheKey)
        withContext(Dispatchers.Main) {
          if (playRequestSeq.get() != mySeq || _state.value.currentTrack?.id != track.id) return@withContext
          pendingRestoreTrackId = null
          pendingRestorePositionSec = 0.0
          val resumePosSec = ctrl.getPositionSec().takeIf { it > 0.0 } ?: _progress.value.positionSec
          ctrl.loadTrack(
            url = resolved.url,
            userAgent = null,
            headers = null,
            cacheKey = cacheKey,
            durationSec = track.durationSec,
            startTimeSec = resumePosSec.coerceAtLeast(0.0),
            autoPlay = shouldAutoPlay,
            trackId = track.id,
          )
          _state.update {
            it.copy(
              activeQuality = resolved.actualQuality,
              resolvedSource = effectiveTrack.source,
              resolvedApiId = stream.apiId.takeIf { id -> id.isNotBlank() },
              resolvedApiName = stream.apiName.takeIf { n -> n.isNotBlank() },
              statusHint = buildAutoSwitchStatusHint(track.source, stream),
              audioFormat = null,
              errorMessage = null,
            )
          }
          val elapsedMs = (System.nanoTime() - loadStartNs) / 1_000_000L
          val apiSuffix = stream.apiName.takeIf { it.isNotBlank() }?.let { " via $it" }.orEmpty()
          val switchFlags = buildList {
            if (stream.switchedApi) add("api")
            if (stream.switchedPlatform) add("${track.source}->${effectiveTrack.source}")
            if (stream.upgradedQuality) add("upgraded")
          }.takeIf { it.isNotEmpty() }?.joinToString(",", prefix = " [auto:", postfix = "]").orEmpty()
          appLogRepository?.log(
            LogLevel.INFO,
            LogCategory.PLAYBACK,
            "Quality",
            "Switched quality for [${effectiveTrack.source}] ${track.name}: ${st.activeQuality ?: "?"} -> ${resolved.actualQuality}$apiSuffix$switchFlags (${elapsedMs}ms)",
          )
        }
        scheduleNextTrackPrefetch()
      } catch (e: TimeoutCancellationException) {
        appLogRepository?.log(
          LogLevel.WARN,
          LogCategory.PLAYBACK,
          "Quality",
          "Quality switch ($targetQuality) timeout for ${track.name}: ${e.message}",
        )
        if (playRequestSeq.get() == mySeq) {
          _state.update { it.copy(errorMessage = e.message ?: "Quality switch timeout") }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        appLogRepository?.log(
          LogLevel.WARN,
          LogCategory.PLAYBACK,
          "Quality",
          "Quality switch ($targetQuality) failed for ${track.name}: ${e.message ?: e.javaClass.simpleName}",
        )
      } finally {
        if (playRequestSeq.get() == mySeq) {
          _state.update { it.copy(isSwitchingQuality = false) }
        }
      }
    }
  }

  fun startSleepTimer(minutes: Int, waitTrackEnd: Boolean = false) {
    val clampedMin = minutes.coerceIn(1, 240)
    val totalSec = clampedMin * 60
    sleepTimerJob?.cancel()
    _sleepTimerRemainingSec.value = totalSec
    _state.update {
      it.copy(
        sleepTimerTotalMinutes = clampedMin,
        sleepTimerWaitTrackEnd = waitTrackEnd,
      )
    }
    if (waitTrackEnd && totalSec <= 3) {
      cancelNextTrackPrefetchAndClearQueue()
    }
    val deadlineMs = SystemClock.elapsedRealtime() + totalSec * 1_000L
    sleepTimerJob = scope.launch {
      var clearedQueueForTimer = false
      while (isActive) {
        val leftMs = deadlineMs - SystemClock.elapsedRealtime()
        val left = ((leftMs + 999L) / 1_000L).toInt().coerceAtLeast(0)
        _sleepTimerRemainingSec.value = left
        if (_state.value.sleepTimerWaitTrackEnd && left <= 3 && !clearedQueueForTimer) {
          clearedQueueForTimer = true
          cancelNextTrackPrefetchAndClearQueue()
        }
        if (left <= 0) break
        delay(minOf(1_000L, leftMs.coerceAtLeast(50L)))
      }
      if (!isActive) return@launch
      val st = _state.value
      if (st.sleepTimerWaitTrackEnd && (st.isPlaying || st.isBuffering || st.isLoadingUrl)) {
        // Hold at 0s until playback-track-ended arrives; clear gapless next track so ExoPlayer stops at EOF
        if (!clearedQueueForTimer) cancelNextTrackPrefetchAndClearQueue()
        return@launch
      }
      _sleepTimerRemainingSec.value = null
      _state.update {
        it.copy(sleepTimerTotalMinutes = null, sleepTimerWaitTrackEnd = false)
      }
      withContext(Dispatchers.Main) {
        binder?.controller?.pause()
      }
    }
  }

  fun setSleepTimerWaitTrackEnd(wait: Boolean) {
    _state.update { it.copy(sleepTimerWaitTrackEnd = wait) }
    val remaining = _sleepTimerRemainingSec.value
    if (wait && remaining != null && remaining <= 3) {
      cancelNextTrackPrefetchAndClearQueue()
    } else if (!wait && remaining == 0) {
      cancelSleepTimer()
      scope.launch(Dispatchers.Main) {
        binder?.controller?.pause()
      }
    }
  }

  fun cancelSleepTimer() {
    sleepTimerJob?.cancel()
    sleepTimerJob = null
    _sleepTimerRemainingSec.value = null
    _state.update {
      it.copy(sleepTimerTotalMinutes = null, sleepTimerWaitTrackEnd = false)
    }
    val st = _state.value
    if (st.currentTrack != null && st.isPlaying) {
      scheduleNextTrackPrefetch()
    }
  }

  private fun cancelAutoSkip(clearUiFlag: Boolean = true) {
    autoSkipJob?.cancel()
    autoSkipJob = null
    if (clearUiFlag && _state.value.isAutoSkipping) {
      _state.update { it.copy(isAutoSkipping = false) }
    }
  }

  private fun resetAutoSkipStreak() {
    consecutiveAutoSkips = 0
    failedTrackIdsInStreak.clear()
  }

  private fun isUserApiReadyWithMusicUrl(): Boolean =
    userApiRepository.hasAnyUsableApiForMusicUrl()

  private fun handlePlaybackFailure(
    failedTrack: MusicTrack?,
    reason: String,
    isLocalTrack: Boolean,
  ) {
    if (failedTrack == null) {
      cancelAutoSkip(clearUiFlag = false)
      _state.update {
        it.copy(
          isLoadingUrl = false,
          isSwitchingQuality = false,
          isPlaying = false,
          isBuffering = false,
          isAutoSkipping = false,
          errorMessage = reason,
        )
      }
      syncPolling(false)
      syncWidgetState(partialOnly = false)
      return
    }
    if (_state.value.currentTrack?.id != failedTrack.id) return

    cancelAutoSkip(clearUiFlag = false)
    failedTrackIdsInStreak.add(failedTrack.id)

    val st = _state.value
    val effMode = effectivePlayMode(st)
    val preferredRandomProbe = if (effMode == PlayMode.RANDOM) {
      shuffleEngine.peekNextValidIndex(
        queue = st.queue,
        currentIndex = st.currentIndex,
        failedTrackIds = failedTrackIdsInStreak + failedTrack.id,
        lastPlayedAtByTrackId = currentLastPlayedAtMap(),
      )
    } else {
      null
    }
    val decision = resolveAutoSkipDecision(
      queue = st.queue,
      currentIndex = st.currentIndex,
      currentTrack = failedTrack,
      isPlayingPlayLater = st.isPlayingPlayLater,
      playLaterQueue = st.playLaterQueue,
      playMode = effMode,
      consecutiveAutoSkips = consecutiveAutoSkips,
      failedTrackIds = failedTrackIdsInStreak,
      maxConsecutiveAutoSkips = MAX_CONSECUTIVE_AUTO_SKIPS,
      isLocalTrack = isLocalTrack,
      isUserApiReadyWithMusicUrl = isUserApiReadyWithMusicUrl(),
      preferredRandomIndex = preferredRandomProbe,
    )

    if (decision.next != null) {
      _state.update {
        it.copy(
          isLoadingUrl = false,
          isSwitchingQuality = false,
          isPlaying = false,
          isBuffering = false,
          isAutoSkipping = true,
          errorMessage = reason,
        )
      }
      syncPolling(false)
      syncWidgetState(partialOnly = false)
      appLogRepository?.log(
        LogLevel.WARN,
        LogCategory.PLAYBACK,
        "AutoSkip",
        "Will skip [${failedTrack.source}] ${failedTrack.name} in ${AUTO_SKIP_DELAY_MS}ms (attempt ${consecutiveAutoSkips + 1}/$MAX_CONSECUTIVE_AUTO_SKIPS): $reason",
      )
      _notices.tryEmit(
        PlaybackNotice.AutoSkipping(
          trackName = failedTrack.name,
          reason = reason,
        ),
      )
      autoSkipJob = scope.launch {
        delay(AUTO_SKIP_DELAY_MS)
        val live = _state.value
        if (!isActive || live.currentTrack?.id != failedTrack.id || !live.isAutoSkipping) return@launch
        val lastPlayedSnapshot = currentLastPlayedAtMap()
        val liveEffMode = effectivePlayMode(live)
        val preferredRandomSkip = if (liveEffMode == PlayMode.RANDOM) {
          shuffleEngine.peekNextValidIndex(
            queue = live.queue,
            currentIndex = live.currentIndex,
            failedTrackIds = failedTrackIdsInStreak + failedTrack.id,
            lastPlayedAtByTrackId = lastPlayedSnapshot,
          )
        } else {
          null
        }
        val freshDecision = resolveAutoSkipDecision(
          queue = live.queue,
          currentIndex = live.currentIndex,
          currentTrack = failedTrack,
          isPlayingPlayLater = live.isPlayingPlayLater,
          playLaterQueue = live.playLaterQueue,
          playMode = liveEffMode,
          consecutiveAutoSkips = consecutiveAutoSkips,
          failedTrackIds = failedTrackIdsInStreak,
          maxConsecutiveAutoSkips = MAX_CONSECUTIVE_AUTO_SKIPS,
          isLocalTrack = isLocalTrack,
          isUserApiReadyWithMusicUrl = isUserApiReadyWithMusicUrl(),
          preferredRandomIndex = preferredRandomSkip,
        )
        val target = freshDecision.next
        if (target == null) {
          _state.update { it.copy(isAutoSkipping = false) }
          if (consecutiveAutoSkips > 0 && (
              freshDecision.stopReason == AutoSkipStopReason.REACHED_LIMIT ||
                freshDecision.stopReason == AutoSkipStopReason.ALL_CANDIDATES_FAILED
              )
          ) {
            _notices.tryEmit(PlaybackNotice.AutoSkipStopped(reason = reason))
          }
          return@launch
        }
        consecutiveAutoSkips += 1
        val syncedRandom = !target.fromPlayLater && liveEffMode == PlayMode.RANDOM
        if (syncedRandom) {
          shuffleEngine.commitAdvanceTo(
            queue = live.queue,
            currentIndex = live.currentIndex,
            targetIndex = target.nextQueueIndex,
            lastPlayedAtByTrackId = lastPlayedSnapshot,
          )
        }
        playTrackInternal(
          queue = live.queue,
          index = target.nextQueueIndex,
          track = target.track,
          playLaterQueue = target.nextPlayLaterQueue,
          isPlayingPlayLater = target.fromPlayLater,
          forceRefreshUrl = false,
          resetAutoSkipStreak = false,
          shuffleSyncMode = if (syncedRandom) ShuffleSyncMode.ALREADY_ALIGNED else ShuffleSyncMode.USER_SELECT,
        )
      }
    } else {
      _state.update {
        it.copy(
          isLoadingUrl = false,
          isSwitchingQuality = false,
          isPlaying = false,
          isBuffering = false,
          isAutoSkipping = false,
          errorMessage = reason,
        )
      }
      syncPolling(false)
      syncWidgetState(partialOnly = false)
      if (consecutiveAutoSkips > 0 && (
          decision.stopReason == AutoSkipStopReason.REACHED_LIMIT ||
            decision.stopReason == AutoSkipStopReason.ALL_CANDIDATES_FAILED
          )
      ) {
        _notices.tryEmit(PlaybackNotice.AutoSkipStopped(reason = reason))
      }
    }
  }

  private fun replayCurrentTrack(
    forceRefreshUrl: Boolean,
    startTimeSec: Double = 0.0,
    resetAutoSkipStreak: Boolean = true,
    evictMediaCache: Boolean = forceRefreshUrl,
    excludedPairs: Set<Pair<String, String>> = emptySet(),
  ) {
    val st = _state.value
    val track = st.currentTrack ?: return
    if (st.isPlayingPlayLater || st.currentIndex !in st.queue.indices) {
      playTrackInternal(
        queue = st.queue,
        index = st.currentIndex,
        track = track,
        playLaterQueue = st.playLaterQueue,
        isPlayingPlayLater = st.isPlayingPlayLater,
        forceRefreshUrl = forceRefreshUrl,
        startTimeSec = startTimeSec,
        resetAutoSkipStreak = resetAutoSkipStreak,
        shuffleSyncMode = ShuffleSyncMode.ALREADY_ALIGNED,
        evictMediaCache = evictMediaCache,
        excludedPairs = excludedPairs,
      )
    } else {
      playAtIndex(
        st.queue,
        st.currentIndex,
        forceRefreshUrl = forceRefreshUrl,
        startTimeSec = startTimeSec,
        resetAutoSkipStreak = resetAutoSkipStreak,
        shuffleSyncMode = ShuffleSyncMode.ALREADY_ALIGNED,
        evictMediaCache = evictMediaCache,
        excludedPairs = excludedPairs,
      )
    }
  }

  private fun playAtIndex(
    queue: List<MusicTrack>,
    index: Int,
    forceRefreshUrl: Boolean,
    startTimeSec: Double = 0.0,
    resetAutoSkipStreak: Boolean = true,
    shuffleSyncMode: ShuffleSyncMode = ShuffleSyncMode.USER_SELECT,
    evictMediaCache: Boolean = forceRefreshUrl,
    excludedPairs: Set<Pair<String, String>> = emptySet(),
  ) {
    val track = queue.getOrNull(index) ?: return
    playTrackInternal(
      queue = queue,
      index = index,
      track = track,
      playLaterQueue = _state.value.playLaterQueue,
      isPlayingPlayLater = false,
      forceRefreshUrl = forceRefreshUrl,
      startTimeSec = startTimeSec,
      resetAutoSkipStreak = resetAutoSkipStreak,
      shuffleSyncMode = shuffleSyncMode,
      evictMediaCache = evictMediaCache,
      excludedPairs = excludedPairs,
    )
  }

  private fun playTrackInternal(
    queue: List<MusicTrack>,
    index: Int,
    track: MusicTrack,
    playLaterQueue: List<MusicTrack>,
    isPlayingPlayLater: Boolean,
    forceRefreshUrl: Boolean,
    startTimeSec: Double = 0.0,
    resetAutoSkipStreak: Boolean = true,
    shuffleSyncMode: ShuffleSyncMode = ShuffleSyncMode.USER_SELECT,
    evictMediaCache: Boolean = forceRefreshUrl,
    excludedPairs: Set<Pair<String, String>> = emptySet(),
  ) {
    val initialPos = startTimeSec.coerceAtLeast(0.0)
    pendingRestoreTrackId = null
    pendingRestorePositionSec = 0.0
    if (isPlayingPlayLater) {
      if (_state.value.playMode == PlayMode.RANDOM || shuffleEngine.isMatchingQueue(queue)) {
        shuffleEngine.markPlayedIfUpcoming(queue, track.id)
      }
    } else if (shuffleSyncMode == ShuffleSyncMode.USER_SELECT) {
      if (_state.value.playMode == PlayMode.RANDOM || shuffleEngine.isMatchingQueue(queue)) {
        shuffleEngine.selectIndex(queue, index, currentLastPlayedAtMap())
      } else {
        shuffleEngine.clear()
      }
    }
    cancelAutoSkip(clearUiFlag = false)
    if (resetAutoSkipStreak) {
      resetAutoSkipStreak()
    }
    val mySeq = playRequestSeq.incrementAndGet()
    cancelNextTrackPrefetchAndClearQueue()
    playJob?.cancel()
    lyricJob?.cancel()
    paletteJob?.cancel()
    if (!forceRefreshUrl) {
      retriedRefreshForTrackId = null
      failedPlaybackPairsByTrackId.remove(track.id)
    }
    playlistRepository.recordPlayedTrack(track)
    lastWidgetLyric = ""
    _activeLyricIndex.value = -1

    _state.update {
      it.copy(
        queue = queue,
        currentIndex = index,
        playLaterQueue = playLaterQueue,
        isPlayingPlayLater = isPlayingPlayLater,
        currentTrack = track,
        isLoadingUrl = false,
        isSwitchingQuality = false,
        isAutoSkipping = false,
        activeQuality = null,
        resolvedSource = track.source,
        resolvedApiId = null,
        resolvedApiName = null,
        statusHint = null,
        errorMessage = null,
        audioFormat = null,
        lyrics = emptyList(),
        lyricOffsetMs = 0,
        romaLyrics = emptyMap(),
      )
    }
    _progress.value = PlaybackProgressState(
      positionSec = initialPos,
      durationSec = track.durationSec,
      bufferedSec = 0.0,
    )
    persistPlaybackSnapshot(sync = false, forcePositionSec = initialPos)
    syncActiveRadioChannelCache()
    maybeRefillPrivateRadioQueue()

    lyricJob = scope.launch(Dispatchers.IO) {
      loadLyricsForTrack(track)
    }
    paletteJob = scope.launch(Dispatchers.IO) {
      loadCoverPaletteForTrack(track)
    }

    playJob = scope.launch {
      val loadStartNs = System.nanoTime()
      try {
        val ctrl = awaitController()
        val preferredQuality = settingsRepository.settings.value.playQuality
        val localPlayable = resolveLocalPlayableUri(track)
        val cachedHit = if (localPlayable == null && !forceRefreshUrl) {
          findCachedPlaybackHit(track, preferredQuality)
        } else {
          null
        }
        var recoveryCacheKeyOverride: String? = null
        val fromMediaCache = cachedHit != null
        var autoSwitchStream: ResolvedTrackStream? = null
        val (resolved, effectiveTrack) = when {
          localPlayable != null -> {
            ResolvedMusicUrl(
              url = localPlayable,
              actualQuality = track.localExt?.uppercase(Locale.ROOT)?.ifBlank { null } ?: "LOCAL",
            ) to track.copy(source = if (track.source == "local") "local" else track.source)
          }
          cachedHit != null -> {
            recoveryCacheKeyOverride = cachedHit.cacheKey
            cachedHit.resolved to cachedHit.effectiveTrack
          }
          else -> {
            _state.update { cur ->
              if (playRequestSeq.get() == mySeq && cur.currentTrack?.id == track.id) {
                cur.copy(isLoadingUrl = true)
              } else {
                cur
              }
            }
            try {
              val stream = resolveWithCrossSourceFallback(
                track = track,
                preferredQuality = preferredQuality,
                forceRefresh = forceRefreshUrl,
                excludedPairs = excludedPairs,
                reasonTag = "play",
              )
              autoSwitchStream = stream
              stream.resolved to stream.effectiveTrack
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
        }
        val artUrl = track.img?.takeIf { it.isNotBlank() }
          ?: effectiveTrack.img?.takeIf { it.isNotBlank() }
          ?: _state.value.currentTrack?.takeIf { it.id == track.id }?.img?.takeIf { it.isNotBlank() }
        val mediaCacheKey = when {
          localPlayable != null -> null
          recoveryCacheKeyOverride != null -> recoveryCacheKeyOverride
          else -> buildMediaCacheKey(effectiveTrack, resolved.actualQuality, resolved.apiId)
        }
        if (evictMediaCache && !mediaCacheKey.isNullOrBlank()) {
          PlayerMediaCache.removeResourceSuspending(mediaCacheKey)
          removeMediaCacheIndexByCacheKey(mediaCacheKey)
        }
        if (localPlayable == null && !fromMediaCache && !mediaCacheKey.isNullOrBlank()) {
          recordMediaCacheEntry(track, preferredQuality, resolved, effectiveTrack, mediaCacheKey)
        }

        withContext(Dispatchers.Main) {
          if (playRequestSeq.get() != mySeq || _state.value.currentTrack?.id != track.id) return@withContext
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
          statsSessionTracker.onTrackSessionStarted(track.id, preserveIfSameTrack = forceRefreshUrl)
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
              resolvedApiId = resolved.apiId.takeIf { id -> id.isNotBlank() },
              resolvedApiName = resolved.apiName.takeIf { n -> n.isNotBlank() },
              statusHint = if (localPlayable == null) {
                autoSwitchStream?.let { s -> buildAutoSwitchStatusHint(track.source, s) }
                  ?: if (effectiveTrack.source != track.source) "${track.source} -> ${effectiveTrack.source}" else null
              } else null,
              errorMessage = null,
            )
          }
          val elapsedMs = (System.nanoTime() - loadStartNs) / 1_000_000L
          val srcDesc = if (localPlayable != null) {
            if (track.isLocal) "local" else "${track.source}/offline"
          } else {
            val baseSrc = if (effectiveTrack.source != track.source) {
              "${track.source}->${effectiveTrack.source}"
            } else {
              effectiveTrack.source
            }
            if (fromMediaCache) "$baseSrc/cache" else baseSrc
          }
          val apiSuffix = resolved.apiName.takeIf { it.isNotBlank() }?.let { " via $it" }.orEmpty()
          val switchSuffix = autoSwitchStream?.let { s ->
            buildList {
              if (s.switchedApi) add("api")
              if (s.switchedPlatform) add("platform")
              if (s.upgradedQuality) add("quality-upgrade")
            }.takeIf { it.isNotEmpty() }?.joinToString(",", prefix = " [auto:", postfix = "]").orEmpty()
          }.orEmpty()
          appLogRepository?.log(
            LogLevel.INFO,
            LogCategory.PLAYBACK,
            "Play",
            "Loaded [$srcDesc] ${track.name} (${resolved.actualQuality}$apiSuffix$switchSuffix, ${elapsedMs}ms)",
          )
          syncWidgetState(partialOnly = false)
        }
        scheduleNextTrackPrefetch()
        if (track.img.isNullOrBlank() && !artUrl.isNullOrBlank()) {
          paletteJob?.cancel()
          paletteJob = scope.launch(Dispatchers.IO) {
            loadCoverPaletteForTrack(track.copy(img = artUrl))
          }
        }
      } catch (e: TimeoutCancellationException) {
        appLogRepository?.log(
          LogLevel.ERROR,
          LogCategory.PLAYBACK,
          "Playback",
          "Timeout resolving/playing [${track.source}] ${track.name}: ${e.message}",
          e,
        )
        handlePlaybackFailure(
          failedTrack = track,
          reason = e.message ?: "Playback timeout",
          isLocalTrack = track.isLocal || resolveLocalPlayableUri(track) != null,
        )
      } catch (ce: CancellationException) {
        if (playRequestSeq.get() == mySeq) {
          _state.update { it.copy(isLoadingUrl = false) }
        }
        throw ce
      } catch (e: Exception) {
        appLogRepository?.log(
          LogLevel.ERROR,
          LogCategory.PLAYBACK,
          "Playback",
          "Failed to resolve/play [${track.source}] ${track.name}: ${e.message}",
          e,
        )
        handlePlaybackFailure(
          failedTrack = track,
          reason = e.message ?: "Playback failed",
          isLocalTrack = track.isLocal || resolveLocalPlayableUri(track) != null,
        )
      }
    }
  }

  private fun buildAutoSwitchStatusHint(
    originalSource: String,
    stream: ResolvedTrackStream,
  ): String? {
    val parts = ArrayList<String>(2)
    if (stream.effectiveTrack.source != originalSource) {
      parts.add("$originalSource -> ${stream.effectiveTrack.source}")
    }
    if (stream.switchedApi && stream.apiName.isNotBlank()) {
      parts.add(stream.apiName)
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
  }

  private suspend fun resolveWithCrossSourceFallback(
    track: MusicTrack,
    preferredQuality: String,
    forceRefresh: Boolean,
    excludedPairs: Set<Pair<String, String>> = emptySet(),
    reasonTag: String = "play",
  ): ResolvedTrackStream {
    return userApiRepository.resolveMusicUrlWithAutoSwitch(
      track = track,
      preferredQuality = preferredQuality,
      musicSdkRegistry = musicSdkRegistry,
      forceRefresh = forceRefresh,
      excludedPairs = excludedPairs,
      reasonTag = reasonTag,
    )
  }

  private suspend fun loadLyricsForTrack(track: MusicTrack) {
    try {
      if (track.isLocal || trackDownloadManager.findLocalPlayablePathForTrack(track) != null) {
        val localLrc = loadLocalOrSiblingLyric(track)
        if (localLrc.isNotBlank()) {
          val (parsed, offsetMs) = parseLyricLines(localLrc, "")
          if (parsed.isNotEmpty() && _state.value.currentTrack?.id == track.id) {
            val activeIdx = findActiveLyricIndex(parsed, (_progress.value.positionSec * 1000.0).toInt() + offsetMs)
            _activeLyricIndex.value = activeIdx
            _state.update {
              it.copy(lyrics = parsed, lyricOffsetMs = offsetMs, romaLyrics = emptyMap())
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
                _activeLyricIndex.value = activeIdx
                _state.update {
                  it.copy(lyrics = parsed, lyricOffsetMs = offsetMs, romaLyrics = romaMap)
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
        _activeLyricIndex.value = activeIdx
        _state.update {
          it.copy(lyrics = parsed, lyricOffsetMs = offsetMs, romaLyrics = romaMap)
        }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      appLogRepository?.log(
        LogLevel.WARN,
        LogCategory.PLAYBACK,
        "Lyric",
        "Failed to load lyric for [${track.source}] ${track.name}: ${e.message ?: e.javaClass.simpleName}",
      )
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
    val downloaded = trackDownloadManager.findLocalPlayablePathForTrack(track) ?: return null
    return if (downloaded.startsWith("content://")) downloaded else Uri.fromFile(File(downloaded)).toString()
  }

  private fun loadLocalOrSiblingLyric(track: MusicTrack): String {
    track.localLyric?.takeIf { it.isNotBlank() }?.let { return it }
    val path = track.localFilePath ?: trackDownloadManager.findLocalPlayablePathForTrack(track) ?: return ""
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
        } catch (ce: CancellationException) {
          throw ce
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
            val updatedLater = state.playLaterQueue.map { lItem ->
              if (lItem.id == track.id && lItem.img.isNullOrBlank()) lItem.copy(img = img) else lItem
            }
            state.copy(currentTrack = updatedCur, queue = updatedQueue, playLaterQueue = updatedLater)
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
              isPlayingOverride = _state.value.isPlaying || _state.value.isBuffering || _state.value.isLoadingUrl,
            )
          }
        }
      }
    }
    if (_state.value.currentTrack?.id != track.id) return
    if (img.isNullOrBlank()) {
      lastPaletteCoverUrl = null
      if (_state.value.coverSeedColor != null || _state.value.coverPaletteColors != null) {
        _state.update { it.copy(coverSeedColor = null, coverPaletteColors = null) }
      }
      syncWidgetState(partialOnly = false)
      return
    }
    if (shouldReuseCoverPalette(lastPaletteCoverUrl, img, _state.value.coverSeedColor != null)) {
      syncWidgetState(partialOnly = false)
      return
    }
    try {
      val result = CoverArtworkRepository.extractCoverPalette(appContext, img)
      if (_state.value.currentTrack?.id != track.id) return
      if (result.isNeutral || result.seedRgb == null || result.colors.isEmpty()) {
        lastPaletteCoverUrl = null
        if (_state.value.coverSeedColor != null || _state.value.coverPaletteColors != null) {
          _state.update { it.copy(coverSeedColor = null, coverPaletteColors = null) }
        }
      } else {
        val seed = XmusicColorEngine.parseColor(result.seedRgb)
        val colors = result.colors.map { XmusicColorEngine.parseColor(it, seed) }
        lastPaletteCoverUrl = img
        if (_state.value.coverSeedColor != seed || _state.value.coverPaletteColors != colors) {
          _state.update { it.copy(coverSeedColor = seed, coverPaletteColors = colors) }
        }
      }
      syncWidgetState(partialOnly = false)
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Exception) {
      if (_state.value.currentTrack?.id == track.id) {
        lastPaletteCoverUrl = null
        if (_state.value.coverSeedColor != null || _state.value.coverPaletteColors != null) {
          _state.update { it.copy(coverSeedColor = null, coverPaletteColors = null) }
        }
        syncWidgetState(partialOnly = false)
      }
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
    cancelAutoSkip(clearUiFlag = true)
    val current = _state.value
    val track = current.currentTrack ?: return
    if (pendingRestoreTrackId == track.id && !current.isPlaying) {
      replayCurrentTrack(forceRefreshUrl = false, startTimeSec = pendingRestorePositionSec)
      return
    }
    if (current.errorMessage != null && !current.isPlaying) {
      replayCurrentTrack(forceRefreshUrl = true)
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
        persistPlaybackProgress(sync = false)
      } else if (!ctrl.hasActiveTrack()) {
        val prog = _progress.value
        val resumePos = prog.positionSec.takeIf {
          it > 0.0 && (prog.durationSec <= 5.0 || it < prog.durationSec - 2.0)
        } ?: 0.0
        replayCurrentTrack(forceRefreshUrl = false, startTimeSec = resumePos)
      } else {
        ctrl.play()
      }
    }
  }

  fun playNext(fromTrackEnd: Boolean = false) {
    val s = _state.value
    reportRadioImplicitFeedback(s.currentTrack, fromTrackEnd = fromTrackEnd)
    val effMode = effectivePlayMode(s)
    val willAdvanceRandom = s.playLaterQueue.isEmpty() && effMode == PlayMode.RANDOM && s.queue.isNotEmpty()
    val nextRandomIdx = if (willAdvanceRandom) {
      shuffleEngine.advanceNext(s.queue, s.currentIndex, currentLastPlayedAtMap())
    } else {
      null
    }
    val resolution = resolveNextTrack(
      queue = s.queue,
      currentIndex = s.currentIndex,
      currentTrack = s.currentTrack,
      isPlayingPlayLater = s.isPlayingPlayLater,
      playLaterQueue = s.playLaterQueue,
      playMode = effMode,
      fromTrackEnd = fromTrackEnd,
      plannedRandomIndex = nextRandomIdx,
    ) ?: return

    // Fast path for single-loop (and 1-track listLoop/random queues) on natural track end:
    // replay the already-loaded track in place from 0s without re-resolving URL, re-preparing
    // ExoPlayer, or clearing lyrics/cover palette.
    val isInPlaceSingleReplay = fromTrackEnd &&
      s.currentTrack != null &&
      resolution.track.id == s.currentTrack.id &&
      resolution.nextPlayLaterQueue == s.playLaterQueue &&
      s.errorMessage == null &&
      !s.isLoadingUrl &&
      !s.isSwitchingQuality &&
      pendingRestoreTrackId == null

    if (isInPlaceSingleReplay) {
      replayCurrentTrackInPlace(
        track = resolution.track,
        fallbackQueue = s.queue,
        fallbackIndex = resolution.nextQueueIndex,
        fallbackPlayLaterQueue = resolution.nextPlayLaterQueue,
        fallbackFromPlayLater = resolution.fromPlayLater,
        fallbackShuffleSyncMode = if (willAdvanceRandom && !resolution.fromPlayLater) {
          ShuffleSyncMode.ALREADY_ALIGNED
        } else {
          ShuffleSyncMode.USER_SELECT
        },
      )
      return
    }

    playTrackInternal(
      queue = s.queue,
      index = resolution.nextQueueIndex,
      track = resolution.track,
      playLaterQueue = resolution.nextPlayLaterQueue,
      isPlayingPlayLater = resolution.fromPlayLater,
      forceRefreshUrl = false,
      shuffleSyncMode = if (willAdvanceRandom && !resolution.fromPlayLater) {
        ShuffleSyncMode.ALREADY_ALIGNED
      } else {
        ShuffleSyncMode.USER_SELECT
      },
    )
  }

  private fun replayCurrentTrackInPlace(
    track: MusicTrack,
    fallbackQueue: List<MusicTrack>,
    fallbackIndex: Int,
    fallbackPlayLaterQueue: List<MusicTrack>,
    fallbackFromPlayLater: Boolean,
    fallbackShuffleSyncMode: ShuffleSyncMode,
  ) {
    retriedRefreshForTrackId = null
    playlistRepository.recordPlayedTrack(track)
    statsSessionTracker.onTrackSessionStarted(track.id, preserveIfSameTrack = false)
    lastWidgetLyric = ""
    _activeLyricIndex.value = -1
    _state.update {
      it.copy(
        errorMessage = null,
      )
    }
    _progress.value = _progress.value.copy(positionSec = 0.0)
    persistPlaybackProgress(sync = false, forcePositionSec = 0.0)
    syncActiveRadioChannelCache()

    scope.launch(Dispatchers.Main) {
      if (_state.value.currentTrack?.id != track.id) return@launch
      val replayed = binder?.controller?.replayFromStart() == true
      if (!replayed) {
        playTrackInternal(
          queue = fallbackQueue,
          index = fallbackIndex,
          track = track,
          playLaterQueue = fallbackPlayLaterQueue,
          isPlayingPlayLater = fallbackFromPlayLater,
          forceRefreshUrl = false,
          shuffleSyncMode = fallbackShuffleSyncMode,
        )
      }
    }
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
    if (anchorTrack == null || (st.queue.isEmpty() && st.playLaterQueue.isEmpty()) || (st.sleepTimerWaitTrackEnd && _sleepTimerRemainingSec.value == 0)) {
      return
    }
    val nextFromPlayLater = st.playLaterQueue.firstOrNull()
    val nextIdx: Int
    val nextTrack: MusicTrack
    val isFromPlayLater: Boolean
    if (nextFromPlayLater != null) {
      nextIdx = st.currentIndex
      nextTrack = nextFromPlayLater
      isFromPlayLater = true
    } else {
      if (st.queue.isEmpty()) return
      val effMode = effectivePlayMode(st)
      if (effMode == PlayMode.SINGLE_LOOP) {
        // Single-loop replays the current track from SimpleCache on playback-track-ended
        return
      }
      val plannedNext = if (effMode == PlayMode.RANDOM) {
        shuffleEngine.peekNextIndex(st.queue, st.currentIndex, currentLastPlayedAtMap())
      } else {
        null
      }

      val computed = computeNextQueueIndex(
        queueSize = st.queue.size,
        currentIndex = st.currentIndex,
        playMode = effMode,
        fromTrackEnd = true,
        plannedRandomIndex = plannedNext,
      )
      if (computed == null) {
        scope.launch(Dispatchers.Main) { binder?.controller?.clearNextTrack() }
        return
      }
      nextIdx = computed
      nextTrack = st.queue.getOrNull(computed) ?: return
      isFromPlayLater = false
    }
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
        val cachedHit = if (localPlayable == null) {
          findCachedPlaybackHit(nextTrack, preferredQuality)
        } else {
          null
        }
        val (resolved, effectiveTrack) = when {
          localPlayable != null -> {
            ResolvedMusicUrl(
              url = localPlayable,
              actualQuality = nextTrack.localExt?.uppercase(Locale.ROOT)?.ifBlank { null } ?: "LOCAL",
            ) to nextTrack.copy(source = if (nextTrack.source == "local") "local" else nextTrack.source)
          }
          cachedHit != null -> cachedHit.resolved to cachedHit.effectiveTrack
          else -> {
            val stream = resolveWithCrossSourceFallback(
              track = nextTrack,
              preferredQuality = preferredQuality,
              forceRefresh = false,
              reasonTag = "prefetch",
            )
            stream.resolved to stream.effectiveTrack
          }
        }
        if (_state.value.currentTrack?.id != anchorTrackId) return@launch
        val cacheKey = when {
          localPlayable != null -> null
          cachedHit != null -> cachedHit.cacheKey
          else -> buildMediaCacheKey(effectiveTrack, resolved.actualQuality, resolved.apiId)
        }
        if (localPlayable == null && cachedHit == null && !cacheKey.isNullOrBlank()) {
          recordMediaCacheEntry(nextTrack, preferredQuality, resolved, effectiveTrack, cacheKey)
        }
        preparedNextTrack = PreparedNextTrack(
          index = nextIdx,
          track = nextTrack,
          effectiveTrack = effectiveTrack,
          resolved = resolved,
          isLocal = localPlayable != null,
          fromPlayLater = isFromPlayLater,
          cacheKey = cacheKey,
          requestedQuality = preferredQuality,
        )
        // Let ExoPlayer's setNextTrack (CacheDataSource + DefaultLoadControl) be the sole
        // downloader into SimpleCache so a concurrent CacheWriter never steals the span lock
        // and triggers duplicate HTTP downloads.
        withContext(Dispatchers.Main) {
          val live = _state.value
          if (live.currentTrack?.id != anchorTrackId) return@withContext
          if (isFromPlayLater && live.playLaterQueue.firstOrNull()?.id != nextTrack.id) return@withContext
          if (!isFromPlayLater && live.playLaterQueue.isNotEmpty()) return@withContext
          if (live.sleepTimerWaitTrackEnd && _sleepTimerRemainingSec.value == 0) {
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
    if (st.sleepTimerWaitTrackEnd && _sleepTimerRemainingSec.value == 0) {
      cancelSleepTimer()
      scope.launch(Dispatchers.Main) { binder?.controller?.pause() }
      return
    }
    reportRadioImplicitFeedback(st.currentTrack, fromTrackEnd = true)
    val prepared = preparedNextTrack?.takeIf { it.track.id == nextTrackId }
    val matchingLaterIdx = st.playLaterQueue.indexOfFirst { it.id == nextTrackId }
    val fromPlayLater = when {
      prepared != null -> prepared.fromPlayLater && matchingLaterIdx >= 0
      else -> matchingLaterIdx == 0
    }
    val nextIdx: Int
    val track: MusicTrack
    val nextPlayLaterQueue: List<MusicTrack>
    if (fromPlayLater) {
      track = st.playLaterQueue[matchingLaterIdx]
      nextIdx = st.currentIndex
      nextPlayLaterQueue = st.playLaterQueue.toMutableList().apply { removeAt(matchingLaterIdx) }
    } else {
      val resolvedIdx = when {
        prepared != null && !prepared.fromPlayLater && prepared.index in st.queue.indices && st.queue[prepared.index].id == nextTrackId -> prepared.index
        else -> st.queue.indexOfFirst { it.id == nextTrackId }
      }
      if (resolvedIdx !in st.queue.indices) return
      nextIdx = resolvedIdx
      track = st.queue[resolvedIdx]
      nextPlayLaterQueue = st.playLaterQueue
    }

    cancelAutoSkip(clearUiFlag = false)
    resetAutoSkipStreak()
    lyricJob?.cancel()
    paletteJob?.cancel()
    prefetchJob?.cancel()
    prefetchJob = null
    preparedNextTrack = null
    retriedRefreshForTrackId = null
    lastWidgetLyric = ""

    if (fromPlayLater) {
      if (st.playMode == PlayMode.RANDOM || shuffleEngine.isMatchingQueue(st.queue)) {
        shuffleEngine.markPlayedIfUpcoming(st.queue, track.id)
      }
    } else if (st.playMode == PlayMode.RANDOM) {
      shuffleEngine.commitAdvanceTo(st.queue, st.currentIndex, nextIdx, currentLastPlayedAtMap())
    } else if (shuffleEngine.isMatchingQueue(st.queue)) {
      shuffleEngine.selectIndex(st.queue, nextIdx, currentLastPlayedAtMap())
    }

    playlistRepository.recordPlayedTrack(track)
    statsSessionTracker.onTrackSessionStarted(track.id, preserveIfSameTrack = false)
    if (prepared != null && !prepared.isLocal && !prepared.cacheKey.isNullOrBlank()) {
      recordMediaCacheEntry(
        track = track,
        requestedQuality = prepared.requestedQuality.ifBlank { prepared.resolved.actualQuality },
        resolved = prepared.resolved,
        effectiveTrack = prepared.effectiveTrack,
        cacheKey = prepared.cacheKey,
      )
    }

    val effectiveSource = when {
      prepared == null -> track.source
      prepared.isLocal && track.isLocal -> "local"
      else -> prepared.effectiveTrack.source
    }
    val artUrl = track.img?.takeIf { it.isNotBlank() }
      ?: prepared?.effectiveTrack?.img?.takeIf { it.isNotBlank() }

    _activeLyricIndex.value = -1
    _state.update {
      it.copy(
        currentIndex = nextIdx,
        playLaterQueue = nextPlayLaterQueue,
        isPlayingPlayLater = fromPlayLater,
        currentTrack = if (track.img.isNullOrBlank() && !artUrl.isNullOrBlank()) track.copy(img = artUrl) else track,
        isLoadingUrl = false,
        isSwitchingQuality = false,
        isAutoSkipping = false,
        activeQuality = prepared?.resolved?.actualQuality ?: it.activeQuality,
        resolvedSource = effectiveSource,
        resolvedApiId = prepared?.takeIf { p -> !p.isLocal }?.resolved?.apiId?.takeIf { id -> id.isNotBlank() },
        resolvedApiName = prepared?.takeIf { p -> !p.isLocal }?.resolved?.apiName?.takeIf { n -> n.isNotBlank() },
        audioFormat = binder?.controller?.getAudioFormat(),
        statusHint = if (prepared != null && !prepared.isLocal && prepared.effectiveTrack.source != track.source) {
          "${track.source} -> ${prepared.effectiveTrack.source}"
        } else null,
        errorMessage = null,
        lyrics = emptyList(),
        lyricOffsetMs = 0,
        romaLyrics = emptyMap(),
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
        isPlayingOverride = ctrl.isPlayingOrBuffering(),
      )
      ctrl.setFavoriteState(playlistRepository.isFavorite(track.id))
      syncWidgetState(partialOnly = false)
    }
    scheduleNextTrackPrefetch()
    syncActiveRadioChannelCache()
    maybeRefillPrivateRadioQueue()
  }

  fun playPrevious() {
    val s = _state.value
    if (s.queue.isEmpty()) return
    if (s.isPlayingPlayLater && s.currentIndex in s.queue.indices) {
      playAtIndex(
        s.queue,
        s.currentIndex,
        forceRefreshUrl = false,
        shuffleSyncMode = ShuffleSyncMode.ALREADY_ALIGNED,
      )
      return
    }
    if (s.isPrivateRadioActive) {
      if (s.currentIndex > 0) {
        playAtIndex(s.queue, s.currentIndex - 1, forceRefreshUrl = false)
      } else {
        seekTo(0.0)
      }
      return
    }
    if (s.playMode == PlayMode.RANDOM) {
      val prevRandomIdx = shuffleEngine.stepPrevious(s.queue, s.currentIndex, currentLastPlayedAtMap())
      if (prevRandomIdx != null) {
        playAtIndex(
          s.queue,
          prevRandomIdx,
          forceRefreshUrl = false,
          shuffleSyncMode = ShuffleSyncMode.ALREADY_ALIGNED,
        )
      } else {
        seekTo(0.0)
      }
      return
    }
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
    if (_activeLyricIndex.value != activeIdx) {
      _activeLyricIndex.value = activeIdx
    }
    persistPlaybackProgress(sync = false, forcePositionSec = clamped)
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
    if (nextMode == PlayMode.RANDOM) {
      val st = _state.value
      if (st.queue.isNotEmpty() && st.currentIndex in st.queue.indices) {
        shuffleEngine.ensureInitialized(st.queue, st.currentIndex, currentLastPlayedAtMap())
      }
    }
    persistPlaybackSnapshot(sync = false)
    scheduleNextTrackPrefetch()
  }

  fun toggleCurrentFavorite() {
    val track = _state.value.currentTrack ?: return
    val fav = playlistRepository.toggleFavorite(track)
    if (fav && _state.value.isPrivateRadioActive) {
      tasteProfileRepository?.recordPositiveSignal(track, strong = true)
    }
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
    val lyricText = forceLyric ?: st.lyrics.getOrNull(_activeLyricIndex.value)?.text.orEmpty()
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
        if (playing) {
          cancelAutoSkip(clearUiFlag = false)
          resetAutoSkipStreak()
        }
        _state.update {
          it.copy(
            isPlaying = playing,
            isBuffering = buffering,
            isAutoSkipping = if (playing) false else it.isAutoSkipping,
            errorMessage = if (playing) null else it.errorMessage,
          )
        }
        syncPolling(playing || buffering)
        if (!playing && !buffering) {
          persistPlaybackProgress(sync = false)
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
        if (event.evictCache && !event.cacheKey.isNullOrBlank()) {
          PlayerMediaCache.removeResourceAsync(event.cacheKey)
          removeMediaCacheIndexByCacheKey(event.cacheKey)
        }
        val isRemoteTrack = track != null && !track.isLocal && resolveLocalPlayableUri(track) == null
        val canAutoRefresh = event.code == "playback-source" &&
          isRemoteTrack &&
          retriedRefreshForTrackId != track!!.id
        val currentPair = if (track != null) {
          (s.resolvedApiId?.takeIf { it.isNotBlank() } ?: currentEffectiveApiId()) to (s.resolvedSource ?: track.source)
        } else {
          null
        }
        val failedPairs = if (track != null) {
          failedPlaybackPairsByTrackId.getOrPut(track.id) { LinkedHashSet() }
        } else {
          null
        }
        val canFailoverSource = event.code == "playback-source" &&
          isRemoteTrack &&
          !canAutoRefresh &&
          currentPair != null &&
          failedPairs != null &&
          failedPairs.size < 3 &&
          (settingsRepository.settings.value.autoSwitchApiSource || settingsRepository.settings.value.autoSwitchPlatform)
        if (canAutoRefresh) {
          retriedRefreshForTrackId = track!!.id
          val prog = _progress.value
          val ctrlPos = runCatching { binder?.controller?.getPositionSec() }.getOrNull() ?: 0.0
          val effectiveDur = prog.durationSec.takeIf { it.isFinite() && it > 0.0 } ?: track.durationSec
          val resumeSec = computeSourceErrorResumeSec(
            controllerPositionSec = ctrlPos,
            uiPositionSec = prog.positionSec,
            durationSec = effectiveDur,
          )
          appLogRepository?.log(
            LogLevel.WARN,
            LogCategory.PLAYBACK,
            "Player",
            "Source error (${event.code}, evictCache=${event.evictCache}) on ${track.name} at ${"%.1f".format(Locale.ROOT, resumeSec)}s, refreshing URL: ${event.message}",
          )
          replayCurrentTrack(
            forceRefreshUrl = true,
            startTimeSec = resumeSec,
            resetAutoSkipStreak = false,
            evictMediaCache = event.evictCache,
            excludedPairs = failedPairs?.toSet().orEmpty(),
          )
        } else if (canFailoverSource) {
          failedPairs!!.add(currentPair!!)
          userApiRepository.recordPlaybackError(currentPair.first, currentPair.second)
          val prog = _progress.value
          val ctrlPos = runCatching { binder?.controller?.getPositionSec() }.getOrNull() ?: 0.0
          val effectiveDur = prog.durationSec.takeIf { it.isFinite() && it > 0.0 } ?: track!!.durationSec
          val resumeSec = computeSourceErrorResumeSec(
            controllerPositionSec = ctrlPos,
            uiPositionSec = prog.positionSec,
            durationSec = effectiveDur,
          )
          appLogRepository?.log(
            LogLevel.WARN,
            LogCategory.PLAYBACK,
            "Player",
            "Stream failed after refresh on (${currentPair.first}/${currentPair.second}) for ${track!!.name}; auto-switching away (excluded=${failedPairs.size})",
          )
          replayCurrentTrack(
            forceRefreshUrl = true,
            startTimeSec = resumeSec,
            resetAutoSkipStreak = false,
            evictMediaCache = true,
            excludedPairs = failedPairs.toSet(),
          )
        } else {
          appLogRepository?.log(
            LogLevel.ERROR,
            LogCategory.PLAYBACK,
            "Player",
            "Playback error (${event.code}) on ${track?.name ?: event.trackId}: ${event.message}",
          )
          handlePlaybackFailure(
            failedTrack = track,
            reason = event.message ?: "Playback failed",
            isLocalTrack = track != null && (track.isLocal || resolveLocalPlayableUri(track) != null),
          )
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
          "remote-pause" -> {
            cancelAutoSkip(clearUiFlag = true)
            scope.launch(Dispatchers.Main) { binder?.controller?.pause() }
          }
          "remote-stop" -> {
            cancelAutoSkip(clearUiFlag = true)
            scope.launch(Dispatchers.Main) { binder?.controller?.stop() }
          }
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
            if (st.sleepTimerWaitTrackEnd && _sleepTimerRemainingSec.value == 0) {
              cancelSleepTimer()
              scope.launch(Dispatchers.Main) { binder?.controller?.pause() }
            } else {
              playNext(fromTrackEnd = true)
            }
          }
        }
      }
      is XmusicPlayerEvent.RemoteDuck -> {
        appLogRepository?.log(
          LogLevel.INFO,
          LogCategory.PLAYBACK,
          "AudioFocus",
          "RemoteDuck: permanent=${event.permanent}, paused=${event.paused}, ducking=${event.ducking}",
        )
      }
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
      replayCurrentTrack(forceRefreshUrl = true)
    } else if (pendingRestoreTrackId == cur.id) {
      replayCurrentTrack(forceRefreshUrl = false, startTimeSec = pendingRestorePositionSec)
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
          replayCurrentTrack(forceRefreshUrl = false, startTimeSec = resumePos)
        }
      }
    }
  }

  private fun syncDesktopLyricOverlay() {
    val s = settingsRepository.settings.value
    val st = _state.value
    val line = st.lyrics.getOrNull(_activeLyricIndex.value)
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
    lastStatsTickMs = SystemClock.elapsedRealtime()
    pollJob = scope.launch(Dispatchers.Main) {
      var lastPollDelayMs = 200L
      while (isActive) {
        val ctrl = binder?.controller
        val sSnap = settingsRepository.settings.value
        val screenInteractive = isScreenInteractive
        if (ctrl != null) {
          val nowMs = SystemClock.elapsedRealtime()
          val currentTrack = _state.value.currentTrack
          if (_state.value.isPlaying && currentTrack != null && lastStatsTickMs > 0L) {
            val maxClampMs = maxOf(5_000L, lastPollDelayMs * 2L + 1_000L)
            val elapsed = (nowMs - lastStatsTickMs).coerceIn(0L, maxClampMs)
            val tickResult = statsSessionTracker.onPlaybackTick(currentTrack.id, elapsed)
            if (tickResult.justQualified) {
              listeningStatsRepository.recordTrackPlayStarted(currentTrack)
            }
            if (tickResult.secondsToRecord > 0L) {
              listeningStatsRepository.recordListeningSeconds(currentTrack, tickResult.secondsToRecord.toDouble())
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
          if (_activeLyricIndex.value != idx) {
            _activeLyricIndex.value = idx
          }
          if (sSnap.savePlayTime &&
            abs(pos - lastPersistedPositionSec) >= 2.0 &&
            nowMs - lastPersistAtMs >= 2500L
          ) {
            persistPlaybackProgress(sync = false, forcePositionSec = pos)
          }
          val activeLyricText = lyricsSnapshot.getOrNull(idx)?.text.orEmpty()
          if (activeLyricText != lastWidgetLyric) {
            lastWidgetLyric = activeLyricText
            if (screenInteractive) {
              syncDesktopLyricOverlay()
            }
            if (sSnap.showBluetoothLyric && currentTrack != null) {
              ctrl.updateTitles(
                title = currentTrack.name,
                artist = currentTrack.singer,
                album = currentTrack.albumName.takeIf { it.isNotBlank() },
                lyric = activeLyricText.takeIf { it.isNotBlank() },
              )
            }
            if (screenInteractive && XmusicWidgetUpdater.hasActiveWidgets(appContext)) {
              syncWidgetState(partialOnly = true, forceLyric = activeLyricText)
            }
          }
        }
        val nextDelayMs = computePollIntervalMs(
          isScreenInteractive = screenInteractive,
          showBluetoothLyric = sSnap.showBluetoothLyric,
          hasLyrics = _state.value.lyrics.isNotEmpty(),
        )
        lastPollDelayMs = nextDelayMs
        kotlinx.coroutines.withTimeoutOrNull(nextDelayMs) {
          screenWakeSignal.receive()
        }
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

  fun clearDownloadedLocalFilePaths(trackIds: Collection<String>) {
    val idSet = trackIds.toHashSet()
    if (idSet.isEmpty()) return
    fun clearIfNeeded(track: MusicTrack): MusicTrack =
      if (track.id in idSet && track.source != "local" && (!track.localFilePath.isNullOrBlank() || !track.localExt.isNullOrBlank())) {
        track.copy(localFilePath = null, localExt = null)
      } else {
        track
      }

    _state.update { state ->
      val newCur = state.currentTrack?.let(::clearIfNeeded)
      val newQueue = state.queue.map(::clearIfNeeded)
      val newLater = state.playLaterQueue.map(::clearIfNeeded)
      if (newCur == state.currentTrack && newQueue == state.queue && newLater == state.playLaterQueue) {
        state
      } else {
        state.copy(
          currentTrack = newCur,
          queue = newQueue,
          playLaterQueue = newLater,
        )
      }
    }
  }
}
