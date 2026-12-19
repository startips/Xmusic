package com.startips.xmusic.data.musicsdk.wy

import com.startips.xmusic.data.musicsdk.common.CommentItem
import com.startips.xmusic.data.musicsdk.common.CommentPageResult
import com.startips.xmusic.data.musicsdk.common.LeaderboardDetailResult
import com.startips.xmusic.data.musicsdk.common.LeaderboardItem
import com.startips.xmusic.data.musicsdk.common.LyricInfo
import com.startips.xmusic.data.musicsdk.common.MusicPlatformSdk
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.QualityInfo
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Pure Kotlin NetEase Cloud Music (`wy`) SDK ported from `src/utils/musicSdk/wy` in `dev`.
 */
class WyMusicSdk : MusicPlatformSdk {
  override val sourceId: String = "wy"

  companion object {
    private const val EAPI_BATCH_URL = "https://interface.music.163.com/eapi/batch"
    private const val EAPI_CLOUDSEARCH_URL = "https://interface.music.163.com/eapi/cloudsearch/pc"
    private const val EAPI_LYRIC_URL = "https://interface3.music.163.com/eapi/song/lyric/v1"
    private const val WEAPI_BASE = "https://music.163.com/weapi"

    private val EAPI_HEADERS = mapOf(
      "User-Agent" to "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/60.0.3112.90 Safari/537.36",
      "Origin" to "https://music.163.com",
    )

    private val WEAPI_HEADERS = mapOf(
      "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/69.0.3497.100 Safari/537.36",
      "Referer" to "https://music.163.com",
      "Origin" to "https://music.163.com",
    )

    private val LEADERBOARDS: List<LeaderboardItem> = listOf(
      LeaderboardItem("wy__19723756", "飙升榜", "19723756", "wy"),
      LeaderboardItem("wy__3779629", "新歌榜", "3779629", "wy"),
      LeaderboardItem("wy__2884035", "原创榜", "2884035", "wy"),
      LeaderboardItem("wy__3778678", "热歌榜", "3778678", "wy"),
      LeaderboardItem("wy__991319590", "说唱榜", "991319590", "wy"),
      LeaderboardItem("wy__71384707", "古典榜", "71384707", "wy"),
      LeaderboardItem("wy__1978921795", "电音榜", "1978921795", "wy"),
      LeaderboardItem("wy__5453912201", "黑胶VIP爱听榜", "5453912201", "wy"),
      LeaderboardItem("wy__71385702", "ACG榜", "71385702", "wy"),
      LeaderboardItem("wy__745956260", "韩语榜", "745956260", "wy"),
      LeaderboardItem("wy__10520166", "国电榜", "10520166", "wy"),
      LeaderboardItem("wy__180106", "UK排行榜周榜", "180106", "wy"),
      LeaderboardItem("wy__60198", "美国Billboard榜", "60198", "wy"),
      LeaderboardItem("wy__3812895", "Beatport全球电子舞曲榜", "3812895", "wy"),
      LeaderboardItem("wy__21845217", "KTV唛榜", "21845217", "wy"),
      LeaderboardItem("wy__60131", "日本Oricon榜", "60131", "wy"),
      LeaderboardItem("wy__2809513713", "欧美热歌榜", "2809513713", "wy"),
      LeaderboardItem("wy__2809577409", "欧美新歌榜", "2809577409", "wy"),
      LeaderboardItem("wy__3001835560", "ACG动画榜", "3001835560", "wy"),
      LeaderboardItem("wy__3001795926", "ACG游戏榜", "3001795926", "wy"),
      LeaderboardItem("wy__3001890046", "ACG VOCALOID榜", "3001890046", "wy"),
      LeaderboardItem("wy__5059644681", "日语榜", "5059644681", "wy"),
      LeaderboardItem("wy__5059633707", "摇滚榜", "5059633707", "wy"),
      LeaderboardItem("wy__5059642708", "国风榜", "5059642708", "wy"),
      LeaderboardItem("wy__5059661515", "民谣榜", "5059661515", "wy"),
      LeaderboardItem("wy__6723173524", "网络热歌榜", "6723173524", "wy"),
      LeaderboardItem("wy__6886768100", "中文DJ榜", "6886768100", "wy"),
    )

    private val EMOJI_MAP = listOf(
      "大哭" to "😭", "可爱" to "😊", "憨笑" to "😄", "色" to "😍", "亲亲" to "😘",
      "惊恐" to "😱", "流泪" to "😭", "亲" to "😘", "呆" to "😳", "哀伤" to "😔",
      "呲牙" to "😁", "吐舌" to "😝", "撇嘴" to "😒", "怒" to "😡", "奸笑" to "😏",
      "汗" to "😓", "痛苦" to "😖", "惶恐" to "😨", "生病" to "😷", "口罩" to "😷",
      "大笑" to "😂", "黑线" to "😒", "晕" to "😵", "怒骂" to "😤", "生气" to "😠",
      "鬼脸" to "😜", "尴尬" to "😅", "小丑" to "🤡", "拜" to "🙏", "爱你" to "🤟",
      "心" to "❤️", "心碎" to "💔", "强" to "👍", "弱" to "👎", "多多" to "🙌",
      "星星" to "⭐", "月亮" to "🌙", "太阳" to "☀️", "花" to "🌹", "蛋糕" to "🎂",
      "西瓜" to "🍉", "咖啡" to "☕", "男孩" to "👦", "女孩" to "👧", "18" to "🔞",
      "圈" to "⭕", "叉" to "❌",
    )

    internal fun parseSearchResponse(body: JSONObject, page: Int, limit: Int): SearchMusicResult {
      val data = body.optJSONObject("data") ?: JSONObject()
      val resources = data.optJSONArray("resources") ?: JSONArray()
      val list = ArrayList<MusicTrack>(resources.length())
      for (i in 0 until resources.length()) {
        val baseInfo = resources.optJSONObject(i)?.optJSONObject("baseInfo") ?: continue
        val songObj = baseInfo.optJSONObject("simpleSongData") ?: continue
        val privilege = songObj.optJSONObject("privilege")
        parseSongObject(songObj, privilege)?.let { list.add(it) }
      }
      val total = data.optInt("totalCount", list.size)
      val allPage = ceil(total.toDouble() / limit.coerceAtLeast(1)).toInt().coerceAtLeast(1)
      return SearchMusicResult(
        source = "wy",
        list = list,
        total = total,
        page = page,
        limit = limit,
        allPage = allPage,
      )
    }

    internal fun parseCloudSearchResponse(body: JSONObject, page: Int, limit: Int): SearchMusicResult {
      val result = body.optJSONObject("result") ?: JSONObject()
      val songs = result.optJSONArray("songs") ?: JSONArray()
      val list = ArrayList<MusicTrack>(songs.length())
      for (i in 0 until songs.length()) {
        val songObj = songs.optJSONObject(i) ?: continue
        val privilege = songObj.optJSONObject("privilege")
        parseSongObject(songObj, privilege)?.let { list.add(it) }
      }
      val total = result.optInt("songCount", list.size)
      val allPage = ceil(total.toDouble() / limit.coerceAtLeast(1)).toInt().coerceAtLeast(1)
      return SearchMusicResult(
        source = "wy",
        list = list,
        total = total,
        page = page,
        limit = limit,
        allPage = allPage,
      )
    }

    internal fun parseSongDetailsResponse(body: JSONObject): List<MusicTrack> {
      val songs = body.optJSONArray("songs") ?: return emptyList()
      val privileges = body.optJSONArray("privileges") ?: JSONArray()
      return parseTrackListWithPrivileges(songs, privileges)
    }

    internal fun parseTrackListWithPrivileges(songs: JSONArray, privileges: JSONArray): List<MusicTrack> {
      val privById = HashMap<Long, JSONObject>(privileges.length())
      for (i in 0 until privileges.length()) {
        val p = privileges.optJSONObject(i) ?: continue
        val pid = p.optLong("id", -1L)
        if (pid >= 0L) privById[pid] = p
      }
      val result = ArrayList<MusicTrack>(songs.length())
      for (i in 0 until songs.length()) {
        val song = songs.optJSONObject(i) ?: continue
        val sid = song.optLong("id", -1L)
        val privAtIdx = privileges.optJSONObject(i)
        val privilege = if (privAtIdx != null && privAtIdx.optLong("id", -1L) == sid) {
          privAtIdx
        } else {
          privById[sid]
        }
        parseSongObject(song, privilege)?.let { result.add(it) }
      }
      return result
    }

    private fun parseSongObject(item: JSONObject, privilege: JSONObject?): MusicTrack? {
      val idNum = item.optLong("id", 0L)
      if (idNum <= 0L) return null
      val songId = idNum.toString()

      val qualities = ArrayList<QualityInfo>()
      if (privilege != null) {
        if (privilege.optString("maxBrLevel") == "hires") {
          val hrSize = item.optJSONObject("hr")?.optLong("size", 0L)
          qualities.add(QualityInfo("flac24bit", formatFileSize(hrSize)))
        }
        val maxBr = privilege.optInt("maxbr", 0)
        if (maxBr >= 999000) {
          val sqSize = item.optJSONObject("sq")?.optLong("size", 0L)
          qualities.add(QualityInfo("flac", formatFileSize(sqSize)))
        }
        if (maxBr >= 320000) {
          val hSize = item.optJSONObject("h")?.optLong("size", 0L)
          qualities.add(QualityInfo("320k", formatFileSize(hSize)))
        }
        if (maxBr >= 128000) {
          val lSize = item.optJSONObject("l")?.optLong("size", 0L)
          qualities.add(QualityInfo("128k", formatFileSize(lSize)))
        }
      }
      qualities.reverse()

      val pc = item.optJSONObject("pc")
      val al = item.optJSONObject("al")
      val durationSec = item.optDouble("dt", 0.0) / 1000.0

      val name: String
      val singer: String
      val albumName: String
      if (pc != null) {
        name = pc.optString("sn", item.optString("name", ""))
        singer = pc.optString("ar", "")
        albumName = pc.optString("alb", "")
      } else {
        name = item.optString("name", "")
        singer = formatArtists(item.optJSONArray("ar"))
        albumName = al?.optString("name", "").orEmpty()
      }

      val albumId = al?.opt("id")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() && it != "0" }
      val picUrl = al?.optString("picUrl", "")
        ?.replace("http://", "https://")
        ?.takeIf { it.isNotBlank() }

      return MusicTrack(
        id = "wy_$songId",
        source = "wy",
        songId = songId,
        name = name,
        singer = singer,
        albumName = albumName,
        albumId = albumId,
        interval = formatPlayTime(durationSec),
        durationSec = durationSec,
        img = picUrl,
        qualities = qualities,
      )
    }

    private fun formatArtists(ar: JSONArray?): String {
      if (ar == null || ar.length() == 0) return ""
      val names = ArrayList<String>(ar.length())
      for (i in 0 until ar.length()) {
        val n = ar.optJSONObject(i)?.optString("name", "").orEmpty()
        if (n.isNotEmpty()) names.add(n)
      }
      return names.joinToString("、")
    }

    internal fun parseLyricResponse(body: JSONObject): LyricInfo {
      val rawLrc = body.optJSONObject("lrc")?.optString("lyric", "")
      val rawTlrc = body.optJSONObject("tlyric")?.optString("lyric", "")
      val rawRomalrc = body.optJSONObject("romalrc")?.optString("lyric", "")
      val rawYrc = body.optJSONObject("yrc")?.optString("lyric", "")
      val rawYtlrc = body.optJSONObject("ytlrc")?.optString("lyric", "")
      val rawYromalrc = body.optJSONObject("yromalrc")?.optString("lyric", "")

      val fixed = fixTimeLabel(rawLrc, rawTlrc, rawRomalrc)
      return WyLyricParser.parse(
        ylrc = rawYrc,
        ytlrc = rawYtlrc,
        yrlrc = rawYromalrc,
        lrc = fixed.lrc,
        tlrc = fixed.tlrc,
        rlrc = fixed.romalrc,
      )
    }

    private data class FixedLabels(val lrc: String?, val tlrc: String?, val romalrc: String?)

    private fun fixTimeLabel(lrc: String?, tlrc: String?, romalrc: String?): FixedLabels {
      if (lrc.isNullOrEmpty()) return FixedLabels(lrc, tlrc, romalrc)
      val colonTimeRxp = Regex("""\[(\d{2}:\d{2}):(\d{2})]""")
      val newLrc = colonTimeRxp.replace(lrc, "[$1.$2]")
      val newTlrc = tlrc?.let { colonTimeRxp.replace(it, "[$1.$2]") }
      val newRoma = if (newLrc != lrc || newTlrc != tlrc) {
        romalrc?.let {
          Regex("""\[(\d{2}:\d{2}):(\d{2,3})]""")
            .replace(it, "[$1.$2]")
            .replace(Regex("""\[(\d{2}:\d{2}\.\d{2})0]"""), "[$1]")
        }
      } else {
        romalrc
      }
      return FixedLabels(newLrc, newTlrc, newRoma)
    }
  }

  private data class CursorState(
    var cursor: Long = 0L,
    var prevCursor: Long = 0L,
    var orderType: Int = 1,
    var offset: Int = 0,
    var page: Int = 0,
  )

  private val commentCursors = ConcurrentHashMap<String, CursorState>()

  override suspend fun searchMusic(keyword: String, page: Int, limit: Int): SearchMusicResult {
    val safePage = page.coerceAtLeast(1)
    val safeLimit = limit.coerceIn(1, 50)
    val cloudPayload = JSONObject().apply {
      put("s", keyword)
      put("type", 1)
      put("limit", safeLimit)
      put("offset", safeLimit * (safePage - 1))
      put("total", true)
    }.toString()

    var lastErr: Exception? = null
    repeat(2) {
      try {
        val resp = SdkHttp.postForm(
          url = EAPI_CLOUDSEARCH_URL,
          form = WyCrypto.eapi("/api/cloudsearch/pc", cloudPayload),
          headers = EAPI_HEADERS,
        )
        if (resp.statusCode == 200) {
          val json = JSONObject(resp.body)
          if (json.optInt("code") == 200) {
            return parseCloudSearchResponse(json, safePage, safeLimit)
          }
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        lastErr = e
      }
    }

    // Fallback to legacy /api/search/song/list/page if cloudsearch/pc is unavailable
    val legacyPayload = JSONObject().apply {
      put("keyword", keyword)
      put("needCorrect", "1")
      put("channel", "typing")
      put("offset", safeLimit * (safePage - 1))
      put("scene", "normal")
      put("total", safePage == 1)
      put("limit", safeLimit)
    }.toString()
    try {
      val resp = SdkHttp.postForm(
        url = EAPI_BATCH_URL,
        form = WyCrypto.eapi("/api/search/song/list/page", legacyPayload),
        headers = EAPI_HEADERS,
      )
      if (resp.statusCode == 200) {
        val json = JSONObject(resp.body)
        if (json.optInt("code") == 200) {
          return parseSearchResponse(json, safePage, safeLimit)
        }
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (e: Exception) {
      lastErr = e
    }
    throw lastErr ?: IllegalStateException("wy searchMusic failed")
  }

  override suspend fun getHotSearch(): List<String> {
    val payload = JSONObject().apply {
      put("id", "HOT_SEARCH_SONG#@#")
    }.toString()
    val resp = SdkHttp.postForm(
      url = EAPI_BATCH_URL,
      form = WyCrypto.eapi("/api/search/chart/detail", payload),
      headers = EAPI_HEADERS,
    )
    val json = JSONObject(resp.body)
    if (resp.statusCode != 200 || json.optInt("code") != 200) {
      throw IllegalStateException("获取热搜词失败")
    }
    val itemList = json.optJSONObject("data")?.optJSONArray("itemList") ?: return emptyList()
    return List(itemList.length()) { idx ->
      itemList.optJSONObject(idx)?.optString("searchWord", "").orEmpty()
    }.filter { it.isNotEmpty() }
  }

  override suspend fun getLeaderboards(): List<LeaderboardItem> = LEADERBOARDS

  override suspend fun getLeaderboardDetail(bangId: String, page: Int): LeaderboardDetailResult {
    val cleanId = bangId.removePrefix("wy__")
    val detailPayload = JSONObject().apply {
      put("id", cleanId)
      put("n", 100000)
      put("p", 1)
    }.toString()

    var lastErr: Exception? = null
    repeat(3) {
      try {
        val resp = SdkHttp.postForm(
          url = "$WEAPI_BASE/v3/playlist/detail",
          form = WyCrypto.weapi(detailPayload),
          headers = WEAPI_HEADERS,
        )
        if (resp.statusCode != 200) return@repeat
        val body = JSONObject(resp.body)
        if (body.optInt("code") != 200) return@repeat
        val playlist = body.optJSONObject("playlist") ?: return@repeat
        val trackIdsArr = playlist.optJSONArray("trackIds") ?: JSONArray()
        val ids = List(trackIdsArr.length()) { idx ->
          trackIdsArr.optJSONObject(idx)?.optLong("id", 0L) ?: 0L
        }.filter { it > 0L }

        val list = getMusicDetails(ids)
        return LeaderboardDetailResult(
          source = "wy",
          list = list,
          total = list.size,
          page = page,
          limit = 100000,
        )
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        lastErr = e
      }
    }
    throw lastErr ?: IllegalStateException("wy getLeaderboardDetail failed")
  }

  suspend fun getMusicDetails(ids: List<Long>): List<MusicTrack> {
    if (ids.isEmpty()) return emptyList()
    val allTracks = ArrayList<MusicTrack>(ids.size)
    for (chunk in ids.chunked(500)) {
      val cArr = "[" + chunk.joinToString(",") { """{"id":$it}""" } + "]"
      val idsArr = "[" + chunk.joinToString(",") + "]"
      val payload = JSONObject().apply {
        put("c", cArr)
        put("ids", idsArr)
      }.toString()
      val resp = SdkHttp.postForm(
        url = "$WEAPI_BASE/v3/song/detail",
        form = WyCrypto.weapi(payload),
        headers = WEAPI_HEADERS,
      )
      val body = JSONObject(resp.body)
      if (resp.statusCode != 200 || body.optInt("code") != 200) {
        throw IllegalStateException("获取歌曲详情失败")
      }
      allTracks.addAll(parseSongDetailsResponse(body))
    }
    return allTracks
  }

  override suspend fun getSongListTags(): SongListTagsResult = coroutineScope {
    val tagsDeferred = async { fetchTagGroups() }
    val hotDeferred = async { fetchHotTags() }
    SongListTagsResult(
      tags = tagsDeferred.await(),
      hotTags = hotDeferred.await(),
      source = "wy",
    )
  }

  private suspend fun fetchTagGroups(): List<SongListTagGroup> {
    val resp = SdkHttp.postForm(
      url = "$WEAPI_BASE/playlist/catalogue",
      form = WyCrypto.weapi("{}"),
      headers = WEAPI_HEADERS,
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optInt("code") != 200) {
      throw IllegalStateException("wy getTag failed")
    }
    val categories = body.optJSONObject("categories") ?: JSONObject()
    val sub = body.optJSONArray("sub") ?: JSONArray()
    val subMap = LinkedHashMap<String, MutableList<SongListTag>>()

    for (i in 0 until sub.length()) {
      val item = sub.optJSONObject(i) ?: continue
      val catKey = item.opt("category")?.toString().orEmpty()
      val catName = categories.optString(catKey, catKey)
      val name = item.optString("name", "")
      if (name.isEmpty()) continue
      subMap.getOrPut(catKey) { ArrayList() }.add(
        SongListTag(
          id = name,
          name = name,
          parentId = catName,
          parentName = catName,
          source = "wy",
        ),
      )
    }

    val groups = ArrayList<SongListTagGroup>()
    val keys = categories.keys()
    while (keys.hasNext()) {
      val key = keys.next()
      val catName = categories.optString(key, key)
      val items = subMap[key] ?: emptyList()
      groups.add(SongListTagGroup(name = catName, list = items, source = "wy"))
    }
    return groups
  }

  private suspend fun fetchHotTags(): List<SongListTag> {
    val resp = SdkHttp.postForm(
      url = "$WEAPI_BASE/playlist/hottags",
      form = WyCrypto.weapi("{}"),
      headers = WEAPI_HEADERS,
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optInt("code") != 200) {
      throw IllegalStateException("wy getHotTag failed")
    }
    val tags = body.optJSONArray("tags") ?: return emptyList()
    return List(tags.length()) { i ->
      val name = tags.optJSONObject(i)?.optJSONObject("playlistTag")?.optString("name", "").orEmpty()
      SongListTag(id = name, name = name, source = "wy")
    }.filter { it.name.isNotEmpty() }
  }

  override suspend fun getSongLists(sortId: String, tagId: String, page: Int): SongListPageResult {
    val limit = 30
    val payload = JSONObject().apply {
      put("cat", tagId.ifBlank { "全部" })
      put("order", sortId.ifBlank { "hot" })
      put("limit", limit)
      put("offset", limit * (page - 1))
      put("total", true)
    }.toString()

    val resp = SdkHttp.postForm(
      url = "$WEAPI_BASE/playlist/list",
      form = WyCrypto.weapi(payload),
      headers = WEAPI_HEADERS,
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optInt("code") != 200) {
      throw IllegalStateException("wy getSongLists failed")
    }
    val playlists = body.optJSONArray("playlists") ?: JSONArray()
    return SongListPageResult(
      list = parsePlaylistArray(playlists),
      total = body.optInt("total", playlists.length()),
      page = page,
      limit = limit,
      source = "wy",
    )
  }

  override suspend fun searchSongLists(keyword: String, page: Int, limit: Int): SongListPageResult {
    val payload = JSONObject().apply {
      put("s", keyword)
      put("type", 1000)
      put("limit", limit)
      put("total", page == 1)
      put("offset", limit * (page - 1))
    }.toString()
    val resp = SdkHttp.postForm(
      url = EAPI_BATCH_URL,
      form = WyCrypto.eapi("/api/cloudsearch/pc", payload),
      headers = EAPI_HEADERS,
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optInt("code") != 200) {
      throw IllegalStateException("wy searchSongLists failed")
    }
    val result = body.optJSONObject("result") ?: JSONObject()
    val playlists = result.optJSONArray("playlists") ?: JSONArray()
    return SongListPageResult(
      list = parsePlaylistArray(playlists),
      total = result.optInt("playlistCount", playlists.length()),
      page = page,
      limit = limit,
      source = "wy",
    )
  }

  /**
   * Fetches anonymous related playlists containing similar tracks for a NetEase song ID.
   */
  suspend fun getRelatedPlaylists(track: MusicTrack, limit: Int = 5): List<SongListItem> {
    val cleanId = track.songId.trim()
    if (cleanId.isEmpty() || cleanId.toLongOrNull() == null) return emptyList()
    val safeLimit = limit.coerceIn(1, 10)
    val resp = SdkHttp.getText(
      url = "https://music.163.com/api/discovery/simiPlaylist?songid=$cleanId&limit=$safeLimit",
      headers = WEAPI_HEADERS,
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optInt("code", -1) != 200) return emptyList()
    return parseSimiPlaylistsResponse(body)
  }

  internal fun parseSimiPlaylistsResponse(body: JSONObject): List<SongListItem> {
    val playlists = body.optJSONArray("playlists") ?: return emptyList()
    return parsePlaylistArray(playlists).filter { it.id.isNotBlank() && it.name.isNotBlank() }
  }

  private fun parsePlaylistArray(arr: JSONArray): List<SongListItem> {
    return List(arr.length()) { idx ->
      val item = arr.optJSONObject(idx) ?: return@List null
      val createTime = item.optLong("createTime", 0L)
      val timeStr = if (createTime > 0L) {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(createTime))
      } else {
        ""
      }
      SongListItem(
        id = item.opt("id")?.toString().orEmpty(),
        name = item.optString("name", ""),
        author = item.optJSONObject("creator")?.optString("nickname", "").orEmpty(),
        img = item.optString("coverImgUrl", "").takeIf { it.isNotBlank() },
        playCount = formatPlayCount(item.optLong("playCount", 0L)),
        time = timeStr,
        total = item.optInt("trackCount", 0),
        desc = item.opt("description")?.takeIf { it !== JSONObject.NULL }?.toString(),
        source = "wy",
      )
    }.filterNotNull()
  }

  override suspend fun getSongListDetail(id: String, page: Int): SongListDetailResult {
    val cleanId = extractPlaylistId(id)
    val payload = JSONObject().apply {
      put("id", cleanId)
      put("n", 100000)
      put("s", 8)
    }.toString()
    val resp = SdkHttp.postForm(
      url = "$WEAPI_BASE/v3/playlist/detail",
      form = WyCrypto.weapi(payload),
      headers = WEAPI_HEADERS,
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optInt("code") != 200) {
      throw IllegalStateException("wy getSongListDetail failed")
    }
    val playlist = body.optJSONObject("playlist") ?: throw IllegalStateException("playlist missing")
    val trackIds = playlist.optJSONArray("trackIds") ?: JSONArray()
    val tracks = playlist.optJSONArray("tracks") ?: JSONArray()
    val privileges = body.optJSONArray("privileges") ?: JSONArray()

    val limit = 1000
    val rangeStart = (page - 1) * limit
    val list: List<MusicTrack> =
      if (tracks.length() == trackIds.length() && trackIds.length() == privileges.length() && page == 1 && trackIds.length() <= limit) {
        parseTrackListWithPrivileges(tracks, privileges)
      } else {
        val pageIds = ArrayList<Long>()
        val end = (limit * page).coerceAtMost(trackIds.length())
        for (i in rangeStart until end) {
          val tid = trackIds.optJSONObject(i)?.optLong("id", 0L) ?: 0L
          if (tid > 0L) pageIds.add(tid)
        }
        getMusicDetails(pageIds)
      }

    return SongListDetailResult(
      list = list,
      page = page,
      limit = limit,
      total = trackIds.length(),
      source = "wy",
      info = SongListDetailInfo(
        name = playlist.optString("name", ""),
        img = playlist.optString("coverImgUrl", "").takeIf { it.isNotBlank() },
        desc = playlist.opt("description")?.takeIf { it !== JSONObject.NULL }?.toString(),
        author = playlist.optJSONObject("creator")?.optString("nickname", "").orEmpty(),
        playCount = formatPlayCount(playlist.optLong("playCount", 0L)),
      ),
    )
  }

  private suspend fun extractPlaylistId(rawId: String): String {
    val trimmed = rawId.substringBefore("###").trim()
    val rx1 = Regex("""^.+(?:\?|&)id=(\d+)(?:&.*$|#.*$|$)""")
    val rx2 = Regex("""^.+/playlist/(\d+)/\d+/.+$""")
    rx1.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
    rx2.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
    if (trimmed.contains("http://") || trimmed.contains("https://")) {
      val resp = SdkHttp.getText(trimmed)
      rx1.find(resp.finalUrl)?.groupValues?.getOrNull(1)?.let { return it }
      rx2.find(resp.finalUrl)?.groupValues?.getOrNull(1)?.let { return it }
    }
    return trimmed
  }

  override suspend fun getLyric(track: MusicTrack): LyricInfo = getLyric(track.songId)

  suspend fun getLyric(songId: String): LyricInfo {
    val payload = JSONObject().apply {
      put("id", songId.toLongOrNull() ?: songId)
      put("cp", false)
      put("tv", 0)
      put("lv", 0)
      put("rv", 0)
      put("kv", 0)
      put("yv", 0)
      put("ytv", 0)
      put("yrv", 0)
    }.toString()
    val resp = SdkHttp.postForm(
      url = EAPI_LYRIC_URL,
      form = WyCrypto.eapi("/api/song/lyric/v1", payload),
      headers = EAPI_HEADERS,
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optInt("code") != 200) {
      throw IllegalStateException("Get lyric failed")
    }
    val info = parseLyricResponse(body)
    if (info.lyric.isBlank()) throw IllegalStateException("Get lyric failed")
    return info
  }

  override suspend fun getComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult =
    getComments(track.songId, page, limit)

  suspend fun getComments(songId: String, page: Int = 1, limit: Int = 20): CommentPageResult {
    val rid = "R_SO_4_$songId"
    val state = commentCursors.getOrPut(songId) { CursorState() }
    val orderType: Int
    val cursor: Long
    val offset: Int
    if (page == 1 || state.page == 0) {
      state.page = 1
      cursor = System.currentTimeMillis()
      state.cursor = cursor
      state.prevCursor = cursor
      orderType = 1
      offset = 0
    } else {
      when {
        page > state.page -> {
          cursor = state.cursor
          orderType = 1
          offset = (page - state.page - 1) * limit
        }
        page < state.page -> {
          cursor = state.cursor
          orderType = 0
          offset = (state.page - page - 1) * limit
        }
        else -> {
          cursor = state.prevCursor
          state.cursor = cursor
          orderType = state.orderType
          offset = state.offset
        }
      }
    }

    val payload = JSONObject().apply {
      put("cursor", cursor)
      put("offset", offset)
      put("orderType", orderType)
      put("pageNo", page)
      put("pageSize", limit)
      put("rid", rid)
      put("threadId", rid)
    }.toString()

    val resp = SdkHttp.postForm(
      url = "$WEAPI_BASE/comment/resource/comments/get",
      form = WyCrypto.weapi(payload),
      headers = WEAPI_HEADERS,
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optInt("code") != 200) {
      throw IllegalStateException("获取评论失败")
    }
    val data = body.optJSONObject("data") ?: JSONObject()
    val nextCursor = data.optLong("cursor", cursor)
    if (page != state.page) {
      state.prevCursor = cursor
    }
    state.cursor = nextCursor
    state.orderType = orderType
    state.offset = offset
    state.page = page

    val total = data.optInt("totalCount", 0)
    return CommentPageResult(
      source = "wy",
      comments = parseComments(data.optJSONArray("comments")),
      total = total,
      page = page,
      limit = limit,
      maxPage = ceil(total.toDouble() / limit.coerceAtLeast(1)).toInt().coerceAtLeast(1),
    )
  }

  override suspend fun getHotComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult =
    getHotComments(track.songId, page, limit)

  suspend fun getHotComments(songId: String, page: Int = 1, limit: Int = 100): CommentPageResult {
    val rid = "R_SO_4_$songId"
    val payload = JSONObject().apply {
      put("rid", rid)
      put("limit", limit)
      put("offset", limit * (page - 1))
      put("beforeTime", System.currentTimeMillis().toString())
    }.toString()

    val resp = SdkHttp.postForm(
      url = "$WEAPI_BASE/v1/resource/hotcomments/$rid",
      form = WyCrypto.weapi(payload),
      headers = WEAPI_HEADERS,
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optInt("code") != 200) {
      throw IllegalStateException("获取热门评论失败")
    }
    val total = body.optInt("total", 0)
    return CommentPageResult(
      source = "wy",
      comments = parseComments(body.optJSONArray("hotComments")),
      total = total,
      page = page,
      limit = limit,
      maxPage = ceil(total.toDouble() / limit.coerceAtLeast(1)).toInt().coerceAtLeast(1),
    )
  }

  override suspend fun getPicUrl(track: MusicTrack): String? {
    if (!track.img.isNullOrBlank()) return track.img
    val id = track.songId.toLongOrNull() ?: return null
    return getMusicDetails(listOf(id)).firstOrNull()?.img
  }

  private fun parseComments(arr: JSONArray?): List<CommentItem> {
    if (arr == null) return emptyList()
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    fun applyEmoji(raw: String): String {
      var res = raw
      for ((k, v) in EMOJI_MAP) {
        if (res.contains("[$k]")) res = res.replace("[$k]", v)
      }
      return res
    }
    return List(arr.length()) { i ->
      val item = arr.optJSONObject(i) ?: return@List null
      val user = item.optJSONObject("user") ?: JSONObject()
      val timeMs = item.optLong("time", 0L)
      val data = CommentItem(
        id = item.opt("commentId")?.toString().orEmpty(),
        text = applyEmoji(item.optString("content", "")),
        timeMs = timeMs,
        timeStr = if (timeMs > 0L) fmt.format(Date(timeMs)) else "",
        location = item.optJSONObject("ipLocation")?.opt("location")?.takeIf { it !== JSONObject.NULL }?.toString(),
        userName = user.optString("nickname", ""),
        avatar = user.optString("avatarUrl", "").takeIf { it.isNotBlank() },
        likedCount = if (item.has("likedCount")) item.optInt("likedCount") else null,
      )
      val reply = item.optJSONArray("beReplied")?.optJSONObject(0)
      if (reply != null) {
        val rUser = reply.optJSONObject("user") ?: JSONObject()
        CommentItem(
          id = data.id,
          text = applyEmoji(reply.optString("content", "")),
          timeMs = timeMs,
          timeStr = "",
          location = reply.optJSONObject("ipLocation")?.opt("location")?.takeIf { it !== JSONObject.NULL }?.toString(),
          userName = rUser.optString("nickname", ""),
          avatar = rUser.optString("avatarUrl", "").takeIf { it.isNotBlank() },
          likedCount = null,
          reply = listOf(data),
        )
      } else {
        data
      }
    }.filterNotNull()
  }
}

private object WyLyricParser {
  private val LINE_TIME_RXP = Regex("""^\[(\d+),\d+]""")
  private val WORD_TIME_RXP = Regex("""\((\d+),(\d+),\d+\)""")
  private val TIME_MS2_RXP = Regex("""\[\d+:\d+\.\d{2}]""")
  private val TIME_MS3_RXP = Regex("""\[\d+:\d+\.\d{3}]""")
  private val TIME_PREFIX_RXP = Regex("""^\[([\d:.]+)]""")

  fun parse(
    ylrc: String?,
    ytlrc: String?,
    yrlrc: String?,
    lrc: String?,
    tlrc: String?,
    rlrc: String?,
  ): LyricInfo {
    if (!ylrc.isNullOrBlank()) {
      val lines = parseHeaderInfo(ylrc)
      if (!lines.isNullOrEmpty()) {
        val result = parseYrcLines(lines)
        val rawTrans = ytlrc?.takeIf { it.isNotBlank() } ?: tlrc?.takeIf { it.isNotBlank() }
        val rawRoma = yrlrc?.takeIf { it.isNotBlank() } ?: rlrc?.takeIf { it.isNotBlank() }
        val parsedT = if (rawTrans != null) {
          parseHeaderInfo(rawTrans)?.let { fixTimeTag(result.lyric, it.joinToString("\n")) }.orEmpty()
        } else ""
        val parsedR = if (rawRoma != null) {
          parseHeaderInfo(rawRoma)?.let { fixTimeTag(result.lyric, it.joinToString("\n")) }.orEmpty()
        } else ""
        val headers = lines.filter { TIME_PREFIX_RXP.containsMatchIn(it) }.joinToString("\n")
        val fullLyric = if (headers.isNotEmpty() && result.lyric.isNotEmpty()) {
          "$headers\n${result.lyric}"
        } else {
          result.lyric
        }
        return LyricInfo(
          lyric = fullLyric,
          tlyric = parsedT,
          rlyric = parsedR,
          lxlyric = result.lxlyric,
        )
      }
    }
    return LyricInfo(
      lyric = lrc?.let { parseHeaderInfo(it)?.joinToString("\n") }.orEmpty(),
      tlyric = tlrc?.let { parseHeaderInfo(it)?.joinToString("\n") }.orEmpty(),
      rlyric = rlrc?.let { parseHeaderInfo(it)?.joinToString("\n") }.orEmpty(),
      lxlyric = "",
    )
  }

  private data class YrcParsed(val lyric: String, val lxlyric: String)

  private fun parseYrcLines(lines: List<String>): YrcParsed {
    val lrcLines = ArrayList<String>()
    val lxlrcLines = ArrayList<String>()
    for (rawLine in lines) {
      val line = rawLine.trim()
      val lineMatch = LINE_TIME_RXP.find(line)
      if (lineMatch == null) {
        if (line.startsWith("[offset")) {
          lrcLines.add(line)
          lxlrcLines.add(line)
        }
        continue
      }
      val startMs = lineMatch.groupValues[1].toLongOrNull() ?: continue
      val startTimeStr = msFormat(startMs, pad3 = true)
      val words = line.removePrefix(lineMatch.value)
      lrcLines.add("$startTimeStr${WORD_TIME_RXP.replace(words, "")}")

      val wordMatches = WORD_TIME_RXP.findAll(words).toList()
      if (wordMatches.isEmpty()) continue
      val sb = StringBuilder()
      for (idx in wordMatches.indices) {
        val m = wordMatches[idx]
        val wStart = m.groupValues[1].toLongOrNull() ?: startMs
        val wDur = m.groupValues[2]
        val textStart = m.range.last + 1
        val textEnd = if (idx + 1 < wordMatches.size) wordMatches[idx + 1].range.first else words.length
        val wordText = words.substring(textStart, textEnd)
        sb.append("<${(wStart - startMs).coerceAtLeast(0L)},$wDur>$wordText")
      }
      lxlrcLines.add("$startTimeStr$sb")
    }
    return YrcParsed(lrcLines.joinToString("\n"), lxlrcLines.joinToString("\n"))
  }

  private fun parseHeaderInfo(raw: String): List<String>? {
    val str = raw.trim().replace("\r", "")
    if (str.isEmpty()) return null
    val isPad3 = TIME_MS3_RXP.containsMatchIn(str) || !TIME_MS2_RXP.containsMatchIn(str)
    return str.split('\n').map { line ->
      if (!line.startsWith("{\"")) return@map line
      try {
        val info = JSONObject(line)
        val t = info.optLong("t", -1L)
        if (t < 0L) return@map ""
        val timeTag = msFormat(t, isPad3)
        val cArr = info.optJSONArray("c") ?: return@map ""
        val text = buildString {
          for (i in 0 until cArr.length()) {
            append(cArr.optJSONObject(i)?.optString("tx", "").orEmpty())
          }
        }
        if (timeTag.isNotEmpty()) "$timeTag$text" else ""
      } catch (_: Exception) {
        ""
      }
    }
  }

  private fun msFormat(timeMs: Long, pad3: Boolean): String {
    if (timeMs < 0L) return ""
    val ms3 = (timeMs % 1000L).toString().padStart(3, '0')
    val msStr = if (pad3) ms3 else ms3.substring(0, 2)
    val totalSec = timeMs / 1000L
    val mins = (totalSec / 60L).toString().padStart(2, '0')
    val secs = (totalSec % 60L).toString().padStart(2, '0')
    return "[$mins:$secs.$msStr]"
  }

  private fun getIntv(interval: String): Long {
    if (interval.isEmpty()) return 0L
    val norm = if ('.' in interval) interval else "$interval.0"
    val parts = norm.split(':', '.').toMutableList()
    while (parts.size < 3) parts.add(0, "0")
    val m = parts[0].toLongOrNull() ?: 0L
    val s = parts[1].toLongOrNull() ?: 0L
    val ms = parts[2].take(3).padEnd(3, '0').toLongOrNull() ?: 0L
    return m * 60_000L + s * 1_000L + ms
  }

  private fun fixTimeTag(lrc: String, targetLrc: String): String {
    val lrcLines = lrc.split('\n').toMutableList()
    val targetLines = targetLrc.split('\n')
    val temp = ArrayList<String>()
    val newLrc = ArrayList<String>()
    for (line in targetLines) {
      val match = TIME_PREFIX_RXP.find(line) ?: continue
      val words = line.removePrefix(match.value)
      if (words.isBlank()) continue
      val t1 = getIntv(match.groupValues[1])

      while (lrcLines.isNotEmpty()) {
        val lrcLine = lrcLines.removeAt(0)
        val lrcMatch = TIME_PREFIX_RXP.find(lrcLine) ?: continue
        val t2 = getIntv(lrcMatch.groupValues[1])
        if (abs(t1 - t2) < 100L) {
          val fixed = line.replaceFirst(match.value, lrcMatch.value).trim()
          if (fixed.isNotEmpty()) newLrc.add(fixed)
          break
        }
        temp.add(lrcLine)
      }
      if (temp.isNotEmpty()) {
        lrcLines.addAll(0, temp)
        temp.clear()
      }
    }
    return newLrc.joinToString("\n")
  }
}
