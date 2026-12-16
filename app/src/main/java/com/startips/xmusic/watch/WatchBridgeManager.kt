package com.startips.xmusic.watch

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.playback.PlayMode
import com.startips.xmusic.playback.PlaybackManager
import com.startips.xmusic.playback.PlaybackUiState
import com.xiaomi.xms.wearable.Wearable
import com.xiaomi.xms.wearable.auth.Permission
import com.xiaomi.xms.wearable.message.OnMessageReceivedListener
import com.xiaomi.xms.wearable.node.DataItem
import com.xiaomi.xms.wearable.node.Node
import com.xiaomi.xms.wearable.service.OnServiceConnectionListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.zxor.oronbox.xms.WearableBackend
import org.zxor.oronbox.xms.WearableBackendConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt

@Immutable
data class WatchNodeInfo(
  val id: String,
  val name: String,
  val isConnected: Boolean? = null,
  val battery: Int? = null,
  val isWearAppInstalled: Boolean? = null,
)

@Immutable
data class WatchTraceEntry(
  val id: Long,
  val timestampMs: Long,
  val direction: String, // "SYS" | "TX" | "RX" | "ERR"
  val message: String,
)

@Immutable
data class WatchBridgeState(
  val backend: WearableBackend = WearableBackend.AUTO,
  val autoConnect: Boolean = false,
  val miHealthInstalled: Boolean = false,
  val miWearInstalled: Boolean = false,
  val oronBoxInstalled: Boolean = false,
  val serviceConnected: Boolean = false,
  val serviceApiLevel: Int? = null,
  val nodes: List<WatchNodeInfo> = emptyList(),
  val selectedNodeId: String? = null,
  val permissionGranted: Boolean? = null,
  val listenerRegistered: Boolean = false,
  val isBusy: Boolean = false,
  val lastRttMs: Long? = null,
  val pingSentCount: Int = 0,
  val pongReceivedCount: Int = 0,
  val watchPingReceivedCount: Int = 0,
  val watchCmdReceivedCount: Int = 0,
  val statePushedCount: Int = 0,
  val statusText: String = "",
  val logs: List<WatchTraceEntry> = emptyList(),
)

/**
 * Xiaomi Vela Watch interconnect bridge (Step 0 Ping/Pong + Step 1 Live Remote Control,
 * Synced Lyrics, Volume, Favorite, Queue, and optional Auto-Connect).
 */
class WatchBridgeManager(
  context: Context,
  private val scope: CoroutineScope,
  private val playbackManager: PlaybackManager,
  private val playlistRepository: PlaylistRepository,
  private val settingsRepository: SettingsRepository,
  private val logRepository: AppLogRepository,
) {
  companion object {
    private const val TAG = "WatchBridge"
    private const val MAX_TRACE_ENTRIES = 120
    private const val WATCH_ENTRY_URI = "/pages/index"
    private const val QUEUE_WINDOW_SIZE = 15
    private const val PROGRESS_HEARTBEAT_MS = 5_000L
    private const val AUTO_CONNECT_STARTUP_DELAY_MS = 1_500L
  }

  private val appContext = context.applicationContext
  private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

  private val _state = MutableStateFlow(
    WatchBridgeState(
      autoConnect = settingsRepository.settings.value.watchAutoConnect,
      miHealthInstalled = isPackageInstalled("com.mi.health"),
      miWearInstalled = isPackageInstalled("com.xiaomi.wearable"),
      oronBoxInstalled = isPackageInstalled("org.zxor.oronbox"),
    ),
  )
  val state: StateFlow<WatchBridgeState> = _state.asStateFlow()

  private val seqCounter = AtomicInteger(0)
  private val traceIdCounter = AtomicInteger(0)
  private var serviceListenerRegistered = false
  private var backendConfigured = false
  private var listenedNodeId: String? = null
  private var syncJob: Job? = null
  private var heartbeatJob: Job? = null
  private var autoConnectTriggered = false

  private var lastStateFingerprint: String? = null
  private var lastLyricFingerprint: String? = null
  private var lastSentPosMs: Long = -1L

  init {
    scope.launch {
      settingsRepository.settings
        .map { it.watchAutoConnect }
        .distinctUntilChanged()
        .collect { enabled ->
          _state.update { it.copy(autoConnect = enabled) }
          if (enabled && !autoConnectTriggered && !_state.value.listenerRegistered) {
            autoConnectTriggered = true
            delay(AUTO_CONNECT_STARTUP_DELAY_MS)
            if (settingsRepository.settings.value.watchAutoConnect &&
              !_state.value.listenerRegistered &&
              hasAnyCompanionInstalled()
            ) {
              appendTrace("SYS", "Auto-connecting to Xiaomi wearable...")
              connectAndListen()
            }
          }
        }
    }
  }

  private val serviceConnectionListener = object : OnServiceConnectionListener {
    override fun onServiceConnected() {
      _state.update { it.copy(serviceConnected = true) }
      appendTrace("SYS", "XMS companion service connected")
      fetchServiceApiLevel()
    }

    override fun onServiceDisconnected() {
      stopPlaybackSyncLoops()
      _state.update { it.copy(serviceConnected = false, serviceApiLevel = null, listenerRegistered = false) }
      listenedNodeId = null
      appendTrace("SYS", "XMS companion service disconnected")
    }
  }

  private val messageListener = OnMessageReceivedListener { nodeId, messageBytes ->
    val packet = XmusicWatchProtocol.decode(messageBytes)
    when (packet) {
      is XmusicWatchProtocol.WatchPacket.Ping -> {
        appendTrace("RX", "Watch PING #${packet.seq} from $nodeId")
        val currentTrack = playbackManager.state.value.currentTrack?.let { track ->
          listOf(track.name, track.singer).filter { it.isNotBlank() }.joinToString(" - ")
        }
        val pongPayload = XmusicWatchProtocol.encodePhonePong(
          seq = packet.seq,
          originTs = packet.ts,
          trackTitle = currentTrack,
        )
        _state.update {
          it.copy(
            watchPingReceivedCount = it.watchPingReceivedCount + 1,
            statusText = "RX ping #${packet.seq} -> replying pong",
          )
        }
        sendRawBytes(nodeId, pongPayload, label = "Auto PONG #${packet.seq}")
      }
      is XmusicWatchProtocol.WatchPacket.Pong -> {
        val rtt = XmusicWatchProtocol.computeRttMs(packet.originTs)
        appendTrace(
          "RX",
          "Watch PONG #${packet.seq}" + (if (rtt != null) " (RTT=${rtt}ms)" else ""),
        )
        _state.update {
          it.copy(
            pongReceivedCount = it.pongReceivedCount + 1,
            lastRttMs = rtt ?: it.lastRttMs,
            statusText = if (rtt != null) "PONG #${packet.seq} · ${rtt} ms" else "PONG #${packet.seq}",
          )
        }
      }
      is XmusicWatchProtocol.WatchPacket.Command -> {
        handleWatchCommand(nodeId, packet)
      }
      is XmusicWatchProtocol.WatchPacket.Raw -> {
        appendTrace("RX", "Watch RAW from $nodeId: ${packet.text}")
        _state.update { it.copy(statusText = "RX: ${packet.text.take(40)}") }
      }
    }
  }

  private fun handleWatchCommand(nodeId: String, cmd: XmusicWatchProtocol.WatchPacket.Command) {
    appendTrace("RX", "Watch CMD: ${cmd.action}" + (cmd.index?.let { " idx=$it" } ?: "") + (cmd.value?.let { " val=$it" } ?: ""))
    _state.update {
      it.copy(
        watchCmdReceivedCount = it.watchCmdReceivedCount + 1,
        statusText = "Watch cmd: ${cmd.action}",
      )
    }

    scope.launch(Dispatchers.Main.immediate) {
      when (cmd.action) {
        XmusicWatchProtocol.CMD_SYNC -> {
          pushFullSync(nodeId, force = true)
        }
        XmusicWatchProtocol.CMD_TOGGLE -> {
          playbackManager.togglePlayPause()
          delay(120)
          pushPlaybackState(nodeId, force = true)
        }
        XmusicWatchProtocol.CMD_PREV -> {
          playbackManager.playPrevious()
          delay(150)
          pushFullSync(nodeId, force = true)
        }
        XmusicWatchProtocol.CMD_NEXT -> {
          playbackManager.playNext(fromTrackEnd = false)
          delay(150)
          pushFullSync(nodeId, force = true)
        }
        XmusicWatchProtocol.CMD_FAV -> {
          playbackManager.toggleCurrentFavorite()
          delay(80)
          pushPlaybackState(nodeId, force = true)
        }
        XmusicWatchProtocol.CMD_MODE -> {
          playbackManager.cyclePlayMode()
          delay(80)
          pushPlaybackState(nodeId, force = true)
        }
        XmusicWatchProtocol.CMD_VOL_UP -> {
          adjustMediaVolume(AudioManager.ADJUST_RAISE)
          pushPlaybackState(nodeId, force = true)
        }
        XmusicWatchProtocol.CMD_VOL_DOWN -> {
          adjustMediaVolume(AudioManager.ADJUST_LOWER)
          pushPlaybackState(nodeId, force = true)
        }
        XmusicWatchProtocol.CMD_GET_QUEUE -> {
          pushQueueSnapshot(nodeId)
        }
        XmusicWatchProtocol.CMD_PLAY_INDEX -> {
          val targetIdx = cmd.index
          if (targetIdx != null && targetIdx >= 0 && targetIdx < playbackManager.state.value.queue.size) {
            playbackManager.playFromQueueIndex(targetIdx)
            delay(180)
            pushFullSync(nodeId, force = true)
            pushQueueSnapshot(nodeId)
          }
        }
        XmusicWatchProtocol.CMD_SEEK -> {
          val targetMs = cmd.value
          if (targetMs != null && targetMs >= 0L) {
            playbackManager.seekTo(targetMs / 1000.0)
            delay(120)
            pushPlaybackState(nodeId, force = true)
          }
        }
        else -> {
          appendTrace("SYS", "Unknown watch cmd ignored: ${cmd.action}")
        }
      }
    }
  }

  fun setAutoConnect(enabled: Boolean) {
    settingsRepository.update { it.copy(watchAutoConnect = enabled) }
    _state.update { it.copy(autoConnect = enabled) }
    appendTrace("SYS", "Auto-connect -> $enabled")
    if (enabled && !_state.value.listenerRegistered && hasAnyCompanionInstalled()) {
      connectAndListen()
    }
  }

  fun refreshInstalledCompanions() {
    _state.update {
      it.copy(
        miHealthInstalled = isPackageInstalled("com.mi.health"),
        miWearInstalled = isPackageInstalled("com.xiaomi.wearable"),
        oronBoxInstalled = isPackageInstalled("org.zxor.oronbox"),
      )
    }
  }

  fun setBackend(backend: WearableBackend) {
    if (_state.value.backend == backend) return
    disconnectListenerOnly()
    runCatching {
      WearableBackendConfig.setBackend(appContext, backend)
      backendConfigured = true
    }.onFailure { e ->
      appendTrace("ERR", "setBackend($backend) failed: ${e.message}")
    }
    _state.update {
      it.copy(
        backend = backend,
        serviceConnected = false,
        serviceApiLevel = null,
        nodes = emptyList(),
        selectedNodeId = null,
        permissionGranted = null,
        listenerRegistered = false,
        statusText = "Backend -> ${backend.name}",
      )
    }
    appendTrace("SYS", "Switched backend to ${backend.name}")
  }

  fun connectAndListen() {
    refreshInstalledCompanions()
    _state.update { it.copy(isBusy = true, statusText = "Connecting to XMS service...") }
    appendTrace("SYS", "Connecting (backend=${_state.value.backend.name})...")

    if (!backendConfigured) {
      runCatching {
        WearableBackendConfig.setBackend(appContext, _state.value.backend)
        backendConfigured = true
      }
    }

    val serviceApi = Wearable.getServiceApi(appContext)
    if (!serviceListenerRegistered) {
      serviceApi.registerServiceConnectionListener(serviceConnectionListener)
      serviceListenerRegistered = true
    } else if (_state.value.serviceConnected) {
      fetchServiceApiLevel()
    }

    val nodeApi = Wearable.getNodeApi(appContext)
    nodeApi.getConnectedNodes()
      .addOnSuccessListener { nodes ->
        handleNodesDiscovered(nodes.orEmpty())
      }
      .addOnFailureListener { e ->
        val err = formatError(e)
        appendTrace("ERR", "getConnectedNodes failed: $err")
        _state.update { it.copy(isBusy = false, statusText = "Connect failed: $err") }
      }
  }

  private fun fetchServiceApiLevel() {
    Wearable.getServiceApi(appContext).getServiceApiLevel()
      .addOnSuccessListener { level ->
        _state.update { it.copy(serviceConnected = true, serviceApiLevel = level) }
        appendTrace("SYS", "Service API level = $level")
      }
      .addOnFailureListener { e ->
        appendTrace("ERR", "getServiceApiLevel failed: ${formatError(e)}")
      }
  }

  private fun handleNodesDiscovered(nodes: List<Node>) {
    if (nodes.isEmpty()) {
      appendTrace("ERR", "No connected Xiaomi wearable node found")
      _state.update {
        it.copy(
          isBusy = false,
          nodes = emptyList(),
          selectedNodeId = null,
          statusText = "No connected watch found",
        )
      }
      return
    }

    val mapped = nodes.map {
      val cleanId = it.id.orEmpty().trim()
      val cleanName = it.name.orEmpty().trim().ifBlank { cleanId }
      WatchNodeInfo(id = cleanId, name = cleanName)
    }
    val targetId = _state.value.selectedNodeId?.takeIf { prev -> mapped.any { it.id == prev } } ?: mapped.first().id
    appendTrace("SYS", "Found ${mapped.size} node(s): ${mapped.joinToString { "${it.name}(${it.id})" }}")
    _state.update {
      it.copy(
        nodes = mapped,
        selectedNodeId = targetId,
        serviceConnected = true,
      )
    }
    inspectNodeAndRegisterListener(targetId)
  }

  fun selectNode(nodeId: String) {
    if (_state.value.selectedNodeId == nodeId) return
    disconnectListenerOnly()
    _state.update { it.copy(selectedNodeId = nodeId, permissionGranted = null) }
    inspectNodeAndRegisterListener(nodeId)
  }

  private fun inspectNodeAndRegisterListener(nodeId: String) {
    val authApi = Wearable.getAuthApi(appContext)

    authApi.checkPermissions(nodeId, arrayOf(Permission.DEVICE_MANAGER, Permission.NOTIFY))
      .addOnSuccessListener { results ->
        val granted = results != null && results.isNotEmpty() && results.all { it == true }
        _state.update { it.copy(permissionGranted = granted) }
        appendTrace("SYS", "Permissions [DEVICE_MANAGER, NOTIFY] = ${results?.joinToString() ?: "null"}")
        if (granted) {
          queryNodeStatus(nodeId)
          registerMessageListener(nodeId)
        } else {
          appendTrace("SYS", "Permission not granted yet; requesting now...")
          requestPermissionsInternal(nodeId, registerAfter = true)
        }
      }
      .addOnFailureListener { e ->
        appendTrace("ERR", "checkPermissions failed: ${formatError(e)}; trying addListener directly")
        queryNodeStatus(nodeId)
        registerMessageListener(nodeId)
      }
  }

  private fun queryNodeStatus(nodeId: String) {
    val nodeApi = Wearable.getNodeApi(appContext)

    nodeApi.query(nodeId, DataItem.ITEM_CONNECTION)
      .addOnSuccessListener { res ->
        updateNode(nodeId) { it.copy(isConnected = res?.isConnected) }
        appendTrace("SYS", "Node $nodeId connection = ${res?.isConnected}")
      }
      .addOnFailureListener { e ->
        appendTrace("ERR", "query(CONNECTION) failed: ${formatError(e)}")
      }

    nodeApi.query(nodeId, DataItem.ITEM_BATTERY)
      .addOnSuccessListener { res ->
        val bat = res?.battery?.takeIf { it in 1..100 }
        if (bat != null) {
          updateNode(nodeId) { it.copy(battery = bat) }
          appendTrace("SYS", "Node $nodeId battery = $bat%")
        }
      }
      .addOnFailureListener { e ->
        appendTrace("SYS", "query(BATTERY) skipped: ${formatError(e)}")
      }

    nodeApi.isWearAppInstalled(nodeId)
      .addOnSuccessListener { installed ->
        updateNode(nodeId) { it.copy(isWearAppInstalled = installed) }
        appendTrace("SYS", "Watch quick app (com.startips.xmusic) installed = $installed")
      }
      .addOnFailureListener { e ->
        appendTrace("ERR", "isWearAppInstalled failed: ${formatError(e)}")
      }
  }

  fun requestPermissions() {
    val nodeId = _state.value.selectedNodeId
    if (nodeId.isNullOrBlank()) {
      appendTrace("ERR", "Connect to a watch node first")
      return
    }
    _state.update { it.copy(isBusy = true, statusText = "Requesting wearable permissions...") }
    requestPermissionsInternal(nodeId, registerAfter = true)
  }

  private fun requestPermissionsInternal(nodeId: String, registerAfter: Boolean) {
    val authApi = Wearable.getAuthApi(appContext)
    authApi.requestPermission(nodeId, Permission.DEVICE_MANAGER, Permission.NOTIFY)
      .addOnSuccessListener { granted ->
        val names = granted?.joinToString { it.name }.orEmpty()
        appendTrace("SYS", "Permission granted: [$names]")
        _state.update { it.copy(permissionGranted = true) }
        if (registerAfter) {
          queryNodeStatus(nodeId)
          registerMessageListener(nodeId)
        } else {
          queryNodeStatus(nodeId)
          _state.update { it.copy(isBusy = false, statusText = "Permissions granted") }
        }
      }
      .addOnFailureListener { e ->
        val err = formatError(e)
        appendTrace("ERR", "requestPermission failed: $err")
        _state.update {
          it.copy(
            isBusy = false,
            permissionGranted = false,
            statusText = "Permission denied: $err",
          )
        }
      }
  }

  private fun registerMessageListener(nodeId: String) {
    if (listenedNodeId == nodeId && _state.value.listenerRegistered) {
      startPlaybackSyncLoops(nodeId)
      pushFullSync(nodeId, force = true)
      _state.update { it.copy(isBusy = false, statusText = "Ready · Syncing with watch") }
      return
    }
    if (listenedNodeId != null) {
      disconnectListenerOnly()
    }
    val messageApi = Wearable.getMessageApi(appContext)
    messageApi.addListener(nodeId, messageListener)
      .addOnSuccessListener {
        onListenerReady(nodeId, "MessageListener registered for $nodeId (live sync active!)")
      }
      .addOnFailureListener { e ->
        val err = formatError(e)
        if (err.contains("already registered", ignoreCase = true) ||
          err.contains("have registered", ignoreCase = true)
        ) {
          onListenerReady(nodeId, "MessageListener already active for $nodeId")
          return@addOnFailureListener
        }
        appendTrace("ERR", "addListener failed: $err")
        _state.update {
          it.copy(
            isBusy = false,
            listenerRegistered = false,
            statusText = "Listener failed: $err",
          )
        }
      }
  }

  private fun onListenerReady(nodeId: String, logMsg: String) {
    listenedNodeId = nodeId
    appendTrace("SYS", logMsg)
    _state.update {
      it.copy(
        isBusy = false,
        listenerRegistered = true,
        statusText = "Connected · Live playback sync ON",
      )
    }
    startPlaybackSyncLoops(nodeId)
    pushFullSync(nodeId, force = true)
  }

  private fun startPlaybackSyncLoops(nodeId: String) {
    stopPlaybackSyncLoops()
    lastStateFingerprint = null
    lastLyricFingerprint = null

    syncJob = scope.launch {
      combine(
        playbackManager.state,
        playlistRepository.favoriteIds,
        settingsRepository.settings.map { it.showLyricTranslation }.distinctUntilChanged(),
      ) { playback, favIds, showTrans ->
        Triple(playback, favIds, showTrans)
      }.collect { (playback, favIds, showTrans) ->
        if (listenedNodeId != nodeId || !_state.value.listenerRegistered) return@collect
        pushPlaybackState(nodeId, playback = playback, favoriteIds = favIds, force = false)
        pushLyricSnapshot(nodeId, playback = playback, showTranslation = showTrans, force = false)
      }
    }

    heartbeatJob = scope.launch {
      while (isActive) {
        delay(PROGRESS_HEARTBEAT_MS)
        if (listenedNodeId != nodeId || !_state.value.listenerRegistered) break
        val playback = playbackManager.state.value
        val curPosMs = (playbackManager.progress.value.positionSec * 1000.0).toLong().coerceAtLeast(0L)
        if (playback.isPlaying || (lastSentPosMs >= 0L && abs(curPosMs - lastSentPosMs) > 2_500L)) {
          pushPlaybackState(nodeId, playback = playback, force = true, quiet = true)
        }
      }
    }
  }

  private fun stopPlaybackSyncLoops() {
    syncJob?.cancel()
    syncJob = null
    heartbeatJob?.cancel()
    heartbeatJob = null
  }

  fun pushSyncNow() {
    val nodeId = _state.value.selectedNodeId
    if (nodeId.isNullOrBlank()) {
      appendTrace("ERR", "No watch node selected; tap Connect first")
      return
    }
    pushFullSync(nodeId, force = true)
  }

  private fun pushFullSync(nodeId: String, force: Boolean) {
    pushPlaybackState(nodeId, force = force)
    pushLyricSnapshot(nodeId, force = force)
  }

  private fun pushPlaybackState(
    nodeId: String,
    playback: PlaybackUiState = playbackManager.state.value,
    favoriteIds: Set<String> = playlistRepository.favoriteIds.value,
    force: Boolean = false,
    quiet: Boolean = false,
  ) {
    val track = playback.currentTrack
    val progress = playbackManager.progress.value
    val posMs = (progress.positionSec * 1000.0).toLong().coerceAtLeast(0L)
    val durMs = (progress.durationSec * 1000.0).toLong().coerceAtLeast(0L)
    val vol = getMediaVolumePercent()
    val fav = track != null && track.id in favoriteIds
    val modeWire = playModeToWire(playback.playMode)
    val accentHex = playback.coverSeedColor?.toHexRgb()

    val fingerprint = listOf(
      track?.id.orEmpty(),
      track?.name.orEmpty(),
      track?.singer.orEmpty(),
      playback.isPlaying,
      playback.isBuffering || playback.isLoadingUrl,
      durMs / 1000L,
      fav,
      modeWire,
      vol,
      playback.currentIndex,
      playback.queue.size,
      accentHex.orEmpty(),
    ).joinToString("|")

    if (!force && fingerprint == lastStateFingerprint) return
    lastStateFingerprint = fingerprint
    lastSentPosMs = posMs

    val snapshot = XmusicWatchProtocol.PlaybackSnapshot(
      trackId = track?.id.orEmpty(),
      title = track?.name.orEmpty(),
      artist = track?.singer.orEmpty(),
      album = track?.albumName.orEmpty(),
      playing = playback.isPlaying,
      buffering = playback.isBuffering || playback.isLoadingUrl,
      posMs = posMs,
      durMs = durMs,
      favorite = fav,
      playMode = modeWire,
      volumePercent = vol,
      queueIndex = playback.currentIndex,
      queueSize = playback.queue.size,
      accentHex = accentHex,
    )
    val payload = XmusicWatchProtocol.encodePlaybackState(snapshot)
    sendRawBytes(
      nodeId = nodeId,
      payload = payload,
      label = "State (${snapshot.title.ifBlank { "Idle" }}, ${if (snapshot.playing) "PLAY" else "PAUSE"})",
      quiet = quiet,
    )
    _state.update { it.copy(statePushedCount = it.statePushedCount + 1) }
  }

  private fun pushLyricSnapshot(
    nodeId: String,
    playback: PlaybackUiState = playbackManager.state.value,
    showTranslation: Boolean = settingsRepository.settings.value.showLyricTranslation,
    force: Boolean = false,
  ) {
    val trackId = playback.currentTrack?.id.orEmpty()
    val lines = playback.lyrics
    val idx = playback.activeLyricIndex
    val prevText = if (idx > 0 && idx - 1 < lines.size) lines[idx - 1].text.trim() else ""
    val curLine = lines.getOrNull(idx)
    val curText = curLine?.text?.trim().orEmpty()
    val transText = if (showTranslation) {
      curLine?.extendedLyrics?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    } else {
      ""
    }
    val nextText = if (idx >= 0 && idx + 1 < lines.size) lines[idx + 1].text.trim() else ""

    val fingerprint = "$trackId|$idx|$curText|$transText"
    if (!force && fingerprint == lastLyricFingerprint) return
    lastLyricFingerprint = fingerprint

    val payload = XmusicWatchProtocol.encodeLyric(
      XmusicWatchProtocol.LyricSnapshot(
        trackId = trackId,
        index = idx,
        prev = prevText,
        cur = curText,
        trans = transText,
        next = nextText,
      ),
    )
    sendRawBytes(
      nodeId = nodeId,
      payload = payload,
      label = "Lyric #$idx",
      quiet = true,
    )
  }

  private fun pushQueueSnapshot(nodeId: String) {
    val playback = playbackManager.state.value
    val queue = playback.queue
    val curIdx = playback.currentIndex
    val total = queue.size
    val items = if (total == 0) {
      emptyList()
    } else {
      val half = QUEUE_WINDOW_SIZE / 2
      val maxStart = (total - QUEUE_WINDOW_SIZE).coerceAtLeast(0)
      val start = (if (curIdx >= 0) curIdx - half else 0).coerceIn(0, maxStart)
      val endExclusive = (start + QUEUE_WINDOW_SIZE).coerceAtMost(total)
      (start until endExclusive).map { i ->
        val t = queue[i]
        XmusicWatchProtocol.QueueItem(index = i, title = t.name, artist = t.singer)
      }
    }
    val payload = XmusicWatchProtocol.encodeQueue(
      XmusicWatchProtocol.QueueSnapshot(
        currentIndex = curIdx,
        total = total,
        items = items,
      ),
    )
    sendRawBytes(nodeId, payload, label = "Queue (${items.size}/$total)")
  }

  fun launchWatchApp() {
    val nodeId = _state.value.selectedNodeId
    if (nodeId.isNullOrBlank()) {
      appendTrace("ERR", "No watch node selected")
      return
    }
    appendTrace("SYS", "Launching watch app ($WATCH_ENTRY_URI) on $nodeId...")
    Wearable.getNodeApi(appContext)
      .launchWearApp(nodeId, WATCH_ENTRY_URI)
      .addOnSuccessListener {
        appendTrace("SYS", "launchWearApp succeeded")
        _state.update { it.copy(statusText = "Watch app launched") }
        scope.launch {
          delay(600)
          if (_state.value.listenerRegistered) {
            pushFullSync(nodeId, force = true)
          }
        }
      }
      .addOnFailureListener { e ->
        val err = formatError(e)
        appendTrace("ERR", "launchWearApp failed: $err")
        _state.update { it.copy(statusText = "Launch failed: $err") }
      }
  }

  fun sendPingToWatch() {
    val nodeId = _state.value.selectedNodeId
    if (nodeId.isNullOrBlank()) {
      appendTrace("ERR", "No watch node selected; tap Connect first")
      return
    }
    val seq = seqCounter.incrementAndGet()
    val payload = XmusicWatchProtocol.encodePhonePing(seq = seq)
    _state.update {
      it.copy(
        pingSentCount = it.pingSentCount + 1,
        statusText = "Sending PING #$seq...",
      )
    }
    sendRawBytes(nodeId, payload, label = "Phone PING #$seq")
  }

  private fun sendRawBytes(
    nodeId: String,
    payload: String,
    label: String,
    quiet: Boolean = false,
  ) {
    if (!quiet) {
      appendTrace("TX", "$label -> ${payload.take(140)}")
    }
    Wearable.getMessageApi(appContext)
      .sendMessage(nodeId, payload.toByteArray(Charsets.UTF_8))
      .addOnSuccessListener {
        if (!quiet) {
          appendTrace("SYS", "$label delivered to XMS service")
        }
      }
      .addOnFailureListener { e ->
        val err = formatError(e)
        appendTrace("ERR", "$label send failed: $err")
        _state.update { it.copy(statusText = "Send failed: $err") }
      }
  }

  fun disconnect() {
    stopPlaybackSyncLoops()
    disconnectListenerOnly()
    if (serviceListenerRegistered) {
      runCatching {
        Wearable.getServiceApi(appContext).unregisterServiceConnectionListener(serviceConnectionListener)
      }
      serviceListenerRegistered = false
    }
    _state.update {
      it.copy(
        listenerRegistered = false,
        isBusy = false,
        statusText = "Disconnected",
      )
    }
    appendTrace("SYS", "Disconnected listener")
  }

  private fun disconnectListenerOnly() {
    stopPlaybackSyncLoops()
    val prevNode = listenedNodeId ?: return
    listenedNodeId = null
    runCatching {
      Wearable.getMessageApi(appContext).removeListener(prevNode)
    }
    _state.update { it.copy(listenerRegistered = false) }
  }

  fun clearLogs() {
    _state.update { it.copy(logs = emptyList()) }
  }

  fun exportLogsText(): String {
    val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)
    val s = _state.value
    val header = buildString {
      appendLine("=== Xmusic Watch Step 1 Diagnostic ===")
      appendLine("Backend: ${s.backend.name} | AutoConnect: ${s.autoConnect} | API Level: ${s.serviceApiLevel ?: "?"}")
      appendLine("Companions: MiHealth=${s.miHealthInstalled}, MiWear=${s.miWearInstalled}, OronBox=${s.oronBoxInstalled}")
      appendLine("Selected Node: ${s.selectedNodeId ?: "none"} | Perm=${s.permissionGranted} | Listener=${s.listenerRegistered}")
      appendLine("Stats: statePush=${s.statePushedCount}, watchCmd=${s.watchCmdReceivedCount}, watchPing=${s.watchPingReceivedCount}, phonePing=${s.pingSentCount}, watchPong=${s.pongReceivedCount}, lastRTT=${s.lastRttMs ?: "-"}ms")
      appendLine("---")
    }
    val body = s.logs.joinToString("\n") { entry ->
      "${fmt.format(Date(entry.timestampMs))} [${entry.direction}] ${entry.message}"
    }
    return header + body
  }

  private fun getMediaVolumePercent(): Int {
    val am = audioManager ?: return 50
    return runCatching {
      val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
      val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
      ((cur * 100f) / max).roundToInt().coerceIn(0, 100)
    }.getOrDefault(50)
  }

  private fun adjustMediaVolume(direction: Int) {
    val am = audioManager ?: return
    runCatching {
      am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
    }
  }

  private fun playModeToWire(mode: PlayMode): String = when (mode) {
    PlayMode.LIST_LOOP -> "list_loop"
    PlayMode.RANDOM -> "random"
    PlayMode.LIST -> "list"
    PlayMode.SINGLE_LOOP -> "single_loop"
  }

  private fun Color.toHexRgb(): String {
    val rgb = toArgb() and 0xFFFFFF
    return String.format(Locale.ROOT, "#%06X", rgb)
  }

  private fun hasAnyCompanionInstalled(): Boolean {
    return isPackageInstalled("com.mi.health") ||
      isPackageInstalled("com.xiaomi.wearable") ||
      isPackageInstalled("org.zxor.oronbox")
  }

  private fun updateNode(nodeId: String, transform: (WatchNodeInfo) -> WatchNodeInfo) {
    _state.update { cur ->
      cur.copy(nodes = cur.nodes.map { if (it.id == nodeId) transform(it) else it })
    }
  }

  private fun appendTrace(direction: String, message: String) {
    val level = if (direction == "ERR") LogLevel.ERROR else LogLevel.INFO
    logRepository.log(level, LogCategory.APP, TAG, "[$direction] $message")
    val entry = WatchTraceEntry(
      id = traceIdCounter.incrementAndGet().toLong(),
      timestampMs = System.currentTimeMillis(),
      direction = direction,
      message = message,
    )
    _state.update { cur ->
      val next = (cur.logs + entry).takeLast(MAX_TRACE_ENTRIES)
      cur.copy(logs = next)
    }
  }

  private fun isPackageInstalled(pkg: String): Boolean {
    return runCatching {
      appContext.packageManager.getPackageInfo(pkg, PackageManager.GET_META_DATA)
      true
    }.getOrDefault(false)
  }

  private fun formatError(e: Throwable): String {
    val name = e.javaClass.simpleName
    val msg = e.message?.takeIf { it.isNotBlank() }
    return if (msg != null) "$name: $msg" else name
  }
}
