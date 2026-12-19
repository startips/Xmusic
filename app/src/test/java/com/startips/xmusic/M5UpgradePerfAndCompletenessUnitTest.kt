package com.startips.xmusic

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.backup.WebDavRepository
import com.startips.xmusic.data.dsp.AudioEffectsRepository
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.kw.KwMusicSdk
import com.startips.xmusic.data.stats.ListeningStatsRepository
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.PlaylistSortField
import com.startips.xmusic.data.storage.PlaylistSortOrder
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.storage.ThemeMode
import com.startips.xmusic.data.storage.UserPlaylistInfo
import com.startips.xmusic.data.storage.XmusicStorageEngine
import com.startips.xmusic.ui.theme.XmusicColorEngine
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
  fun userListAndTrackStorageSchemasParseCleanly() {
    val userLists = PlaylistRepository.parseUserListJson("""[{"id":"userlist_v3_1","name":"V3 Saved"}]""")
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
    assertEquals("wy", com.startips.xmusic.data.backup.BackupRepository.detectSourceFromPlaylistInput("https://music.163.com/playlist?id=12345", "kw"))
    assertEquals("tx", com.startips.xmusic.data.backup.BackupRepository.detectSourceFromPlaylistInput("https://y.qq.com/n/ryqq/playlist/999", "wy"))
    assertEquals("kw", com.startips.xmusic.data.backup.BackupRepository.detectSourceFromPlaylistInput("https://www.kuwo.cn/playlist_detail/555", "wy"))
    assertEquals("kg", com.startips.xmusic.data.backup.BackupRepository.detectSourceFromPlaylistInput("https://www.kugou.com/yy/special/single/777.html", "wy"))
    assertEquals("mg", com.startips.xmusic.data.backup.BackupRepository.detectSourceFromPlaylistInput("https://music.migu.cn/v3/music/playlist/888", "wy"))
    assertEquals("tx", com.startips.xmusic.data.backup.BackupRepository.detectSourceFromPlaylistInput("123456789", "tx"))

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
    val (namePlain, tracksPlain) = com.startips.xmusic.data.backup.BackupRepository.parseSinglePlaylistBytes(
      payload.toByteArray(Charsets.UTF_8),
    )
    assertEquals("Road Trip", namePlain)
    assertEquals(1, tracksPlain.size)
    assertEquals("Mojito", tracksPlain[0].name)

    val gzOut = java.io.ByteArrayOutputStream()
    java.util.zip.GZIPOutputStream(gzOut).use { it.write(payload.toByteArray(Charsets.UTF_8)) }
    val (nameGz, tracksGz) = com.startips.xmusic.data.backup.BackupRepository.parseSinglePlaylistBytes(gzOut.toByteArray())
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

  @Test
  fun kgKwMgCoverUrlExtractionAndNormalizationWorkAcrossAllEndpoints() {
    val kgItem = JSONObject(
      """
      {
        "FileHash": "65634C769BC962C5AC395F72A1EAA459",
        "Audioid": 74516471,
        "FileSize": 2968552,
        "OriSongName": "Mojito",
        "AlbumName": "最伟大的作品",
        "AlbumID": "58849245",
        "Duration": 185,
        "Singers": [{ "name": "周杰伦" }],
        "Image": "http://imge.kugou.com/stdmusic/{size}/20220714/20220714213006413283.jpg",
        "trans_param": {
          "union_cover": "http://imge.kugou.com/stdmusic/{size}/20220714/20220714213006413283.jpg"
        }
      }
      """.trimIndent(),
    )
    val kgTrack = com.startips.xmusic.data.musicsdk.kg.KgMusicSdk.parseSearchTrack(kgItem)
    assertEquals(
      "https://imge.kugou.com/stdmusic/400/20220714/20220714213006413283.jpg",
      kgTrack?.img,
    )

    val kgMobileItem = JSONObject(
      """
      {
        "hash": "1f7e7659b9fff4fb6f71562a61bbc25f",
        "album_audio_id": 32029513,
        "songname": "发如雪",
        "singername": "周杰伦",
        "album_name": "十一月的萧邦",
        "album_id": "958909",
        "duration": 299,
        "filesize": 4791000,
        "trans_param": {
          "union_cover": "http://imge.kugou.com/stdmusic/{size}/20250125/20250125121901851911.jpg"
        }
      }
      """.trimIndent(),
    )
    val kgMobTrack = com.startips.xmusic.data.musicsdk.kg.KgMusicSdk.parseMobileSearchTrack(kgMobileItem)
    assertEquals(
      "https://imge.kugou.com/stdmusic/400/20250125/20250125121901851911.jpg",
      kgMobTrack?.img,
    )

    val kwPlaylistItem = JSONObject(
      """
      {
        "albumpic": "http://img3.kuwo.cn/star/albumcover/120/5/26/3892882077.jpg",
        "artistPic": "http://img3.kuwo.cn/star/starheads/120/66/52/1284182140.jpg"
      }
      """.trimIndent(),
    )
    assertEquals(
      "https://img3.kuwo.cn/star/albumcover/500/5/26/3892882077.jpg",
      KwMusicSdk.resolveKuwoSearchPic(kwPlaylistItem),
    )

    assertEquals(
      "https://d.musicapp.migu.cn/data/oss/cover.jpg",
      com.startips.xmusic.data.musicsdk.mg.MgMusicSdk.normalizeMiguImg("/data/oss/cover.jpg"),
    )
    assertEquals(
      "https://d.musicapp.migu.cn/data/oss/cover.jpg",
      com.startips.xmusic.data.musicsdk.mg.MgMusicSdk.normalizeMiguImg("http://d.musicapp.migu.cn/data/oss/cover.jpg"),
    )
  }

  @Test
  fun playbackSessionSerializationAndSavePlayTimeSettingWorkCorrectly() {
    val defaults = SettingsRepository.parseSettingsJson(null)
    assertTrue(defaults.savePlayTime)
    val disabledJson = SettingsRepository.mergeSettingsJson(null, defaults.copy(savePlayTime = false))
    assertFalse(SettingsRepository.parseSettingsJson(disabledJson).savePlayTime)
    assertFalse(JSONObject(disabledJson).getBoolean("player.isSavePlayTime"))

    val tracks = (0 until 240).map { idx ->
      com.startips.xmusic.data.musicsdk.common.MusicTrack(
        id = "wy_$idx",
        source = "wy",
        songId = idx.toString(),
        name = "Track $idx",
        singer = "Artist",
        albumName = "Album",
        interval = "03:20",
        durationSec = 200.0,
      )
    }
    val session = com.startips.xmusic.playback.PlaybackManager.Companion.SavedPlaySession(
      queue = tracks,
      currentIndex = 180,
      playMode = com.startips.xmusic.playback.PlayMode.RANDOM,
      positionSec = 67.5,
      durationSec = 200.0,
      activeQuality = "flac",
      resolvedSource = "wy",
    )
    val raw = com.startips.xmusic.playback.PlaybackManager.serializePlaySession(session)
    val parsed = com.startips.xmusic.playback.PlaybackManager.parsePlaySession(raw)!!
    assertEquals(200, parsed.queue.size)
    assertEquals("wy_180", parsed.queue[parsed.currentIndex].id)
    assertEquals(com.startips.xmusic.playback.PlayMode.RANDOM, parsed.playMode)
    assertEquals(67.5, parsed.positionSec, 0.01)
    assertEquals("flac", parsed.activeQuality)
  }

  @Test
  fun browseCacheSerializationAndFreshnessWorkCorrectly() {
    val now = 1_700_000_000_000L
    val fresh = com.startips.xmusic.data.storage.CachedEntry("v", now - 60_000L)
    val stale = com.startips.xmusic.data.storage.CachedEntry("v", now - 40L * 60_000L)
    assertTrue(fresh.isFresh(com.startips.xmusic.data.storage.BrowseCacheRepository.TTL_LIST_MS, now))
    assertFalse(stale.isFresh(com.startips.xmusic.data.storage.BrowseCacheRepository.TTL_LIST_MS, now))
    assertEquals("all", com.startips.xmusic.data.storage.BrowseCacheRepository.safeKeySegment(""))
    assertTrue(
      com.startips.xmusic.data.storage.BrowseCacheRepository.safeKeySegment("https://music.163.com/#/playlist?id=1234567890&foo=bar").length <= 40,
    )

    val tags = listOf(
      com.startips.xmusic.data.musicsdk.common.SongListTag(id = "huayu", name = "华语", source = "wy"),
    )
    val tagsRaw = com.startips.xmusic.data.storage.BrowseCacheRepository.serializeTags(
      com.startips.xmusic.data.storage.CachedEntry(tags, now),
    )
    val tagsParsed = com.startips.xmusic.data.storage.BrowseCacheRepository.parseTags(tagsRaw)!!
    assertEquals(now, tagsParsed.cachedAtMs)
    assertEquals("华语", tagsParsed.value.first().name)

    val page = com.startips.xmusic.data.storage.CachedSongListPage(
      list = listOf(
        com.startips.xmusic.data.musicsdk.common.SongListItem(
          id = "pl_1",
          name = "经典华语精选",
          author = "Editor",
          img = "https://img.example.com/1.jpg",
          playCount = "12.3万",
          source = "wy",
        ),
      ),
      total = 100,
      loadedPage = 2,
      hasMore = true,
    )
    val pageRaw = com.startips.xmusic.data.storage.BrowseCacheRepository.serializeSongListPage(
      com.startips.xmusic.data.storage.CachedEntry(page, now),
    )
    val pageParsed = com.startips.xmusic.data.storage.BrowseCacheRepository.parseSongListPage(pageRaw)!!
    assertEquals(2, pageParsed.value.loadedPage)
    assertTrue(pageParsed.value.hasMore)
    assertEquals("经典华语精选", pageParsed.value.list.first().name)

    val sampleTrack = MusicTrack(
      id = "wy_1001",
      source = "wy",
      songId = "1001",
      name = "稻香",
      singer = "周杰伦",
      albumName = "魔杰座",
      interval = "03:43",
      durationSec = 223.0,
      img = "https://img.example.com/track.jpg",
    )
    val detail = com.startips.xmusic.data.musicsdk.common.SongListDetailResult(
      list = listOf(sampleTrack),
      page = 1,
      limit = 30,
      total = 1,
      source = "wy",
      info = com.startips.xmusic.data.musicsdk.common.SongListDetailInfo(
        name = "经典华语精选",
        img = "https://img.example.com/1.jpg",
        desc = "desc",
        author = "Editor",
        playCount = "12.3万",
      ),
    )
    val detailRaw = com.startips.xmusic.data.storage.BrowseCacheRepository.serializeSongListDetail(
      com.startips.xmusic.data.storage.CachedEntry(detail, now),
    )
    val detailParsed = com.startips.xmusic.data.storage.BrowseCacheRepository.parseSongListDetail(detailRaw)!!
    assertEquals("稻香", detailParsed.value.list.first().name)
    assertEquals("Editor", detailParsed.value.info.author)

    val boards = listOf(
      com.startips.xmusic.data.musicsdk.common.LeaderboardItem(
        id = "wy__19723756",
        name = "飙升榜",
        bangId = "19723756",
        source = "wy",
      ),
    )
    val boardsRaw = com.startips.xmusic.data.storage.BrowseCacheRepository.serializeLeaderboards(
      com.startips.xmusic.data.storage.CachedEntry(boards, now),
    )
    val boardsParsed = com.startips.xmusic.data.storage.BrowseCacheRepository.parseLeaderboards(boardsRaw)!!
    assertEquals("飙升榜", boardsParsed.value.first().name)

    val lbDetail = com.startips.xmusic.data.musicsdk.common.LeaderboardDetailResult(
      source = "wy",
      list = listOf(sampleTrack),
      total = 1,
      page = 1,
      limit = 30,
    )
    val lbRaw = com.startips.xmusic.data.storage.BrowseCacheRepository.serializeLeaderboardDetail(
      com.startips.xmusic.data.storage.CachedEntry(lbDetail, now),
    )
    val lbParsed = com.startips.xmusic.data.storage.BrowseCacheRepository.parseLeaderboardDetail(lbRaw)!!
    assertEquals("wy_1001", lbParsed.value.list.first().id)
  }

  @Test
  fun adaptiveFontBoostCurveRespectsDpAndAccessibilityScale() {
    assertEquals(1.0f, com.startips.xmusic.ui.theme.computeAdaptiveFontBoost(360, 1.0f), 0.0001f)
    assertEquals(1.0f, com.startips.xmusic.ui.theme.computeAdaptiveFontBoost(380, 1.0f), 0.0001f)
    assertEquals(1.031f, com.startips.xmusic.ui.theme.computeAdaptiveFontBoost(411, 1.0f), 0.001f)
    assertEquals(1.05f, com.startips.xmusic.ui.theme.computeAdaptiveFontBoost(440, 1.0f), 0.0001f)
    assertEquals(1.0f, com.startips.xmusic.ui.theme.computeAdaptiveFontBoost(411, 1.25f), 0.0001f)
  }

  @Test
  fun xiaomiSuperIslandCustomActionSlotPlacementAlignsFavoriteRight() {
    assertTrue(com.startips.xmusic.playback.session.XmusicMediaNotificationManager.isXiaomiHyperOsDevice("Xiaomi", "Xiaomi"))
    assertTrue(com.startips.xmusic.playback.session.XmusicMediaNotificationManager.isXiaomiHyperOsDevice("Xiaomi", "Redmi"))
    assertTrue(com.startips.xmusic.playback.session.XmusicMediaNotificationManager.isXiaomiHyperOsDevice("POCO", "POCO"))
    assertFalse(com.startips.xmusic.playback.session.XmusicMediaNotificationManager.isXiaomiHyperOsDevice("Google", "google"))

    assertEquals(
      listOf(
        com.startips.xmusic.playback.session.XmusicMediaNotificationManager.ACTION_SLOT_SPACER,
        com.startips.xmusic.playback.session.XmusicMediaNotificationManager.ACTION_TOGGLE_FAVORITE,
      ),
      com.startips.xmusic.playback.session.XmusicMediaNotificationManager.resolveCustomActionOrder(true),
    )
    assertEquals(
      listOf(com.startips.xmusic.playback.session.XmusicMediaNotificationManager.ACTION_TOGGLE_FAVORITE),
      com.startips.xmusic.playback.session.XmusicMediaNotificationManager.resolveCustomActionOrder(false),
    )
  }

  @Test
  fun qualityBadgeSimplificationAndDetailedSummaryReflectRealDecoderFormat() {
    val hrState = com.startips.xmusic.playback.PlaybackUiState(
      activeQuality = "flac24bit",
      audioFormat = com.startips.xmusic.playback.AudioFormatSnapshot("FLAC", "audio/flac", 44100, 24, 0, 2),
    )
    assertEquals("HR", com.startips.xmusic.ui.dialog.resolveSimpleQualityBadge(hrState))
    assertEquals("FLAC · 44.1 kHz · 24-bit", com.startips.xmusic.ui.dialog.resolveDetailedFormatSummary(hrState, null))

    val sqState = com.startips.xmusic.playback.PlaybackUiState(
      activeQuality = "flac24bit",
      audioFormat = com.startips.xmusic.playback.AudioFormatSnapshot("FLAC", "audio/flac", 44100, 16, 0, 2),
    )
    assertEquals("SQ", com.startips.xmusic.ui.dialog.resolveSimpleQualityBadge(sqState))
    assertEquals("FLAC · 44.1 kHz · 16-bit · 小秋音乐", com.startips.xmusic.ui.dialog.resolveDetailedFormatSummary(sqState, "小秋音乐"))

    val hiRes96 = com.startips.xmusic.playback.PlaybackUiState(
      activeQuality = "flac",
      audioFormat = com.startips.xmusic.playback.AudioFormatSnapshot("FLAC", "audio/flac", 96000, 16, 0, 2),
    )
    assertEquals("HR", com.startips.xmusic.ui.dialog.resolveSimpleQualityBadge(hiRes96))
    assertEquals("FLAC · 96 kHz · 16-bit", com.startips.xmusic.ui.dialog.resolveDetailedFormatSummary(hiRes96, null))

    val hqState = com.startips.xmusic.playback.PlaybackUiState(
      activeQuality = "320k",
      audioFormat = com.startips.xmusic.playback.AudioFormatSnapshot("MP3", "audio/mpeg", 44100, 0, 320000, 2),
    )
    assertEquals("HQ", com.startips.xmusic.ui.dialog.resolveSimpleQualityBadge(hqState))
    assertEquals("MP3 · 44.1 kHz · 320 kbps", com.startips.xmusic.ui.dialog.resolveDetailedFormatSummary(hqState, null))

    val sdState = com.startips.xmusic.playback.PlaybackUiState(
      activeQuality = "flac",
      audioFormat = com.startips.xmusic.playback.AudioFormatSnapshot("MP3", "audio/mpeg", 44100, 0, 128000, 2),
    )
    assertEquals("SD", com.startips.xmusic.ui.dialog.resolveSimpleQualityBadge(sdState))

    val fallbackHr = com.startips.xmusic.playback.PlaybackUiState(activeQuality = "flac24bit", audioFormat = null)
    assertEquals("HR", com.startips.xmusic.ui.dialog.resolveSimpleQualityBadge(fallbackHr))
  }

  @Test
  fun effectivePlaybackQualityDetectsFakeLosslessVbrAndLoadingFallback() {
    val fakeLossless = com.startips.xmusic.playback.PlaybackUiState(
      activeQuality = "flac",
      audioFormat = com.startips.xmusic.playback.AudioFormatSnapshot("MP3", "audio/mpeg", 44100, 0, 320000, 2),
    )
    val fakeRes = com.startips.xmusic.ui.dialog.resolveEffectivePlaybackQuality(fakeLossless, preferredQuality = "flac")
    assertEquals("HQ", fakeRes.badgeLabel)
    assertEquals(com.startips.xmusic.ui.dialog.AudioQualityTier.HQ, fakeRes.actualTier)
    assertEquals(com.startips.xmusic.ui.dialog.AudioQualityTier.SQ, fakeRes.preferredTier)
    assertTrue(fakeRes.isDowngradedFromPreferred)
    assertEquals(com.startips.xmusic.ui.dialog.QualityMismatchReason.FAKE_LOSSLESS, fakeRes.mismatchReason)

    val unheaderedVbr = com.startips.xmusic.playback.PlaybackUiState(
      activeQuality = "flac",
      audioFormat = com.startips.xmusic.playback.AudioFormatSnapshot("MP3", "audio/mpeg", 44100, 0, 0, 2),
    )
    val vbrRes = com.startips.xmusic.ui.dialog.resolveEffectivePlaybackQuality(unheaderedVbr, preferredQuality = "flac")
    assertEquals("HQ", vbrRes.badgeLabel)
    assertEquals(com.startips.xmusic.ui.dialog.AudioQualityTier.HQ, vbrRes.actualTier)
    assertEquals(com.startips.xmusic.ui.dialog.QualityMismatchReason.FAKE_LOSSLESS, vbrRes.mismatchReason)

    val loadingState = com.startips.xmusic.playback.PlaybackUiState(
      activeQuality = null,
      audioFormat = null,
    )
    val loadingRes = com.startips.xmusic.ui.dialog.resolveEffectivePlaybackQuality(loadingState, preferredQuality = "flac")
    assertEquals("SQ", loadingRes.badgeLabel)
    assertEquals(com.startips.xmusic.ui.dialog.AudioQualityTier.SQ, loadingRes.actualTier)
    assertEquals(com.startips.xmusic.ui.dialog.QualityMismatchReason.NONE, loadingRes.mismatchReason)
  }

  @Test
  fun completedAndCancelledDownloadTasksAreHiddenFromActiveSection() {
    val sample = MusicTrack(id = "wy_1", source = "wy", songId = "1", name = "Song", singer = "Artist", albumName = "")
    val tasks = listOf(
      com.startips.xmusic.data.download.DownloadTaskItem("t1", sample, "flac", com.startips.xmusic.data.download.DownloadStatus.COMPLETED, 1f),
      com.startips.xmusic.data.download.DownloadTaskItem("t2", sample, "flac", com.startips.xmusic.data.download.DownloadStatus.DOWNLOADING, 0.5f),
      com.startips.xmusic.data.download.DownloadTaskItem("t3", sample, "flac", com.startips.xmusic.data.download.DownloadStatus.QUEUED, 0f),
      com.startips.xmusic.data.download.DownloadTaskItem("t4", sample, "flac", com.startips.xmusic.data.download.DownloadStatus.FAILED, 0f, errorMessage = "err"),
      com.startips.xmusic.data.download.DownloadTaskItem("t5", sample, "flac", com.startips.xmusic.data.download.DownloadStatus.CANCELLED, 0f),
    )
    val visible = com.startips.xmusic.ui.screen.home.filterVisibleDownloadTasks(tasks)
    assertEquals(listOf("t2", "t3", "t4"), visible.map { it.taskId })
    assertTrue(
      com.startips.xmusic.ui.screen.home.filterVisibleDownloadTasks(
        listOf(com.startips.xmusic.data.download.DownloadTaskItem("t1", sample, "flac", com.startips.xmusic.data.download.DownloadStatus.COMPLETED, 1f)),
      ).isEmpty(),
    )
  }

  @Test
  fun nextQueueIndexComputationSupportsAllModesAndPlannedRandomPrefetch() {
    assertEquals(2, com.startips.xmusic.playback.PlaybackManager.computeNextQueueIndex(5, 1, com.startips.xmusic.playback.PlayMode.LIST_LOOP, fromTrackEnd = true))
    assertEquals(0, com.startips.xmusic.playback.PlaybackManager.computeNextQueueIndex(5, 4, com.startips.xmusic.playback.PlayMode.LIST_LOOP, fromTrackEnd = true))
    assertEquals(null, com.startips.xmusic.playback.PlaybackManager.computeNextQueueIndex(5, 4, com.startips.xmusic.playback.PlayMode.LIST, fromTrackEnd = true))
    assertEquals(0, com.startips.xmusic.playback.PlaybackManager.computeNextQueueIndex(5, 4, com.startips.xmusic.playback.PlayMode.LIST, fromTrackEnd = false))
    assertEquals(2, com.startips.xmusic.playback.PlaybackManager.computeNextQueueIndex(5, 2, com.startips.xmusic.playback.PlayMode.SINGLE_LOOP, fromTrackEnd = true))
    assertEquals(3, com.startips.xmusic.playback.PlaybackManager.computeNextQueueIndex(5, 2, com.startips.xmusic.playback.PlayMode.SINGLE_LOOP, fromTrackEnd = false))
    assertEquals(4, com.startips.xmusic.playback.PlaybackManager.computeNextQueueIndex(5, 1, com.startips.xmusic.playback.PlayMode.RANDOM, fromTrackEnd = true, plannedRandomIndex = 4))
  }

  @Test
  fun playLaterQueuePreservesFifoAndOverridesAllPlayModes() {
    fun track(id: String) = com.startips.xmusic.data.musicsdk.common.MusicTrack(
      id = id,
      source = "wy",
      songId = id,
      name = "Track $id",
      singer = "Artist",
      albumName = "Album",
      interval = "03:00",
      durationSec = 180.0,
    )

    val mainQueue = listOf(track("q0"), track("q1"), track("q2"), track("q3"))
    val later1 = track("l1")
    val later2 = track("l2")

    var laterQueue = emptyList<com.startips.xmusic.data.musicsdk.common.MusicTrack>()
    laterQueue = com.startips.xmusic.playback.PlaybackManager.appendPlayLaterTrack(laterQueue, later1)
    laterQueue = com.startips.xmusic.playback.PlaybackManager.appendPlayLaterTrack(laterQueue, later2)
    laterQueue = com.startips.xmusic.playback.PlaybackManager.appendPlayLaterTrack(laterQueue, later1)
    assertEquals(listOf("l1", "l2"), laterQueue.map { it.id })

    for (mode in com.startips.xmusic.playback.PlayMode.entries) {
      for (fromEnd in listOf(true, false)) {
        val res = com.startips.xmusic.playback.PlaybackManager.resolveNextTrack(
          queue = mainQueue,
          currentIndex = 1,
          currentTrack = mainQueue[1],
          isPlayingPlayLater = false,
          playLaterQueue = laterQueue,
          playMode = mode,
          fromTrackEnd = fromEnd,
          plannedRandomIndex = 3,
        )!!
        assertEquals("l1", res.track.id)
        assertEquals(1, res.nextQueueIndex)
        assertEquals(listOf("l2"), res.nextPlayLaterQueue.map { it.id })
        assertTrue(res.fromPlayLater)
      }
    }

    val afterLater = com.startips.xmusic.playback.PlaybackManager.resolveNextTrack(
      queue = mainQueue,
      currentIndex = 1,
      currentTrack = later2,
      isPlayingPlayLater = true,
      playLaterQueue = emptyList(),
      playMode = com.startips.xmusic.playback.PlayMode.LIST_LOOP,
      fromTrackEnd = true,
    )!!
    assertEquals("q2", afterLater.track.id)
    assertEquals(2, afterLater.nextQueueIndex)
    assertFalse(afterLater.fromPlayLater)

    val singleLoopLater = com.startips.xmusic.playback.PlaybackManager.resolveNextTrack(
      queue = mainQueue,
      currentIndex = 1,
      currentTrack = later2,
      isPlayingPlayLater = true,
      playLaterQueue = emptyList(),
      playMode = com.startips.xmusic.playback.PlayMode.SINGLE_LOOP,
      fromTrackEnd = true,
    )!!
    assertEquals("l2", singleLoopLater.track.id)
    assertEquals(1, singleLoopLater.nextQueueIndex)
    assertTrue(singleLoopLater.fromPlayLater)
  }

  @Test
  fun autoSkipDecisionHandlesAllModesLimitsAndApiReadiness() {
    fun track(id: String, source: String = "wy") = com.startips.xmusic.data.musicsdk.common.MusicTrack(
      id = id,
      source = source,
      songId = id,
      name = "Track $id",
      singer = "Artist",
      albumName = "Album",
      interval = "03:00",
      durationSec = 180.0,
    )

    val q = listOf(track("q0"), track("q1"), track("q2"))

    // 1. Online track blocked when custom source API is not ready
    val apiNotReady = com.startips.xmusic.playback.PlaybackManager.resolveAutoSkipDecision(
      queue = q,
      currentIndex = 0,
      currentTrack = q[0],
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = com.startips.xmusic.playback.PlayMode.LIST_LOOP,
      consecutiveAutoSkips = 0,
      failedTrackIds = setOf("q0"),
      isLocalTrack = false,
      isUserApiReadyWithMusicUrl = false,
    )
    assertEquals(null, apiNotReady.next)
    assertEquals(com.startips.xmusic.playback.PlaybackManager.Companion.AutoSkipStopReason.API_NOT_READY, apiNotReady.stopReason)

    // 2. Local track still auto-skips even when online custom source API is not ready
    val localSkip = com.startips.xmusic.playback.PlaybackManager.resolveAutoSkipDecision(
      queue = listOf(track("l0", "local"), track("l1", "local")),
      currentIndex = 0,
      currentTrack = track("l0", "local"),
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = com.startips.xmusic.playback.PlayMode.LIST_LOOP,
      consecutiveAutoSkips = 0,
      failedTrackIds = setOf("l0"),
      isLocalTrack = true,
      isUserApiReadyWithMusicUrl = false,
    )
    assertEquals("l1", localSkip.next?.track?.id)
    assertEquals(1, localSkip.next?.nextQueueIndex)

    // 3. LIST_LOOP skips failed tracks and stops with ALL_CANDIDATES_FAILED once entire queue failed
    val loopSkip = com.startips.xmusic.playback.PlaybackManager.resolveAutoSkipDecision(
      queue = q,
      currentIndex = 0,
      currentTrack = q[0],
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = com.startips.xmusic.playback.PlayMode.LIST_LOOP,
      consecutiveAutoSkips = 1,
      failedTrackIds = setOf("q0", "q1"),
      isLocalTrack = false,
      isUserApiReadyWithMusicUrl = true,
    )
    assertEquals("q2", loopSkip.next?.track?.id)
    assertEquals(2, loopSkip.next?.nextQueueIndex)

    val loopAllFailed = com.startips.xmusic.playback.PlaybackManager.resolveAutoSkipDecision(
      queue = q,
      currentIndex = 2,
      currentTrack = q[2],
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = com.startips.xmusic.playback.PlayMode.LIST_LOOP,
      consecutiveAutoSkips = 2,
      failedTrackIds = setOf("q0", "q1", "q2"),
      isLocalTrack = false,
      isUserApiReadyWithMusicUrl = true,
    )
    assertEquals(null, loopAllFailed.next)
    assertEquals(com.startips.xmusic.playback.PlaybackManager.Companion.AutoSkipStopReason.ALL_CANDIDATES_FAILED, loopAllFailed.stopReason)

    // 4. LIST mode stops at end of queue without wrapping to index 0
    val listEnd = com.startips.xmusic.playback.PlaybackManager.resolveAutoSkipDecision(
      queue = q,
      currentIndex = 2,
      currentTrack = q[2],
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = com.startips.xmusic.playback.PlayMode.LIST,
      consecutiveAutoSkips = 0,
      failedTrackIds = setOf("q2"),
      isLocalTrack = false,
      isUserApiReadyWithMusicUrl = true,
    )
    assertEquals(null, listEnd.next)
    assertEquals(com.startips.xmusic.playback.PlaybackManager.Companion.AutoSkipStopReason.NO_NEXT_TRACK, listEnd.stopReason)

    // 5. SINGLE_LOOP advances in multi-track queue and stops on 1-track queue
    val singleLoopMulti = com.startips.xmusic.playback.PlaybackManager.resolveAutoSkipDecision(
      queue = q,
      currentIndex = 1,
      currentTrack = q[1],
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = com.startips.xmusic.playback.PlayMode.SINGLE_LOOP,
      consecutiveAutoSkips = 0,
      failedTrackIds = setOf("q1"),
      isLocalTrack = false,
      isUserApiReadyWithMusicUrl = true,
    )
    assertEquals("q2", singleLoopMulti.next?.track?.id)

    val singleLoopOne = com.startips.xmusic.playback.PlaybackManager.resolveAutoSkipDecision(
      queue = listOf(q[0]),
      currentIndex = 0,
      currentTrack = q[0],
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = com.startips.xmusic.playback.PlayMode.SINGLE_LOOP,
      consecutiveAutoSkips = 0,
      failedTrackIds = setOf("q0"),
      isLocalTrack = false,
      isUserApiReadyWithMusicUrl = true,
    )
    assertEquals(null, singleLoopOne.next)
    assertEquals(com.startips.xmusic.playback.PlaybackManager.Companion.AutoSkipStopReason.NO_NEXT_TRACK, singleLoopOne.stopReason)

    // 6. RANDOM avoids already-failed tracks and stops when none remain
    val randomSkip = com.startips.xmusic.playback.PlaybackManager.resolveAutoSkipDecision(
      queue = q,
      currentIndex = 0,
      currentTrack = q[0],
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = com.startips.xmusic.playback.PlayMode.RANDOM,
      consecutiveAutoSkips = 1,
      failedTrackIds = setOf("q0", "q1"),
      isLocalTrack = false,
      isUserApiReadyWithMusicUrl = true,
      randomSelector = { it.first() },
    )
    assertEquals("q2", randomSkip.next?.track?.id)
    assertEquals(2, randomSkip.next?.nextQueueIndex)

    val randomExhausted = com.startips.xmusic.playback.PlaybackManager.resolveAutoSkipDecision(
      queue = q,
      currentIndex = 2,
      currentTrack = q[2],
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = com.startips.xmusic.playback.PlayMode.RANDOM,
      consecutiveAutoSkips = 2,
      failedTrackIds = setOf("q0", "q1", "q2"),
      isLocalTrack = false,
      isUserApiReadyWithMusicUrl = true,
      randomSelector = { it.first() },
    )
    assertEquals(null, randomExhausted.next)
    assertEquals(com.startips.xmusic.playback.PlaybackManager.Companion.AutoSkipStopReason.ALL_CANDIDATES_FAILED, randomExhausted.stopReason)

    // 7. playLaterQueue takes priority, skipping already-failed play-later items
    val later1 = track("p1")
    val later2 = track("p2")
    val laterPriority = com.startips.xmusic.playback.PlaybackManager.resolveAutoSkipDecision(
      queue = q,
      currentIndex = 0,
      currentTrack = q[0],
      isPlayingPlayLater = false,
      playLaterQueue = listOf(later1, later2),
      playMode = com.startips.xmusic.playback.PlayMode.LIST_LOOP,
      consecutiveAutoSkips = 0,
      failedTrackIds = setOf("q0", "p1"),
      isLocalTrack = false,
      isUserApiReadyWithMusicUrl = true,
    )
    assertEquals("p2", laterPriority.next?.track?.id)
    assertTrue(laterPriority.next?.fromPlayLater == true)
    assertTrue(laterPriority.next?.nextPlayLaterQueue?.isEmpty() == true)

    // 8. REACHED_LIMIT stops when consecutiveAutoSkips hits max
    val limitHit = com.startips.xmusic.playback.PlaybackManager.resolveAutoSkipDecision(
      queue = q,
      currentIndex = 0,
      currentTrack = q[0],
      isPlayingPlayLater = false,
      playLaterQueue = emptyList(),
      playMode = com.startips.xmusic.playback.PlayMode.LIST_LOOP,
      consecutiveAutoSkips = com.startips.xmusic.playback.PlaybackManager.MAX_CONSECUTIVE_AUTO_SKIPS,
      failedTrackIds = setOf("q0"),
      isLocalTrack = false,
      isUserApiReadyWithMusicUrl = true,
    )
    assertEquals(null, limitHit.next)
    assertEquals(com.startips.xmusic.playback.PlaybackManager.Companion.AutoSkipStopReason.REACHED_LIMIT, limitHit.stopReason)
  }

  @Test
  fun playSessionSerializationRoundTripsPlayLaterQueueAndRemainsBackwardCompatible() {
    fun track(id: String) = com.startips.xmusic.data.musicsdk.common.MusicTrack(
      id = id,
      source = "wy",
      songId = id,
      name = "Track $id",
      singer = "Artist",
      albumName = "Album",
      interval = "03:00",
      durationSec = 180.0,
    )

    val mainQueue = listOf(track("q0"), track("q1"), track("q2"))
    val laterQueue = listOf(track("l1"), track("l2"))
    val activeLater = track("l0")
    val session = com.startips.xmusic.playback.PlaybackManager.Companion.SavedPlaySession(
      queue = mainQueue,
      currentIndex = 1,
      playMode = com.startips.xmusic.playback.PlayMode.RANDOM,
      positionSec = 42.0,
      durationSec = 180.0,
      activeQuality = "320k",
      resolvedSource = "wy",
      playLaterQueue = laterQueue,
      playingPlayLaterTrack = activeLater,
    )
    val raw = com.startips.xmusic.playback.PlaybackManager.serializePlaySession(session)
    val parsed = com.startips.xmusic.playback.PlaybackManager.parsePlaySession(raw)!!
    assertEquals(listOf("l1", "l2"), parsed.playLaterQueue.map { it.id })
    assertEquals("l0", parsed.playingPlayLaterTrack?.id)
    assertEquals(1, parsed.currentIndex)

    val legacySession = com.startips.xmusic.playback.PlaybackManager.Companion.SavedPlaySession(
      queue = mainQueue,
      currentIndex = 2,
      playMode = com.startips.xmusic.playback.PlayMode.LIST_LOOP,
      positionSec = 10.0,
      durationSec = 180.0,
      activeQuality = null,
      resolvedSource = null,
    )
    val legacyRaw = com.startips.xmusic.playback.PlaybackManager.serializePlaySession(legacySession)
    val legacyParsed = com.startips.xmusic.playback.PlaybackManager.parsePlaySession(legacyRaw)!!
    assertTrue(legacyParsed.playLaterQueue.isEmpty())
    assertEquals(null, legacyParsed.playingPlayLaterTrack)
  }

  @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
  @Test
  fun bottomSheetFlingGuardBlocksInertialBoundaryLeakWhilePreservingDragDismiss() = kotlinx.coroutines.runBlocking {
    val pulledScrolls = mutableListOf<Float>()
    val absorbedFlings = mutableListOf<Float>()
    var stretched = false
    val fakeOverscroll = object : androidx.compose.foundation.OverscrollEffect {
      override val isInProgress: Boolean get() = stretched
      override fun applyToScroll(
        delta: androidx.compose.ui.geometry.Offset,
        source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
        performScroll: (androidx.compose.ui.geometry.Offset) -> androidx.compose.ui.geometry.Offset,
      ): androidx.compose.ui.geometry.Offset {
        val destretch = if (stretched && delta.y > 0f) {
          val consumed = delta.y.coerceAtMost(30f)
          if (consumed >= 30f) stretched = false
          androidx.compose.ui.geometry.Offset(0f, consumed)
        } else {
          androidx.compose.ui.geometry.Offset.Zero
        }
        val remaining = delta - destretch
        val consumedByChild = performScroll(remaining)
        val left = remaining - consumedByChild
        if (left.y != 0f) {
          pulledScrolls.add(left.y)
          stretched = true
        }
        return destretch + consumedByChild
      }

      override suspend fun applyToFling(
        velocity: androidx.compose.ui.unit.Velocity,
        performFling: suspend (androidx.compose.ui.unit.Velocity) -> androidx.compose.ui.unit.Velocity,
      ) {
        val consumedByChild = performFling(velocity)
        val left = velocity - consumedByChild
        absorbedFlings.add(left.y)
        stretched = false
      }
    }
    val guard = com.startips.xmusic.ui.components.m3e.BottomSheetFlingGuardNestedScrollConnection(fakeOverscroll)

    // 1. Inertial fling back to top: forwarded to overscrollEffect.applyToFling AND blocked from ModalBottomSheet
    assertEquals(
      androidx.compose.ui.geometry.Offset.Zero,
      guard.onPostScroll(
        consumed = androidx.compose.ui.geometry.Offset(0f, 120f),
        available = androidx.compose.ui.geometry.Offset.Zero,
        source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
      ),
    )
    assertEquals(
      androidx.compose.ui.geometry.Offset.Zero,
      guard.onPostScroll(
        consumed = androidx.compose.ui.geometry.Offset(0f, 40f),
        available = androidx.compose.ui.geometry.Offset(0f, 80f),
        source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.SideEffect,
      ),
    )
    assertEquals(
      androidx.compose.ui.unit.Velocity(0f, 2500f),
      guard.onPostFling(
        consumed = androidx.compose.ui.unit.Velocity(0f, 1500f),
        available = androidx.compose.ui.unit.Velocity(0f, 2500f),
      ),
    )
    assertEquals(listOf(2500f), absorbedFlings)

    // 2. Bottom upward drag overscroll pulls overscrollEffect, reverse drag destretches in onPreScroll without opposite pull
    assertEquals(
      androidx.compose.ui.geometry.Offset(0f, -100f),
      guard.onPostScroll(
        consumed = androidx.compose.ui.geometry.Offset.Zero,
        available = androidx.compose.ui.geometry.Offset(0f, -100f),
        source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
      ),
    )
    assertEquals(listOf(-100f), pulledScrolls)
    assertTrue(stretched)
    assertEquals(
      androidx.compose.ui.geometry.Offset(0f, 30f),
      guard.onPreScroll(
        available = androidx.compose.ui.geometry.Offset(0f, 40f),
        source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
      ),
    )
    // No extra pull should occur during destretch
    assertEquals(listOf(-100f), pulledScrolls)

    // 3. Held bottom stretch released with zero velocity still triggers applyToFling release
    guard.onPostScroll(
      consumed = androidx.compose.ui.geometry.Offset.Zero,
      available = androidx.compose.ui.geometry.Offset(0f, -50f),
      source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
    )
    assertTrue(stretched)
    assertEquals(
      androidx.compose.ui.unit.Velocity.Zero,
      guard.onPostFling(
        consumed = androidx.compose.ui.unit.Velocity.Zero,
        available = androidx.compose.ui.unit.Velocity.Zero,
      ),
    )
    assertFalse(stretched)
    assertEquals(listOf(2500f, 0f), absorbedFlings)

    // 4. Intentional downward drag at top bypasses overscrollEffect and passes through to ModalBottomSheet
    val flingsBefore = absorbedFlings.size
    val pullsBefore = pulledScrolls.size
    assertEquals(
      androidx.compose.ui.geometry.Offset.Zero,
      guard.onPostScroll(
        consumed = androidx.compose.ui.geometry.Offset.Zero,
        available = androidx.compose.ui.geometry.Offset(0f, 60f),
        source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
      ),
    )
    assertEquals(
      androidx.compose.ui.unit.Velocity.Zero,
      guard.onPostFling(
        consumed = androidx.compose.ui.unit.Velocity.Zero,
        available = androidx.compose.ui.unit.Velocity(0f, 1200f),
      ),
    )
    assertEquals(pullsBefore, pulledScrolls.size)
    assertEquals(flingsBefore, absorbedFlings.size)

    // 5. Dragged down slightly then scrolled list back down resets drag state
    assertEquals(
      androidx.compose.ui.geometry.Offset.Zero,
      guard.onPostScroll(
        consumed = androidx.compose.ui.geometry.Offset.Zero,
        available = androidx.compose.ui.geometry.Offset(0f, 30f),
        source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
      ),
    )
    assertEquals(
      androidx.compose.ui.geometry.Offset.Zero,
      guard.onPostScroll(
        consumed = androidx.compose.ui.geometry.Offset(0f, -50f),
        available = androidx.compose.ui.geometry.Offset.Zero,
        source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
      ),
    )
    assertEquals(
      androidx.compose.ui.unit.Velocity(0f, 600f),
      guard.onPostFling(
        consumed = androidx.compose.ui.unit.Velocity(0f, -500f),
        available = androidx.compose.ui.unit.Velocity(0f, 600f),
      ),
    )
    assertEquals(listOf(2500f, 0f, 600f), absorbedFlings)

    // 6. Dragged down slightly then upward overscroll at bottom resets drag state
    guard.onPostScroll(
      consumed = androidx.compose.ui.geometry.Offset.Zero,
      available = androidx.compose.ui.geometry.Offset(0f, 20f),
      source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
    )
    assertEquals(
      androidx.compose.ui.geometry.Offset(0f, -40f),
      guard.onPostScroll(
        consumed = androidx.compose.ui.geometry.Offset.Zero,
        available = androidx.compose.ui.geometry.Offset(0f, -40f),
        source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
      ),
    )
    assertEquals(
      androidx.compose.ui.unit.Velocity(0f, 300f),
      guard.onPostFling(
        consumed = androidx.compose.ui.unit.Velocity.Zero,
        available = androidx.compose.ui.unit.Velocity(0f, 300f),
      ),
    )

    // 7. Sheet outer gestures stay disabled during initial Hidden -> Expanded opening animation
    assertFalse(
      com.startips.xmusic.ui.components.m3e.shouldEnableSheetGestures(
        currentValue = androidx.compose.material3.SheetValue.Hidden,
        hasExpandedOnce = false,
      ),
    )
    assertTrue(
      com.startips.xmusic.ui.components.m3e.shouldEnableSheetGestures(
        currentValue = androidx.compose.material3.SheetValue.Expanded,
        hasExpandedOnce = false,
      ),
    )
    assertTrue(
      com.startips.xmusic.ui.components.m3e.shouldEnableSheetGestures(
        currentValue = androidx.compose.material3.SheetValue.Hidden,
        hasExpandedOnce = true,
      ),
    )
    assertFalse(
      com.startips.xmusic.ui.components.m3e.shouldEnableSheetGestures(
        currentValue = androidx.compose.material3.SheetValue.Expanded,
        hasExpandedOnce = true,
        requestedEnabled = false,
      ),
    )
  }

  @Test
  fun computeReorderedUserPlaylistsAndFetchOnlinePlaylistTracksWorkCorrectly() = kotlinx.coroutines.runBlocking {
    val a = com.startips.xmusic.data.storage.UserPlaylistInfo("u1", "A")
    val b = com.startips.xmusic.data.storage.UserPlaylistInfo("u2", "B")
    val c = com.startips.xmusic.data.storage.UserPlaylistInfo("u3", "C")
    val current = listOf(a, b, c)

    // Normal reorder
    assertEquals(
      listOf("u3", "u1", "u2"),
      PlaylistRepository.computeReorderedUserPlaylists(current, listOf("u3", "u1", "u2")).map { it.id },
    )
    // Unknown/builtin IDs ignored & missing items preserved at end
    assertEquals(
      listOf("u2", "u1", "u3"),
      PlaylistRepository.computeReorderedUserPlaylists(current, listOf("love", "u2", "unknown", "u2")).map { it.id },
    )

    fun mkTrack(i: Int) = MusicTrack("wy_$i", "wy", "$i", "Song $i", "Singer", albumName = "")

    // Multi-page pagination with dedup and total stop
    var calls = 0
    val multi = com.startips.xmusic.data.storage.fetchOnlinePlaylistTracks(
      fetchPage = { page ->
        calls++
        when (page) {
          1 -> com.startips.xmusic.data.musicsdk.common.SongListDetailResult(
            list = listOf(mkTrack(1), mkTrack(2)),
            page = 1,
            limit = 2,
            total = 3,
            source = "wy",
            info = com.startips.xmusic.data.musicsdk.common.SongListDetailInfo("P", null, null, "", null),
          )
          else -> com.startips.xmusic.data.musicsdk.common.SongListDetailResult(
            list = listOf(mkTrack(2), mkTrack(3)),
            page = 2,
            limit = 2,
            total = 3,
            source = "wy",
            info = com.startips.xmusic.data.musicsdk.common.SongListDetailInfo("P", null, null, "", null),
          )
        }
      },
    )
    assertEquals(2, calls)
    assertEquals(listOf("wy_1", "wy_2", "wy_3"), multi.map { it.id })

    // Non-paginated SDK (returns page == 1 with identical items) terminates cleanly
    var singleCalls = 0
    val single = com.startips.xmusic.data.storage.fetchOnlinePlaylistTracks(
      fetchPage = {
        singleCalls++
        com.startips.xmusic.data.musicsdk.common.SongListDetailResult(
          list = listOf(mkTrack(10), mkTrack(11)),
          page = 1,
          limit = 2,
          total = 100,
          source = "tx",
          info = com.startips.xmusic.data.musicsdk.common.SongListDetailInfo("TX", null, null, "", null),
        )
      },
    )
    assertEquals(2, singleCalls)
    assertEquals(listOf("wy_10", "wy_11"), single.map { it.id })

    // PlaylistRepository.computeReorderedTracks
    val t1 = mkTrack(1)
    val t2 = mkTrack(2)
    val t3 = mkTrack(3)
    assertEquals(
      listOf("wy_3", "wy_1", "wy_2"),
      PlaylistRepository.computeReorderedTracks(listOf(t1, t2, t3), listOf("wy_3", "wy_1", "wy_2")).map { it.id },
    )
    assertEquals(
      listOf("wy_2", "wy_1", "wy_3"),
      PlaylistRepository.computeReorderedTracks(listOf(t1, t2, t3), listOf("wy_2", "unknown", "wy_2")).map { it.id },
    )
  }

  @Test
  fun browseSelectionsCustomOrdersAndStatsTop20CapWorkCorrectly() {
    val custom = SettingsRepository.parseSettingsJson(null).copy(
      searchSource = "tx",
      searchMode = "songlist",
      songListSource = "kw",
      songListTagBySource = mapOf("kw" to "tag_pop", "wy" to "tag_cn"),
      leaderboardSource = "kg",
      leaderboardIdBySource = mapOf("kg" to "kg__8888"),
      sourceOrder = listOf("tx", "all", "kw", "wy", "mg", "kg"),
      songListTagOrderBySource = mapOf("kw" to listOf("t2", "t1")),
      builtinTileOrder = listOf("download", SettingsRepository.TILE_ID_STATS, "love", SettingsRepository.TILE_ID_RADIO, "local", "default"),
    )
    val json = SettingsRepository.mergeSettingsJson(null, custom)
    val parsed = SettingsRepository.parseSettingsJson(json)
    assertEquals("tx", parsed.searchSource)
    assertEquals("songlist", parsed.searchMode)
    assertEquals("kw", parsed.songListSource)
    assertEquals(mapOf("kw" to "tag_pop", "wy" to "tag_cn"), parsed.songListTagBySource)
    assertEquals("kg", parsed.leaderboardSource)
    assertEquals(mapOf("kg" to "kg__8888"), parsed.leaderboardIdBySource)
    assertEquals(listOf("tx", "all", "kw", "wy", "mg", "kg"), parsed.sourceOrder)
    assertEquals(mapOf("kw" to listOf("t2", "t1")), parsed.songListTagOrderBySource)
    assertEquals(
      listOf("download", SettingsRepository.TILE_ID_STATS, "love", SettingsRepository.TILE_ID_RADIO, "local", "default"),
      parsed.builtinTileOrder,
    )
    // Legacy 4-tile saved order upgrades by prepending radio + stats ahead of existing tiles
    assertEquals(
      listOf(SettingsRepository.TILE_ID_RADIO, SettingsRepository.TILE_ID_STATS, "download", "love", "local", "default"),
      SettingsRepository.normalizeBuiltinTileOrder(listOf("download", "love", "local", "default")),
    )

    // Normalization & mergePlatformSourceOrder preserve "all" slot
    assertEquals(
      listOf("wy", "all", "tx", "kw", "kg", "mg"),
      SettingsRepository.mergePlatformSourceOrder(
        listOf("tx", "all", "wy", "kw", "kg", "mg"),
        listOf("wy", "tx", "kw", "kg", "mg"),
      ),
    )
    assertEquals(
      SettingsRepository.DEFAULT_BUILTIN_TILE_ORDER,
      SettingsRepository.normalizeBuiltinTileOrder(listOf("bogus")),
    )
    val tags = listOf(
      com.startips.xmusic.data.musicsdk.common.SongListTag("t1", "A", "", "", "wy"),
      com.startips.xmusic.data.musicsdk.common.SongListTag("t2", "B", "", "", "wy"),
      com.startips.xmusic.data.musicsdk.common.SongListTag("t3", "C", "", "", "wy"),
    )
    assertEquals(
      listOf("t3", "t1", "t2"),
      SettingsRepository.applyTagOrder(tags, listOf("t3", "t1", "missing")).map { it.id },
    )

    // ListeningStatsRepository.buildSnapshot caps topTracks at 20
    val raw = ListeningStatsRepository.Companion.RawStatsData(totalPlays = 100, totalSeconds = 10_000L)
    for (i in 1..30) {
      raw.tracks["wy_$i"] = com.startips.xmusic.data.stats.StatTrackEntry(
        id = "wy_$i",
        name = "Song $i",
        singer = "Artist",
        source = "wy",
        img = null,
        playCount = i,
        totalSeconds = i * 100L,
        lastPlayedAt = i.toLong(),
      )
    }
    val snap = ListeningStatsRepository.buildSnapshot(raw)
    assertEquals(20, snap.topTracks.size)
    assertEquals("wy_30", snap.topTracks.first().id)
    assertEquals("wy_11", snap.topTracks.last().id)
  }

  @Test
  fun pullUpLoadMoreElasticMathNestedScrollAndDetailPaginationWorkCorrectly() = kotlinx.coroutines.runBlocking {
    // 1. Elastic pull damping curve
    assertEquals(0f, com.startips.xmusic.ui.components.m3e.computeElasticPullOffset(-10f, 84f))
    assertEquals(0f, com.startips.xmusic.ui.components.m3e.computeElasticPullOffset(0f, 84f))
    val p40 = com.startips.xmusic.ui.components.m3e.computeElasticPullOffset(40f, 84f)
    val p82 = com.startips.xmusic.ui.components.m3e.computeElasticPullOffset(82f, 84f)
    val p200 = com.startips.xmusic.ui.components.m3e.computeElasticPullOffset(200f, 84f)
    assertTrue("Expected strictly monotonic curve: $p40 < $p82 < $p200", p40 > 0f && p40 < p82 && p82 < p200)
    assertTrue("Expected trigger crossed around 82px: $p82", p82 >= 48f)
    assertTrue("Expected asymptotic ceiling < maxPullPx: $p200", p200 < 84f)

    // 2. Detail pagination hasMore + mergeUniqueTracks
    assertTrue(
      com.startips.xmusic.data.storage.BrowseCacheRepository.computeDetailHasMore(
        loadedPage = 1,
        limit = 100,
        total = 250,
        mergedCount = 100,
        lastPageCount = 100,
        addedCount = 100,
      ),
    )
    assertFalse(
      com.startips.xmusic.data.storage.BrowseCacheRepository.computeDetailHasMore(
        loadedPage = 3,
        limit = 100,
        total = 250,
        mergedCount = 250,
        lastPageCount = 50,
        addedCount = 50,
      ),
    )
    // TX single-page mismatch (total=105, limit=10000, returned 100) must NOT show hasMore
    assertFalse(
      com.startips.xmusic.data.storage.BrowseCacheRepository.computeDetailHasMore(
        loadedPage = 1,
        limit = 10000,
        total = 105,
        mergedCount = 100,
        lastPageCount = 100,
        addedCount = 100,
      ),
    )
    // Duplicate page-2 loop guard (addedCount == 0) must return false
    assertFalse(
      com.startips.xmusic.data.storage.BrowseCacheRepository.computeDetailHasMore(
        loadedPage = 2,
        limit = 100,
        total = 300,
        mergedCount = 100,
        lastPageCount = 100,
        addedCount = 0,
      ),
    )
    fun mkTrack(id: Int) = com.startips.xmusic.data.musicsdk.common.MusicTrack(
      id = "kw_$id",
      source = "kw",
      songId = "$id",
      name = "Track $id",
      singer = "Artist",
      albumName = "Album",
    )
    val (merged, added) = com.startips.xmusic.data.storage.BrowseCacheRepository.mergeUniqueTracks(
      listOf(mkTrack(1), mkTrack(2)),
      listOf(mkTrack(2), mkTrack(3), mkTrack(4)),
    )
    assertEquals(2, added)
    assertEquals(listOf("kw_1", "kw_2", "kw_3", "kw_4"), merged.map { it.id })

    // 3. PullUpLoadMoreState nested scroll behavior
    var loadMoreCalls = 0
    var thresholdHaptics = 0
    val state = com.startips.xmusic.ui.components.m3e.PullUpLoadMoreState(
      triggerThresholdPx = 48f,
      maxPullPx = 84f,
      scope = this,
      onLoadMore = { loadMoreCalls++ },
      onThresholdCrossed = { thresholdHaptics++ },
      reducedMotion = true,
    )
    state.syncParams(
      hasMore = true,
      isLoadingMore = false,
      loadMoreError = null,
      hasItems = true,
      enabled = true,
      reducedMotion = true,
      onLoadMore = { loadMoreCalls++ },
      onThresholdCrossed = { thresholdHaptics++ },
    )
    val conn = state.nestedScrollConnection

    // Inertial fling (SideEffect) at bottom must be ignored
    val sideEffectConsumed = conn.onPostScroll(
      consumed = androidx.compose.ui.geometry.Offset.Zero,
      available = androidx.compose.ui.geometry.Offset(0f, -120f),
      source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.SideEffect,
    )
    assertEquals(0f, sideEffectConsumed.y)
    assertEquals(0f, state.rawPullPx)

    // UserInput upward drag below threshold -> release must NOT trigger loadMore
    val subConsumed = conn.onPostScroll(
      consumed = androidx.compose.ui.geometry.Offset.Zero,
      available = androidx.compose.ui.geometry.Offset(0f, -40f),
      source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
    )
    assertEquals(-40f, subConsumed.y)
    assertFalse(state.isReadyToLoad)
    conn.onPreFling(androidx.compose.ui.unit.Velocity(0f, -200f))
    assertEquals(0, loadMoreCalls)
    assertEquals(0f, state.rawPullPx)

    // UserInput upward drag past threshold -> haptic once, unwind partially, re-cross, release triggers loadMore once
    conn.onPostScroll(
      consumed = androidx.compose.ui.geometry.Offset.Zero,
      available = androidx.compose.ui.geometry.Offset(0f, -100f),
      source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
    )
    assertTrue(state.isReadyToLoad)
    assertEquals(1, thresholdHaptics)

    // Dragging down while pulled up unwinds rawPullPx in onPreScroll
    val unwindConsumed = conn.onPreScroll(
      available = androidx.compose.ui.geometry.Offset(0f, 30f),
      source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
    )
    assertEquals(30f, unwindConsumed.y)
    assertEquals(70f, state.rawPullPx)
    assertFalse(state.isReadyToLoad)

    // Pull up again past threshold
    conn.onPreScroll(
      available = androidx.compose.ui.geometry.Offset(0f, -30f),
      source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
    )
    assertTrue(state.isReadyToLoad)
    assertEquals(2, thresholdHaptics)

    // Release triggers onLoadMore once and resets rawPullPx
    conn.onPreFling(androidx.compose.ui.unit.Velocity(0f, -50f))
    assertEquals(1, loadMoreCalls)
    assertEquals(0f, state.rawPullPx)

    // When !hasMore and no error, upward drag passes through (0f consumed)
    state.syncParams(
      hasMore = false,
      isLoadingMore = false,
      loadMoreError = null,
      hasItems = true,
      enabled = true,
      reducedMotion = true,
      onLoadMore = { loadMoreCalls++ },
      onThresholdCrossed = { thresholdHaptics++ },
    )
    val passThrough = conn.onPostScroll(
      consumed = androidx.compose.ui.geometry.Offset.Zero,
      available = androidx.compose.ui.geometry.Offset(0f, -100f),
      source = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput,
    )
    assertEquals(0f, passThrough.y)
    assertEquals(0f, state.rawPullPx)
  }

  @Test
  fun posterShareHelperSanitizeFilePrefixHandlesEdgeCases() {
    assertEquals(
      "xmusic_poster",
      com.startips.xmusic.core.util.PosterShareHelper.sanitizeFilePrefix(null),
    )
    assertEquals(
      "xmusic_poster",
      com.startips.xmusic.core.util.PosterShareHelper.sanitizeFilePrefix("   "),
    )
    assertEquals(
      "xmusic_stats_poster",
      com.startips.xmusic.core.util.PosterShareHelper.sanitizeFilePrefix("xmusic_stats_poster"),
    )
    assertEquals(
      "音乐足迹_2026",
      com.startips.xmusic.core.util.PosterShareHelper.sanitizeFilePrefix("音乐足迹 2026"),
    )
    assertEquals(
      "foo_bar",
      com.startips.xmusic.core.util.PosterShareHelper.sanitizeFilePrefix("../foo/bar"),
    )
    assertEquals(
      "fallback_name",
      com.startips.xmusic.core.util.PosterShareHelper.sanitizeFilePrefix("///...", fallback = "fallback_name"),
    )
  }
}
