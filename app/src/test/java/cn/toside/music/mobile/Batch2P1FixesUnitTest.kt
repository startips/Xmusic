package cn.toside.music.mobile

import cn.toside.music.mobile.crypto.AES
import cn.toside.music.mobile.data.musicsdk.CrossSourceMatcher
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.musicsdk.common.SearchMusicResult
import cn.toside.music.mobile.data.musicsdk.kg.KgCrypto
import cn.toside.music.mobile.data.musicsdk.mg.MgMusicSdk
import cn.toside.music.mobile.data.musicsdk.tx.QrcDecoder
import cn.toside.music.mobile.data.musicsdk.tx.TxMusicSdk
import cn.toside.music.mobile.data.musicsdk.wy.WyMusicSdk
import cn.toside.music.mobile.data.player.PlaybackProgressState
import cn.toside.music.mobile.data.player.PlaybackUiState
import cn.toside.music.mobile.lyric.LyricLine
import cn.toside.music.mobile.lyric.LyricPlayer
import cn.toside.music.mobile.userApi.QuickJsHttpClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class Batch2P1FixesUnitTest {

  @Test
  fun wyLyricParser_fixesMsFormatPaddingAndFallsBackToTlyricWithYrc() {
    val rawJson = JSONObject(
      """
      {
        "code": 200,
        "lrc": { "lyric": "[00:01.05]Fallback" },
        "tlyric": { "lyric": "{\"t\":1050,\"c\":[{\"tx\":\"翻译测试\"}]}\n[00:02.00]第二句翻译" },
        "yrc": { "lyric": "[1050,1000](1050,500,0)Hel(1550,500,0)lo\n[2000,1000](2000,1000,0)World" }
      }
      """.trimIndent(),
    )
    val info = WyMusicSdk.parseLyricResponse(rawJson)
    assertTrue("yrc main lyric should contain 00:01.050", info.lyric.contains("[00:01.050]Hello"))
    assertTrue("tlyric fallback should attach to yrc when ytlrc is absent", info.tlyric.contains("[00:01.050]翻译测试"))
    assertTrue("tlyric second line should attach", info.tlyric.contains("[00:02.000]第二句翻译"))

    // Verify pad3=false on 1050ms produces [00:01.05], NOT [00:01.50]
    val pad2Json = JSONObject(
      """
      {
        "code": 200,
        "lrc": { "lyric": "[00:00.50]Intro\n{\"t\":1050,\"c\":[{\"tx\":\"OneZeroFive\"}]}" }
      }
      """.trimIndent(),
    )
    val pad2Info = WyMusicSdk.parseLyricResponse(pad2Json)
    assertTrue("1050ms with pad3=false must format as [00:01.05], got: ${pad2Info.lyric}", pad2Info.lyric.contains("[00:01.05]OneZeroFive"))
    assertFalse(pad2Info.lyric.contains("[00:01.50]OneZeroFive"))

    // Verify parseTrackListWithPrivileges does not drop tracks when privileges is empty
    val songs = JSONArray("""[{"id":12345,"name":"NoPrivSong","dt":200000,"ar":[{"name":"Artist"}],"al":{"id":1,"name":"Alb"}}]""")
    val tracks = WyMusicSdk.parseTrackListWithPrivileges(songs, JSONArray())
    assertEquals(1, tracks.size)
    assertEquals("NoPrivSong", tracks[0].name)
  }

  @Test
  fun txLyricFixTimeTag_doesNotDrainBaseQueueOnUnmatchedIntroLine() {
    val rawLrc = """<QrcInfos><LyricInfo><Lyric_1 LyricContent="[1000,1000]Hello(1000,1000)
[3000,1000]World(3000,1000)"/></LyricInfo></QrcInfos>"""
    // Leading unmatched credit line at 00:00.000 followed by matching translation lines
    val rawTlrc = "[00:00.00]作词：测试\n[00:01.02]你好\n[00:03.03]世界"
    val parsed = TxMusicSdk.parseQrcXmlLyric(rawLrc, rawTlrc, null)
    assertTrue("First matched translation must survive leading unmatched line", parsed.tlyric.contains("[00:01.000]你好"))
    assertTrue("Second matched translation must survive leading unmatched line", parsed.tlyric.contains("[00:03.000]世界"))

    // Invalid hex must return "" instead of throwing NumberFormatException
    assertEquals("", QrcDecoder.decrypt("not-valid-hex-zzzz"))
  }

  @Test
  fun kgCrypto_toleratesMalformedLanguageHeaderAndMultilineBase64() {
    val malformedKrc = "[id:\$00000000]\n[language:bm90X2pzb25fYXRfYWxs]\n[0,1000]<0,500,0>Hello<500,500,0> KG"
    val parsed = KgCrypto.parseKrcLyric(malformedKrc)
    assertEquals("[00:00.000]Hello KG", parsed.lyric)
    assertEquals("[00:00.000]<0,500>Hello<500,500> KG", parsed.lxlyric)

    // Multiline base64 in decodeKrcLyric
    val multiline = "a3JjMTjb6kGOA0B3Yb6EHB7jW1mQ\ndtGEFv+9juY3gAyyV56V4tt1d+aOfaI="
    val decoded = KgCrypto.decodeKrcLyric(multiline)
    assertEquals("[0,1000]<0,500,0>Hello<500,500,0> World", decoded)
  }

  @Test
  fun mgMusicSdk_extractsPlaylistIdFromStandardAndShareUrls() {
    assertEquals("123456789", MgMusicSdk.extractMiguPlaylistId("https://music.migu.cn/v3/music/playlist/123456789"))
    assertEquals("123456789", MgMusicSdk.extractMiguPlaylistId("https://music.migu.cn/v3/music/playlist/123456789?from=web"))
    assertEquals("987654321", MgMusicSdk.extractMiguPlaylistId("https://c.musicapp.migu.cn/playlist?playlistId=987654321&channel=01"))
    assertEquals("555666", MgMusicSdk.extractMiguPlaylistId("https://m.music.migu.cn/v3/music/playlist?id=555666"))
  }

  @Test
  fun crossSourceMatcher_enforcesMultiWordVersionCharsAndCaseInsensitiveSingerSort() {
    val original = MusicTrack(
      id = "wy_1",
      songId = "1",
      source = "wy",
      name = "Starlight",
      singer = "Jay / Lin",
      albumName = "Sky",
      interval = "03:30",
      durationSec = 210.0,
    )
    val offVocal = MusicTrack(
      id = "tx_inst",
      songId = "inst",
      source = "tx",
      name = "Starlight (Off Vocal)",
      singer = "lin, jay",
      albumName = "Sky",
      interval = "03:30",
      durationSec = 210.0,
    )
    val spedUp = MusicTrack(
      id = "kg_sped",
      songId = "sped",
      source = "kg",
      name = "Starlight (Sped Up)",
      singer = "Jay & Lin",
      albumName = "Sky",
      interval = "03:30",
      durationSec = 210.0,
    )
    val exactSwap = MusicTrack(
      id = "kw_ok",
      songId = "ok",
      source = "kw",
      name = "Starlight",
      singer = "lin 、 JAY",
      albumName = "Sky",
      interval = "03:30",
      durationSec = 210.0,
    )

    val hits = CrossSourceMatcher.findMatchingTracks(
      target = original,
      sourceResults = listOf(
        SearchMusicResult(list = listOf(offVocal), page = 1, allPage = 1, total = 1, limit = 25, source = "tx"),
        SearchMusicResult(list = listOf(spedUp), page = 1, allPage = 1, total = 1, limit = 25, source = "kg"),
        SearchMusicResult(list = listOf(exactSwap), page = 1, allPage = 1, total = 1, limit = 25, source = "kw"),
      ),
    )
    assertEquals(1, hits.size)
    assertEquals("kw_ok", hits[0].id)
  }

  @Test
  fun lyricPlayer_parsesSecondOnlyTagsToleratesDriftAndExposesOffset() {
    var parsed: List<LyricLine> = emptyList()
    val player = object : LyricPlayer() {
      override fun onSetLyric(lines: List<LyricLine>) {
        parsed = lines
      }
    }
    val lrc = """
      [offset:250]
      [00:12]Second only line
      [00:15.50]Fractional line
    """.trimIndent()
    val trans = """
      [00:12.04]允许微小偏移的翻译
      [00:15.50]精确匹配的翻译
    """.trimIndent()

    player.setLyric(lrc, listOf(trans))
    assertEquals(250, player.tagOffsetMs)
    assertEquals(2, parsed.size)
    assertEquals(12000, parsed[0].time)
    assertEquals("Second only line", parsed[0].text)
    assertEquals(listOf("允许微小偏移的翻译"), parsed[0].extendedLyrics)
    assertEquals(15500, parsed[1].time)
    assertEquals(listOf("精确匹配的翻译"), parsed[1].extendedLyrics)
  }

  @Test
  fun quickJsHttpClient_rejectsTrailingTextAsJsonAndHandlesEarlyCancel() = runBlocking {
    val rawNotJson = QuickJsHttpClient.parseJsonOrRawString("[Intro] Hello world")
    assertTrue("Non-JSON with leading bracket must stay String", rawNotJson is String)
    assertEquals("[Intro] Hello world", rawNotJson)

    val validObj = QuickJsHttpClient.parseJsonOrRawString("{\"k\":1}")
    assertTrue(validObj is JSONObject)
    assertEquals(1, (validObj as JSONObject).getInt("k"))

    val client = QuickJsHttpClient()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    try {
      val done = CompletableDeferred<Pair<String?, JSONObject?>>()
      client.execute("req-early", "http://127.0.0.1:1/never", JSONObject().put("timeout", 5_000), scope) { _, err, resp ->
        done.complete(err to resp)
      }
      client.cancel("req-early")
      val (err, resp) = withTimeout(3_000L) { done.await() }
      assertNotNull(err)
      assertNull(resp)
    } finally {
      client.cancelAll()
      scope.cancel()
    }
  }

  @Test
  fun aesCbcEmptyIv_usesDeterministicZeroIvRoundtrip() {
    val plainB64 = Base64.getEncoder().encodeToString("hello xmusic cbc".toByteArray(StandardCharsets.UTF_8))
    val keyB64 = Base64.getEncoder().encodeToString("0123456789abcdef".toByteArray(StandardCharsets.UTF_8))
    val mode = "AES/CBC/PKCS7Padding"

    val enc1 = AES.encrypt(plainB64, keyB64, "", mode)
    val enc2 = AES.encrypt(plainB64, keyB64, "", mode)
    assertTrue(enc1.isNotBlank())
    assertEquals("Empty IV under CBC must be deterministic zero IV", enc1, enc2)

    val dec = AES.decrypt(enc1, keyB64, "", mode)
    assertEquals("hello xmusic cbc", dec)
  }

  @Test
  fun playbackUiState_separatesProgressFlowFields() {
    val progress = PlaybackProgressState(positionSec = 12.5, durationSec = 240.0, bufferedSec = 60.0)
    assertEquals(12.5, progress.positionSec, 0.001)
    assertEquals(240.0, progress.durationSec, 0.001)
    assertEquals(60.0, progress.bufferedSec, 0.001)

    val uiState = PlaybackUiState(lyricOffsetMs = -150)
    assertEquals(-150, uiState.lyricOffsetMs)
  }
}
