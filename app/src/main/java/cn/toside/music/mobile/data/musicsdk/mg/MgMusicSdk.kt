package cn.toside.music.mobile.data.musicsdk.mg

import cn.toside.music.mobile.data.musicsdk.common.CommentItem
import cn.toside.music.mobile.data.musicsdk.common.CommentPageResult
import cn.toside.music.mobile.data.musicsdk.common.LeaderboardDetailResult
import cn.toside.music.mobile.data.musicsdk.common.LeaderboardItem
import cn.toside.music.mobile.data.musicsdk.common.LyricInfo
import cn.toside.music.mobile.data.musicsdk.common.MusicPlatformSdk
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.musicsdk.common.QualityInfo
import cn.toside.music.mobile.data.musicsdk.common.SdkCryptoUtils
import cn.toside.music.mobile.data.musicsdk.common.SdkHttp
import cn.toside.music.mobile.data.musicsdk.common.SearchMusicResult
import cn.toside.music.mobile.data.musicsdk.common.SongListDetailInfo
import cn.toside.music.mobile.data.musicsdk.common.SongListDetailResult
import cn.toside.music.mobile.data.musicsdk.common.SongListItem
import cn.toside.music.mobile.data.musicsdk.common.SongListPageResult
import cn.toside.music.mobile.data.musicsdk.common.SongListTag
import cn.toside.music.mobile.data.musicsdk.common.SongListTagGroup
import cn.toside.music.mobile.data.musicsdk.common.SongListTagsResult
import cn.toside.music.mobile.data.musicsdk.common.formatFileSize
import cn.toside.music.mobile.data.musicsdk.common.formatPlayCount
import cn.toside.music.mobile.data.musicsdk.common.formatPlayTime
import cn.toside.music.mobile.data.musicsdk.common.parseIntervalToSeconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil

/**
 * Pure Kotlin Migu Music (`mg`) SDK ported 1:1 from `dev:src/utils/musicSdk/mg/`.
 */
class MgMusicSdk : MusicPlatformSdk {
  override val sourceId: String = "mg"

  private val lastCommentIds = ConcurrentHashMap<String, String>()

  companion object {
    private const val ANDROID_SEARCH_UA =
      "Mozilla/5.0 (Linux; U; Android 11.0.0; zh-cn; MI 11 Build/OPR1.170623.032) AppleWebKit/534.30 (KHTML, like Gecko) Version/4.0 Mobile Safari/534.30"
    private const val IOS_HEADERS_UA =
      "Mozilla/5.0 (iPhone; CPU iPhone OS 13_2_3 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/13.0.3 Mobile/15E148 Safari/604.1"
    private val PLAYLIST_HEADERS = mapOf(
      "User-Agent" to IOS_HEADERS_UA,
      "Referer" to "https://m.music.migu.cn/",
    )
    private val LYRIC_HEADERS = mapOf(
      "Referer" to "https://app.c.nf.migu.cn/",
      "User-Agent" to "Mozilla/5.0 (Linux; Android 5.1.1; Nexus 6 Build/LYZ28E) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/59.0.3071.115 Mobile Safari/537.36",
      "channel" to "0146921",
    )
    private val LENGTH_TAIL_RXP = Regex("""(\d\d:\d\d)$""")
    private val LIST_LINK_RXP = Regex("""^.+/playlist/(\d+)(?:\?.*|&.*$|#.*$|$)""")
    private val LIST_SHARE_ID_RXP = Regex("""(?:playlistId|id)=(\d+)""")

    internal fun extractMiguPlaylistId(raw: String): String? {
      val trimmed = raw.trim()
      LIST_SHARE_ID_RXP.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
      LIST_LINK_RXP.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
      return null
    }

    val LEADERBOARDS: List<LeaderboardItem> = listOf(
      "27553319" to "新歌榜",
      "27186466" to "热歌榜",
      "27553408" to "原创榜",
      "75959118" to "音乐风向榜",
      "76557036" to "彩铃分贝榜",
      "76557745" to "会员臻爱榜",
      "23189800" to "港台榜",
      "23189399" to "内地榜",
      "19190036" to "欧美榜",
      "83176390" to "国风金曲榜",
    ).map { (bangId, name) -> LeaderboardItem("mg__$bangId", name, bangId, "mg") }

    private fun joinNames(arr: JSONArray?): String {
      if (arr == null) return ""
      val names = ArrayList<String>(arr.length())
      for (i in 0 until arr.length()) {
        val name = arr.optJSONObject(i)?.optString("name", "").orEmpty().trim()
        if (name.isNotEmpty()) names.add(SdkCryptoUtils.decodeHtmlEntities(name))
      }
      return names.joinToString("、")
    }

    private fun mapFormats(arr: JSONArray?, isSearchFormat: Boolean): List<QualityInfo> {
      if (arr == null) return emptyList()
      val quals = ArrayList<QualityInfo>(arr.length())
      for (i in 0 until arr.length()) {
        val f = arr.optJSONObject(i) ?: continue
        val fmtType = f.optString("formatType", "")
        val bytes = if (isSearchFormat) {
          f.opt("asize")?.toString()?.toLongOrNull()
            ?: f.opt("isize")?.toString()?.toLongOrNull()
            ?: f.opt("size")?.toString()?.toLongOrNull()
            ?: f.opt("androidSize")?.toString()?.toLongOrNull()
        } else {
          f.opt("size")?.toString()?.toLongOrNull()
            ?: f.opt("androidSize")?.toString()?.toLongOrNull()
            ?: f.opt("asize")?.toString()?.toLongOrNull()
            ?: f.opt("isize")?.toString()?.toLongOrNull()
        }
        val sizeStr = formatFileSize(bytes)
        when (fmtType) {
          "PQ" -> quals.add(QualityInfo("128k", sizeStr))
          "HQ" -> quals.add(QualityInfo("320k", sizeStr))
          "SQ" -> quals.add(QualityInfo("flac", sizeStr))
          "ZQ", "ZQ24" -> quals.add(QualityInfo("flac24bit", sizeStr))
        }
      }
      return quals
    }

    internal fun normalizeMiguImg(raw: String?): String? {
      val trimmed = raw?.trim().orEmpty()
      if (trimmed.isEmpty()) return null
      val resolved = when {
        trimmed.startsWith("https://") -> trimmed
        trimmed.startsWith("http://d.musicapp.migu.cn") -> trimmed.replaceFirst("http://", "https://")
        trimmed.startsWith("http://") -> trimmed
        trimmed.startsWith("/") -> "https://d.musicapp.migu.cn$trimmed"
        else -> return null
      }
      return resolved
    }

    internal fun parseSearchTrack(data: JSONObject): MusicTrack? {
      val songId = data.optString("songId", "").trim()
      val copyrightId = data.optString("copyrightId", "").trim()
      if (songId.isEmpty() || copyrightId.isEmpty()) return null
      val img = normalizeMiguImg(data.optString("img3").ifBlank { data.optString("img2").ifBlank { data.optString("img1") } })
      val durSec = data.optInt("duration", 0)
      return MusicTrack(
        id = "mg_$songId",
        source = "mg",
        songId = songId,
        name = SdkCryptoUtils.decodeHtmlEntities(data.optString("name")),
        singer = joinNames(data.optJSONArray("singerList")),
        albumName = SdkCryptoUtils.decodeHtmlEntities(data.optString("album")),
        albumId = data.optString("albumId").takeIf { it.isNotBlank() },
        interval = if (durSec > 0) formatPlayTime(durSec.toDouble()) else "",
        durationSec = durSec.toDouble(),
        img = img,
        qualities = mapFormats(data.optJSONArray("audioFormats"), isSearchFormat = true),
        copyrightId = copyrightId,
        lrcUrl = data.optString("lrcUrl").takeIf { it.isNotBlank() },
        mrcUrl = data.optString("mrcurl").takeIf { it.isNotBlank() },
        trcUrl = data.optString("trcUrl").takeIf { it.isNotBlank() },
      )
    }

    private fun parseResourceInfoList(arr: JSONArray?): List<MusicTrack> {
      if (arr == null) return emptyList()
      val seen = HashSet<String>()
      val tracks = ArrayList<MusicTrack>(arr.length())
      for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val songId = item.optString("songId", "").trim()
        if (songId.isEmpty() || !seen.add(songId)) continue
        val lengthStr = item.optString("length", "")
        val interval = LENGTH_TAIL_RXP.find(lengthStr)?.groupValues?.getOrNull(1).orEmpty()
        val img = normalizeMiguImg(item.optJSONArray("albumImgs")?.optJSONObject(0)?.optString("img"))
        tracks.add(
          MusicTrack(
            id = "mg_$songId",
            source = "mg",
            songId = songId,
            name = SdkCryptoUtils.decodeHtmlEntities(item.optString("songName")),
            singer = joinNames(item.optJSONArray("artists")),
            albumName = SdkCryptoUtils.decodeHtmlEntities(item.optString("album")),
            albumId = item.optString("albumId").takeIf { it.isNotBlank() },
            interval = interval,
            durationSec = parseIntervalToSeconds(interval),
            img = img,
            qualities = mapFormats(item.optJSONArray("newRateFormats"), isSearchFormat = false),
            copyrightId = item.optString("copyrightId").takeIf { it.isNotBlank() },
            lrcUrl = item.optString("lrcUrl").takeIf { it.isNotBlank() },
            mrcUrl = item.optString("mrcUrl").takeIf { it.isNotBlank() },
            trcUrl = item.optString("trcUrl").takeIf { it.isNotBlank() },
          ),
        )
      }
      return tracks
    }

    private fun parseV5SongListTracks(arr: JSONArray?): List<MusicTrack> {
      if (arr == null) return emptyList()
      val seen = HashSet<String>()
      val tracks = ArrayList<MusicTrack>(arr.length())
      for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val songId = item.optString("songId", "").trim()
        if (songId.isEmpty() || !seen.add(songId)) continue
        val durSec = item.optInt("duration", 0)
        val img = normalizeMiguImg(item.optString("img3").ifBlank { item.optString("img2").ifBlank { item.optString("img1") } })
        tracks.add(
          MusicTrack(
            id = "mg_$songId",
            source = "mg",
            songId = songId,
            name = SdkCryptoUtils.decodeHtmlEntities(item.optString("songName")),
            singer = joinNames(item.optJSONArray("singerList")),
            albumName = SdkCryptoUtils.decodeHtmlEntities(item.optString("album")),
            albumId = item.optString("albumId").takeIf { it.isNotBlank() },
            interval = if (durSec > 0) formatPlayTime(durSec.toDouble()) else "",
            durationSec = durSec.toDouble(),
            img = img,
            qualities = mapFormats(item.optJSONArray("audioFormats"), isSearchFormat = true),
            copyrightId = item.optString("copyrightId").takeIf { it.isNotBlank() },
            lrcUrl = item.optString("lrcUrl").takeIf { it.isNotBlank() },
            mrcUrl = item.optString("mrcUrl").takeIf { it.isNotBlank() },
            trcUrl = item.optString("trcUrl").takeIf { it.isNotBlank() },
          ),
        )
      }
      return tracks
    }
  }

  private fun searchHeaders(time: String, sign: String, deviceId: String): Map<String, String> = mapOf(
    "uiVersion" to "A_music_3.6.1",
    "deviceId" to deviceId,
    "timestamp" to time,
    "sign" to sign,
    "channel" to "0146921",
    "User-Agent" to ANDROID_SEARCH_UA,
  )

  override suspend fun searchMusic(keyword: String, page: Int, limit: Int): SearchMusicResult {
    val ts = System.currentTimeMillis().toString()
    val (sign, deviceId) = MgCrypto.createSearchSignature(ts, keyword)
    val url = "https://jadeite.migu.cn/music_search/v3/search/searchAll?isCorrect=0&isCopyright=1" +
      "&searchSwitch=%7B%22song%22%3A1%2C%22album%22%3A0%2C%22singer%22%3A0%2C%22tagSong%22%3A1" +
      "%2C%22mvSong%22%3A0%2C%22bestShow%22%3A1%2C%22songlist%22%3A0%2C%22lyricSong%22%3A0%7D" +
      "&pageSize=$limit&text=${SdkCryptoUtils.urlEncode(keyword)}&pageNo=$page&sort=0&sid=USS"
    val body = JSONObject(SdkHttp.getText(url, searchHeaders(ts, sign, deviceId)).body)
    if (body.optString("code") != "000000") {
      throw IllegalStateException(body.optString("info", "搜索失败"))
    }
    val songResult = body.optJSONObject("songResultData") ?: JSONObject()
    val resultList = songResult.optJSONArray("resultList") ?: JSONArray()
    val seen = HashSet<String>()
    val tracks = ArrayList<MusicTrack>()
    for (i in 0 until resultList.length()) {
      val group = resultList.optJSONArray(i) ?: continue
      for (j in 0 until group.length()) {
        val data = group.optJSONObject(j) ?: continue
        val cid = data.optString("copyrightId", "")
        if (cid.isEmpty() || !seen.add(cid)) continue
        parseSearchTrack(data)?.let(tracks::add)
      }
    }
    val total = songResult.opt("totalCount")?.toString()?.toIntOrNull() ?: tracks.size
    return SearchMusicResult(
      source = "mg",
      list = tracks,
      total = total,
      page = page,
      limit = limit,
      allPage = ceil(total.toDouble() / limit.coerceAtLeast(1)).toInt().coerceAtLeast(1),
    )
  }

  override suspend fun getHotSearch(): List<String> {
    val resp = SdkHttp.getText("http://jadeite.migu.cn:7090/music_search/v3/search/hotword")
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optString("code") != "000000") {
      throw IllegalStateException("获取热搜词失败")
    }
    val arr = body.optJSONObject("data")?.optJSONArray("hotwords")?.optJSONObject(0)?.optJSONArray("hotwordList")
      ?: return emptyList()
    return List(arr.length()) { i ->
      val it = arr.optJSONObject(i) ?: return@List null
      if (it.optString("resourceType") == "song") it.optString("word").takeIf { w -> w.isNotBlank() } else null
    }.filterNotNull()
  }

  override suspend fun getLeaderboards(): List<LeaderboardItem> = LEADERBOARDS

  override suspend fun getLeaderboardDetail(bangId: String, page: Int): LeaderboardDetailResult {
    val cleanId = bangId.removePrefix("mg__")
    val url = "https://app.c.nf.migu.cn/MIGUM2.0/v1.0/content/querycontentbyId.do?columnId=$cleanId&needAll=0"
    val body = JSONObject(SdkHttp.getText(url).body)
    if (body.optString("code") != "000000") throw IllegalStateException("Migu chart failed")
    val contents = body.optJSONObject("columnInfo")?.optJSONArray("contents") ?: JSONArray()
    val rawObjs = JSONArray()
    for (i in 0 until contents.length()) {
      contents.optJSONObject(i)?.optJSONObject("objectInfo")?.let(rawObjs::put)
    }
    val tracks = parseResourceInfoList(rawObjs)
    return LeaderboardDetailResult("mg", tracks, tracks.size, page, 200)
  }

  override suspend fun getSongListTags(): SongListTagsResult {
    val body = JSONObject(
      SdkHttp.getText("https://app.c.nf.migu.cn/pc/v1.0/template/musiclistplaza-taglist/release", PLAYLIST_HEADERS).body,
    )
    if (body.optString("code") != "000000") throw IllegalStateException("Failed to load mg tags")
    val data = body.optJSONArray("data") ?: JSONArray()
    val hotTags = ArrayList<SongListTag>()
    val firstContent = data.optJSONObject(0)?.optJSONArray("content")
    if (firstContent != null) {
      for (i in 0 until firstContent.length()) {
        val texts = firstContent.optJSONObject(i)?.optJSONArray("texts") ?: continue
        val name = texts.optString(0)
        val tid = texts.optString(1)
        if (name.isNotBlank() && tid.isNotBlank()) hotTags.add(SongListTag(id = tid, name = name, source = "mg"))
      }
    }
    val groups = ArrayList<SongListTagGroup>()
    for (i in 1 until data.length()) {
      val item = data.optJSONObject(i) ?: continue
      val headerTitle = item.optJSONObject("header")?.optString("title").orEmpty()
      val content = item.optJSONArray("content") ?: JSONArray()
      val list = List(content.length()) { j ->
        val texts = content.optJSONObject(j)?.optJSONArray("texts") ?: return@List null
        val name = texts.optString(0)
        val tid = texts.optString(1)
        if (name.isNotBlank() && tid.isNotBlank()) SongListTag(id = tid, name = name, source = "mg") else null
      }.filterNotNull()
      groups.add(SongListTagGroup(name = headerTitle, list = list, source = "mg"))
    }
    return SongListTagsResult(groups, hotTags, "mg")
  }

  override suspend fun getSongLists(sortId: String, tagId: String, page: Int): SongListPageResult {
    val url = if (tagId.isBlank()) {
      "https://app.c.nf.migu.cn/pc/bmw/page-data/playlist-square-recommend/v1.0?templateVersion=2&pageNo=$page"
    } else {
      "https://app.c.nf.migu.cn/pc/v1.0/template/musiclistplaza-listbytag/release?pageNumber=$page&templateVersion=2&tagId=$tagId"
    }
    val body = JSONObject(SdkHttp.getText(url, PLAYLIST_HEADERS).body)
    if (body.optString("code") != "000000") throw IllegalStateException("Failed to load mg songlists")
    val data = body.optJSONObject("data") ?: JSONObject()
    val items = ArrayList<SongListItem>()
    val seen = HashSet<String>()

    fun collectByTag(contents: JSONArray?) {
      if (contents == null) return
      for (i in 0 until contents.length()) {
        val item = contents.optJSONObject(i) ?: continue
        val nested = item.optJSONArray("contents")
        if (nested != null) {
          collectByTag(nested)
        } else if (item.optString("resType") == "2021") {
          val rid = item.opt("resId")?.toString().orEmpty()
          if (rid.isNotBlank() && seen.add(rid)) {
            items.add(
              SongListItem(
                id = rid,
                name = item.optString("txt"),
                author = "",
                img = item.optString("img").takeIf { it.isNotBlank() },
                playCount = null,
                desc = item.optString("txt2").takeIf { it.isNotBlank() },
                source = "mg",
              ),
            )
          }
        }
      }
    }

    val contents = data.optJSONArray("contents")
    if (contents != null) {
      collectByTag(contents)
    } else {
      val listArr = data.optJSONArray("contentItemList")?.optJSONObject(1)?.optJSONArray("itemList") ?: JSONArray()
      for (i in 0 until listArr.length()) {
        val it = listArr.optJSONObject(i) ?: continue
        val cid = it.optJSONObject("logEvent")?.opt("contentId")?.toString().orEmpty()
        if (cid.isBlank()) continue
        items.add(
          SongListItem(
            id = cid,
            name = it.optString("title"),
            author = "",
            img = it.optString("imageUrl").takeIf { s -> s.isNotBlank() },
            playCount = it.optJSONArray("barList")?.optJSONObject(0)?.optString("title")?.takeIf { s -> s.isNotBlank() },
            source = "mg",
          ),
        )
      }
    }
    return SongListPageResult(items, 99999, page, 10, "mg")
  }

  override suspend fun getSongListDetail(id: String, page: Int): SongListDetailResult = coroutineScope {
    var cleanId = id.trim()
    if (cleanId.contains("http://") || cleanId.contains("https://") || cleanId.contains("/playlist")) {
      cleanId = extractMiguPlaylistId(cleanId) ?: run {
        if (cleanId.startsWith("http://") || cleanId.startsWith("https://")) {
          val finalUrl = SdkHttp.getText(cleanId, mapOf("User-Agent" to IOS_HEADERS_UA, "Referer" to cleanId)).finalUrl
          extractMiguPlaylistId(finalUrl) ?: cleanId
        } else {
          cleanId
        }
      }
    }

    val limit = 1000
    val songsDeferred = async {
      val url = "https://app.c.nf.migu.cn/MIGUM3.0/resource/playlist/song/v2.0?pageNo=$page&pageSize=$limit&playlistId=$cleanId"
      val body = JSONObject(SdkHttp.getText(url, PLAYLIST_HEADERS).body)
      if (body.optString("code") != "000000") throw IllegalStateException("Failed to load mg playlist tracks")
      val data = body.getJSONObject("data")
      val tracks = parseV5SongListTracks(data.optJSONArray("songList"))
      tracks to data.optInt("totalCount", tracks.size)
    }
    val infoDeferred = async {
      try {
        val url = "https://c.musicapp.migu.cn/MIGUM3.0/resource/playlist/v2.0?playlistId=$cleanId"
        val body = JSONObject(SdkHttp.getText(url, PLAYLIST_HEADERS).body)
        val data = body.optJSONObject("data") ?: return@async SongListDetailInfo("", null, null, "", null)
        SongListDetailInfo(
          name = data.optString("title"),
          img = data.optJSONObject("imgItem")?.optString("img")?.takeIf { it.isNotBlank() },
          desc = data.optString("summary").takeIf { it.isNotBlank() },
          author = data.optString("ownerName"),
          playCount = formatPlayCount(data.optJSONObject("opNumItem")?.optLong("playNum", 0L) ?: 0L),
        )
      } catch (ce: CancellationException) {
        throw ce
      } catch (_: Exception) {
        SongListDetailInfo("", null, null, "", null)
      }
    }

    val (tracks, total) = songsDeferred.await()
    SongListDetailResult(tracks, page, limit, total, "mg", infoDeferred.await())
  }

  override suspend fun searchSongLists(keyword: String, page: Int, limit: Int): SongListPageResult {
    val ts = System.currentTimeMillis().toString()
    val (sign, deviceId) = MgCrypto.createSearchSignature(ts, keyword)
    val url = "https://jadeite.migu.cn/music_search/v3/search/searchAll?isCorrect=1&isCopyright=1" +
      "&searchSwitch=%7B%22song%22%3A0%2C%22album%22%3A0%2C%22singer%22%3A0%2C%22tagSong%22%3A0" +
      "%2C%22mvSong%22%3A0%2C%22bestShow%22%3A0%2C%22songlist%22%3A1%2C%22lyricSong%22%3A0%7D" +
      "&pageSize=$limit&text=${SdkCryptoUtils.urlEncode(keyword)}&pageNo=$page&sort=0&sid=USS"
    val body = JSONObject(SdkHttp.getText(url, searchHeaders(ts, sign, deviceId)).body)
    if (body.optString("code") != "000000") throw IllegalStateException("Failed to search mg songlists")
    val data = body.optJSONObject("songListResultData") ?: throw IllegalStateException("get song list failed")
    val arr = data.optJSONArray("result") ?: JSONArray()
    val items = List(arr.length()) { i ->
      val it = arr.optJSONObject(i) ?: return@List null
      val sid = it.optString("id", "").trim()
      if (sid.isEmpty()) return@List null
      val pc = it.optString("playNum", "0").toLongOrNull() ?: 0L
      SongListItem(
        id = sid,
        name = SdkCryptoUtils.decodeHtmlEntities(it.optString("name")),
        author = it.optString("userName"),
        img = it.optString("musicListPicUrl").takeIf { s -> s.isNotBlank() },
        playCount = formatPlayCount(pc),
        total = it.optInt("musicNum", 0),
        source = "mg",
      )
    }.filterNotNull()
    val total = data.opt("totalCount")?.toString()?.toIntOrNull() ?: items.size
    return SongListPageResult(items, total, page, limit, "mg")
  }

  private suspend fun fetchMusicInfo(copyrightOrSongId: String): MusicTrack? {
    val resp = SdkHttp.postForm(
      url = "https://c.musicapp.migu.cn/MIGUM2.0/v1.0/content/resourceinfo.do?resourceType=2",
      form = mapOf("resourceId" to copyrightOrSongId),
    )
    val body = JSONObject(resp.body)
    if (body.optString("code") != "000000" && body.optString("returnCode") != "000000") return null
    val res = body.optJSONObject("data")?.optJSONArray("resource") ?: body.optJSONArray("resource")
    return parseResourceInfoList(res).firstOrNull()
  }

  override suspend fun getLyric(track: MusicTrack): LyricInfo = coroutineScope {
    val target = if (track.mrcUrl == null && track.lrcUrl == null) {
      fetchMusicInfo(track.copyrightId ?: track.songId) ?: track
    } else {
      track
    }
    val mainDeferred = async {
      if (!target.mrcUrl.isNullOrBlank()) {
        val mrcInfo = try {
          val resp = SdkHttp.getText(target.mrcUrl, LYRIC_HEADERS)
          if (resp.statusCode == 200 && resp.body.isNotBlank()) {
            val (lrc, lx) = MgCrypto.parseMrcLyric(MgCrypto.decryptMrc(resp.body))
            if (lrc.isNotBlank()) LyricInfo(lyric = lrc, lxlyric = lx) else null
          } else null
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Exception) {
          null
        }
        if (mrcInfo != null) return@async mrcInfo
      }
      if (!target.lrcUrl.isNullOrBlank()) {
        val resp = SdkHttp.getText(target.lrcUrl, LYRIC_HEADERS)
        if (resp.statusCode == 200 && resp.body.isNotBlank()) {
          return@async LyricInfo(lyric = resp.body)
        }
      }
      throw IllegalStateException("获取歌词失败")
    }
    val trcDeferred = async {
      val trcUrl = target.trcUrl
      if (trcUrl.isNullOrBlank()) {
        ""
      } else {
        try {
          val resp = SdkHttp.getText(trcUrl, LYRIC_HEADERS)
          if (resp.statusCode == 200) resp.body else ""
        } catch (ce: CancellationException) {
          throw ce
        } catch (_: Exception) {
          ""
        }
      }
    }
    val info = mainDeferred.await()
    val tlyric = trcDeferred.await()
    if (info.lyric.isBlank()) throw IllegalStateException("获取歌词失败")
    info.copy(tlyric = tlyric)
  }

  private fun mapComments(arr: JSONArray?): List<CommentItem> {
    if (arr == null) return emptyList()
    val out = ArrayList<CommentItem>(arr.length())
    for (i in 0 until arr.length()) {
      val it = arr.optJSONObject(i) ?: continue
      val user = it.optJSONObject("user") ?: JSONObject()
      val repliesArr = it.optJSONArray("replyComments")
      val replies = if (repliesArr != null) {
        List(repliesArr.length()) { j ->
          val c = repliesArr.optJSONObject(j) ?: return@List null
          val cu = c.optJSONObject("user") ?: JSONObject()
          val ct = c.optString("replyTime")
          CommentItem(
            id = c.optString("replyId"),
            text = c.optString("replyInfo"),
            timeMs = 0L,
            timeStr = ct,
            location = null,
            userName = cu.optString("nickName"),
            avatar = cu.optString("middleIcon").ifBlank { cu.optString("bigIcon").ifBlank { cu.optString("smallIcon") } }.takeIf { s -> s.isNotBlank() },
            likedCount = null,
          )
        }.filterNotNull()
      } else emptyList()

      val timeStr = it.optString("commentTime")
      out.add(
        CommentItem(
          id = it.optString("commentId"),
          text = it.optString("commentInfo"),
          timeMs = 0L,
          timeStr = timeStr,
          location = null,
          userName = user.optString("nickName"),
          avatar = user.optString("middleIcon").ifBlank { user.optString("bigIcon").ifBlank { user.optString("smallIcon") } }.takeIf { s -> s.isNotBlank() },
          likedCount = it.optJSONObject("opNumItem")?.optInt("thumbNum", 0),
          reply = replies,
        ),
      )
    }
    return out
  }

  override suspend fun getComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult {
    val rid = track.songId
    if (page == 1) {
      lastCommentIds.keys.removeIf { it.startsWith("${rid}_") }
    }
    val lastId = if (page > 1) lastCommentIds["${rid}_$page"] ?: "" else ""
    val url = "https://app.c.nf.migu.cn/MIGUM3.0/user/comment/stack/v1.0?pageSize=$limit" +
      "&queryType=1&resourceId=$rid&resourceType=2&commentId=$lastId"
    val body = JSONObject(SdkHttp.getText(url, mapOf("User-Agent" to IOS_HEADERS_UA)).body)
    if (body.optString("code") != "000000") throw IllegalStateException("获取评论失败")
    val data = body.getJSONObject("data")
    val total = data.optString("commentNums", "0").toIntOrNull() ?: 0
    val list = mapComments(data.optJSONArray("comments"))
    if (list.isNotEmpty()) {
      if (lastCommentIds.size > 200) lastCommentIds.clear()
      lastCommentIds["${rid}_${page + 1}"] = list.last().id
    }
    return CommentPageResult("mg", list, total, page, limit, ceil(total.toDouble() / limit.coerceAtLeast(1)).toInt().coerceAtLeast(1))
  }

  override suspend fun getHotComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult {
    val rid = track.songId
    val start = (page - 1) * limit
    val url = "https://app.c.nf.migu.cn/MIGUM3.0/user/comment/stack/v1.0?pageSize=$limit" +
      "&queryType=2&resourceId=$rid&resourceType=2&hotCommentStart=$start"
    val body = JSONObject(SdkHttp.getText(url, mapOf("User-Agent" to IOS_HEADERS_UA)).body)
    if (body.optString("code") != "000000") throw IllegalStateException("获取热门评论失败")
    val data = body.getJSONObject("data")
    val total = data.optString("cfgHotCount", "0").toIntOrNull() ?: 0
    val list = mapComments(data.optJSONArray("hotComments"))
    return CommentPageResult("mg", list, total, page, limit, ceil(total.toDouble() / limit.coerceAtLeast(1)).toInt().coerceAtLeast(1))
  }

  override suspend fun getPicUrl(track: MusicTrack): String? {
    if (!track.img.isNullOrBlank()) return track.img
    return fetchMusicInfo(track.copyrightId ?: track.songId)?.img
  }
}
