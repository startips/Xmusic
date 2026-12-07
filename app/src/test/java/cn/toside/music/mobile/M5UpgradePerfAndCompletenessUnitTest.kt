package cn.toside.music.mobile

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import cn.toside.music.mobile.data.backup.BackupRepository
import cn.toside.music.mobile.data.backup.WebDavRepository
import cn.toside.music.mobile.data.dsp.AudioEffectsRepository
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.musicsdk.kw.KwMusicSdk
import cn.toside.music.mobile.data.stats.ListeningStatsRepository
import cn.toside.music.mobile.data.storage.PlaylistRepository
import cn.toside.music.mobile.data.storage.PlaylistSortField
import cn.toside.music.mobile.data.storage.PlaylistSortOrder
import cn.toside.music.mobile.data.storage.SettingsRepository
import cn.toside.music.mobile.data.storage.ThemeMode
import cn.toside.music.mobile.data.storage.UserPlaylistInfo
import cn.toside.music.mobile.storage.XmusicStorageEngine
import cn.toside.music.mobile.ui.theme.XmusicColorEngine
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class M5UpgradePerfAndCompletenessUnitTest {

  @Test
  fun legacyV3SettingsWithUnknownAndNullFieldsMigrateLosslessly() {
    val v3RawSetting = """
      {
        "version": "2.1",
        "common.themeMode": "dark",
        "common.langId": "zh_cn",
        "common.apiSource": "fish_music_v3",
        "common.enableHaptics": true,
        "common.autoHidePlayBar": false,
        "common.updateChannel": "dev",
        "theme.id": "ocean",
        "theme.customSeed": null,
        "theme.dynamicBg": true,
        "theme.dynamicCoverColor": false,
        "player.playQuality": "flac24bit",
        "player.cacheSize": "2048",
        "player.eqEnabled": true,
        "player.eqPreset": "jazz",
        "player.eqBands": [360, 180, -140, 220, 440],
        "player.bassBoost": 250,
        "player.loudnessGain": 400,
        "player.volumeNorm": true,
        "player.isSoftPlayPause": true,
        "player.crossfadeDuration": "3",
        "player.isShowBluetoothLyric": true,
        "desktopLyric.enable": false,
        "desktopLyric.isLock": true,
        "desktopLyric.textSize": 20,
        "legacyRnOnlyFlag": {"nested": 42}
      }
    """.trimIndent()

    val parsed = SettingsRepository.parseSettingsJson(v3RawSetting)
    assertEquals(ThemeMode.DARK, parsed.themeMode)
    assertEquals("zh_cn", parsed.langId)
    assertEquals("ocean", parsed.themeSeedId)
    assertEquals(null, parsed.customSeedColor)
    assertEquals("flac24bit", parsed.playQuality)
    assertEquals(2048, parsed.cacheMaxSizeMb)
    assertTrue(parsed.eqEnabled)
    assertEquals("jazz", parsed.eqPreset)
    assertEquals(listOf(360, 180, -140, 220, 440), parsed.eqBands)
    assertEquals(3, parsed.crossfadeDurationSec)
    assertTrue(parsed.desktopLyricLocked)
    assertEquals("dev", parsed.updateChannel)

    val merged = JSONObject(SettingsRepository.mergeSettingsJson(v3RawSetting, parsed))
    assertTrue(merged.has("legacyRnOnlyFlag"))
    assertEquals(42, merged.getJSONObject("legacyRnOnlyFlag").getInt("nested"))
  }

  @Test
  fun legacyV3ShardedStorageAndBackupSchemasStayCompatible() {
    val legacyMap = linkedMapOf(
      "@setting_v1" to """{"common.langId":"zh_cn","theme.id":"iris"}""",
      "@user_list" to """@___PART_A___["@user_list_p0","@user_list_p1"]""",
      "@user_list_p0" to """[{"id":"userlist_v3_1",""",
      "@user_list_p1" to """"name":"V3 Saved"}]""",
    )
    val reassembled = XmusicStorageEngine.reassembleLegacyEntries(legacyMap)
    assertEquals("""[{"id":"userlist_v3_1","name":"V3 Saved"}]""", reassembled["@user_list"])
    val userLists = PlaylistRepository.parseUserListJson(reassembled["@user_list"])
    assertEquals(1, userLists.size)
    assertEquals("V3 Saved", userLists[0].name)

    val trackJson = JSONObject("""
      {
        "id": "tx_001abc",
        "name": "晴天",
        "singer": "周杰伦",
        "source": "tx",
        "interval": "04:29",
        "meta": {
          "songId": "001abc",
          "strMediaMid": "001abc",
          "albumName": "叶惠美",
          "picUrl": "https://y.gtimg.cn/cover.jpg",
          "qualitys": [{"type": "320k", "size": "10MB"}]
        }
      }
    """.trimIndent())
    val track = MusicTrack.fromStorageJson(trackJson)
    assertNotNull(track)
    assertEquals("tx_001abc", track!!.id)
    assertEquals("001abc", track.strMediaMid)

    val desktopPayload = JSONObject().apply {
      put("defaultList", JSONArray().put(track.toStorageJson()))
      put("loveList", JSONArray().put(track.toStorageJson()))
      put("userList", JSONArray().put(UserPlaylistInfo("u1", "My Mix").toJson().put("list", JSONArray())))
    }
    val (_, love, users) = BackupRepository.parsePlaylistPayload(desktopPayload)
    assertEquals(1, love.size)
    assertEquals("My Mix", users[0].first.name)
  }

  @Test
  fun large2000TrackPlaylistSortCompletesWithinPerfBudget() {
    val tracks = (0 until 2000).map { i ->
      val idx = (i * 37) % 2000
      MusicTrack(
        id = "wy_$idx",
        source = "wy",
        songId = "$idx",
        name = "Track %04d".format(idx),
        singer = "Artist %03d".format(idx % 200),
        albumName = "Album ${idx % 50}",
        durationSec = (120 + (idx % 240)).toDouble(),
      )
    }

    val t0 = System.nanoTime()
    val byName = PlaylistRepository.sortTracks(tracks, PlaylistSortField.NAME, PlaylistSortOrder.ASC)
    val byDurationDesc = PlaylistRepository.sortTracks(byName, PlaylistSortField.DURATION, PlaylistSortOrder.DESC)
    val elapsedMs = (System.nanoTime() - t0) / 1_000_000L

    assertEquals(2000, byName.size)
    assertEquals("Track 0000", byName.first().name)
    assertEquals(359.0, byDurationDesc.first().durationSec, 0.001)
    assertTrue("Sorting 2000 tracks took ${elapsedMs}ms (> 1500ms budget)", elapsedMs < 1500L)
  }

  @Test
  fun colorEngineCustomSeedEnforcesDarkNonBlackAndContrast() {
    val parsed = XmusicColorEngine.parseColor("#6366F1")
    val darkPalette = XmusicColorEngine.buildPalette(parsed, isDark = true)
    val lightPalette = XmusicColorEngine.buildPalette(parsed, isDark = false)

    assertTrue(darkPalette.extra.isDark)
    assertFalse(lightPalette.extra.isDark)
    // Dark background must avoid pure #000000 OLED black smearing per DESIGN.md
    assertTrue(darkPalette.colorScheme.background != Color.Black)
    assertTrue(darkPalette.colorScheme.background.luminance() > 0.0f)
    assertTrue(darkPalette.colorScheme.onBackground.luminance() > darkPalette.colorScheme.background.luminance())
    assertTrue(lightPalette.colorScheme.background.luminance() > lightPalette.colorScheme.onBackground.luminance())
  }

  @Test
  fun audioEffectsAndWebDavAndStatsHandleEmptyOrMalformedGracefully() {
    assertTrue(AudioEffectsRepository.parseProfilesJson(null).isEmpty())
    assertTrue(AudioEffectsRepository.parseProfilesJson("{bad json").isEmpty())
    assertEquals("/Xmusic/", WebDavRepository.parseConfigJson("{bad").remoteDir)
    assertEquals(0, ListeningStatsRepository.parseStatsJson("{bad").totalPlays)
  }

  @Test
  fun defaultSettingsAndKuwoSearchCoverResolutionWorkCorrectly() {
    val defaults = SettingsRepository.parseSettingsJson("{}")
    assertEquals(1024, defaults.cacheMaxSizeMb)
    assertEquals(2, defaults.crossfadeDurationSec)

    val kwJson = JSONObject(
      """
      {
        "TOTAL": "2",
        "abslist": [
          {
            "MUSICRID": "MUSIC_142655450",
            "SONGNAME": "Mojito",
            "ARTIST": "周杰伦",
            "ALBUM": "Mojito",
            "ALBUMID": "14365066",
            "DURATION": "185",
            "N_MINFO": "level:ff,bitrate:2000,format:flac,size:24.1Mb",
            "web_albumpic_short": "120/s4s78/37/2177495357.jpg",
            "web_artistpic_short": "120/s4s56/58/291211030.jpg"
          },
          {
            "MUSICRID": "MUSIC_503151407",
            "SONGNAME": "Mojito (Live)",
            "ARTIST": "闫妮&魏大勋",
            "ALBUM": "",
            "ALBUMID": "0",
            "DURATION": "183",
            "N_MINFO": "level:h,bitrate:320,format:mp3,size:7.2Mb",
            "web_albumpic_short": "",
            "hts_MVPIC": "",
            "web_artistpic_short": "120/s4s93/69/3535031247.jpg"
          }
        ]
      }
      """.trimIndent(),
    )
    val res = KwMusicSdk.parseSearchResponse(kwJson, page = 1, limit = 30)
    assertEquals(2, res.list.size)
    assertEquals(
      "https://img4.kuwo.cn/star/albumcover/500/s4s78/37/2177495357.jpg",
      res.list[0].img,
    )
    assertEquals(
      "https://img1.kuwo.cn/star/starheads/300/s4s93/69/3535031247.jpg",
      res.list[1].img,
    )
  }

  @Test
  fun playlistUrlSourceDetectionAndSinglePlaylistImportWorkCorrectly() {
    assertEquals("wy", cn.toside.music.mobile.data.backup.BackupRepository.detectSourceFromPlaylistInput("https://music.163.com/playlist?id=12345", "kw"))
    assertEquals("tx", cn.toside.music.mobile.data.backup.BackupRepository.detectSourceFromPlaylistInput("https://y.qq.com/n/ryqq/playlist/999", "wy"))
    assertEquals("kw", cn.toside.music.mobile.data.backup.BackupRepository.detectSourceFromPlaylistInput("https://www.kuwo.cn/playlist_detail/555", "wy"))
    assertEquals("kg", cn.toside.music.mobile.data.backup.BackupRepository.detectSourceFromPlaylistInput("https://www.kugou.com/yy/special/single/777.html", "wy"))
    assertEquals("mg", cn.toside.music.mobile.data.backup.BackupRepository.detectSourceFromPlaylistInput("https://music.migu.cn/v3/music/playlist/888", "wy"))
    assertEquals("tx", cn.toside.music.mobile.data.backup.BackupRepository.detectSourceFromPlaylistInput("123456789", "tx"))

    val payload = """
      {
        "type": "playListPart_v2",
        "data": {
          "id": "userlist_1",
          "name": "Road Trip",
          "list": [
            {
              "id": "wy_1001",
              "name": "Mojito",
              "singer": "周杰伦",
              "source": "wy",
              "interval": "03:05",
              "meta": { "songId": "1001", "albumName": "Mojito" }
            }
          ]
        }
      }
    """.trimIndent()
    val (namePlain, tracksPlain) = cn.toside.music.mobile.data.backup.BackupRepository.parseSinglePlaylistBytes(
      payload.toByteArray(Charsets.UTF_8),
    )
    assertEquals("Road Trip", namePlain)
    assertEquals(1, tracksPlain.size)
    assertEquals("Mojito", tracksPlain[0].name)

    val gzOut = java.io.ByteArrayOutputStream()
    java.util.zip.GZIPOutputStream(gzOut).use { it.write(payload.toByteArray(Charsets.UTF_8)) }
    val (nameGz, tracksGz) = cn.toside.music.mobile.data.backup.BackupRepository.parseSinglePlaylistBytes(gzOut.toByteArray())
    assertEquals("Road Trip", nameGz)
    assertEquals(1, tracksGz.size)
    assertEquals("周杰伦", tracksGz[0].singer)
  }

  @Test
  fun showAlbumNameDefaultsFalseAndRoundTripsThroughSettingsJson() {
    val defaults = SettingsRepository.parseSettingsJson(null)
    assertFalse(defaults.showAlbumName)

    val merged = SettingsRepository.mergeSettingsJson(null, defaults.copy(showAlbumName = true))
    val parsed = SettingsRepository.parseSettingsJson(merged)
    assertTrue(parsed.showAlbumName)
    assertTrue(JSONObject(merged).getBoolean("list.isShowAlbumName"))
  }
}
