package com.startips.xmusic.data.musicsdk.nativebridge

import com.startips.xmusic.data.musicsdk.common.CommentItem
import com.startips.xmusic.data.musicsdk.common.CommentPageResult
import com.startips.xmusic.data.musicsdk.common.LeaderboardDetailResult
import com.startips.xmusic.data.musicsdk.common.LeaderboardItem
import com.startips.xmusic.data.musicsdk.common.LyricInfo
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.QualityInfo
import com.startips.xmusic.data.musicsdk.common.SearchMusicResult
import com.startips.xmusic.data.musicsdk.common.SongListDetailInfo
import com.startips.xmusic.data.musicsdk.common.SongListDetailResult
import com.startips.xmusic.data.musicsdk.common.SongListItem
import com.startips.xmusic.data.musicsdk.common.SongListPageResult
import com.startips.xmusic.data.musicsdk.common.SongListTag
import com.startips.xmusic.data.musicsdk.common.SongListTagGroup
import com.startips.xmusic.data.musicsdk.common.SongListTagsResult
import com.startips.xmusic.data.musicsdk.common.TxTrackRelationResult
import com.startips.xmusic.data.script.ParsedUserApiMeta
import com.startips.xmusic.data.script.ResolvedMusicUrl
import com.startips.xmusic.data.script.UserApiSourceCap
import com.startips.xmusic.data.script.UserApiStatus
import com.startips.xmusic.sdk.NativeCommentItem
import com.startips.xmusic.sdk.NativeCommentPageResult
import com.startips.xmusic.sdk.NativeLeaderboardDetailResult
import com.startips.xmusic.sdk.NativeLeaderboardItem
import com.startips.xmusic.sdk.NativeLyricInfo
import com.startips.xmusic.sdk.NativeMusicTrack
import com.startips.xmusic.sdk.NativeParsedUserApiMeta
import com.startips.xmusic.sdk.NativeQualityInfo
import com.startips.xmusic.sdk.NativeResolvedMusicUrl
import com.startips.xmusic.sdk.NativeSearchMusicResult
import com.startips.xmusic.sdk.NativeSongListDetailInfo
import com.startips.xmusic.sdk.NativeSongListDetailResult
import com.startips.xmusic.sdk.NativeSongListItem
import com.startips.xmusic.sdk.NativeSongListPageResult
import com.startips.xmusic.sdk.NativeSongListTag
import com.startips.xmusic.sdk.NativeSongListTagGroup
import com.startips.xmusic.sdk.NativeSongListTagsResult
import com.startips.xmusic.sdk.NativeTxTrackRelationResult
import com.startips.xmusic.sdk.NativeUserApiStatus

internal fun QualityInfo.toNative(): NativeQualityInfo =
  NativeQualityInfo(qualityType = type, size = size, hash = hash)

internal fun NativeQualityInfo.toModel(): QualityInfo =
  QualityInfo(type = qualityType, size = size, hash = hash)

internal fun MusicTrack.toNative(): NativeMusicTrack = NativeMusicTrack(
  id = id,
  source = source,
  songId = songId,
  name = name,
  singer = singer,
  albumName = albumName,
  albumId = albumId,
  interval = interval,
  durationSec = durationSec,
  img = img,
  qualities = qualities.map { it.toNative() },
  hash = hash,
  strMediaMid = strMediaMid,
  albumMid = albumMid,
  txSongId = txSongId,
  copyrightId = copyrightId,
  lrcUrl = lrcUrl,
  mrcUrl = mrcUrl,
  trcUrl = trcUrl,
)

internal fun NativeMusicTrack.toModel(): MusicTrack = MusicTrack(
  id = id,
  source = source,
  songId = songId,
  name = name,
  singer = singer,
  albumName = albumName,
  albumId = albumId,
  interval = interval,
  durationSec = durationSec,
  img = img,
  qualities = qualities.map { it.toModel() },
  hash = hash,
  strMediaMid = strMediaMid,
  albumMid = albumMid,
  txSongId = txSongId,
  copyrightId = copyrightId,
  lrcUrl = lrcUrl,
  mrcUrl = mrcUrl,
  trcUrl = trcUrl,
)

internal fun SearchMusicResult.toNative(): NativeSearchMusicResult = NativeSearchMusicResult(
  source = source,
  list = list.map { it.toNative() },
  total = total,
  page = page,
  limit = limit,
  allPage = allPage,
)

internal fun NativeSearchMusicResult.toModel(): SearchMusicResult = SearchMusicResult(
  source = source,
  list = list.map { it.toModel() },
  total = total,
  page = page,
  limit = limit,
  allPage = allPage,
)

internal fun NativeLeaderboardItem.toModel(): LeaderboardItem = LeaderboardItem(
  id = id,
  name = name,
  bangId = bangId,
  source = source,
)

internal fun NativeLeaderboardDetailResult.toModel(): LeaderboardDetailResult = LeaderboardDetailResult(
  source = source,
  list = list.map { it.toModel() },
  total = total,
  page = page,
  limit = limit,
)

internal fun NativeSongListTag.toModel(): SongListTag = SongListTag(
  id = id,
  name = name,
  parentId = parentId,
  parentName = parentName,
  source = source,
)

internal fun NativeSongListTagGroup.toModel(): SongListTagGroup = SongListTagGroup(
  name = name,
  list = list.map { it.toModel() },
  source = source,
)

internal fun NativeSongListTagsResult.toModel(): SongListTagsResult = SongListTagsResult(
  tags = tags.map { it.toModel() },
  hotTags = hotTags.map { it.toModel() },
  source = source,
)

internal fun NativeSongListItem.toModel(): SongListItem = SongListItem(
  id = id,
  name = name,
  author = author,
  img = img,
  playCount = playCount,
  time = time,
  total = total,
  desc = desc,
  source = source,
)

internal fun NativeSongListPageResult.toModel(): SongListPageResult = SongListPageResult(
  list = list.map { it.toModel() },
  total = total,
  page = page,
  limit = limit,
  source = source,
)

internal fun NativeSongListDetailInfo.toModel(): SongListDetailInfo = SongListDetailInfo(
  name = name,
  img = img,
  desc = desc,
  author = author,
  playCount = playCount,
)

internal fun NativeSongListDetailResult.toModel(): SongListDetailResult = SongListDetailResult(
  list = list.map { it.toModel() },
  page = page,
  limit = limit,
  total = total,
  source = source,
  info = info.toModel(),
)

internal fun NativeLyricInfo.toModel(): LyricInfo = LyricInfo(
  lyric = lyric,
  tlyric = tlyric,
  rlyric = rlyric,
  lxlyric = lxlyric,
)

internal fun NativeCommentItem.toModel(): CommentItem = CommentItem(
  id = id,
  text = text,
  timeMs = timeMs,
  timeStr = timeStr,
  location = location,
  userName = userName,
  avatar = avatar,
  likedCount = likedCount,
  reply = reply.map { it.toModel() },
)

internal fun NativeCommentPageResult.toModel(): CommentPageResult = CommentPageResult(
  source = source,
  comments = comments.map { it.toModel() },
  total = total,
  page = page,
  limit = limit,
  maxPage = maxPage,
)

internal fun NativeTxTrackRelationResult.toModel(): TxTrackRelationResult = TxTrackRelationResult(
  similarSongs = similarSongs.map { it.toModel() },
  relatedPlaylists = relatedPlaylists.map { it.toModel() },
)

internal fun NativeParsedUserApiMeta.toModel(): ParsedUserApiMeta = ParsedUserApiMeta(
  name = name,
  description = description,
  version = version,
  author = author,
  homepage = homepage,
)

internal fun NativeResolvedMusicUrl.toModel(): ResolvedMusicUrl = ResolvedMusicUrl(
  url = url,
  actualQuality = actualQuality,
)

internal fun NativeUserApiStatus.toModel(): UserApiStatus = when (this) {
  is NativeUserApiStatus.Idle -> UserApiStatus.Idle
  is NativeUserApiStatus.Initializing -> UserApiStatus.Initializing(apiId = apiId, name = name)
  is NativeUserApiStatus.Ready -> UserApiStatus.Ready(
    apiId = apiId,
    name = name,
    sources = sources.mapValues { (_, cap) ->
      UserApiSourceCap(actions = cap.actions, qualities = cap.qualities)
    },
  )
  is NativeUserApiStatus.Failed -> UserApiStatus.Failed(apiId = apiId, name = name, error = error)
}
