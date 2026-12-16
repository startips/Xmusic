package com.startips.xmusic.watch

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Immutable
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.xiaomi.xms.wearable.Wearable
import com.xiaomi.xms.wearable.auth.Permission
import com.xiaomi.xms.wearable.message.OnMessageReceivedListener
import com.xiaomi.xms.wearable.node.DataItem
import com.xiaomi.xms.wearable.node.Node
import com.xiaomi.xms.wearable.service.OnServiceConnectionListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.zxor.oronbox.xms.WearableBackend
import org.zxor.oronbox.xms.WearableBackendConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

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
  val statusText: String = "",
  val logs: List<WatchTraceEntry> = emptyList(),
)

/**
 * Step 0 Xiaomi Vela Watch interconnect bridge.
 * Lazily binds to Mi Fitness (`com.mi.health`), Xiaomi Wear (`com.xiaomi.wearable`),
 * or OronBox only when explicitly triggered by the user from the Watch Debug sheet.
 */
class WatchBridgeManager(
  private val context: Context,
  private val logRepository: AppLogRepository,
  private val currentTrackTitleProvider: () -> String?,
) {
  companion object {
    private const val TAG = "WatchBridge"
    private const val MAX_TRACE_ENTRIES = 120
    private const val WATCH_ENTRY_URI = "/pages/index"
  }

  private val appContext = context.applicationContext
  private val _state = MutableStateFlow(
    WatchBridgeState(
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

  private val serviceConnectionListener = object : OnServiceConnectionListener {
    override fun onServiceConnected() {
      _state.update { it.copy(serviceConnected = true) }
      appendTrace("SYS", "XMS companion service connected")
      fetchServiceApiLevel()
    }

    override fun onServiceDisconnected() {
      _state.update { it.copy(serviceConnected = false, serviceApiLevel = null, listenerRegistered = false) }
      listenedNodeId = null
      appendTrace("SYS", "XMS companion service disconnected")
    }
  }

  private val messageListener = OnMessageReceivedListener { nodeId, messageBytes ->
    val packet = XmusicWatchProtocol.decode(messageBytes)
    when (packet) {
      is XmusicWatchProtocol.WatchPacket.Ping -> {
        appendTrace("RX", "Watch PING #${packet.seq} from $nodeId (${packet.raw})")
        val currentTrack = runCatching { currentTrackTitleProvider() }.getOrNull()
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
          "Watch PONG #${packet.seq}" + (if (rtt != null) " (RTT=${rtt}ms)" else "") + " (${packet.raw})",
        )
        _state.update {
          it.copy(
            pongReceivedCount = it.pongReceivedCount + 1,
            lastRttMs = rtt ?: it.lastRttMs,
            statusText = if (rtt != null) "PONG #${packet.seq} · ${rtt} ms" else "PONG #${packet.seq}",
          )
        }
      }
      is XmusicWatchProtocol.WatchPacket.Raw -> {
        appendTrace("RX", "Watch RAW from $nodeId: ${packet.text}")
        _state.update { it.copy(statusText = "RX: ${packet.text.take(40)}") }
      }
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
      _state.update { it.copy(isBusy = false, statusText = "Ready · Listening on $nodeId") }
      return
    }
    if (listenedNodeId != null) {
      disconnectListenerOnly()
    }
    val messageApi = Wearable.getMessageApi(appContext)
    messageApi.addListener(nodeId, messageListener)
      .addOnSuccessListener {
        listenedNodeId = nodeId
        appendTrace("SYS", "MessageListener registered for $nodeId (ready for watch ping!)")
        _state.update {
          it.copy(
            isBusy = false,
            listenerRegistered = true,
            statusText = "Listening · Ready for Ping/Pong",
          )
        }
      }
      .addOnFailureListener { e ->
        val err = formatError(e)
        if (err.contains("already registered", ignoreCase = true) ||
          err.contains("have registered", ignoreCase = true)
        ) {
          listenedNodeId = nodeId
          appendTrace("SYS", "MessageListener already active for $nodeId")
          _state.update {
            it.copy(
              isBusy = false,
              listenerRegistered = true,
              statusText = "Listening · Ready for Ping/Pong",
            )
          }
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

  private fun sendRawBytes(nodeId: String, payload: String, label: String) {
    appendTrace("TX", "$label -> $payload")
    Wearable.getMessageApi(appContext)
      .sendMessage(nodeId, payload.toByteArray(Charsets.UTF_8))
      .addOnSuccessListener {
        appendTrace("SYS", "$label delivered to XMS service")
      }
      .addOnFailureListener { e ->
        val err = formatError(e)
        appendTrace("ERR", "$label send failed: $err")
        _state.update { it.copy(statusText = "Send failed: $err") }
      }
  }

  fun disconnect() {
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
      appendLine("=== Xmusic Watch Step 0 Diagnostic ===")
      appendLine("Backend: ${s.backend.name} | API Level: ${s.serviceApiLevel ?: "?"}")
      appendLine("Companions: MiHealth=${s.miHealthInstalled}, MiWear=${s.miWearInstalled}, OronBox=${s.oronBoxInstalled}")
      appendLine("Selected Node: ${s.selectedNodeId ?: "none"} | Perm=${s.permissionGranted} | Listener=${s.listenerRegistered}")
      appendLine("Stats: phonePing=${s.pingSentCount}, watchPong=${s.pongReceivedCount}, watchPing=${s.watchPingReceivedCount}, lastRTT=${s.lastRttMs ?: "-"}ms")
      appendLine("---")
    }
    val body = s.logs.joinToString("\n") { entry ->
      "${fmt.format(Date(entry.timestampMs))} [${entry.direction}] ${entry.message}"
    }
    return header + body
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
