package com.startips.xmusic.data.sync

import androidx.compose.runtime.Immutable
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.UserPlaylistInfo
import com.startips.xmusic.core.network.XmusicHttpClients
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.storage.XmusicStorageEngine
import com.startips.xmusic.core.util.DevicePermissionHelper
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
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

@Immutable
data class LxSyncUiState(
  val host: String = "",
  val serverName: String = "",
  val isConnecting: Boolean = false,
  val isConnected: Boolean = false,
  val statusMessage: String = "",
  val lastError: String? = null,
  val lastSyncAt: Long = 0L,
  val historyHosts: List<String> = emptyList(),
)

/**
 * Native LX Music v4 sync protocol client (HTTP handshake + RSA/AES-ECB key exchange + WebSocket RPC).
 */
class LxSyncClient(
  private val storageEngine: XmusicStorageEngine,
  private val playlistRepository: PlaylistRepository,
  private val permissionHelper: DevicePermissionHelper,
  private val scope: CoroutineScope,
  private val appLogRepository: AppLogRepository? = null,
) {
  companion object {
    const val HELLO_MSG = "Hello~::^-^::~v4~"
    const val ID_PREFIX = "OjppZDo6"

    private val BLOCKED_REMOTE_LIST_IDS = setOf(
      PlaylistRepository.LIST_ID_LOCAL,
      PlaylistRepository.LIST_ID_DOWNLOAD,
    )
    private val BUILTIN_LIST_IDS = setOf(
      PlaylistRepository.LIST_ID_LOVE,
      PlaylistRepository.LIST_ID_DEFAULT,
      PlaylistRepository.LIST_ID_LOCAL,
      PlaylistRepository.LIST_ID_DOWNLOAD,
    )

    internal fun isAllowedRemoteListId(listId: String): Boolean {
      val id = listId.trim()
      return id.isNotEmpty() && id !in BLOCKED_REMOTE_LIST_IDS
    }
    const val AUTH_MSG = "lx-music auth::"
    const val MSG_CONNECT = "lx-music connect"

    private const val KEY_SYNC_HOST = "@sync_last_host"
    private const val KEY_SYNC_HISTORY = "@sync_host_history_v1"
    private const val KEY_AUTH_PREFIX = "@sync_auth_key_"

    internal fun normalizeHostBaseUrl(rawHost: String): String {
      val trimmed = rawHost.trim().trimEnd('/')
      require(trimmed.isNotEmpty()) { "Host is empty" }
      return if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        trimmed
      } else {
        "http://$trimmed"
      }
    }

    internal fun toWebSocketUrl(httpBase: String, clientId: String, encryptedToken: String): String {
      val wsBase = when {
        httpBase.startsWith("https://", ignoreCase = true) -> "wss://" + httpBase.substring(8)
        httpBase.startsWith("http://", ignoreCase = true) -> "ws://" + httpBase.substring(7)
        else -> "ws://$httpBase"
      }
      val iEnc = URLEncoder.encode(clientId, "UTF-8")
      val tEnc = URLEncoder.encode(encryptedToken, "UTF-8")
      return "$wsBase/socket?i=$iEnc&t=$tEnc"
    }

    internal fun deriveAuthKeyBase64(authCode: String): String {
      val md5Hex = MessageDigest.getInstance("MD5")
        .digest(authCode.toByteArray(StandardCharsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
      val keyBytes = md5Hex.take(16).toByteArray(StandardCharsets.UTF_8)
      return Base64.getEncoder().encodeToString(keyBytes)
    }

    internal fun aesEncryptUtf8(plainText: String, base64Key: String): String {
      val keyBytes = Base64.getDecoder().decode(base64Key)
      val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
      cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"))
      val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
      return Base64.getEncoder().encodeToString(encrypted)
    }

    internal fun aesDecryptUtf8(base64Cipher: String, base64Key: String): String {
      val keyBytes = Base64.getDecoder().decode(base64Key)
      val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
      cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"))
      val decoded = Base64.getDecoder().decode(base64Cipher.trim())
      return String(cipher.doFinal(decoded), StandardCharsets.UTF_8)
    }

    internal fun buildRpcReturnFrame(id: String, result: Any?): String {
      return JSONObject().apply {
        put("id", id)
        put("action", "return")
        put("data", result ?: JSONObject.NULL)
      }.toString()
    }

    internal fun buildRpcCallFrame(id: String, path: String, args: List<Any?>): String {
      return JSONObject().apply {
        put("id", id)
        put("action", "call")
        put("path", path)
        put("args", JSONArray().apply { args.forEach { put(it ?: JSONObject.NULL) } })
      }.toString()
    }
  }

  private data class SyncKeyInfo(
    val serverId: String,
    val clientId: String,
    val key: String,
    val serverName: String,
  ) {
    fun toJson(): String = JSONObject().apply {
      put("serverId", serverId)
      put("clientId", clientId)
      put("key", key)
      put("serverName", serverName)
    }.toString()

    companion object {
      fun fromJson(raw: String?): SyncKeyInfo? {
        if (raw.isNullOrBlank()) return null
        return try {
          val o = JSONObject(raw)
          val cId = o.optString("clientId", "")
          val key = o.optString("key", "")
          if (cId.isEmpty() || key.isEmpty()) return null
          SyncKeyInfo(
            serverId = o.optString("serverId", ""),
            clientId = cId,
            key = key,
            serverName = o.optString("serverName", "LX Server"),
          )
        } catch (_: Exception) {
          null
        }
      }
    }
  }

  private val _state = MutableStateFlow(LxSyncUiState())
  val state: StateFlow<LxSyncUiState> = _state.asStateFlow()

  private val socketLock = Any()
  @Volatile
  private var activeWebSocket: WebSocket? = null
  @Volatile
  private var activeKeyInfo: SyncKeyInfo? = null
  @Volatile
  private var heartbeatJob: Job? = null

  init {
    scope.launch(storageEngine.ioWriteDispatcher) {
      val initial = runCatching { loadInitialState() }.getOrNull() ?: return@launch
      _state.update { cur ->
        if (cur.isConnecting || cur.isConnected || cur.host.isNotBlank() || cur.historyHosts.isNotEmpty()) {
          cur
        } else {
          cur.copy(host = initial.host, historyHosts = initial.historyHosts)
        }
      }
    }
  }

  private fun loadInitialState(): LxSyncUiState {
    val host = storageEngine.getItem(KEY_SYNC_HOST).orEmpty()
    val history = parseHistory(storageEngine.getItem(KEY_SYNC_HISTORY))
    return LxSyncUiState(host = host, historyHosts = history)
  }

  private fun parseHistory(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
      val arr = JSONArray(raw)
      buildList(arr.length()) {
        for (i in 0 until arr.length()) {
          arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
        }
      }
    } catch (_: Exception) {
      emptyList()
    }
  }

  fun connect(rawHost: String, authCode: String) {
    scope.launch {
      _state.update { it.copy(host = rawHost.trim(), isConnecting = true, lastError = null, statusMessage = "Connecting...") }
      appLogRepository?.log(LogLevel.INFO, LogCategory.SYNC, "LxSync", "Connecting to ${rawHost.trim()}", alwaysRecord = true)
      try {
        val baseUrl = normalizeHostBaseUrl(rawHost)
        val keyInfo = withContext(Dispatchers.IO) {
          performHandshake(baseUrl, authCode.trim())
        }
        withContext(storageEngine.ioWriteDispatcher) {
          saveHostHistory(baseUrl)
        }
        activeKeyInfo = keyInfo
        openSocket(baseUrl, keyInfo)
      } catch (e: Exception) {
        appLogRepository?.log(LogLevel.ERROR, LogCategory.SYNC, "LxSync", "Connect failed: ${e.message}", e)
        _state.update {
          it.copy(
            isConnecting = false,
            isConnected = false,
            lastError = e.message ?: "Connection failed",
            statusMessage = "",
          )
        }
      }
    }
  }

  fun disconnect() {
    val old = synchronized(socketLock) {
      heartbeatJob?.cancel()
      heartbeatJob = null
      val ws = activeWebSocket
      activeWebSocket = null
      ws
    }
    old?.close(1000, "User disconnect")
    _state.update { it.copy(isConnecting = false, isConnected = false, statusMessage = "") }
  }

  fun requestSyncNow() {
    val ws = activeWebSocket ?: return
    val keyInfo = activeKeyInfo ?: return
    val id = UUID.randomUUID().toString().take(8)
    val frame = buildRpcCallFrame(id, "list:sync:list_sync_get_sync_mode", emptyList())
    runCatching {
      val cipher = aesEncryptUtf8(frame, keyInfo.key)
      ws.send(cipher)
    }
  }

  private fun performHandshake(baseUrl: String, authCode: String): SyncKeyInfo {
    val helloReq = Request.Builder().url("$baseUrl/hello").get().build()
    val helloResp = XmusicHttpClients.baseClient.newCall(helloReq).execute().use { r ->
      if (!r.isSuccessful) error("Server unreachable (HTTP ${r.code})")
      r.body?.string().orEmpty()
    }
    if (helloResp != HELLO_MSG) error("Incompatible LX Sync server version")

    val idReq = Request.Builder().url("$baseUrl/id").get().build()
    val idResp = XmusicHttpClients.baseClient.newCall(idReq).execute().use { r ->
      if (!r.isSuccessful) error("Failed to fetch server id (HTTP ${r.code})")
      r.body?.string().orEmpty()
    }
    if (!idResp.startsWith(ID_PREFIX)) error("Invalid server identity header")
    val serverId = idResp.removePrefix(ID_PREFIX)

    val saved = SyncKeyInfo.fromJson(storageEngine.getItem("$KEY_AUTH_PREFIX$serverId"))
    if (saved != null && authCode.isEmpty()) {
      if (verifySavedKey(baseUrl, saved)) return saved
    }
    require(authCode.isNotEmpty()) { "Auth code required" }

    val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
    val kp = kpg.generateKeyPair()
    val pubB64 = Base64.getEncoder().encodeToString(kp.public.encoded)
    val privB64 = Base64.getEncoder().encodeToString(kp.private.encoded)
    val deviceName = permissionHelper.getDeviceName().ifBlank { "Xmusic Android" }
    val aesKey = deriveAuthKeyBase64(authCode)
    val authBody = "$AUTH_MSG\n$pubB64\n$deviceName\nlx_music_mobile"
    val mHeader = aesEncryptUtf8(authBody, aesKey)

    val authReq = Request.Builder().url("$baseUrl/ah").header("m", mHeader).get().build()
    val authRespB64 = XmusicHttpClients.baseClient.newCall(authReq).execute().use { r ->
      if (!r.isSuccessful) error("Authentication rejected (HTTP ${r.code})")
      r.body?.string().orEmpty()
    }
    val keySpec = PKCS8EncodedKeySpec(Base64.getDecoder().decode(privB64))
    val privKey = KeyFactory.getInstance("RSA").generatePrivate(keySpec)
    val rsaCipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA1AndMGF1Padding").apply {
      init(Cipher.DECRYPT_MODE, privKey)
    }
    val plainJson = String(rsaCipher.doFinal(Base64.getDecoder().decode(authRespB64.trim())), StandardCharsets.UTF_8)
    val obj = JSONObject(plainJson)
    val info = SyncKeyInfo(
      serverId = serverId,
      clientId = obj.getString("clientId"),
      key = obj.getString("key"),
      serverName = obj.optString("serverName", baseUrl),
    )
    storageEngine.setItem("$KEY_AUTH_PREFIX$serverId", info.toJson())
    return info
  }

  private fun verifySavedKey(baseUrl: String, saved: SyncKeyInfo): Boolean {
    return runCatching {
      val m = aesEncryptUtf8(AUTH_MSG + permissionHelper.getDeviceName(), saved.key)
      val req = Request.Builder().url("$baseUrl/ah")
        .header("i", saved.clientId)
        .header("m", m)
        .get()
        .build()
      val cipher = XmusicHttpClients.baseClient.newCall(req).execute().use { r ->
        if (!r.isSuccessful) return false
        r.body?.string().orEmpty()
      }
      aesDecryptUtf8(cipher, saved.key) == HELLO_MSG
    }.getOrDefault(false)
  }

  private fun openSocket(baseUrl: String, keyInfo: SyncKeyInfo) {
    val token = aesEncryptUtf8(MSG_CONNECT, keyInfo.key)
    val wsUrl = toWebSocketUrl(baseUrl, keyInfo.clientId, token)
    val req = Request.Builder().url(wsUrl).build()
    val listener = object : WebSocketListener() {
      override fun onOpen(webSocket: WebSocket, response: Response) {
        val isCurrent = synchronized(socketLock) { webSocket === activeWebSocket }
        if (!isCurrent) {
          webSocket.close(1000, "Stale socket")
          return
        }
        _state.update {
          it.copy(
            isConnecting = false,
            isConnected = true,
            serverName = keyInfo.serverName,
            lastError = null,
            statusMessage = "Connected to ${keyInfo.serverName}",
          )
        }
        startHeartbeat(webSocket)
      }

      override fun onMessage(webSocket: WebSocket, text: String) {
        val isCurrent = synchronized(socketLock) { webSocket === activeWebSocket }
        if (!isCurrent) return
        if (text == "pong" || text == "ping") return
        val decrypted = runCatching { aesDecryptUtf8(text, keyInfo.key) }.getOrNull() ?: return
        handleIncomingRpc(webSocket, keyInfo.key, decrypted)
      }

      override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        val isCurrent = synchronized(socketLock) {
          if (webSocket !== activeWebSocket) return@synchronized false
          activeWebSocket = null
          heartbeatJob?.cancel()
          heartbeatJob = null
          true
        }
        if (!isCurrent) return
        _state.update {
          it.copy(
            isConnecting = false,
            isConnected = false,
            lastError = t.message ?: "WebSocket disconnected",
          )
        }
      }

      override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        val isCurrent = synchronized(socketLock) {
          if (webSocket !== activeWebSocket) return@synchronized false
          activeWebSocket = null
          heartbeatJob?.cancel()
          heartbeatJob = null
          true
        }
        if (!isCurrent) return
        _state.update { it.copy(isConnecting = false, isConnected = false) }
      }
    }
    val prev = synchronized(socketLock) {
      heartbeatJob?.cancel()
      heartbeatJob = null
      val old = activeWebSocket
      activeWebSocket = XmusicHttpClients.baseClient.newWebSocket(req, listener)
      old
    }
    prev?.close(1000, "Reconnect")
  }

  private fun startHeartbeat(webSocket: WebSocket) {
    synchronized(socketLock) {
      if (webSocket !== activeWebSocket) return
      heartbeatJob?.cancel()
      heartbeatJob = scope.launch(Dispatchers.IO) {
        while (isActive) {
          delay(25_000L)
          if (activeWebSocket !== webSocket) break
          if (!webSocket.send("ping")) break
        }
      }
    }
  }

  private fun handleIncomingRpc(ws: WebSocket, aesKey: String, jsonText: String) {
    val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return
    if (obj.optString("action") != "call") return
    val id = obj.optString("id", "")
    val path = obj.optString("path", "")
    val args = obj.optJSONArray("args") ?: JSONArray()

    var returnValue: Any? = true
    when {
      path.endsWith("list_sync_get_md5") -> {
        val listJson = exportListSnapshotForSync().toString()
        val md5 = MessageDigest.getInstance("MD5").digest(listJson.toByteArray(StandardCharsets.UTF_8))
          .joinToString("") { "%02x".format(it) }
        returnValue = md5
      }
      path.endsWith("list_sync_get_list_data") -> {
        returnValue = exportListSnapshotForSync()
      }
      path.endsWith("list_sync_set_list_data") -> {
        val payload = args.optJSONObject(0)
        if (payload != null) {
          applySyncedListData(payload)
          _state.update { it.copy(lastSyncAt = System.currentTimeMillis(), statusMessage = "Synced") }
        }
      }
      path.endsWith("list_sync_get_sync_mode") -> {
        returnValue = "merge_local_remote"
      }
      path.endsWith("list_sync_finished") -> {
        _state.update { it.copy(lastSyncAt = System.currentTimeMillis(), statusMessage = "Synced") }
      }
      path.endsWith("list_data_overwrite") -> {
        val payload = args.optJSONObject(0)
        if (payload != null) applySyncedListData(payload)
      }
      path.endsWith("list_music_add") -> {
        val listId = args.optString(0, "")
        val musicArr = args.optJSONArray(1)
        if (isAllowedRemoteListId(listId) && musicArr != null) {
          val tracks = buildList {
            for (i in 0 until musicArr.length()) {
              musicArr.optJSONObject(i)?.let { MusicTrack.fromStorageJson(it) }?.let { add(it) }
            }
          }
          if (tracks.isNotEmpty()) playlistRepository.addTracksToPlaylist(listId, tracks, atTop = false)
        }
      }
      path.endsWith("list_music_remove") -> {
        val listId = args.optString(0, "")
        val idsArr = args.optJSONArray(1)
        if (isAllowedRemoteListId(listId) && idsArr != null) {
          val ids = List(idsArr.length()) { i -> idsArr.optString(i) }.filter { it.isNotEmpty() }
          if (ids.isNotEmpty()) playlistRepository.removeTracksFromPlaylist(listId, ids)
        }
      }
    }

    if (id.isNotEmpty()) {
      val frame = buildRpcReturnFrame(id, returnValue)
      runCatching { ws.send(aesEncryptUtf8(frame, aesKey)) }
    }
  }

  private fun exportListSnapshotForSync(): JSONObject {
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
    return JSONObject().apply {
      put("defaultList", defaultArr)
      put("loveList", loveArr)
      put("userList", userArr)
    }
  }

  private fun applySyncedListData(payload: JSONObject) {
    val (defList, loveList, userLists) = com.startips.xmusic.data.backup.BackupRepository.parsePlaylistPayload(payload)
    val hasDefault = payload.has("defaultList")
    val hasLove = payload.has("loveList")
    val hasUserList = payload.has("userList")
    if (hasDefault || hasLove || hasUserList) {
      val safeUserLists = if (hasUserList) userLists.filter { (info, _) -> info.id !in BUILTIN_LIST_IDS } else null
      kotlinx.coroutines.runBlocking<Unit> {
        playlistRepository.applyRestoredPlaylists(
          defaultTracks = if (hasDefault) defList else null,
          loveTracks = if (hasLove) loveList else null,
          userLists = safeUserLists,
        )
      }
    }
  }

  private fun saveHostHistory(host: String) {
    storageEngine.setItem(KEY_SYNC_HOST, host)
    val next = (listOf(host) + _state.value.historyHosts.filterNot { it == host }).take(8)
    _state.update { it.copy(host = host, historyHosts = next) }
    storageEngine.setItem(KEY_SYNC_HISTORY, JSONArray(next).toString())
  }
}
