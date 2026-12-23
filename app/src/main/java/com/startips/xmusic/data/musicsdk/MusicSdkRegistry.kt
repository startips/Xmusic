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
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.musicsdk.common.SongListPageResult
import com.startips.xmusic.data.musicsdk.common.SongListTagsResult
import com.startips.xmusic.data.musicsdk.common.TxTrackRelationResult
import com.startips.xmusic.data.musicsdk.nativebridge.XmusicNativeSdkHolder
import com.startips.xmusic.data.musicsdk.nativebridge.toModel
import com.startips.xmusic.data.musicsdk.nativebridge.toNative
import com.startips.xmusic.sdk.NativeHotUpdateOutcome
import com.startips.xmusic.sdk.NativeSourcesBundleInfo
import com.startips.xmusic.sdk.NativeXmusicSdk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Pure cross-source track matcher delegated to the Rust `xmusic-sdk` core
 * (1:1 port of `findMusic` and `versionChars` across Android/macOS/iOS/Desktop/Web).
 */
object CrossSourceMatcher {
  @Volatile
  internal var nativeSdkProvider: (() -> NativeXmusicSdk)? = null

  private val fallbackSdk: NativeXmusicSdk by lazy {
    XmusicNativeSdkHolder.createStandalone().sdk
  }

  fun findMatchingTracks(
    target: MusicTrack,
    sourceResults: List<SearchMusicResult>,
  ): List<MusicTrack> {
    val sdk = nativeSdkProvider?.invoke() ?: fallbackSdk
    return sdk.findMatchingTracks(
      target = target.toNative(),
      sourceResults = sourceResults.map { it.toNative() },
    ).map { it.toModel() }
  }
}

/**
 * Thin Kotlin adapter implementing [MusicPlatformSdk] over a hot-updatable Rust `wasmi` platform source.
 */
open class RustMusicPlatformSdk(
  override val sourceId: String,
  protected val nativeSdk: NativeXmusicSdk,
) : MusicPlatformSdk {

  override suspend fun searchMusic(keyword: String, page: Int, limit: Int): SearchMusicResult =
    withContext(Dispatchers.IO) {
      nativeSdk.searchMusic(sourceId, keyword, page, limit).toModel()
    }

  override suspend fun getHotSearch(): List<String> =
    withContext(Dispatchers.IO) {
      nativeSdk.getHotSearch(sourceId)
    }

  override suspend fun getSearchTips(keyword: String): List<String> =
    withContext(Dispatchers.IO) {
      nativeSdk.getSearchTipsForSource(sourceId, keyword)
    }

  override suspend fun getLeaderboards(): List<LeaderboardItem> =
    withContext(Dispatchers.IO) {
      nativeSdk.getLeaderboards(sourceId).map { it.toModel() }
    }

  override suspend fun getLeaderboardDetail(bangId: String, page: Int): LeaderboardDetailResult =
    withContext(Dispatchers.IO) {
      nativeSdk.getLeaderboardDetail(sourceId, bangId, page).toModel()
    }

  override suspend fun getSongListTags(): SongListTagsResult =
    withContext(Dispatchers.IO) {
      nativeSdk.getSongListTags(sourceId).toModel()
    }

  override suspend fun getSongLists(sortId: String, tagId: String, page: Int): SongListPageResult =
    withContext(Dispatchers.IO) {
      nativeSdk.getSongLists(sourceId, sortId, tagId, page).toModel()
    }

  override suspend fun getSongListDetail(id: String, page: Int): SongListDetailResult =
    withContext(Dispatchers.IO) {
      nativeSdk.getSongListDetail(sourceId, id, page).toModel()
    }

  override suspend fun searchSongLists(keyword: String, page: Int, limit: Int): SongListPageResult =
    withContext(Dispatchers.IO) {
      nativeSdk.searchSongLists(sourceId, keyword, page, limit).toModel()
    }

  override suspend fun getLyric(track: MusicTrack): LyricInfo =
    withContext(Dispatchers.IO) {
      nativeSdk.getLyric(sourceId, track.toNative()).toModel()
    }

  override suspend fun getComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult =
    withContext(Dispatchers.IO) {
      nativeSdk.getComments(sourceId, track.toNative(), page, limit).toModel()
    }

  override suspend fun getHotComments(track: MusicTrack, page: Int, limit: Int): CommentPageResult =
    withContext(Dispatchers.IO) {
      nativeSdk.getHotComments(sourceId, track.toNative(), page, limit).toModel()
    }

  override suspend fun getPicUrl(track: MusicTrack): String? =
    withContext(Dispatchers.IO) {
      nativeSdk.getPicUrl(sourceId, track.toNative())
    }
}

class WyPlatformSdk(nativeSdk: NativeXmusicSdk) : RustMusicPlatformSdk("wy", nativeSdk) {
  suspend fun getRelatedPlaylists(track: MusicTrack, limit: Int = 4): List<SongListItem> =
    withContext(Dispatchers.IO) {
      nativeSdk.getWyRelatedPlaylists(track.toNative(), limit).map { it.toModel() }
    }
}

class TxPlatformSdk(nativeSdk: NativeXmusicSdk) : RustMusicPlatformSdk("tx", nativeSdk) {
  suspend fun getTrackRelations(
    track: MusicTrack,
    songNum: Int = 16,
    playlistNum: Int = 4,
  ): TxTrackRelationResult =
    withContext(Dispatchers.IO) {
      nativeSdk.getTxTrackRelations(track.toNative(), songNum, playlistNum).toModel()
    }
}

/**
 * Central registry owning all 5 built-in music platform SDKs (`wy`, `kw`, `tx`, `kg`, `mg`),
 * aggregated search, cross-source track matching, and Ed25519 hot-update controls backed by `startips/xmusic-sdk`.
 */
class MusicSdkRegistry(
  private val appLogRepository: AppLogRepository? = null,
  val nativeSdk: NativeXmusicSdk = XmusicNativeSdkHolder.createStandalone().sdk,
) {
  init {
    CrossSourceMatcher.nativeSdkProvider = { nativeSdk }
  }

  val wy = WyPlatformSdk(nativeSdk)
  val kw = RustMusicPlatformSdk("kw", nativeSdk)
  val tx = TxPlatformSdk(nativeSdk)
  val kg = RustMusicPlatformSdk("kg", nativeSdk)
  val mg = RustMusicPlatformSdk("mg", nativeSdk)

  val orderedSources: List<String> = nativeSdk.orderedSources()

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

  fun extractMiguPlaylistId(raw: String): String? =
    runCatching { nativeSdk.extractMiguPlaylistId(raw) }.getOrNull()

  /**
   * Returns metadata about the currently loaded WASM music sources bundle (built-in or hot-updated).
   */
  fun currentSourcesInfo(): NativeSourcesBundleInfo = nativeSdk.currentSourcesInfo()

  /**
   * Checks the signed hot-update channel (`sources-channel/manifest.json`), verifies Ed25519 + SHA-256 +
   * ABI + sandbox self-test, atomically swaps the active WASM plugin, and persists it for future launches.
   */
  suspend fun checkAndApplyHotUpdate(manifestUrlOverride: String? = null): NativeHotUpdateOutcome =
    withContext(Dispatchers.IO) {
      nativeSdk.checkAndApplyHotUpdate(manifestUrlOverride)
    }

  /**
   * Rolls back to the compiled-in offline WASM sources bundle and removes any cached hot-update.
   */
  suspend fun rollbackToBuiltin(): NativeSourcesBundleInfo =
    withContext(Dispatchers.IO) {
      nativeSdk.rollbackToBuiltin()
    }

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
  ): SearchMusicResult = withContext(Dispatchers.IO) {
    nativeSdk.searchAggregated(keyword, page, limit).toModel()
  }

  /**
   * Finds equivalent tracks on other platforms (excluding [track.source]), optionally filtered to [allowedSources].
   */
  suspend fun findOtherSources(
    track: MusicTrack,
    allowedSources: Set<String>? = null,
    limit: Int = 25,
  ): List<MusicTrack> = withContext(Dispatchers.IO) {
    nativeSdk.findOtherSources(
      track = track.toNative(),
      allowedSources = allowedSources?.toList(),
      limit = limit,
    ).map { it.toModel() }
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
