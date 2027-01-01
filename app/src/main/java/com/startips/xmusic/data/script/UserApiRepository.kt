package com.startips.xmusic.data.script

import androidx.compose.runtime.Immutable
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.musicsdk.MusicSdkRegistry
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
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
  val updatedAt: Long = 0L,
  val sourceUrl: String = "",
)

data class UserApiSubscriptionRefreshResult(
  val updatedCount: Int,
  val upToDateCount: Int,
  val failed: List<Pair<String, String>>,
) {
  val totalCount: Int
    get() = updatedCount + upToDateCount + failed.size
}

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
  val apiId: String = "",
  val apiName: String = "",
)

/**
 * Manages imported custom-source scripts (`@user_api__` in SQLite), sync export/import,
 * multi-script QuickJS-NG runtime pooling, health circuit-breaking, and quality-aware
 * automatic failover backed by `startips/xmusic-sdk` >= 0.3.0.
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

  @Volatile
  var onAutoPromotedPrimary: ((fromName: String?, toName: String) -> Unit)? = null

  private val _status = MutableStateFlow<UserApiStatus>(UserApiStatus.Idle)
  val status: StateFlow<UserApiStatus> = _status.asStateFlow()

  private val _statusesById = MutableStateFlow<Map<String, UserApiStatus>>(emptyMap())
  val statusesById: StateFlow<Map<String, UserApiStatus>> = _statusesById.asStateFlow()

  val healthTracker = UserApiHealthTracker()

  private val _healthSnapshots = MutableStateFlow<Map<String, UserApiHealthSnapshot>>(emptyMap())
  val healthSnapshots: StateFlow<Map<String, UserApiHealthSnapshot>> = _healthSnapshots.asStateFlow()

  @Volatile
  private var activeApiId: String = ""

  val currentActiveApiId: String
    get() = activeApiId

  private val loadTokenSeq = AtomicLong(0L)
  private val slotTokens = ConcurrentHashMap<String, Long>()
  private val slotInitWaiters = ConcurrentHashMap<String, CompletableDeferred<UserApiStatus>>()
  private val slotInitLock = Any()

  init {
    scope.launch(storageEngine.ioWriteDispatcher) {
      try {
        val loaded = runCatching { loadStoredApiList() }.getOrDefault(emptyList())
        var needPersistMerged = false
        val listToUse = synchronized(apisLock) {
          if (_apis.value.isEmpty() && preHydrationRemovedIds.isEmpty()) {
            _apis.value = loaded
          } else {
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
        refreshHealthSnapshots()
        if (activeApiId.isBlank()) {
          val savedId = settingsRepository.settings.value.apiSource
          if (savedId.isNotBlank() && listToUse.any { it.id == savedId }) {
            activateApi(savedId, fromRemoteSync = true)
          } else if (listToUse.isNotEmpty() && savedId.isBlank()) {
            val ordered = UserApiAutoSwitchOrchestrator.orderApisByPriority(
              listToUse,
              settingsRepository.settings.value.apiSourcePriority,
            )
            activateApi(ordered.first().id, fromRemoteSync = true)
          }
        }
      } finally {
        hydratedDeferred.complete(Unit)
      }
    }
  }

  private fun refreshHealthSnapshots() {
    val ids = _apis.value.map { it.id }
    _healthSnapshots.value = healthTracker.snapshots(ids)
  }

  private fun updateSlotStatus(apiId: String, newStatus: UserApiStatus) {
    _statusesById.value = _statusesById.value + (apiId to newStatus)
    if (activeApiId == apiId) {
      _status.value = newStatus
    }
  }

  fun orderedApis(): List<UserApiInfo> = UserApiAutoSwitchOrchestrator.orderApisByPriority(
    apis = _apis.value,
    priorityIds = settingsRepository.settings.value.apiSourcePriority,
  )

  fun buildMultiSourceDiagnosticSummary(): String {
    val ordered = orderedApis()
    if (ordered.isEmpty()) return "none"
    val settings = settingsRepository.settings.value
    val disabled = settings.apiSourceDisabledFallbackIds.toSet()
    val byId = _statusesById.value
    val nowMs = System.currentTimeMillis()
    val active = activeApiId.ifBlank { settings.apiSource }
    return ordered.mapIndexed { idx, api ->
      val role = if (api.id == active) "Primary" else if (api.id in disabled) "Disabled" else "Standby"
      val statusStr = when (val st = byId[api.id]) {
        is UserApiStatus.Ready -> "Ready(${st.sources.keys.sorted().joinToString(",")})"
        is UserApiStatus.Failed -> "Failed"
        is UserApiStatus.Initializing -> "Init"
        else -> "Idle"
      }
      val coolUntil = healthTracker.cooldownUntilMs(api.id, null, nowMs)
      val coolStr = if (coolUntil > nowMs) ",Cooldown(${(coolUntil - nowMs) / 1000}s)" else ""
      "#${idx + 1} ${api.name}[$role,$statusStr$coolStr]"
    }.joinToString(" | ")
  }

  fun statusFor(apiId: String): UserApiStatus {
    val cached = _statusesById.value[apiId]
    if (cached != null) return cached
    val nativeSt = runCatching { nativeSdk.userApiStatusById(apiId).toModel() }.getOrNull()
    return nativeSt ?: UserApiStatus.Idle
  }

  fun hasAnyUsableApiForMusicUrl(): Boolean {
    val list = _apis.value
    if (list.isEmpty()) return false
    val st = _status.value
    if (st is UserApiStatus.Ready && st.sources.values.any { "musicUrl" in it.actions }) return true
    if (!settingsRepository.settings.value.autoSwitchApiSource) return false
    val disabled = settingsRepository.settings.value.apiSourceDisabledFallbackIds.toSet()
    val byId = _statusesById.value
    return list.any { api ->
      if (api.id in disabled && api.id != activeApiId) return@any false
      when (val s = byId[api.id]) {
        is UserApiStatus.Ready -> s.sources.values.any { "musicUrl" in it.actions }
        is UserApiStatus.Failed -> false
        // Idle / Initializing standby scripts can still be lazy-loaded on demand
        else -> true
      }
    }
  }

  suspend fun importFromUrl(url: String): UserApiInfo = withContext(Dispatchers.IO) {
    val cleanUrl = url.trim()
    if (!cleanUrl.startsWith("http://", ignoreCase = true) && !cleanUrl.startsWith("https://", ignoreCase = true)) {
      appLogRepository?.log(
        LogLevel.ERROR,
        LogCategory.USER_API,
        "UserApi",
        "Failed to import custom source from URL: invalid script URL",
        alwaysRecord = true,
      )
      throw IllegalArgumentException("Invalid script URL")
    }
    val (statusCode, body) = try {
      AndroidHostHttpClient.fetchTextWithSsrf(
        url = cleanUrl,
        maxBytes = MAX_SCRIPT_BYTES,
      )
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      appLogRepository?.log(
        LogLevel.ERROR,
        LogCategory.USER_API,
        "UserApi",
        "Failed to fetch custom source from URL ($cleanUrl): ${e.message ?: e.javaClass.simpleName}",
        throwable = e,
        alwaysRecord = true,
      )
      throw e
    }
    if (statusCode !in 200..299 || body.isBlank()) {
      val msg = "Failed to fetch script (HTTP $statusCode)"
      appLogRepository?.log(
        LogLevel.ERROR,
        LogCategory.USER_API,
        "UserApi",
        "Failed to import custom source from URL ($cleanUrl): $msg",
        alwaysRecord = true,
      )
      throw IllegalStateException(msg)
    }
    importFromScript(body, sourceUrl = cleanUrl)
  }

  suspend fun importFromScript(script: String, sourceUrl: String? = null): UserApiInfo = withContext(Dispatchers.IO) {
    if (script.toByteArray(Charsets.UTF_8).size > MAX_SCRIPT_BYTES) {
      appLogRepository?.log(
        LogLevel.ERROR,
        LogCategory.USER_API,
        "UserApi",
        "Failed to import custom source: script exceeds maximum size (2 MB)",
        alwaysRecord = true,
      )
      throw IllegalArgumentException("Script exceeds maximum size (2 MB)")
    }
    val meta = parseScriptHeader(script) ?: run {
      appLogRepository?.log(
        LogLevel.ERROR,
        LogCategory.USER_API,
        "UserApi",
        "Failed to import custom source: invalid custom source script header",
        alwaysRecord = true,
      )
      throw IllegalArgumentException("Invalid custom source script header")
    }
    hydratedDeferred.await()
    val nowMs = System.currentTimeMillis()
    val name = meta.name.ifBlank { "user_api_${nowMs % 10000}" }
    val cleanSourceUrl = sourceUrl?.trim().orEmpty()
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
        sourceUrl = cleanSourceUrl,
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
    healthTracker.reset(info.id)
    refreshHealthSnapshots()
    // Reload updated script into the native pool and set active
    activateApi(info.id, forceReload = true)
    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.USER_API,
      info.name,
      "Imported custom source v${info.version.ifBlank { "?" }} (author=${info.author.ifBlank { "unknown" }}, origin=${if (cleanSourceUrl.isNotBlank()) "url" else "local"})",
      alwaysRecord = true,
    )
    onLocalApisMutated?.invoke()
    info
  }

  /**
   * Manually refreshes all custom sources that were imported from a URL (`sourceUrl` non-blank).
   * Unchanged scripts are skipped without disk writes, sandbox reloads, or sync triggers;
   * invalid responses (non-2xx / HTML error pages / missing script header) never overwrite existing scripts.
   */
  suspend fun refreshAllSubscriptions(
    fetcher: (suspend (String) -> Pair<Int, String>)? = null,
  ): UserApiSubscriptionRefreshResult = withContext(Dispatchers.IO) {
    hydratedDeferred.await()
    val targets = synchronized(apisLock) {
      _apis.value.filter { it.sourceUrl.isNotBlank() }
    }
    if (targets.isEmpty()) {
      return@withContext UserApiSubscriptionRefreshResult(0, 0, emptyList())
    }
    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.USER_API,
      "UserApi",
      "Checking ${targets.size} subscribed custom source(s) for updates",
      alwaysRecord = true,
    )
    val doFetch: suspend (String) -> Pair<Int, String> = fetcher ?: { url ->
      AndroidHostHttpClient.fetchTextWithSsrf(
        url = url,
        maxBytes = MAX_SCRIPT_BYTES,
      )
    }
    var updatedCount = 0
    var upToDateCount = 0
    val failed = ArrayList<Pair<String, String>>()

    for (api in targets) {
      val cleanUrl = api.sourceUrl.trim()
      try {
        if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
          !cleanUrl.startsWith("https://", ignoreCase = true)
        ) {
          throw IllegalArgumentException("Invalid script URL")
        }
        val (statusCode, body) = doFetch(cleanUrl)
        if (statusCode !in 200..299 || body.isBlank()) {
          throw IllegalStateException("HTTP $statusCode")
        }
        if (body.toByteArray(Charsets.UTF_8).size > MAX_SCRIPT_BYTES) {
          throw IllegalArgumentException("Script exceeds maximum size (2 MB)")
        }
        val meta = parseScriptHeader(body)
          ?: throw IllegalArgumentException("Invalid custom source script header")
        val existingScript = storageEngine.getItem("$KEY_USER_API_LIST${api.id}").orEmpty()
        if (body == existingScript) {
          upToDateCount += 1
          appLogRepository?.log(
            LogLevel.INFO,
            LogCategory.USER_API,
            api.name,
            "Custom source subscription is up to date (v${api.version.ifBlank { "?" }})",
            alwaysRecord = true,
          )
          continue
        }
        val nowMs = System.currentTimeMillis()
        val updatedInfo: UserApiInfo? = synchronized(apisLock) {
          val current = _apis.value.firstOrNull { it.id == api.id } ?: return@synchronized null
          val nextInfo = UserApiInfo(
            id = current.id,
            name = meta.name.ifBlank { current.name },
            description = meta.description,
            version = meta.version,
            author = meta.author,
            homepage = meta.homepage,
            allowShowUpdateAlert = current.allowShowUpdateAlert,
            updatedAt = nowMs,
            sourceUrl = cleanUrl,
          )
          _apis.value = _apis.value.map { if (it.id == current.id) nextInfo else it }
          nextInfo
        }
        if (updatedInfo == null) continue
        withContext(storageEngine.ioWriteDispatcher) {
          val latest = synchronized(apisLock) { _apis.value }
          storageEngine.multiSet(
            listOf(
              KEY_USER_API_LIST to serializeApiList(latest),
              "$KEY_USER_API_LIST${updatedInfo.id}" to body,
            ),
          )
        }
        healthTracker.reset(updatedInfo.id)
        refreshHealthSnapshots()
        if (activeApiId == updatedInfo.id) {
          activateApi(updatedInfo.id, forceReload = true)
        } else {
          _statusesById.value = _statusesById.value - updatedInfo.id
          runCatching { nativeSdk.userApiUnloadScriptById(updatedInfo.id) }
        }
        updatedCount += 1
        appLogRepository?.log(
          LogLevel.INFO,
          LogCategory.USER_API,
          updatedInfo.name,
          "Updated custom source subscription -> v${updatedInfo.version.ifBlank { "?" }}",
          alwaysRecord = true,
        )
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        failed.add(api.name to reason)
        appLogRepository?.log(
          LogLevel.WARN,
          LogCategory.USER_API,
          api.name,
          "Custom source subscription refresh failed: $reason",
          throwable = e,
          alwaysRecord = true,
        )
      }
    }

    if (updatedCount > 0) {
      onLocalApisMutated?.invoke()
    }
    appLogRepository?.log(
      if (failed.isEmpty()) LogLevel.INFO else LogLevel.WARN,
      LogCategory.USER_API,
      "UserApi",
      "Subscription refresh finished: updated=$updatedCount, upToDate=$upToDateCount, failed=${failed.size}",
      alwaysRecord = true,
    )
    UserApiSubscriptionRefreshResult(
      updatedCount = updatedCount,
      upToDateCount = upToDateCount,
      failed = failed,
    )
  }

  fun activateApi(
    apiId: String,
    fromRemoteSync: Boolean = false,
    forceReload: Boolean = false,
    allowAutoFailoverOnInitError: Boolean = true,
  ) {
    val target = _apis.value.firstOrNull { it.id == apiId } ?: return
    val prevActiveId = activeApiId
    activeApiId = target.id
    if (!fromRemoteSync) {
      healthTracker.reset(target.id)
      refreshHealthSnapshots()
    }
    settingsRepository.update(notifySync = !fromRemoteSync) { it.copy(apiSource = target.id) }
    if (!fromRemoteSync && prevActiveId != target.id) {
      onLocalApisMutated?.invoke()
    }

    // Zero-reload fast path: if already Ready in the Rust multi-script pool, switch instantly!
    if (!forceReload) {
      val existingStatus = _statusesById.value[target.id]
      if (existingStatus is UserApiStatus.Ready &&
        runCatching { nativeSdk.userApiSetActiveScript(target.id) }.getOrDefault(false)
      ) {
        _status.value = existingStatus
        appLogRepository?.log(
          LogLevel.INFO,
          LogCategory.USER_API,
          target.name,
          "Switched active custom source instantly (id=${target.id}, cached in pool)",
          alwaysRecord = true,
        )
        return
      }
    }

    scope.launch(Dispatchers.IO) {
      val resolved = loadScriptSlotInternal(target, setActive = true, forceReload = forceReload)
      if (resolved is UserApiStatus.Failed &&
        allowAutoFailoverOnInitError &&
        !fromRemoteSync &&
        settingsRepository.settings.value.autoSwitchApiSource &&
        activeApiId == target.id
      ) {
        healthTracker.recordFailure(target.id, "", UserApiFailureKind.INIT_FAILED)
        refreshHealthSnapshots()
        tryPromoteStandbyPrimary(failedApiId = target.id, failedApiName = target.name)
      }
    }
  }

  /**
   * Ensures [apiId] is loaded and ready inside the native multi-script QuickJS pool
   * without disturbing the currently active primary slot (unless [setActive] is true).
   */
  suspend fun ensureApiReady(
    apiId: String,
    setActive: Boolean = false,
    forceReload: Boolean = false,
  ): UserApiStatus {
    val target = _apis.value.firstOrNull { it.id == apiId }
      ?: return UserApiStatus.Failed(apiId, apiId, "Custom source not found")

    if (!forceReload) {
      val existing = _statusesById.value[apiId]
      if (existing is UserApiStatus.Ready) {
        val nativeLive = runCatching { nativeSdk.userApiStatusById(apiId).toModel() }.getOrNull()
        if (nativeLive is UserApiStatus.Ready) {
          if (setActive) {
            runCatching { nativeSdk.userApiSetActiveScript(apiId) }
            activeApiId = apiId
            _status.value = nativeLive
          }
          return nativeLive
        }
      }
      val inflight = slotInitWaiters[apiId]
      if (inflight != null && !inflight.isCompleted) {
        return try {
          withTimeoutOrNull(18_000L) { inflight.await() }
            ?: (_statusesById.value[apiId] ?: UserApiStatus.Failed(apiId, target.name, "音源初始化超时"))
        } catch (ce: CancellationException) {
          currentCoroutineContext().ensureActive()
          _statusesById.value[apiId] ?: UserApiStatus.Idle
        }
      }
    }

    return withContext(Dispatchers.IO) {
      loadScriptSlotInternal(target, setActive = setActive, forceReload = forceReload)
    }
  }

  private suspend fun loadScriptSlotInternal(
    target: UserApiInfo,
    setActive: Boolean,
    forceReload: Boolean,
  ): UserApiStatus {
    val waiter: CompletableDeferred<UserApiStatus>
    val token: Long
    synchronized(slotInitLock) {
      if (!forceReload) {
        val existingWaiter = slotInitWaiters[target.id]
        if (existingWaiter != null && !existingWaiter.isCompleted) {
          waiter = existingWaiter
          token = -1L
        } else {
          val t = loadTokenSeq.incrementAndGet()
          slotTokens[target.id] = t
          val w = CompletableDeferred<UserApiStatus>()
          slotInitWaiters[target.id] = w
          waiter = w
          token = t
        }
      } else {
        val t = loadTokenSeq.incrementAndGet()
        slotTokens[target.id] = t
        val prev = slotInitWaiters[target.id]
        val w = CompletableDeferred<UserApiStatus>()
        slotInitWaiters[target.id] = w
        prev?.cancel()
        waiter = w
        token = t
      }
    }

    if (token < 0L) {
      return withTimeoutOrNull(18_000L) { waiter.await() }
        ?: (_statusesById.value[target.id] ?: UserApiStatus.Failed(target.id, target.name, "音源初始化超时"))
    }

    updateSlotStatus(target.id, UserApiStatus.Initializing(target.id, target.name))
    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.USER_API,
      target.name,
      "Loading custom source into pool (id=${target.id}, primary=$setActive)",
      alwaysRecord = setActive,
    )

    val script = storageEngine.getItem("$KEY_USER_API_LIST${target.id}")
    if (slotTokens[target.id] != token) {
      return _statusesById.value[target.id] ?: UserApiStatus.Idle
    }
    if (script.isNullOrBlank()) {
      val failed = UserApiStatus.Failed(target.id, target.name, "Script content not found")
      updateSlotStatus(target.id, failed)
      waiter.complete(failed)
      return failed
    }

    val resolvedStatus = try {
      nativeSdk.userApiLoadScriptById(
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
        setActive,
      ).toModel()
    } catch (e: Exception) {
      UserApiStatus.Failed(target.id, target.name, e.message ?: e.javaClass.simpleName)
    }
    drainNativeLogs(target.name)

    if (slotTokens[target.id] != token) {
      return _statusesById.value[target.id] ?: resolvedStatus
    }
    updateSlotStatus(target.id, resolvedStatus)
    when (resolvedStatus) {
      is UserApiStatus.Ready -> appLogRepository?.log(
        LogLevel.INFO,
        LogCategory.USER_API,
        target.name,
        "Ready: sources=[${resolvedStatus.sources.keys.joinToString(",")}]",
        alwaysRecord = setActive,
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
    return resolvedStatus
  }

  private fun tryPromoteStandbyPrimary(failedApiId: String, failedApiName: String? = null) {
    val settings = settingsRepository.settings.value
    if (!settings.autoSwitchApiSource) return
    if (activeApiId != failedApiId) return
    val next = UserApiAutoSwitchOrchestrator.pickAutoPromotionTarget(
      apis = _apis.value,
      failedApiId = failedApiId,
      priorityIds = settings.apiSourcePriority,
      disabledFallbackIds = settings.apiSourceDisabledFallbackIds.toSet(),
      healthTracker = healthTracker,
      statusesById = _statusesById.value,
    ) ?: return

    appLogRepository?.log(
      LogLevel.WARN,
      LogCategory.USER_API,
      "AutoSwitch",
      "Primary custom source '${failedApiName ?: failedApiId}' entered cooldown/failed; promoting standby '${next.name}'",
      alwaysRecord = true,
    )
    activateApi(next.id, fromRemoteSync = false, allowAutoFailoverOnInitError = false)
    onAutoPromotedPrimary?.invoke(failedApiName, next.name)
  }

  fun reorderApis(orderedIds: List<String>) {
    val currentIds = _apis.value.map { it.id }.toSet()
    val cleaned = orderedIds.filter { it in currentIds }.distinct()
    val remainder = _apis.value.map { it.id }.filterNot { it in cleaned }
    val finalOrder = cleaned + remainder
    settingsRepository.update { it.copy(apiSourcePriority = finalOrder) }
  }

  fun setFallbackEnabled(apiId: String, enabled: Boolean) {
    settingsRepository.update { current ->
      val nextDisabled = current.apiSourceDisabledFallbackIds.toMutableSet()
      if (enabled) nextDisabled.remove(apiId) else nextDisabled.add(apiId)
      current.copy(apiSourceDisabledFallbackIds = nextDisabled.toList())
    }
  }

  fun recordPlaybackError(apiId: String?, platform: String?) {
    if (apiId.isNullOrBlank()) return
    val cooled = healthTracker.recordFailure(apiId, platform.orEmpty(), UserApiFailureKind.RESOLVE_OR_PLAY_ERROR)
    refreshHealthSnapshots()
    if (cooled && apiId == activeApiId) {
      val name = _apis.value.firstOrNull { it.id == apiId }?.name
      tryPromoteStandbyPrimary(apiId, name)
    }
  }

  fun removeApi(apiId: String) {
    val (next, removedName) = synchronized(apisLock) {
      if (!apisHydrated) preHydrationRemovedIds.add(apiId)
      val removed = _apis.value.firstOrNull { it.id == apiId }
      val filtered = _apis.value.filterNot { it.id == apiId }
      _apis.value = filtered
      filtered to (removed?.name?.ifBlank { null } ?: apiId)
    }
    healthTracker.reset(apiId)
    slotTokens.remove(apiId)
    slotInitWaiters.remove(apiId)?.cancel()
    _statusesById.value = _statusesById.value - apiId
    refreshHealthSnapshots()

    settingsRepository.update { current ->
      current.copy(
        apiSourcePriority = current.apiSourcePriority.filterNot { it == apiId },
        apiSourceDisabledFallbackIds = current.apiSourceDisabledFallbackIds.filterNot { it == apiId },
      )
    }

    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.USER_API,
      "UserApi",
      "Removed custom source '$removedName' (id=$apiId)",
      alwaysRecord = true,
    )
    scope.launch(storageEngine.ioWriteDispatcher) {
      val latest = synchronized(apisLock) { _apis.value }
      storageEngine.setItem(KEY_USER_API_LIST, serializeApiList(latest))
      storageEngine.removeItem("$KEY_USER_API_LIST$apiId")
    }
    scope.launch(Dispatchers.IO) {
      nativeSdk.userApiUnloadScriptById(apiId)
    }
    if (activeApiId == apiId) {
      activeApiId = ""
      if (next.isNotEmpty()) {
        val ordered = UserApiAutoSwitchOrchestrator.orderApisByPriority(
          next,
          settingsRepository.settings.value.apiSourcePriority,
        )
        activateApi(ordered.first().id)
      } else {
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
        if (info.sourceUrl.isNotBlank()) {
          put("sourceUrl", info.sourceUrl)
        }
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
    val existingSourceUrls = synchronized(apisLock) {
      _apis.value.associate { it.id to it.sourceUrl }
    }
    val newList = ArrayList<UserApiInfo>(arr.length())
    val kvPairs = ArrayList<Pair<String, String>>(arr.length() + 1)
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val id = o.optString("id", "").trim()
      val script = o.optString("script", "")
      if (id.isEmpty() || script.isBlank()) continue
      val remoteSourceUrl = o.optString("sourceUrl", "").trim()
      val info = UserApiInfo(
        id = id,
        name = o.optString("name", id),
        description = o.optString("description", ""),
        version = o.optString("version", ""),
        author = o.optString("author", ""),
        homepage = o.optString("homepage", ""),
        allowShowUpdateAlert = o.optBoolean("allowShowUpdateAlert", true),
        updatedAt = o.optLong("updatedAt", 0L).coerceAtLeast(0L),
        sourceUrl = remoteSourceUrl.ifEmpty { existingSourceUrls[id].orEmpty() },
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
      healthTracker.reset(rmId)
      _statusesById.value = _statusesById.value - rmId
      scope.launch(Dispatchers.IO) { nativeSdk.userApiUnloadScriptById(rmId) }
    }
    synchronized(apisLock) {
      apisHydrated = true
      preHydrationRemovedIds.clear()
      _apis.value = newList
    }
    refreshHealthSnapshots()
    hydratedDeferred.complete(Unit)
    val remoteActiveId = remoteObj.optString("activeApiId", "").trim()
    val desiredActive = settingsRepository.settings.value.apiSource
    if (remoteActiveId.isNotBlank() && remoteActiveId in newIds) {
      activateApi(remoteActiveId, fromRemoteSync = true, forceReload = true)
    } else if (desiredActive.isNotBlank() && desiredActive in newIds) {
      activateApi(desiredActive, fromRemoteSync = true, forceReload = true)
    } else if (activeApiId.isNotBlank() && activeApiId !in newIds) {
      if (newList.isNotEmpty()) {
        activateApi(newList.first().id, fromRemoteSync = true, forceReload = true)
      } else {
        activeApiId = ""
        scope.launch(Dispatchers.IO) {
          nativeSdk.userApiUnloadScript()
        }
        _status.value = UserApiStatus.Idle
      }
    } else if (activeApiId.isBlank() && newList.isNotEmpty()) {
      activateApi(newList.first().id, fromRemoteSync = true, forceReload = true)
    }
  }

  suspend fun resolveMusicUrl(
    track: MusicTrack,
    preferredQuality: String,
    forceRefresh: Boolean = false,
  ): ResolvedMusicUrl {
    val active = activeApiId.ifBlank { settingsRepository.settings.value.apiSource }
    if (active.isBlank()) {
      throw IllegalStateException("请先在设置中导入并启用自定义音源脚本")
    }
    return resolveMusicUrlForApi(
      apiId = active,
      track = track,
      preferredQuality = preferredQuality,
      forceRefresh = forceRefresh,
    )
  }

  suspend fun resolveMusicUrlForApi(
    apiId: String,
    track: MusicTrack,
    preferredQuality: String,
    forceRefresh: Boolean = false,
  ): ResolvedMusicUrl {
    val readyStatus = ensureApiReady(apiId, setActive = (apiId == activeApiId))
    val ready = when (readyStatus) {
      is UserApiStatus.Ready -> readyStatus
      is UserApiStatus.Failed -> throw IllegalStateException(readyStatus.error)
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
        val nativeRes = nativeSdk.userApiResolveMusicUrlById(
          apiId = apiId,
          track = track.toNative(),
          preferredQuality = preferredQuality,
          forceRefresh = forceRefresh,
        ).toModel()
        val resolved = nativeRes.copy(apiId = apiId, apiName = ready.name)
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

  /**
   * Unified auto-switching URL resolver:
   * - Phase 1: Original track across primary + standby custom source scripts
   * - Phase 2: Cross-platform matched tracks (sorted by `sourceOrder`) on failure OR quality downgrade
   * - Phase 3: Last-resort `128k` fallback if nothing playable was found
   */
  suspend fun resolveMusicUrlWithAutoSwitch(
    track: MusicTrack,
    preferredQuality: String,
    musicSdkRegistry: MusicSdkRegistry,
    forceRefresh: Boolean = false,
    excludedPairs: Set<Pair<String, String>> = emptySet(),
    reasonTag: String = "play",
  ): ResolvedTrackStream {
    hydratedDeferred.await()
    val settings = settingsRepository.settings.value
    val snapshotApis = _apis.value
    val active = activeApiId.ifBlank { settings.apiSource }

    return try {
      UserApiAutoSwitchOrchestrator.resolve(
        track = track,
        preferredQuality = preferredQuality,
        forceRefresh = forceRefresh,
        apis = snapshotApis,
        activeApiId = active,
        priorityIds = settings.apiSourcePriority,
        disabledFallbackIds = settings.apiSourceDisabledFallbackIds.toSet(),
        autoSwitchApiSource = settings.autoSwitchApiSource,
        autoSwitchPlatform = settings.autoSwitchPlatform,
        autoSwitchQuality = settings.autoSwitchQuality,
        sourceOrder = settings.sourceOrder,
        healthTracker = healthTracker,
        excludedPairs = excludedPairs,
        reasonTag = reasonTag,
        getCachedStatus = { id -> _statusesById.value[id] ?: UserApiStatus.Idle },
        ensureApiReady = { id -> ensureApiReady(id, setActive = (id == activeApiId)) },
        resolveOnApi = { id, target, quality, refresh ->
          resolveMusicUrlForApi(id, target, quality, refresh)
        },
        findOtherSources = { target, allowed ->
          musicSdkRegistry.findOtherSources(target, allowedSources = allowed)
        },
        onApiEnteredGlobalCooldown = { cooledId ->
          if (cooledId == activeApiId) {
            val name = _apis.value.firstOrNull { it.id == cooledId }?.name
            tryPromoteStandbyPrimary(cooledId, name)
          }
        },
        onDiagnosticLog = { level, message ->
          appLogRepository?.log(
            if (level == "warn") LogLevel.WARN else LogLevel.INFO,
            LogCategory.PLAYBACK,
            "AutoSwitch",
            message,
          )
        },
      )
    } finally {
      refreshHealthSnapshots()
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
          sourceUrl = obj.optString("sourceUrl", "").trim(),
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
        if (item.sourceUrl.isNotBlank()) {
          put("sourceUrl", item.sourceUrl)
        }
      })
    }
    return arr.toString()
  }
}
