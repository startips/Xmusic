package com.startips.xmusic

import com.startips.xmusic.data.musicsdk.CrossSourceMatcher
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SearchMusicResult
import com.startips.xmusic.playback.PlaybackProgressState
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.playback.lyric.LyricLine
import com.startips.xmusic.playback.lyric.LyricPlayer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Batch2P1FixesUnitTest {

  @Test
  fun wyLyricParser_viaRustWasmFixesMsFormatPaddingAndFallsBackToTlyricWithYrc() = runBlocking {
    val rawYrcJson = """
      {
        "code": 200,
        "lrc": { "lyric": "[00:01.05]Fallback" },
        "tlyric": { "lyric": "{\"t\":1050,\"c\":[{\"tx\":\"翻译测试\"}]}\n[00:02.00]第二句翻译" },
        "yrc": { "lyric": "[1050,1000](1050,500,0)Hel(1550,500,0)lo\n[2000,1000](2000,1000,0)World" }
      }
    """.trimIndent()
    val (reg1, _) = MockNativeHttpClient.registryFor { req -> MockNativeHttpClient.jsonOk(req.url, rawYrcJson) }
    val track = MusicTrack(id = "wy_1", source = "wy", songId = "1", name = "Test", singer = "Artist", albumName = "Alb")
    val info = reg1.wy.getLyric(track)
    assertTrue("yrc main lyric should contain 00:01.050", info.lyric.contains("[00:01.050]Hello"))
    assertTrue("tlyric fallback should attach to yrc when ytlrc is absent", info.tlyric.contains("[00:01.050]翻译测试"))
    assertTrue("tlyric second line should attach", info.tlyric.contains("[00:02.000]第二句翻译"))

    val pad2Json = """
      {
        "code": 200,
        "lrc": { "lyric": "[00:00.50]Intro\n{\"t\":1050,\"c\":[{\"tx\":\"OneZeroFive\"}]}" }
      }
    """.trimIndent()
    val (reg2, _) = MockNativeHttpClient.registryFor { req -> MockNativeHttpClient.jsonOk(req.url, pad2Json) }
    val pad2Info = reg2.wy.getLyric(track)
    assertTrue("1050ms with pad3=false must format as [00:01.05], got: ${pad2Info.lyric}", pad2Info.lyric.contains("[00:01.05]OneZeroFive"))
    assertFalse(pad2Info.lyric.contains("[00:01.50]OneZeroFive"))
  }

  @Test
  fun mgMusicSdk_viaRustWasmExtractsPlaylistIdFromStandardAndShareUrls() {
    val (registry, _) = MockNativeHttpClient.registryFor { req -> MockNativeHttpClient.jsonOk(req.url, "{}") }
    assertEquals("123456789", registry.extractMiguPlaylistId("https://music.migu.cn/v3/music/playlist/123456789"))
    assertEquals("123456789", registry.extractMiguPlaylistId("https://music.migu.cn/v3/music/playlist/123456789?from=web"))
    assertEquals("987654321", registry.extractMiguPlaylistId("https://c.musicapp.migu.cn/playlist?playlistId=987654321&channel=01"))
    assertEquals("555666", registry.extractMiguPlaylistId("https://m.music.migu.cn/v3/music/playlist?id=555666"))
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
  fun playbackUiState_separatesProgressFlowFields() {
    val progress = PlaybackProgressState(positionSec = 12.5, durationSec = 240.0, bufferedSec = 60.0)
    assertEquals(12.5, progress.positionSec, 0.001)
    assertEquals(240.0, progress.durationSec, 0.001)
    assertEquals(60.0, progress.bufferedSec, 0.001)

    val uiState = PlaybackUiState(lyricOffsetMs = -150)
    assertEquals(-150, uiState.lyricOffsetMs)
  }
}
