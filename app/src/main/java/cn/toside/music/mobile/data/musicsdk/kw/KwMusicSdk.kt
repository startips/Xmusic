package cn.toside.music.mobile.data.musicsdk.kw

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
import cn.toside.music.mobile.data.musicsdk.common.formatPlayCount
import cn.toside.music.mobile.data.musicsdk.common.formatPlayTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/**
 * Pure Kotlin Kuwo Music (`kw`) SDK ported 1:1 from `dev:src/utils/musicSdk/kw/`.
 */
class KwMusicSdk : MusicPlatformSdk {
  override val sourceId: String = "kw"

  companion object {
    private val MINFO_RXP = Regex("""level:(\w+),bitrate:(\d+),format:(\w+),size:([\w.]+)""")
    private val TIME_LINE_RXP = Regex("""^\[([\d:.]*)]""")
    private val EXIST_TIME_RXP = Regex("""\[\d{1,2}:.*\d{1,4}]""")
    private val LYRICX_TAG_RXP = Regex("""^<-?\d+,-?\d+>""")
    private val LIST_DETAIL_LINK_RXP = Regex("""^.+/playlist(?:_detail)?/(\d+)(?:\?.*|&.*$|#.*$|$)""")
    private val DALVIK_HEADERS = mapOf("User-Agent" to "Dalvik/2.1.0 (Linux; U; Android 9;)")

    val LEADERBOARDS: List<LeaderboardItem> = listOf(
      "93" to "飙升榜", "17" to "新歌榜", "16" to "热歌榜", "158" to "抖音热歌榜",
      "292" to "铃声榜", "284" to "热评榜", "290" to "ACG新歌榜", "286" to "台湾KKBOX榜",
      "279" to "冬日暖心榜", "281" to "巴士随身听榜", "255" to "KTV点唱榜", "280" to "家务进行曲榜",
      "282" to "熬夜修仙榜", "283" to "枕边轻音乐榜", "278" to "古风音乐榜", "264" to "Vlog音乐榜",
      "242" to "电音榜", "187" to "流行趋势榜", "204" to "现场音乐榜", "186" to "ACG神曲榜",
      "185" to "最强翻唱榜", "26" to "经典怀旧榜", "104" to "华语榜", "182" to "粤语榜",
      "22" to "欧美榜", "184" to "韩语榜", "183" to "日语榜", "145" to "会员畅听榜",
      "153" to "网红新歌榜", "64" to "影视金曲榜", "176" to "DJ嗨歌榜", "106" to "真声音",
      "12" to "Billboard榜", "49" to "iTunes音乐榜", "180" to "beatport电音榜", "13" to "英国UK榜",
      "164" to "百大DJ榜", "246" to "YouTube音乐排行榜", "265" to "韩国Genie榜", "14" to "韩国M-net榜",
      "8" to "香港电台榜", "15" to "日本公信榜", "151" to "腾讯音乐人原创榜",
    ).map { (bangId, name) -> LeaderboardItem("kw__$bangId", name, bangId, "kw") }

    private fun formatSinger(raw: String): String =
      SdkCryptoUtils.decodeHtmlEntities(raw).replace('&', '、')

    private fun parseMinfoQualities(nMinfo: String): List<QualityInfo> {
      if (nMinfo.isBlank()) return emptyList()
      val seen = HashSet<String>()
      val ranked = ArrayList<Pair<Int, QualityInfo>>()
      for (seg in nMinfo.split(';')) {
        val m = MINFO_RXP.find(seg) ?: continue
        val bitrate = m.groupValues[2]
        if (!seen.add(bitrate)) continue
        val size = m.groupValues[4].uppercase(Locale.US)
        when (bitrate) {
          "4000" -> ranked.add(4 to QualityInfo("flac24bit", size))
          "2000" -> ranked.add(3 to QualityInfo("flac", size))
          "320" -> ranked.add(2 to QualityInfo("320k", size))
          "128" -> ranked.add(1 to QualityInfo("128k", size))
        }
      }
      ranked.sortBy { it.first }
      return ranked.map { it.second }
    }

    private fun normalizeKuwoFullPicUrl(raw: String): String? {
      val trimmed = raw.trim()
      if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return null
      return trimmed
        .replace("/star/albumcover/120/", "/star/albumcover/500/")
        .replace("/star/starheads/120/", "/star/starheads/300/")
        .replace(Regex("^http://(img\\d+\\.kuwo\\.cn/)"), "https://$1")
    }

    internal fun resolveKuwoSearchPic(info: JSONObject): String? {
      for (key in listOf("pic", "albumpic", "musicPic")) {
        normalizeKuwoFullPicUrl(info.optString(key, ""))?.let { return it }
      }
      val albumShort = info.optString("web_albumpic_short", "").trim()
      if (albumShort.isNotEmpty()) {
        normalizeKuwoFullPicUrl(albumShort)?.let { return it }
        val normalized = if (albumShort.startsWith("120/")) "500/${albumShort.removePrefix("120/")}" else albumShort.trimStart('/')
        return "https://img4.kuwo.cn/star/albumcover/$normalized"
      }
      normalizeKuwoFullPicUrl(info.optString("hts_MVPIC", ""))?.let { return it }
      normalizeKuwoFullPicUrl(info.optString("artistPic", ""))?.let { return it }
      val artistShort = info.optString("web_artistpic_short", "").trim()
      if (artistShort.isNotEmpty()) {
        normalizeKuwoFullPicUrl(artistShort)?.let { return it }
        val normalized = if (artistShort.startsWith("120/")) "300/${artistShort.removePrefix("120/")}" else artistShort.trimStart('/')
        return "https://img1.kuwo.cn/star/starheads/$normalized"
      }
      return null
    }

    internal fun parseSearchResponse(body: JSONObject, page: Int, limit: Int): SearchMusicResult {
      val arr = body.optJSONArray("abslist") ?: JSONArray()
      val tracks = ArrayList<MusicTrack>(arr.length())
      for (i in 0 until arr.length()) {
        val info = arr.optJSONObject(i) ?: continue
        val nMinfo = info.optString("N_MINFO", "")
        if (nMinfo.isBlank()) continue
        val songId = info.optString("MUSICRID", "").removePrefix("MUSIC_").trim()
        if (songId.isEmpty()) continue
        val durSec = info.optString("DURATION", "").toIntOrNull() ?: 0
        tracks.add(
          MusicTrack(
            id = "kw_$songId",
            source = "kw",
            songId = songId,
            name = SdkCryptoUtils.decodeHtmlEntities(info.optString("SONGNAME")),
            singer = formatSinger(info.optString("ARTIST")),
            albumName = SdkCryptoUtils.decodeHtmlEntities(info.optString("ALBUM")),
            albumId = SdkCryptoUtils.decodeHtmlEntities(info.optString("ALBUMID")).takeIf { it.isNotBlank() },
            interval = if (durSec > 0) formatPlayTime(durSec.toDouble()) else "",
            durationSec = durSec.toDouble(),
            img = resolveKuwoSearchPic(info),
            qualities = parseMinfoQualities(nMinfo),
          ),
        )
      }
      val total = body.optString("TOTAL", "0").toIntOrNull() ?: tracks.size
      return SearchMusicResult(
        source = "kw",
        list = tracks,
        total = total,
        page = page,
        limit = limit,
        allPage = ceil(total.toDouble() / limit.coerceAtLeast(1)).toInt().coerceAtLeast(1),
      )
    }

    internal fun parseLrcText(rawLrc: String): LyricInfo {
      val lines = rawLrc.split(Regex("\r\n|\r|\n"))
      val tags = ArrayList<String>()
      data class Entry(var time: String, val text: String)
      val arr = ArrayList<Entry>()
      for (raw in lines) {
        val line = raw.trim()
        val m = TIME_LINE_RXP.find(line)
        if (m != null) {
          val text = line.substring(m.range.last + 1).trim()
          var time = m.groupValues[1]
          if (Regex("""\.\d\d$""").containsMatchIn(time)) time += "0"
          arr.add(Entry(time, text))
        } else if (KwLrcTools.TAG_LINE_RXP.containsMatchIn(line)) {
          tags.add(line)
        }
      }
      val lrcSet = HashSet<String>()
      val lrc = ArrayList<Entry>()
      val lrcT = ArrayList<Entry>()
      var isLyricx = false
      for (item in arr) {
        if (lrcSet.contains(item.time)) {
          if (lrc.size < 2) continue
          val prev = lrc.removeAt(lrc.lastIndex)
          prev.time = lrc.last().time
          lrcT.add(prev)
          lrc.add(item)
        } else {
          lrc.add(item)
          lrcSet.add(item.time)
        }
        if (!isLyricx && LYRICX_TAG_RXP.containsMatchIn(item.text)) isLyricx = true
      }
      if (!isLyricx && lrcT.size > lrc.size * 0.3 && lrc.size - lrcT.size > 6) {
        throw IllegalStateException("Invalid kuwo lyric pairs")
      }
      fun transform(entries: List<Entry>): String {
        val tagPrefix = if (tags.isNotEmpty()) tags.joinToString("\n") + "\n" else ""
        val body = if (entries.isEmpty()) "暂无歌词" else entries.joinToString("\n") { "[${it.time}]${it.text}" }
        return SdkCryptoUtils.decodeHtmlEntities(tagPrefix + body)
      }

      val rawMain = transform(lrc)
      val rawTrans = if (lrcT.isNotEmpty()) {
        KwLrcTools.WORD_TIME_ALL_RXP.replace(transform(lrcT), "")
      } else {
        ""
      }
      val lx = try {
        KwLrcTools.parse(rawMain)
      } catch (_: Exception) {
        ""
      }
      val plain = KwLrcTools.WORD_TIME_ALL_RXP.replace(rawMain, "")
      if (!EXIST_TIME_RXP.containsMatchIn(plain)) throw IllegalStateException("Get lyric failed")
      return LyricInfo(lyric = plain, tlyric = rawTrans, lxlyric = lx)
    }
  }

  override suspend fun searchMusic(keyword: String, page: Int, limit: Int): SearchMusicResult {
    var lastErr: Exception? = null
    for (attempt in 0..2) {
      try {
        val url = "http://search.kuwo.cn/r.s?client=kt&all=${SdkCryptoUtils.urlEncode(keyword)}" +
          "&pn=${page - 1}&rn=$limit&uid=794762570&ver=kwplayer_ar_9.2.2.1&vipver=1" +
          "&show_copyright_off=1&newver=1&ft=music&cluster=0&strategy=2012&encoding=utf8" +
          "&rformat=json&vermerge=1&mobi=1&issubtitle=1"
        val resp = SdkHttp.getText(url)
        val obj = JSONObject(resp.body)
        if (obj.optString("TOTAL") != "0" && obj.optString("SHOW") == "0") continue
        return parseSearchResponse(obj, page, limit)
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        lastErr = e
      }
    }
    throw lastErr ?: IllegalStateException("Kuwo search failed")
  }

  override suspend fun getHotSearch(): List<String> {
    val resp = SdkHttp.getText(
      "http://hotword.kuwo.cn/hotword.s?prod=kwplayer_ar_9.3.0.1&corp=kuwo&newver=2" +
        "&vipver=9.3.0.1&source=kwplayer_ar_9.3.0.1_40.apk&p2p=1&notrace=0&uid=0" +
        "&plat=kwplayer_ar&rformat=json&encoding=utf8&tabid=1",
      headers = DALVIK_HEADERS,
    )
    val obj = JSONObject(resp.body)
    if (resp.statusCode != 200 || obj.optString("status") != "ok") {
      throw IllegalStateException("获取热搜词失败")
    }
    val arr = obj.optJSONArray("tagvalue") ?: return emptyList()
    return List(arr.length()) { i -> arr.optJSONObject(i)?.optString("key", "").orEmpty() }
      .filter { it.isNotBlank() }
  }

  override suspend fun getLeaderboards(): List<LeaderboardItem> = LEADERBOARDS

  override suspend fun getLeaderboardDetail(bangId: String, page: Int): LeaderboardDetailResult {
    val cleanId = bangId.removePrefix("kw__")
    val limit = 100
    var lastErr: Exception? = null
    for (attempt in 0..2) {
      try {
        val reqBody = JSONObject().apply {
          put("uid", "")
          put("devId", "")
          put("sFrom", "kuwo_sdk")
          put("user_type", "AP")
          put("carSource", "kwplayercar_ar_6.0.1.0_apk_keluze.apk")
          put("id", cleanId)
          put("pn", page - 1)
          put("rn", limit)
        }.toString()
        val url = "https://wbd.kuwo.cn/api/bd/bang/bang_info?${KwWbdCrypto.buildParam(reqBody)}"
        val resp = SdkHttp.getText(url)
        val raw = KwWbdCrypto.decodeData(resp.body)
        val data = raw.optJSONObject("data")
        val listArr = data?.optJSONArray("musiclist")
        if (resp.statusCode != 200 || raw.optInt("code") != 200 || listArr == null) continue
        val tracks = ArrayList<MusicTrack>(listArr.length())
        for (i in 0 until listArr.length()) {
          val item = listArr.optJSONObject(i) ?: continue
          val sid = item.opt("id")?.toString()?.trim().orEmpty()
          if (sid.isEmpty()) continue
          val durSec = item.opt("duration")?.toString()?.toIntOrNull() ?: 0
          tracks.add(
            MusicTrack(
              id = "kw_$sid",
              source = "kw",
              songId = sid,
              name = SdkCryptoUtils.decodeHtmlEntities(item.optString("name")),
              singer = formatSinger(item.optString("artist")),
              albumName = SdkCryptoUtils.decodeHtmlEntities(item.optString("album")),
              albumId = item.opt("albumId")?.toString()?.takeIf { it.isNotBlank() },
              interval = formatPlayTime(durSec.toDouble()),
              durationSec = durSec.toDouble(),
              img = resolveKuwoSearchPic(item),
              qualities = parseMinfoQualities(item.optString("n_minfo")),
            ),
          )
        }
        val total = data.opt("total")?.toString()?.toIntOrNull() ?: tracks.size
        return LeaderboardDetailResult("kw", tracks, total, page, limit)
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        lastErr = e
      }
    }
    throw lastErr ?: IllegalStateException("Kuwo leaderboard failed")
  }

  override suspend fun getSongListTags(): SongListTagsResult = coroutineScope {
    val tagsDeferred = async {
      val resp = SdkHttp.getText(
        "http://wapi.kuwo.cn/api/pc/classify/playlist/getTagList?cmd=rcm_keyword_playlist" +
          "&user=0&prod=kwplayer_pc_9.0.5.0&vipver=9.0.5.0&source=kwplayer_pc_9.0.5.0" +
          "&loginUid=0&loginSid=0&appUid=76039576",
      )
      val body = JSONObject(resp.body)
      if (body.optInt("code") != 200) throw IllegalStateException("Failed to load kw tags")
      val data = body.optJSONArray("data") ?: JSONArray()
      List(data.length()) { i ->
        val group = data.optJSONObject(i) ?: return@List null
        val gId = group.opt("id")?.toString().orEmpty()
        val gName = group.optString("name")
        val sub = group.optJSONArray("data") ?: JSONArray()
        SongListTagGroup(
          name = gName,
          source = "kw",
          list = List(sub.length()) { j ->
            val t = sub.optJSONObject(j) ?: return@List null
            SongListTag(
              id = "${t.opt("id")}-${t.opt("digest")}",
              name = t.optString("name"),
              parentId = gId,
              parentName = gName,
              source = "kw",
            )
          }.filterNotNull(),
        )
      }.filterNotNull()
    }
    val hotDeferred = async {
      val resp = SdkHttp.getText(
        "http://wapi.kuwo.cn/api/pc/classify/playlist/getRcmTagList?loginUid=0&loginSid=0&appUid=76039576",
      )
      val body = JSONObject(resp.body)
      if (body.optInt("code") != 200) throw IllegalStateException("Failed to load kw hot tags")
      val arr = body.optJSONArray("data")?.optJSONObject(0)?.optJSONArray("data") ?: JSONArray()
      List(arr.length()) { i ->
        val t = arr.optJSONObject(i) ?: return@List null
        SongListTag(
          id = "${t.opt("id")}-${t.opt("digest")}",
          name = t.optString("name"),
          source = "kw",
        )
      }.filterNotNull()
    }
    SongListTagsResult(
      tags = tagsDeferred.await(),
      hotTags = hotDeferred.await(),
      source = "kw",
    )
  }

  override suspend fun getSongLists(sortId: String, tagId: String, page: Int): SongListPageResult {
    val limit = 36
    val parts = tagId.split('-')
    val tid = parts.getOrNull(0)?.takeIf { it.isNotBlank() }
    val digestType = parts.getOrNull(1)
    val order = if (sortId == "new") "new" else "hot"
    val url = when {
      tid == null ->
        "http://wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList?loginUid=0&loginSid=0&appUid=76039576&pn=$page&rn=$limit&order=$order"
      digestType == "43" ->
        "http://mobileinterfaces.kuwo.cn/er.s?type=get_pc_qz_data&f=web&id=$tid&prod=pc"
      else ->
        "http://wapi.kuwo.cn/api/pc/classify/playlist/getTagPlayList?loginUid=0&loginSid=0&appUid=76039576&pn=$page&id=$tid&rn=$limit"
    }
    val resp = SdkHttp.getText(url)
    if (tid != null && digestType == "43") {
      val arr = JSONArray(resp.body)
      val items = ArrayList<SongListItem>()
      val allowed = setOf("songlist", "list", "album")
      for (i in 0 until arr.length()) {
        val sub = arr.optJSONObject(i)?.optJSONArray("list") ?: continue
        for (j in 0 until sub.length()) {
          val it = sub.optJSONObject(j) ?: continue
          if (it.optString("type") !in allowed) continue
          items.add(
            SongListItem(
              id = "digest-${it.opt("digest")}__${it.opt("id")}",
              name = it.optString("name"),
              author = it.optString("uname"),
              img = it.optString("img").takeIf { s -> s.isNotBlank() },
              playCount = formatPlayCount(it.optLong("listencnt", 0L)),
              total = it.optInt("total", 0),
              desc = it.optString("desc").takeIf { s -> s.isNotBlank() },
              source = "kw",
            ),
          )
        }
      }
      return SongListPageResult(items, 1000, page, 1000, "kw")
    }
    val body = JSONObject(resp.body)
    if (body.optInt("code") != 200) throw IllegalStateException("Failed to load kw songlists")
    val data = body.optJSONObject("data") ?: JSONObject()
    val arr = data.optJSONArray("data") ?: JSONArray()
    val items = List(arr.length()) { i ->
      val it = arr.optJSONObject(i) ?: return@List null
      SongListItem(
        id = "digest-${it.opt("digest")}__${it.opt("id")}",
        name = it.optString("name"),
        author = it.optString("uname"),
        img = it.optString("img").takeIf { s -> s.isNotBlank() },
        playCount = formatPlayCount(it.optLong("listencnt", 0L)),
        total = it.optInt("total", 0),
        desc = it.optString("desc").takeIf { s -> s.isNotBlank() },
        source = "kw",
      )
    }.filterNotNull()
    return SongListPageResult(
      list = items,
      total = data.optInt("total", items.size),
      page = data.optInt("pn", page),
      limit = data.optInt("rn", limit),
      source = "kw",
    )
  }

  override suspend fun getSongListDetail(id: String, page: Int): SongListDetailResult {
    var cleanId = id.trim()
    var digest = "8"
    if (cleanId.contains('?') || cleanId.contains('&') || cleanId.contains(':') || cleanId.contains('/')) {
      cleanId = LIST_DETAIL_LINK_RXP.replace(cleanId, "$1")
    } else if (cleanId.startsWith("digest-")) {
      val split = cleanId.split("__", limit = 2)
      digest = split[0].removePrefix("digest-")
      cleanId = split.getOrElse(1) { cleanId }
    }
    if (digest == "13") {
      return getAlbumListDetail(cleanId, page)
    }
    if (digest == "5") {
      val infoResp = SdkHttp.getText(
        "http://qukudata.kuwo.cn/q.k?op=query&cont=ninfo&node=$cleanId&pn=0&rn=1&fmt=json&src=mbox&level=2",
      )
      val sourceId = JSONObject(infoResp.body).optJSONArray("child")?.optJSONObject(0)?.opt("sourceid")?.toString()
      if (!sourceId.isNullOrBlank()) cleanId = sourceId
    }
    val limit = 1000
    val resp = SdkHttp.getText(
      "http://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid=$cleanId&pn=${page - 1}&rn=$limit" +
        "&encode=utf8&keyset=pl2012&identity=kuwo&pcmp4=1&vipver=MUSIC_9.0.5.0_W1&newver=1",
    )
    val body = JSONObject(resp.body)
    if (body.optString("result") != "ok") throw IllegalStateException("Failed to load kw playlist detail")
    val arr = body.optJSONArray("musiclist") ?: JSONArray()
    val tracks = List(arr.length()) { i ->
      val item = arr.optJSONObject(i) ?: return@List null
      val sid = item.opt("id")?.toString()?.trim().orEmpty()
      if (sid.isEmpty()) return@List null
      val durSec = item.opt("duration")?.toString()?.toIntOrNull() ?: 0
      MusicTrack(
        id = "kw_$sid",
        source = "kw",
        songId = sid,
        name = SdkCryptoUtils.decodeHtmlEntities(item.optString("name")),
        singer = formatSinger(item.optString("artist")),
        albumName = SdkCryptoUtils.decodeHtmlEntities(item.optString("album")),
        albumId = item.opt("albumid")?.toString()?.takeIf { it.isNotBlank() },
        interval = formatPlayTime(durSec.toDouble()),
        durationSec = durSec.toDouble(),
        img = resolveKuwoSearchPic(item),
        qualities = parseMinfoQualities(item.optString("N_MINFO")),
      )
    }.filterNotNull()
    return SongListDetailResult(
      list = tracks,
      page = page,
      limit = body.optInt("rn", limit),
      total = body.optInt("total", tracks.size),
      source = "kw",
      info = SongListDetailInfo(
        name = SdkCryptoUtils.decodeHtmlEntities(body.optString("title")),
        img = body.optString("pic").takeIf { it.startsWith("http") },
        desc = SdkCryptoUtils.decodeHtmlEntities(body.optString("info")).takeIf { it.isNotBlank() },
        author = body.optString("uname"),
        playCount = formatPlayCount(body.optLong("playnum", 0L)),
      ),
    )
  }

  private suspend fun getAlbumListDetail(albumId: String, page: Int): SongListDetailResult {
    val limit = 1000
    val resp = SdkHttp.getText(
      "http://search.kuwo.cn/r.s?pn=${page - 1}&rn=$limit&stype=albuminfo&albumid=$albumId" +
        "&show_copyright_off=0&encoding=utf&vipver=MUSIC_9.1.0",
    )
    val body = KwCrypto.objStr2JSON(resp.body)
    val albumName = SdkCryptoUtils.decodeHtmlEntities(body.optString("name"))
    val arr = body.optJSONArray("musiclist") ?: throw IllegalStateException("Failed to load kw album")
    val tracks = List(arr.length()) { i ->
      val item = arr.optJSONObject(i) ?: return@List null
      val sid = item.opt("id")?.toString()?.trim().orEmpty()
      val formats = item.optString("formats").split('|')
      val quals = ArrayList<QualityInfo>()
      if ("MP3128" in formats) quals.add(QualityInfo("128k"))
      if ("MP3H" in formats) quals.add(QualityInfo("320k"))
      if ("ALFLAC" in formats) quals.add(QualityInfo("flac"))
      if ("HIRFLAC" in formats) quals.add(QualityInfo("flac24bit"))
      MusicTrack(
        id = "kw_$sid",
        source = "kw",
        songId = sid,
        name = SdkCryptoUtils.decodeHtmlEntities(item.optString("name")),
        singer = formatSinger(item.optString("artist")),
        albumName = albumName,
        albumId = albumId,
        img = item.optString("pic").takeIf { it.startsWith("http") },
        qualities = quals,
      )
    }.filterNotNull()
    return SongListDetailResult(
      list = tracks,
      page = page,
      limit = limit,
      total = body.optInt("songnum", tracks.size),
      source = "kw",
      info = SongListDetailInfo(
        name = albumName,
        img = body.optString("img").takeIf { it.startsWith("http") },
        desc = SdkCryptoUtils.decodeHtmlEntities(body.optString("info")).takeIf { it.isNotBlank() },
        author = body.optString("artist"),
        playCount = null,
      ),
    )
  }

  override suspend fun searchSongLists(keyword: String, page: Int, limit: Int): SongListPageResult {
    val resp = SdkHttp.getText(
      "http://search.kuwo.cn/r.s?all=${SdkCryptoUtils.urlEncode(keyword)}&pn=${page - 1}&rn=$limit" +
        "&rformat=json&encoding=utf8&ver=mbox&vipver=MUSIC_8.7.7.0_BCS37&plat=pc" +
        "&devid=28156413&ft=playlist&pay=0&needliveshow=0",
    )
    val body = KwCrypto.objStr2JSON(resp.body)
    val arr = body.optJSONArray("abslist") ?: JSONArray()
    val items = List(arr.length()) { i ->
      val it = arr.optJSONObject(i) ?: return@List null
      SongListItem(
        id = it.optString("playlistid"),
        name = SdkCryptoUtils.decodeHtmlEntities(it.optString("name")),
        author = SdkCryptoUtils.decodeHtmlEntities(it.optString("nickname")),
        img = it.optString("pic").takeIf { s -> s.isNotBlank() },
        playCount = formatPlayCount(it.optLong("playcnt", 0L)),
        total = it.optString("songnum", "0").toIntOrNull() ?: 0,
        desc = SdkCryptoUtils.decodeHtmlEntities(it.optString("intro")).takeIf { s -> s.isNotBlank() },
        source = "kw",
      )
    }.filterNotNull()
    val total = body.optString("TOTAL", "0").toIntOrNull() ?: items.size
    return SongListPageResult(items, total, page, limit, "kw")
  }

  override suspend fun getLyric(track: MusicTrack): LyricInfo {
    val url = "http://mlyric.kuwo.cn/mobi.s?f=web&type=lyric&lrcx=1&rid=${track.songId}&encode=utf8"
    val resp = SdkHttp.getBytes(url)
    if (resp.statusCode != 200) throw IllegalStateException("Get lyric failed (${resp.statusCode})")
    val lrcText = KwCrypto.decodeLyricBytes(resp.body, isGetLyricx = true)
    if (lrcText.isBlank()) throw IllegalStateException("Get lyric failed")
    return parseLrcText(lrcText)
  }

  override suspend fun getComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult {
    return fetchComments(track.songId, "get_comment", page, limit)
  }

  override suspend fun getHotComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult {
    return fetchComments(track.songId, "get_rec_comment", page, limit)
  }

  private suspend fun fetchComments(songId: String, type: String, page: Int, limit: Int): CommentPageResult {
    val start = limit * (page - 1)
    val resp = SdkHttp.getText(
      "http://ncomment.kuwo.cn/com.s?f=web&type=$type&aapiver=1&prod=kwplayer_ar_10.5.2.0" +
        "&digest=15&sid=$songId&start=$start&msgflag=1&count=$limit&newver=3&uid=0",
      headers = DALVIK_HEADERS,
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optString("code") != "200") {
      throw IllegalStateException("获取评论失败")
    }
    val arrKey = if (type == "get_rec_comment") "hot_comments" else "comments"
    val countKey = if (type == "get_rec_comment") "hot_comments_counts" else "comments_counts"
    val total = body.optInt(countKey, 0)
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    fun mapList(arr: JSONArray?): List<CommentItem> {
      if (arr == null) return emptyList()
      return List(arr.length()) { i ->
        val it = arr.optJSONObject(i) ?: return@List null
        val tSec = it.opt("time")?.toString()?.toLongOrNull() ?: 0L
        val tMs = tSec * 1000L
        CommentItem(
          id = it.opt("id")?.toString().orEmpty(),
          text = it.optString("msg"),
          timeMs = tMs,
          timeStr = if (tMs > 0L) fmt.format(Date(tMs)) else "",
          location = null,
          userName = it.optString("u_name"),
          avatar = it.optString("u_pic").takeIf { s -> s.isNotBlank() },
          likedCount = it.optInt("like_num", 0),
          reply = mapList(it.optJSONArray("child_comments")),
        )
      }.filterNotNull()
    }

    return CommentPageResult(
      source = "kw",
      comments = mapList(body.optJSONArray(arrKey)),
      total = total,
      page = page,
      limit = limit,
      maxPage = ceil(total.toDouble() / limit.coerceAtLeast(1)).toInt().coerceAtLeast(1),
    )
  }

  override suspend fun getPicUrl(track: MusicTrack): String? {
    if (!track.img.isNullOrBlank()) return track.img
    val resp = SdkHttp.getText(
      "http://artistpicserver.kuwo.cn/pic.web?corp=kuwo&type=rid_pic&pictype=500&size=500&rid=${track.songId}",
    )
    val url = resp.body.trim()
    return url.takeIf { it.startsWith("http") }
  }
}
