package com.startips.xmusic.data.sync

import androidx.compose.runtime.Immutable
import com.startips.xmusic.core.network.XmusicHttpClients
import com.startips.xmusic.core.util.DevicePermissionHelper
import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.dsp.AudioEffectsRepository
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.script.UserApiRepository
import com.startips.xmusic.data.stats.ListeningStatsRepository
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.storage.XmusicStorageEngine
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPOutputStream

@Immutable
data class XmusicSyncDevice(
  val id: String,
  val name: String,
  val platform: String,
  val createdAt: Long,
  val lastSeenAt: Long,
  val online: Boolean,
)

@Immutable
data class XmusicSyncRevisionInfo(
  val module: String,
  val revision: Long,
  val sha256: String,
  val createdAt: Long,
  val deviceId: String,
  val sizeBytes: Int,
)

@Immutable
data class XmusicSyncUiState(
  val serverUrl: String = "",
  val serverName: String = "",
  val deviceId: String = "",
  val deviceName: String = "",
  val isPaired: Boolean = false,
  val isConnecting: Boolean = false,
  val isConnected: Boolean = false,
  val isSyncing: Boolean = false,
  val enabledModules: Set<String> = XmusicSyncClient.DEFAULT_ENABLED_MODULES,
  val lastSyncAt: Long = 0L,
  val lastError: String? = null,
  val statusMessage: String = "",
  val deviceCount: Int = 0,
  val moduleRevisions: Map<String, Long> = emptyMap(),
)

/**
 * Self-hosted Xmusic Cloud Sync client (HTTPS REST + Gzip + 30s-heartbeat foreground WebSocket).
 * Supports per-module revision tracking, server-side 3-way conflict merging, multi-device stats
 * shard aggregation, device management, and snapshot rollback.
 */
class XmusicSyncClient(
  private val storageEngine: XmusicStorageEngine,
  private val playlistRepository: PlaylistRepository,
  private val settingsRepository: SettingsRepository,
  private val audioEffectsRepository: AudioEffectsRepository,
  private val listeningStatsRepository: ListeningStatsRepository,
  private val userApiRepository: UserApiRepository,
  private val permissionHelper: DevicePermissionHelper,
  private val scope: CoroutineScope,
  private val appLogRepository: AppLogRepository? = null,
) {
  companion object {
    const val KEY_CONFIG = "@xmusic_cloud_sync_v1"

    const val MODULE_PLAYLISTS = "playlists"
    const val MODULE_LISTENING_STATS = "listening_stats"
    const val MODULE_SETTINGS = "settings"
    const val MODULE_EQ_PROFILES = "eq_profiles"
    const val MODULE_DISLIKE_RULES = "dislike_rules"
    const val MODULE_USER_APIS = "user_apis"

    val ALL_MODULES: List<String> = listOf(
      MODULE_PLAYLISTS,
      MODULE_LISTENING_STATS,
      MODULE_SETTINGS,
      MODULE_EQ_PROFILES,
      MODULE_DISLIKE_RULES,
      MODULE_USER_APIS,
    )

    val DEFAULT_ENABLED_MODULES: Set<String> = setOf(
      MODULE_PLAYLISTS,
      MODULE_LISTENING_STATS,
      MODULE_SETTINGS,
      MODULE_EQ_PROFILES,
      MODULE_DISLIKE_RULES,
    )

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val RECONNECT_DELAYS_MS = longArrayOf(2_000L, 5_000L, 10_000L, 30_000L)

    private fun isLocalOrPrivateHost(rawHost: String): Boolean {
      val host = rawHost.trim().trimStart('[').trimEnd(']').lowercase()
      if (host.isEmpty()) return false
      if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host == "::1") {
        return true
      }
      val ipv4Parts = host.split('.')
      if (ipv4Parts.size == 4 && ipv4Parts.all { it.isNotEmpty() && it.all(Char::isDigit) }) {
        val nums = ipv4Parts.map { part ->
          // Reject leading-zero octal ambiguity (e.g. 0177.0.0.1).
          if (part.length > 1 && part.startsWith('0')) return false
          part.toIntOrNull() ?: return false
        }
        if (nums.any { it !in 0..255 }) return false
        val a = nums[0]
        val b = nums[1]
        if (a == 127 || a == 10) return true
        if (a == 172 && b in 16..31) return true
        if (a == 192 && b == 168) return true
        return false
      }
      if (host.contains(':')) {
        val clean = host.substringBefore('%')
        if (clean == "::1" || clean == "0:0:0:0:0:0:0:1") return true
        val parsed = runCatching { java.net.InetAddress.getByName(clean) }.getOrNull() ?: return false
        return parsed.isLoopbackAddress || parsed.isSiteLocalAddress || parsed.isLinkLocalAddress
      }
      return false
    }

    internal fun normalizeServerUrl(raw: String): String {
      val trimmed = raw.trim().trimEnd('/')
      require(trimmed.isNotEmpty()) { "Server URL is empty" }
      val withScheme = if (trimmed.contains("://")) {
        trimmed
      } else {
        "https://$trimmed"
      }
      val parsed = withScheme.toHttpUrlOrNull()
        ?: throw IllegalArgumentException("Invalid sync server URL")
      require(parsed.scheme == "https" || parsed.scheme == "http") {
        "Sync server URL must use http:// or https://"
      }
      require(parsed.username.isEmpty() && parsed.password.isEmpty()) {
        "Embedded credentials in sync server URL are not allowed"
      }
      if (parsed.scheme == "http" && !isLocalOrPrivateHost(parsed.host)) {
        throw IllegalArgumentException("HTTPS is required for remote sync servers")
      }
      return withScheme.trimEnd('/')
    }

    internal fun toWebSocketUrl(httpBase: String): String {
      return when {
        httpBase.startsWith("https://", ignoreCase = true) -> "wss://" + httpBase.substring(8) + "/api/v1/ws"
        httpBase.startsWith("http://", ignoreCase = true) -> "ws://" + httpBase.substring(7) + "/api/v1/ws"
        else -> "wss://$httpBase/api/v1/ws"
      }
    }

    internal fun gzipUtf8(text: String): ByteArray {
      val bos = ByteArrayOutputStream(minOf(text.length, 4096))
      GZIPOutputStream(bos).use { it.write(text.toByteArray(Charsets.UTF_8)) }
      return bos.toByteArray()
    }

    internal data class StoredSyncConfig(
      val serverUrl: String = "",
      val serverName: String = "",
      val deviceId: String = "",
      val deviceName: String = "",
      val token: String = "",
      val enabledModules: Set<String> = DEFAULT_ENABLED_MODULES,
      val revisions: Map<String, Long> = emptyMap(),
      val dirtyModules: Set<String> = emptySet(),
      val lastSyncAt: Long = 0L,
      val statsEpoch: Long = 0L,
    ) {
      val isPaired: Boolean get() = serverUrl.isNotBlank() && deviceId.isNotBlank() && token.isNotBlank()
    }

    internal fun parseConfigJson(raw: String?): StoredSyncConfig {
      if (raw.isNullOrBlank()) return StoredSyncConfig()
      return try {
        val o = JSONObject(raw)
        val enabled = o.optJSONArray("enabledModules")?.let { arr ->
          buildSet {
            for (i in 0 until arr.length()) {
              val m = arr.optString(i)
              if (m in ALL_MODULES) add(m)
            }
          }
        } ?: DEFAULT_ENABLED_MODULES
        val revs = LinkedHashMap<String, Long>()
        o.optJSONObject("revisions")?.let { rObj ->
          val keys = rObj.keys()
          while (keys.hasNext()) {
            val k = keys.next()
            revs[k] = rObj.optLong(k, 0L).coerceAtLeast(0L)
          }
        }
        val dirty = o.optJSONArray("dirtyModules")?.let { arr ->
          buildSet {
            for (i in 0 until arr.length()) {
              val m = arr.optString(i)
              if (m in ALL_MODULES) add(m)
            }
          }
        } ?: emptySet()
        StoredSyncConfig(
          serverUrl = o.optString("serverUrl", ""),
          serverName = o.optString("serverName", ""),
          deviceId = o.optString("deviceId", ""),
          deviceName = o.optString("deviceName", ""),
          token = o.optString("token", ""),
          enabledModules = enabled,
          revisions = revs,
          dirtyModules = dirty,
          lastSyncAt = o.optLong("lastSyncAt", 0L),
          statsEpoch = o.optLong("statsEpoch", 0L).coerceAtLeast(0L),
        )
      } catch (_: Exception) {
        StoredSyncConfig()
      }
    }

    internal fun serializeConfigJson(cfg: StoredSyncConfig): String = JSONObject().apply {
      put("serverUrl", cfg.serverUrl)
      put("serverName", cfg.serverName)
      put("deviceId", cfg.deviceId)
      put("deviceName", cfg.deviceName)
      put("token", cfg.token)
      put("enabledModules", JSONArray().apply { cfg.enabledModules.forEach { put(it) } })
      put("revisions", JSONObject().apply { cfg.revisions.forEach { (k, v) -> put(k, v) } })
      put("dirtyModules", JSONArray().apply { cfg.dirtyModules.forEach { put(it) } })
      put("lastSyncAt", cfg.lastSyncAt)
      put("statsEpoch", cfg.statsEpoch)
    }.toString()
  }

  private val configLock = Any()
  private var configLoaded = false
  private var storedConfig = StoredSyncConfig()

  private val _state = MutableStateFlow(XmusicSyncUiState())
  val state: StateFlow<XmusicSyncUiState> = _state.asStateFlow()

  private val syncMutex = Mutex()
  private val debounceJobs = ConcurrentHashMap<String, Job>()
  private val dirtyGenerations = ConcurrentHashMap<String, AtomicLong>()

  private fun currentDirtyGen(module: String): Long =
    dirtyGenerations[module]?.get() ?: 0L

  private fun bumpDirtyGen(module: String): Long =
    dirtyGenerations.computeIfAbsent(module) { AtomicLong(0L) }.incrementAndGet()

  private fun scheduleModuleDebounce(module: String) {
    val debounceMs = if (module == MODULE_LISTENING_STATS) 15_000L else 2_500L
    debounceJobs[module]?.cancel()
    debounceJobs[module] = scope.launch(Dispatchers.IO) {
      delay(debounceMs)
      syncSingleModuleInternal(module)
    }
  }

  private fun handleStatsEpochIfAdvanced(serverEpoch: Long) {
    if (serverEpoch <= 0L) return
    val prevEpoch = currentConfig().statsEpoch
    if (serverEpoch > prevEpoch) {
      listeningStatsRepository.resetLocalShard()
      updateConfig { prev ->
        if (serverEpoch > prev.statsEpoch) prev.copy(statsEpoch = serverEpoch) else prev
      }
    }
  }

  @Volatile
  private var applyingRemoteModule: String? = null

  private var inForeground: Boolean = false
  private val wsLock = Any()
  private var wsGeneration = 0L
  private var wsConnecting = false
  private var activeWebSocket: WebSocket? = null

  private var reconnectJob: Job? = null
  private var reconnectAttempt = 0

  private val httpClient: OkHttpClient by lazy {
    XmusicHttpClients.baseClient.newBuilder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(25, TimeUnit.SECONDS)
      .writeTimeout(25, TimeUnit.SECONDS)
      .build()
  }

  private val wsClient: OkHttpClient by lazy {
    XmusicHttpClients.baseClient.newBuilder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(0, TimeUnit.MILLISECONDS)
      .pingInterval(30, TimeUnit.SECONDS)
      .build()
  }

  init {
    scope.launch(storageEngine.ioWriteDispatcher) {
      val loaded = parseConfigJson(runCatching { storageEngine.getItem(KEY_CONFIG) }.getOrNull())
      val defaultName = permissionHelper.getDeviceName().ifBlank { "Xmusic Android" }
      val effective = if (loaded.deviceName.isBlank()) loaded.copy(deviceName = defaultName) else loaded
      synchronized(configLock) {
        if (!configLoaded) {
          storedConfig = effective
          configLoaded = true
          publishStateLocked()
        }
      }
      if (inForeground && effective.isPaired) {
        openWebSocketIfNeeded()
        scope.launch(Dispatchers.IO) { syncAllInternal(forceInitialPush = false) }
      }
    }
  }

  private fun publishStateLocked() {
    val c = storedConfig
    _state.update { cur ->
      cur.copy(
        serverUrl = c.serverUrl,
        serverName = c.serverName,
        deviceId = c.deviceId,
        deviceName = c.deviceName,
        isPaired = c.isPaired,
        enabledModules = c.enabledModules,
        lastSyncAt = c.lastSyncAt,
        moduleRevisions = c.revisions.toMap(),
      )
    }
  }

  private fun updateConfig(transform: (StoredSyncConfig) -> StoredSyncConfig): StoredSyncConfig {
    val next = synchronized(configLock) {
      configLoaded = true
      val updated = transform(storedConfig)
      storedConfig = updated
      publishStateLocked()
      updated
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      runCatching { storageEngine.setItem(KEY_CONFIG, serializeConfigJson(next)) }
    }
    return next
  }

  private fun currentConfig(): StoredSyncConfig = synchronized(configLock) { storedConfig }

  fun pair(rawServerUrl: String, secret: String, rawDeviceName: String = "") {
    scope.launch {
      val cleanSecret = secret.trim()
      if (cleanSecret.isEmpty()) {
        _state.update { it.copy(lastError = "Pair code or master key is required") }
        return@launch
      }
      val baseUrl = try {
        normalizeServerUrl(rawServerUrl)
      } catch (e: Exception) {
        _state.update { it.copy(lastError = e.message ?: "Invalid server URL") }
        return@launch
      }
      val devName = rawDeviceName.trim().ifBlank {
        permissionHelper.getDeviceName().ifBlank { "Xmusic Android" }
      }
      _state.update { it.copy(serverUrl = baseUrl, isConnecting = true, lastError = null, statusMessage = "Pairing...") }
      appLogRepository?.log(LogLevel.INFO, LogCategory.SYNC, "CloudSync", "Pairing with $baseUrl as $devName", alwaysRecord = true)

      try {
        val pairObj = withContext(Dispatchers.IO) {
          val reqBody = JSONObject().apply {
            put("secret", cleanSecret)
            put("deviceName", devName)
            put("platform", "android")
          }.toString().toRequestBody(JSON_MEDIA)
          val req = Request.Builder()
            .url("$baseUrl/api/v1/auth/pair")
            .post(reqBody)
            .build()
          httpClient.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
              val msg = runCatching { JSONObject(bodyStr).optString("error") }.getOrNull().orEmpty()
              error(msg.ifBlank { "HTTP ${resp.code}" })
            }
            JSONObject(bodyStr)
          }
        }

        val devId = pairObj.getString("deviceId")
        val token = pairObj.getString("token")
        val serverName = pairObj.optString("serverName", "Xmusic Cloud Sync")
        updateConfig { prev ->
          // Do not blindly mark settings dirty on initial pairing: if the server already has
          // settings (remoteRev > 0), a freshly installed device must pull them first rather
          // than overwriting existing devices with factory defaults.
          prev.copy(
            serverUrl = baseUrl,
            serverName = serverName,
            deviceId = devId,
            deviceName = devName,
            token = token,
            revisions = emptyMap(),
            dirtyModules = prev.enabledModules - MODULE_SETTINGS,
            statsEpoch = 0L,
          )
        }
        _state.update { it.copy(isConnecting = false, lastError = null, statusMessage = "Paired") }
        appLogRepository?.log(LogLevel.INFO, LogCategory.SYNC, "CloudSync", "Paired with $serverName ($devId)", alwaysRecord = true)
        openWebSocketIfNeeded()
        withContext(Dispatchers.IO) {
          syncAllInternal(forceInitialPush = true)
        }
      } catch (e: Exception) {
        appLogRepository?.log(LogLevel.ERROR, LogCategory.SYNC, "CloudSync", "Pair failed: ${e.message}", e)
        _state.update {
          it.copy(
            isConnecting = false,
            lastError = e.message ?: "Pairing failed",
            statusMessage = "",
          )
        }
      }
    }
  }

  fun unpair() {
    val cfg = currentConfig()
    debounceJobs.values.forEach { it.cancel() }
    debounceJobs.clear()
    updateConfig { prev ->
      prev.copy(
        deviceId = "",
        token = "",
        revisions = emptyMap(),
        dirtyModules = emptySet(),
        statsEpoch = 0L,
      )
    }
    closeWebSocket("Unpaired")
    _state.update { it.copy(isConnected = false, isConnecting = false, isSyncing = false, lastError = null, statusMessage = "") }
    if (cfg.isPaired) {
      appLogRepository?.log(
        LogLevel.INFO,
        LogCategory.SYNC,
        "CloudSync",
        "Unpaired from ${cfg.serverUrl} (deviceId=${cfg.deviceId})",
        alwaysRecord = true,
      )
      scope.launch(Dispatchers.IO) {
        runCatching {
          val req = Request.Builder()
            .url("${cfg.serverUrl}/api/v1/devices/${cfg.deviceId}")
            .header("Authorization", "Bearer ${cfg.token}")
            .delete()
            .build()
          httpClient.newCall(req).execute().close()
        }
      }
    }
  }

  fun setModuleEnabled(module: String, enabled: Boolean) {
    if (module !in ALL_MODULES) return
    val next = updateConfig { prev ->
      val updated = if (enabled) prev.enabledModules + module else prev.enabledModules - module
      val dirty = if (enabled) prev.dirtyModules + module else prev.dirtyModules - module
      prev.copy(enabledModules = updated, dirtyModules = dirty)
    }
    if (enabled && next.isPaired) {
      scope.launch(Dispatchers.IO) { syncSingleModuleInternal(module) }
    }
  }

  fun markDirty(module: String) {
    if (module !in ALL_MODULES) return
    if (applyingRemoteModule == module) return
    val cfg = currentConfig()
    if (!cfg.isPaired || module !in cfg.enabledModules) return

    bumpDirtyGen(module)
    updateConfig { prev -> prev.copy(dirtyModules = prev.dirtyModules + module) }
    scheduleModuleDebounce(module)
  }

  fun onAppForeground() {
    synchronized(wsLock) { inForeground = true }
    val cfg = currentConfig()
    if (!cfg.isPaired) return
    openWebSocketIfNeeded()
    scope.launch(Dispatchers.IO) {
      syncAllInternal(forceInitialPush = false)
    }
  }

  fun onAppBackground() {
    synchronized(wsLock) { inForeground = false }
    val cfg = currentConfig()
    closeWebSocket("Background")
    if (cfg.isPaired && (cfg.dirtyModules.isNotEmpty() || debounceJobs.isNotEmpty())) {
      debounceJobs.values.forEach { it.cancel() }
      debounceJobs.clear()
      scope.launch(Dispatchers.IO) {
        syncAllInternal(forceInitialPush = false)
      }
    }
  }

  fun syncNow() {
    val cfg = currentConfig()
    if (!cfg.isPaired) return
    openWebSocketIfNeeded()
    scope.launch(Dispatchers.IO) {
      syncAllInternal(forceInitialPush = false)
    }
  }

  suspend fun listDevices(): Result<List<XmusicSyncDevice>> = withContext(Dispatchers.IO) {
    runCatching {
      val cfg = currentConfig()
      require(cfg.isPaired) { "Not paired" }
      val req = Request.Builder()
        .url("${cfg.serverUrl}/api/v1/devices")
        .header("Authorization", "Bearer ${cfg.token}")
        .get()
        .build()
      val obj = executeJsonRequest(req)
      val arr = obj.optJSONArray("devices") ?: JSONArray()
      buildList(arr.length()) {
        for (i in 0 until arr.length()) {
          val d = arr.optJSONObject(i) ?: continue
          add(
            XmusicSyncDevice(
              id = d.optString("id"),
              name = d.optString("name"),
              platform = d.optString("platform"),
              createdAt = d.optLong("createdAt", 0L),
              lastSeenAt = d.optLong("lastSeenAt", 0L),
              online = d.optBoolean("online", false),
            ),
          )
        }
      }.also { list -> _state.update { it.copy(deviceCount = list.size) } }
    }
  }

  suspend fun revokeDevice(targetDeviceId: String): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
      val cfg = currentConfig()
      require(cfg.isPaired) { "Not paired" }
      val req = Request.Builder()
        .url("${cfg.serverUrl}/api/v1/devices/$targetDeviceId")
        .header("Authorization", "Bearer ${cfg.token}")
        .delete()
        .build()
      executeJsonRequest(req)
      if (targetDeviceId == cfg.deviceId) {
        unpair()
      }
    }
  }

  suspend fun fetchModuleHistory(module: String): Result<List<XmusicSyncRevisionInfo>> = withContext(Dispatchers.IO) {
    runCatching {
      val cfg = currentConfig()
      require(cfg.isPaired) { "Not paired" }
      require(module in ALL_MODULES) { "Invalid module" }
      val req = Request.Builder()
        .url("${cfg.serverUrl}/api/v1/sync/modules/$module/history")
        .header("Authorization", "Bearer ${cfg.token}")
        .get()
        .build()
      val obj = executeJsonRequest(req)
      val arr = obj.optJSONArray("history") ?: JSONArray()
      buildList(arr.length()) {
        for (i in 0 until arr.length()) {
          val r = arr.optJSONObject(i) ?: continue
          add(
            XmusicSyncRevisionInfo(
              module = r.optString("module", module),
              revision = r.optLong("revision", 0L),
              sha256 = r.optString("sha256", ""),
              createdAt = r.optLong("createdAt", 0L),
              deviceId = r.optString("deviceId", ""),
              sizeBytes = r.optInt("sizeBytes", 0),
            ),
          )
        }
      }
    }
  }

  suspend fun rollbackModule(module: String, revision: Long): Result<Long> = withContext(Dispatchers.IO) {
    runCatching {
      syncMutex.withLock {
        val cfg = currentConfig()
        require(cfg.isPaired) { "Not paired" }
        val body = JSONObject().put("revision", revision).toString().toRequestBody(JSON_MEDIA)
        val req = Request.Builder()
          .url("${cfg.serverUrl}/api/v1/sync/modules/$module/rollback")
          .header("Authorization", "Bearer ${cfg.token}")
          .post(body)
          .build()
        val resp = executeJsonRequest(req)
        val newRev = resp.optLong("revision", 0L)
        if (module == MODULE_LISTENING_STATS) {
          val serverEpoch = resp.optLong("statsEpoch", 0L)
          listeningStatsRepository.resetLocalShard()
          if (serverEpoch > 0L) {
            updateConfig { prev ->
              if (serverEpoch > prev.statsEpoch) prev.copy(statsEpoch = serverEpoch) else prev
            }
          }
        }
        resp.optJSONObject("payload")?.let { payload ->
          applyRemoteModulePayload(module, payload)
        }
        updateConfig { prev ->
          prev.copy(
            revisions = prev.revisions + (module to newRev),
            dirtyModules = prev.dirtyModules - module,
            lastSyncAt = System.currentTimeMillis(),
          )
        }
        newRev
      }
    }
  }

  private suspend fun syncAllInternal(forceInitialPush: Boolean) {
    syncMutex.withLock {
      val cfg = currentConfig()
      if (!cfg.isPaired) return
      _state.update { it.copy(isSyncing = true, lastError = null) }
      try {
        val summaryReq = Request.Builder()
          .url("${cfg.serverUrl}/api/v1/sync/summary")
          .header("Authorization", "Bearer ${cfg.token}")
          .get()
          .build()
        val summary = executeJsonRequest(summaryReq)
        val deviceCount = summary.optInt("deviceCount", _state.value.deviceCount)
        val serverName = summary.optString("serverName", cfg.serverName)
        val remoteModules = summary.optJSONObject("modules") ?: JSONObject()
        handleStatsEpochIfAdvanced(summary.optLong("statsEpoch", 0L))
        _state.update { it.copy(deviceCount = deviceCount, serverName = serverName) }

        for (module in ALL_MODULES) {
          val latestCfg = currentConfig()
          if (module !in latestCfg.enabledModules) continue
          val localRev = latestCfg.revisions[module] ?: 0L
          val remoteRev = remoteModules.optJSONObject(module)?.optLong("revision", 0L) ?: 0L
          val isDirty = module in latestCfg.dirtyModules

          when {
            // For settings on initial pairing, pull existing server settings first so a fresh
            // device never overwrites other devices with factory defaults.
            module == MODULE_SETTINGS && localRev == 0L && remoteRev > 0L && !isDirty -> {
              pullModuleLocked(latestCfg, module)
            }
            isDirty || (forceInitialPush && localRev == 0L) -> {
              pushModuleLocked(latestCfg, module, localRev)
            }
            remoteRev > localRev -> {
              pullModuleLocked(latestCfg, module)
            }
            localRev == 0L && remoteRev == 0L -> {
              pushModuleLocked(latestCfg, module, 0L)
            }
          }
        }
        updateConfig { it.copy(serverName = serverName, lastSyncAt = System.currentTimeMillis()) }
        _state.update { it.copy(isSyncing = false, lastError = null, statusMessage = "Synced") }
        appLogRepository?.log(
          LogLevel.INFO,
          LogCategory.SYNC,
          "CloudSync",
          "Sync completed (server=$serverName, devices=$deviceCount)",
          alwaysRecord = true,
        )
      } catch (e: UnauthorizedException) {
        appLogRepository?.log(LogLevel.WARN, LogCategory.SYNC, "CloudSync", "Sync rejected: unauthorized token")
        handleUnauthorized()
      } catch (e: Exception) {
        appLogRepository?.log(LogLevel.ERROR, LogCategory.SYNC, "CloudSync", "Sync failed: ${e.message}", e)
        _state.update { it.copy(isSyncing = false, lastError = e.message ?: "Sync failed") }
      }
    }
  }

  private suspend fun syncSingleModuleInternal(module: String) {
    syncMutex.withLock {
      val cfg = currentConfig()
      if (!cfg.isPaired || module !in cfg.enabledModules) return
      _state.update { it.copy(isSyncing = true, lastError = null) }
      try {
        val localRev = cfg.revisions[module] ?: 0L
        if (module in cfg.dirtyModules) {
          pushModuleLocked(cfg, module, localRev)
        } else {
          pullModuleLocked(cfg, module)
        }
        updateConfig { it.copy(lastSyncAt = System.currentTimeMillis()) }
        _state.update { it.copy(isSyncing = false, lastError = null, statusMessage = "Synced") }
      } catch (e: UnauthorizedException) {
        handleUnauthorized()
      } catch (e: Exception) {
        appLogRepository?.log(LogLevel.ERROR, LogCategory.SYNC, "CloudSync", "Module $module sync failed: ${e.message}", e)
        _state.update { it.copy(isSyncing = false, lastError = e.message ?: "Sync failed") }
      }
    }
  }

  private suspend fun pushModuleLocked(cfg: StoredSyncConfig, module: String, baseRevision: Long) {
    val genBeforePush = currentDirtyGen(module)
    val payloadObj = exportLocalModulePayload(module, cfg)
    val reqJson = JSONObject().apply {
      put("baseRevision", baseRevision)
      put("payload", payloadObj)
    }.toString()
    val gzBytes = gzipUtf8(reqJson)
    val req = Request.Builder()
      .url("${cfg.serverUrl}/api/v1/sync/modules/$module")
      .header("Authorization", "Bearer ${cfg.token}")
      .header("Content-Encoding", "gzip")
      .post(gzBytes.toRequestBody(JSON_MEDIA))
      .build()
    val resp = executeJsonRequest(req)
    val newRev = resp.optLong("revision", baseRevision)
    val merged = resp.optBoolean("merged", false)
    if (module == MODULE_LISTENING_STATS) {
      handleStatsEpochIfAdvanced(resp.optLong("statsEpoch", 0L))
    }
    val mutatedDuringPush = currentDirtyGen(module) != genBeforePush
    if ((merged && !mutatedDuringPush) || module == MODULE_LISTENING_STATS) {
      resp.optJSONObject("payload")?.let { serverPayload ->
        applyRemoteModulePayload(module, serverPayload)
      }
    }
    updateConfig { prev ->
      prev.copy(
        revisions = prev.revisions + (module to newRev),
        dirtyModules = if (mutatedDuringPush) prev.dirtyModules + module else prev.dirtyModules - module,
      )
    }
    if (mutatedDuringPush) {
      scheduleModuleDebounce(module)
    }
  }

  private suspend fun pullModuleLocked(cfg: StoredSyncConfig, module: String) {
    val localRev = cfg.revisions[module] ?: 0L
    val genBeforePull = currentDirtyGen(module)
    val req = Request.Builder()
      .url("${cfg.serverUrl}/api/v1/sync/modules/$module")
      .header("Authorization", "Bearer ${cfg.token}")
      .get()
      .build()
    val resp = executeJsonRequest(req)
    val rev = resp.optLong("revision", 0L)
    val payload = resp.optJSONObject("payload")
    if (module == MODULE_LISTENING_STATS) {
      handleStatsEpochIfAdvanced(resp.optLong("statsEpoch", 0L))
    }
    val mutatedDuringPull = currentDirtyGen(module) != genBeforePull || module in currentConfig().dirtyModules
    if (rev > localRev && payload != null && !mutatedDuringPull) {
      applyRemoteModulePayload(module, payload)
      updateConfig { prev ->
        prev.copy(
          revisions = prev.revisions + (module to rev),
          dirtyModules = prev.dirtyModules - module,
        )
      }
    }
  }

  private fun exportLocalModulePayload(module: String, cfg: StoredSyncConfig): JSONObject {
    return when (module) {
      MODULE_PLAYLISTS -> {
        val defaultArr = JSONArray().apply {
          playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_DEFAULT).forEach { put(it.toStorageJson()) }
        }
        val loveArr = JSONArray().apply {
          playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_LOVE).forEach { put(it.toStorageJson()) }
        }
        val userArr = JSONArray().apply {
          for (list in playlistRepository.userPlaylists.value) {
            put(list.toJson().apply {
              put("list", JSONArray().apply {
                playlistRepository.getTracksSnapshot(list.id).forEach { put(it.toStorageJson()) }
              })
            })
          }
        }
        JSONObject().apply {
          put("defaultList", defaultArr)
          put("loveList", loveArr)
          put("userList", userArr)
        }
      }
      MODULE_LISTENING_STATS -> listeningStatsRepository.exportLocalShardJson()
      MODULE_SETTINGS -> {
        val raw = storageEngine.getItem(SettingsRepository.KEY_SETTING)
          ?: SettingsRepository.mergeSettingsJson(null, settingsRepository.settings.value)
        SettingsRepository.exportSyncableSettingsJson(raw, includeApiSource = MODULE_USER_APIS in cfg.enabledModules)
      }
      MODULE_EQ_PROFILES -> audioEffectsRepository.exportSyncableProfilesJson()
      MODULE_DISLIKE_RULES -> JSONObject().put("rules", storageEngine.getItem(BackupRepository.KEY_DISLIKE).orEmpty())
      MODULE_USER_APIS -> userApiRepository.exportSyncPayloadJson()
      else -> JSONObject()
    }
  }

  private suspend fun applyRemoteModulePayload(module: String, payload: JSONObject) {
    applyingRemoteModule = module
    try {
      when (module) {
        MODULE_PLAYLISTS -> {
          val (defList, loveList, userLists) = BackupRepository.parsePlaylistPayload(payload)
          val hasDefault = payload.has("defaultList")
          val hasLove = payload.has("loveList")
          val hasUserList = payload.has("userList")
          if (hasDefault || hasLove || hasUserList) {
            playlistRepository.applyRestoredPlaylists(
              defaultTracks = if (hasDefault) defList else null,
              loveTracks = if (hasLove) loveList else null,
              userLists = if (hasUserList) userLists else null,
            )
          }
        }
        MODULE_LISTENING_STATS -> listeningStatsRepository.applySyncedAggregatedStats(payload)
        MODULE_SETTINGS -> {
          val cfg = currentConfig()
          val currentRaw = storageEngine.getItem(SettingsRepository.KEY_SETTING)
          val merged = SettingsRepository.mergeRemoteSettingsPreservingLocal(
            currentRawJson = currentRaw,
            remoteObj = payload,
            includeApiSource = MODULE_USER_APIS in cfg.enabledModules,
          )
          settingsRepository.applyRestoredSettingsSync(merged)
        }
        MODULE_EQ_PROFILES -> audioEffectsRepository.applySyncedProfilesJson(payload)
        MODULE_DISLIKE_RULES -> {
          storageEngine.setItem(BackupRepository.KEY_DISLIKE, payload.optString("rules", ""))
        }
        MODULE_USER_APIS -> userApiRepository.applySyncedApisJson(payload)
      }
    } finally {
      applyingRemoteModule = null
    }
  }

  private fun openWebSocketIfNeeded() {
    val cfg = currentConfig()
    if (!cfg.isPaired) return
    val gen: Long = synchronized(wsLock) {
      if (!inForeground || activeWebSocket != null || wsConnecting) return
      wsConnecting = true
      reconnectJob?.cancel()
      reconnectJob = null
      ++wsGeneration
    }

    val wsUrl = toWebSocketUrl(cfg.serverUrl)
    val req = Request.Builder()
      .url(wsUrl)
      .header("Authorization", "Bearer ${cfg.token}")
      .build()

    _state.update { it.copy(isConnecting = true) }
    val created = try {
      wsClient.newWebSocket(req, object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
          val accepted = synchronized(wsLock) {
            if (wsGeneration != gen || !inForeground) {
              false
            } else {
              activeWebSocket = webSocket
              wsConnecting = false
              reconnectAttempt = 0
              true
            }
          }
          if (!accepted) {
            webSocket.close(1000, "Superseded")
            return
          }
          _state.update { it.copy(isConnecting = false, isConnected = true, lastError = null) }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
          val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
          if (obj.optString("type") == "module_updated") {
            val mod = obj.optString("module", "")
            val rev = obj.optLong("revision", 0L)
            val latestCfg = currentConfig()
            val localRev = latestCfg.revisions[mod] ?: 0L
            if (mod in latestCfg.enabledModules && rev > localRev) {
              scope.launch(Dispatchers.IO) { syncSingleModuleInternal(mod) }
            }
          }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
          val isCurrent = synchronized(wsLock) {
            if (wsGeneration != gen) return@synchronized false
            if (activeWebSocket === webSocket) activeWebSocket = null
            wsConnecting = false
            true
          }
          if (!isCurrent) return
          _state.update { it.copy(isConnecting = false, isConnected = false) }
          if (response?.code == 401) {
            handleUnauthorized()
            return
          }
          scheduleReconnect()
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
          val shouldReconnect = synchronized(wsLock) {
            if (wsGeneration != gen) return@synchronized null
            if (activeWebSocket === webSocket) activeWebSocket = null
            wsConnecting = false
            inForeground
          } ?: return
          _state.update { it.copy(isConnecting = false, isConnected = false) }
          if (code == 1008) {
            handleUnauthorized()
            return
          }
          if (shouldReconnect && currentConfig().isPaired) {
            scheduleReconnect()
          }
        }
      })
    } catch (_: Exception) {
      synchronized(wsLock) {
        if (wsGeneration == gen) wsConnecting = false
      }
      _state.update { it.copy(isConnecting = false, isConnected = false) }
      return
    }

    val supersedeCreated = synchronized(wsLock) {
      if (wsGeneration == gen && inForeground) {
        if (activeWebSocket == null) activeWebSocket = created
        false
      } else {
        true
      }
    }
    if (supersedeCreated) {
      created.close(1000, "Superseded")
    }
  }

  private fun scheduleReconnect() {
    val cfg = currentConfig()
    if (!cfg.isPaired) return
    val delayMs = synchronized(wsLock) {
      if (!inForeground) return
      reconnectJob?.cancel()
      val idx = reconnectAttempt.coerceAtMost(RECONNECT_DELAYS_MS.lastIndex)
      val d = RECONNECT_DELAYS_MS[idx]
      reconnectAttempt++
      d
    }
    val job = scope.launch(Dispatchers.IO) {
      delay(delayMs)
      val stillFg = synchronized(wsLock) { inForeground }
      if (stillFg && currentConfig().isPaired) {
        openWebSocketIfNeeded()
        syncAllInternal(forceInitialPush = false)
      }
    }
    synchronized(wsLock) {
      if (inForeground) {
        reconnectJob = job
      } else {
        job.cancel()
      }
    }
  }

  private fun closeWebSocket(reason: String) {
    val toClose = synchronized(wsLock) {
      wsGeneration++
      wsConnecting = false
      reconnectJob?.cancel()
      reconnectJob = null
      val ws = activeWebSocket
      activeWebSocket = null
      ws
    }
    toClose?.close(1000, reason)
    _state.update { it.copy(isConnecting = false, isConnected = false) }
  }

  private fun handleUnauthorized() {
    updateConfig { prev -> prev.copy(token = "", deviceId = "") }
    closeWebSocket("Unauthorized")
    _state.update {
      it.copy(
        isConnecting = false,
        isConnected = false,
        isSyncing = false,
        lastError = "Device token expired or revoked, please pair again",
      )
    }
  }

  private class UnauthorizedException : Exception("Unauthorized")

  private fun executeJsonRequest(req: Request): JSONObject {
    httpClient.newCall(req).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      if (resp.code == 401) throw UnauthorizedException()
      if (!resp.isSuccessful) {
        val msg = runCatching { JSONObject(body).optString("error") }.getOrNull().orEmpty()
        error(msg.ifBlank { "HTTP ${resp.code}" })
      }
      return if (body.isBlank()) JSONObject() else JSONObject(body)
    }
  }
}
