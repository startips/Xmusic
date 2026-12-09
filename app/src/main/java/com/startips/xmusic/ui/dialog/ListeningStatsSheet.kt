package com.startips.xmusic.ui.dialog

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import coil3.compose.AsyncImage
import com.startips.xmusic.R
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.stats.ListeningStatsRepository
import com.startips.xmusic.data.stats.ListeningStatsSnapshot
import com.startips.xmusic.ui.components.m3e.ExpressiveButton
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonGroup
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonSize
import com.startips.xmusic.ui.components.m3e.ExpressiveButtonVariant
import com.startips.xmusic.ui.components.m3e.ExpressiveGroupOption
import com.startips.xmusic.ui.components.m3e.SegmentedCardGroup
import com.startips.xmusic.ui.components.m3e.SegmentedCardItem
import com.startips.xmusic.ui.components.m3e.XmusicBottomSheet
import com.startips.xmusic.ui.components.m3e.xmusicMarquee
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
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
  val haptics = LocalXmusicHaptics.current
  val snapshot by AppGraph.listeningStatsRepository.snapshot.collectAsState()

  var selectedTab by remember { mutableStateOf("overview") }
  var showPosterPreview by remember { mutableStateOf(false) }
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
  val justNowText = stringResource(R.string.stats_recent_just_now)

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
      // Clean Header: Title + Streak Tonal Pill on left, 2 circular tonal icon buttons on right
      item(key = "header") {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = stringResource(R.string.stats_modal_title),
              color = scheme.onSurface,
              fontSize = 18.5.sp,
              fontWeight = FontWeight.Bold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            if (snapshot.streakDays > 0) {
              Row(
                modifier = Modifier
                  .clip(RoundedCornerShape(XmusicRadius.full))
                  .background(scheme.primaryContainer)
                  .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
              ) {
                Icon(
                  imageVector = Icons.Rounded.LocalFireDepartment,
                  contentDescription = null,
                  tint = scheme.onPrimaryContainer,
                  modifier = Modifier.size(13.dp),
                )
                Text(
                  text = stringResource(R.string.stats_streak_days).replace("{count}", snapshot.streakDays.toString()),
                  color = scheme.onPrimaryContainer,
                  fontSize = 11.sp,
                  fontWeight = FontWeight.SemiBold,
                  style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                  maxLines = 1,
                  softWrap = false,
                )
              }
            }
          }

          IconButton(
            onClick = {
              haptics.perform(HapticType.LIGHT)
              showPosterPreview = true
            },
            modifier = Modifier
              .size(36.dp)
              .clip(CircleShape)
              .background(scheme.primaryContainer)
              .testTag("stats_share_poster_btn"),
          ) {
            Icon(
              imageVector = Icons.Rounded.Share,
              contentDescription = stringResource(R.string.stats_poster_share_btn),
              tint = scheme.onPrimaryContainer,
              modifier = Modifier.size(18.dp),
            )
          }

          IconButton(
            onClick = { sheetScope.dismiss() },
            modifier = Modifier
              .size(36.dp)
              .clip(CircleShape)
              .background(scheme.surfaceContainerHigh),
          ) {
            Icon(
              imageVector = Icons.Rounded.Close,
              contentDescription = null,
              tint = scheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp),
            )
          }
        }
      }

      if (contentReady) {
        // Tab Switcher: Overview / Recent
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
              .padding(bottom = 14.dp),
          )
        }

        if (selectedTab == "overview") {
          // Hero Listening Summary Card
          item(key = "hero_summary") {
            StatsHeroSummaryCard(
              totalSeconds = snapshot.totalSeconds,
              todaySeconds = snapshot.todaySeconds,
              weekSeconds = snapshot.weekSeconds,
              totalPlays = snapshot.totalPlays,
              unitHr = unitHr,
              unitMin = unitMin,
              formatCompact = ::formatDur,
              modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            )
          }

          // Listening Trend Chart (7d / 30d)
          item(key = "trend_chart") {
            val points = remember(snapshot.dailySeconds, trendDays) {
              ListeningStatsRepository.buildTrendPoints(snapshot.dailySeconds, trendDays)
            }
            val maxSec = points.maxOfOrNull { it.seconds } ?: 0L
            Surface(
              shape = RoundedCornerShape(XmusicRadius.lg),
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
                  Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                      text = stringResource(R.string.stats_trend_title),
                      color = scheme.onSurface,
                      fontSize = 15.sp,
                      fontWeight = FontWeight.SemiBold,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                    )
                    if (maxSec > 0L) {
                      Spacer(Modifier.height(2.dp))
                      Text(
                        text = stringResource(R.string.stats_peak_label).replace("{value}", formatDur(maxSec)),
                        color = scheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        fontWeight = XmusicSecondaryWeight,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                  }

                  // Compact borderless M3E tonal segmented toggle (7d / 30d)
                  Row(
                    modifier = Modifier
                      .clip(RoundedCornerShape(XmusicRadius.full))
                      .background(scheme.surfaceContainerHighest)
                      .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                  ) {
                    StatsMiniTogglePill(
                      label = stringResource(R.string.stats_trend_7d),
                      selected = trendDays == 7,
                      testTag = "stats_trend_7d",
                      onClick = {
                        haptics.perform(HapticType.TICK)
                        trendDays = 7
                      },
                    )
                    StatsMiniTogglePill(
                      label = stringResource(R.string.stats_trend_30d),
                      selected = trendDays == 30,
                      testTag = "stats_trend_30d",
                      onClick = {
                        haptics.perform(HapticType.TICK)
                        trendDays = 30
                      },
                    )
                  }
                }

                Spacer(Modifier.height(14.dp))

                val safeMax = maxSec.coerceAtLeast(1L)
                val barColor = scheme.primary
                val barSoftColor = scheme.primary.copy(alpha = 0.68f)
                val emptyDotColor = scheme.outlineVariant.copy(alpha = 0.5f)
                val guideColor = scheme.outlineVariant.copy(alpha = 0.22f)

                ComposeCanvas(
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(86.dp),
                ) {
                  // Subtle horizontal reference lines (50% and bottom baseline)
                  drawLine(
                    color = guideColor,
                    start = Offset(0f, size.height * 0.5f),
                    end = Offset(size.width, size.height * 0.5f),
                    strokeWidth = 1.dp.toPx(),
                  )
                  drawLine(
                    color = guideColor,
                    start = Offset(0f, size.height - 1.dp.toPx()),
                    end = Offset(size.width, size.height - 1.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                  )

                  val count = points.size.coerceAtLeast(1)
                  val slotW = size.width / count
                  val barW = if (count <= 7) {
                    (slotW * 0.44f).coerceIn(8.dp.toPx(), 20.dp.toPx())
                  } else {
                    (slotW * 0.65f).coerceAtLeast(2.5f)
                  }
                  val minActiveH = 6.dp.toPx()
                  val emptyDotH = 3.5.dp.toPx()

                  points.forEachIndexed { idx, pt ->
                    val x = idx * slotW + (slotW - barW) / 2f
                    val radius = (barW / 2f).coerceAtMost(6.dp.toPx())
                    if (pt.seconds > 0L) {
                      val frac = (pt.seconds.toFloat() / safeMax.toFloat()).coerceIn(0f, 1f)
                      val h = (size.height * frac).coerceAtLeast(minActiveH)
                      val isPeak = pt.seconds == maxSec
                      drawRoundRect(
                        color = if (isPeak) barColor else barSoftColor,
                        topLeft = Offset(x, size.height - h),
                        size = Size(barW, h),
                        cornerRadius = CornerRadius(radius, radius),
                      )
                    } else {
                      drawRoundRect(
                        color = emptyDotColor,
                        topLeft = Offset(x, size.height - emptyDotH),
                        size = Size(barW, emptyDotH),
                        cornerRadius = CornerRadius(radius, radius),
                      )
                    }
                  }
                }

                Spacer(Modifier.height(6.dp))

                // Axis Labels
                if (points.isNotEmpty()) {
                  if (trendDays <= 7) {
                    Row(
                      modifier = Modifier.fillMaxWidth(),
                      horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                      points.forEach { pt ->
                        Text(
                          text = pt.label.takeLast(5),
                          color = scheme.onSurfaceVariant,
                          fontSize = 10.5.sp,
                          fontWeight = FontWeight.Medium,
                          style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                          maxLines = 1,
                          textAlign = TextAlign.Center,
                          modifier = Modifier.weight(1f),
                        )
                      }
                    }
                  } else {
                    val mid = points[points.size / 2]
                    Row(
                      modifier = Modifier.fillMaxWidth(),
                      horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                      Text(
                        text = points.first().label,
                        color = scheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                      )
                      Text(
                        text = mid.label,
                        color = scheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                      )
                      Text(
                        text = points.last().label,
                        color = scheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                      )
                    }
                  }
                }
              }
            }
          }

          // Active Hours Distribution with Icons & Horizontal Progress Bars
          item(key = "period_distribution") {
            val periods = listOf(
              Pair(Icons.Rounded.WbTwilight, stringResource(R.string.stats_period_morning)),
              Pair(Icons.Rounded.WbSunny, stringResource(R.string.stats_period_afternoon)),
              Pair(Icons.Rounded.NightsStay, stringResource(R.string.stats_period_evening)),
              Pair(Icons.Rounded.Bedtime, stringResource(R.string.stats_period_night)),
            )
            val totalP = snapshot.periodSeconds.sum().coerceAtLeast(1L)
            val maxP = snapshot.periodSeconds.maxOrNull() ?: 0L
            Surface(
              shape = RoundedCornerShape(XmusicRadius.lg),
              color = scheme.surfaceContainerHigh,
              modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            ) {
              Column(
                modifier = Modifier.padding(XmusicSpacing.md),
                verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Text(
                  text = stringResource(R.string.stats_period_title),
                  color = scheme.onSurface,
                  fontSize = 15.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                periods.forEachIndexed { idx, (icon, label) ->
                  val sec = snapshot.periodSeconds.getOrElse(idx) { 0L }
                  val pct = ((sec * 100L) / totalP).toInt().coerceIn(0, 100)
                  val frac = (sec.toFloat() / totalP.toFloat()).coerceIn(0f, 1f)
                  val isTop = maxP > 0L && sec == maxP
                  StatsPeriodBarRow(
                    icon = icon,
                    label = label,
                    percent = pct,
                    fraction = frac,
                    highlighted = isTop,
                  )
                }
              }
            }
          }

          // Top Artists Filter (borderless M3E tonal pills)
          if (snapshot.topArtists.isNotEmpty()) {
            item(key = "top_artists") {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Text(
                  text = stringResource(R.string.stats_top_artists),
                  color = scheme.onSurface,
                  fontSize = 15.sp,
                  fontWeight = FontWeight.SemiBold,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  item(key = "artist_all") {
                    StatsTonalPill(
                      label = stringResource(R.string.stats_filter_all),
                      count = null,
                      selected = selectedArtist == null,
                      testTag = "stats_artist_all",
                      onClick = {
                        haptics.perform(HapticType.TICK)
                        selectedArtist = null
                      },
                    )
                  }
                  items(snapshot.topArtists, key = { it.singer }) { artist ->
                    val isSelected = selectedArtist == artist.singer
                    StatsTonalPill(
                      label = artist.singer,
                      count = artist.playCount,
                      selected = isSelected,
                      testTag = null,
                      onClick = {
                        haptics.perform(HapticType.TICK)
                        selectedArtist = if (isSelected) null else artist.singer
                      },
                    )
                  }
                }
              }
            }
          }

          // Top Tracks Header & Actions
          item(key = "top_tracks_header") {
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
                .padding(bottom = 10.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                text = activeTitle,
                color = scheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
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
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("stats_sync_feedback"),
                  )
                }
              }
            }
          }

          if (filteredTopTracks.isEmpty()) {
            item(key = "empty_top_tracks") {
              Surface(
                shape = RoundedCornerShape(XmusicRadius.md),
                color = scheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Text(
                  text = stringResource(R.string.stats_empty_tip),
                  color = scheme.onSurfaceVariant,
                  fontSize = 13.sp,
                  lineHeight = 19.sp,
                  fontWeight = XmusicSecondaryWeight,
                  modifier = Modifier
                    .padding(XmusicSpacing.md)
                    .testTag("stats_empty_tip"),
                )
              }
            }
          } else {
            item(key = "top_tracks_group") {
              SegmentedCardGroup(modifier = Modifier.fillMaxWidth()) {
                filteredTopTracks.forEachIndexed { idx, item ->
                  SegmentedCardItem(
                    index = idx,
                    count = filteredTopTracks.size,
                    modifier = Modifier.fillMaxWidth(),
                  ) {
                    Row(
                      modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .clickable {
                          val tracks = filteredTopTracks.mapNotNull { it.toMusicTrack() }
                          val clicked = item.toMusicTrack() ?: return@clickable
                          onPlayTracks(clicked, tracks.ifEmpty { listOf(clicked) })
                          sheetScope.dismiss()
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                      StatsRankBadge(rank = idx + 1)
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
                      Box(
                        modifier = Modifier
                          .clip(RoundedCornerShape(XmusicRadius.full))
                          .background(
                            if (idx < 3) scheme.primaryContainer else scheme.surfaceContainerHighest,
                          )
                          .padding(horizontal = 8.dp, vertical = 3.dp),
                      ) {
                        Text(
                          text = "${item.playCount}×",
                          color = if (idx < 3) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                          fontSize = 11.5.sp,
                          fontWeight = FontWeight.SemiBold,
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
        } else {
          // Recent Plays Timeline
          if (snapshot.recentHistory.isEmpty()) {
            item(key = "recent_empty") {
              Surface(
                shape = RoundedCornerShape(XmusicRadius.md),
                color = scheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Text(
                  text = stringResource(R.string.stats_recent_empty),
                  color = scheme.onSurfaceVariant,
                  fontSize = 13.sp,
                  fontWeight = XmusicSecondaryWeight,
                  modifier = Modifier.padding(XmusicSpacing.md),
                )
              }
            }
          } else {
            val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
            val todayFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
            val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.US)
            val todayKey = dayFmt.format(Date())
            val nowMs = System.currentTimeMillis()
            val recentList = snapshot.recentHistory
            itemsIndexed(recentList, key = { idx, item -> "${item.id}_${item.playedAt}_$idx" }) { idx, item ->
              val timeStr = when {
                item.playedAt <= 0L -> ""
                nowMs - item.playedAt in 0L..60_000L -> justNowText
                dayFmt.format(Date(item.playedAt)) == todayKey -> todayFmt.format(Date(item.playedAt))
                else -> fmt.format(Date(item.playedAt))
              }
              SegmentedCardItem(
                index = idx,
                count = recentList.size,
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(bottom = if (idx < recentList.lastIndex) 2.dp else 0.dp),
              ) {
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .clickable {
                      val track = AppGraph.listeningStatsRepository.resolveRecentTrack(item) ?: return@clickable
                      onPlayTracks(track, listOf(track))
                      sheetScope.dismiss()
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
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
                  if (timeStr.isNotBlank()) {
                    Text(
                      text = timeStr,
                      color = scheme.onSurfaceVariant,
                      fontSize = 11.5.sp,
                      fontWeight = FontWeight.Medium,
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
  }

  if (showPosterPreview) {
    StatsPosterPreviewSheet(
      snapshot = snapshot,
      durText = formatDur(snapshot.totalSeconds),
      playsText = stringResource(R.string.stats_total_plays).replace("{count}", snapshot.totalPlays.toString()),
      onDismiss = { showPosterPreview = false },
    )
  }
}

@Composable
private fun StatsHeroSummaryCard(
  totalSeconds: Long,
  todaySeconds: Long,
  weekSeconds: Long,
  totalPlays: Int,
  unitHr: String,
  unitMin: String,
  formatCompact: (Long) -> String,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val totalMin = (totalSeconds / 60L).coerceAtLeast(0L)
  val hrs = totalMin / 60L
  val mins = totalMin % 60L

  val heroDurationText = buildAnnotatedString {
    if (hrs > 0L) {
      withStyle(SpanStyle(color = scheme.primary, fontSize = 26.sp, fontWeight = FontWeight.Bold)) {
        append(hrs.toString())
      }
      withStyle(SpanStyle(color = scheme.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight.Medium)) {
        append(" $unitHr ")
      }
    }
    withStyle(SpanStyle(color = scheme.primary, fontSize = 26.sp, fontWeight = FontWeight.Bold)) {
      append(mins.toString())
    }
    withStyle(SpanStyle(color = scheme.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight.Medium)) {
      append(" $unitMin")
    }
  }

  Surface(
    shape = RoundedCornerShape(XmusicRadius.lg),
    color = scheme.surfaceContainerHigh,
    modifier = modifier,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(XmusicSpacing.md),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Box(
          modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(scheme.primaryContainer),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Headphones,
            contentDescription = null,
            tint = scheme.onPrimaryContainer,
            modifier = Modifier.size(20.dp),
          )
        }
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.stats_total_duration),
            color = scheme.onSurfaceVariant,
            fontSize = 12.5.sp,
            fontWeight = XmusicSecondaryWeight,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Spacer(Modifier.height(2.dp))
          Text(
            text = heroDurationText,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      HorizontalDivider(
        thickness = 0.8.dp,
        color = scheme.outlineVariant.copy(alpha = 0.35f),
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        StatsSubMetricColumn(
          label = stringResource(R.string.stats_today_focus),
          value = formatCompact(todaySeconds),
          modifier = Modifier.weight(1f),
        )
        StatsSubMetricColumn(
          label = stringResource(R.string.stats_week_prefix),
          value = formatCompact(weekSeconds),
          modifier = Modifier.weight(1f),
        )
        StatsSubMetricColumn(
          label = stringResource(R.string.stats_plays_short_label),
          value = totalPlays.toString(),
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

@Composable
private fun StatsSubMetricColumn(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = label,
      color = scheme.onSurfaceVariant,
      fontSize = 11.5.sp,
      fontWeight = XmusicSecondaryWeight,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      text = value,
      color = scheme.onSurface,
      fontSize = 14.5.sp,
      fontWeight = FontWeight.SemiBold,
      style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun StatsMiniTogglePill(
  label: String,
  selected: Boolean,
  testTag: String,
  onClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(XmusicRadius.full))
      .background(if (selected) scheme.primaryContainer else scheme.surfaceContainerHighest)
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 4.dp)
      .testTag(testTag),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
      fontSize = 11.5.sp,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      maxLines = 1,
      softWrap = false,
    )
  }
}

@Composable
private fun StatsPeriodBarRow(
  icon: ImageVector,
  label: String,
  percent: Int,
  fraction: Float,
  highlighted: Boolean,
) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = if (highlighted) scheme.primary else scheme.onSurfaceVariant,
      modifier = Modifier.size(16.dp),
    )
    Text(
      text = label,
      color = if (highlighted) scheme.onSurface else scheme.onSurfaceVariant,
      fontSize = 12.5.sp,
      fontWeight = if (highlighted) FontWeight.SemiBold else XmusicSecondaryWeight,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.width(86.dp),
    )
    Box(
      modifier = Modifier
        .weight(1f)
        .height(7.dp)
        .clip(RoundedCornerShape(XmusicRadius.full))
        .background(scheme.surfaceContainerHighest),
    ) {
      if (fraction > 0f) {
        Box(
          modifier = Modifier
            .fillMaxHeight()
            .fillMaxWidth(fraction.coerceAtLeast(0.04f))
            .clip(RoundedCornerShape(XmusicRadius.full))
            .background(if (highlighted) scheme.primary else scheme.primary.copy(alpha = 0.45f)),
        )
      }
    }
    Text(
      text = "$percent%",
      color = if (highlighted) scheme.primary else scheme.onSurfaceVariant,
      fontSize = 12.5.sp,
      fontWeight = FontWeight.SemiBold,
      textAlign = TextAlign.End,
      style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
      maxLines = 1,
      modifier = Modifier.width(36.dp),
    )
  }
}

@Composable
private fun StatsTonalPill(
  label: String,
  count: Int?,
  selected: Boolean,
  testTag: String?,
  onClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val baseMod = Modifier
    .clip(RoundedCornerShape(XmusicRadius.full))
    .background(if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh)
    .clickable(onClick = onClick)
    .padding(horizontal = 12.dp, vertical = 7.dp)
  Row(
    modifier = if (testTag != null) baseMod.testTag(testTag) else baseMod,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Text(
      text = label,
      color = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
      fontSize = 13.sp,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (count != null) {
      Text(
        text = count.toString(),
        color = if (selected) scheme.onPrimaryContainer.copy(alpha = 0.78f) else scheme.onSurfaceVariant,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun StatsRankBadge(rank: Int) {
  val scheme = MaterialTheme.colorScheme
  val isTop3 = rank <= 3
  val bg = when (rank) {
    1 -> scheme.primaryContainer
    2 -> scheme.secondaryContainer
    3 -> scheme.tertiaryContainer
    else -> scheme.surfaceContainerHighest.copy(alpha = 0f)
  }
  val fg = when (rank) {
    1 -> scheme.onPrimaryContainer
    2 -> scheme.onSecondaryContainer
    3 -> scheme.onTertiaryContainer
    else -> scheme.onSurfaceVariant
  }
  Box(
    modifier = Modifier
      .size(24.dp)
      .clip(RoundedCornerShape(8.dp))
      .background(bg),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = rank.toString(),
      color = fg,
      fontSize = 12.sp,
      fontWeight = if (isTop3) FontWeight.Bold else FontWeight.Medium,
      style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
      maxLines = 1,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
private fun StatsPosterPreviewSheet(
  snapshot: ListeningStatsSnapshot,
  durText: String,
  playsText: String,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val resources = LocalResources.current
  val screenHeightDp = LocalConfiguration.current.screenHeightDp

  val posterTitle = resources.getString(R.string.stats_poster_title)
  val topHeader = resources.getString(R.string.stats_poster_top_songs)
  val footerText = resources.getString(R.string.stats_poster_footer)
  val emptyTip = resources.getString(R.string.stats_empty_tip)
  val savedMsg = resources.getString(R.string.stats_share_poster_saved)
  val failedMsg = resources.getString(R.string.lyric_poster_failed)
  val accentArgb = scheme.primary.toArgb()
  val surfaceArgb = scheme.surfaceContainerHighest.toArgb()
  val onSurfaceArgb = scheme.onSurface.toArgb()

  var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
  var renderFailed by remember { mutableStateOf(false) }
  var cachedFile by remember { mutableStateOf<File?>(null) }
  var busy by remember { mutableStateOf(false) }
  var feedbackText by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(
    snapshot,
    posterTitle,
    topHeader,
    footerText,
    durText,
    playsText,
    emptyTip,
    accentArgb,
    surfaceArgb,
    onSurfaceArgb,
  ) {
    cachedFile = null
    renderFailed = false
    try {
      previewBitmap = withContext(Dispatchers.Default) {
        renderStatsPosterBitmap(
          snap = snapshot,
          title = posterTitle,
          topHeader = topHeader,
          footerText = footerText,
          durText = durText,
          playsText = playsText,
          accentArgb = accentArgb,
          surfaceArgb = surfaceArgb,
          onSurfaceArgb = onSurfaceArgb,
          emptyTip = emptyTip,
        )
      }
    } catch (ce: CancellationException) {
      throw ce
    } catch (_: Exception) {
      renderFailed = true
    }
  }

  suspend fun ensureCachedFile(bmp: Bitmap): File {
    val existing = cachedFile
    if (existing != null && existing.exists()) return existing
    val created = AppGraph.posterShareHelper.saveBitmapToCachePng(bmp, prefix = "xmusic_stats_poster")
    cachedFile = created
    return created
  }

  val previewHeight = (screenHeightDp * 0.45f).coerceIn(180f, 400f).dp

  XmusicBottomSheet(
    onDismissRequest = onDismiss,
  ) { sheetScope ->
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .semantics { testTagsAsResourceId = true }
        .testTag("stats_poster_preview_sheet")
        .padding(horizontal = XmusicSpacing.md),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = posterTitle,
            color = scheme.onSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = "$durText · $playsText",
            color = scheme.onSurfaceVariant,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        IconButton(
          onClick = { sheetScope.dismiss() },
          modifier = Modifier.testTag("stats_poster_close_btn"),
        ) {
          Icon(Icons.Rounded.Close, contentDescription = null, tint = scheme.onSurfaceVariant)
        }
      }

      Spacer(Modifier.height(XmusicSpacing.sm))

      Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
      ) {
        Surface(
          shape = RoundedCornerShape(XmusicRadius.lg),
          color = scheme.surfaceContainerHigh,
          modifier = Modifier
            .height(previewHeight)
            .aspectRatio(3f / 4f)
            .testTag("stats_poster_preview"),
        ) {
          Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
          ) {
            val bmp = previewBitmap
            when {
              bmp != null -> {
                val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                Image(
                  bitmap = imageBitmap,
                  contentDescription = posterTitle,
                  contentScale = ContentScale.Fit,
                  modifier = Modifier.fillMaxSize(),
                )
              }
              renderFailed -> {
                Text(
                  text = failedMsg,
                  color = scheme.error,
                  fontSize = 12.5.sp,
                  textAlign = TextAlign.Center,
                  modifier = Modifier.padding(XmusicSpacing.md),
                )
              }
              else -> {
                CircularProgressIndicator(
                  color = scheme.primary,
                  modifier = Modifier.size(28.dp),
                  strokeWidth = 2.5.dp,
                )
              }
            }
          }
        }
      }

      if (feedbackText != null) {
        Spacer(Modifier.height(8.dp))
        Text(
          text = feedbackText.orEmpty(),
          color = scheme.primary,
          fontSize = 12.sp,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.testTag("stats_poster_feedback"),
        )
      }

      Spacer(Modifier.height(XmusicSpacing.md))

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = XmusicSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        ExpressiveButton(
          text = stringResource(R.string.lyric_poster_save_btn),
          icon = Icons.Rounded.Bookmark,
          variant = ExpressiveButtonVariant.Tonal,
          size = ExpressiveButtonSize.Md,
          enabled = !busy && previewBitmap != null,
          onClick = {
            val bmp = previewBitmap ?: return@ExpressiveButton
            if (busy) return@ExpressiveButton
            busy = true
            AppGraph.appScope.launch {
              try {
                val file = ensureCachedFile(bmp)
                AppGraph.posterShareHelper.saveImageToGallery(file.absolutePath, "xmusic_stats")
                feedbackText = savedMsg
              } catch (ce: CancellationException) {
                throw ce
              } catch (_: Exception) {
                feedbackText = failedMsg
              } finally {
                busy = false
              }
            }
          },
          modifier = Modifier
            .weight(1f)
            .testTag("stats_poster_save_btn"),
        )
        ExpressiveButton(
          text = stringResource(R.string.stats_poster_share_btn),
          icon = Icons.Rounded.Share,
          variant = ExpressiveButtonVariant.Filled,
          size = ExpressiveButtonSize.Md,
          enabled = !busy && previewBitmap != null,
          onClick = {
            val bmp = previewBitmap ?: return@ExpressiveButton
            if (busy) return@ExpressiveButton
            busy = true
            AppGraph.appScope.launch {
              try {
                val file = ensureCachedFile(bmp)
                AppGraph.posterShareHelper.shareImage(file.absolutePath, posterTitle)
              } catch (ce: CancellationException) {
                throw ce
              } catch (_: Exception) {
                feedbackText = failedMsg
              } finally {
                busy = false
              }
            }
          },
          modifier = Modifier
            .weight(1f)
            .testTag("stats_poster_confirm_share_btn"),
        )
      }
    }
  }
}

private fun renderStatsPosterBitmap(
  snap: ListeningStatsSnapshot,
  title: String,
  topHeader: String,
  footerText: String,
  durText: String,
  playsText: String,
  accentArgb: Int,
  surfaceArgb: Int,
  onSurfaceArgb: Int,
  emptyTip: String = "",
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

  val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = onSurfaceArgb
    textSize = 56f
    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
  }
  val accentPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = accentArgb
    textSize = 72f
    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
  }
  val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = onSurfaceArgb
    alpha = 180
    textSize = 34f
  }

  val headerMaxW = w - 168f
  canvas.drawText(
    TextUtils.ellipsize(title, titlePaint, headerMaxW, TextUtils.TruncateAt.END).toString(),
    84f,
    156f,
    titlePaint,
  )
  canvas.drawText(
    TextUtils.ellipsize(durText, accentPaint, headerMaxW, TextUtils.TruncateAt.END).toString(),
    84f,
    274f,
    accentPaint,
  )
  canvas.drawText(
    TextUtils.ellipsize(playsText, subPaint, headerMaxW, TextUtils.TruncateAt.END).toString(),
    84f,
    338f,
    subPaint,
  )

  val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = surfaceArgb
    alpha = 215
  }
  canvas.drawRoundRect(RectF(72f, 418f, w - 72f, 1266f), 42f, 42f, cardPaint)
  val cardMaxW = w - 224f
  canvas.drawText(
    TextUtils.ellipsize(topHeader, subPaint, cardMaxW, TextUtils.TruncateAt.END).toString(),
    112f,
    508f,
    subPaint,
  )

  if (snap.topTracks.isEmpty()) {
    if (emptyTip.isNotBlank()) {
      val emptyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = onSurfaceArgb
        alpha = 160
        textSize = 34f
      }
      val layout = StaticLayout.Builder.obtain(
        emptyTip,
        0,
        emptyTip.length,
        emptyPaint,
        cardMaxW.toInt(),
      )
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(12f, 1f)
        .setMaxLines(6)
        .setEllipsize(TextUtils.TruncateAt.END)
        .build()
      canvas.save()
      canvas.translate(112f, 592f)
      layout.draw(canvas)
      canvas.restore()
    }
  } else {
    val trackTitlePaint = TextPaint(titlePaint).apply { textSize = 38f }
    val trackSubPaint = TextPaint(subPaint).apply { textSize = 28f }
    var y = 608f
    snap.topTracks.take(5).forEachIndexed { idx, t ->
      val lineTitle = TextUtils.ellipsize("${idx + 1}. ${t.name}", trackTitlePaint, cardMaxW, TextUtils.TruncateAt.END).toString()
      val lineSub = TextUtils.ellipsize("${t.singer} · ${t.playCount}×", trackSubPaint, cardMaxW, TextUtils.TruncateAt.END).toString()
      canvas.drawText(lineTitle, 112f, y, trackTitlePaint)
      canvas.drawText(lineSub, 112f, y + 46f, trackSubPaint)
      y += 128f
    }
  }

  val footerPaint = TextPaint(subPaint).apply { textSize = 28f }
  canvas.drawText(
    TextUtils.ellipsize(footerText, footerPaint, headerMaxW, TextUtils.TruncateAt.END).toString(),
    84f,
    h - 80f,
    footerPaint,
  )
  return bmp
}
