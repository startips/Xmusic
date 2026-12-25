package com.startips.xmusic.data.storage

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.data.local.LocalMusicRepository
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.musicsdk.MusicSdkRegistry
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.stats.ListeningStatsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Zero-config automatic refresh coordinator for user playlists:
 * - Online playlists (`wy`/`kw`/`tx`/`kg`/`mg`): 12-hour TTL via persisted `locationUpdateTime`,
 *   serial rate-limited sweep on startup / foreground (max 5 oldest per sweep, 1.5s gap),
 *   plus SWR check on opening a playlist.
 * - Strategy B conflict protection: never silently deletes user/local extra tracks; instead
 *   persists the check timestamp and marks the playlist ID in [pendingUpdatePlaylistIds].
 * - Stats playlists (`xmusic_stats`): 5s debounced silent refresh on stats updates and on open.
 * - Local music (`local`): silent rescan on open with 30m cooldown only when audio permission
 *   is already granted (never prompts).
 */
class PlaylistAutoRefreshManager(
  private val context: Context,
  private val playlistRepository: PlaylistRepository,
  private val musicSdkRegistry: MusicSdkRegistry,
  private val listeningStatsRepository: ListeningStatsRepository,
  private val localMusicRepository: LocalMusicRepository,
  private val scope: CoroutineScope,
  private val appLogRepository: AppLogRepository? = null,
  private val storageEngine: XmusicStorageEngine? = null,
) {
  companion object {
    const val KEY_PENDING_UPDATES = "@playlist_pending_updates_v1"
    const val ONLINE_REFRESH_TTL_MS = 12L * 60L * 60L * 1000L
    const val SWEEP_COOLDOWN_MS = 15L * 60L * 1000L
    const val STARTUP_DELAY_MS = 5_000L
    const val FAILURE_BACKOFF_MS = 30L * 60L * 1000L

    internal fun parsePendingUpdatesJson(raw: String?): Set<String> {
      if (raw.isNullOrBlank()) return emptySet()
      return runCatching {
        val arr = org.json.JSONArray(raw)
        val out = LinkedHashSet<String>(arr.length())
        for (i in 0 until arr.length()) {
          val id = arr.optString(i, "").trim()
          if (id.isNotEmpty()) out.add(id)
        }
        out
      }.getOrDefault(emptySet())
    }

    internal fun serializePendingUpdatesJson(ids: Set<String>): String {
      return org.json.JSONArray().apply {
        ids.sorted().forEach { put(it) }
      }.toString()
    }

    internal fun reconcilePendingUpdates(
      persisted: Set<String>,
      validIds: Set<String>,
      addedInSession: Set<String>,
      clearedInSession: Set<String>,
    ): Set<String> {
      val merged = LinkedHashSet<String>()
      merged.addAll(persisted)
      merged.addAll(addedInSession)
      merged.removeAll(clearedInSession)
      return merged.filterTo(LinkedHashSet()) { it in validIds }
    }
    const val LOCAL_SCAN_COOLDOWN_MS = 30L * 60L * 1000L
    const val STATS_DEBOUNCE_MS = 5_000L
    const val INTER_PLAYLIST_DELAY_MS = 1_500L
    const val MAX_PLAYLISTS_PER_SWEEP = 5

    enum class AutoRefreshOutcome {
      NO_CHANGE,
      APPLY_SILENTLY,
      NEEDS_CONFIRM,
    }

    internal fun evaluateRefreshDiff(
      existing: List<MusicTrack>,
      fresh: List<MusicTrack>,
      allowSilentRemoval: Boolean = false,
    ): AutoRefreshOutcome {
      val existingIds = existing.map { it.id }
      val freshIds = fresh.map { it.id }
      if (existingIds == freshIds) return AutoRefreshOutcome.NO_CHANGE
      if (allowSilentRemoval) return AutoRefreshOutcome.APPLY_SILENTLY
      val freshIdSet = freshIds.toHashSet()
      return if (existingIds.any { it !in freshIdSet }) {
        AutoRefreshOutcome.NEEDS_CONFIRM
      } else {
        AutoRefreshOutcome.APPLY_SILENTLY
      }
    }

    internal fun isOnlinePlaylistDue(
      playlist: UserPlaylistInfo,
      supportedOnlineSources: Set<String>,
      nowMs: Long,
      lastFailedAtMs: Map<String, Long>,
      ttlMs: Long = ONLINE_REFRESH_TTL_MS,
      backoffMs: Long = FAILURE_BACKOFF_MS,
    ): Boolean {
      val src = playlist.source?.trim().orEmpty()
      val sid = playlist.sourceListId?.trim().orEmpty()
      if (src.isEmpty() || sid.isEmpty()) return false
      if (src == ListeningStatsRepository.SOURCE_STATS) return false
      if (src !in supportedOnlineSources) return false

      val failAt = lastFailedAtMs[playlist.id]
      if (failAt != null && (nowMs - failAt) in 0L until backoffMs) {
        return false
      }

      val updatedAt = playlist.locationUpdateTime ?: return true
      if (updatedAt > nowMs) return false
      return (nowMs - updatedAt) >= ttlMs
    }

    internal fun selectDueOnlinePlaylists(
      playlists: List<UserPlaylistInfo>,
      supportedOnlineSources: Set<String>,
      nowMs: Long,
      lastFailedAtMs: Map<String, Long>,
      ttlMs: Long = ONLINE_REFRESH_TTL_MS,
      backoffMs: Long = FAILURE_BACKOFF_MS,
      maxCount: Int = MAX_PLAYLISTS_PER_SWEEP,
    ): List<UserPlaylistInfo> {
      if (maxCount <= 0) return emptyList()
      return playlists
        .filter {
          isOnlinePlaylistDue(
            playlist = it,
            supportedOnlineSources = supportedOnlineSources,
            nowMs = nowMs,
            lastFailedAtMs = lastFailedAtMs,
            ttlMs = ttlMs,
            backoffMs = backoffMs,
          )
        }
        .sortedBy { it.locationUpdateTime ?: 0L }
        .take(maxCount)
    }
  }

  private val appContext = context.applicationContext
  private val refreshMutex = Mutex()
  private val sweepMutex = Mutex()
  private val lastFailedAtMs = ConcurrentHashMap<String, Long>()

  @Volatile
  private var lastSweepAtMs: Long = 0L

  @Volatile
  private var lastLocalScanCheckAtMs: Long = 0L

  private var startupJob: Job? = null
  private var statsDebounceJob: Job? = null

  private val pendingLock = Any()
  private val sessionAddedPending = HashSet<String>()
  private val sessionClearedPending = HashSet<String>()
  private var pendingHydrated = false
  private val _pendingUpdatePlaylistIds = MutableStateFlow<Set<String>>(emptySet())
  val pendingUpdatePlaylistIds: StateFlow<Set<String>> = _pendingUpdatePlaylistIds.asStateFlow()

  private val _autoRefreshingPlaylistId = MutableStateFlow<String?>(null)
  val autoRefreshingPlaylistId: StateFlow<String?> = _autoRefreshingPlaylistId.asStateFlow()

  init {
    scope.launch {
      playlistRepository.awaitInitialHydration()
      val engine = storageEngine
      if (engine != null) {
        val persistedRaw = kotlinx.coroutines.withContext(engine.ioWriteDispatcher) {
          runCatching { engine.getItem(KEY_PENDING_UPDATES) }.getOrNull()
        }
        val persisted = parsePendingUpdatesJson(persistedRaw)
        val validIds = playlistRepository.userPlaylists.value.mapTo(HashSet()) { it.id }
        val reconciled = synchronized(pendingLock) {
          pendingHydrated = true
          reconcilePendingUpdates(
            persisted = persisted,
            validIds = validIds,
            addedInSession = sessionAddedPending,
            clearedInSession = sessionClearedPending,
          )
        }
        _pendingUpdatePlaylistIds.value = reconciled
        if (reconciled != persisted) {
          persistPendingUpdatesAsync(reconciled)
        }
      } else {
        synchronized(pendingLock) { pendingHydrated = true }
      }
      playlistRepository.userPlaylists.collect { lists ->
        val validIds = lists.mapTo(HashSet()) { it.id }
        var changedToPersist: Set<String>? = null
        _pendingUpdatePlaylistIds.update { cur ->
          val pruned = cur.filterTo(LinkedHashSet()) { it in validIds }
          if (pruned.size == cur.size) {
            cur
          } else {
            changedToPersist = pruned
            pruned
          }
        }
        changedToPersist?.let { persistPendingUpdatesAsync(it) }
        lastFailedAtMs.keys.retainAll(validIds)
      }
    }
  }

  private fun persistPendingUpdatesAsync(ids: Set<String>) {
    val engine = storageEngine ?: return
    val json = serializePendingUpdatesJson(ids)
    scope.launch(engine.ioWriteDispatcher) {
      runCatching { engine.setItem(KEY_PENDING_UPDATES, json) }
    }
  }

  fun onAppStarted() {
    startupJob?.cancel()
    startupJob = scope.launch {
      delay(STARTUP_DELAY_MS)
      playlistRepository.awaitInitialHydration()
      refreshStatsPlaylistsInternal()
      runOnlineSweepInternal(ignoreCooldown = true)
    }
  }

  fun onAppForeground() {
    if (startupJob?.isActive == true) return
    scope.launch {
      playlistRepository.awaitInitialHydration()
      runOnlineSweepInternal(ignoreCooldown = false)
    }
  }

  fun onStatsUpdated() {
    statsDebounceJob?.cancel()
    statsDebounceJob = scope.launch {
      delay(STATS_DEBOUNCE_MS)
      refreshStatsPlaylistsInternal()
    }
  }

  fun onOpenUserPlaylist(playlistId: String) {
    scope.launch {
      playlistRepository.awaitInitialHydration()
      val pl = playlistRepository.userPlaylists.value.firstOrNull { it.id == playlistId } ?: return@launch
      val src = pl.source?.trim().orEmpty()
      val sid = pl.sourceListId?.trim().orEmpty()
      if (src.isEmpty() || sid.isEmpty()) return@launch

      if (src == ListeningStatsRepository.SOURCE_STATS && ListeningStatsRepository.isValidStatsSourceListId(sid)) {
        refreshPlaylistInternal(pl, enforceTtl = false)
        return@launch
      }

      val supportedSources = musicSdkRegistry.orderedSources.toSet()
      if (isOnlinePlaylistDue(pl, supportedSources, System.currentTimeMillis(), lastFailedAtMs)) {
        refreshPlaylistInternal(pl, enforceTtl = true)
      }
    }
  }

  fun onOpenLocalMusic() {
    val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      Manifest.permission.READ_MEDIA_AUDIO
    } else {
      Manifest.permission.READ_EXTERNAL_STORAGE
    }
    val granted = ContextCompat.checkSelfPermission(appContext, perm) == PackageManager.PERMISSION_GRANTED
    if (!granted) return

    val now = System.currentTimeMillis()
    if ((now - lastLocalScanCheckAtMs) < LOCAL_SCAN_COOLDOWN_MS) return
    if (localMusicRepository.scanState.value.isScanning) return

    lastLocalScanCheckAtMs = now
    scope.launch {
      localMusicRepository.scanLocalAudio(silent = true)
    }
  }

  fun clearPendingUpdate(playlistId: String) {
    var shouldPersist: Set<String>? = null
    synchronized(pendingLock) {
      if (!pendingHydrated) {
        sessionClearedPending.add(playlistId)
        sessionAddedPending.remove(playlistId)
      }
      _pendingUpdatePlaylistIds.update { cur ->
        if (playlistId in cur) {
          val next = cur - playlistId
          shouldPersist = next
          next
        } else {
          cur
        }
      }
    }
    shouldPersist?.let { persistPendingUpdatesAsync(it) }
    lastFailedAtMs.remove(playlistId)
  }

  private suspend fun refreshStatsPlaylistsInternal() {
    playlistRepository.awaitInitialHydration()
    val statsLists = playlistRepository.userPlaylists.value.filter {
      it.source == ListeningStatsRepository.SOURCE_STATS &&
        ListeningStatsRepository.isValidStatsSourceListId(it.sourceListId)
    }
    for (pl in statsLists) {
      refreshPlaylistInternal(pl, enforceTtl = false)
    }
  }

  private suspend fun runOnlineSweepInternal(ignoreCooldown: Boolean) {
    if (!sweepMutex.tryLock()) return
    try {
      playlistRepository.awaitInitialHydration()
      if (PowerSaveMonitor.isPowerSaveMode(appContext)) return
      val now = System.currentTimeMillis()
      if (!ignoreCooldown && (now - lastSweepAtMs) < SWEEP_COOLDOWN_MS) return
      lastSweepAtMs = now

      val due = selectDueOnlinePlaylists(
        playlists = playlistRepository.userPlaylists.value,
        supportedOnlineSources = musicSdkRegistry.orderedSources.toSet(),
        nowMs = now,
        lastFailedAtMs = lastFailedAtMs,
      )
      for ((idx, pl) in due.withIndex()) {
        refreshPlaylistInternal(pl, enforceTtl = true)
        if (idx < due.lastIndex) {
          delay(INTER_PLAYLIST_DELAY_MS)
        }
      }
    } finally {
      sweepMutex.unlock()
    }
  }

  private suspend fun refreshPlaylistInternal(pl: UserPlaylistInfo, enforceTtl: Boolean) {
    refreshMutex.withLock {
      val currentPl = playlistRepository.userPlaylists.value.firstOrNull { it.id == pl.id } ?: return
      val src = currentPl.source?.trim().orEmpty()
      val sid = currentPl.sourceListId?.trim().orEmpty()
      if (src.isEmpty() || sid.isEmpty()) return

      val isStats = src == ListeningStatsRepository.SOURCE_STATS
      val now = System.currentTimeMillis()
      if (!isStats && enforceTtl) {
        val supported = musicSdkRegistry.orderedSources.toSet()
        if (!isOnlinePlaylistDue(currentPl, supported, now, lastFailedAtMs)) return
      }

      _autoRefreshingPlaylistId.value = currentPl.id
      try {
        val freshTracks = if (isStats) {
          withContext(Dispatchers.Default) {
            listeningStatsRepository.resolveTracksForStatsPlaylist(sid)
          }
        } else {
          val sdk = musicSdkRegistry.get(src) ?: return
          fetchOnlinePlaylistTracks(
            fetchPage = { page -> sdk.getSongListDetail(sid, page) },
          )
        }
        val finishedAt = System.currentTimeMillis()
        if (freshTracks.isEmpty()) {
          if (!isStats) lastFailedAtMs[currentPl.id] = finishedAt
          return
        }

        // Guard against playlist deletion while network fetch was in flight
        if (playlistRepository.userPlaylists.value.none { it.id == currentPl.id }) return

        val existing = playlistRepository.getTracksSnapshot(currentPl.id)
        when (evaluateRefreshDiff(existing, freshTracks, allowSilentRemoval = isStats)) {
          AutoRefreshOutcome.NO_CHANGE -> {
            playlistRepository.touchPlaylistUpdateTime(currentPl.id, finishedAt)
            clearPendingUpdate(currentPl.id)
          }
          AutoRefreshOutcome.APPLY_SILENTLY -> {
            playlistRepository.updateOnlinePlaylistTracks(currentPl.id, freshTracks, updatedTimeMs = finishedAt)
            clearPendingUpdate(currentPl.id)
            appLogRepository?.log(
              LogLevel.INFO,
              LogCategory.DATA,
              "Playlist",
              "Auto-refreshed [${currentPl.name}] (${freshTracks.size} tracks)",
            )
          }
          AutoRefreshOutcome.NEEDS_CONFIRM -> {
            if (storageEngine != null) {
              playlistRepository.touchPlaylistUpdateTime(currentPl.id, finishedAt)
            }
            lastFailedAtMs.remove(currentPl.id)
            var nextPending: Set<String>? = null
            synchronized(pendingLock) {
              if (!pendingHydrated) {
                sessionAddedPending.add(currentPl.id)
                sessionClearedPending.remove(currentPl.id)
              }
              _pendingUpdatePlaylistIds.update { cur ->
                val next = cur + currentPl.id
                nextPending = next
                next
              }
            }
            nextPending?.let { persistPendingUpdatesAsync(it) }
            appLogRepository?.log(
              LogLevel.INFO,
              LogCategory.DATA,
              "Playlist",
              "Auto-refresh found changes requiring confirmation for [${currentPl.name}]",
            )
          }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        if (!isStats) {
          lastFailedAtMs[currentPl.id] = System.currentTimeMillis()
        }
        appLogRepository?.log(
          LogLevel.WARN,
          LogCategory.DATA,
          "Playlist",
          "Auto-refresh skipped for [${currentPl.name}]: ${e.message ?: e.javaClass.simpleName}",
        )
      } finally {
        if (_autoRefreshingPlaylistId.value == currentPl.id) {
          _autoRefreshingPlaylistId.value = null
        }
      }
    }
  }
}
