package com.startips.xmusic.data.script

import androidx.compose.runtime.Immutable
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.storage.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import java.util.Locale

@Immutable
data class UserApiHealthSnapshot(
  val apiId: String,
  val consecutiveGlobalFailures: Int = 0,
  val globalCooldownUntilMs: Long = 0L,
  val cooledDownPlatforms: Set<String> = emptySet(),
) {
  fun isGloballyCooledDown(nowMs: Long = System.currentTimeMillis()): Boolean =
    globalCooldownUntilMs > nowMs
}

enum class UserApiFailureKind {
  INIT_FAILED,
  UNSUPPORTED_PLATFORM,
  RESOLVE_OR_PLAY_ERROR,
}

data class ResolvedTrackStream(
  val resolved: ResolvedMusicUrl,
  val effectiveTrack: MusicTrack,
  val apiId: String,
  val apiName: String,
  val switchedApi: Boolean,
  val switchedPlatform: Boolean,
  val upgradedQuality: Boolean,
)

/**
 * Pure thread-safe circuit breaker & health tracker for custom source scripts.
 *
 * Distinguishes platform-specific failures (e.g. one script failing on `tx` while `wy` works)
 * from script-wide failures (init crash, repeated timeouts/5xx across tracks) with exponential
 * backoff cooldowns so playback never stalls repeatedly on a dead script.
 */
class UserApiHealthTracker(
  private val clockMs: () -> Long = System::currentTimeMillis,
) {
  companion object {
    const val PLATFORM_FAIL_THRESHOLD = 2
    const val PLATFORM_COOLDOWN_MS = 120_000L
    const val GLOBAL_FAIL_THRESHOLD = 3
    val GLOBAL_BACKOFF_MS: LongArray = longArrayOf(60_000L, 180_000L, 600_000L)
  }

  private class MutableHealth {
    var consecutiveGlobalFailures: Int = 0
    var globalCooldownLevel: Int = 0
    var globalCooldownUntilMs: Long = 0L
    val platformFailures: MutableMap<String, Int> = HashMap()
    val platformCooldownUntilMs: MutableMap<String, Long> = HashMap()
  }

  private val lock = Any()
  private val map = HashMap<String, MutableHealth>()

  fun recordSuccess(apiId: String, platform: String) {
    if (apiId.isBlank()) return
    synchronized(lock) {
      val h = map.getOrPut(apiId) { MutableHealth() }
      h.consecutiveGlobalFailures = 0
      h.globalCooldownLevel = 0
      h.globalCooldownUntilMs = 0L
      if (platform.isNotBlank()) {
        h.platformFailures.remove(platform)
        h.platformCooldownUntilMs.remove(platform)
      }
    }
  }

  /**
   * Records a failure and returns `true` if this failure caused [apiId] to enter global cooldown.
   */
  fun recordFailure(
    apiId: String,
    platform: String,
    kind: UserApiFailureKind,
  ): Boolean {
    if (apiId.isBlank()) return false
    val now = clockMs()
    synchronized(lock) {
      val h = map.getOrPut(apiId) { MutableHealth() }
      return when (kind) {
        UserApiFailureKind.UNSUPPORTED_PLATFORM -> false
        UserApiFailureKind.INIT_FAILED -> {
          val levelIdx = h.globalCooldownLevel.coerceIn(0, GLOBAL_BACKOFF_MS.lastIndex)
          h.globalCooldownUntilMs = now + GLOBAL_BACKOFF_MS[levelIdx]
          h.globalCooldownLevel = (h.globalCooldownLevel + 1).coerceAtMost(GLOBAL_BACKOFF_MS.lastIndex)
          h.consecutiveGlobalFailures = maxOf(h.consecutiveGlobalFailures + 1, GLOBAL_FAIL_THRESHOLD)
          true
        }
        UserApiFailureKind.RESOLVE_OR_PLAY_ERROR -> {
          if (platform.isNotBlank()) {
            val pFails = (h.platformFailures[platform] ?: 0) + 1
            h.platformFailures[platform] = pFails
            if (pFails >= PLATFORM_FAIL_THRESHOLD) {
              h.platformCooldownUntilMs[platform] = now + PLATFORM_COOLDOWN_MS
            }
          }
          h.consecutiveGlobalFailures += 1
          if (h.consecutiveGlobalFailures >= GLOBAL_FAIL_THRESHOLD) {
            val levelIdx = h.globalCooldownLevel.coerceIn(0, GLOBAL_BACKOFF_MS.lastIndex)
            h.globalCooldownUntilMs = now + GLOBAL_BACKOFF_MS[levelIdx]
            h.globalCooldownLevel = (h.globalCooldownLevel + 1).coerceAtMost(GLOBAL_BACKOFF_MS.lastIndex)
            true
          } else {
            false
          }
        }
      }
    }
  }

  fun reset(apiId: String) {
    if (apiId.isBlank()) return
    synchronized(lock) {
      map.remove(apiId)
    }
  }

  fun isGloballyCooledDown(apiId: String, nowMs: Long = clockMs()): Boolean = synchronized(lock) {
    (map[apiId]?.globalCooldownUntilMs ?: 0L) > nowMs
  }

  fun cooldownUntilMs(apiId: String, platform: String?, nowMs: Long = clockMs()): Long = synchronized(lock) {
    val h = map[apiId] ?: return@synchronized 0L
    val g = h.globalCooldownUntilMs.takeIf { it > nowMs } ?: 0L
    val p = platform?.let { h.platformCooldownUntilMs[it] }?.takeIf { it > nowMs } ?: 0L
    maxOf(g, p)
  }

  fun isAvailable(apiId: String, platform: String?, nowMs: Long = clockMs()): Boolean =
    cooldownUntilMs(apiId, platform, nowMs) <= nowMs

  fun snapshots(apiIds: Collection<String>, nowMs: Long = clockMs()): Map<String, UserApiHealthSnapshot> =
    synchronized(lock) {
      val out = LinkedHashMap<String, UserApiHealthSnapshot>(apiIds.size)
      for (id in apiIds) {
        val h = map[id]
        if (h == null) {
          out[id] = UserApiHealthSnapshot(apiId = id)
        } else {
          val cooledPlatforms = h.platformCooldownUntilMs
            .filterValues { it > nowMs }
            .keys
            .toSet()
          out[id] = UserApiHealthSnapshot(
            apiId = id,
            consecutiveGlobalFailures = h.consecutiveGlobalFailures,
            globalCooldownUntilMs = h.globalCooldownUntilMs.takeIf { it > nowMs } ?: 0L,
            cooledDownPlatforms = cooledPlatforms,
          )
        }
      }
      out
    }
}

/**
 * Pure auto-switching policy & resolution orchestrator:
 * 1. Standby custom source scripts on the original track first (`先切备用脚本保原曲`)
 * 2. Cross-platform matched tracks second (`再跨平台`), respecting user `sourceOrder`
 * 3. Quality-insufficient auto-switch (`不达标自动切源`): keeps any playable lower-quality result
 *    as best-so-far and probes higher-capability standby scripts / platforms to meet preferred quality.
 */
object UserApiAutoSwitchOrchestrator {
  private const val MAX_CROSS_PLATFORM_CANDIDATES_ON_ERROR = 4
  private const val MAX_CROSS_PLATFORM_CANDIDATES_ON_UPGRADE = 2

  fun qualityRank(quality: String?): Int = when (quality?.trim()?.lowercase(Locale.ROOT)) {
    "flac24bit", "flac32bit", "master", "atmos", "hires" -> 4
    "flac", "ape", "wav", "alac" -> 3
    "320k" -> 2
    "128k" -> 1
    else -> 0
  }

  fun maxCapabilityQualityRank(qualities: List<String>): Int {
    if (qualities.isEmpty()) return Int.MAX_VALUE
    var maxRank = 0
    for (q in qualities) {
      val r = qualityRank(q)
      if (r > maxRank) maxRank = r
    }
    return if (maxRank == 0) Int.MAX_VALUE else maxRank
  }

  fun orderApisByPriority(
    apis: List<UserApiInfo>,
    priorityIds: List<String>,
  ): List<UserApiInfo> {
    if (apis.size <= 1 || priorityIds.isEmpty()) return apis
    val byId = apis.associateBy { it.id }
    val seen = HashSet<String>(apis.size)
    val out = ArrayList<UserApiInfo>(apis.size)
    for (id in priorityIds) {
      if (seen.add(id)) {
        byId[id]?.let(out::add)
      }
    }
    for (api in apis) {
      if (seen.add(api.id)) {
        out.add(api)
      }
    }
    return out
  }

  /**
   * Builds candidate script order for a specific [platform]:
   * - Starts with [activeApiId] (if present), followed by priority-ordered enabled standby scripts.
   * - Healthy scripts are always tried before cooled-down scripts; cooled-down scripts are ordered
   *   by earliest cooldown expiry so a transient network blip never blocks playback completely.
   */
  fun selectCandidateApis(
    apis: List<UserApiInfo>,
    activeApiId: String,
    priorityIds: List<String>,
    disabledFallbackIds: Set<String>,
    autoSwitchApiSource: Boolean,
    platform: String,
    healthTracker: UserApiHealthTracker,
    excludedPairs: Set<Pair<String, String>> = emptySet(),
    nowMs: Long = System.currentTimeMillis(),
  ): List<UserApiInfo> {
    if (apis.isEmpty()) return emptyList()
    val ordered = orderApisByPriority(apis, priorityIds)
    val primary = ordered.firstOrNull { it.id == activeApiId } ?: ordered.first()
    val pool = if (!autoSwitchApiSource) {
      listOf(primary)
    } else {
      buildList(ordered.size) {
        add(primary)
        for (api in ordered) {
          if (api.id != primary.id && api.id !in disabledFallbackIds) {
            add(api)
          }
        }
      }
    }.filterNot { (it.id to platform) in excludedPairs }

    if (pool.size <= 1) return pool

    val healthy = ArrayList<UserApiInfo>(pool.size)
    val cooled = ArrayList<Pair<UserApiInfo, Long>>(pool.size)
    for (api in pool) {
      val until = healthTracker.cooldownUntilMs(api.id, platform, nowMs)
      if (until <= nowMs) {
        healthy.add(api)
      } else {
        cooled.add(api to until)
      }
    }
    cooled.sortBy { it.second }
    healthy.addAll(cooled.map { it.first })
    return healthy
  }

  fun pickAutoPromotionTarget(
    apis: List<UserApiInfo>,
    failedApiId: String,
    priorityIds: List<String>,
    disabledFallbackIds: Set<String>,
    healthTracker: UserApiHealthTracker,
    statusesById: Map<String, UserApiStatus>,
    nowMs: Long = System.currentTimeMillis(),
  ): UserApiInfo? {
    val ordered = orderApisByPriority(apis, priorityIds)
    val eligible = ordered.filter { api ->
      api.id != failedApiId &&
        api.id !in disabledFallbackIds &&
        !healthTracker.isGloballyCooledDown(api.id, nowMs) &&
        statusesById[api.id] !is UserApiStatus.Failed
    }
    // Prefer an already-Ready healthy script first, then an unloaded/idle standby script.
    return eligible.firstOrNull { statusesById[it.id] is UserApiStatus.Ready }
      ?: eligible.firstOrNull()
  }

  fun sortOtherSourceMatchesBySourceOrder(
    matches: List<MusicTrack>,
    sourceOrder: List<String>,
  ): List<MusicTrack> {
    if (matches.size <= 1 || sourceOrder.isEmpty()) return matches
    val rankBySource = HashMap<String, Int>(sourceOrder.size)
    var idx = 0
    for (s in sourceOrder) {
      if (s in SettingsRepository.PLATFORM_SOURCE_IDS && s !in rankBySource) {
        rankBySource[s] = idx++
      }
    }
    return matches
      .withIndex()
      .sortedWith(
        compareBy<IndexedValue<MusicTrack>>(
          { rankBySource[it.value.source] ?: Int.MAX_VALUE },
          { it.index },
        ),
      )
      .map { it.value }
  }

  suspend fun resolve(
    track: MusicTrack,
    preferredQuality: String,
    forceRefresh: Boolean,
    apis: List<UserApiInfo>,
    activeApiId: String,
    priorityIds: List<String>,
    disabledFallbackIds: Set<String>,
    autoSwitchApiSource: Boolean,
    autoSwitchPlatform: Boolean,
    autoSwitchQuality: Boolean,
    sourceOrder: List<String>,
    healthTracker: UserApiHealthTracker,
    excludedPairs: Set<Pair<String, String>> = emptySet(),
    reasonTag: String = "play",
    getCachedStatus: (apiId: String) -> UserApiStatus,
    ensureApiReady: suspend (apiId: String) -> UserApiStatus,
    resolveOnApi: suspend (apiId: String, target: MusicTrack, quality: String, forceRefresh: Boolean) -> ResolvedMusicUrl,
    findOtherSources: suspend (target: MusicTrack, allowedSources: Set<String>) -> List<MusicTrack>,
    onApiEnteredGlobalCooldown: (apiId: String) -> Unit = {},
    onDiagnosticLog: (level: String, message: String) -> Unit = { _, _ -> },
  ): ResolvedTrackStream {
    if (apis.isEmpty()) {
      throw IllegalStateException("请先在设置中导入并启用自定义音源脚本")
    }
    val orderedAll = orderApisByPriority(apis, priorityIds)
    val primaryApi = orderedAll.firstOrNull { it.id == activeApiId } ?: orderedAll.first()
    val primaryApiId = primaryApi.id
    val targetRank = qualityRank(preferredQuality)

    var best: ResolvedTrackStream? = null
    var firstError: Throwable? = null
    val trail = ArrayList<String>(4)

    fun emitTrailSummary(level: String, outcome: String) {
      if (trail.isEmpty()) return
      onDiagnosticLog(
        level,
        "[$reasonTag] [${track.source}] ${track.name} (want $preferredQuality): ${trail.joinToString(" -> ")} => $outcome",
      )
    }

    fun considerCandidate(
      api: UserApiInfo,
      effectiveTrack: MusicTrack,
      resolved: ResolvedMusicUrl,
    ): Boolean {
      val prevBest = best
      val candRank = qualityRank(resolved.actualQuality)
      val prevRank = prevBest?.let { qualityRank(it.resolved.actualQuality) } ?: -1
      if (prevBest == null || candRank > prevRank) {
        val enriched = resolved.copy(
          apiId = api.id,
          apiName = api.name,
        )
        best = ResolvedTrackStream(
          resolved = enriched,
          effectiveTrack = effectiveTrack,
          apiId = api.id,
          apiName = api.name,
          switchedApi = api.id != primaryApiId,
          switchedPlatform = effectiveTrack.source != track.source,
          upgradedQuality = prevBest != null && candRank > prevRank,
        )
      }
      val currentRank = best?.let { qualityRank(it.resolved.actualQuality) } ?: -1
      return currentRank >= targetRank || (!autoSwitchQuality && best != null)
    }

    suspend fun tryTrackOnCandidates(
      targetTrack: MusicTrack,
      qualityToRequest: String,
      forceRefreshOverride: Boolean,
    ): Boolean {
      val candidates = selectCandidateApis(
        apis = apis,
        activeApiId = primaryApiId,
        priorityIds = priorityIds,
        disabledFallbackIds = disabledFallbackIds,
        autoSwitchApiSource = autoSwitchApiSource,
        platform = targetTrack.source,
        healthTracker = healthTracker,
        excludedPairs = excludedPairs,
      )
      for (api in candidates) {
        val currentBestRank = best?.let { qualityRank(it.resolved.actualQuality) } ?: -1
        val upgradingOnly = best != null

        // Fast-path capability pre-check on already-loaded slots to avoid redundant calls.
        val cachedStatus = getCachedStatus(api.id)
        if (cachedStatus is UserApiStatus.Ready) {
          val cap = cachedStatus.sources[targetTrack.source]
          if (cap == null || "musicUrl" !in cap.actions) {
            healthTracker.recordFailure(api.id, targetTrack.source, UserApiFailureKind.UNSUPPORTED_PLATFORM)
            continue
          }
          if (upgradingOnly && maxCapabilityQualityRank(cap.qualities) <= currentBestRank) {
            continue
          }
        }

        val readyStatus = try {
          ensureApiReady(api.id)
        } catch (ce: CancellationException) {
          if (ce !is TimeoutCancellationException) throw ce
          val cooled = healthTracker.recordFailure(api.id, targetTrack.source, UserApiFailureKind.INIT_FAILED)
          if (cooled) onApiEnteredGlobalCooldown(api.id)
          if (firstError == null) firstError = ce
          continue
        } catch (e: Exception) {
          val cooled = healthTracker.recordFailure(api.id, targetTrack.source, UserApiFailureKind.INIT_FAILED)
          if (cooled) onApiEnteredGlobalCooldown(api.id)
          if (firstError == null) firstError = e
          continue
        }

        val ready = when (readyStatus) {
          is UserApiStatus.Ready -> readyStatus
          is UserApiStatus.Failed -> {
            val cooled = healthTracker.recordFailure(api.id, targetTrack.source, UserApiFailureKind.INIT_FAILED)
            if (cooled) onApiEnteredGlobalCooldown(api.id)
            trail.add("${api.name}/${targetTrack.source}:init-failed")
            if (firstError == null) firstError = IllegalStateException(readyStatus.error)
            continue
          }
          else -> {
            if (firstError == null) firstError = IllegalStateException("音源 ${api.name} 未就绪")
            continue
          }
        }

        val cap = ready.sources[targetTrack.source]
        if (cap == null || "musicUrl" !in cap.actions) {
          healthTracker.recordFailure(api.id, targetTrack.source, UserApiFailureKind.UNSUPPORTED_PLATFORM)
          if (firstError == null) {
            firstError = IllegalStateException("当前音源不支持 ${targetTrack.source} 平台")
          }
          continue
        }
        if (upgradingOnly && maxCapabilityQualityRank(cap.qualities) <= currentBestRank) {
          continue
        }

        try {
          val resolved = resolveOnApi(api.id, targetTrack, qualityToRequest, forceRefreshOverride)
          healthTracker.recordSuccess(api.id, targetTrack.source)
          trail.add("${api.name}/${targetTrack.source}:${resolved.actualQuality}")
          val done = considerCandidate(api, targetTrack, resolved)
          if (done) return true
        } catch (ce: CancellationException) {
          if (ce !is TimeoutCancellationException) throw ce
          val cooled = healthTracker.recordFailure(api.id, targetTrack.source, UserApiFailureKind.RESOLVE_OR_PLAY_ERROR)
          if (cooled) onApiEnteredGlobalCooldown(api.id)
          trail.add("${api.name}/${targetTrack.source}:timeout")
          if (firstError == null) firstError = ce
        } catch (e: Exception) {
          val cooled = healthTracker.recordFailure(api.id, targetTrack.source, UserApiFailureKind.RESOLVE_OR_PLAY_ERROR)
          if (cooled) onApiEnteredGlobalCooldown(api.id)
          trail.add("${api.name}/${targetTrack.source}:err")
          if (firstError == null) firstError = e
        }
      }
      return false
    }

    // Phase 1: Original track across primary + standby custom source scripts
    if (tryTrackOnCandidates(track, preferredQuality, forceRefresh)) {
      val win = best!!
      if (win.switchedApi || win.upgradedQuality || trail.size > 1) {
        emitTrailSummary(
          level = if (win.upgradedQuality) "info" else "warn",
          outcome = "${win.apiName}/${win.effectiveTrack.source} (${win.resolved.actualQuality})",
        )
      }
      return win
    }

    // Phase 2: Cross-platform fallback (when primary+standby failed, OR quality still below target)
    val needsCrossPlatform = autoSwitchPlatform && (
      best == null || (autoSwitchQuality && qualityRank(best!!.resolved.actualQuality) < targetRank)
    )
    if (needsCrossPlatform) {
      val candidateScripts = if (autoSwitchApiSource) {
        orderedAll.filter { it.id == primaryApiId || it.id !in disabledFallbackIds }
      } else {
        listOf(primaryApi)
      }
      val hasUnloadedStandby = candidateScripts.any { getCachedStatus(it.id) !is UserApiStatus.Ready }
      val allowedOtherSources = if (hasUnloadedStandby) {
        SettingsRepository.PLATFORM_SOURCE_IDS.filter { it != track.source }.toSet()
      } else {
        candidateScripts
          .mapNotNull { (getCachedStatus(it.id) as? UserApiStatus.Ready)?.sources }
          .flatMap { sources -> sources.filterValues { "musicUrl" in it.actions }.keys }
          .filter { it != track.source }
          .toSet()
      }

      if (allowedOtherSources.isNotEmpty()) {
        val rawAlts = try {
          findOtherSources(track, allowedOtherSources)
        } catch (ce: CancellationException) {
          if (ce !is TimeoutCancellationException) throw ce
          emptyList()
        } catch (_: Exception) {
          emptyList()
        }
        val orderedAlts = sortOtherSourceMatchesBySourceOrder(rawAlts, sourceOrder)
        val maxAlts = if (best == null) {
          MAX_CROSS_PLATFORM_CANDIDATES_ON_ERROR
        } else {
          MAX_CROSS_PLATFORM_CANDIDATES_ON_UPGRADE
        }
        var probed = 0
        for (alt in orderedAlts) {
          if (probed >= maxAlts) break
          val currentBestRank = best?.let { qualityRank(it.resolved.actualQuality) } ?: -1
          if (best != null && alt.qualities.isNotEmpty()) {
            val altMaxRank = maxCapabilityQualityRank(alt.qualities.map { it.type })
            if (altMaxRank <= currentBestRank) continue
          }
          probed += 1
          if (tryTrackOnCandidates(alt, preferredQuality, forceRefresh)) {
            val win = best!!
            emitTrailSummary(
              level = if (win.upgradedQuality) "info" else "warn",
              outcome = "${win.apiName}/${win.effectiveTrack.source} (${win.resolved.actualQuality})",
            )
            return win
          }
        }
      }
    }

    // Phase 3: Last-resort 128k downgrade retry on original track if nothing playable was found
    if (best == null && preferredQuality != "128k") {
      if (tryTrackOnCandidates(track, "128k", true)) {
        val win = best!!
        emitTrailSummary("warn", "${win.apiName}/${win.effectiveTrack.source} (128k-fallback)")
        return win
      }
    }

    best?.let { win ->
      if (win.switchedApi || win.switchedPlatform || win.upgradedQuality || trail.size > 1) {
        emitTrailSummary("info", "${win.apiName}/${win.effectiveTrack.source} (${win.resolved.actualQuality})")
      }
      return win
    }
    emitTrailSummary("warn", "failed")
    throw firstError ?: IllegalStateException("获取播放链接失败")
  }
}
