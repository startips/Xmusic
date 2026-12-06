package cn.toside.music.mobile

import cn.toside.music.mobile.data.backup.BackupRepository
import cn.toside.music.mobile.data.backup.WebDavConfig
import cn.toside.music.mobile.data.backup.WebDavRepository
import cn.toside.music.mobile.data.dsp.AudioEffectsRepository
import cn.toside.music.mobile.data.dsp.EqCustomProfile
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.stats.ListeningStatsRepository
import cn.toside.music.mobile.data.stats.StatTrackEntry
import cn.toside.music.mobile.data.storage.AppSettings
import cn.toside.music.mobile.data.storage.SettingsRepository
import cn.toside.music.mobile.data.storage.ThemeMode
import cn.toside.music.mobile.data.storage.UserPlaylistInfo
import cn.toside.music.mobile.data.sync.LxSyncClient
import cn.toside.music.mobile.data.update.AppUpdateRepository
import cn.toside.music.mobile.player.dsp.XmusicDspConfig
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
      put(JSONObject().put("tag_name", "v4.0.0-dev.3").put("draft", false).put("prerelease", true))
      put(JSONObject().put("tag_name", "v4.0.0").put("draft", false).put("prerelease", false))
      put(JSONObject().put("tag_name", "v3.2.1").put("draft", false).put("prerelease", false))
    }
    assertEquals("v4.0.0", AppUpdateRepository.pickHighestRelease(stableAfterDev)?.getString("tag_name"))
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
