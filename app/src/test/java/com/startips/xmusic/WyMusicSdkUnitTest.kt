package com.startips.xmusic

import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.QualityBadge
import com.startips.xmusic.data.musicsdk.wy.WyCrypto
import com.startips.xmusic.data.musicsdk.wy.WyMusicSdk
import com.startips.xmusic.data.script.UserApiRepository
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class WyMusicSdkUnitTest {

  @Test
  fun wyCrypto_eapiRoundtripMatchesFormat() {
    val form = WyCrypto.eapi("/api/song/lyric/v1", """{"id":12345,"tv":0}""")
    val params = form.getValue("params")
    assertTrue("eapi params should be uppercase hex", params.matches(Regex("^[0-9A-F]+$")))
    val decrypted = WyCrypto.eapiDecrypt(params)
    val parts = decrypted.split("-36cd479b6b5-")
    assertEquals(3, parts.size)
    assertEquals("/api/song/lyric/v1", parts[0])
    assertEquals("""{"id":12345,"tv":0}""", parts[1])
    assertTrue(parts[2].matches(Regex("^[0-9a-f]{32}$")))
  }

  @Test
  fun wyCrypto_weapiAndLinuxapiProduceValidFormats() {
    val weapi = WyCrypto.weapi("""{"id":"19723756"}""", secretKey = "1234567890abcdef")
    val encSecKey = weapi.getValue("encSecKey")
    val params = weapi.getValue("params")
    assertEquals(256, encSecKey.length)
    assertTrue(encSecKey.matches(Regex("^[0-9a-f]{256}$")))
    assertTrue(Base64.getDecoder().decode(params).isNotEmpty())

    // Deterministic check: calling weapi with identical secretKey produces identical output
    val weapi2 = WyCrypto.weapi("""{"id":"19723756"}""", secretKey = "1234567890abcdef")
    assertEquals(encSecKey, weapi2["encSecKey"])
    assertEquals(params, weapi2["params"])

    val linux = WyCrypto.linuxapi("""{"method":"POST","url":"https://music.163.com/api/test"}""")
    assertTrue(linux.getValue("eparams").matches(Regex("^[0-9A-F]+$")))
  }

  @Test
  fun wyMusicSdk_parsesSearchResultAndConvertsSchemas() {
    val rawJson = """
      {
        "code": 200,
        "data": {
          "totalCount": 120,
          "resources": [
            {
              "baseInfo": {
                "simpleSongData": {
                  "id": 1868553,
                  "name": "晴天",
                  "dt": 269000,
                  "ar": [{ "id": 6452, "name": "周杰伦" }],
                  "al": { "id": 18905, "name": "叶惠美", "picUrl": "https://p1.music.126.net/cover.jpg" },
                  "hr": { "size": 52428800 },
                  "sq": { "size": 31457280 },
                  "h": { "size": 10485760 },
                  "l": { "size": 4194304 },
                  "privilege": { "id": 1868553, "maxBrLevel": "hires", "maxbr": 999000 }
                }
              }
            }
          ]
        }
      }
    """.trimIndent()

    val res = WyMusicSdk.parseSearchResponse(JSONObject(rawJson), page = 1, limit = 30)
    assertEquals(120, res.total)
    assertEquals(4, res.allPage)
    assertEquals(1, res.list.size)

    val track = res.list[0]
    assertEquals("wy_1868553", track.id)
    assertEquals("1868553", track.songId)
    assertEquals("晴天", track.name)
    assertEquals("周杰伦", track.singer)
    assertEquals("叶惠美", track.albumName)
    assertEquals("04:29", track.interval)
    assertEquals(listOf("128k", "320k", "flac", "flac24bit"), track.qualities.map { it.type })
    assertEquals(QualityBadge("HR", QualityBadge.Tier.SECONDARY), track.bestQualityBadge())

    val legacy = track.toLegacyUserApiJson()
    assertEquals(1868553L, legacy.getLong("songmid"))
    assertEquals("wy", legacy.getString("source"))
    assertEquals(4, legacy.getJSONArray("types").length())

    val roundtrip = MusicTrack.fromStorageJson(track.toStorageJson())
    assertNotNull(roundtrip)
    assertEquals(track.id, roundtrip!!.id)
    assertEquals(track.name, roundtrip.name)
    assertEquals(track.qualities.size, roundtrip.qualities.size)
  }

  @Test
  fun wyMusicSdk_parsesYrcAndFixTimeLabelLyrics() {
    val rawLyricJson = """
      {
        "code": 200,
        "lrc": { "lyric": "[00:01:50]Fallback line" },
        "tlyric": { "lyric": "[00:01:50]翻译行" },
        "yrc": { "lyric": "{\"t\":0,\"c\":[{\"tx\":\"作词 : 测试\"}]}\n[1500,2000](1500,500,0)Hel(2000,500,0)lo" },
        "ytlrc": { "lyric": "[00:01.50]你好" }
      }
    """.trimIndent()

    val info = WyMusicSdk.parseLyricResponse(JSONObject(rawLyricJson))
    assertTrue(info.lyric.contains("[00:00.000]作词 : 测试"))
    assertTrue(info.lyric.contains("[00:01.500]Hello"))
    assertTrue(info.lxlyric.contains("[00:01.500]<0,500>Hel<500,500>lo"))
    assertTrue(info.tlyric.contains("[00:01.500]你好"))
  }

  @Test
  fun userApiRepository_parsesScriptHeaderMetadata() {
    val script = """
      /**
       * @name Test Source
       * @description Online music resolver
       * @version 1.2.3
       * @author Startips
       * @homepage https://example.com
       */
      console.log('hi')
    """.trimIndent()
    val meta = UserApiRepository.parseScriptHeader(script)
    assertNotNull(meta)
    assertEquals("Test Source", meta!!.name)
    assertEquals("Online music resolver", meta.description)
    assertEquals("1.2.3", meta.version)
    assertEquals("Startips", meta.author)
    assertEquals("https://example.com", meta.homepage)
  }

  @Test
  fun wyMusicSdk_parsesCloudSearchPcResponseAndNormalizesHttpsCover() {
    val rawJson = """
      {
        "code": 200,
        "result": {
          "songCount": 305,
          "songs": [
            {
              "id": 327089,
              "name": "隐形的翅膀",
              "dt": 225000,
              "ar": [{ "id": 10562, "name": "张韶涵" }],
              "al": { "id": 32333, "name": "潘朵拉", "picUrl": "http://p1.music.126.net/test.jpg" },
              "sq": { "size": 25165824 },
              "h": { "size": 9000000 },
              "l": { "size": 3600000 },
              "privilege": { "id": 327089, "maxBrLevel": "lossless", "maxbr": 999000 }
            }
          ]
        }
      }
    """.trimIndent()

    val res = WyMusicSdk.parseCloudSearchResponse(JSONObject(rawJson), page = 1, limit = 20)
    assertEquals(305, res.total)
    assertEquals(16, res.allPage)
    assertEquals(1, res.list.size)
    val track = res.list[0]
    assertEquals("wy_327089", track.id)
    assertEquals("隐形的翅膀", track.name)
    assertEquals("张韶涵", track.singer)
    assertEquals("https://p1.music.126.net/test.jpg", track.img)
    assertEquals(listOf("128k", "320k", "flac"), track.qualities.map { it.type })
  }
}
