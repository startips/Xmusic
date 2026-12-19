package com.startips.xmusic

import com.startips.xmusic.data.musicsdk.CrossSourceMatcher
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.QualityInfo
import com.startips.xmusic.data.musicsdk.common.SearchMusicResult
import com.startips.xmusic.data.musicsdk.kg.KgCrypto
import com.startips.xmusic.data.musicsdk.kw.KwCrypto
import com.startips.xmusic.data.musicsdk.kw.KwLrcTools
import com.startips.xmusic.data.musicsdk.kw.KwMusicSdk
import com.startips.xmusic.data.musicsdk.kw.KwWbdCrypto
import com.startips.xmusic.data.musicsdk.mg.MgCrypto
import com.startips.xmusic.data.musicsdk.tx.QrcDecoder
import com.startips.xmusic.data.musicsdk.tx.TxCrypto
import com.startips.xmusic.data.musicsdk.tx.TxMusicSdk
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class MultiSourceSdkUnitTest {

  @Test
  fun txZzcSignMatchesDevNodeGoldenVectors() {
    assertEquals(
      "zzcfb3415bc4nfoxmd9uik71mkomtubjfjp141a1cbbcc",
      TxCrypto.zzcSign("hello world"),
    )
    assertEquals(
      "zzcd5df474ljlqvbziqzzidkgkdpq3r2ti6m4f3b438d",
      TxCrypto.zzcSign("""{"comm":{"ct":19},"req":{"module":"music.search.SearchCgiService"}}"""),
    )
  }

  @Test
  fun txQrcDecryptAndParseMatchesDevNodeGoldenVector() {
    val encryptedHex =
      "ee7befb746f93831d42dcdf2e21f0d5d977de00c85449a7c535da3bcf1beb3ca91fe72157998641abcf00bce10c8bd4f" +
        "6b2f30d384979180743ad35551865cc72c37efedd68e117ec4cd2eb72f0a8008a7061dca38ac630c"
    val expectedXml =
      """<QrcInfos><LyricInfo><Lyric_1 LyricContent="[0,1000]Hello(0,500) world(500,500)"/></LyricInfo></QrcInfos>"""
    val decrypted = QrcDecoder.decrypt(encryptedHex)
    assertEquals(expectedXml, decrypted)

    val parsed = TxMusicSdk.parseQrcXmlLyric(decrypted, null, null)
    assertEquals("[00:00.000]Hello world", parsed.lyric)
    assertEquals("[00:00.000]<0,500>Hello<500,500> world", parsed.lxlyric)
  }

  @Test
  fun kwWbdCryptoAndLyricDecodeMatchDevGoldenVectors() {
    val param = KwWbdCrypto.buildParam("""{"uid":-1,"devId":"","sids":""}""", 1700000000000L)
    assertEquals(
      "data=fUVtuayGJZCdEhq2nLk6FKKrVZDz3Bp%2B9%2FKJcjqV4B4%3D&time=1700000000000&appId=y67sprxhhpws&sign=F7AA15D01C2B02813A08C2C9F9B993A8",
      param,
    )

    val decodedJson = KwWbdCrypto.decodeData("fUVtuayGJZCdEhq2nLk6FKKrVZDz3Bp%2B9%2FKJcjqV4B4%3D")
    assertEquals(-1, decodedJson.getInt("uid"))

    val rawLrcx = Base64.getDecoder().decode("dHA9Y29udGVudA0KDQp4nPPMCQsLy8lJDXTNCfN3DvR1LPcMDwrLcQp3s0wNC0sJi3BLyQEA42EMOg==")
    assertEquals("[00:01.00]Hello <-100,200>\n", KwCrypto.decodeLyricBytes(rawLrcx, isGetLyricx = true))

    val pseudo = KwCrypto.objStr2JSON("{'name':'Mojito','id':'123'}")
    assertEquals("Mojito", pseudo.getString("name"))
    assertEquals("123", pseudo.getString("id"))

    val complexPseudo = KwCrypto.objStr2JSON(
      "{'name': 'Don't Stop', 'sub': 'Rock \"N\" Roll', 'tags': [{'k': 'v'}]}",
    )
    assertEquals("Don't Stop", complexPseudo.getString("name"))
    assertEquals("""Rock "N" Roll""", complexPseudo.getString("sub"))
    assertEquals("v", complexPseudo.getJSONArray("tags").getJSONObject(0).getString("k"))

    val parsed = KwMusicSdk.parseLrcText("[ti:Test]\n[00:01.00]Line One\n[00:02.00]Line One")
    assertTrue(parsed.lyric.contains("[00:01.000]Line One"))
    assertTrue(KwLrcTools.parse("[kuwo:13]\n[00:01.00]<0,200>Hi").contains("Hi"))
  }

  @Test
  fun kgCryptoSignAndKrcDecodeMatchDevGoldenVectors() {
    assertEquals(
      "23d0730a846eda992d36597cbf657c76",
      KgCrypto.signatureParams("appid=1005&clientver=12029&keyword=Mojito", "android", ""),
    )
    assertEquals(
      "8cd52e47774e180341d5ab7d7c5767d2",
      KgCrypto.signatureParams("appid=1058&mid=12345", "web", """{"a":1}"""),
    )
    assertEquals(
      "3d01c6bf7a249d0c5f7b1900441d9ddb",
      KgCrypto.infSignCdn(
        mapOf(
          "appid" to "1058",
          "type" to "0",
          "module" to "playlist",
          "page" to "1",
          "pagesize" to "20",
          "specialid" to "12345",
        ),
      ),
    )

    val krcDecoded = KgCrypto.decodeKrcLyric("a3JjMTjb6kGOA0B3Yb6EHB7jW1mQdtGEFv+9juY3gAyyV56V4tt1d+aOfaI=")
    assertEquals("[0,1000]<0,500,0>Hello<500,500,0> World", krcDecoded)

    val parsed = KgCrypto.parseKrcLyric(krcDecoded)
    assertEquals("[00:00.000]Hello World", parsed.lyric)
    assertEquals("[00:00.000]<0,500>Hello<500,500> World", parsed.lxlyric)
  }

  @Test
  fun mgCryptoSignAndMrcXxteaMatchDevGoldenVectors() {
    val sig = MgCrypto.createSearchSignature("1700000000000", "Mojito")
    assertEquals("2901288c979b517aa962b60358480026", sig.first)
    assertEquals("963B7AA0D21511ED807EE5846EC87D20", sig.second)

    val mrcHex = "54df50a665a11162e9bdf146c8fc00f05f4fa45d3844ecca6a897d8d906dd96700a74406bc23ea9dd3b9583a12c501c1"
    assertEquals("[0,1000](0,500)Hello MRC", MgCrypto.decryptMrc(mrcHex))

    val (lrc, lx) = MgCrypto.parseMrcLyric("[0,1000]Hello(0,500) MRC(500,500)")
    assertEquals("[00:00.000]Hello MRC", lrc)
    assertTrue(lx.contains("<0,500>Hello<500,500> MRC"))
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
  fun txHotCommentsPayloadClampsPageSizeToServerLimit25() {
    assertEquals(1, TxMusicSdk.clampCommentPageSize(0))
    assertEquals(20, TxMusicSdk.clampCommentPageSize(20))
    assertEquals(25, TxMusicSdk.clampCommentPageSize(25))
    assertEquals(25, TxMusicSdk.clampCommentPageSize(30))
    assertEquals(25, TxMusicSdk.clampCommentPageSize(100))

    val payload = JSONObject(TxMusicSdk.buildHotCommentsPayload("125879535", page = 1, limit = 30))
    val param = payload.getJSONObject("req").getJSONObject("param")
    assertEquals("125879535", param.getString("BizId"))
    assertEquals(25, param.getInt("PageSize"))
    assertEquals(0, param.getInt("PageNum"))
  }
}
