package com.startips.xmusic.data.musicsdk.kg

import com.startips.xmusic.data.musicsdk.common.CommentItem
import com.startips.xmusic.data.musicsdk.common.CommentPageResult
import com.startips.xmusic.data.musicsdk.common.LeaderboardDetailResult
import com.startips.xmusic.data.musicsdk.common.LeaderboardItem
import com.startips.xmusic.data.musicsdk.common.LyricInfo
import com.startips.xmusic.data.musicsdk.common.MusicPlatformSdk
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.QualityInfo
import com.startips.xmusic.data.musicsdk.common.SdkCryptoUtils
import com.startips.xmusic.data.musicsdk.common.SdkHttp
import com.startips.xmusic.data.musicsdk.common.SearchMusicResult
import com.startips.xmusic.data.musicsdk.common.SongListDetailInfo
import com.startips.xmusic.data.musicsdk.common.SongListDetailResult
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.musicsdk.common.SongListPageResult
import com.startips.xmusic.data.musicsdk.common.SongListTag
import com.startips.xmusic.data.musicsdk.common.SongListTagGroup
import com.startips.xmusic.data.musicsdk.common.SongListTagsResult
import com.startips.xmusic.data.musicsdk.common.formatFileSize
import com.startips.xmusic.data.musicsdk.common.formatPlayCount
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import com.startips.xmusic.data.musicsdk.common.parseIntervalToSeconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/**
 * Pure Kotlin Kugou Music (`kg`) SDK ported 1:1 from `dev:src/utils/musicSdk/kg/`.
 */
class KgMusicSdk : MusicPlatformSdk {
  override val sourceId: String = "kg"

  companion object {
    private val LIST_DATA_RXP = Regex("""global\.data\s*=\s*(\[.+\]);""")
    private val LIST_INFO_RXP = Regex("""global\s*=\s*\{[\s\S]+?name:\s*"(.+?)"[\s\S]+?pic:\s*"(.+?)"[\s\S]+?\};""")
    private val LIST_DETAIL_LINK_RXP = Regex("""^.+/(\d+)\.html(?:\?.*|&.*$|#.*$|$)""")
    private val LYRIC_HEADERS = mapOf(
      "KG-RC" to "1",
      "KG-THash" to "expand_search_manager.cpp:852736169:451",
      "User-Agent" to "KuGou2012-9020-ExpandSearchManager",
    )

    val LEADERBOARDS: List<LeaderboardItem> = listOf(
      "8888" to "TOP500", "6666" to "飙升榜", "59703" to "蜂鸟流行音乐榜", "52144" to "抖音热歌榜",
      "52767" to "快手热歌榜", "24971" to "DJ热歌榜", "23784" to "网络红歌榜", "44412" to "说唱先锋榜",
      "31308" to "内地榜", "33160" to "电音榜", "31313" to "香港地区榜", "51341" to "民谣榜",
      "54848" to "台湾地区榜", "31310" to "欧美榜", "33162" to "ACG新歌榜", "31311" to "韩国榜",
      "31312" to "日本榜", "49225" to "80后热歌榜", "49223" to "90后热歌榜", "49224" to "00后热歌榜",
      "33165" to "粤语金曲榜", "33166" to "欧美金曲榜", "33163" to "影视金曲榜", "51340" to "伤感榜",
      "35811" to "会员专享榜", "37361" to "雷达榜", "21101" to "分享榜", "46910" to "综艺新歌榜",
      "30972" to "酷狗音乐人原创榜", "60170" to "闽南语榜", "65234" to "儿歌榜", "4681" to "美国BillBoard榜",
      "25028" to "Beatport电子舞曲榜", "4680" to "英国单曲榜", "38623" to "韩国Melon音乐榜",
      "42807" to "joox本地热歌榜", "36107" to "小语种热歌榜", "4673" to "日本公信榜",
      "46868" to "日本SPACE SHOWER榜", "42808" to "KKBOX风云榜", "60171" to "越南语榜",
      "60172" to "泰语榜", "59895" to "R&B榜", "59896" to "摇滚榜", "59897" to "爵士榜",
      "59898" to "乡村音乐榜", "59900" to "纯音乐榜", "59899" to "古典榜", "22603" to "5sing音乐榜",
      "21335" to "繁星音乐榜", "33161" to "古风新歌榜",
    ).map { (bangId, name) -> LeaderboardItem("kg__$bangId", name, bangId, "kg") }

    private fun joinKey(arr: JSONArray?, key: String): String {
      if (arr == null) return ""
      val names = ArrayList<String>(arr.length())
      for (i in 0 until arr.length()) {
        val v = arr.optJSONObject(i)?.optString(key, "").orEmpty().trim()
        if (v.isNotEmpty()) names.add(SdkCryptoUtils.decodeHtmlEntities(v))
      }
      return names.joinToString("、")
    }

    private fun buildTrackId(songId: String, hash: String): String = "${songId}_$hash"

    internal fun normalizeKgCover(raw: String?, size: Int = 400): String? {
      val trimmed = raw?.trim().orEmpty()
      if (trimmed.isEmpty()) return null
      if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return null
      return trimmed
        .replace("{size}", size.toString())
        .replace("http://imge.kugou.com/", "https://imge.kugou.com/")
        .replace("http://singerimg.kugou.com/", "https://singerimg.kugou.com/")
    }

    internal fun extractKgCover(obj: JSONObject, size: Int = 400): String? {
      val candidates = listOf(
        obj.optString("Image", ""),
        obj.optString("album_sizable_cover", ""),
        obj.optJSONObject("album_info")?.optString("sizable_cover", "").orEmpty(),
        obj.optJSONObject("trans_param")?.optString("union_cover", "").orEmpty(),
        obj.optString("img", ""),
        obj.optString("imgurl", ""),
      )
      for (c in candidates) {
        normalizeKgCover(c, size)?.let { return it }
      }
      return null
    }

    internal fun parseSearchTipsResponse(rawBody: String, limit: Int = 10): List<String> {
      if (rawBody.isBlank()) return emptyList()
      val body = JSONObject(rawBody)
      if (body.optInt("error_code", 0) != 0 && body.optInt("status", 0) != 1) {
        return emptyList()
      }
      val dataArr = body.optJSONArray("data") ?: return emptyList()
      val out = ArrayList<String>(limit.coerceAtLeast(1))
      val seen = HashSet<String>()
      for (i in 0 until dataArr.length()) {
        val records = dataArr.optJSONObject(i)?.optJSONArray("RecordDatas") ?: continue
        for (j in 0 until records.length()) {
          val rawHint = records.optJSONObject(j)?.optString("HintInfo", "").orEmpty()
          val clean = SdkCryptoUtils.decodeHtmlEntities(rawHint).trim()
          if (clean.isNotEmpty() && seen.add(clean.lowercase(Locale.ROOT))) {
            out.add(clean)
            if (out.size >= limit) return out
          }
        }
      }
      return out
    }

    internal fun parseSearchTrack(raw: JSONObject): MusicTrack? {
      val hash = raw.optString("FileHash", "").trim()
      val audioId = raw.opt("Audioid")?.toString()?.trim().orEmpty()
      if (hash.isEmpty() || audioId.isEmpty()) return null

      val quals = ArrayList<QualityInfo>()
      val f128 = raw.optLong("FileSize", 0L)
      if (f128 > 0L) quals.add(QualityInfo("128k", formatFileSize(f128), hash))
      val f320 = raw.optLong("HQFileSize", 0L)
      val h320 = raw.optString("HQFileHash", "")
      if (f320 > 0L && h320.isNotBlank()) quals.add(QualityInfo("320k", formatFileSize(f320), h320))
      val fSq = raw.optLong("SQFileSize", 0L)
      val hSq = raw.optString("SQFileHash", "")
      if (fSq > 0L && hSq.isNotBlank()) quals.add(QualityInfo("flac", formatFileSize(fSq), hSq))
      val fRes = raw.optLong("ResFileSize", 0L)
      val hRes = raw.optString("ResFileHash", "")
      if (fRes > 0L && hRes.isNotBlank()) quals.add(QualityInfo("flac24bit", formatFileSize(fRes), hRes))

      val oriName = raw.optString("OriSongName", "")
      val suffix = raw.optString("Suffix", "")
      val fullName = if (suffix.isNotBlank()) "$oriName $suffix" else oriName
      val durSec = raw.optInt("Duration", 0)

      return MusicTrack(
        id = buildTrackId(audioId, hash),
        source = "kg",
        songId = audioId,
        name = SdkCryptoUtils.decodeHtmlEntities(fullName),
        singer = joinKey(raw.optJSONArray("Singers"), "name"),
        albumName = SdkCryptoUtils.decodeHtmlEntities(raw.optString("AlbumName")),
        albumId = raw.opt("AlbumID")?.toString()?.takeIf { it.isNotBlank() && it != "0" },
        interval = if (durSec > 0) formatPlayTime(durSec.toDouble()) else "",
        durationSec = durSec.toDouble(),
        img = extractKgCover(raw),
        qualities = quals,
        hash = hash,
      )
    }

    internal fun parseMobileSearchTrack(raw: JSONObject): MusicTrack? {
      val hash = raw.optString("hash", "").trim()
      val audioId = raw.opt("album_audio_id")?.toString()?.trim()?.takeIf { it.isNotBlank() && it != "0" }
        ?: raw.opt("audio_id")?.toString()?.trim().orEmpty()
      if (hash.isEmpty() || audioId.isEmpty()) return null

      val quals = ArrayList<QualityInfo>()
      val f128 = raw.optLong("filesize", 0L)
      if (f128 > 0L) quals.add(QualityInfo("128k", formatFileSize(f128), hash))
      val f320 = raw.optLong("320filesize", 0L)
      val h320 = raw.optString("320hash", "")
      if (f320 > 0L && h320.isNotBlank()) quals.add(QualityInfo("320k", formatFileSize(f320), h320))
      val fSq = raw.optLong("sqfilesize", 0L)
      val hSq = raw.optString("sqhash", "")
      if (fSq > 0L && hSq.isNotBlank()) quals.add(QualityInfo("flac", formatFileSize(fSq), hSq))
      val fHi = raw.optLong("filesize_high", 0L)
      val hHi = raw.optString("hash_high", "")
      if (fHi > 0L && hHi.isNotBlank()) quals.add(QualityInfo("flac24bit", formatFileSize(fHi), hHi))

      val durSec = raw.optInt("duration", 0)
      val rawName = raw.optString("songname_original", "").ifBlank { raw.optString("songname", "") }
      return MusicTrack(
        id = buildTrackId(audioId, hash),
        source = "kg",
        songId = audioId,
        name = SdkCryptoUtils.decodeHtmlEntities(rawName),
        singer = SdkCryptoUtils.decodeHtmlEntities(raw.optString("singername", "")),
        albumName = SdkCryptoUtils.decodeHtmlEntities(raw.optString("album_name", "")),
        albumId = raw.opt("album_id")?.toString()?.takeIf { it.isNotBlank() && it != "0" },
        interval = if (durSec > 0) formatPlayTime(durSec.toDouble()) else "",
        durationSec = durSec.toDouble(),
        img = extractKgCover(raw),
        qualities = quals,
        hash = hash,
      )
    }
  }

  override suspend fun searchMusic(keyword: String, page: Int, limit: Int): SearchMusicResult {
    var lastErr: Exception? = null
    for (attempt in 0..2) {
      try {
        val url = "https://songsearch.kugou.com/song_search_v2?keyword=${SdkCryptoUtils.urlEncode(keyword)}" +
          "&page=$page&pagesize=$limit&userid=0&clientver=11451&platform=AndroidFilter&filter=2" +
          "&iscorrection=1&privilege_filter=0&area_code=1"
        val body = JSONObject(SdkHttp.getText(url).body)
        if (body.optInt("error_code", -1) != 0) continue
        val data = body.optJSONObject("data") ?: JSONObject()
        val rawLists = data.optJSONArray("lists") ?: JSONArray()
        val seen = HashSet<String>()
        val tracks = ArrayList<MusicTrack>(rawLists.length())
        for (i in 0 until rawLists.length()) {
          val item = rawLists.optJSONObject(i) ?: continue
          parseSearchTrack(item)?.let { t ->
            if (seen.add(t.id)) tracks.add(t)
          }
          val grp = item.optJSONArray("Grp") ?: continue
          for (j in 0 until grp.length()) {
            val child = grp.optJSONObject(j) ?: continue
            parseSearchTrack(child)?.let { ct ->
              if (seen.add(ct.id)) tracks.add(ct)
            }
          }
        }
        if (tracks.isEmpty() && page == 1) {
          val fallback = searchMusicMobileFallback(keyword, page, limit)
          if (fallback != null && fallback.list.isNotEmpty()) return fallback
        }
        val total = data.optInt("total", tracks.size)
        return SearchMusicResult(
          source = "kg",
          list = tracks,
          total = total,
          page = page,
          limit = limit,
          allPage = ceil(total.toDouble() / limit.coerceAtLeast(1)).toInt().coerceAtLeast(1),
        )
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        lastErr = e
      }
    }
    searchMusicMobileFallback(keyword, page, limit)?.let { return it }
    throw lastErr ?: IllegalStateException("Kugou search failed")
  }

  private suspend fun searchMusicMobileFallback(keyword: String, page: Int, limit: Int): SearchMusicResult? {
    return try {
      val url = "http://mobilecdn.kugou.com/api/v3/search/song?format=json" +
        "&keyword=${SdkCryptoUtils.urlEncode(keyword)}&page=$page&pagesize=$limit&showtype=1"
      val body = JSONObject(SdkHttp.getText(url).body)
      if (body.optInt("errcode", -1) != 0) return null
      val data = body.optJSONObject("data") ?: JSONObject()
      val info = data.optJSONArray("info") ?: JSONArray()
      val seen = HashSet<String>()
      val tracks = ArrayList<MusicTrack>(info.length())
      for (i in 0 until info.length()) {
        val item = info.optJSONObject(i) ?: continue
        parseMobileSearchTrack(item)?.let { t ->
          if (seen.add(t.id)) tracks.add(t)
        }
        val group = item.optJSONArray("group") ?: continue
        for (j in 0 until group.length()) {
          val child = group.optJSONObject(j) ?: continue
          parseMobileSearchTrack(child)?.let { ct ->
            if (seen.add(ct.id)) tracks.add(ct)
          }
        }
      }
      val total = data.optInt("total", tracks.size)
      SearchMusicResult(
        source = "kg",
        list = tracks,
        total = total,
        page = page,
        limit = limit,
        allPage = ceil(total.toDouble() / limit.coerceAtLeast(1)).toInt().coerceAtLeast(1),
      )
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Exception) {
      null
    }
  }

  override suspend fun getHotSearch(): List<String> {
    val resp = SdkHttp.getText(
      "http://gateway.kugou.com/api/v3/search/hot_tab?signature=ee44edb9d7155821412d220bcaf509dd&appid=1005&clientver=10026&plat=0",
      headers = mapOf(
        "dfid" to "1ssiv93oVqMp27cirf2CvoF1",
        "mid" to "156798703528610303473757548878786007104",
        "clienttime" to "1584257267",
        "x-router" to "msearch.kugou.com",
        "user-agent" to "Android9-AndroidPhone-10020-130-0-searchrecommendprotocol-wifi",
        "kg-rc" to "1",
      ),
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optInt("errcode", -1) != 0) {
      throw IllegalStateException("获取热搜词失败")
    }
    val list = body.optJSONObject("data")?.optJSONArray("list") ?: return emptyList()
    val out = ArrayList<String>()
    for (i in 0 until list.length()) {
      val kws = list.optJSONObject(i)?.optJSONArray("keywords") ?: continue
      for (j in 0 until kws.length()) {
        val w = kws.optJSONObject(j)?.optString("keyword", "").orEmpty().trim()
        if (w.isNotEmpty()) out.add(SdkCryptoUtils.decodeHtmlEntities(w))
      }
    }
    return out
  }

  override suspend fun getSearchTips(keyword: String): List<String> {
    val clean = keyword.trim()
    if (clean.isEmpty()) return emptyList()
    val url = "https://searchtip.kugou.com/getSearchTip?MusicTipCount=10&keyword=${SdkCryptoUtils.urlEncode(clean)}"
    val resp = SdkHttp.getText(
      url = url,
      headers = mapOf("Referer" to "https://www.kugou.com/"),
    )
    if (resp.statusCode != 200) return emptyList()
    return parseSearchTipsResponse(resp.body, limit = 10)
  }

  override suspend fun getLeaderboards(): List<LeaderboardItem> = LEADERBOARDS

  override suspend fun getLeaderboardDetail(bangId: String, page: Int): LeaderboardDetailResult {
    val cleanId = bangId.removePrefix("kg__")
    val limit = 100
    val url = "http://mobilecdnbj.kugou.com/api/v3/rank/song?version=9108&ranktype=1&plat=0" +
      "&pagesize=$limit&area_code=1&page=$page&rankid=$cleanId&with_res_tag=0&show_portrait_mv=1"
    val body = JSONObject(SdkHttp.getText(url).body)
    if (body.optInt("errcode", -1) != 0) throw IllegalStateException("Kugou chart failed")
    val data = body.optJSONObject("data") ?: JSONObject()
    val info = data.optJSONArray("info") ?: JSONArray()
    val tracks = ArrayList<MusicTrack>(info.length())
    for (i in 0 until info.length()) {
      val item = info.optJSONObject(i) ?: continue
      val hash = item.optString("hash", "").trim()
      val audioId = item.opt("audio_id")?.toString()?.trim().orEmpty()
      if (hash.isEmpty() || audioId.isEmpty()) continue
      val quals = ArrayList<QualityInfo>()
      val f128 = item.optLong("filesize", 0L)
      if (f128 > 0L) quals.add(QualityInfo("128k", formatFileSize(f128), hash))
      val f320 = item.optLong("320filesize", 0L)
      val h320 = item.optString("320hash", "")
      if (f320 > 0L && h320.isNotBlank()) quals.add(QualityInfo("320k", formatFileSize(f320), h320))
      val fSq = item.optLong("sqfilesize", 0L)
      val hSq = item.optString("sqhash", "")
      if (fSq > 0L && hSq.isNotBlank()) quals.add(QualityInfo("flac", formatFileSize(fSq), hSq))
      val fHi = item.optLong("filesize_high", 0L)
      val hHi = item.optString("hash_high", "")
      if (fHi > 0L && hHi.isNotBlank()) quals.add(QualityInfo("flac24bit", formatFileSize(fHi), hHi))
      val durSec = item.optInt("duration", 0)
      tracks.add(
        MusicTrack(
          id = buildTrackId(audioId, hash),
          source = "kg",
          songId = audioId,
          name = SdkCryptoUtils.decodeHtmlEntities(item.optString("songname")),
          singer = joinKey(item.optJSONArray("authors"), "author_name"),
          albumName = SdkCryptoUtils.decodeHtmlEntities(item.optString("remark")),
          albumId = item.opt("album_id")?.toString()?.takeIf { it.isNotBlank() && it != "0" },
          interval = if (durSec > 0) formatPlayTime(durSec.toDouble()) else "",
          durationSec = durSec.toDouble(),
          img = extractKgCover(item),
          qualities = quals,
          hash = hash,
        ),
      )
    }
    return LeaderboardDetailResult("kg", tracks, data.optInt("total", tracks.size), page, limit)
  }

  override suspend fun getSongListTags(): SongListTagsResult {
    val body = JSONObject(SdkHttp.getText("http://www2.kugou.kugou.com/yueku/v9/special/getSpecial?is_smarty=1&").body)
    if (body.optInt("status", 0) != 1) throw IllegalStateException("Failed to load kg tags")
    val data = body.optJSONObject("data") ?: JSONObject()

    val hotObj = data.optJSONObject("hotTag")
    val hotTags = ArrayList<SongListTag>()
    if (hotObj != null && hotObj.optInt("status", 0) == 1) {
      val hd = hotObj.optJSONObject("data") ?: JSONObject()
      val keys = hd.keys()
      while (keys.hasNext()) {
        val tag = hd.optJSONObject(keys.next()) ?: continue
        val sid = tag.opt("special_id")?.toString().orEmpty()
        val sname = tag.optString("special_name")
        if (sid.isNotBlank() && sname.isNotBlank()) {
          hotTags.add(SongListTag(id = sid, name = sname, source = "kg"))
        }
      }
    }

    val tagsObj = data.optJSONObject("tagids") ?: JSONObject()
    val groups = ArrayList<SongListTagGroup>()
    val gKeys = tagsObj.keys()
    while (gKeys.hasNext()) {
      val groupName = gKeys.next()
      val arr = tagsObj.optJSONObject(groupName)?.optJSONArray("data") ?: continue
      val sub = List(arr.length()) { i ->
        val t = arr.optJSONObject(i) ?: return@List null
        SongListTag(
          id = t.opt("id")?.toString().orEmpty(),
          name = t.optString("name"),
          parentId = t.opt("parent_id")?.toString().orEmpty(),
          parentName = t.optString("pname"),
          source = "kg",
        )
      }.filterNotNull()
      groups.add(SongListTagGroup(name = groupName, list = sub, source = "kg"))
    }
    return SongListTagsResult(groups, hotTags, "kg")
  }

  override suspend fun getSongLists(sortId: String, tagId: String, page: Int): SongListPageResult {
    val sortCode = when (sortId) {
      "recommend" -> "5"
      "hot" -> "6"
      "new" -> "7"
      "hot_collect" -> "3"
      "rise" -> "8"
      else -> sortId.takeIf { it.all(Char::isDigit) } ?: "6"
    }
    val url = "http://www2.kugou.kugou.com/yueku/v9/special/getSpecial?is_ajax=1&cdn=cdn&t=$sortCode&c=$tagId&p=$page"
    val body = JSONObject(SdkHttp.getText(url).body)
    if (body.optInt("status", 0) != 1) throw IllegalStateException("Failed to load kg songlists")
    val arr = body.optJSONArray("special_db") ?: JSONArray()
    val items = List(arr.length()) { i ->
      val it = arr.optJSONObject(i) ?: return@List null
      val pcStr = it.opt("total_play_count")?.toString()?.takeIf { s -> s.isNotBlank() && s != "0" }
        ?: formatPlayCount(it.optLong("play_count", 0L))
      SongListItem(
        id = "id_" + it.opt("specialid")?.toString().orEmpty(),
        name = SdkCryptoUtils.decodeHtmlEntities(it.optString("specialname")),
        author = it.optString("nickname"),
        img = normalizeKgCover(it.optString("img").takeIf { s -> s.isNotBlank() } ?: it.optString("imgurl")),
        playCount = pcStr,
        time = it.optString("publish_time").ifBlank { it.optString("publishtime") },
        total = it.optInt("songcount", 0),
        desc = it.optString("intro").takeIf { s -> s.isNotBlank() },
        source = "kg",
      )
    }.filterNotNull()
    return SongListPageResult(items, 9999, page, 30, "kg")
  }

  private suspend fun fetchMusicInfosByHashes(hashes: List<String>): List<MusicTrack> = coroutineScope {
    val dedup = hashes.distinct().filter { it.isNotBlank() }
    val chunks = dedup.chunked(100)
    val url = "http://gateway.kugou.com/v2/album_audio/audio"
    val headers = mapOf(
      "KG-THash" to "13a3164",
      "KG-RC" to "1",
      "KG-Fake" to "0",
      "KG-RF" to "00869891",
      "User-Agent" to "Android712-AndroidPhone-11451-376-0-FeeCacheUpdate-wifi",
      "x-router" to "kmr.service.kugou.com",
    )
    val results = chunks.map { chunk ->
      async {
        val payload = JSONObject().apply {
          put("area_code", "1")
          put("show_privilege", 1)
          put("show_album_info", "1")
          put("is_publish", "")
          put("appid", 1005)
          put("clientver", 11451)
          put("mid", "1")
          put("dfid", "-")
          put("clienttime", System.currentTimeMillis())
          put("key", "OIlwieks28dk2k092lksi2UIkp")
          put("fields", "album_info,author_name,audio_info,ori_audio_name,base,songname,trans_param")
          put("data", JSONArray(chunk.map { h -> JSONObject().put("hash", h) }))
        }.toString()
        val body = JSONObject(SdkHttp.postJson(url, payload, headers).body)
        body.optJSONArray("data") ?: JSONArray()
      }
    }.awaitAll()

    val seenIds = HashSet<String>()
    val tracks = ArrayList<MusicTrack>()
    for (batch in results) {
      for (i in 0 until batch.length()) {
        val item = batch.optJSONArray(i)?.optJSONObject(0) ?: batch.optJSONObject(i) ?: continue
        val audioInfo = item.optJSONObject("audio_info") ?: continue
        val audioId = audioInfo.opt("audio_id")?.toString()?.trim().orEmpty()
        val hash = audioInfo.optString("hash", "").trim()
        if (audioId.isEmpty() || hash.isEmpty() || !seenIds.add(audioId)) continue

        val quals = ArrayList<QualityInfo>()
        val s128 = audioInfo.optString("filesize", "0").toLongOrNull() ?: 0L
        if (s128 > 0L) quals.add(QualityInfo("128k", formatFileSize(s128), hash))
        val s320 = audioInfo.optString("filesize_320", "0").toLongOrNull() ?: 0L
        val h320 = audioInfo.optString("hash_320", "")
        if (s320 > 0L && h320.isNotBlank()) quals.add(QualityInfo("320k", formatFileSize(s320), h320))
        val sFlac = audioInfo.optString("filesize_flac", "0").toLongOrNull() ?: 0L
        val hFlac = audioInfo.optString("hash_flac", "")
        if (sFlac > 0L && hFlac.isNotBlank()) quals.add(QualityInfo("flac", formatFileSize(sFlac), hFlac))
        val sHigh = audioInfo.optString("filesize_high", "0").toLongOrNull() ?: 0L
        val hHigh = audioInfo.optString("hash_high", "")
        if (sHigh > 0L && hHigh.isNotBlank()) quals.add(QualityInfo("flac24bit", formatFileSize(sHigh), hHigh))

        val durMs = audioInfo.optString("timelength", "0").toLongOrNull() ?: 0L
        val albumInfo = item.optJSONObject("album_info")
        tracks.add(
          MusicTrack(
            id = buildTrackId(audioId, hash),
            source = "kg",
            songId = audioId,
            name = SdkCryptoUtils.decodeHtmlEntities(item.optString("songname")),
            singer = SdkCryptoUtils.decodeHtmlEntities(item.optString("author_name")),
            albumName = SdkCryptoUtils.decodeHtmlEntities(albumInfo?.optString("album_name").orEmpty()),
            albumId = albumInfo?.opt("album_id")?.toString()?.takeIf { it.isNotBlank() && it != "0" },
            interval = if (durMs > 0L) formatPlayTime(durMs / 1000.0) else "",
            durationSec = durMs / 1000.0,
            img = extractKgCover(item),
            qualities = quals,
            hash = hash,
          ),
        )
      }
    }
    tracks
  }

  override suspend fun getSongListDetail(id: String, page: Int): SongListDetailResult {
    var specialId = id.trim()
    if (specialId.contains("special/single/")) {
      specialId = LIST_DETAIL_LINK_RXP.replace(specialId, "$1")
    } else if (specialId.startsWith("id_")) {
      specialId = specialId.removePrefix("id_")
    }
    val html = SdkHttp.getText("http://www2.kugou.kugou.com/yueku/v9/special/single/$specialId-5-9999.html").body
    val dataMatch = LIST_DATA_RXP.find(html) ?: throw IllegalStateException("Failed to parse kg playlist")
    val rawArr = JSONArray(dataMatch.groupValues[1])
    val hashes = List(rawArr.length()) { i -> rawArr.optJSONObject(i)?.optString("hash", "").orEmpty() }
    val tracks = fetchMusicInfosByHashes(hashes)
    val infoMatch = LIST_INFO_RXP.find(html)
    val name = infoMatch?.groupValues?.getOrNull(1)?.let(SdkCryptoUtils::decodeHtmlEntities).orEmpty()
    val pic = infoMatch?.groupValues?.getOrNull(2)?.takeIf { it.isNotBlank() }

    val descPrefix = "<div class=\"pc_specail_text pc_singer_tab_content\" id=\"specailIntroduceWrap\">"
    val dIdx = html.indexOf(descPrefix)
    val desc = if (dIdx >= 0) {
      val after = html.substring(dIdx + descPrefix.length)
      val end = after.indexOf("</div>")
      if (end >= 0) SdkCryptoUtils.decodeHtmlEntities(after.substring(0, end)).trim() else null
    } else null

    return SongListDetailResult(
      list = tracks,
      page = 1,
      limit = 10000,
      total = tracks.size,
      source = "kg",
      info = SongListDetailInfo(name = name, img = pic, desc = desc, author = "", playCount = null),
    )
  }

  override suspend fun searchSongLists(keyword: String, page: Int, limit: Int): SongListPageResult {
    val resp = SdkHttp.getText(
      "http://msearchretry.kugou.com/api/v3/search/special?keyword=${SdkCryptoUtils.urlEncode(keyword)}" +
        "&page=$page&pagesize=$limit&showtype=10&filter=0&version=7910&sver=2",
    )
    val body = JSONObject(resp.body)
    if (body.optInt("errcode", -1) != 0) throw IllegalStateException("Failed to search kg songlists")
    val data = body.optJSONObject("data") ?: JSONObject()
    val arr = data.optJSONArray("info") ?: JSONArray()
    val items = List(arr.length()) { i ->
      val it = arr.optJSONObject(i) ?: return@List null
      SongListItem(
        id = "id_" + it.opt("specialid")?.toString().orEmpty(),
        name = SdkCryptoUtils.decodeHtmlEntities(it.optString("specialname")),
        author = it.optString("nickname"),
        img = it.optString("imgurl").replace("{size}", "240").takeIf { s -> s.isNotBlank() },
        playCount = formatPlayCount(it.optLong("playcount", 0L)),
        time = it.optString("publishtime"),
        total = it.optInt("songcount", 0),
        desc = it.optString("intro").takeIf { s -> s.isNotBlank() },
        source = "kg",
      )
    }.filterNotNull()
    return SongListPageResult(items, data.optInt("total", items.size), page, limit, "kg")
  }

  override suspend fun getLyric(track: MusicTrack): LyricInfo {
    val hash = track.hash ?: track.qualities.firstOrNull { !it.hash.isNullOrBlank() }?.hash
      ?: throw IllegalStateException("Missing kg hash")
    val timeMs = (if (track.durationSec > 0.0) {
      (track.durationSec * 1000.0).toLong()
    } else {
      (parseIntervalToSeconds(track.interval) * 1000.0).toLong()
    }).coerceAtLeast(0L)
    val searchUrl = "http://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=${SdkCryptoUtils.urlEncode(track.name)}" +
      "&hash=$hash&timelength=$timeMs&lrctxt=1"
    val searchResp = JSONObject(SdkHttp.getText(searchUrl, LYRIC_HEADERS).body)
    val cand = searchResp.optJSONArray("candidates")?.optJSONObject(0)
      ?: throw IllegalStateException("Get lyric failed")
    val lid = cand.optString("id")
    val accessKey = cand.optString("accesskey")
    val fmt = if (cand.optInt("krctype") == 1 && cand.optInt("contenttype") != 1) "krc" else "lrc"

    val dlUrl = "http://lyrics.kugou.com/download?ver=1&client=pc&id=$lid&accesskey=$accessKey&fmt=$fmt&charset=utf8"
    val dlResp = JSONObject(SdkHttp.getText(dlUrl, LYRIC_HEADERS).body)
    val content = dlResp.optString("content", "")
    if (content.isBlank()) throw IllegalStateException("Get lyric failed")
    return when (dlResp.optString("fmt")) {
      "krc" -> {
        val raw = KgCrypto.decodeKrcLyric(content)
        KgCrypto.parseKrcLyric(raw)
      }
      "lrc" -> {
        val plain = String(Base64.getMimeDecoder().decode(content.trim()), StandardCharsets.UTF_8)
        LyricInfo(lyric = plain)
      }
      else -> throw IllegalStateException("Unsupported kg lyric fmt")
    }
  }

  override suspend fun getComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult =
    fetchComments(track, "newest", page, limit)

  override suspend fun getHotComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult =
    fetchComments(track, "topliked", page, limit)

  private suspend fun fetchComments(track: MusicTrack, endpoint: String, page: Int, limit: Int): CommentPageResult {
    val hash = track.hash ?: track.qualities.firstOrNull()?.hash.orEmpty()
    val ts = System.currentTimeMillis()
    val params = "dfid=0&mid=16249512204336365674023395779019&clienttime=$ts&uuid=0" +
      "&extdata=$hash&appid=1005&code=fc4be23b4e972707f36b8a828a93ba8a&schash=$hash" +
      "&clientver=11409&p=$page&clienttoken=&pagesize=$limit&ver=10&kugouid=0"
    val sig = KgCrypto.signatureParams(params)
    val resp = SdkHttp.getText(
      "http://m.comment.service.kugou.com/r/v1/rank/$endpoint?$params&signature=$sig",
      headers = mapOf(
        "User-Agent" to "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/107.0.0.0 Safari/537.36 Edg/107.0.1418.24",
      ),
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optInt("err_code", -1) != 0) throw IllegalStateException("获取评论失败")
    val total = body.optInt("count", 0)
    val arr = body.optJSONArray("list") ?: JSONArray()
    val parser = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    val comments = List(arr.length()) { i ->
      val it = arr.optJSONObject(i) ?: return@List null
      var content = it.optString("content")
      val atList = it.optJSONArray("atlist")
      if (atList != null) {
        for (j in 0 until atList.length()) {
          val atObj = atList.optJSONObject(j) ?: continue
          content = content.replace("[at=${atObj.opt("id")}]", "@${atObj.optString("name")} ")
        }
      }
      val addTime = it.optString("addtime")
      val tMs = try { parser.parse(addTime)?.time ?: 0L } catch (_: Exception) { 0L }
      val node = CommentItem(
        id = it.opt("id")?.toString().orEmpty(),
        text = SdkCryptoUtils.decodeHtmlEntities(content),
        timeMs = tMs,
        timeStr = if (tMs > 0L) formatter.format(Date(tMs)) else addTime,
        location = it.optString("location").takeIf { s -> s.isNotBlank() },
        userName = it.optString("user_name"),
        avatar = it.optString("user_pic").takeIf { s -> s.isNotBlank() },
        likedCount = it.optJSONObject("like")?.optInt("likenum", 0),
      )
      val pContent = it.optString("pcontent", "")
      if (pContent.isNotBlank()) {
        CommentItem(
          id = node.id,
          text = SdkCryptoUtils.decodeHtmlEntities(pContent),
          timeMs = 0L,
          timeStr = "",
          location = null,
          userName = it.optString("puser"),
          avatar = null,
          likedCount = null,
          reply = listOf(node),
        )
      } else {
        node
      }
    }.filterNotNull()
    return CommentPageResult("kg", comments, total, page, limit, ceil(total.toDouble() / limit.coerceAtLeast(1)).toInt().coerceAtLeast(1))
  }

  override suspend fun getPicUrl(track: MusicTrack): String? {
    if (!track.img.isNullOrBlank()) return track.img
    val audioId = if (track.songId.length == 32 && track.id.contains('_')) {
      track.id.substringBefore('_')
    } else {
      track.songId
    }
    val hash = track.hash ?: track.qualities.firstOrNull()?.hash.orEmpty()
    val payload = JSONObject().apply {
      put("appid", 1001)
      put("area_code", "1")
      put("behavior", "play")
      put("clientver", "9020")
      put("need_hash_offset", 1)
      put("relate", 1)
      put("resource", JSONArray().put(JSONObject().apply {
        put("album_audio_id", audioId)
        put("album_id", track.albumId ?: "")
        put("hash", hash)
        put("id", 0)
        put("name", "${track.singer} - ${track.name}.mp3")
        put("type", "audio")
      }))
      put("token", "")
      put("userid", 2626431536L)
      put("vip", 1)
    }.toString()
    val body = JSONObject(SdkHttp.postJson("http://media.store.kugou.com/v1/get_res_privilege", payload, LYRIC_HEADERS).body)
    if (body.optInt("error_code", -1) != 0) return null
    val info = body.optJSONArray("data")?.optJSONObject(0)?.optJSONObject("info") ?: return null
    val image = info.optString("image", "")
    val size0 = info.optJSONArray("imgsize")?.optString(0).orEmpty()
    val targetSize = size0.toIntOrNull() ?: 400
    return normalizeKgCover(image, targetSize)
  }
}
