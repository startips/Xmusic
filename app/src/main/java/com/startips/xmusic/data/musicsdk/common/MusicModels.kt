package com.startips.xmusic.data.musicsdk.common

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

@Immutable
data class QualityInfo(
  val type: String,
  val size: String? = null,
  val hash: String? = null,
)

@Immutable
data class QualityBadge(
  val text: String,
  val tier: Tier,
) {
  enum class Tier { SECONDARY, TERTIARY }
}

@Immutable
data class MusicTrack(
  val id: String,
  val source: String,
  val songId: String,
  val name: String,
  val singer: String,
  val albumName: String,
  val albumId: String? = null,
  val interval: String = "",
  val durationSec: Double = 0.0,
  val img: String? = null,
  val qualities: List<QualityInfo> = emptyList(),
  val hash: String? = null,
  val strMediaMid: String? = null,
  val albumMid: String? = null,
  val txSongId: String? = null,
  val copyrightId: String? = null,
  val lrcUrl: String? = null,
  val mrcUrl: String? = null,
  val trcUrl: String? = null,
  val localFilePath: String? = null,
  val localExt: String? = null,
  val localQuality: String? = null,
  val localLyric: String? = null,
) {
  val isLocal: Boolean
    get() = source == "local" || !localFilePath.isNullOrBlank()

  fun bestQualityBadge(): QualityBadge? {
    val types = qualities.mapTo(HashSet()) { it.type }
    return when {
      "flac24bit" in types -> QualityBadge("HR", QualityBadge.Tier.SECONDARY)
      "flac" in types || "ape" in types -> QualityBadge("SQ", QualityBadge.Tier.SECONDARY)
      "320k" in types -> QualityBadge("HQ", QualityBadge.Tier.TERTIARY)
      else -> null
    }
  }

  /**
   * Matches `toOldMusicInfo` schema expected by LX / Xmusic UserApi custom scripts.
   */
  fun toLegacyUserApiJson(): JSONObject {
    val typesArr = JSONArray()
    val typesMap = JSONObject()
    for (q in qualities) {
      typesArr.put(JSONObject().apply {
        put("type", q.type)
        put("size", q.size ?: JSONObject.NULL)
        if (!q.hash.isNullOrBlank()) put("hash", q.hash)
      })
      typesMap.put(q.type, JSONObject().apply {
        put("size", q.size ?: JSONObject.NULL)
        if (!q.hash.isNullOrBlank()) put("hash", q.hash)
      })
    }
    val numericId = songId.toLongOrNull()
    return JSONObject().apply {
      put("name", name)
      put("singer", singer)
      put("source", source)
      if ((source == "wy" || source == "kw") && numericId != null) {
        put("songmid", numericId)
      } else {
        put("songmid", songId)
      }
      put("interval", interval)
      put("albumName", albumName)
      put("albumId", albumId ?: "")
      put("img", img ?: "")
      put("types", typesArr)
      put("_types", typesMap)
      put("typeUrl", JSONObject())
      when (source) {
        "kg" -> put("hash", hash ?: "")
        "tx" -> {
          put("strMediaMid", strMediaMid ?: "")
          put("albumMid", albumMid ?: "")
          put("songId", txSongId?.toLongOrNull() ?: (txSongId ?: ""))
        }
        "mg" -> {
          put("copyrightId", copyrightId ?: "")
          put("lrcUrl", lrcUrl ?: "")
          put("mrcUrl", mrcUrl ?: "")
          put("trcUrl", trcUrl ?: "")
        }
      }
    }
  }

  /**
   * Matches v3 `playlist_tracks` JSON schema in `XmusicStorageEngine` for lossless upgrade compatibility.
   */
  fun toStorageJson(): JSONObject {
    val qualitysArr = JSONArray()
    val qualitysMap = JSONObject()
    for (q in qualities) {
      qualitysArr.put(JSONObject().apply {
        put("type", q.type)
        put("size", q.size ?: JSONObject.NULL)
        if (!q.hash.isNullOrBlank()) put("hash", q.hash)
      })
      qualitysMap.put(q.type, JSONObject().apply {
        put("size", q.size ?: JSONObject.NULL)
        if (!q.hash.isNullOrBlank()) put("hash", q.hash)
      })
    }
    val meta = JSONObject().apply {
      put("songId", songId)
      put("albumName", albumName)
      put("picUrl", img ?: JSONObject.NULL)
      put("albumId", albumId ?: JSONObject.NULL)
      put("qualitys", qualitysArr)
      put("_qualitys", qualitysMap)
      when (source) {
        "kg" -> if (!hash.isNullOrBlank()) put("hash", hash)
        "tx" -> {
          if (!strMediaMid.isNullOrBlank()) put("strMediaMid", strMediaMid)
          if (!albumMid.isNullOrBlank()) put("albumMid", albumMid)
          if (!txSongId.isNullOrBlank()) put("id", txSongId)
        }
        "mg" -> {
          if (!copyrightId.isNullOrBlank()) put("copyrightId", copyrightId)
          if (!lrcUrl.isNullOrBlank()) put("lrcUrl", lrcUrl)
          if (!mrcUrl.isNullOrBlank()) put("mrcUrl", mrcUrl)
          if (!trcUrl.isNullOrBlank()) put("trcUrl", trcUrl)
        }
      }
      if (!localFilePath.isNullOrBlank()) put("filePath", localFilePath)
      if (!localExt.isNullOrBlank()) put("ext", localExt)
      if (!localQuality.isNullOrBlank()) put("localQuality", localQuality)
      if (!localLyric.isNullOrBlank()) put("localLyric", localLyric)
    }
    return JSONObject().apply {
      put("id", id)
      put("name", name)
      put("singer", singer)
      put("source", source)
      put("interval", interval)
      put("meta", meta)
    }
  }

  companion object {
    fun fromStorageJson(obj: JSONObject): MusicTrack? {
      val id = obj.optString("id", "").trim()
      val name = obj.optString("name", "")
      val singer = obj.optString("singer", "")
      val source = obj.optString("source", "").trim()
      if (id.isEmpty() || source.isEmpty()) return null
      val interval = obj.opt("interval")?.takeIf { it !== JSONObject.NULL }?.toString().orEmpty()
      val meta = obj.optJSONObject("meta")
      val songId = meta?.opt("songId")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }
        ?: id.removePrefix("${source}_")
      val albumName = meta?.opt("albumName")?.takeIf { it !== JSONObject.NULL }?.toString().orEmpty()
      val albumId = meta?.opt("albumId")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }
      val picUrl = meta?.opt("picUrl")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }

      val qualities = ArrayList<QualityInfo>()
      val qArr = meta?.optJSONArray("qualitys")
      if (qArr != null) {
        for (i in 0 until qArr.length()) {
          val qObj = qArr.optJSONObject(i) ?: continue
          var qType = qObj.optString("type", "").trim()
          if (qType.isEmpty()) continue
          if (qType == "flac32bit") qType = "flac24bit"
          val qSize = qObj.opt("size")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }
          val qHash = qObj.opt("hash")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }
          qualities.add(QualityInfo(qType, qSize, qHash))
        }
      } else {
        val qMap = meta?.optJSONObject("_qualitys")
        if (qMap != null) {
          val keys = qMap.keys()
          while (keys.hasNext()) {
            val rawType = keys.next()
            val qType = if (rawType == "flac32bit") "flac24bit" else rawType
            val qObj = qMap.optJSONObject(rawType)
            val qSize = qObj?.opt("size")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }
            val qHash = qObj?.opt("hash")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }
            qualities.add(QualityInfo(qType, qSize, qHash))
          }
        }
      }

      fun optMetaStr(key: String): String? =
        meta?.opt(key)?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }

      return MusicTrack(
        id = id,
        source = source,
        songId = songId,
        name = name,
        singer = singer,
        albumName = albumName,
        albumId = albumId,
        interval = interval,
        durationSec = parseIntervalToSeconds(interval),
        img = picUrl,
        qualities = qualities,
        hash = optMetaStr("hash"),
        strMediaMid = optMetaStr("strMediaMid"),
        albumMid = optMetaStr("albumMid"),
        txSongId = optMetaStr("id"),
        copyrightId = optMetaStr("copyrightId"),
        lrcUrl = optMetaStr("lrcUrl"),
        mrcUrl = optMetaStr("mrcUrl"),
        trcUrl = optMetaStr("trcUrl"),
        localFilePath = optMetaStr("filePath"),
        localExt = optMetaStr("ext"),
        localQuality = optMetaStr("localQuality"),
        localLyric = optMetaStr("localLyric"),
      )
    }
  }
}

@Immutable
data class SearchMusicResult(
  val source: String,
  val list: List<MusicTrack>,
  val total: Int,
  val page: Int,
  val limit: Int,
  val allPage: Int,
)

@Immutable
data class LeaderboardItem(
  val id: String,
  val name: String,
  val bangId: String,
  val source: String,
)

@Immutable
data class LeaderboardDetailResult(
  val source: String,
  val list: List<MusicTrack>,
  val total: Int,
  val page: Int,
  val limit: Int,
)

@Immutable
data class SongListTag(
  val id: String,
  val name: String,
  val parentId: String = "",
  val parentName: String = "",
  val source: String,
)

@Immutable
data class SongListTagGroup(
  val name: String,
  val list: List<SongListTag>,
  val source: String,
)

@Immutable
data class SongListTagsResult(
  val tags: List<SongListTagGroup>,
  val hotTags: List<SongListTag>,
  val source: String,
)

@Immutable
data class SongListItem(
  val id: String,
  val name: String,
  val author: String,
  val img: String?,
  val playCount: String?,
  val time: String = "",
  val total: Int = 0,
  val desc: String? = null,
  val source: String,
)

@Immutable
data class SongListPageResult(
  val list: List<SongListItem>,
  val total: Int,
  val page: Int,
  val limit: Int,
  val source: String,
)

@Immutable
data class SongListDetailInfo(
  val name: String,
  val img: String?,
  val desc: String?,
  val author: String,
  val playCount: String?,
)

@Immutable
data class SongListDetailResult(
  val list: List<MusicTrack>,
  val page: Int,
  val limit: Int,
  val total: Int,
  val source: String,
  val info: SongListDetailInfo,
)

@Immutable
data class LyricInfo(
  val lyric: String,
  val tlyric: String = "",
  val rlyric: String = "",
  val lxlyric: String = "",
)

@Immutable
data class CommentItem(
  val id: String,
  val text: String,
  val timeMs: Long,
  val timeStr: String,
  val location: String?,
  val userName: String,
  val avatar: String?,
  val likedCount: Int?,
  val reply: List<CommentItem> = emptyList(),
)

@Immutable
data class CommentPageResult(
  val source: String,
  val comments: List<CommentItem>,
  val total: Int,
  val page: Int,
  val limit: Int,
  val maxPage: Int,
)

@Immutable
data class TxTrackRelationResult(
  val similarSongs: List<MusicTrack>,
  val relatedPlaylists: List<SongListItem>,
)

interface MusicPlatformSdk {
  val sourceId: String

  suspend fun searchMusic(keyword: String, page: Int = 1, limit: Int = 30): SearchMusicResult
  suspend fun getHotSearch(): List<String>
  suspend fun getSearchTips(keyword: String): List<String> = emptyList()
  suspend fun getLeaderboards(): List<LeaderboardItem>
  suspend fun getLeaderboardDetail(bangId: String, page: Int = 1): LeaderboardDetailResult
  suspend fun getSongListTags(): SongListTagsResult
  suspend fun getSongLists(sortId: String = "hot", tagId: String = "", page: Int = 1): SongListPageResult
  suspend fun getSongListDetail(id: String, page: Int = 1): SongListDetailResult
  suspend fun searchSongLists(keyword: String, page: Int = 1, limit: Int = 20): SongListPageResult
  suspend fun getLyric(track: MusicTrack): LyricInfo
  suspend fun getComments(track: MusicTrack, page: Int = 1, limit: Int = 20): CommentPageResult
  suspend fun getHotComments(track: MusicTrack, page: Int = 1, limit: Int = 100): CommentPageResult
  suspend fun getPicUrl(track: MusicTrack): String?
}

fun formatPlayTime(seconds: Double): String {
  if (!seconds.isFinite() || seconds <= 0.0) return "00:00"
  val totalSec = seconds.toInt()
  val mins = totalSec / 60
  val secs = totalSec % 60
  return String.format(Locale.US, "%02d:%02d", mins, secs)
}

fun parseIntervalToSeconds(interval: String): Double {
  val trimmed = interval.trim()
  if (trimmed.isEmpty()) return 0.0
  val parts = trimmed.split(':')
  return when (parts.size) {
    2 -> (parts[0].toDoubleOrNull() ?: 0.0) * 60.0 + (parts[1].toDoubleOrNull() ?: 0.0)
    3 -> (parts[0].toDoubleOrNull() ?: 0.0) * 3600.0 + (parts[1].toDoubleOrNull() ?: 0.0) * 60.0 + (parts[2].toDoubleOrNull() ?: 0.0)
    else -> trimmed.toDoubleOrNull() ?: 0.0
  }
}

fun formatFileSize(bytes: Long?): String? {
  if (bytes == null || bytes <= 0L) return null
  return when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2fGB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.0fKB", bytes / 1024.0)
    else -> "${bytes}B"
  }
}

fun formatPlayCount(count: Long): String {
  return when {
    count >= 100_000_000L -> String.format(Locale.US, "%.1f亿", count / 100_000_000.0)
    count >= 10_000L -> String.format(Locale.US, "%.1f万", count / 10_000.0)
    else -> count.toString()
  }
}
