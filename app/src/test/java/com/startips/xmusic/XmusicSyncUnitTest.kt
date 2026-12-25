package com.startips.xmusic

import com.startips.xmusic.data.dsp.AudioEffectsRepository
import com.startips.xmusic.data.dsp.EqCustomProfile
import com.startips.xmusic.data.stats.ListeningStatsRepository
import com.startips.xmusic.data.stats.StatTrackEntry
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.sync.XmusicSyncClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

class XmusicSyncUnitTest {

  @Test
  fun urlNormalizationAndWebSocketConversion() {
    assertEquals("https://sync.example.com", XmusicSyncClient.normalizeServerUrl("sync.example.com/"))
    assertEquals("https://sync.example.com", XmusicSyncClient.normalizeServerUrl("https://sync.example.com///"))
    assertEquals("http://127.0.0.1:8787", XmusicSyncClient.normalizeServerUrl("http://127.0.0.1:8787/"))
    assertEquals("http://localhost:8787", XmusicSyncClient.normalizeServerUrl("http://localhost:8787/"))
    assertEquals("http://192.168.1.50:8787", XmusicSyncClient.normalizeServerUrl("http://192.168.1.50:8787/"))
    assertEquals("http://10.0.0.5:8787", XmusicSyncClient.normalizeServerUrl("http://10.0.0.5:8787/"))
    assertEquals("http://nas.local:8787", XmusicSyncClient.normalizeServerUrl("http://nas.local:8787/"))
    assertEquals("http://[::1]:8787", XmusicSyncClient.normalizeServerUrl("http://[::1]:8787/"))
    assertEquals("wss://sync.example.com/api/v1/ws", XmusicSyncClient.toWebSocketUrl("https://sync.example.com"))
    assertEquals("ws://127.0.0.1:8787/api/v1/ws", XmusicSyncClient.toWebSocketUrl("http://127.0.0.1:8787"))

    val rejected = listOf(
      "http://sync.example.com",
      "http://8.8.8.8:8787",
      "ftp://sync.example.com",
      "http://user:pass@127.0.0.1:8787",
      "https://user:pass@sync.example.com",
      "http://0177.0.0.1:8787",
    )
    for (url in rejected) {
      val failed = runCatching { XmusicSyncClient.normalizeServerUrl(url) }.isFailure
      assertTrue("Expected URL to be rejected: $url", failed)
    }
  }

  @Test
  fun gzipUtf8RoundTripAndConfigSerialization() {
    val sample = """{"baseRevision":3,"payload":{"rules":"test-中文"}}"""
    val gz = XmusicSyncClient.gzipUtf8(sample)
    val decoded = GZIPInputStream(ByteArrayInputStream(gz)).bufferedReader(Charsets.UTF_8).use { it.readText() }
    assertEquals(sample, decoded)

    val cfg = XmusicSyncClient.Companion.StoredSyncConfig(
      serverUrl = "https://sync.example.com",
      serverName = "My Sync",
      deviceId = "dev_1234",
      deviceName = "Pixel 9",
      token = "xms_secret_token",
      enabledModules = setOf(XmusicSyncClient.MODULE_PLAYLISTS, XmusicSyncClient.MODULE_SETTINGS),
      revisions = mapOf(XmusicSyncClient.MODULE_PLAYLISTS to 12L),
      dirtyModules = setOf(XmusicSyncClient.MODULE_SETTINGS),
      lastSyncAt = 1_700_000_000_000L,
    )
    assertTrue(cfg.isPaired)
    val parsed = XmusicSyncClient.parseConfigJson(XmusicSyncClient.serializeConfigJson(cfg))
    assertEquals(cfg.serverUrl, parsed.serverUrl)
    assertEquals(cfg.deviceId, parsed.deviceId)
    assertEquals(cfg.token, parsed.token)
    assertEquals(cfg.enabledModules, parsed.enabledModules)
    assertEquals(12L, parsed.revisions[XmusicSyncClient.MODULE_PLAYLISTS])
    assertTrue(XmusicSyncClient.MODULE_SETTINGS in parsed.dirtyModules)
  }

  @Test
  fun settingsSyncStripsAndPreservesLocalOnlyKeys() {
    val localRaw = JSONObject().apply {
      put("common.themeMode", "light")
      put("player.playQuality", "320k")
      put("desktopLyric.enable", true)
      put("player.cacheSize", "2048")
      put("common.apiSource", "local_api_1")
      put("common.enableHaptics", false)
      put("library.builtinTileOrder", org.json.JSONArray().put("love").put("local"))
      put("theme.customSeed", "#6366F1")
      put("macos.somePref", "x")
    }.toString()

    val exportedWithoutApi = SettingsRepository.exportSyncableSettingsJson(localRaw, includeApiSource = false)
    assertEquals("light", exportedWithoutApi.getString("common.themeMode"))
    assertFalse(exportedWithoutApi.has("desktopLyric.enable"))
    assertFalse(exportedWithoutApi.has("player.cacheSize"))
    assertFalse(exportedWithoutApi.has("common.apiSource"))
    assertFalse(exportedWithoutApi.has("macos.somePref"))

    val exportedWithApi = SettingsRepository.exportSyncableSettingsJson(localRaw, includeApiSource = true)
    assertEquals("local_api_1", exportedWithApi.getString("common.apiSource"))

    val remoteObj = JSONObject().apply {
      put("common.themeMode", "dark")
      put("player.playQuality", "flac")
      put("desktopLyric.enable", false) // should be ignored
      put("macos.somePref", "remote") // should be ignored
      put("common.apiSource", "remote_api_2")
      put("theme.customSeed", JSONObject.NULL)
    }
    val mergedStr = SettingsRepository.mergeRemoteSettingsPreservingLocal(
      currentRawJson = localRaw,
      remoteObj = remoteObj,
      includeApiSource = false,
    )
    val merged = JSONObject(mergedStr)
    assertEquals("dark", merged.getString("common.themeMode"))
    assertEquals("flac", merged.getString("player.playQuality"))
    assertTrue(merged.getBoolean("desktopLyric.enable"))
    assertEquals("2048", merged.getString("player.cacheSize"))
    assertEquals("local_api_1", merged.getString("common.apiSource"))
    assertFalse(merged.getBoolean("common.enableHaptics"))
    assertEquals("love", merged.getJSONArray("library.builtinTileOrder").getString(0))
    assertTrue(merged.isNull("theme.customSeed"))
    assertEquals("x", merged.getString("macos.somePref"))
  }

  @Test
  fun listeningStatsDeepCopyAndFoldPreventDoubleMutation() {
    val shard = ListeningStatsRepository.Companion.RawStatsData(
      totalSeconds = 180L,
      totalPlays = 3,
      dailySeconds = linkedMapOf("2026-12-09" to 180L),
      hourlySeconds = LongArray(24).apply { this[10] = 180L },
      tracks = linkedMapOf(
        "wy_1" to StatTrackEntry("wy_1", "Song", "Singer", "wy", null, 3, 180L, 1000L),
      ),
    )
    val copy = ListeningStatsRepository.deepCopyRawStats(shard)
    copy.totalPlays += 2
    copy.dailySeconds["2026-12-09"] = 300L
    copy.hourlySeconds[10] = 300L

    assertEquals(3, shard.totalPlays)
    assertEquals(180L, shard.dailySeconds["2026-12-09"])
    assertEquals(180L, shard.hourlySeconds[10])

    val target = ListeningStatsRepository.Companion.RawStatsData()
    ListeningStatsRepository.foldStatsInto(target, shard)
    assertEquals(3, target.totalPlays)
    assertEquals(180L, target.totalSeconds)
    assertEquals(3, target.tracks["wy_1"]?.playCount)
  }

  @Test
  fun eqProfilesSerializePreservesLocalDeviceMapping() {
    val existing = """{"deviceProfiles":{"bluetooth":"custom_1"},"customProfiles":[]}"""
    val profiles = listOf(
      EqCustomProfile("custom_2", "Bright", listOf(0, 100, 200, 300, 400), 100, 150, 999L),
    )
    val serialized = AudioEffectsRepository.serializeProfilesJson(existing, profiles)
    val root = JSONObject(serialized)
    assertEquals("custom_1", root.getJSONObject("deviceProfiles").getString("bluetooth"))
    assertEquals(1, root.getJSONArray("customProfiles").length())
  }
}
