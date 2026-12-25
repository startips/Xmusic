package com.startips.xmusic.data.script

import androidx.compose.runtime.Immutable
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.nativebridge.AndroidHostHttpClient
import com.startips.xmusic.data.musicsdk.nativebridge.toModel
import com.startips.xmusic.data.musicsdk.nativebridge.toNative
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.storage.XmusicStorageEngine
import com.startips.xmusic.sdk.NativeSdkException
import com.startips.xmusic.sdk.NativeUserApiScriptInfo
import com.startips.xmusic.sdk.NativeXmusicSdk
import com.startips.xmusic.sdk.parseUserApiScriptHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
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
  val updatedAt: Long = 0L,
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
    internal const val MAX_SCRIPT_BYTES = 2 * 1024 * 1024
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
  private var apisHydrated = false
  private val hydratedDeferred = CompletableDeferred<Unit>()
  private val preHydrationRemovedIds = HashSet<String>()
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
      try {
        val loaded = runCatching { loadStoredApiList() }.getOrDefault(emptyList())
        var needPersistMerged = false
        val listToUse = synchronized(apisLock) {
          if (_apis.value.isEmpty() && preHydrationRemovedIds.isEmpty()) {
            _apis.value = loaded
          } else {
            // Merge any pre-hydration imports/removals on top of loaded disk scripts so cold-start
            // external script opens never wipe existing scripts.
            val currentById = _apis.value.associateBy { it.id }
            val merged = ArrayList<UserApiInfo>(loaded.size + _apis.value.size)
            val seen = HashSet<String>()
            for (diskItem in loaded) {
              if (diskItem.id in preHydrationRemovedIds) continue
              val effective = currentById[diskItem.id] ?: diskItem
              if (seen.add(effective.id)) merged.add(effective)
            }
            for (memItem in _apis.value) {
              if (memItem.id !in preHydrationRemovedIds && seen.add(memItem.id)) {
                merged.add(memItem)
              }
            }
            _apis.value = merged
            needPersistMerged = true
          }
          apisHydrated = true
          preHydrationRemovedIds.clear()
          _apis.value
        }
        if (needPersistMerged) {
          runCatching { storageEngine.setItem(KEY_USER_API_LIST, serializeApiList(listToUse)) }
        }
        if (activeApiId.isBlank()) {
          val savedId = settingsRepository.settings.value.apiSource
          if (savedId.isNotBlank() && listToUse.any { it.id == savedId }) {
            activateApi(savedId, fromRemoteSync = true)
          } else if (listToUse.isNotEmpty() && savedId.isBlank()) {
            activateApi(listToUse.first().id, fromRemoteSync = true)
          }
        }
      } finally {
        hydratedDeferred.complete(Unit)
      }
    }
  }

  suspend fun importFromUrl(url: String): UserApiInfo = withContext(Dispatchers.IO) {
    val cleanUrl = url.trim()
    require(cleanUrl.startsWith("http://", ignoreCase = true) || cleanUrl.startsWith("https://", ignoreCase = true)) {
      "Invalid script URL"
    }
    val (statusCode, body) = AndroidHostHttpClient.fetchTextWithSsrf(
      url = cleanUrl,
      maxBytes = MAX_SCRIPT_BYTES,
    )
    if (statusCode !in 200..299 || body.isBlank()) {
      throw IllegalStateException("Failed to fetch script (HTTP $statusCode)")
    }
    importFromScript(body)
  }

  suspend fun importFromScript(script: String): UserApiInfo = withContext(Dispatchers.IO) {
    require(script.toByteArray(Charsets.UTF_8).size <= MAX_SCRIPT_BYTES) {
      "Script exceeds maximum size (2 MB)"
    }
    val meta = parseScriptHeader(script)
      ?: throw IllegalArgumentException("Invalid custom source script header")
    hydratedDeferred.await()
    val nowMs = System.currentTimeMillis()
    val name = meta.name.ifBlank { "user_api_${nowMs % 10000}" }
    val info: UserApiInfo
    synchronized(apisLock) {
      val existing = _apis.value.firstOrNull {
        it.name.equals(name, ignoreCase = true) && it.author.equals(meta.author, ignoreCase = true)
      }
      info = UserApiInfo(
        id = existing?.id ?: "user_api_${(100..999).random()}_$nowMs",
        name = name,
        description = meta.description,
        version = meta.version,
        author = meta.author,
        homepage = meta.homepage,
        allowShowUpdateAlert = existing?.allowShowUpdateAlert ?: true,
        updatedAt = nowMs,
      )
      val next = if (existing != null) {
        _apis.value.map { if (it.id == info.id) info else it }
      } else {
        _apis.value + info
      }
      _apis.value = next
    }
    withContext(storageEngine.ioWriteDispatcher) {
      val latest = synchronized(apisLock) { _apis.value }
      storageEngine.multiSet(
        listOf(
          KEY_USER_API_LIST to serializeApiList(latest),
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

  fun activateApi(apiId: String, fromRemoteSync: Boolean = false) {
    val target = _apis.value.firstOrNull { it.id == apiId } ?: return
    val prevActiveId = activeApiId
    val token = loadTokenSeq.incrementAndGet()
    activeLoadToken = token
    activeApiId = target.id
    settingsRepository.update(notifySync = !fromRemoteSync) { it.copy(apiSource = target.id) }
    if (!fromRemoteSync && prevActiveId != target.id) {
      onLocalApisMutated?.invoke()
    }

    val prevWaiter = initWaiter
    val waiter = CompletableDeferred<UserApiStatus>()
    initWaiter = waiter
    _status.value = UserApiStatus.Initializing(target.id, target.name)
    prevWaiter?.cancel()
    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.USER_API,
      target.name,
      "Activating custom source (id=${target.id})",
      alwaysRecord = true,
    )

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
      if (!apisHydrated) preHydrationRemovedIds.add(apiId)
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
      val latest = synchronized(apisLock) { _apis.value }
      storageEngine.setItem(KEY_USER_API_LIST, serializeApiList(latest))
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
    val fallbackTs = System.currentTimeMillis()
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
        put("updatedAt", info.updatedAt.takeIf { it > 0L } ?: fallbackTs)
      })
    }
    val out = JSONObject().put("apis", arr)
    if (activeApiId.isNotBlank()) {
      out.put("activeApiId", activeApiId)
    }
    return out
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
        updatedAt = o.optLong("updatedAt", 0L).coerceAtLeast(0L),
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
      apisHydrated = true
      preHydrationRemovedIds.clear()
      _apis.value = newList
    }
    hydratedDeferred.complete(Unit)
    val remoteActiveId = remoteObj.optString("activeApiId", "").trim()
    val desiredActive = settingsRepository.settings.value.apiSource
    if (remoteActiveId.isNotBlank() && remoteActiveId in newIds) {
      activateApi(remoteActiveId, fromRemoteSync = true)
    } else if (desiredActive.isNotBlank() && desiredActive in newIds) {
      activateApi(desiredActive, fromRemoteSync = true)
    } else if (activeApiId.isNotBlank() && activeApiId !in newIds) {
      if (newList.isNotEmpty()) {
        activateApi(newList.first().id, fromRemoteSync = true)
      } else {
        activeApiId = ""
        activeLoadToken = loadTokenSeq.incrementAndGet()
        initWaiter?.cancel()
        initWaiter = null
        scope.launch(Dispatchers.IO) {
          nativeSdk.userApiUnloadScript()
        }
        _status.value = UserApiStatus.Idle
      }
    } else if (activeApiId.isBlank() && newList.isNotEmpty()) {
      activateApi(newList.first().id, fromRemoteSync = true)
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
        currentStatus = try {
          withTimeoutOrNull(18_000L) { waiter.await() } ?: _status.value
        } catch (ce: CancellationException) {
          currentCoroutineContext().ensureActive()
          _status.value
        }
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
          updatedAt = obj.optLong("updatedAt", 0L).coerceAtLeast(0L),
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
        if (item.updatedAt > 0L) {
          put("updatedAt", item.updatedAt)
        }
      })
    }
    return arr.toString()
  }
}
