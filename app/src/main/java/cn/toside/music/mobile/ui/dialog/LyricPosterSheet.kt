package cn.toside.music.mobile.ui.dialog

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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.toside.music.mobile.R
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.lyric.LyricLine
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButton
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonSize
import cn.toside.music.mobile.ui.components.m3e.ExpressiveButtonVariant
import cn.toside.music.mobile.ui.theme.SyncDialogSystemBars
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.ui.theme.XmusicSpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_POSTER_LINES = 5

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun LyricPosterSheet(
  track: MusicTrack?,
  lyrics: List<LyricLine>,
  activeIndex: Int,
  onDismiss: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val resources = LocalResources.current
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var busy by remember { mutableStateOf(false) }

  val nonBlankLines = remember(lyrics) {
    lyrics.mapNotNull { line ->
      line.text.trim().takeIf { it.isNotEmpty() }
    }.distinct()
  }

  val selectedLines = remember(track?.id, nonBlankLines) {
    mutableStateListOf<String>().apply {
      val start = if (activeIndex in lyrics.indices) {
        val activeText = lyrics[activeIndex].text.trim()
        nonBlankLines.indexOf(activeText).coerceAtLeast(0)
      } else 0
      nonBlankLines.drop(start).take(3).forEach { add(it) }
    }
  }
  var feedbackText by remember { mutableStateOf<String?>(null) }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = scheme.surfaceContainerLow,
    scrimColor = scheme.scrim,
    shape = RoundedCornerShape(topStart = XmusicRadius.xl, topEnd = XmusicRadius.xl),
  ) {
    SyncDialogSystemBars()
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .semantics { testTagsAsResourceId = true }
        .testTag("lyric_poster_sheet")
        .padding(horizontal = XmusicSpacing.md),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.lyric_poster_title),
            color = scheme.onSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = stringResource(R.string.lyric_poster_select_tip)
              .replace("{count}", selectedLines.size.toString())
              .replace("{max}", MAX_POSTER_LINES.toString()),
            color = scheme.onSurfaceVariant,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        IconButton(onClick = onDismiss) {
          Icon(Icons.Rounded.Close, contentDescription = null, tint = scheme.onSurfaceVariant)
        }
      }

      Spacer(Modifier.height(XmusicSpacing.sm))

      // Live Poster Card Preview
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(XmusicRadius.lg))
          .background(
            Brush.linearGradient(
              colors = listOf(
                scheme.primaryContainer,
                scheme.secondaryContainer,
              ),
            ),
          )
          .padding(XmusicSpacing.lg)
          .testTag("lyric_poster_preview"),
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "“",
            color = scheme.primary,
            fontSize = 30.sp,
            fontWeight = FontWeight.Black,
          )
          val previewBody = if (selectedLines.isEmpty()) {
            track?.name ?: "♪ Xmusic"
          } else {
            selectedLines.joinToString("\n")
          }
          Text(
            text = previewBody,
            color = scheme.onPrimaryContainer,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 24.sp,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
          )
          Spacer(Modifier.height(4.dp))
          Text(
            text = "${track?.name.orEmpty()} — ${track?.singer.orEmpty()}",
            color = scheme.onSurfaceVariant,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = stringResource(R.string.lyric_poster_brand_subtitle),
            color = scheme.primary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
          )
        }
      }

      Spacer(Modifier.height(XmusicSpacing.sm))

      // Line Picker
      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 100.dp, max = 200.dp),
        contentPadding = PaddingValues(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        itemsIndexed(nonBlankLines, key = { idx, line -> "${idx}_$line" }) { idx, line ->
          val checked = line in selectedLines
          Surface(
            shape = RoundedCornerShape(XmusicRadius.sm),
            color = if (checked) scheme.primaryContainer else scheme.surfaceContainer,
            modifier = Modifier
              .fillMaxWidth()
              .clickable {
                if (checked) {
                  selectedLines.remove(line)
                } else if (selectedLines.size < MAX_POSTER_LINES) {
                  selectedLines.add(line)
                } else {
                  feedbackText = resources.getString(R.string.lyric_poster_max_lines)
                    .replace("{num}", MAX_POSTER_LINES.toString())
                }
              }
              .testTag("poster_line_$idx"),
          ) {
            Text(
              text = line,
              color = if (checked) scheme.onPrimaryContainer else scheme.onSurface,
              fontSize = 13.5.sp,
              fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            )
          }
        }
      }

      if (feedbackText != null) {
        Spacer(Modifier.height(6.dp))
        Text(
          text = feedbackText.orEmpty(),
          color = scheme.primary,
          fontSize = 12.sp,
          fontWeight = FontWeight.SemiBold,
          modifier = Modifier.testTag("lyric_poster_feedback"),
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
          enabled = !busy,
          onClick = {
            if (busy) return@ExpressiveButton
            busy = true
            val quoteLines = if (selectedLines.isEmpty()) listOf(track?.name ?: "Xmusic") else selectedLines.toList()
            val songName = track?.name.orEmpty()
            val singer = track?.singer.orEmpty()
            val brandSubtitle = resources.getString(R.string.lyric_poster_brand_subtitle)
            val savedMsg = resources.getString(R.string.lyric_poster_saved)
            val failedMsg = resources.getString(R.string.lyric_poster_failed)
            val bgStart = scheme.primaryContainer.toArgb()
            val bgEnd = scheme.secondaryContainer.toArgb()
            val textColor = scheme.onPrimaryContainer.toArgb()
            val accentColor = scheme.primary.toArgb()
            AppGraph.appScope.launch {
              try {
                val cached = withContext(Dispatchers.Default) {
                  val bmp = renderQuotePosterBitmap(
                    quoteLines = quoteLines,
                    songName = songName,
                    singer = singer,
                    brandSubtitle = brandSubtitle,
                    bgStart = bgStart,
                    bgEnd = bgEnd,
                    textColor = textColor,
                    accentColor = accentColor,
                  )
                  try {
                    AppGraph.posterShareHelper.saveBitmapToCachePng(bmp)
                  } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                  }
                }
                AppGraph.posterShareHelper.saveImageToGallery(cached.absolutePath, "xmusic_lyric")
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
            .testTag("lyric_poster_save_btn"),
        )
        ExpressiveButton(
          text = stringResource(R.string.lyric_poster_share_btn),
          icon = Icons.Rounded.Share,
          variant = ExpressiveButtonVariant.Filled,
          size = ExpressiveButtonSize.Md,
          enabled = !busy,
          onClick = {
            if (busy) return@ExpressiveButton
            busy = true
            val quoteLines = if (selectedLines.isEmpty()) listOf(track?.name ?: "Xmusic") else selectedLines.toList()
            val songName = track?.name.orEmpty()
            val singer = track?.singer.orEmpty()
            val brandSubtitle = resources.getString(R.string.lyric_poster_brand_subtitle)
            val failedMsg = resources.getString(R.string.lyric_poster_failed)
            val shareTitle = track?.name ?: "Xmusic"
            val bgStart = scheme.primaryContainer.toArgb()
            val bgEnd = scheme.secondaryContainer.toArgb()
            val textColor = scheme.onPrimaryContainer.toArgb()
            val accentColor = scheme.primary.toArgb()
            AppGraph.appScope.launch {
              try {
                val cached = withContext(Dispatchers.Default) {
                  val bmp = renderQuotePosterBitmap(
                    quoteLines = quoteLines,
                    songName = songName,
                    singer = singer,
                    brandSubtitle = brandSubtitle,
                    bgStart = bgStart,
                    bgEnd = bgEnd,
                    textColor = textColor,
                    accentColor = accentColor,
                  )
                  try {
                    AppGraph.posterShareHelper.saveBitmapToCachePng(bmp)
                  } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                  }
                }
                AppGraph.posterShareHelper.shareImage(cached.absolutePath, shareTitle)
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
            .testTag("lyric_poster_share_btn"),
        )
      }
    }
  }
}

private fun renderQuotePosterBitmap(
  quoteLines: List<String>,
  songName: String,
  singer: String,
  brandSubtitle: String,
  bgStart: Int,
  bgEnd: Int,
  textColor: Int,
  accentColor: Int,
): Bitmap {
  val w = 1080
  val h = 1440
  val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bmp)

  val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), bgStart, bgEnd, Shader.TileMode.CLAMP)
  }
  canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

  val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = android.graphics.Color.argb(60, 255, 255, 255)
  }
  canvas.drawRoundRect(RectF(68f, 120f, w - 68f, h - 120f), 48f, 48f, cardPaint)

  val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = accentColor
    textSize = 140f
    typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
  }
  canvas.drawText("“", 120f, 290f, markPaint)

  val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = textColor
    textSize = 52f
    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
  }
  val body = quoteLines.joinToString("\n\n")
  val staticLayout = StaticLayout.Builder.obtain(body, 0, body.length, textPaint, w - 260)
    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
    .setLineSpacing(12f, 1.15f)
    .build()
  canvas.save()
  canvas.translate(130f, 360f)
  staticLayout.draw(canvas)
  canvas.restore()

  val footPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = textColor
    alpha = 210
    textSize = 36f
    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
  }
  canvas.drawText("$songName — $singer", 130f, h - 250f, footPaint)

  val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = accentColor
    textSize = 30f
    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
  }
  canvas.drawText(brandSubtitle, 130f, h - 190f, brandPaint)
  return bmp
}
