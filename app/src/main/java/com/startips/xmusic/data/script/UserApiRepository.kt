package com.startips.xmusic.data.script

import androidx.compose.runtime.Immutable
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SdkHttp
import com.startips.xmusic.data.musicsdk.nativebridge.toModel
import com.startips.xmusic.data.musicsdk.nativebridge.toNative
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.storage.XmusicStorageEngine
import com.startips.xmusic.sdk.NativeSdkException
import com.startips.xmusic.sdk.NativeUserApiScriptInfo
import com.startips.xmusic.sdk.NativeXmusicSdk
import com.startips.xmusic.sdk.parseUserApiScriptHeader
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

/**
 * Manages imported custom-source scripts (`@user_api__` in SQLite), sync export/import,
 * and delegates sandboxed JS execution + URL resolution + quality fallback + 10-min TTL caching
 * directly to the zero-JIT Rust QuickJS-NG engine inside `startips/xmusic-sdk`.
 */
class UserApiRepository(
  private val storageEngine: XmusicStorageEngine,
  private val settingsRepository: SettingsRepository,
  private val nativeSdk: NativeXmusicSdk,
  private val scope: CoroutineScope,
  private val appLogRepository: AppLogRepository? = null,
) {
  companion object {
    const val KEY_USER_API_LIST = "@user_api__"
    internal const val URL_CACHE_TTL_MS = 10L * 60L * 1000L

    internal fun isUrlCacheEntryFresh(
      cachedAtMs: Long,
      nowMs: Long,
      ttlMs: Long = URL_CACHE_TTL_MS,
    ): Boolean {
      if (cachedAtMs <= 0L || ttlMs <= 0L) return false
      val ageMs = nowMs - cachedAtMs
      return ageMs in 0L until ttlMs
    }

    internal fun parseScriptHeader(script: String): ParsedUserApiMeta? =
      parseUserApiScriptHeader(script)?.toModel()
  }

  private val apisLock = Any()
  private var apisMutated = false
  private val _apis = MutableStateFlow<List<UserApiInfo>>(emptyList())
  val apis: StateFlow<List<UserApiInfo>> = _apis.asStateFlow()

  @Volatile
  var onLocalApisMutated: (() -> Unit)? = null

  private val _status = MutableStateFlow<UserApiStatus>(UserApiStatus.Idle)
  val status: StateFlow<UserApiStatus> = _status.asStateFlow()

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
      val resolvedStatus = try {
        nativeSdk.userApiLoadScript(
          NativeUserApiScriptInfo(
            id = target.id,
            name = target.name,
            description = target.description,
            version = target.version,
            author = target.author,
            homepage = target.homepage,
            script = script,
          ),
          15_000u,
        ).toModel()
      } catch (e: Exception) {
        UserApiStatus.Failed(target.id, target.name, e.message ?: e.javaClass.simpleName)
      }
      drainNativeLogs(target.name)
      if (activeLoadToken != token) return@launch
      _status.value = resolvedStatus
      when (resolvedStatus) {
        is UserApiStatus.Ready -> appLogRepository?.log(
          LogLevel.INFO,
          LogCategory.USER_API,
          target.name,
          "Ready: sources=[${resolvedStatus.sources.keys.joinToString(",")}]",
          alwaysRecord = true,
        )
        is UserApiStatus.Failed -> appLogRepository?.log(
          LogLevel.ERROR,
          LogCategory.USER_API,
          target.name,
          "Init failed: ${resolvedStatus.error}",
        )
        else -> Unit
      }
      waiter.complete(resolvedStatus)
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
      if (next.isNotEmpty()) {
        activateApi(next.first().id)
      } else {
        activeLoadToken = loadTokenSeq.incrementAndGet()
        initWaiter?.cancel()
        initWaiter = null
        scope.launch(Dispatchers.IO) {
          nativeSdk.userApiUnloadScript()
        }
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
        currentStatus = withTimeout(15_000L) { waiter.await() }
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

    val startNs = System.nanoTime()
    return withContext(Dispatchers.IO) {
      try {
        val resolved = nativeSdk.userApiResolveMusicUrl(
          track = track.toNative(),
          preferredQuality = preferredQuality,
          forceRefresh = forceRefresh,
        ).toModel()
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        drainNativeLogs(ready.name)
        appLogRepository?.log(
          LogLevel.INFO,
          LogCategory.USER_API,
          ready.name,
          "Resolved [${track.source}] ${track.name} (${resolved.actualQuality}, ${elapsedMs}ms)",
        )
        resolved
      } catch (e: NativeSdkException) {
        drainNativeLogs(ready.name)
        throw IllegalStateException(e.message ?: "获取链接失败", e)
      }
    }
  }

  private fun drainNativeLogs(tag: String) {
    val entries = runCatching { nativeSdk.userApiDrainLogs() }.getOrDefault(emptyList())
    for (entry in entries) {
      val level = when (entry.level.lowercase()) {
        "error" -> LogLevel.ERROR
        "warn" -> LogLevel.WARN
        else -> LogLevel.INFO
      }
      appLogRepository?.log(level, LogCategory.USER_API, tag, entry.message)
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
