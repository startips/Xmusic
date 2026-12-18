package com.startips.xmusic.data.radio

import androidx.compose.runtime.Immutable
import com.startips.xmusic.data.musicsdk.common.MusicTrack

enum class RadioVibeMode(val id: String) {
  DEFAULT("default"),
  DISCOVER("discover"),
  FAMILIAR("familiar"),
  LATE_NIGHT("late_night"),
  ;

  companion object {
    fun fromId(raw: String?): RadioVibeMode =
      entries.firstOrNull { it.id == raw } ?: DEFAULT
  }
}

enum class RadioReasonType {
  SIMILAR_TRACK,
  PLAYLIST_COOCCURRENCE,
  FAVORITE_ARTIST,
  NOSTALGIC_FAVORITE,
  STYLE_EXPLORE,
}

@Immutable
data class RadioTrackReason(
  val type: RadioReasonType,
  val detail: String = "",
)

@Immutable
data class DislikedRadioTrack(
  val trackId: String,
  val titleKey: String,
  val name: String,
  val singer: String,
  val dislikedAtMs: Long,
)

@Immutable
data class ArtistAffinity(
  val displayName: String,
  val normalizedKey: String,
  val score: Double,
)

@Immutable
data class RadioGenreSpec(
  val id: String,
  val searchKeywords: List<String>,
  val wyTagName: String,
  val wyBangIds: List<String>,
  val txBangIds: List<String>,
  val matchKeywords: List<String>,
)

object RadioGenreCatalog {
  val ALL: List<RadioGenreSpec> = listOf(
    RadioGenreSpec(
      id = "mandopop",
      searchKeywords = listOf("华语流行", "华语精选"),
      wyTagName = "华语",
      wyBangIds = listOf("3778678", "19723756", "3779629"),
      txBangIds = listOf("26", "4", "5"),
      matchKeywords = listOf("华语", "国语", "流行", "周杰伦", "陈奕迅", "林俊杰", "邓紫棋", "薛之谦", "毛不易"),
    ),
    RadioGenreSpec(
      id = "cantopop",
      searchKeywords = listOf("粤语经典", "港乐"),
      wyTagName = "粤语",
      wyBangIds = listOf("3778678", "2884035"),
      txBangIds = listOf("59", "26"),
      matchKeywords = listOf("粤语", "港乐", "香港", "张国荣", "张学友", "王菲", "beyond", "陈慧娴", "林子祥"),
    ),
    RadioGenreSpec(
      id = "western",
      searchKeywords = listOf("欧美流行", "欧美精选"),
      wyTagName = "欧美",
      wyBangIds = listOf("2809513713", "60198", "180106"),
      txBangIds = listOf("3"),
      matchKeywords = listOf("欧美", "英文", "english", "pop", "billboard", "taylor", "coldplay", "ed sheeran", "adele"),
    ),
    RadioGenreSpec(
      id = "folk",
      searchKeywords = listOf("华语民谣", "民谣吉他"),
      wyTagName = "民谣",
      wyBangIds = listOf("5059661515", "2884035"),
      txBangIds = listOf("52", "5"),
      matchKeywords = listOf("民谣", "吉他", "赵雷", "房东的猫", "陈粒", "好妹妹", "宋冬野", "郭顶", "焦迈奇"),
    ),
    RadioGenreSpec(
      id = "rock",
      searchKeywords = listOf("华语摇滚", "独立摇滚"),
      wyTagName = "摇滚",
      wyBangIds = listOf("5059633707", "2884035"),
      txBangIds = listOf("52", "26"),
      matchKeywords = listOf("摇滚", "乐队", "rock", "独立", "草东", "万能青年旅店", "告五人", "五月天", "落日飞车"),
    ),
    RadioGenreSpec(
      id = "rap",
      searchKeywords = listOf("中文说唱", "R&B"),
      wyTagName = "说唱",
      wyBangIds = listOf("991319590", "3779629"),
      txBangIds = listOf("58", "26"),
      matchKeywords = listOf("说唱", "rap", "hiphop", "r&b", "嘻哈", "陶喆", "方大同", "热狗", "法老", "马思唯"),
    ),
    RadioGenreSpec(
      id = "acg",
      searchKeywords = listOf("ACG动漫", "日系二次元"),
      wyTagName = "ACG",
      wyBangIds = listOf("71385702", "3001835560", "3001795926"),
      txBangIds = listOf("72", "73"),
      matchKeywords = listOf("acg", "动漫", "二次元", "番剧", "vocaloid", "游戏", "yoasobi", "米津玄师", "泽野弘之", "初音"),
    ),
    RadioGenreSpec(
      id = "jkpop",
      searchKeywords = listOf("日语流行", "韩语流行"),
      wyTagName = "日语",
      wyBangIds = listOf("5059644681", "745956260", "60131"),
      txBangIds = listOf("17", "16"),
      matchKeywords = listOf("日语", "日系", "j-pop", "韩语", "k-pop", "kpop", "iu", "藤井风", "宇多田光", "aimyon"),
    ),
    RadioGenreSpec(
      id = "guofeng",
      searchKeywords = listOf("古风国风", "国风新韵"),
      wyTagName = "古风",
      wyBangIds = listOf("5059642708", "2884035"),
      txBangIds = listOf("65"),
      matchKeywords = listOf("古风", "国风", "戏腔", "中国风", "许嵩", "银临", "河图", "周深", "双笙"),
    ),
    RadioGenreSpec(
      id = "light",
      searchKeywords = listOf("轻音乐助眠", "安静纯音乐"),
      wyTagName = "轻音乐",
      wyBangIds = listOf("71384707", "5059661515"),
      txBangIds = listOf("29", "52"),
      matchKeywords = listOf("轻音乐", "纯音乐", "钢琴", "治愈", "助眠", "深夜", "爵士", "jazz", "lo-fi", "lofi", "久石让", "坂本龙一"),
    ),
  )

  private val byId = ALL.associateBy { it.id }

  fun find(id: String): RadioGenreSpec? = byId[id]
}

data class DislikeRule(
  val namePart: String?,
  val singerPart: String?,
) {
  fun matches(name: String, singer: String): Boolean {
    val normName = name.trim().lowercase()
    val normSinger = singer.trim().lowercase()
    val nameOk = namePart == null || normName == namePart
    val singerOk = singerPart == null || normSinger.contains(singerPart)
    return nameOk && singerOk
  }
}

@Immutable
data class TasteProfileSummary(
  val topArtists: List<ArtistAffinity> = emptyList(),
  val preferredGenres: List<String> = emptyList(),
  val seedGenreIds: List<String> = emptyList(),
  val dislikedTracks: List<DislikedRadioTrack> = emptyList(),
  val needsColdStart: Boolean = false,
  val totalSignals: Int = 0,
)

data class TasteProfile(
  val topArtists: List<ArtistAffinity>,
  val seedTracks: List<MusicTrack>,
  val nostalgicFavorites: List<MusicTrack>,
  val preferredGenres: List<String>,
  val explicitGenreIds: List<String>,
  val dislikedTrackIds: Set<String>,
  val dislikedTitleKeys: Set<String>,
  val dislikedTracks: List<DislikedRadioTrack>,
  val artistScoreAdjustments: Map<String, Double>,
  val recentSkippedTitleKeys: Set<String>,
  val globalDislikeRules: List<DislikeRule>,
  val lastPlayedAtByTrackId: Map<String, Long>,
  val knownTrackIds: Set<String>,
  val knownTitleKeys: Set<String>,
  val needsColdStart: Boolean,
  val totalSignals: Int,
) {
  fun toSummary(): TasteProfileSummary = TasteProfileSummary(
    topArtists = topArtists.take(10),
    preferredGenres = preferredGenres.take(6),
    seedGenreIds = explicitGenreIds,
    dislikedTracks = dislikedTracks,
    needsColdStart = needsColdStart,
    totalSignals = totalSignals,
  )
}

data class RadioBatchResult(
  val tracks: List<MusicTrack>,
  val reasons: Map<String, RadioTrackReason>,
)
