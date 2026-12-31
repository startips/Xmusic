package com.startips.xmusic

import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.backup.WebDavConfig
import com.startips.xmusic.data.backup.WebDavRepository
import com.startips.xmusic.data.dsp.AudioEffectsRepository
import com.startips.xmusic.data.dsp.EqCustomProfile
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.stats.ListeningStatsRepository
import com.startips.xmusic.data.stats.StatTrackEntry
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.storage.ThemeMode
import com.startips.xmusic.data.storage.UserPlaylistInfo
import com.startips.xmusic.data.sync.LxSyncClient
import com.startips.xmusic.data.update.AppUpdateRepository
import com.startips.xmusic.playback.dsp.XmusicDspConfig
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class M4AdvancedFeaturesUnitTest {

  @Test
  fun audioEffectsPresetsAndDspConfigWork() {
    val rock = AudioEffectsRepository.BUILTIN_PRESETS.getValue("rock")
    assertEquals(listOf(480, 260, -140, 320, 500), rock)

    val clamped = AudioEffectsRepository.clampBands(listOf(-5000, 200, 9999))
    assertEquals(listOf(-1500, 200, 1500, 0, 0), clamped)

    val profiles = listOf(
      EqCustomProfile(
        id = "custom_1",
        name = "Studio Warm",
        bands = listOf(300, 150, -50, 120, 240),
        bassBoost = 350,
        loudnessGain = 420,
        updatedAt = 1_700_000_000_000L,
      ),
    )
    val json = AudioEffectsRepository.serializeProfilesJson("""{"deviceProfiles":{"speaker":"custom_1"}}""", profiles)
    val parsed = AudioEffectsRepository.parseProfilesJson(json)
    assertEquals(1, parsed.size)
    assertEquals("Studio Warm", parsed[0].name)
    assertEquals(350, parsed[0].bassBoost)
    assertEquals(420, parsed[0].loudnessGain)

    XmusicDspConfig.updateConfig(
      isEnabled = true,
      nextBandsMb = intArrayOf(300, 150, -50, 120, 240),
      nextBassStrength = 350,
      nextLoudnessGainMb = 420,
    )
    XmusicDspConfig.updateVolumeNorm(true)
    val outBands = IntArray(5)
    val outExtra = IntArray(4)
    XmusicDspConfig.copySnapshot(outBands, outExtra)
    assertTrue(XmusicDspConfig.isEnabled())
    assertTrue(XmusicDspConfig.isVolumeNormEnabled())
    assertEquals(300, outBands[0])
    assertEquals(350, outExtra[1])
    assertEquals(420, outExtra[2])
    XmusicDspConfig.updateConfig(false, intArrayOf(0, 0, 0, 0, 0), 0, 0)
    XmusicDspConfig.updateVolumeNorm(false)
  }

  @Test
  fun listeningStatsRoundTripAndSnapshotAggregation() {
    val today = LocalDate.of(2026, 12, 6)
    val raw = ListeningStatsRepository.Companion.RawStatsData(
      totalSeconds = 7200L,
      totalPlays = 18,
      dailySeconds = linkedMapOf(
        "2026-12-06" to 1800L,
        "2026-12-05" to 900L,
        "2026-12-04" to 600L,
        "2026-11-30" to 300L,
      ),
      hourlySeconds = LongArray(24).apply {
        this[9] = 400L
        this[14] = 800L
        this[21] = 1200L
        this[2] = 200L
      },
      tracks = linkedMapOf(
        "wy_1" to StatTrackEntry("wy_1", "Song A", "Artist Alpha", "wy", null, 10, 3600L, 100L),
        "wy_2" to StatTrackEntry("wy_2", "Song B", "Artist Beta", "wy", null, 5, 1800L, 90L),
      ),
    )

    val serialized = ListeningStatsRepository.serializeStatsJson(raw)
    val decoded = ListeningStatsRepository.parseStatsJson(serialized)
    assertEquals(7200L, decoded.totalSeconds)
    assertEquals(18, decoded.totalPlays)
    assertEquals(2, decoded.tracks.size)

    val snap = ListeningStatsRepository.buildSnapshot(decoded, today)
    assertEquals(1800L, snap.todaySeconds)
    assertEquals(3600L, snap.weekSeconds)
    assertEquals(3, snap.streakDays)
    assertEquals(listOf(400L, 800L, 1200L, 200L), snap.periodSeconds)
    assertEquals("Artist Alpha", snap.topArtists[0].singer)
    assertEquals("wy_1", snap.topTracks[0].id)

    val trend7 = ListeningStatsRepository.buildTrendPoints(snap.dailySeconds, 7, today)
    assertEquals(7, trend7.size)
    assertEquals("2026-12-06", trend7.last().dateKey)
    assertEquals(1800L, trend7.last().seconds)

    val trend30 = ListeningStatsRepository.buildTrendPoints(snap.dailySeconds, 30, today)
    assertEquals(30, trend30.size)
  }

  @Test
  fun webDavUrlXmlAndConfigParsing() {
    assertEquals("/Xmusic/", WebDavRepository.normalizeRemoteDir("Xmusic"))
    assertEquals("https://dav.example.com/Xmusic/snap.json", WebDavRepository.buildTargetUrl("https://dav.example.com/", "Xmusic", "snap.json"))

    val cfg = WebDavConfig(
      url = "https://dav.example.com/dav",
      username = "alice",
      password = "secret",
      remoteDir = "Xmusic/Backups",
      autoBackup = true,
      maxSnapshots = 5,
      lastBackupAt = 12345L,
    )
    val parsedCfg = WebDavRepository.parseConfigJson(WebDavRepository.serializeConfigJson(cfg))
    assertEquals("/Xmusic/Backups/", parsedCfg.remoteDir)
    assertEquals("alice", parsedCfg.username)
    assertTrue(parsedCfg.autoBackup)
    assertEquals(5, parsedCfg.maxSnapshots)

    val xml = """
      <?xml version="1.0" encoding="utf-8"?>
      <D:multistatus xmlns:D="DAV:">
        <D:response>
          <D:href>/dav/Xmusic/</D:href>
          <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat>
        </D:response>
        <D:response>
          <D:href>/dav/Xmusic/xmusic-backup-20261205-100000.json</D:href>
          <D:propstat><D:prop><D:getlastmodified>Fri, 05 Dec 2026 10:00:00 GMT</D:getlastmodified><D:getcontentlength>4096</D:getcontentlength></D:prop></D:propstat>
        </D:response>
        <D:response>
          <D:href>/dav/Xmusic/xmusic-backup-20261206-120000.json</D:href>
          <D:propstat><D:prop><D:getlastmodified>Sat, 06 Dec 2026 12:00:00 GMT</D:getlastmodified><D:getcontentlength>8192</D:getcontentlength></D:prop></D:propstat>
        </D:response>
        <D:response>
          <D:href>/dav/Xmusic/readme.txt</D:href>
        </D:response>
      </D:multistatus>
    """.trimIndent()
    val snaps = WebDavRepository.parsePropfindXml(xml, "/dav/Xmusic")
    assertEquals(2, snaps.size)
    assertEquals("xmusic-backup-20261206-120000.json", snaps[0].name)
    assertEquals(8192L, snaps[0].contentLength)
  }

  @Test
  fun backupPayloadRoundTrip() {
    val track = MusicTrack(
      id = "wy_1001",
      source = "wy",
      songId = "1001",
      name = "稻香",
      singer = "周杰伦",
      albumName = "魔杰座",
    )
    val userList = UserPlaylistInfo(id = "userlist_1", name = "Favorites Plus")
    val obj = BackupRepository.buildAllBackupObject(
      defaultTracks = listOf(track),
      loveTracks = listOf(track),
      userLists = listOf(userList),
      userListTracks = mapOf("userlist_1" to listOf(track)),
      rawSettingsJson = """{"common.themeMode":"dark"}""",
      rawDislike = "bad song",
      rawStatsJson = """{"totalPlays":3}""",
      rawEqProfilesJson = """{"customProfiles":[]}""",
      exportedAtMs = 9999L,
    )
    assertEquals(BackupRepository.TYPE_ALL, obj.getString("type"))
    val (defList, loveList, uLists) = BackupRepository.parsePlaylistPayload(obj)
    assertEquals(1, defList.size)
    assertEquals(1, loveList.size)
    assertEquals(1, uLists.size)
    assertEquals("Favorites Plus", uLists[0].first.name)
    assertEquals("wy_1001", uLists[0].second[0].id)
  }

  @Test
  fun lxSyncCryptoAndRpcFraming() {
    assertEquals("http://192.168.1.10:23332", LxSyncClient.normalizeHostBaseUrl("192.168.1.10:23332/"))
    val ws = LxSyncClient.toWebSocketUrl("https://sync.example.com", "cid 1", "tok+=")
    assertTrue(ws.startsWith("wss://sync.example.com/socket?i=cid+1"))

    val keyB64 = LxSyncClient.deriveAuthKeyBase64("pass123")
    val cipher = LxSyncClient.aesEncryptUtf8(LxSyncClient.HELLO_MSG, keyB64)
    val decrypted = LxSyncClient.aesDecryptUtf8(cipher, keyB64)
    assertEquals(LxSyncClient.HELLO_MSG, decrypted)

    val rpcCall = JSONObject(LxSyncClient.buildRpcCallFrame("1", "list:sync:list_sync_get_md5", listOf("arg0")))
    assertEquals("call", rpcCall.getString("action"))
    assertEquals("arg0", rpcCall.getJSONArray("args").getString(0))
  }

  @Test
  fun appUpdaterSemverAndAbiSelection() {
    assertTrue(AppUpdateRepository.compareVersions("4.0.1", "4.0.0") > 0)
    assertTrue(AppUpdateRepository.compareVersions("4.0.0", "4.0.0-alpha.1") > 0)
    assertTrue(AppUpdateRepository.compareVersions("4.0.0-dev.12", "4.0.0-dev.2") > 0)
    assertEquals(0, AppUpdateRepository.compareVersions("v3.2.0", "3.2.0"))
    assertTrue(AppUpdateRepository.compareVersions("3.2.0", "4.0.0") < 0)

    val assets = JSONArray().apply {
      put(JSONObject().put("name", "Xmusic-v4.0.0-armeabi-v7a.apk").put("browser_download_url", "https://example.com/v7.apk"))
      put(JSONObject().put("name", "Xmusic-v4.0.0-arm64-v8a.apk").put("browser_download_url", "https://example.com/v8.apk"))
    }
    assertEquals("https://example.com/v8.apk", AppUpdateRepository.selectApkDownloadUrl(assets, listOf("arm64-v8a")))
    assertEquals("https://example.com/v7.apk", AppUpdateRepository.selectApkDownloadUrl(assets, listOf("armeabi-v7a")))
    assertNull(AppUpdateRepository.selectApkDownloadUrl(null, listOf("arm64-v8a")))

    assertEquals(
      "https://github.com/startips/Xmusic/releases/download/v4.0.0/xmusic-v4.0.0-arm64-v8a.apk",
      AppUpdateRepository.fallbackApkUrl("4.0.0"),
    )
    assertEquals(
      "https://github.com/startips/Xmusic/releases/download/v4.0.0-dev.1/xmusic-v4.0.0-dev.1-arm64-v8a.apk",
      AppUpdateRepository.fallbackApkUrl("v4.0.0-dev.1"),
    )

    val hotfixFirst = JSONArray().apply {
      put(JSONObject().put("tag_name", "v3.2.2").put("draft", false).put("prerelease", false))
      put(JSONObject().put("tag_name", "v4.0.0-dev.2").put("draft", false).put("prerelease", true))
      put(JSONObject().put("tag_name", "v4.0.0-dev.10").put("draft", true).put("prerelease", true))
      put(JSONObject().put("tag_name", "v4.0.0-dev.1").put("draft", false).put("prerelease", true))
    }
    assertEquals("v4.0.0-dev.2", AppUpdateRepository.pickHighestRelease(hotfixFirst)?.getString("tag_name"))

    val stableAfterDev = JSONArray().apply {
      put(JSONObject().put("tag_name", "macos-v9.9.9-dev.1").put("draft", false).put("prerelease", true))
      put(JSONObject().put("tag_name", "macos-v9.9.9").put("draft", false).put("prerelease", false))
      put(JSONObject().put("tag_name", "v4.0.0-dev.3").put("draft", false).put("prerelease", true))
      put(JSONObject().put("tag_name", "v4.0.0").put("draft", false).put("prerelease", false))
      put(JSONObject().put("tag_name", "v3.2.1").put("draft", false).put("prerelease", false))
    }
    assertEquals("v4.0.0", AppUpdateRepository.pickHighestRelease(stableAfterDev)?.getString("tag_name"))
    assertTrue(AppUpdateRepository.compareVersions("4.1.0", "4.0.2") > 0)
    assertTrue(AppUpdateRepository.compareVersions("4.1.0", "4.1.0-dev.5") > 0)

    val ghApk = "https://github.com/startips/Xmusic/releases/download/v4.2.7-dev.7/xmusic-v4.2.7-dev.7-arm64-v8a.apk"
    val cdnApk = "https://update.444888444.xyz/releases/download/v4.2.7-dev.7/xmusic-v4.2.7-dev.7-arm64-v8a.apk"
    assertEquals(cdnApk, AppUpdateRepository.toCdnDownloadUrl(ghApk))
    assertEquals(ghApk, AppUpdateRepository.toGitHubDownloadUrl(cdnApk))
    assertEquals(listOf(cdnApk, ghApk), AppUpdateRepository.buildDownloadCandidates(cdnApk, ghApk))
    assertEquals(listOf(cdnApk, ghApk), AppUpdateRepository.buildDownloadCandidates(cdnApk, null))

    val cdnJson = JSONObject()
      .put("version", "4.2.7-dev.7")
      .put("desc", "dev notes")
      .put("isDev", true)
      .put(
        "assets",
        JSONArray().put(
          JSONObject()
            .put("name", "xmusic-v4.2.7-dev.7-arm64-v8a.apk")
            .put("url", cdnApk)
            .put("fallbackUrl", ghApk),
        ),
      )
    val parsedCdn = AppUpdateRepository.parseCdnReleaseJson(
      json = cdnJson,
      supportedAbis = listOf("arm64-v8a"),
      currentVersion = "4.2.6",
      defaultIsDev = true,
    )
    assertEquals("4.2.7-dev.7", parsedCdn?.latestVersion)
    assertEquals(cdnApk, parsedCdn?.downloadUrl)
    assertEquals(ghApk, parsedCdn?.fallbackDownloadUrl)
    assertTrue(parsedCdn?.isDevRelease == true)
    assertTrue(parsedCdn?.hasUpdate == true)
  }

  @Test
  fun appUpdaterValidatesApkPayloadAndDetectsStaleCdnManifest() {
    val tempDir = java.nio.file.Files.createTempDirectory("xmusic_apk_test").toFile()
    try {
      // Valid ZIP/APK header passes validation
      val validApk = java.io.File(tempDir, "valid.apk").apply {
        writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00))
      }
      AppUpdateRepository.validateDownloadedApk(
        file = validApk,
        contentType = "application/vnd.android.package-archive",
        expectedContentLength = validApk.length(),
      )

      // Empty file fails so downloader falls back to GitHub
      val emptyFile = java.io.File(tempDir, "empty.apk").apply { writeBytes(ByteArray(0)) }
      assertTrue(
        runCatching { AppUpdateRepository.validateDownloadedApk(emptyFile) }.exceptionOrNull() is java.io.IOException,
      )

      // HTTP 200 HTML error page fails on Content-Type and magic header
      val htmlPage = java.io.File(tempDir, "error.apk").apply {
        writeText("<!DOCTYPE html><html><body>502 Bad Gateway</body></html>")
      }
      assertTrue(
        runCatching {
          AppUpdateRepository.validateDownloadedApk(htmlPage, contentType = "text/html; charset=utf-8")
        }.exceptionOrNull() is java.io.IOException,
      )
      assertTrue(
        runCatching {
          AppUpdateRepository.validateDownloadedApk(htmlPage, contentType = "application/octet-stream")
        }.exceptionOrNull() is java.io.IOException,
      )

      // Truncated APK fails when Content-Length does not match written bytes
      assertTrue(
        runCatching {
          AppUpdateRepository.validateDownloadedApk(
            file = validApk,
            contentType = "application/octet-stream",
            expectedContentLength = 1024L,
          )
        }.exceptionOrNull() is java.io.IOException,
      )
    } finally {
      tempDir.deleteRecursively()
    }

    // CDN manifest staleness & fallback verification policy
    val nowMs = 1_800_000_000_000L
    val freshJson = JSONObject().put("updatedAt", nowMs - 60_000L)
    val staleEpochSecJson = JSONObject().put("timestamp", (nowMs - 8L * 3600L * 1000L) / 1000L)
    val staleIsoJson = JSONObject().put("generatedAt", "2020-01-01T00:00:00Z")
    val noTimestampJson = JSONObject().put("version", "4.2.7")

    assertFalse(AppUpdateRepository.isCdnManifestStale(freshJson, nowMs = nowMs))
    assertTrue(AppUpdateRepository.isCdnManifestStale(staleEpochSecJson, nowMs = nowMs))
    assertTrue(AppUpdateRepository.isCdnManifestStale(staleIsoJson, nowMs = nowMs))
    assertFalse(AppUpdateRepository.isCdnManifestStale(noTimestampJson, nowMs = nowMs))

    assertTrue(AppUpdateRepository.shouldVerifyFallbackOnNoUpdate(silent = false, manifestStale = false))
    assertFalse(AppUpdateRepository.shouldVerifyFallbackOnNoUpdate(silent = true, manifestStale = false))
    assertTrue(AppUpdateRepository.shouldVerifyFallbackOnNoUpdate(silent = true, manifestStale = true))
  }

  @Test
  fun appUpdaterAutoCheckStaleAndCooldown() {
    val sixHours = AppUpdateRepository.AUTO_CHECK_STALE_INTERVAL_MS
    val fiveMin = AppUpdateRepository.SHEET_OPEN_STALE_INTERVAL_MS
    val oneMin = AppUpdateRepository.FAILURE_RETRY_COOLDOWN_MS

    // Never checked before -> must run on startup
    assertFalse(
      AppUpdateRepository.shouldSkipCheck(
        requestedChannel = "stable",
        activeCheckChannel = null,
        lastCheckedChannel = null,
        lastCheckedAtMs = 0L,
        lastCheckSucceeded = false,
        nowMs = 10_000L,
        minIntervalMs = sixHours,
      ),
    )

    // Same channel already in-flight -> skip duplicate request
    assertTrue(
      AppUpdateRepository.shouldSkipCheck(
        requestedChannel = "stable",
        activeCheckChannel = "stable",
        lastCheckedChannel = null,
        lastCheckedAtMs = 0L,
        lastCheckSucceeded = false,
        nowMs = 10_000L,
        minIntervalMs = fiveMin,
      ),
    )

    // Different channel requested while another channel is in-flight -> do not skip
    assertFalse(
      AppUpdateRepository.shouldSkipCheck(
        requestedChannel = "dev",
        activeCheckChannel = "stable",
        lastCheckedChannel = "stable",
        lastCheckedAtMs = 9_000L,
        lastCheckSucceeded = true,
        nowMs = 10_000L,
        minIntervalMs = sixHours,
      ),
    )

    // Succeeded recently within window -> skip; once window expires -> run again
    assertTrue(
      AppUpdateRepository.shouldSkipCheck(
        requestedChannel = "stable",
        activeCheckChannel = null,
        lastCheckedChannel = "stable",
        lastCheckedAtMs = 1_000L,
        lastCheckSucceeded = true,
        nowMs = 1_000L + sixHours - 1L,
        minIntervalMs = sixHours,
      ),
    )
    assertFalse(
      AppUpdateRepository.shouldSkipCheck(
        requestedChannel = "stable",
        activeCheckChannel = null,
        lastCheckedChannel = "stable",
        lastCheckedAtMs = 1_000L,
        lastCheckSucceeded = true,
        nowMs = 1_000L + sixHours,
        minIntervalMs = sixHours,
      ),
    )

    // Failed earlier (e.g. offline at startup) -> short cooldown on background retry, immediate retry on sheet open
    assertTrue(
      AppUpdateRepository.shouldSkipCheck(
        requestedChannel = "stable",
        activeCheckChannel = null,
        lastCheckedChannel = "stable",
        lastCheckedAtMs = 10_000L,
        lastCheckSucceeded = false,
        nowMs = 10_000L + oneMin - 1L,
        minIntervalMs = sixHours,
        failureCooldownMs = oneMin,
      ),
    )
    assertFalse(
      AppUpdateRepository.shouldSkipCheck(
        requestedChannel = "stable",
        activeCheckChannel = null,
        lastCheckedChannel = "stable",
        lastCheckedAtMs = 10_000L,
        lastCheckSucceeded = false,
        nowMs = 10_000L + oneMin,
        minIntervalMs = sixHours,
        failureCooldownMs = oneMin,
      ),
    )
    assertFalse(
      AppUpdateRepository.shouldSkipCheck(
        requestedChannel = "stable",
        activeCheckChannel = null,
        lastCheckedChannel = "stable",
        lastCheckedAtMs = 10_000L,
        lastCheckSucceeded = false,
        nowMs = 12_000L,
        minIntervalMs = fiveMin,
        failureCooldownMs = 0L,
      ),
    )
  }

  @Test
  fun settingsRepositoryM4FieldsPreserveUnknownKeys() {
    val initial = AppSettings(
      themeMode = ThemeMode.DARK,
      customSeedColor = "#6366F1",
      eqEnabled = true,
      eqPreset = "vocal",
      eqBands = listOf(-220, 120, 520, 380, 80),
      bassBoost = 300,
      loudnessGain = 600,
      volumeNorm = true,
      softPlayPause = false,
      crossfadeDurationSec = 4,
      showBluetoothLyric = true,
      desktopLyricEnabled = true,
      desktopLyricLocked = true,
      desktopLyricFontSize = 22,
      updateChannel = "dev",
    )
    val merged = SettingsRepository.mergeSettingsJson("""{"customLegacyFlag":"keepMe"}""", initial)
    val root = JSONObject(merged)
    assertEquals("keepMe", root.getString("customLegacyFlag"))
    val parsed = SettingsRepository.parseSettingsJson(merged)
    assertEquals("#6366F1", parsed.customSeedColor)
    assertTrue(parsed.eqEnabled)
    assertEquals("vocal", parsed.eqPreset)
    assertEquals(listOf(-220, 120, 520, 380, 80), parsed.eqBands)
    assertEquals(300, parsed.bassBoost)
    assertEquals(600, parsed.loudnessGain)
    assertTrue(parsed.volumeNorm)
    assertFalse(parsed.softPlayPause)
    assertEquals(4, parsed.crossfadeDurationSec)
    assertTrue(parsed.showBluetoothLyric)
    assertTrue(parsed.desktopLyricEnabled)
    assertTrue(parsed.desktopLyricLocked)
    assertEquals(22, parsed.desktopLyricFontSize)
    assertEquals("dev", parsed.updateChannel)
  }
}
