package com.startips.xmusic

import com.startips.xmusic.data.musicsdk.CrossSourceMatcher
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.QualityInfo
import com.startips.xmusic.data.musicsdk.common.SearchMusicResult
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class MultiSourceSdkUnitTest {

  @Test
  fun txQrcDecryptAndParseViaRustWasmMatchesGoldenVector() = runBlocking {
    val encryptedHex =
      "ee7befb746f93831d42dcdf2e21f0d5d977de00c85449a7c535da3bcf1beb3ca91fe72157998641abcf00bce10c8bd4f" +
        "6b2f30d384979180743ad35551865cc72c37efedd68e117ec4cd2eb72f0a8008a7061dca38ac630c"

    val (registry, mock) = MockNativeHttpClient.registryFor { req ->
      MockNativeHttpClient.jsonOk(
        req.url,
        """
        {
          "code": 0,
          "req": {
            "code": 0,
            "data": {
              "lyric": "$encryptedHex",
              "trans": "",
              "roma": ""
            }
          }
        }
        """.trimIndent(),
      )
    }

    val txTrack = MusicTrack(
      id = "tx_00123",
      songId = "00123",
      source = "tx",
      name = "Hello",
      singer = "World",
      albumName = "Alb",
      txSongId = "12345",
    )
    val parsed = registry.tx.getLyric(txTrack)
    assertTrue(mock.requests.isNotEmpty())
    assertEquals("[00:00.000]Hello world", parsed.lyric)
    assertEquals("[00:00.000]<0,500>Hello<500,500> world", parsed.lxlyric)
  }

  @Test
  fun kwAndKgAndMgLyricsDecodeViaRustWasm() = runBlocking {
    val rawLrcx = Base64.getDecoder().decode("dHA9Y29udGVudA0KDQp4nPPMCQsLy8lJDXTNCfN3DvR1LPcMDwrLcQp3s0wNC0sJi3BLyQEA42EMOg==")
    val (kwReg, _) = MockNativeHttpClient.registryFor { req ->
      MockNativeHttpClient.bytesOk(req.url, rawLrcx)
    }
    val kwTrack = MusicTrack(id = "kw_228908", source = "kw", songId = "228908", name = "晴天", singer = "周杰伦", albumName = "叶惠美")
    val kwLyric = kwReg.kw.getLyric(kwTrack)
    assertTrue("Expected KW decoded lyric text, got: ${kwLyric.lyric}", kwLyric.lyric.contains("Hello"))

    val (kgReg, _) = MockNativeHttpClient.registryFor { req ->
      if (req.url.contains("search")) {
        MockNativeHttpClient.jsonOk(
          req.url,
          """{"status":200,"candidates":[{"id":"11","accesskey":"abc","score":100}]}""",
        )
      } else {
        MockNativeHttpClient.jsonOk(
          req.url,
          """{"status":200,"fmt":"krc","content":"a3JjMTjb6kGOA0B3Yb6EHB7jW1mQdtGEFv+9juY3gAyyV56V4tt1d+aOfaI="}""",
        )
      }
    }
    val kgTrack = MusicTrack(
      id = "kg_HASH",
      source = "kg",
      songId = "HASH",
      name = "Hello",
      singer = "KG",
      albumName = "Alb",
      hash = "HASH",
      durationSec = 180.0,
    )
    val kgLyric = kgReg.kg.getLyric(kgTrack)
    assertEquals("[00:00.000]Hello World", kgLyric.lyric)
    assertEquals("[00:00.000]<0,500>Hello<500,500> World", kgLyric.lxlyric)

    val mrcHex = "54df50a665a11162e9bdf146c8fc00f05f4fa45d3844ecca6a897d8d906dd96700a74406bc23ea9dd3b9583a12c501c1"
    val (mgReg, _) = MockNativeHttpClient.registryFor { req ->
      MockNativeHttpClient.jsonOk(req.url, mrcHex)
    }
    val mgTrack = MusicTrack(
      id = "mg_1",
      source = "mg",
      songId = "1",
      name = "Hello",
      singer = "MG",
      albumName = "Alb",
      copyrightId = "6005470001",
      mrcUrl = "https://cdn.example.test/1.mrc",
    )
    val mgLyric = mgReg.mg.getLyric(mgTrack)
    assertTrue(mgLyric.lyric.contains("Hello"))
  }

  @Test
  fun musicTrackStorageAndLegacyJsonRoundTripsAllSources() {
    val kgTrack = MusicTrack(
      id = "kg_HASH001",
      songId = "HASH001",
      source = "kg",
      name = "Mojito",
      singer = "周杰伦",
      albumName = "最伟大的作品",
      interval = "03:05",
      durationSec = 185.0,
      qualities = listOf(QualityInfo(type = "flac", size = "30MB", hash = "HASHFLAC")),
      hash = "HASH001",
    )
    val kgRestored = MusicTrack.fromStorageJson(kgTrack.toStorageJson())
    assertNotNull(kgRestored)
    assertEquals("HASH001", kgRestored?.hash)
    assertEquals("HASHFLAC", kgRestored?.qualities?.firstOrNull()?.hash)
    assertEquals("HASH001", kgRestored?.toLegacyUserApiJson()?.getString("hash"))

    val txTrack = MusicTrack(
      id = "tx_00123",
      songId = "00123",
      source = "tx",
      name = "晴天",
      singer = "周杰伦",
      albumName = "叶惠美",
      interval = "04:29",
      durationSec = 269.0,
      qualities = listOf(QualityInfo(type = "320k", size = "10MB")),
      strMediaMid = "00MEDIA",
      albumMid = "00ALBUM",
      txSongId = "999",
    )
    val txRestored = MusicTrack.fromStorageJson(txTrack.toStorageJson())
    assertEquals("00MEDIA", txRestored?.strMediaMid)
    assertEquals("00ALBUM", txRestored?.albumMid)
    assertEquals("999", txRestored?.txSongId)
    val txLegacy = txTrack.toLegacyUserApiJson()
    assertEquals("00123", txLegacy.getString("songmid"))
    assertEquals("00MEDIA", txLegacy.getString("strMediaMid"))
    assertEquals(999L, txLegacy.getLong("songId"))

    val mgTrack = MusicTrack(
      id = "mg_600547",
      songId = "600547",
      source = "mg",
      name = "稻香",
      singer = "周杰伦",
      albumName = "魔杰座",
      interval = "03:43",
      durationSec = 223.0,
      qualities = listOf(QualityInfo(type = "flac32bit", size = "60MB")),
      copyrightId = "6005470001",
      lrcUrl = "https://example.com/1.lrc",
      mrcUrl = "https://example.com/1.mrc",
      trcUrl = "https://example.com/1.trc",
    )
    val mgRestored = MusicTrack.fromStorageJson(mgTrack.toStorageJson())
    assertEquals("flac24bit", mgRestored?.qualities?.firstOrNull()?.type)
    assertEquals("6005470001", mgRestored?.copyrightId)
    assertEquals("https://example.com/1.mrc", mgRestored?.mrcUrl)
    assertEquals("6005470001", mgTrack.toLegacyUserApiJson().getString("copyrightId"))
  }

  @Test
  fun crossSourceMatcherFiltersVersionDurationAndRanksExactMatch() {
    val target = MusicTrack(
      id = "kw_1",
      songId = "1",
      source = "kw",
      name = "屋顶",
      singer = "周杰伦、温岚",
      albumName = "Fantasy",
      interval = "05:19",
      durationSec = 319.0,
    )

    val liveWrong = MusicTrack(
      id = "tx_live",
      songId = "live1",
      source = "tx",
      name = "屋顶 (Live)",
      singer = "温岚 & 周杰伦",
      albumName = "Concert",
      interval = "05:20",
      durationSec = 320.0,
    )
    val badDuration = MusicTrack(
      id = "wy_short",
      songId = "short1",
      source = "wy",
      name = "屋顶",
      singer = "周杰伦、温岚",
      albumName = "Fantasy",
      interval = "03:00",
      durationSec = 180.0,
    )
    val exactTx = MusicTrack(
      id = "tx_exact",
      songId = "exactTx",
      source = "tx",
      name = "屋顶",
      singer = "温岚 / 周杰伦",
      albumName = "Fantasy",
      interval = "05:19",
      durationSec = 319.0,
    )
    val looseKg = MusicTrack(
      id = "kg_loose",
      songId = "looseKg",
      source = "kg",
      name = "屋顶",
      singer = "周杰伦",
      albumName = "Other",
      interval = "05:22",
      durationSec = 322.0,
    )

    val matched = CrossSourceMatcher.findMatchingTracks(
      target = target,
      sourceResults = listOf(
        SearchMusicResult(list = listOf(liveWrong, exactTx), page = 1, allPage = 1, total = 2, limit = 25, source = "tx"),
        SearchMusicResult(list = listOf(badDuration), page = 1, allPage = 1, total = 1, limit = 25, source = "wy"),
        SearchMusicResult(list = listOf(looseKg), page = 1, allPage = 1, total = 1, limit = 25, source = "kg"),
      ),
    )

    assertEquals(2, matched.size)
    assertEquals("tx_exact", matched[0].id)
    assertEquals("kg_loose", matched[1].id)
    assertFalse(matched.any { it.id == "tx_live" || it.id == "wy_short" })
  }

  @Test
  fun txHotCommentsPayloadClampsPageSizeToServerLimit25ViaRustWasm() = runBlocking {
    var capturedBody = ""
    val (registry, _) = MockNativeHttpClient.registryFor { req ->
      capturedBody = String(req.body ?: ByteArray(0), Charsets.UTF_8)
      MockNativeHttpClient.jsonOk(
        req.url,
        """{"code":0,"req":{"code":0,"data":{"CommentList":{"Total":0,"Comments":[]}}}}""",
      )
    }
    val txTrack = MusicTrack(
      id = "tx_00123",
      source = "tx",
      songId = "00123",
      name = "晴天",
      singer = "周杰伦",
      albumName = "叶惠美",
      txSongId = "125879535",
    )
    registry.tx.getHotComments(txTrack, page = 1, limit = 30)
    val payload = JSONObject(capturedBody)
    val param = payload.getJSONObject("req").getJSONObject("param")
    assertEquals("125879535", param.getString("BizId"))
    assertEquals(25, param.getInt("PageSize"))
    assertEquals(0, param.getInt("PageNum"))
  }

  @Test
  fun builtinWasmBundleRunsAbiV2AndKgMobilePlaylistPagination() = runBlocking {
    val (registry, _) = MockNativeHttpClient.registryFor { req ->
      when {
        req.url.contains("mobilecdnbj.kugou.com/api/v3/special/song") -> MockNativeHttpClient.jsonOk(
          req.url,
          """{"errcode":0,"status":1,"data":{"total":473,"info":[{"hash":"942D247FD23431C128FD04D5B63D784F","audio_id":1109365935,"album_audio_id":994713512,"album_id":"217524132","filename":"祁隆 - 悟人生","remark":"悟人生","duration":266,"filesize":4266719,"320hash":"9B97930D6BB1AF76152ABE8AAB01A80A","320filesize":10666510,"sqhash":"6E771620242EF4196908E828DB7C55D6","sqfilesize":27395599,"trans_param":{"union_cover":"http://imge.kugou.com/stdmusic/{size}/cover.jpg"}}]}}""",
        )
        req.url.contains("mobilecdnbj.kugou.com/api/v3/special/info") -> MockNativeHttpClient.jsonOk(
          req.url,
          """{"errcode":0,"status":1,"data":{"specialid":636158,"specialname":"抖音热歌","nickname":"泪已成海","playcount":1250000,"intro":"精选热歌","imgurl":"http://c1.kgimg.com/custom/{size}/list.jpg"}}""",
        )
        else -> MockNativeHttpClient.jsonOk(req.url, "{}")
      }
    }

    val info = registry.currentSourcesInfo()
    assertTrue(info.isBuiltin)
    assertEquals(2u, info.abiVersion)
    assertEquals("0.2.0", info.version)
    assertEquals(64, info.sha256.length)

    val detail = registry.kg.getSongListDetail("id_636158", page = 1)
    assertEquals("kg", detail.source)
    assertEquals(1, detail.page)
    assertEquals(100, detail.limit)
    assertEquals(473, detail.total)
    assertEquals("抖音热歌", detail.info.name)
    assertEquals("https://c1.kgimg.com/custom/400/list.jpg", detail.info.img)
    assertEquals(1, detail.list.size)
  }
}
