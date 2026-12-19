package com.startips.xmusic.data.musicsdk

import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.musicsdk.common.CommentPageResult
import com.startips.xmusic.data.musicsdk.common.LeaderboardDetailResult
import com.startips.xmusic.data.musicsdk.common.LeaderboardItem
import com.startips.xmusic.data.musicsdk.common.LyricInfo
import com.startips.xmusic.data.musicsdk.common.MusicPlatformSdk
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.SearchMusicResult
import com.startips.xmusic.data.musicsdk.common.SongListDetailResult
import com.startips.xmusic.data.musicsdk.common.SongListPageResult
import com.startips.xmusic.data.musicsdk.common.SongListTagsResult
import com.startips.xmusic.data.musicsdk.kg.KgMusicSdk
import com.startips.xmusic.data.musicsdk.kw.KwMusicSdk
import com.startips.xmusic.data.musicsdk.mg.MgMusicSdk
import com.startips.xmusic.data.musicsdk.tx.TxMusicSdk
import com.startips.xmusic.data.musicsdk.wy.WyMusicSdk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.Locale
import kotlin.math.abs

/**
 * Pure cross-source track matching algorithm ported 1:1 from dev `src/utils/musicSdk/index.js`
 * (`findMusic`) and `src/utils/musicSdk/versionChars.ts`.
 */
object CrossSourceMatcher {

  private val versionChars = listOf(
    // instrumental
    "instrumental", "inst", "karaoke", "backing track", "minus one", "minus vocal",
    "no vocal", "off vocal", "vocal removed", "伴奏", "伴唱", "卡拉ok", "纯音乐",
    "无人声", "去人声", "消音", "オフボーカル", "インスト", "반주", "노래방",
    // live
    "live", "concert", "tour", "festival", "stage", "session",
    "现场", "演唱会", "巡演", "音乐会", "ライブ", "공연", "라이브",
    // cover
    "cover", "tribute", "rendition", "remake", "翻唱", "致敬", "改编", "カバー", "커버",
    // remix
    "remix", "mix", "club", "dance", "extended", "house", "edm", "dj", "dub", "trap",
    "混音", "重混", "电音", "リミックス", "리믹스",
    // acoustic
    "acoustic", "unplugged", "stripped", "原声", "不插电", "アコースティック", "어쿠스틱",
    // demo
    "demo", "小样", "试听", "デモ", "데모",
    // speed
    "slowed", "slowed reverb", "sped up", "speed up", "nightcore",
    "慢速", "加速", "变速", "ナイトコア",
    // special instrumental
    "piano", "guitar", "orchestra", "symphony", "violin",
    "钢琴", "吉他", "管弦乐", "小提琴", "ピアノ", "ギター", "피아노", "기타",
  )

  private val singersSplitRxp = Regex("、|&|;|；|/|,|，|\\|")
  private val filterCharsRxp = Regex("[\\s'.,，&\"、()（）`~\\-<>|/\\]\\[!！]")
  private val normalizedVersionChars: List<String> = versionChars
    .map { filterStr(it).lowercase() }
    .filter { it.isNotEmpty() }
    .distinct()

  private data class NormalizedCandidate(
    val track: MusicTrack,
    val fSinger: String,
    val fMusicName: String,
    val fAlbumName: String,
    val fInterval: Int,
  )

  private fun sortSingle(singer: String): String {
    val parts = singer.split(singersSplitRxp)
      .map { filterStr(it).lowercase() }
      .filter { it.isNotEmpty() }
    if (parts.size <= 1) return parts.firstOrNull().orEmpty()
    return parts.sorted().joinToString("、")
  }

  private fun filterStr(str: String?): String =
    (str ?: "").replace(filterCharsRxp, "")

  private fun getIntervalSeconds(interval: String?): Int {
    if (interval.isNullOrBlank()) return 0
    val parts = interval.trim().split(":")
    var total = 0
    var unit = 1
    for (i in parts.indices.reversed()) {
      val v = parts[i].toIntOrNull() ?: return 0
      total += v * unit
      unit *= 60
    }
    return total
  }

  /**
   * Matches [target] against per-platform search results and orders hits by match confidence.
   */
  fun findMatchingTracks(
    target: MusicTrack,
    sourceResults: List<SearchMusicResult>,
  ): List<MusicTrack> {
    val fMusicName = filterStr(target.name).lowercase()
    val fSinger = filterStr(sortSingle(target.singer)).lowercase()
    val fAlbumName = filterStr(target.albumName).lowercase()
    val fInterval = getIntervalSeconds(target.interval)

    fun isEqualsInterval(intv: Int): Boolean {
      val a = if (fInterval != 0) fInterval else intv
      val b = if (intv != 0) intv else fInterval
      return abs(a - b) <= 5
    }

    fun isEqualsVersionMusicNameChar(candidateName: String): Boolean {
      for (vc in normalizedVersionChars) {
        if (candidateName.contains(vc) != fMusicName.contains(vc)) return false
      }
      return true
    }

    fun isIncludesName(candidateName: String): Boolean {
      if (candidateName.isEmpty() || fMusicName.isEmpty()) return false
      return (fMusicName.contains(candidateName) || candidateName.contains(fMusicName)) &&
        isEqualsVersionMusicNameChar(candidateName)
    }

    fun isIncludesSinger(candidateSinger: String): Boolean {
      if (fSinger.isEmpty()) return true
      if (candidateSinger.isEmpty()) return false
      return fSinger.contains(candidateSinger) || candidateSinger.contains(fSinger)
    }

    fun isEqualsAlbum(candidateAlbum: String): Boolean =
      if (fAlbumName.isEmpty()) true else fAlbumName == candidateAlbum

    val perSourceHits = ArrayList<NormalizedCandidate>()

    for (srcRes in sourceResults) {
      if (srcRes.list.isEmpty()) continue
      val valid = ArrayList<NormalizedCandidate>(srcRes.list.size)
      var matched: NormalizedCandidate? = null

      for (rawItem in srcRes.list) {
        val cleanTrack = rawItem.copy(
          name = rawItem.name.trim(),
          singer = rawItem.singer.trim(),
        )
        val cand = NormalizedCandidate(
          track = cleanTrack,
          fSinger = filterStr(sortSingle(cleanTrack.singer).lowercase()),
          fMusicName = filterStr(cleanTrack.name.lowercase()),
          fAlbumName = filterStr((cleanTrack.albumName ?: "").lowercase()),
          fInterval = getIntervalSeconds(cleanTrack.interval),
        )
        if (!isEqualsInterval(cand.fInterval)) continue
        valid.add(cand)
        if (matched == null && cand.fMusicName == fMusicName && isIncludesSinger(cand.fSinger)) {
          matched = cand
        }
      }

      if (matched == null) {
        matched = valid.firstOrNull { cand ->
          cand.fSinger == fSinger && isIncludesName(cand.fMusicName)
        }
      }
      if (matched == null) {
        matched = valid.firstOrNull { cand ->
          isEqualsAlbum(cand.fAlbumName) && isIncludesSinger(cand.fSinger) && isIncludesName(cand.fMusicName)
        }
      }
      if (matched != null) {
        perSourceHits.add(matched)
      }
    }

    if (perSourceHits.isEmpty()) return emptyList()

    val remaining = perSourceHits.toMutableList()
    val ordered = ArrayList<MusicTrack>(perSourceHits.size)

    fun extractMatching(predicate: (NormalizedCandidate) -> Boolean) {
      val iter = remaining.iterator()
      while (iter.hasNext()) {
        val item = iter.next()
        if (predicate(item)) {
          ordered.add(item.track)
          iter.remove()
        }
      }
    }

    extractMatching { it.fSinger == fSinger && it.fMusicName == fMusicName && it.track.interval == target.interval }
    extractMatching { it.fMusicName == fMusicName && it.fSinger == fSinger && it.fAlbumName == fAlbumName }
    extractMatching { it.fSinger == fSinger && it.fMusicName == fMusicName }
    extractMatching { it.fMusicName == fMusicName && it.track.interval == target.interval }
    extractMatching { it.fSinger == fSinger && it.track.interval == target.interval }
    extractMatching { it.track.interval == target.interval }
    extractMatching { it.fMusicName == fMusicName }
    extractMatching { it.fSinger == fSinger }
    extractMatching { it.fAlbumName == fAlbumName }
    for (rest in remaining) {
      ordered.add(rest.track)
    }
    return ordered
  }
}

/**
 * Central registry owning all 5 built-in music platform SDKs (`wy`, `kw`, `tx`, `kg`, `mg`),
 * aggregated search, and cross-source track matching.
 */
class MusicSdkRegistry(
  private val appLogRepository: AppLogRepository? = null,
) {
  val wy = WyMusicSdk()
  val kw = KwMusicSdk()
  val tx = TxMusicSdk()
  val kg = KgMusicSdk()
  val mg = MgMusicSdk()

  val orderedSources: List<String> = listOf("wy", "kw", "tx", "kg", "mg")

  private val wrappedBySource: Map<String, MusicPlatformSdk> = mapOf(
    "wy" to wrap(wy),
    "kw" to wrap(kw),
    "tx" to wrap(tx),
    "kg" to wrap(kg),
    "mg" to wrap(mg),
  )

  val allSdks: List<MusicPlatformSdk> = orderedSources.mapNotNull { wrappedBySource[it] }

  fun get(sourceId: String): MusicPlatformSdk? = wrappedBySource[sourceId]

  private fun wrap(sdk: MusicPlatformSdk): MusicPlatformSdk =
    if (appLogRepository != null) LoggingMusicPlatformSdk(sdk, appLogRepository) else sdk

  /**
   * Fetches search keyword suggestions from the single fixed Kugou (`kg`) endpoint
   * to avoid fan-out requests across multiple providers on every keystroke.
   */
  suspend fun getSearchTips(keyword: String): List<String> =
    (wrappedBySource["kg"] ?: kg).getSearchTips(keyword)

  /**
   * Concurrently searches all 5 sources and interleaves results round-robin.
   */
  suspend fun searchAggregated(
    keyword: String,
    page: Int = 1,
    limit: Int = 20,
  ): SearchMusicResult = coroutineScope {
    val deferred = allSdks.map { sdk ->
      async {
        try {
          Result.success(sdk.searchMusic(keyword, page = page, limit = limit))
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Result.failure(e)
        }
      }
    }
    val outcomes = deferred.awaitAll()
    val successes = outcomes.mapNotNull { it.getOrNull() }
    if (successes.isEmpty()) {
      val firstErr = outcomes.firstOrNull()?.exceptionOrNull()
      if (firstErr != null) throw firstErr
    }

    val interleaved = ArrayList<MusicTrack>()
    val maxLen = successes.maxOfOrNull { it.list.size } ?: 0
    for (i in 0 until maxLen) {
      for (res in successes) {
        if (i < res.list.size) {
          interleaved.add(res.list[i])
        }
      }
    }

    SearchMusicResult(
      list = interleaved,
      page = page,
      allPage = successes.maxOfOrNull { it.allPage } ?: 1,
      total = successes.sumOf { it.total },
      limit = limit,
      source = "all",
    )
  }

  /**
   * Finds equivalent tracks on other platforms (excluding [track.source]), optionally filtered to [allowedSources].
   */
  suspend fun findOtherSources(
    track: MusicTrack,
    allowedSources: Set<String>? = null,
    limit: Int = 25,
  ): List<MusicTrack> = coroutineScope {
    val query = "${track.name.trim()} ${track.singer.trim()}".trim()
    if (query.isEmpty()) return@coroutineScope emptyList()

    val candidateSdks = allSdks.filter { sdk ->
      sdk.sourceId != track.source && (allowedSources == null || sdk.sourceId in allowedSources)
    }
    if (candidateSdks.isEmpty()) return@coroutineScope emptyList()

    val results = candidateSdks.map { sdk ->
      async {
        try {
          sdk.searchMusic(query, page = 1, limit = limit)
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          null
        }
      }
    }.awaitAll().filterNotNull()

    CrossSourceMatcher.findMatchingTracks(track, results)
  }

  private class LoggingMusicPlatformSdk(
    private val delegate: MusicPlatformSdk,
    private val logger: AppLogRepository,
  ) : MusicPlatformSdk {
    override val sourceId: String
      get() = delegate.sourceId

    private val tag: String = delegate.sourceId.uppercase(Locale.ROOT)

    private suspend inline fun <T> trace(
      op: String,
      detail: String = "",
      block: suspend () -> T,
    ): T {
      val startNs = System.nanoTime()
      try {
        val result = block()
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        if (elapsedMs >= SLOW_CALL_WARN_MS) {
          val suffix = if (detail.isNotEmpty()) " ($detail)" else ""
          logger.log(
            LogLevel.WARN,
            LogCategory.SDK,
            tag,
            "Slow $op$suffix (${elapsedMs}ms)",
          )
        }
        return result
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        val suffix = if (detail.isNotEmpty()) " ($detail)" else ""
        logger.log(
          LogLevel.ERROR,
          LogCategory.SDK,
          tag,
          "$op$suffix failed (${elapsedMs}ms): ${e.message ?: e.javaClass.simpleName}",
          e,
        )
        throw e
      }
    }

    override suspend fun searchMusic(keyword: String, page: Int, limit: Int): SearchMusicResult =
      trace("searchMusic", "q=${keyword.take(32)}, p=$page") { delegate.searchMusic(keyword, page, limit) }

    override suspend fun getHotSearch(): List<String> =
      trace("getHotSearch") { delegate.getHotSearch() }

    override suspend fun getSearchTips(keyword: String): List<String> =
      trace("getSearchTips", "q=${keyword.take(24)}") { delegate.getSearchTips(keyword) }

    override suspend fun getLeaderboards(): List<LeaderboardItem> =
      trace("getLeaderboards") { delegate.getLeaderboards() }

    override suspend fun getLeaderboardDetail(bangId: String, page: Int): LeaderboardDetailResult =
      trace("getLeaderboardDetail", "id=$bangId, p=$page") { delegate.getLeaderboardDetail(bangId, page) }

    override suspend fun getSongListTags(): SongListTagsResult =
      trace("getSongListTags") { delegate.getSongListTags() }

    override suspend fun getSongLists(sortId: String, tagId: String, page: Int): SongListPageResult =
      trace("getSongLists", "sort=$sortId, tag=$tagId, p=$page") { delegate.getSongLists(sortId, tagId, page) }

    override suspend fun getSongListDetail(id: String, page: Int): SongListDetailResult =
      trace("getSongListDetail", "id=$id, p=$page") { delegate.getSongListDetail(id, page) }

    override suspend fun searchSongLists(keyword: String, page: Int, limit: Int): SongListPageResult =
      trace("searchSongLists", "q=${keyword.take(32)}, p=$page") { delegate.searchSongLists(keyword, page, limit) }

    override suspend fun getLyric(track: MusicTrack): LyricInfo =
      trace("getLyric", track.name.take(32)) { delegate.getLyric(track) }

    override suspend fun getComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult =
      trace("getComments", "${track.name.take(32)}, p=$page") { delegate.getComments(track, page, limit) }

    override suspend fun getHotComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult =
      trace("getHotComments", "${track.name.take(32)}, p=$page") { delegate.getHotComments(track, page, limit) }

    override suspend fun getPicUrl(track: MusicTrack): String? =
      trace("getPicUrl", track.name.take(32)) { delegate.getPicUrl(track) }

    companion object {
      private const val SLOW_CALL_WARN_MS = 3_000L
    }
  }
}
