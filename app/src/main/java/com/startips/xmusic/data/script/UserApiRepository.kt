package com.startips.xmusic.data.script

import androidx.compose.runtime.Immutable
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SdkHttp
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.storage.XmusicStorageEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

@Immutable
data class UserApiInfo(
  val id: String,
  val name: String,
  val description: String,
  val version: String,
  val author: String,
  val homepage: String,
  val allowShowUpdateAlert: Boolean = true,
)

@Immutable
data class ParsedUserApiMeta(
  val name: String,
  val description: String,
  val version: String,
  val author: String,
  val homepage: String,
)

@Immutable
data class UserApiSourceCap(
  val actions: List<String>,
  val qualities: List<String>,
)

@Immutable
sealed interface UserApiStatus {
  data object Idle : UserApiStatus
  data class Initializing(val apiId: String, val name: String) : UserApiStatus
  data class Ready(
    val apiId: String,
    val name: String,
    val sources: Map<String, UserApiSourceCap>,
  ) : UserApiStatus
  data class Failed(val apiId: String, val name: String, val error: String) : UserApiStatus
}

data class ResolvedMusicUrl(
  val url: String,
  val actualQuality: String,
)

class UserApiRepository(
  private val storageEngine: XmusicStorageEngine,
  private val settingsRepository: SettingsRepository,
  private val quickJsEngine: QuickJsEngine,
  private val scope: CoroutineScope,
  private val appLogRepository: AppLogRepository? = null,
) {
  companion object {
    const val KEY_USER_API_LIST = "@user_api__"
    private val HEADER_COMMENT_RXP = Regex("""^/\*[\s\S]+?\*/""")
    private val TAG_LINE_RXP = Regex("""^\s?\*\s?@(\w+)\s(.+)$""")
    private val INFO_LIMITS = mapOf(
      "name" to 24,
      "description" to 36,
      "author" to 56,
      "homepage" to 1024,
      "version" to 36,
    )
    private val QUALITY_FALLBACK_ORDER = listOf("flac24bit", "flac", "320k", "128k")
    internal const val URL_CACHE_TTL_MS = 10L * 60L * 1000L

    internal data class CachedMusicUrl(
      val resolved: ResolvedMusicUrl,
      val cachedAtMs: Long,
    )

    internal fun isUrlCacheEntryFresh(
      cachedAtMs: Long,
      nowMs: Long,
      ttlMs: Long = URL_CACHE_TTL_MS,
    ): Boolean {
      if (cachedAtMs <= 0L || ttlMs <= 0L) return false
      val ageMs = nowMs - cachedAtMs
      return ageMs in 0L until ttlMs
    }

    internal fun parseScriptHeader(script: String): ParsedUserApiMeta? {
      val trimmed = script.trimStart()
      val headerMatch = HEADER_COMMENT_RXP.find(trimmed) ?: return null
      val values = HashMap<String, String>()
      for (line in headerMatch.value.split('\n', '\r')) {
        val m = TAG_LINE_RXP.find(line) ?: continue
        val key = m.groupValues[1]
        if (key !in INFO_LIMITS) continue
        var v = m.groupValues[2].trim()
        val maxLen = INFO_LIMITS[key] ?: 64
        if (v.length > maxLen) v = v.substring(0, maxLen) + "..."
        values[key] = v
      }
      return ParsedUserApiMeta(
        name = values["name"].orEmpty(),
        description = values["description"].orEmpty(),
        version = values["version"].orEmpty(),
        author = values["author"].orEmpty(),
        homepage = values["homepage"].orEmpty(),
      )
    }
  }

  private val apisLock = Any()
  private var apisMutated = false
  private val _apis = MutableStateFlow<List<UserApiInfo>>(emptyList())
  val apis: StateFlow<List<UserApiInfo>> = _apis.asStateFlow()

  @Volatile
  var onLocalApisMutated: (() -> Unit)? = null

  private val _status = MutableStateFlow<UserApiStatus>(UserApiStatus.Idle)
  val status: StateFlow<UserApiStatus> = _status.asStateFlow()

  private val pendingRequests = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
  private val urlCache = object : LinkedHashMap<String, CachedMusicUrl>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedMusicUrl>?): Boolean = size > 120
  }

  @Volatile
  private var activeApiId: String = ""

  val currentActiveApiId: String
    get() = activeApiId

  private val loadTokenSeq = AtomicLong(0L)

  @Volatile
  private var activeLoadToken: Long = 0L

  @Volatile
  private var initWaiter: CompletableDeferred<UserApiStatus>? = null

  init {
    scope.launch {
      quickJsEngine.controlEvents.collect { event ->
        handleEngineEvent(event)
      }
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      val loaded = runCatching { loadStoredApiList() }.getOrDefault(emptyList())
      val listToUse = synchronized(apisLock) {
        if (!apisMutated) {
          _apis.value = loaded
          loaded
        } else {
          _apis.value
        }
      }
      if (activeApiId.isNotBlank()) return@launch
      val savedId = settingsRepository.settings.value.apiSource
      if (savedId.isNotBlank() && listToUse.any { it.id == savedId }) {
        activateApi(savedId)
      } else if (listToUse.isNotEmpty() && savedId.isBlank()) {
        activateApi(listToUse.first().id)
      }
    }
  }

  suspend fun importFromUrl(url: String): UserApiInfo {
    val cleanUrl = url.trim()
    require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
      "Invalid script URL"
    }
    val resp = SdkHttp.getText(cleanUrl)
    if (resp.statusCode !in 200..299 || resp.body.isBlank()) {
      throw IllegalStateException("Failed to fetch script (HTTP ${resp.statusCode})")
    }
    return importFromScript(resp.body)
  }

  suspend fun importFromScript(script: String): UserApiInfo = withContext(Dispatchers.IO) {
    val meta = parseScriptHeader(script)
      ?: throw IllegalArgumentException("Invalid custom source script header")
    val name = meta.name.ifBlank { "user_api_${System.currentTimeMillis() % 10000}" }
    val existing = _apis.value.firstOrNull {
      it.name.equals(name, ignoreCase = true) && it.author.equals(meta.author, ignoreCase = true)
    }
    val info = UserApiInfo(
      id = existing?.id ?: "user_api_${(100..999).random()}_${System.currentTimeMillis()}",
      name = name,
      description = meta.description,
      version = meta.version,
      author = meta.author,
      homepage = meta.homepage,
      allowShowUpdateAlert = existing?.allowShowUpdateAlert ?: true,
    )
    val updated = synchronized(apisLock) {
      apisMutated = true
      val next = if (existing != null) {
        _apis.value.map { if (it.id == info.id) info else it }
      } else {
        _apis.value + info
      }
      _apis.value = next
      next
    }
    withContext(storageEngine.ioWriteDispatcher) {
      storageEngine.multiSet(
        listOf(
          KEY_USER_API_LIST to serializeApiList(updated),
          "$KEY_USER_API_LIST${info.id}" to script,
        ),
      )
    }
    activateApi(info.id)
    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.USER_API,
      info.name,
      "Imported custom source v${info.version.ifBlank { "?" }} (author=${info.author.ifBlank { "unknown" }})",
      alwaysRecord = true,
    )
    onLocalApisMutated?.invoke()
    info
  }

  fun activateApi(apiId: String) {
    val target = _apis.value.firstOrNull { it.id == apiId } ?: return
    val token = loadTokenSeq.incrementAndGet()
    activeLoadToken = token
    activeApiId = target.id
    settingsRepository.update { it.copy(apiSource = target.id) }
    synchronized(urlCache) { urlCache.clear() }
    cancelAllPendingRequests("API source changed")

    _status.value = UserApiStatus.Initializing(target.id, target.name)
    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.USER_API,
      target.name,
      "Activating custom source (id=${target.id})",
      alwaysRecord = true,
    )
    initWaiter?.cancel()
    val waiter = CompletableDeferred<UserApiStatus>()
    initWaiter = waiter

    scope.launch(Dispatchers.IO) {
      val script = storageEngine.getItem("$KEY_USER_API_LIST${target.id}")
      if (activeLoadToken != token) return@launch
      if (script.isNullOrBlank()) {
        val failed = UserApiStatus.Failed(target.id, target.name, "Script content not found")
        _status.value = failed
        waiter.complete(failed)
        return@launch
      }
      quickJsEngine.loadScript(
        info = UserApiScriptInfo(
          id = target.id,
          name = target.name,
          description = target.description,
          version = target.version,
          author = target.author,
          homepage = target.homepage,
          script = script,
        ),
        loadToken = token,
      )
    }
  }

  fun removeApi(apiId: String) {
    val next = synchronized(apisLock) {
      apisMutated = true
      val filtered = _apis.value.filterNot { it.id == apiId }
      _apis.value = filtered
      filtered
    }
    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.USER_API,
      "UserApi",
      "Removed custom source (id=$apiId)",
      alwaysRecord = true,
    )
    scope.launch(storageEngine.ioWriteDispatcher) {
      storageEngine.setItem(KEY_USER_API_LIST, serializeApiList(next))
      storageEngine.removeItem("$KEY_USER_API_LIST$apiId")
    }
    if (activeApiId == apiId) {
      activeApiId = ""
      synchronized(urlCache) { urlCache.clear() }
      cancelAllPendingRequests("API source removed")
      if (next.isNotEmpty()) {
        activateApi(next.first().id)
      } else {
        activeLoadToken = loadTokenSeq.incrementAndGet()
        initWaiter?.cancel()
        initWaiter = null
        quickJsEngine.unloadScript()
        settingsRepository.update { it.copy(apiSource = "") }
        _status.value = UserApiStatus.Idle
      }
    }
    onLocalApisMutated?.invoke()
  }

  fun exportSyncPayloadJson(): JSONObject {
    val list = _apis.value
    val arr = JSONArray()
    val now = System.currentTimeMillis()
    for (info in list) {
      val script = storageEngine.getItem("$KEY_USER_API_LIST${info.id}").orEmpty()
      if (script.isBlank()) continue
      arr.put(JSONObject().apply {
        put("id", info.id)
        put("name", info.name)
        put("description", info.description)
        put("version", info.version)
        put("author", info.author)
        put("homepage", info.homepage)
        put("allowShowUpdateAlert", info.allowShowUpdateAlert)
        put("script", script)
        put("updatedAt", now)
      })
    }
    return JSONObject().put("apis", arr)
  }

  fun applySyncedApisJson(remoteObj: JSONObject) {
    val arr = remoteObj.optJSONArray("apis") ?: return
    val newList = ArrayList<UserApiInfo>(arr.length())
    val kvPairs = ArrayList<Pair<String, String>>(arr.length() + 1)
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val id = o.optString("id", "").trim()
      val script = o.optString("script", "")
      if (id.isEmpty() || script.isBlank()) continue
      val info = UserApiInfo(
        id = id,
        name = o.optString("name", id),
        description = o.optString("description", ""),
        version = o.optString("version", ""),
        author = o.optString("author", ""),
        homepage = o.optString("homepage", ""),
        allowShowUpdateAlert = o.optBoolean("allowShowUpdateAlert", true),
      )
      newList.add(info)
      kvPairs.add("$KEY_USER_API_LIST$id" to script)
    }
    val oldIds = _apis.value.mapTo(HashSet()) { it.id }
    val newIds = newList.mapTo(HashSet()) { it.id }
    val removedIds = oldIds - newIds

    kvPairs.add(0, KEY_USER_API_LIST to serializeApiList(newList))
    storageEngine.multiSet(kvPairs)
    for (rmId in removedIds) {
      storageEngine.removeItem("$KEY_USER_API_LIST$rmId")
    }
    synchronized(apisLock) {
      apisMutated = true
      _apis.value = newList
    }
    val desiredActive = settingsRepository.settings.value.apiSource
    if (desiredActive.isNotBlank() && desiredActive in newIds) {
      activateApi(desiredActive)
    } else if (activeApiId.isBlank() && newList.isNotEmpty()) {
      activateApi(newList.first().id)
    }
  }

  suspend fun resolveMusicUrl(
    track: MusicTrack,
    preferredQuality: String,
    forceRefresh: Boolean = false,
  ): ResolvedMusicUrl {
    var currentStatus = _status.value
    if (currentStatus is UserApiStatus.Initializing) {
      val waiter = initWaiter
      if (waiter != null) {
        currentStatus = withTimeout(12_000L) { waiter.await() }
      }
    }

    val ready = when (currentStatus) {
      is UserApiStatus.Ready -> currentStatus
      is UserApiStatus.Failed -> throw IllegalStateException(currentStatus.error)
      UserApiStatus.Idle -> throw IllegalStateException("请先在设置中导入并启用自定义音源脚本")
      is UserApiStatus.Initializing -> throw IllegalStateException("音源初始化中，请稍后再试")
    }

    val sourceCap = ready.sources[track.source]
      ?: throw IllegalStateException("当前音源不支持 ${track.source} 平台")
    if ("musicUrl" !in sourceCap.actions) {
      throw IllegalStateException("当前音源不支持解析 ${track.source} 播放链接")
    }

    val quality = selectQuality(preferredQuality, track, sourceCap.qualities)
    val cacheKey = "${ready.apiId}|${track.id}|$quality"
    if (forceRefresh) {
      synchronized(urlCache) { urlCache.remove(cacheKey) }
    } else {
      val nowMs = System.currentTimeMillis()
      val cached = synchronized(urlCache) {
        val entry = urlCache[cacheKey]
        if (entry != null && isUrlCacheEntryFresh(entry.cachedAtMs, nowMs)) {
          entry.resolved
        } else {
          if (entry != null) urlCache.remove(cacheKey)
          null
        }
      }
      if (cached != null) return cached
    }

    val requestKey = "req_${UUID.randomUUID().toString().replace("-", "").take(12)}"
    val deferred = CompletableDeferred<JSONObject>()
    pendingRequests[requestKey] = deferred

    val payload = JSONObject().apply {
      put("requestKey", requestKey)
      put("data", JSONObject().apply {
        put("source", track.source)
        put("action", "musicUrl")
        put("info", JSONObject().apply {
          put("type", quality)
          put("musicInfo", track.toLegacyUserApiJson())
        })
      })
    }.toString()

    val startNs = System.nanoTime()
    try {
      quickJsEngine.sendAction("request", payload)
      val result = withTimeout(22_000L) { deferred.await() }
      val url = result.optJSONObject("data")?.optString("url", "").orEmpty().trim()
      if (!url.startsWith("http://") && !url.startsWith("https://")) {
        throw IllegalStateException("自定义源返回了无效播放链接")
      }
      val resolved = ResolvedMusicUrl(url = url, actualQuality = quality)
      synchronized(urlCache) {
        urlCache[cacheKey] = CachedMusicUrl(resolved = resolved, cachedAtMs = System.currentTimeMillis())
      }
      val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
      appLogRepository?.log(
        LogLevel.INFO,
        LogCategory.USER_API,
        ready.name,
        "Resolved [${track.source}] ${track.name} ($quality, ${elapsedMs}ms)",
      )
      return resolved
    } finally {
      if (pendingRequests.remove(requestKey) != null) {
        quickJsEngine.sendAction("cancelUserApiRequest", JSONObject.quote(requestKey))
      }
    }
  }

  private fun selectQuality(
    preferred: String,
    track: MusicTrack,
    supportedByApi: List<String>,
  ): String {
    if (supportedByApi.isEmpty()) return preferred
    val trackQualities = track.qualities.mapTo(HashSet()) { it.type }
    if (preferred in supportedByApi && (trackQualities.isEmpty() || preferred in trackQualities)) {
      return preferred
    }
    val prefIdx = QUALITY_FALLBACK_ORDER.indexOf(preferred).let { if (it >= 0) it else 2 }
    for (i in prefIdx until QUALITY_FALLBACK_ORDER.size) {
      val candidate = QUALITY_FALLBACK_ORDER[i]
      if (candidate in supportedByApi && (trackQualities.isEmpty() || candidate in trackQualities)) {
        return candidate
      }
    }
    for (candidate in QUALITY_FALLBACK_ORDER.reversed()) {
      if (candidate in supportedByApi) return candidate
    }
    return supportedByApi.first()
  }

  private fun handleEngineEvent(event: UserApiEvent) {
    when (event) {
      is UserApiEvent.Action -> {
        if (event.loadToken != activeLoadToken) return
        when (event.action) {
          "init" -> handleInitPayload(event.data)
          "response" -> handleResponsePayload(event.data)
        }
      }
      is UserApiEvent.InitFailed -> {
        if (event.loadToken != activeLoadToken) return
        val currentName = _apis.value.firstOrNull { it.id == activeApiId }?.name ?: "UserApi"
        appLogRepository?.log(LogLevel.ERROR, LogCategory.USER_API, currentName, "Init failed: ${event.errorMessage}")
        val failed = UserApiStatus.Failed(activeApiId, currentName, event.errorMessage)
        _status.value = failed
        initWaiter?.complete(failed)
      }
      is UserApiEvent.Log -> {
        val level = when (event.type.lowercase()) {
          "error" -> LogLevel.ERROR
          "warn" -> LogLevel.WARN
          else -> LogLevel.INFO
        }
        val currentName = _apis.value.firstOrNull { it.id == activeApiId }?.name ?: "UserApi"
        appLogRepository?.log(level, LogCategory.USER_API, currentName, event.log)
      }
    }
  }

  private fun handleInitPayload(rawData: String?) {
    if (rawData.isNullOrBlank()) return
    val obj = try {
      JSONObject(rawData)
    } catch (_: Exception) {
      return
    }
    val ok = obj.optBoolean("status", false)
    val currentName = _apis.value.firstOrNull { it.id == activeApiId }?.name ?: "UserApi"
    if (!ok) {
      val err = obj.optString("errorMessage", "Init failed")
      appLogRepository?.log(LogLevel.ERROR, LogCategory.USER_API, currentName, "Script init error: $err")
      val failed = UserApiStatus.Failed(activeApiId, currentName, err)
      _status.value = failed
      initWaiter?.complete(failed)
      return
    }

    val sourcesObj = obj.optJSONObject("info")?.optJSONObject("sources") ?: JSONObject()
    val parsedSources = LinkedHashMap<String, UserApiSourceCap>()
    val keys = sourcesObj.keys()
    while (keys.hasNext()) {
      val src = keys.next()
      val capObj = sourcesObj.optJSONObject(src) ?: continue
      if (capObj.optString("type") != "music") continue
      val actionsArr = capObj.optJSONArray("actions") ?: JSONArray()
      val qualsArr = capObj.optJSONArray("qualitys") ?: JSONArray()
      parsedSources[src] = UserApiSourceCap(
        actions = List(actionsArr.length()) { actionsArr.optString(it) }.filter { it.isNotEmpty() },
        qualities = List(qualsArr.length()) { qualsArr.optString(it) }.filter { it.isNotEmpty() },
      )
    }
    val ready = UserApiStatus.Ready(
      apiId = activeApiId,
      name = currentName,
      sources = parsedSources,
    )
    _status.value = ready
    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.USER_API,
      currentName,
      "Ready: sources=[${parsedSources.keys.joinToString(",")}]",
      alwaysRecord = true,
    )
    initWaiter?.complete(ready)
  }

  private fun handleResponsePayload(rawData: String?) {
    if (rawData.isNullOrBlank()) return
    val obj = try {
      JSONObject(rawData)
    } catch (_: Exception) {
      return
    }
    val reqKey = obj.optString("requestKey", "")
    val deferred = pendingRequests.remove(reqKey) ?: return
    if (obj.optBoolean("status", false)) {
      val result = obj.optJSONObject("result") ?: JSONObject()
      deferred.complete(result)
    } else {
      val msg = obj.optString("errorMessage", "获取链接失败")
      appLogRepository?.log(LogLevel.WARN, LogCategory.USER_API, "Response", "Request $reqKey failed: $msg")
      deferred.completeExceptionally(IllegalStateException(msg))
    }
  }

  private fun cancelAllPendingRequests(reason: String) {
    val entries = pendingRequests.entries.toList()
    pendingRequests.clear()
    for ((_, d) in entries) {
      d.completeExceptionally(IllegalStateException(reason))
    }
  }

  private fun loadStoredApiList(): List<UserApiInfo> {
    val raw = storageEngine.getItem(KEY_USER_API_LIST) ?: return emptyList()
    return try {
      val arr = JSONArray(raw)
      List(arr.length()) { i ->
        val obj = arr.optJSONObject(i) ?: return@List null
        val id = obj.optString("id", "").trim()
        if (id.isEmpty()) return@List null
        UserApiInfo(
          id = id,
          name = obj.optString("name", id),
          description = obj.optString("description", ""),
          version = obj.optString("version", ""),
          author = obj.optString("author", ""),
          homepage = obj.optString("homepage", ""),
          allowShowUpdateAlert = obj.optBoolean("allowShowUpdateAlert", true),
        )
      }.filterNotNull()
    } catch (_: Exception) {
      emptyList()
    }
  }

  private fun serializeApiList(list: List<UserApiInfo>): String {
    val arr = JSONArray()
    for (item in list) {
      arr.put(JSONObject().apply {
        put("id", item.id)
        put("name", item.name)
        put("description", item.description)
        put("version", item.version)
        put("author", item.author)
        put("homepage", item.homepage)
        put("allowShowUpdateAlert", item.allowShowUpdateAlert)
      })
    }
    return arr.toString()
  }
}
