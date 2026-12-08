package cn.toside.music.mobile.ui.dialog

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.toside.music.mobile.R
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.stats.ListeningStatsRepository
import cn.toside.music.mobile.data.stats.ListeningStatsSnapshot
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonGroup
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.components.m3e.ExpressiveGroupOption
import cn.toside.music.mobile.ui.components.m3e.XmusicBottomSheet
import cn.toside.music.mobile.ui.components.m3e.xmusicMarquee
import cn.toside.music.mobile.ui.theme.SyncDialogSystemBars
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSecondaryWeight
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun ListeningStatsSheet(
  onPlayTracks: (MusicTrack, List<MusicTrack>) -> Unit,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val resources = LocalResources.current
  val scope = rememberCoroutineScope()
  val snapshot by AppGraph.listeningStatsRepository.snapshot.collectAsState()

  var selectedTab by remember { mutableStateOf("overview") }
  var exportingPoster by remember { mutableStateOf(false) }
  var trendDays by remember { mutableIntStateOf(7) }
  var selectedArtist by remember { mutableStateOf<String?>(null) }
  var toastMsg by remember { mutableStateOf<String?>(null) }
  var contentReady by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    withFrameNanos {}
    contentReady = true
  }

  val unitHr = stringResource(R.string.stats_unit_hour)
  val unitMin = stringResource(R.string.stats_unit_min)
  val syncedTemplate = stringResource(R.string.stats_synced_toast)
  val artistSyncedTemplate = stringResource(R.string.stats_artist_synced_toast)
  val defaultPlaylistName = stringResource(R.string.stats_smart_playlist_name)
  val artistPlaylistTemplate = stringResource(R.string.stats_artist_playlist_name)

  fun formatDur(seconds: Long): String {
    val totalMin = (seconds / 60L).coerceAtLeast(0L)
    val hrs = totalMin / 60L
    val mins = totalMin % 60L
    return if (hrs > 0L) "$hrs $unitHr $mins $unitMin" else "$totalMin $unitMin"
  }

  val filteredTopTracks = remember(snapshot.topTracks, selectedArtist) {
    val artist = selectedArtist
    val list = if (artist.isNullOrBlank()) snapshot.topTracks
    else snapshot.topTracks.filter { it.singer.contains(artist, ignoreCase = true) }
    list.take(20)
  }

  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .fillMaxHeight(0.86f)
        .semantics { testTagsAsResourceId = true }
        .testTag("listening_stats_sheet"),
      contentPadding = PaddingValues(
        start = XmusicSpacing.md,
        end = XmusicSpacing.md,
        bottom = XmusicSpacing.xl,
      ),
      verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
      item(key = "header") {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.stats_modal_title),
              color = scheme.onSurface,
              fontSize = 18.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            if (snapshot.streakDays > 0) {
              Text(
                text = stringResource(R.string.stats_streak_days).replace("{count}", snapshot.streakDays.toString()),
                color = scheme.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
          ExpressiveButton(
            text = stringResource(R.string.stats_poster_share_btn),
            icon = Icons.Rounded.Share,
            variant = ExpressiveButtonVariant.Tonal,
            size = ExpressiveButtonSize.Sm,
            enabled = !exportingPoster,
            onClick = {
              if (exportingPoster) return@ExpressiveButton
              exportingPoster = true
              val posterTitle = resources.getString(R.string.stats_poster_title)
              val topHeader = resources.getString(R.string.stats_poster_top_songs)
              val durText = formatDur(snapshot.totalSeconds)
              val playsText = resources.getString(R.string.stats_total_plays).replace("{count}", snapshot.totalPlays.toString())
              val savedMsg = resources.getString(R.string.stats_share_poster_saved)
              val failedMsg = resources.getString(R.string.lyric_poster_failed)
              val accentArgb = scheme.primary.toArgb()
              val surfaceArgb = scheme.surfaceContainerHighest.toArgb()
              val onSurfaceArgb = scheme.onSurface.toArgb()
              val snapCopy = snapshot
              AppGraph.appScope.launch {
                try {
                  val file = withContext(Dispatchers.Default) {
                    val bmp = renderStatsPosterBitmap(
                      snap = snapCopy,
                      title = posterTitle,
                      topHeader = topHeader,
                      durText = durText,
                      playsText = playsText,
                      accentArgb = accentArgb,
                      surfaceArgb = surfaceArgb,
                      onSurfaceArgb = onSurfaceArgb,
                    )
                    try {
                      AppGraph.posterShareHelper.saveBitmapToCachePng(bmp)
                    } finally {
                      if (!bmp.isRecycled) bmp.recycle()
                    }
                  }
                  val gallerySaved = try {
                    AppGraph.posterShareHelper.saveImageToGallery(file.absolutePath, "xmusic_stats")
                    true
                  } catch (ce: CancellationException) {
                    throw ce
                  } catch (_: Exception) {
                    false
                  }
                  AppGraph.posterShareHelper.shareImage(file.absolutePath, posterTitle)
                  if (gallerySaved) {
                    Toast.makeText(context, savedMsg, Toast.LENGTH_SHORT).show()
                  }
                } catch (ce: CancellationException) {
                  throw ce
                } catch (_: Exception) {
                  Toast.makeText(context, failedMsg, Toast.LENGTH_SHORT).show()
                } finally {
                  exportingPoster = false
                }
              }
            },
            modifier = Modifier.testTag("stats_share_poster_btn"),
          )
          IconButton(onClick = { sheetScope.dismiss() }) {
            Icon(Icons.Rounded.Close, contentDescription = null, tint = scheme.onSurfaceVariant)
          }
        }
      }

      // Tab Switcher: Overview / Recent
      if (contentReady) {
      item(key = "tab_switcher") {
        ExpressiveButtonGroup(
          options = listOf(
            ExpressiveGroupOption("overview", stringResource(R.string.stats_tab_overview), testTag = "stats_tab_overview"),
            ExpressiveGroupOption("recent", stringResource(R.string.stats_tab_recent), testTag = "stats_tab_recent"),
          ),
          selectedId = selectedTab,
          onSelect = { selectedTab = it },
          modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        )
      }

      if (selectedTab == "overview") {
        // KPI Summary Cards
        item {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            StatsKpiCard(
              label = stringResource(R.string.stats_total_duration),
              value = formatDur(snapshot.totalSeconds),
              sub = stringResource(R.string.stats_total_plays).replace("{count}", snapshot.totalPlays.toString()),
              modifier = Modifier.weight(1f),
            )
            StatsKpiCard(
              label = stringResource(R.string.stats_today_focus),
              value = formatDur(snapshot.todaySeconds),
              sub = "${stringResource(R.string.stats_week_prefix)}: ${formatDur(snapshot.weekSeconds)}",
              modifier = Modifier.weight(1f),
            )
          }
        }

        // Trend Bar Chart (7d / 30d)
        item {
          val points = remember(snapshot.dailySeconds, trendDays) {
            ListeningStatsRepository.buildTrendPoints(snapshot.dailySeconds, trendDays)
          }
          Surface(
            shape = RoundedCornerShape(XmusicRadius.md),
            color = scheme.surfaceContainerHigh,
            modifier = Modifier
              .fillMaxWidth()
              .padding(bottom = 12.dp),
          ) {
            Column(modifier = Modifier.padding(XmusicSpacing.md)) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
              ) {
                Text(
                  text = stringResource(R.string.stats_trend_title),
                  color = scheme.onSurface,
                  fontSize = 14.sp,
                  fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  FilterChip(
                    selected = trendDays == 7,
                    onClick = { trendDays = 7 },
                    label = { Text(stringResource(R.string.stats_trend_7d), fontSize = 11.5.sp) },
                    modifier = Modifier.testTag("stats_trend_7d"),
                  )
                  FilterChip(
                    selected = trendDays == 30,
                    onClick = { trendDays = 30 },
                    label = { Text(stringResource(R.string.stats_trend_30d), fontSize = 11.5.sp) },
                    modifier = Modifier.testTag("stats_trend_30d"),
                  )
                }
              }
              Spacer(Modifier.height(8.dp))
              val maxSec = (points.maxOfOrNull { it.seconds } ?: 1L).coerceAtLeast(1L)
              val barColor = scheme.primary
              val trackColor = scheme.surfaceContainerHighest
              ComposeCanvas(
                modifier = Modifier
                  .fillMaxWidth()
                  .height(74.dp),
              ) {
                val count = points.size.coerceAtLeast(1)
                val gap = 4.dp.toPx()
                val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
                points.forEachIndexed { idx, pt ->
                  val frac = (pt.seconds.toFloat() / maxSec.toFloat()).coerceIn(0f, 1f)
                  val h = (size.height * frac).coerceAtLeast(4.dp.toPx())
                  val x = idx * (barW + gap)
                  drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(x, 0f),
                    size = Size(barW, size.height),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                  )
                  if (pt.seconds > 0L) {
                    drawRoundRect(
                      color = barColor,
                      topLeft = Offset(x, size.height - h),
                      size = Size(barW, h),
                      cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )
                  }
                }
              }
            }
          }
        }

        // Period Distribution
        item {
          val labels = listOf(
            stringResource(R.string.stats_period_morning),
            stringResource(R.string.stats_period_afternoon),
            stringResource(R.string.stats_period_evening),
            stringResource(R.string.stats_period_night),
          )
          val totalP = snapshot.periodSeconds.sum().coerceAtLeast(1L)
          Surface(
            shape = RoundedCornerShape(XmusicRadius.md),
            color = scheme.surfaceContainerHigh,
            modifier = Modifier
              .fillMaxWidth()
              .padding(bottom = 12.dp),
          ) {
            Column(
              modifier = Modifier.padding(XmusicSpacing.md),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Text(
                text = stringResource(R.string.stats_period_title),
                color = scheme.onSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
              )
              labels.forEachIndexed { i, lbl ->
                val sec = snapshot.periodSeconds.getOrElse(i) { 0L }
                val pct = ((sec * 100L) / totalP).toInt().coerceIn(0, 100)
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(
                    text = lbl,
                    color = scheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                  )
                  Text(
                    text = "$pct%",
                    color = scheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                  )
                }
              }
            }
          }
        }

        // Top Artists Filter + Action Buttons
        if (snapshot.topArtists.isNotEmpty()) {
          item {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            ) {
              Text(
                text = stringResource(R.string.stats_top_artists),
                color = scheme.onSurfaceVariant,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 6.dp),
              )
              LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                  FilterChip(
                    selected = selectedArtist == null,
                    onClick = { selectedArtist = null },
                    label = { Text(stringResource(R.string.stats_filter_all), maxLines = 1) },
                    modifier = Modifier.testTag("stats_artist_all"),
                  )
                }
                items(snapshot.topArtists, key = { it.singer }) { artist ->
                  FilterChip(
                    selected = selectedArtist == artist.singer,
                    onClick = {
                      selectedArtist = if (selectedArtist == artist.singer) null else artist.singer
                    },
                    label = {
                      Text(
                        text = "${artist.singer} (${artist.playCount})",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                      selectedContainerColor = scheme.primaryContainer,
                      selectedLabelColor = scheme.onPrimaryContainer,
                    ),
                  )
                }
              }
            }
          }
        }

        // Play / Sync Smart Playlist Row
        item {
          val activeTitle = if (selectedArtist == null) {
            stringResource(R.string.stats_top_tracks_title).replace("{count}", filteredTopTracks.size.toString())
          } else {
            stringResource(R.string.stats_artist_tracks_title)
              .replace("{singer}", selectedArtist.orEmpty())
              .replace("{count}", filteredTopTracks.size.toString())
          }
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = activeTitle,
              color = scheme.onSurface,
              fontSize = 14.5.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            if (filteredTopTracks.isNotEmpty()) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                ExpressiveButton(
                  text = stringResource(R.string.stats_play_top_btn),
                  icon = Icons.Rounded.PlayArrow,
                  variant = ExpressiveButtonVariant.Filled,
                  size = ExpressiveButtonSize.Sm,
                  onClick = {
                    val tracks = filteredTopTracks.mapNotNull { it.toMusicTrack() }
                    if (tracks.isNotEmpty()) {
                      onPlayTracks(tracks.first(), tracks)
                      sheetScope.dismiss()
                    }
                  },
                  modifier = Modifier.weight(1f).testTag("stats_play_top_btn"),
                )
                ExpressiveButton(
                  text = if (selectedArtist == null) {
                    stringResource(R.string.stats_sync_playlist_btn)
                  } else {
                    stringResource(R.string.stats_sync_artist_playlist_btn).replace("{singer}", selectedArtist.orEmpty())
                  },
                  icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                  variant = ExpressiveButtonVariant.Tonal,
                  size = ExpressiveButtonSize.Sm,
                  onClick = {
                    val artist = selectedArtist
                    val targetName = if (artist.isNullOrBlank()) {
                      defaultPlaylistName
                    } else {
                      artistPlaylistTemplate.replace("{singer}", artist)
                    }
                    val count = AppGraph.listeningStatsRepository.syncTopPlaylist(targetName, artist)
                    toastMsg = if (artist.isNullOrBlank()) {
                      syncedTemplate.replace("{count}", count.toString())
                    } else {
                      artistSyncedTemplate.replace("{count}", count.toString()).replace("{name}", targetName)
                    }
                  },
                  modifier = Modifier.weight(1f).testTag("stats_sync_playlist_btn"),
                )
              }
              if (toastMsg != null) {
                Text(
                  text = toastMsg.orEmpty(),
                  color = scheme.primary,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.SemiBold,
                  modifier = Modifier.testTag("stats_sync_feedback"),
                )
              }
            }
          }
        }

        if (filteredTopTracks.isEmpty()) {
          item {
            Text(
              text = stringResource(R.string.stats_empty_tip),
              color = scheme.onSurfaceVariant,
              fontSize = 13.sp,
              lineHeight = 19.sp,
              modifier = Modifier.testTag("stats_empty_tip"),
            )
          }
        } else {
          itemsIndexed(filteredTopTracks, key = { idx, t -> "${t.id}_$idx" }) { idx, item ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 54.dp)
                .clip(RoundedCornerShape(XmusicRadius.sm))
                .clickable {
                  val tracks = filteredTopTracks.mapNotNull { it.toMusicTrack() }
                  val clicked = item.toMusicTrack() ?: return@clickable
                  onPlayTracks(clicked, tracks.ifEmpty { listOf(clicked) })
                  sheetScope.dismiss()
                }
                .padding(horizontal = 4.dp, vertical = 5.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Text(
                text = "${idx + 1}",
                color = if (idx < 3) scheme.primary else scheme.onSurfaceVariant,
                fontSize = 13.sp,
                fontWeight = if (idx < 3) FontWeight.Bold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                modifier = Modifier.width(24.dp),
              )
              Box(
                modifier = Modifier
                  .size(40.dp)
                  .clip(RoundedCornerShape(10.dp))
                  .background(scheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Rounded.MusicNote,
                  contentDescription = null,
                  tint = scheme.onSurfaceVariant.copy(alpha = 0.55f),
                  modifier = Modifier.size(18.dp),
                )
                if (!item.img.isNullOrBlank()) {
                  AsyncImage(
                    model = item.img,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                  )
                }
              }
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = item.name,
                  color = scheme.onSurface,
                  fontSize = 15.sp,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  softWrap = false,
                  modifier = Modifier.xmusicMarquee(),
                )
                Spacer(Modifier.height(1.dp))
                Text(
                  text = item.singer,
                  color = scheme.onSurfaceVariant,
                  fontSize = 12.5.sp,
                  fontWeight = XmusicSecondaryWeight,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Text(
                text = "${item.playCount}×",
                color = scheme.primary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
              )
            }
          }
        }
      } else {
        // Recent Plays Timeline (compact playlist style, tappable to play)
        if (snapshot.recentHistory.isEmpty()) {
          item {
            Text(
              text = stringResource(R.string.stats_recent_empty),
              color = scheme.onSurfaceVariant,
              fontSize = 13.sp,
            )
          }
        } else {
          val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
          itemsIndexed(snapshot.recentHistory, key = { idx, item -> "${item.id}_${item.playedAt}_$idx" }) { _, item ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 54.dp)
                .clip(RoundedCornerShape(XmusicRadius.sm))
                .clickable {
                  val track = AppGraph.listeningStatsRepository.resolveRecentTrack(item) ?: return@clickable
                  onPlayTracks(track, listOf(track))
                  sheetScope.dismiss()
                }
                .padding(horizontal = 4.dp, vertical = 5.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Box(
                modifier = Modifier
                  .size(40.dp)
                  .clip(RoundedCornerShape(10.dp))
                  .background(scheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Rounded.MusicNote,
                  contentDescription = null,
                  tint = scheme.onSurfaceVariant.copy(alpha = 0.55f),
                  modifier = Modifier.size(18.dp),
                )
                if (!item.img.isNullOrBlank()) {
                  AsyncImage(
                    model = item.img,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                  )
                }
              }
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = item.name,
                  color = scheme.onSurface,
                  fontSize = 15.sp,
                  fontWeight = FontWeight.Medium,
                  maxLines = 1,
                  softWrap = false,
                  modifier = Modifier.xmusicMarquee(),
                )
                Spacer(Modifier.height(1.dp))
                Text(
                  text = item.singer,
                  color = scheme.onSurfaceVariant,
                  fontSize = 12.5.sp,
                  fontWeight = XmusicSecondaryWeight,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              Text(
                text = if (item.playedAt > 0L) fmt.format(Date(item.playedAt)) else "",
                color = scheme.onSurfaceVariant,
                fontSize = 11.5.sp,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
              )
            }
          }
        }
      }
      }
    }
  }
}

@Composable
private fun StatsKpiCard(
  label: String,
  value: String,
  sub: String,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  Surface(
    shape = RoundedCornerShape(XmusicRadius.md),
    color = scheme.surfaceContainerHigh,
    modifier = modifier,
  ) {
    Column(modifier = Modifier.padding(XmusicSpacing.md)) {
      Text(
        text = label,
        color = scheme.onSurfaceVariant,
        fontSize = 11.5.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        text = value,
        color = scheme.primary,
        fontSize = 17.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(2.dp))
      Text(
        text = sub,
        color = scheme.onSurfaceVariant,
        fontSize = 11.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

private fun renderStatsPosterBitmap(
  snap: ListeningStatsSnapshot,
  title: String,
  topHeader: String,
  durText: String,
  playsText: String,
  accentArgb: Int,
  surfaceArgb: Int,
  onSurfaceArgb: Int,
): Bitmap {
  val w = 1080
  val h = 1440
  val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bmp)

  val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    shader = LinearGradient(
      0f,
      0f,
      w.toFloat(),
      h.toFloat(),
      intArrayOf(surfaceArgb, ColorUtils.blendARGB(surfaceArgb, accentArgb, 0.22f)),
      null,
      Shader.TileMode.CLAMP,
    )
  }
  canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

  val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = onSurfaceArgb
    textSize = 58f
    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
  }
  val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = accentArgb
    textSize = 72f
    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
  }
  val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = onSurfaceArgb
    alpha = 180
    textSize = 34f
  }

  canvas.drawText(title, 84f, 160f, titlePaint)
  canvas.drawText(durText, 84f, 280f, accentPaint)
  canvas.drawText(playsText, 84f, 345f, subPaint)

  val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = surfaceArgb
    alpha = 210
  }
  canvas.drawRoundRect(RectF(72f, 430f, w - 72f, 1260f), 40f, 40f, cardPaint)
  canvas.drawText(topHeader, 112f, 520f, subPaint)

  var y = 620f
  snap.topTracks.take(5).forEachIndexed { idx, t ->
    canvas.drawText("${idx + 1}. ${t.name}", 112f, y, titlePaint.apply { textSize = 40f })
    canvas.drawText("${t.singer} · ${t.playCount}×", 112f, y + 48f, subPaint.apply { textSize = 28f })
    y += 126f
  }

  canvas.drawText("Xmusic · On-Device Listening Report", 84f, h - 84f, subPaint.apply { textSize = 28f })
  return bmp
}
