package com.startips.xmusic.data.musicsdk.tx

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

data class TxTrackRelationResult(
  val similarSongs: List<MusicTrack>,
  val relatedPlaylists: List<SongListItem>,
)

/**
 * Pure Kotlin QQ Music (`tx`) SDK ported 1:1 from `dev:src/utils/musicSdk/tx/`.
 */
class TxMusicSdk : MusicPlatformSdk {
  override val sourceId: String = "tx"

  private val periodsCache = ConcurrentHashMap<String, String>()
  private val numericSongIdCache = ConcurrentHashMap<String, String>()

  companion object {
    private const val QQ_SIGN_UA = "QQMusic 14090508(android 12)"
    private const val WIN_UA = "Mozilla/5.0 (compatible; MSIE 9.0; Windows NT 6.1; WOW64; Trident/5.0)"
    // QQ Music music.globalComment.CommentRead rejects PageSize > 25 with req.code = 10000
    internal const val MAX_COMMENT_PAGE_SIZE = 25

    internal fun clampCommentPageSize(limit: Int): Int = limit.coerceIn(1, MAX_COMMENT_PAGE_SIZE)

    internal fun buildHotCommentsPayload(songId: String, page: Int, limit: Int): String {
      val effectiveLimit = clampCommentPageSize(limit)
      val safePage = page.coerceAtLeast(1)
      return JSONObject().apply {
        put("comm", JSONObject().apply {
          put("cv", 4747474); put("ct", 24); put("format", "json")
          put("inCharset", "utf-8"); put("outCharset", "utf-8")
          put("notice", 0); put("platform", "yqq.json"); put("needNewCode", 1); put("uin", 0)
        })
        put("req", JSONObject().apply {
          put("module", "music.globalComment.CommentRead")
          put("method", "GetHotCommentList")
          put("param", JSONObject().apply {
            put("BizType", 1); put("BizId", songId); put("LastCommentSeqNo", "")
            put("PageSize", effectiveLimit); put("PageNum", safePage - 1)
            put("HotType", 1); put("WithAirborne", 0); put("PicEnable", 1)
          })
        })
      }.toString()
    }
    private val PERIOD_LIST_RXP = Regex("""<i class="play_cover__btn c_tx_link js_icon_play" data-listkey=".+?" data-listname=".+?" data-tid=".+?" data-date=".+?" .+?<\/i>""")
    private val PERIOD_ITEM_RXP = Regex("""data-listname="(.+?)" data-tid=".*?\/(.+?)" data-date="(.+?)" .+?<\/i>""")
    private val HOT_TAG_HTML_RXP = Regex("""class="c_bg_link js_tag_item" data-id="\w+">.+?</a>""")
    private val HOT_TAG_RXP = Regex("""data-id="(\w+)">(.+?)</a>""")
    private val LIST_DETAIL_LINK_RXP = Regex("""/playlist/(\d+)""")
    private val LIST_DETAIL_LINK2_RXP = Regex("""id=(\d+)""")

    private val LINE_TIME_RXP = Regex("""^\[(\d+),\d+]""")
    private val LINE_TIME2_RXP = Regex("""^\[([\d:.]+)]""")
    private val WORD_TIME_RXP = Regex("""\(\d+,\d+\)""")
    private val WORD_TIME_ALL_RXP = Regex("""\((\d+),(\d+)\)""")
    private val REMOVE_TAG_PREFIX_RXP = Regex("""^[\S\s]*?LyricContent="""")
    private val REMOVE_TAG_SUFFIX_RXP = Regex(""""\s*/>[\S\s]*?$""")

    val LEADERBOARDS: List<LeaderboardItem> = listOf(
      "4" to "流行指数榜", "26" to "热歌榜", "27" to "新歌榜", "62" to "飙升榜",
      "58" to "说唱榜", "57" to "喜力电音榜", "28" to "网络歌曲榜", "5" to "内地榜",
      "3" to "欧美榜", "59" to "香港地区榜", "16" to "韩国榜", "60" to "抖快榜",
      "29" to "影视金曲榜", "17" to "日本榜", "52" to "腾讯音乐人原创榜", "36" to "K歌金曲榜",
      "61" to "台湾地区榜", "63" to "DJ舞曲榜", "64" to "综艺新歌榜", "65" to "国风热歌榜",
      "67" to "听歌识曲榜", "72" to "动漫音乐榜", "73" to "游戏音乐榜", "75" to "有声榜",
      "131" to "校园音乐人排行榜",
    ).map { (bangId, name) -> LeaderboardItem("tx__$bangId", name, bangId, "tx") }

    private val EMOJIS = mapOf(
      "e400846" to "😘", "e400874" to "😴", "e400825" to "😃", "e400847" to "😙",
      "e400835" to "😍", "e400873" to "😳", "e400836" to "😎", "e400867" to "😭",
      "e400832" to "😊", "e400837" to "😏", "e400875" to "😫", "e400831" to "😉",
      "e400855" to "😡", "e400823" to "😄", "e400862" to "😨", "e400844" to "😖",
      "e400841" to "😓", "e400830" to "😈", "e400828" to "😆", "e400833" to "😋",
      "e400822" to "😀", "e400843" to "😕", "e400829" to "😇", "e400824" to "😂",
      "e400834" to "😌", "e400877" to "😷", "e400132" to "🍉", "e400181" to "🍺",
      "e401067" to "☕️", "e400186" to "🥧", "e400343" to "🐷", "e400116" to "🌹",
      "e400126" to "🍃", "e400613" to "💋", "e401236" to "❤️", "e400622" to "💔",
      "e400637" to "💣", "e400643" to "💩", "e400773" to "🔪", "e400102" to "🌛",
      "e401328" to "🌞", "e400420" to "👏", "e400914" to "🙌", "e400408" to "👍",
      "e400414" to "👎", "e401121" to "✋", "e400396" to "👋", "e400384" to "👉",
      "e401115" to "✊", "e400402" to "👌", "e400905" to "🙈", "e400906" to "🙉",
      "e400907" to "🙊", "e400562" to "👻", "e400932" to "🙏", "e400644" to "💪",
      "e400611" to "💉", "e400185" to "🎁", "e400655" to "💰", "e400325" to "🐥",
      "e400612" to "💊", "e400198" to "🎉", "e401685" to "⚡️", "e400631" to "💝",
      "e400768" to "🔥", "e400432" to "👑",
    )

    private fun joinSingers(arr: JSONArray?): String {
      if (arr == null) return ""
      val names = ArrayList<String>(arr.length())
      for (i in 0 until arr.length()) {
        val name = arr.optJSONObject(i)?.optString("name", "").orEmpty().trim()
        if (name.isNotEmpty()) names.add(SdkCryptoUtils.decodeHtmlEntities(name))
      }
      return names.joinToString("、")
    }

    internal fun parseTrackItem(item: JSONObject): MusicTrack? {
      val file = item.optJSONObject("file") ?: return null
      val mediaMid = file.optString("media_mid", "").trim()
      if (mediaMid.isEmpty()) return null
      val mid = item.optString("mid", "").trim()
      if (mid.isEmpty()) return null

      val quals = ArrayList<QualityInfo>()
      val s128 = file.optLong("size_128mp3", 0L)
      if (s128 > 0L) quals.add(QualityInfo("128k", formatFileSize(s128)))
      val s320 = file.optLong("size_320mp3", 0L)
      if (s320 > 0L) quals.add(QualityInfo("320k", formatFileSize(s320)))
      val sFlac = file.optLong("size_flac", 0L)
      if (sFlac > 0L) quals.add(QualityInfo("flac", formatFileSize(sFlac)))
      val sHi = file.optLong("size_hires", 0L)
      if (sHi > 0L) quals.add(QualityInfo("flac24bit", formatFileSize(sHi)))

      val album = item.optJSONObject("album")
      val albumName = SdkCryptoUtils.decodeHtmlEntities(album?.optString("name", "").orEmpty())
      val albumMid = album?.optString("mid", "").orEmpty()
      val singersArr = item.optJSONArray("singer")
      val firstSingerMid = singersArr?.optJSONObject(0)?.optString("mid", "").orEmpty()
      val imgUrl = when {
        albumMid.isBlank() || albumMid == "空" ->
          if (firstSingerMid.isNotBlank()) "https://y.gtimg.cn/music/photo_new/T001R500x500M000$firstSingerMid.jpg" else null
        else -> "https://y.gtimg.cn/music/photo_new/T002R500x500M000$albumMid.jpg"
      }
      val durSec = item.optInt("interval", 0)
      return MusicTrack(
        id = "tx_$mid",
        source = "tx",
        songId = mid,
        name = SdkCryptoUtils.decodeHtmlEntities(item.optString("title")),
        singer = joinSingers(singersArr),
        albumName = albumName,
        albumId = albumMid.takeIf { it.isNotBlank() },
        interval = if (durSec > 0) formatPlayTime(durSec.toDouble()) else "",
        durationSec = durSec.toDouble(),
        img = imgUrl,
        qualities = quals,
        strMediaMid = mediaMid,
        albumMid = albumMid,
        txSongId = item.opt("id")?.toString()?.takeIf { it.isNotBlank() },
      )
    }

    internal fun parseQrcXmlLyric(rawLrc: String?, rawTlrc: String?, rawRlrc: String?): LyricInfo {
      fun msFormat(timeMs: Long): String {
        val ms = timeMs % 1000L
        val secTotal = timeMs / 1000L
        val m = secTotal / 60L
        val s = secTotal % 60L
        return String.format(Locale.US, "[%02d:%02d.%03d]", m, s, ms)
      }

      fun removeTag(str: String): String {
        var s = REMOVE_TAG_PREFIX_RXP.replace(str, "")
        s = REMOVE_TAG_SUFFIX_RXP.replace(s, "")
        return s
      }

      fun parseMain(text: String): Pair<String, String> {
        val clean = text.trim().replace("\r", "")
        if (clean.isEmpty()) return "" to ""
        val lrcLines = ArrayList<String>()
        val lxlrcLines = ArrayList<String>()
        for (rawLine in clean.split('\n')) {
          val line = rawLine.trim()
          val m = LINE_TIME_RXP.find(line)
          if (m == null) {
            if (line.startsWith("[offset")) {
              lrcLines.add(line)
              lxlrcLines.add(line)
            } else if (LINE_TIME2_RXP.containsMatchIn(line)) {
              lrcLines.add(line)
            }
            continue
          }
          val startMs = m.groupValues[1].toLongOrNull() ?: continue
          val startTag = msFormat(startMs)
          val words = line.substring(m.range.last + 1)
          lrcLines.add(startTag + words.replace(WORD_TIME_RXP, ""))
          val matches = WORD_TIME_ALL_RXP.findAll(words).toList()
          if (matches.isEmpty()) continue
          val parts = words.split(WORD_TIME_RXP)
          val sb = StringBuilder(startTag)
          for (i in matches.indices) {
            val wt = matches[i]
            val offsetMs = (wt.groupValues[1].toLongOrNull() ?: startMs) - startMs
            val durMs = wt.groupValues[2].toLongOrNull() ?: 0L
            sb.append("<").append(offsetMs.coerceAtLeast(0L)).append(',').append(durMs).append('>')
            sb.append(parts.getOrElse(i) { "" })
          }
          lxlrcLines.add(sb.toString())
        }
        return lrcLines.joinToString("\n") to lxlrcLines.joinToString("\n")
      }

      fun parseRoma(text: String): String {
        val clean = text.trim().replace("\r", "")
        if (clean.isEmpty()) return ""
        val out = ArrayList<String>()
        for (rawLine in clean.split('\n')) {
          val line = rawLine.trim()
          val m = LINE_TIME_RXP.find(line) ?: continue
          val startMs = m.groupValues[1].toLongOrNull() ?: continue
          val words = line.substring(m.range.last + 1).replace(WORD_TIME_RXP, "")
          out.add(msFormat(startMs) + words)
        }
        return out.joinToString("\n")
      }

      fun getIntv(label: String): Long {
        val normalized = if ('.' in label) label else "$label.0"
        val parts = normalized.split(':', '.').toMutableList()
        while (parts.size < 3) parts.add(0, "0")
        val min = parts[0].toLongOrNull() ?: 0L
        val sec = parts[1].toLongOrNull() ?: 0L
        val ms = parts[2].take(3).padEnd(3, '0').toLongOrNull() ?: 0L
        return min * 60_000L + sec * 1_000L + ms
      }

      fun fixTimeTag(target: String, baseLrc: String): String {
        if (target.isBlank() || baseLrc.isBlank()) return target
        val targetLines = target.split('\n')
        val baseEntries = baseLrc.split('\n').mapNotNull { baseLine ->
          val bm = LINE_TIME2_RXP.find(baseLine) ?: return@mapNotNull null
          getIntv(bm.groupValues[1]) to bm.value
        }
        if (baseEntries.isEmpty()) return target
        val used = BooleanArray(baseEntries.size)
        val out = ArrayList<String>()
        for (line in targetLines) {
          val m = LINE_TIME2_RXP.find(line) ?: continue
          val words = line.substring(m.range.last + 1)
          if (words.isBlank()) continue
          val t1 = getIntv(m.groupValues[1])
          var bestIdx = -1
          var bestDiff = 100L
          for (i in baseEntries.indices) {
            if (used[i]) continue
            val diff = abs(t1 - baseEntries[i].first)
            if (diff < bestDiff) {
              bestDiff = diff
              bestIdx = i
              if (diff == 0L) break
            }
          }
          if (bestIdx >= 0) {
            used[bestIdx] = true
            out.add(baseEntries[bestIdx].second + words)
          }
        }
        return out.joinToString("\n")
      }

      val (lyric, lxlyric) = if (!rawLrc.isNullOrBlank()) parseMain(removeTag(rawLrc)) else ("" to "")
      val rlyric = if (!rawRlrc.isNullOrBlank()) fixTimeTag(parseRoma(removeTag(rawRlrc)), lyric) else ""
      val tlyric = if (!rawTlrc.isNullOrBlank()) fixTimeTag(rawTlrc.trim().replace("\r", ""), lyric) else ""
      return LyricInfo(lyric = lyric, tlyric = tlyric, rlyric = rlyric, lxlyric = lxlyric)
    }

    private fun replaceTxEmojis(msg: String): String {
      var res = msg.replace("\\n", "\n")
      val matches = Regex("""\[em](e\d+)\[/em]""").findAll(res).map { it.groupValues[1] }.toSet()
      for (code in matches) {
        val emoji = EMOJIS[code] ?: ""
        res = res.replace("[em]$code[/em]", emoji)
      }
      return res
    }

    internal fun parseSimilarSongsResponse(body: JSONObject): List<MusicTrack> {
      val simi = body.optJSONObject("simiSongs") ?: return emptyList()
      if (simi.optInt("code", -1) != 0) return emptyList()
      val data = simi.optJSONObject("data") ?: return emptyList()
      val vec = data.optJSONArray("vecSong") ?: return emptyList()
      val seen = HashSet<String>(vec.length())
      val tracks = ArrayList<MusicTrack>(vec.length())
      for (i in 0 until vec.length()) {
        val entry = vec.optJSONObject(i) ?: continue
        val trackObj = entry.optJSONObject("track") ?: entry
        val parsed = parseTrackItem(trackObj) ?: continue
        if (seen.add(parsed.id)) {
          tracks.add(parsed)
        }
      }
      return tracks
    }

    internal fun parseRelatedPlaylistsResponse(body: JSONObject): List<SongListItem> {
      val rel = body.optJSONObject("relPlaylists") ?: return emptyList()
      if (rel.optInt("code", -1) != 0) return emptyList()
      val data = rel.optJSONObject("data") ?: return emptyList()
      val vec = data.optJSONArray("vecPlaylist") ?: return emptyList()
      val seen = HashSet<String>(vec.length())
      val playlists = ArrayList<SongListItem>(vec.length())
      for (i in 0 until vec.length()) {
        val item = vec.optJSONObject(i) ?: continue
        val tid = item.opt("tid")?.takeIf { it !== JSONObject.NULL }?.toString()?.trim().orEmpty()
        if (tid.isEmpty() || tid == "0" || !seen.add(tid)) continue
        val title = SdkCryptoUtils.decodeHtmlEntities(item.optString("title", "").trim())
        if (title.isEmpty()) continue
        val cover = item.optString("cover", "").trim()
          .replace("http://", "https://")
          .takeIf { it.isNotBlank() }
        val playCntRaw = item.optString("playCnt", "").trim().takeIf { it.isNotBlank() }
        playlists.add(
          SongListItem(
            id = tid,
            name = title,
            author = SdkCryptoUtils.decodeHtmlEntities(item.optString("creator", "").trim()),
            img = cover,
            playCount = playCntRaw,
            total = item.optInt("songNum", 0),
            source = "tx",
          ),
        )
      }
      return playlists
    }
  }

  private suspend fun signRequest(payloadJson: String): JSONObject {
    val sign = TxCrypto.zzcSign(payloadJson)
    val resp = SdkHttp.postJson(
      url = "https://u.y.qq.com/cgi-bin/musics.fcg?sign=$sign",
      jsonBody = payloadJson,
      headers = mapOf("User-Agent" to QQ_SIGN_UA),
    )
    return JSONObject(resp.body)
  }

  private fun buildSearchId(): String {
    val hex = buildString(32) {
      repeat(32) { append(Integer.toHexString((0..15).random()).uppercase(Locale.US)) }
    }
    return hex + String.format(Locale.US, "%05d", (0..99999).random())
  }

  override suspend fun searchMusic(keyword: String, page: Int, limit: Int): SearchMusicResult {
    var lastErr: Exception? = null
    for (attempt in 0..3) {
      try {
        val payload = JSONObject().apply {
          put("comm", JSONObject().apply {
            put("_channelid", "0")
            put("_os_version", "6.2.9200-2")
            put("ct", "19")
            put("cv", "2151")
            put("guid", "1F70E520B2EAA7D25E11760783C53CA9")
            put("patch", "118")
            put("psrf_access_token_expiresAt", 0)
            put("psrf_qqaccess_token", "")
            put("psrf_qqopenid", "")
            put("psrf_qqunionid", "")
            put("tmeAppID", "qqmusic")
            put("tmeLoginType", 0)
            put("uin", "0")
            put("wid", "7223299733393904640")
          })
          put("music.search.SearchCgiService", JSONObject().apply {
            put("module", "music.search.SearchCgiService")
            put("method", "DoSearchForQQMusicDesktop")
            put("param", JSONObject().apply {
              put("grp", 1)
              put("num_per_page", limit)
              put("page_num", page)
              put("query", keyword)
              put("remoteplace", "txt.newclient.top")
              put("search_type", 0)
              put("searchid", buildSearchId())
            })
          })
        }.toString()
        val root = signRequest(payload)
        val req = root.optJSONObject("music.search.SearchCgiService") ?: root.optJSONObject("req")
        if (root.optInt("code", -1) != 0 || req == null || req.optInt("code", -1) != 0) continue
        val data = req.optJSONObject("data") ?: JSONObject()
        val body = data.optJSONObject("body") ?: JSONObject()
        val meta = data.optJSONObject("meta") ?: JSONObject()
        val arr = body.optJSONObject("song")?.optJSONArray("list") ?: JSONArray()
        val tracks = ArrayList<MusicTrack>(arr.length())
        for (i in 0 until arr.length()) {
          val item = arr.optJSONObject(i) ?: continue
          parseTrackItem(item)?.let(tracks::add)
        }
        val total = meta.optInt("sum", tracks.size)
        return SearchMusicResult(
          source = "tx",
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
    throw lastErr ?: IllegalStateException("QQ Music search failed")
  }

  override suspend fun getHotSearch(): List<String> {
    val payload = JSONObject().apply {
      put("comm", JSONObject().apply {
        put("ct", "19")
        put("cv", "1803")
        put("guid", "0")
        put("patch", "118")
        put("psrf_access_token_expiresAt", 0)
        put("psrf_qqaccess_token", "")
        put("psrf_qqopenid", "")
        put("psrf_qqunionid", "")
        put("tmeAppID", "qqmusic")
        put("tmeLoginType", 0)
        put("uin", "0")
        put("wid", "0")
      })
      put("hotkey", JSONObject().apply {
        put("method", "GetHotkeyForQQMusicPC")
        put("module", "tencent_musicsoso_hotkey.HotkeyService")
        put("param", JSONObject().apply {
          put("search_id", "")
          put("uin", 0)
        })
      })
    }.toString()
    val resp = SdkHttp.postJson(
      url = "https://u.y.qq.com/cgi-bin/musicu.fcg",
      jsonBody = payload,
      headers = mapOf("Referer" to "https://y.qq.com/portal/player.html"),
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optInt("code", -1) != 0) {
      throw IllegalStateException("获取热搜词失败")
    }
    val arr = body.optJSONObject("hotkey")?.optJSONObject("data")?.optJSONArray("vec_hotkey") ?: return emptyList()
    return List(arr.length()) { i -> arr.optJSONObject(i)?.optString("query", "").orEmpty() }
      .filter { it.isNotBlank() }
  }

  override suspend fun getLeaderboards(): List<LeaderboardItem> = LEADERBOARDS

  private suspend fun resolveLeaderboardPeriod(bangId: String): String {
    periodsCache[bangId]?.let { return it }
    val resp = SdkHttp.getText("https://c.y.qq.com/node/pc/wk_v15/top.html")
    for (m in PERIOD_LIST_RXP.findAll(resp.body)) {
      val pm = PERIOD_ITEM_RXP.find(m.value) ?: continue
      val tid = pm.groupValues[2].trim()
      val period = pm.groupValues[3].trim()
      if (tid.isNotEmpty() && period.isNotEmpty()) {
        periodsCache[tid] = period
      }
    }
    return periodsCache[bangId] ?: ""
  }

  override suspend fun getLeaderboardDetail(bangId: String, page: Int): LeaderboardDetailResult {
    val cleanId = bangId.removePrefix("tx__")
    val topId = cleanId.toIntOrNull() ?: 26
    val period = resolveLeaderboardPeriod(cleanId)
    val limit = 300
    val payload = JSONObject().apply {
      put("toplist", JSONObject().apply {
        put("module", "musicToplist.ToplistInfoServer")
        put("method", "GetDetail")
        put("param", JSONObject().apply {
          put("topid", topId)
          put("num", limit)
          if (period.isNotBlank()) put("period", period)
        })
      })
      put("comm", JSONObject().apply {
        put("uin", 0)
        put("format", "json")
        put("ct", 20)
        put("cv", 1859)
      })
    }.toString()
    val resp = SdkHttp.postJson(
      url = "https://u.y.qq.com/cgi-bin/musicu.fcg",
      jsonBody = payload,
      headers = mapOf("User-Agent" to WIN_UA),
    )
    val body = JSONObject(resp.body)
    if (body.optInt("code", -1) != 0) throw IllegalStateException("QQ Music chart failed")
    val list = body.optJSONObject("toplist")?.optJSONObject("data")?.optJSONArray("songInfoList") ?: JSONArray()
    val tracks = ArrayList<MusicTrack>(list.length())
    for (i in 0 until list.length()) {
      val item = list.optJSONObject(i) ?: continue
      parseTrackItem(item)?.let(tracks::add)
    }
    return LeaderboardDetailResult("tx", tracks, tracks.size, 1, limit)
  }

  override suspend fun getSongListTags(): SongListTagsResult = coroutineScope {
    val tagsDeferred = async {
      val url = "https://u.y.qq.com/cgi-bin/musicu.fcg?loginUin=0&hostUin=0&format=json" +
        "&inCharset=utf-8&outCharset=utf-8&notice=0&platform=wk_v15.json&needNewCode=0" +
        "&data=%7B%22tags%22%3A%7B%22method%22%3A%22get_all_categories%22%2C%22param%22%3A%7B%22qq%22%3A%22%22%7D%2C%22module%22%3A%22playlist.PlaylistAllCategoriesServer%22%7D%7D"
      val body = JSONObject(SdkHttp.getText(url).body)
      if (body.optInt("code", -1) != 0) throw IllegalStateException("Failed to load tx tags")
      val groups = body.optJSONObject("tags")?.optJSONObject("data")?.optJSONArray("v_group") ?: JSONArray()
      List(groups.length()) { i ->
        val g = groups.optJSONObject(i) ?: return@List null
        val gId = g.opt("group_id")?.toString().orEmpty()
        val gName = g.optString("group_name")
        val items = g.optJSONArray("v_item") ?: JSONArray()
        SongListTagGroup(
          name = gName,
          source = "tx",
          list = List(items.length()) { j ->
            val it = items.optJSONObject(j) ?: return@List null
            SongListTag(
              id = it.opt("id")?.toString().orEmpty(),
              name = it.optString("name"),
              parentId = gId,
              parentName = gName,
              source = "tx",
            )
          }.filterNotNull(),
        )
      }.filterNotNull()
    }
    val hotDeferred = async {
      val resp = SdkHttp.getText("https://c.y.qq.com/node/pc/wk_v15/category_playlist.html")
      val out = ArrayList<SongListTag>()
      for (m in HOT_TAG_HTML_RXP.findAll(resp.body)) {
        val hm = HOT_TAG_RXP.find(m.value) ?: continue
        out.add(SongListTag(id = hm.groupValues[1], name = hm.groupValues[2], source = "tx"))
      }
      out
    }
    SongListTagsResult(tagsDeferred.await(), hotDeferred.await(), "tx")
  }

  override suspend fun getSongLists(sortId: String, tagId: String, page: Int): SongListPageResult {
    val limit = 36
    val cleanTagId = tagId.trim()
    if (cleanTagId.isEmpty() && (sortId == "hot" || sortId == "recommend" || sortId == "-1")) {
      val dataObj = JSONObject().apply {
        put("comm", JSONObject().apply { put("cv", 1602); put("ct", 20) })
        put("playlist", JSONObject().apply {
          put("module", "music.playlist.PlaylistSquare")
          put("method", "GetRecommendWhole")
          put("param", JSONObject().apply {
            put("IsReqFeed", true)
            put("FeedReq", JSONObject().apply {
              put("From", (page - 1) * limit)
              put("Size", limit)
            })
          })
        })
      }.toString()
      val url = "https://u.y.qq.com/cgi-bin/musicu.fcg?loginUin=0&hostUin=0&format=json" +
        "&inCharset=utf-8&outCharset=utf-8&notice=0&platform=wk_v15.json&needNewCode=0" +
        "&data=${SdkCryptoUtils.urlEncode(dataObj)}"
      val body = JSONObject(SdkHttp.getText(url).body)
      if (body.optInt("code", -1) != 0) throw IllegalStateException("Failed to load tx recommend lists")
      val feed = body.optJSONObject("playlist")?.optJSONObject("data")?.optJSONObject("FeedRsp") ?: JSONObject()
      val arr = feed.optJSONArray("List") ?: JSONArray()
      val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
      val items = List(arr.length()) { i ->
        val basic = arr.optJSONObject(i)?.optJSONObject("Playlist")?.optJSONObject("basic") ?: return@List null
        val cover = basic.optJSONObject("cover")
        val modTs = basic.optLong("modify_time", 0L)
        SongListItem(
          id = basic.opt("tid")?.toString().orEmpty(),
          name = SdkCryptoUtils.decodeHtmlEntities(basic.optString("title")),
          author = SdkCryptoUtils.decodeHtmlEntities(basic.optJSONObject("creator")?.optString("nick").orEmpty()),
          img = cover?.optString("medium_url")?.takeIf { it.isNotBlank() } ?: cover?.optString("default_url"),
          playCount = formatPlayCount(basic.optLong("play_cnt", 0L)),
          time = if (modTs > 0L) fmt.format(Date(modTs * 1000L)) else "",
          total = basic.optInt("song_cnt", 0),
          desc = SdkCryptoUtils.decodeHtmlEntities(basic.optString("desc")).replace("<br>", "\n"),
          source = "tx",
        )
      }.filterNotNull()
      return SongListPageResult(items, feed.optInt("FromLimit", items.size), page, limit, "tx")
    }

    val categoryNum = cleanTagId.toIntOrNull() ?: if (sortId == "new") 2 else 3
    val dataObj = JSONObject().apply {
      put("comm", JSONObject().apply { put("cv", 1602); put("ct", 20) })
      put("playlist", JSONObject().apply {
        put("method", "get_category_content")
        put("module", "playlist.PlayListCategoryServer")
        put("param", JSONObject().apply {
          put("titleid", categoryNum)
          put("caller", "0")
          put("category_id", categoryNum)
          put("size", limit)
          put("page", page - 1)
          put("use_page", 1)
        })
      })
    }.toString()
    val url = "https://u.y.qq.com/cgi-bin/musicu.fcg?loginUin=0&hostUin=0&format=json" +
      "&inCharset=utf-8&outCharset=utf-8&notice=0&platform=wk_v15.json&needNewCode=0" +
      "&data=${SdkCryptoUtils.urlEncode(dataObj)}"
    val body = JSONObject(SdkHttp.getText(url).body)
    if (body.optInt("code", -1) != 0) throw IllegalStateException("Failed to load tx category lists")
    val content = body.optJSONObject("playlist")?.optJSONObject("data")?.optJSONObject("content") ?: JSONObject()
    val arr = content.optJSONArray("v_item") ?: JSONArray()
    val items = List(arr.length()) { i ->
      val basic = arr.optJSONObject(i)?.optJSONObject("basic") ?: return@List null
      val cover = basic.optJSONObject("cover")
      SongListItem(
        id = basic.opt("tid")?.toString().orEmpty(),
        name = SdkCryptoUtils.decodeHtmlEntities(basic.optString("title")),
        author = SdkCryptoUtils.decodeHtmlEntities(basic.optJSONObject("creator")?.optString("nick").orEmpty()),
        img = cover?.optString("medium_url")?.takeIf { it.isNotBlank() } ?: cover?.optString("default_url"),
        playCount = formatPlayCount(basic.optLong("play_cnt", 0L)),
        desc = SdkCryptoUtils.decodeHtmlEntities(basic.optString("desc")).replace("<br>", "\n"),
        source = "tx",
      )
    }.filterNotNull()
    return SongListPageResult(items, content.optInt("total_cnt", items.size), page, limit, "tx")
  }

  private suspend fun resolveListId(raw: String): String {
    if (!raw.contains('?') && !raw.contains('&') && !raw.contains(':') && !raw.contains('/')) return raw
    var url = raw
    if (!LIST_DETAIL_LINK_RXP.containsMatchIn(url)) {
      url = SdkHttp.getText(url).finalUrl
    }
    return LIST_DETAIL_LINK_RXP.find(url)?.groupValues?.get(1)
      ?: LIST_DETAIL_LINK2_RXP.find(url)?.groupValues?.get(1)
      ?: raw
  }

  override suspend fun getSongListDetail(id: String, page: Int): SongListDetailResult {
    val cleanId = resolveListId(id.trim())
    val headers = mapOf(
      "Origin" to "https://y.qq.com",
      "Referer" to "https://y.qq.com/n/yqq/playsquare/$cleanId.html",
    )
    val url = "https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1" +
      "&onlysong=0&new_format=1&disstid=$cleanId&loginUin=0&hostUin=0&format=json" +
      "&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0"
    val body = JSONObject(SdkHttp.getText(url, headers).body)
    val cdlist = body.optJSONArray("cdlist")?.optJSONObject(0)
    if (body.optInt("code", -1) == 0 && body.optInt("subcode", -1) == 0 && cdlist != null) {
      val arr = cdlist.optJSONArray("songlist") ?: JSONArray()
      val tracks = ArrayList<MusicTrack>(arr.length())
      for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        parseTrackItem(item)?.let(tracks::add)
      }
      return SongListDetailResult(
        list = tracks,
        page = 1,
        limit = tracks.size + 1,
        total = tracks.size,
        source = "tx",
        info = SongListDetailInfo(
          name = SdkCryptoUtils.decodeHtmlEntities(cdlist.optString("dissname")),
          img = cdlist.optString("logo").takeIf { it.isNotBlank() },
          desc = SdkCryptoUtils.decodeHtmlEntities(cdlist.optString("desc")).replace("<br>", "\n"),
          author = cdlist.optString("nickname"),
          playCount = formatPlayCount(cdlist.optLong("visitnum", 0L)),
        ),
      )
    }

    // Fallback to uniform_get_Dissinfo
    val payload = JSONObject().apply {
      put("comm", JSONObject().apply {
        put("cv", 4747474); put("ct", 24); put("format", "json")
        put("inCharset", "utf-8"); put("outCharset", "utf-8")
        put("platform", "yqq.json"); put("needNewCode", 1); put("uin", 0)
      })
      put("req_1", JSONObject().apply {
        put("module", "music.srfDissInfo.aiDissInfo")
        put("method", "uniform_get_Dissinfo")
        put("param", JSONObject().apply {
          put("disstid", cleanId.toLongOrNull() ?: 0L)
          put("userinfo", 1); put("tag", 1); put("orderlist", 1)
          put("song_begin", 0); put("song_num", 10000); put("onlysonglist", 0); put("enc_host_uin", "")
        })
      })
    }.toString()
    val fBody = JSONObject(SdkHttp.postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", payload, headers).body)
    val req1 = fBody.optJSONObject("req_1") ?: throw IllegalStateException("Failed to load tx playlist")
    if (fBody.optInt("code", -1) != 0 || req1.optInt("code", -1) != 0) throw IllegalStateException("Failed to load tx playlist")
    val data = req1.getJSONObject("data")
    val dirinfo = data.getJSONObject("dirinfo")
    val arr = data.optJSONArray("songlist") ?: JSONArray()
    val tracks = ArrayList<MusicTrack>(arr.length())
    for (i in 0 until arr.length()) {
      val item = arr.optJSONObject(i) ?: continue
      parseTrackItem(item)?.let(tracks::add)
    }
    return SongListDetailResult(
      list = tracks,
      page = 1,
      limit = 10000,
      total = data.optInt("total_song_num", tracks.size),
      source = "tx",
      info = SongListDetailInfo(
        name = SdkCryptoUtils.decodeHtmlEntities(dirinfo.optString("title")),
        img = dirinfo.optString("picurl").takeIf { it.isNotBlank() },
        desc = SdkCryptoUtils.decodeHtmlEntities(dirinfo.optString("desc")).replace("<br>", "\n"),
        author = dirinfo.optString("host_nick"),
        playCount = formatPlayCount(dirinfo.optLong("listennum", 0L)),
      ),
    )
  }

  override suspend fun searchSongLists(keyword: String, page: Int, limit: Int): SongListPageResult {
    val resp = SdkHttp.getText(
      "https://c.y.qq.com/soso/fcgi-bin/client_music_search_songlist?page_no=${page - 1}&num_per_page=$limit" +
        "&format=json&query=${SdkCryptoUtils.urlEncode(keyword)}&remoteplace=txt.yqq.playlist" +
        "&inCharset=utf8&outCharset=utf-8",
      headers = mapOf("User-Agent" to WIN_UA, "Referer" to "https://y.qq.com/portal/search.html"),
    )
    val body = JSONObject(resp.body)
    if (body.optInt("code", -1) != 0) throw IllegalStateException("Failed to search tx playlists")
    val data = body.optJSONObject("data") ?: JSONObject()
    val arr = data.optJSONArray("list") ?: JSONArray()
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val items = List(arr.length()) { i ->
      val it = arr.optJSONObject(i) ?: return@List null
      val ts = it.optLong("createtime", 0L)
      SongListItem(
        id = it.opt("dissid")?.toString().orEmpty(),
        name = SdkCryptoUtils.decodeHtmlEntities(it.optString("dissname")),
        author = SdkCryptoUtils.decodeHtmlEntities(it.optJSONObject("creator")?.optString("name").orEmpty()),
        img = it.optString("imgurl").takeIf { s -> s.isNotBlank() },
        playCount = formatPlayCount(it.optLong("listennum", 0L)),
        time = if (ts > 0L) fmt.format(Date(ts * 1000L)) else "",
        total = it.optInt("song_count", 0),
        desc = SdkCryptoUtils.decodeHtmlEntities(SdkCryptoUtils.decodeHtmlEntities(it.optString("introduction"))).replace("<br>", "\n"),
        source = "tx",
      )
    }.filterNotNull()
    return SongListPageResult(items, data.optInt("sum", items.size), page, limit, "tx")
  }

  private suspend fun resolveNumericSongId(track: MusicTrack): String {
    track.txSongId?.takeIf { (it.toLongOrNull() ?: 0L) > 0L }?.let { return it }
    numericSongIdCache[track.songId]?.let { return it }
    val payload = JSONObject().apply {
      put("comm", JSONObject().apply { put("ct", "19"); put("cv", "1859"); put("uin", "0") })
      put("req", JSONObject().apply {
        put("module", "music.pf_song_detail_svr")
        put("method", "get_song_detail_yqq")
        put("param", JSONObject().apply { put("song_type", 0); put("song_mid", track.songId) })
      })
    }.toString()
    val resp = SdkHttp.postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", payload, mapOf("User-Agent" to WIN_UA))
    val body = JSONObject(resp.body)
    val idStr = body.optJSONObject("req")?.optJSONObject("data")?.optJSONObject("track_info")?.opt("id")?.toString()
      ?.takeIf { (it.toLongOrNull() ?: 0L) > 0L }
      ?: throw IllegalStateException("获取歌曲信息失败")
    numericSongIdCache[track.songId] = idStr
    return idStr
  }

  /**
   * Fetches similar tracks and related playlists for a QQ Music track in a single anonymous RPC call.
   */
  suspend fun getTrackRelations(
    track: MusicTrack,
    songNum: Int = 15,
    playlistNum: Int = 5,
  ): TxTrackRelationResult {
    val numSongId = resolveNumericSongId(track).toLongOrNull()
      ?: return TxTrackRelationResult(emptyList(), emptyList())
    val payload = JSONObject().apply {
      put("comm", JSONObject().apply {
        put("ct", 24)
        put("cv", 0)
        put("uin", "0")
      })
      put("simiSongs", JSONObject().apply {
        put("module", "music.recommend.TrackRelationServer")
        put("method", "GetSimilarSongs")
        put("param", JSONObject().apply {
          put("songid", numSongId)
          put("songtype", 0)
          put("num", songNum.coerceIn(1, 30))
        })
      })
      put("relPlaylists", JSONObject().apply {
        put("module", "music.recommend.TrackRelationServer")
        put("method", "GetRelatedPlaylist")
        put("param", JSONObject().apply {
          put("songid", numSongId)
          put("songtype", 0)
          put("num", playlistNum.coerceIn(1, 10))
        })
      })
    }.toString()
    val resp = SdkHttp.postJson(
      url = "https://u.y.qq.com/cgi-bin/musicu.fcg",
      jsonBody = payload,
      headers = mapOf(
        "Referer" to "https://y.qq.com/",
        "User-Agent" to WIN_UA,
      ),
    )
    val body = JSONObject(resp.body)
    return TxTrackRelationResult(
      similarSongs = parseSimilarSongsResponse(body),
      relatedPlaylists = parseRelatedPlaylistsResponse(body),
    )
  }

  suspend fun getSimilarSongs(track: MusicTrack, num: Int = 15): List<MusicTrack> =
    getTrackRelations(track, songNum = num, playlistNum = 1).similarSongs

  suspend fun getRelatedPlaylists(track: MusicTrack, num: Int = 5): List<SongListItem> =
    getTrackRelations(track, songNum = 1, playlistNum = num).relatedPlaylists

  override suspend fun getLyric(track: MusicTrack): LyricInfo {
    val numSongId = resolveNumericSongId(track).toLongOrNull() ?: throw IllegalStateException("Invalid tx songId")
    val payload = JSONObject().apply {
      put("comm", JSONObject().apply { put("ct", "19"); put("cv", "1859"); put("uin", "0") })
      put("req", JSONObject().apply {
        put("method", "GetPlayLyricInfo")
        put("module", "music.musichallSong.PlayLyricInfo")
        put("param", JSONObject().apply {
          put("format", "json"); put("crypt", 1); put("ct", 19); put("cv", 1873)
          put("interval", 0); put("lrc_t", 0); put("qrc", 1); put("qrc_t", 0)
          put("roma", 1); put("roma_t", 0); put("songID", numSongId)
          put("trans", 1); put("trans_t", 0); put("type", -1)
        })
      })
    }.toString()
    val resp = SdkHttp.postJson(
      url = "https://u.y.qq.com/cgi-bin/musicu.fcg",
      jsonBody = payload,
      headers = mapOf(
        "Referer" to "https://y.qq.com",
        "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/86.0.4240.198 Safari/537.36",
      ),
    )
    val body = JSONObject(resp.body)
    val req = body.optJSONObject("req")
    if (body.optInt("code", -1) != 0 || req == null || req.optInt("code", -1) != 0) {
      throw IllegalStateException("Get lyric failed")
    }
    val data = req.getJSONObject("data")
    val info = parseQrcXmlLyric(
      rawLrc = QrcDecoder.decrypt(data.optString("lyric")),
      rawTlrc = QrcDecoder.decrypt(data.optString("trans")),
      rawRlrc = QrcDecoder.decrypt(data.optString("roma")),
    )
    if (info.lyric.isBlank()) throw IllegalStateException("Get lyric failed")
    return info
  }

  override suspend fun getComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult {
    val songId = resolveNumericSongId(track)
    val effectiveLimit = clampCommentPageSize(limit)
    val safePage = page.coerceAtLeast(1)
    val url = "https://c.y.qq.com/base/fcgi-bin/fcg_global_comment_h5.fcg?g_tk_new_20200303=5381" +
      "&loginUin=0&hostUin=0&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json" +
      "&needNewCode=0&cid=205360772&reqtype=2&biztype=1&topid=$songId&cmd=8&needmusiccrit=0" +
      "&pagenum=${safePage - 1}&pagesize=$effectiveLimit&lasthotcommentid=&domain=qq.com&ct=24&cv=101010"
    val resp = SdkHttp.getText(
      url,
      mapOf(
        "User-Agent" to WIN_UA,
        "Referer" to "https://y.qq.com/",
      ),
    )
    val body = JSONObject(resp.body)
    if (resp.statusCode != 200 || body.optInt("code", -1) != 0) throw IllegalStateException("获取评论失败")
    val commentObj = body.optJSONObject("comment") ?: JSONObject()
    val total = commentObj.optInt("commenttotal", 0)
    val arr = commentObj.optJSONArray("commentlist") ?: JSONArray()
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    val comments = List(arr.length()) { i ->
      val it = arr.optJSONObject(i) ?: return@List null
      val sec = it.optLong("time", 0L)
      val tMs = if (sec > 1_000_000_000L) sec * 1000L else 0L
      val midArr = it.optJSONArray("middlecommentcontent")
      val replies = if (midArr != null) {
        List(midArr.length()) { j ->
          val c = midArr.optJSONObject(j) ?: return@List null
          CommentItem(
            id = "sub_${it.opt("rootcommentid")}_${c.opt("subcommentid")}",
            text = replaceTxEmojis(c.optString("subcommentcontent")),
            timeMs = 0L,
            timeStr = "",
            location = null,
            userName = c.optString("replynick").drop(1),
            avatar = c.optString("avatarurl").takeIf { s -> s.isNotBlank() },
            likedCount = c.optInt("praisenum", 0),
          )
        }.filterNotNull()
      } else {
        emptyList()
      }
      CommentItem(
        id = "${it.opt("rootcommentid")}_${it.opt("commentid")}",
        text = replaceTxEmojis(it.optString("rootcommentcontent")),
        timeMs = tMs,
        timeStr = if (tMs > 0L) fmt.format(Date(tMs)) else "",
        location = null,
        userName = it.optString("rootcommentnick").drop(1),
        avatar = it.optString("avatarurl").takeIf { s -> s.isNotBlank() },
        likedCount = it.optInt("praisenum", 0),
        reply = replies,
      )
    }.filterNotNull()
    return CommentPageResult(
      "tx",
      comments,
      total,
      safePage,
      effectiveLimit,
      ceil(total.toDouble() / effectiveLimit).toInt().coerceAtLeast(1),
    )
  }

  override suspend fun getHotComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult {
    val songId = resolveNumericSongId(track)
    val effectiveLimit = clampCommentPageSize(limit)
    val safePage = page.coerceAtLeast(1)
    val payload = buildHotCommentsPayload(songId, safePage, effectiveLimit)
    val resp = SdkHttp.postJson(
      url = "https://u.y.qq.com/cgi-bin/musicu.fcg",
      jsonBody = payload,
      headers = mapOf(
        "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/113.0.0.0 Safari/537.36 Edg/113.0.0.0",
        "Referer" to "https://y.qq.com/",
        "Origin" to "https://y.qq.com",
      ),
    )
    val body = JSONObject(resp.body)
    val req = body.optJSONObject("req")
    if (resp.statusCode != 200 || body.optInt("code", -1) != 0 || req == null || req.optInt("code", -1) != 0) {
      throw IllegalStateException("获取热门评论失败")
    }
    val cl = req.optJSONObject("data")?.optJSONObject("CommentList") ?: JSONObject()
    val total = cl.optInt("Total", 0)
    val arr = cl.optJSONArray("Comments") ?: JSONArray()
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    fun parseHotArr(ja: JSONArray?): List<CommentItem> {
      if (ja == null) return emptyList()
      return List(ja.length()) { i ->
        val it = ja.optJSONObject(i) ?: return@List null
        val sec = it.optLong("PubTime", 0L)
        val tMs = if (sec > 1_000_000_000L) sec * 1000L else 0L
        CommentItem(
          id = "${it.opt("SeqNo")}_${it.opt("CmId")}",
          text = replaceTxEmojis(it.optString("Content")),
          timeMs = tMs,
          timeStr = if (tMs > 0L) fmt.format(Date(tMs)) else "",
          location = it.optString("Location").takeIf { s -> s.isNotBlank() },
          userName = it.optString("Nick"),
          avatar = it.optString("Avatar").takeIf { s -> s.isNotBlank() },
          likedCount = it.optInt("PraiseNum", 0),
          reply = parseHotArr(it.optJSONArray("SubComments")),
        )
      }.filterNotNull()
    }

    return CommentPageResult(
      "tx",
      parseHotArr(arr),
      total,
      safePage,
      effectiveLimit,
      ceil(total.toDouble() / effectiveLimit).toInt().coerceAtLeast(1),
    )
  }

  override suspend fun getPicUrl(track: MusicTrack): String? {
    if (!track.img.isNullOrBlank()) return track.img
    val aid = track.albumMid ?: track.albumId
    return if (!aid.isNullOrBlank() && aid != "空") {
      "https://y.gtimg.cn/music/photo_new/T002R500x500M000$aid.jpg"
    } else null
  }
}
