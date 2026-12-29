package com.startips.xmusic

import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.QualityInfo
import com.startips.xmusic.data.musicsdk.nativebridge.XmusicNativeSdkHolder
import com.startips.xmusic.data.musicsdk.nativebridge.toModel
import com.startips.xmusic.data.musicsdk.nativebridge.toNative
import com.startips.xmusic.data.script.ResolvedMusicUrl
import com.startips.xmusic.data.script.UserApiAutoSwitchOrchestrator
import com.startips.xmusic.data.script.UserApiFailureKind
import com.startips.xmusic.data.script.UserApiHealthTracker
import com.startips.xmusic.data.script.UserApiInfo
import com.startips.xmusic.data.script.UserApiSourceCap
import com.startips.xmusic.data.script.UserApiStatus
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.sdk.NativeUserApiScriptInfo
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserApiAutoSwitchUnitTest {

  private fun api(id: String, name: String = id) = UserApiInfo(
    id = id,
    name = name,
    description = "",
    version = "1.0",
    author = "Test",
    homepage = "",
  )

  private fun ready(id: String, name: String, sources: Map<String, List<String>>) = UserApiStatus.Ready(
    apiId = id,
    name = name,
    sources = sources.mapValues { (_, quals) ->
      UserApiSourceCap(actions = listOf("musicUrl"), qualities = quals)
    },
  )

  private fun track(id: String, source: String, quals: List<String> = emptyList()) = MusicTrack(
    id = id,
    source = source,
    songId = id.substringAfter('_'),
    name = "晴天",
    singer = "周杰伦",
    albumName = "叶惠美",
    interval = "04:29",
    durationSec = 269.0,
    qualities = quals.map { QualityInfo(type = it) },
  )

  @Test
  fun standbyScriptTriedBeforeCrossPlatformOnPrimaryFailure() = runBlocking {
    val apiA = api("api_a", "Source A")
    val apiB = api("api_b", "Source B")
    val statuses = mapOf(
      apiA.id to ready(apiA.id, apiA.name, mapOf("wy" to listOf("128k", "320k"), "tx" to listOf("320k"))),
      apiB.id to ready(apiB.id, apiB.name, mapOf("wy" to listOf("128k", "320k"))),
    )
    val health = UserApiHealthTracker()
    var findOtherSourcesCalled = false
    val calls = mutableListOf<String>()

    val stream = UserApiAutoSwitchOrchestrator.resolve(
      track = track("wy_1", "wy"),
      preferredQuality = "320k",
      forceRefresh = false,
      apis = listOf(apiA, apiB),
      activeApiId = apiA.id,
      priorityIds = listOf(apiA.id, apiB.id),
      disabledFallbackIds = emptySet(),
      autoSwitchApiSource = true,
      autoSwitchPlatform = true,
      autoSwitchQuality = true,
      sourceOrder = SettingsRepository.ALL_SOURCE_IDS,
      healthTracker = health,
      getCachedStatus = { statuses[it] ?: UserApiStatus.Idle },
      ensureApiReady = { statuses[it] ?: UserApiStatus.Idle },
      resolveOnApi = { apiId, t, q, _ ->
        calls.add("$apiId:${t.source}:$q")
        if (apiId == apiA.id) throw IllegalStateException("Primary failed")
        ResolvedMusicUrl("https://cdn.example.com/b/${t.id}.mp3", "320k", apiId, "Source B")
      },
      findOtherSources = { _, _ ->
        findOtherSourcesCalled = true
        listOf(track("tx_1", "tx"))
      },
    )

    assertFalse("Should not invoke cross-platform search when standby script succeeded on original track", findOtherSourcesCalled)
    assertEquals(listOf("api_a:wy:320k", "api_b:wy:320k"), calls)
    assertEquals("api_b", stream.apiId)
    assertEquals("wy", stream.effectiveTrack.source)
    assertTrue(stream.switchedApi)
    assertFalse(stream.switchedPlatform)
    assertFalse(stream.upgradedQuality)
  }

  @Test
  fun qualityInsufficientUpgradesViaStandbyScriptAndSkipsLowCapScripts() = runBlocking {
    val apiA = api("api_a", "LowQ A")
    val apiLowB = api("api_low_b", "LowQ B")
    val apiHighC = api("api_high_c", "HiRes C")
    val statuses = mapOf(
      apiA.id to ready(apiA.id, apiA.name, mapOf("wy" to listOf("128k"))),
      apiLowB.id to ready(apiLowB.id, apiLowB.name, mapOf("wy" to listOf("128k"))),
      apiHighC.id to ready(apiHighC.id, apiHighC.name, mapOf("wy" to listOf("128k", "320k", "flac"))),
    )
    val health = UserApiHealthTracker()
    val calls = mutableListOf<String>()

    val stream = UserApiAutoSwitchOrchestrator.resolve(
      track = track("wy_2", "wy"),
      preferredQuality = "flac",
      forceRefresh = false,
      apis = listOf(apiA, apiLowB, apiHighC),
      activeApiId = apiA.id,
      priorityIds = listOf(apiA.id, apiLowB.id, apiHighC.id),
      disabledFallbackIds = emptySet(),
      autoSwitchApiSource = true,
      autoSwitchPlatform = true,
      autoSwitchQuality = true,
      sourceOrder = SettingsRepository.ALL_SOURCE_IDS,
      healthTracker = health,
      getCachedStatus = { statuses[it] ?: UserApiStatus.Idle },
      ensureApiReady = { statuses[it] ?: UserApiStatus.Idle },
      resolveOnApi = { apiId, t, _, _ ->
        calls.add(apiId)
        when (apiId) {
          apiA.id -> ResolvedMusicUrl("https://cdn.example.com/a/128.mp3", "128k", apiId, apiA.name)
          apiHighC.id -> ResolvedMusicUrl("https://cdn.example.com/c/song.flac", "flac", apiId, apiHighC.name)
          else -> throw AssertionError("Low-cap standby script api_low_b should have been skipped")
        }
      },
      findOtherSources = { _, _ -> emptyList() },
    )

    assertEquals(listOf("api_a", "api_high_c"), calls)
    assertEquals("api_high_c", stream.apiId)
    assertEquals("flac", stream.resolved.actualQuality)
    assertTrue(stream.switchedApi)
    assertTrue(stream.upgradedQuality)
    assertFalse(stream.switchedPlatform)
  }

  @Test
  fun qualityInsufficientKeepsBestWorkingLowerQualityIfUpgradeFails() = runBlocking {
    val apiA = api("api_a", "Source A")
    val apiB = api("api_b", "Source B")
    val statuses = mapOf(
      apiA.id to ready(apiA.id, apiA.name, mapOf("wy" to listOf("320k"))),
      apiB.id to ready(apiB.id, apiB.name, mapOf("wy" to listOf("flac"))),
    )
    val health = UserApiHealthTracker()

    val stream = UserApiAutoSwitchOrchestrator.resolve(
      track = track("wy_3", "wy"),
      preferredQuality = "flac",
      forceRefresh = false,
      apis = listOf(apiA, apiB),
      activeApiId = apiA.id,
      priorityIds = listOf(apiA.id, apiB.id),
      disabledFallbackIds = emptySet(),
      autoSwitchApiSource = true,
      autoSwitchPlatform = true,
      autoSwitchQuality = true,
      sourceOrder = SettingsRepository.ALL_SOURCE_IDS,
      healthTracker = health,
      getCachedStatus = { statuses[it] ?: UserApiStatus.Idle },
      ensureApiReady = { statuses[it] ?: UserApiStatus.Idle },
      resolveOnApi = { apiId, _, _, _ ->
        if (apiId == apiA.id) {
          ResolvedMusicUrl("https://cdn.example.com/a/320.mp3", "320k", apiId, apiA.name)
        } else {
          throw IllegalStateException("Standby flac broken")
        }
      },
      findOtherSources = { _, _ -> emptyList() },
    )

    assertEquals("api_a", stream.apiId)
    assertEquals("320k", stream.resolved.actualQuality)
    assertEquals("https://cdn.example.com/a/320.mp3", stream.resolved.url)
    assertFalse(stream.switchedApi)
    assertFalse(stream.upgradedQuality)
  }

  @Test
  fun crossPlatformFallbackHonorsSourceOrderAndUpgradesQuality() = runBlocking {
    val apiA = api("api_a", "Source A")
    val statuses = mapOf(
      apiA.id to ready(
        apiA.id,
        apiA.name,
        mapOf(
          "wy" to listOf("128k"),
          "kw" to listOf("128k", "320k", "flac"),
          "tx" to listOf("128k", "320k", "flac"),
        ),
      ),
    )
    val health = UserApiHealthTracker()
    val triedPlatforms = mutableListOf<String>()

    val stream = UserApiAutoSwitchOrchestrator.resolve(
      track = track("wy_4", "wy", quals = listOf("128k")),
      preferredQuality = "flac",
      forceRefresh = false,
      apis = listOf(apiA),
      activeApiId = apiA.id,
      priorityIds = listOf(apiA.id),
      disabledFallbackIds = emptySet(),
      autoSwitchApiSource = true,
      autoSwitchPlatform = true,
      autoSwitchQuality = true,
      sourceOrder = listOf("all", "tx", "kw", "wy", "kg", "mg"),
      healthTracker = health,
      getCachedStatus = { statuses[it] ?: UserApiStatus.Idle },
      ensureApiReady = { statuses[it] ?: UserApiStatus.Idle },
      resolveOnApi = { apiId, t, _, _ ->
        triedPlatforms.add(t.source)
        when (t.source) {
          "wy" -> ResolvedMusicUrl("https://cdn.example.com/wy/128.mp3", "128k", apiId, apiA.name)
          "tx" -> ResolvedMusicUrl("https://cdn.example.com/tx/song.flac", "flac", apiId, apiA.name)
          else -> ResolvedMusicUrl("https://cdn.example.com/kw/song.flac", "flac", apiId, apiA.name)
        }
      },
      findOtherSources = { _, _ ->
        // Returned kw first, tx second — sourceOrder puts tx ahead of kw
        listOf(
          track("kw_4", "kw", quals = listOf("flac")),
          track("tx_4", "tx", quals = listOf("flac")),
        )
      },
    )

    assertEquals(listOf("wy", "tx"), triedPlatforms)
    assertEquals("tx", stream.effectiveTrack.source)
    assertEquals("flac", stream.resolved.actualQuality)
    assertTrue(stream.switchedPlatform)
    assertTrue(stream.upgradedQuality)
  }

  @Test
  fun excludedPairsSkipsFailedStreamSourceAndFailsOverToStandby() = runBlocking {
    val apiA = api("api_a", "Source A")
    val apiB = api("api_b", "Source B")
    val statuses = mapOf(
      apiA.id to ready(apiA.id, apiA.name, mapOf("wy" to listOf("320k"))),
      apiB.id to ready(apiB.id, apiB.name, mapOf("wy" to listOf("320k"))),
    )
    val health = UserApiHealthTracker()

    val stream = UserApiAutoSwitchOrchestrator.resolve(
      track = track("wy_5", "wy"),
      preferredQuality = "320k",
      forceRefresh = true,
      apis = listOf(apiA, apiB),
      activeApiId = apiA.id,
      priorityIds = listOf(apiA.id, apiB.id),
      disabledFallbackIds = emptySet(),
      autoSwitchApiSource = true,
      autoSwitchPlatform = true,
      autoSwitchQuality = true,
      sourceOrder = SettingsRepository.ALL_SOURCE_IDS,
      healthTracker = health,
      excludedPairs = setOf("api_a" to "wy"),
      getCachedStatus = { statuses[it] ?: UserApiStatus.Idle },
      ensureApiReady = { statuses[it] ?: UserApiStatus.Idle },
      resolveOnApi = { apiId, _, _, _ ->
        assertEquals("api_b", apiId)
        ResolvedMusicUrl("https://cdn.example.com/b/ok.mp3", "320k", apiId, apiB.name)
      },
      findOtherSources = { _, _ -> emptyList() },
    )

    assertEquals("api_b", stream.apiId)
    assertTrue(stream.switchedApi)
  }

  @Test
  fun healthTrackerCircuitBreakerAndAutoPromotion() {
    var now = 1_000_000L
    val tracker = UserApiHealthTracker(clockMs = { now })

    // 2 failures on "tx" cools down only "tx", NOT "wy" and NOT globally
    assertFalse(tracker.recordFailure("api_a", "tx", UserApiFailureKind.RESOLVE_OR_PLAY_ERROR))
    assertTrue(tracker.isAvailable("api_a", "tx", now))
    assertFalse(tracker.recordFailure("api_a", "tx", UserApiFailureKind.RESOLVE_OR_PLAY_ERROR))
    assertFalse(tracker.isAvailable("api_a", "tx", now))
    assertTrue(tracker.isAvailable("api_a", "wy", now))
    assertFalse(tracker.isGloballyCooledDown("api_a", now))

    // 3rd consecutive global failure triggers 60s global cooldown
    assertTrue(tracker.recordFailure("api_a", "wy", UserApiFailureKind.RESOLVE_OR_PLAY_ERROR))
    assertTrue(tracker.isGloballyCooledDown("api_a", now))
    assertEquals(now + 60_000L, tracker.cooldownUntilMs("api_a", "wy", now))

    // Auto promotion picks healthy standby api_b over cooled api_a
    val promoted = UserApiAutoSwitchOrchestrator.pickAutoPromotionTarget(
      apis = listOf(api("api_a"), api("api_b"), api("api_c")),
      failedApiId = "api_a",
      priorityIds = listOf("api_a", "api_c", "api_b"),
      disabledFallbackIds = setOf("api_c"),
      healthTracker = tracker,
      statusesById = mapOf(
        "api_b" to ready("api_b", "B", mapOf("wy" to listOf("320k"))),
      ),
      nowMs = now,
    )
    assertNotNull(promoted)
    assertEquals("api_b", promoted?.id)

    // After 61s cooldown expires
    now += 61_000L
    assertFalse(tracker.isGloballyCooledDown("api_a", now))

    // Reset clears everything immediately
    tracker.recordFailure("api_a", "wy", UserApiFailureKind.INIT_FAILED)
    assertTrue(tracker.isGloballyCooledDown("api_a", now))
    tracker.reset("api_a")
    assertFalse(tracker.isGloballyCooledDown("api_a", now))
    assertNull(
      UserApiAutoSwitchOrchestrator.pickAutoPromotionTarget(
        apis = listOf(api("api_a")),
        failedApiId = "api_a",
        priorityIds = emptyList(),
        disabledFallbackIds = emptySet(),
        healthTracker = tracker,
        statusesById = emptyMap(),
        nowMs = now,
      ),
    )
  }

  @Test
  fun settingsSyncGatesApiSourcePriorityAndDisabledIdsWithIncludeApiSource() {
    val s = AppSettings(
      apiSource = "api_1",
      autoSwitchApiSource = false,
      autoSwitchPlatform = true,
      autoSwitchQuality = false,
      apiSourcePriority = listOf("api_1", "api_2"),
      apiSourceDisabledFallbackIds = listOf("api_3"),
    )
    val raw = SettingsRepository.mergeSettingsJson(null, s)
    val parsed = SettingsRepository.parseSettingsJson(raw)
    assertFalse(parsed.autoSwitchApiSource)
    assertTrue(parsed.autoSwitchPlatform)
    assertFalse(parsed.autoSwitchQuality)
    assertEquals(listOf("api_1", "api_2"), parsed.apiSourcePriority)
    assertEquals(listOf("api_3"), parsed.apiSourceDisabledFallbackIds)

    // When includeApiSource = false, script IDs are excluded from sync export, but boolean prefs ARE exported
    val exportedNoApi = SettingsRepository.exportSyncableSettingsJson(raw, includeApiSource = false)
    assertFalse(exportedNoApi.has("common.apiSource"))
    assertFalse(exportedNoApi.has("common.apiSourcePriority"))
    assertFalse(exportedNoApi.has("common.apiSourceDisabledFallbackIds"))
    assertTrue(exportedNoApi.has("player.autoSwitchApiSource"))
    assertTrue(exportedNoApi.has("player.autoSwitchQuality"))
    assertTrue(exportedNoApi.has("player.autoSwitchPlatform"))

    // When includeApiSource = true, script priority & disabled IDs ARE exported
    val exportedWithApi = SettingsRepository.exportSyncableSettingsJson(raw, includeApiSource = true)
    assertTrue(exportedWithApi.has("common.apiSource"))
    assertTrue(exportedWithApi.has("common.apiSourcePriority"))
    assertTrue(exportedWithApi.has("common.apiSourceDisabledFallbackIds"))

    // Remote merge with includeApiSource = false preserves local apiSourcePriority
    val remoteObj = JSONObject(exportedWithApi.toString()).apply {
      put("common.apiSourcePriority", org.json.JSONArray(listOf("remote_only")))
      put("player.autoSwitchQuality", true)
    }
    val mergedRaw = SettingsRepository.mergeRemoteSettingsPreservingLocal(raw, remoteObj, includeApiSource = false)
    val merged = SettingsRepository.parseSettingsJson(mergedRaw)
    assertEquals(listOf("api_1", "api_2"), merged.apiSourcePriority)
    assertTrue(merged.autoSwitchQuality)
  }

  @Test
  fun nativeSdkMultiScriptPoolUpgradesQualityEndToEndWithRealQuickJs() = runBlocking {
    val holder = XmusicNativeSdkHolder.createStandalone(
      httpClient = MockNativeHttpClient { req -> MockNativeHttpClient.jsonOk(req.url, "{}") },
    )
    val sdk = holder.sdk

    val scriptLow = """
      /**
       * @name Script Low 128k
       * @version 1.0
       * @author Test
       */
      const { EVENT_NAMES, on, send } = globalThis.lx
      on(EVENT_NAMES.request, ({ source, info }) =>
        Promise.resolve('https://low.example.com/' + source + '/' + info.type + '/' + info.musicInfo.songmid)
      )
      send(EVENT_NAMES.inited, {
        status: true,
        sources: { wy: { type: 'music', actions: ['musicUrl'], qualitys: ['128k'] } }
      })
    """.trimIndent()

    val scriptFlac = """
      /**
       * @name Script Flac
       * @version 1.0
       * @author Test
       */
      const { EVENT_NAMES, on, send } = globalThis.lx
      on(EVENT_NAMES.request, ({ source, info }) =>
        Promise.resolve('https://flac.example.com/' + source + '/' + info.type + '/' + info.musicInfo.songmid)
      )
      send(EVENT_NAMES.inited, {
        status: true,
        sources: { wy: { type: 'music', actions: ['musicUrl'], qualitys: ['128k', '320k', 'flac'] } }
      })
    """.trimIndent()

    val stLow = sdk.userApiLoadScriptById(
      NativeUserApiScriptInfo("api_low", "Script Low 128k", "", "1.0", "Test", "", scriptLow),
      5_000u,
      true,
    ).toModel()
    val stFlac = sdk.userApiLoadScriptById(
      NativeUserApiScriptInfo("api_flac", "Script Flac", "", "1.0", "Test", "", scriptFlac),
      5_000u,
      false,
    ).toModel()
    assertTrue(stLow is UserApiStatus.Ready)
    assertTrue(stFlac is UserApiStatus.Ready)

    val statuses = mapOf("api_low" to stLow, "api_flac" to stFlac)
    val health = UserApiHealthTracker()
    val targetTrack = track("wy_999", "wy")

    val stream = UserApiAutoSwitchOrchestrator.resolve(
      track = targetTrack,
      preferredQuality = "flac",
      forceRefresh = false,
      apis = listOf(api("api_low", "Script Low 128k"), api("api_flac", "Script Flac")),
      activeApiId = "api_low",
      priorityIds = listOf("api_low", "api_flac"),
      disabledFallbackIds = emptySet(),
      autoSwitchApiSource = true,
      autoSwitchPlatform = true,
      autoSwitchQuality = true,
      sourceOrder = SettingsRepository.ALL_SOURCE_IDS,
      healthTracker = health,
      getCachedStatus = { statuses[it] ?: UserApiStatus.Idle },
      ensureApiReady = { statuses[it] ?: UserApiStatus.Idle },
      resolveOnApi = { apiId, t, q, refresh ->
        val r = sdk.userApiResolveMusicUrlById(apiId, t.toNative(), q, refresh).toModel()
        r.copy(apiId = apiId, apiName = if (apiId == "api_flac") "Script Flac" else "Script Low 128k")
      },
      findOtherSources = { _, _ -> emptyList() },
    )

    assertEquals("api_flac", stream.apiId)
    assertEquals("flac", stream.resolved.actualQuality)
    assertTrue(stream.resolved.url.startsWith("https://flac.example.com/wy/flac/"))
    assertTrue(stream.switchedApi)
    assertTrue(stream.upgradedQuality)
  }
}
