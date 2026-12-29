package com.startips.xmusic.ui.screen.detail

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.StateFlow
import com.startips.xmusic.playback.lyric.LyricLine
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.ui.theme.XmusicSpacing
import com.startips.xmusic.core.util.PowerSaveMonitor
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class MiniLyricState(
  val trackId: String?,
  val lyricIndex: Int,
  val primary: String,
  val secondary: String?,
)

@Composable
internal fun PortraitMiniLyricSection(
  trackId: String?,
  lyrics: List<LyricLine>,
  romaLyrics: Map<Int, String>,
  activeIndexFlow: StateFlow<Int>,
  showTranslation: Boolean,
  showRoma: Boolean,
  onTap: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val activeIndex by activeIndexFlow.collectAsStateWithLifecycle()
  val activeLine = lyrics.getOrNull(activeIndex)
  val primaryText = activeLine?.text?.takeIf { it.isNotBlank() }
    ?: stringResource(R.string.lyric__empty_title)
  val secondaryText = remember(lyrics, activeIndex, showTranslation, showRoma, romaLyrics) {
    val trans = if (showTranslation) activeLine?.extendedLyrics?.firstOrNull()?.takeIf { it.isNotBlank() } else null
    val roma = if (showRoma && activeLine != null) romaLyrics[activeLine.time]?.takeIf { it.isNotBlank() } else null
    val nextPreview = if (activeLine != null) {
      (1..3).firstNotNullOfOrNull { offset ->
        lyrics.getOrNull(activeIndex + offset)?.text?.takeIf { it.isNotBlank() }
      }
    } else null
    trans ?: roma ?: nextPreview
  }

  val miniLyricState = MiniLyricState(
    trackId = trackId,
    lyricIndex = activeIndex,
    primary = primaryText,
    secondary = secondaryText,
  )
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(54.dp)
      .clipToBounds()
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
      ) { onTap() }
      .padding(horizontal = XmusicSpacing.lg)
      .testTag("play_detail_mini_lyric"),
    contentAlignment = Alignment.Center,
  ) {
    AnimatedContent(
      targetState = miniLyricState,
      contentKey = { Triple(it.trackId, it.primary, it.secondary) },
      transitionSpec = {
        if (reducedMotion) {
          (fadeIn(tween(150)) togetherWith fadeOut(tween(110)))
            .using(SizeTransform(clip = true))
        } else {
          val backward = targetState.trackId == initialState.trackId &&
            targetState.lyricIndex >= 0 &&
            initialState.lyricIndex >= 0 &&
            targetState.lyricIndex < initialState.lyricIndex
          val dir = if (backward) -1 else 1
          (
            slideInVertically(
              animationSpec = tween(280, easing = FastOutSlowInEasing),
            ) { (it * 0.35f * dir).roundToInt() } +
              fadeIn(tween(240, delayMillis = 40))
            ) togetherWith (
            slideOutVertically(
              animationSpec = tween(220, easing = FastOutSlowInEasing),
            ) { -(it * 0.35f * dir).roundToInt() } +
              fadeOut(tween(180))
            ) using SizeTransform(clip = true)
        }
      },
      label = "miniLyricTransition",
    ) { lyr ->
      Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Text(
          text = lyr.primary,
          color = scheme.onSurface.copy(alpha = 0.76f),
          fontSize = 16.sp,
          fontWeight = FontWeight.Medium,
          textAlign = TextAlign.Center,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (!lyr.secondary.isNullOrBlank()) {
          Spacer(Modifier.height(3.dp))
          Text(
            text = lyr.secondary,
            color = scheme.onSurfaceVariant.copy(alpha = 0.52f),
            fontSize = 13.5.sp,
            fontWeight = XmusicSecondaryWeight,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SyncedLyricList(
  lyrics: List<LyricLine>,
  romaLyrics: Map<Int, String>,
  activeIndexFlow: StateFlow<Int>,
  showTranslation: Boolean,
  showRoma: Boolean,
  onSeekLine: (LyricLine) -> Unit,
  onLongPressLine: (LyricLine) -> Unit = {},
  verticalContentPadding: Dp = 80.dp,
  carMode: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val activeIndex by activeIndexFlow.collectAsStateWithLifecycle()
  val scheme = MaterialTheme.colorScheme
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val listState = rememberLazyListState()
  var isUserDragging by remember { mutableStateOf(false) }
  var isBrowsing by remember { mutableStateOf(false) }
  var hasSynced by remember(lyrics) { mutableStateOf(false) }

  LaunchedEffect(listState) {
    listState.interactionSource.interactions.collect { interaction ->
      when (interaction) {
        is DragInteraction.Start -> {
          isUserDragging = true
          isBrowsing = true
        }
        is DragInteraction.Stop, is DragInteraction.Cancel -> isUserDragging = false
      }
    }
  }
  LaunchedEffect(isUserDragging) {
    if (!isUserDragging && isBrowsing) {
      delay(LYRIC_BROWSE_HOLD_MS)
      isBrowsing = false
    }
  }

  LaunchedEffect(activeIndex, lyrics, isBrowsing) {
    if (activeIndex !in lyrics.indices || isBrowsing) return@LaunchedEffect
    if (listState.layoutInfo.totalItemsCount == 0) withFrameNanos {}
    val isVisible = listState.layoutInfo.visibleItemsInfo.any { it.index == activeIndex }
    if (!isVisible) {
      val roughOffset = -(listState.layoutInfo.viewportSize.height * LYRIC_ANCHOR_FRACTION * 0.7f).roundToInt()
      if (!hasSynced || reducedMotion) {
        listState.scrollToItem(activeIndex, roughOffset)
      } else {
        listState.animateScrollToItem(activeIndex, roughOffset)
      }
    }
    val layout = listState.layoutInfo
    val item = layout.visibleItemsInfo.firstOrNull { it.index == activeIndex } ?: return@LaunchedEffect
    val anchor = layout.viewportStartOffset + layout.viewportSize.height * LYRIC_ANCHOR_FRACTION
    val delta = item.offset + item.size / 2f - anchor
    if (!hasSynced || reducedMotion) {
      listState.scrollBy(delta)
    } else {
      listState.animateScrollBy(delta, XmusicMotion.lyricFocus())
    }
    hasSynced = true
  }

  if (lyrics.isEmpty()) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
      Text(
        text = stringResource(R.string.lyric__empty_title),
        color = scheme.onSurfaceVariant,
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
      )
    }
    return
  }

  LazyColumn(
    state = listState,
    modifier = modifier,
    contentPadding = PaddingValues(vertical = verticalContentPadding, horizontal = XmusicSpacing.xs),
    verticalArrangement = Arrangement.spacedBy(if (carMode) 10.dp else 6.dp),
  ) {
    itemsIndexed(
      items = lyrics,
      key = { idx, line -> "${line.time}_$idx" },
    ) { index, line ->
      SyncedLyricRow(
        line = line,
        roma = if (showRoma) romaLyrics[line.time] else null,
        showTranslation = showTranslation,
        distance = if (isBrowsing) LYRIC_DISTANCE_BROWSING else abs(index - activeIndex),
        active = index == activeIndex,
        carMode = carMode,
        reducedMotion = reducedMotion,
        onClick = { onSeekLine(line) },
        onLongClick = { onLongPressLine(line) },
      )
    }
  }
}

/** Feathers scrolling content into transparency over [fraction] of the height at both ends. */
internal fun Modifier.verticalEdgeFade(fraction: Float): Modifier = this
  .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
  .drawWithContent {
    drawContent()
    drawRect(
      brush = Brush.verticalGradient(
        0f to Color.Transparent,
        fraction to Color.Black,
        1f - fraction to Color.Black,
        1f to Color.Transparent,
      ),
      blendMode = BlendMode.DstIn,
    )
  }

internal const val LYRIC_BROWSE_HOLD_MS = 3_500L

internal const val LYRIC_ANCHOR_FRACTION = 0.42f

internal const val LYRIC_DISTANCE_BROWSING = -1

/** Focus falloff around the active line; while the user browses, every line stays readable. */
internal fun computeLyricLineAlpha(distance: Int): Float = when {
  distance == LYRIC_DISTANCE_BROWSING -> 0.82f
  distance <= 0 -> 1f
  distance == 1 -> 0.74f
  distance == 2 -> 0.60f
  distance == 3 -> 0.48f
  else -> 0.40f
}

/**
 * Text is laid out once at its focused size; focus changes only touch layer scale/alpha and a
 * draw-phase color, so lines never re-measure or re-wrap while the list is gliding.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SyncedLyricRow(
  line: LyricLine,
  roma: String?,
  showTranslation: Boolean,
  distance: Int,
  active: Boolean,
  carMode: Boolean,
  reducedMotion: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val floatSpec = if (reducedMotion) snap<Float>() else XmusicMotion.lyricFocus<Float>()
  val scale by animateFloatAsState(if (active) 1f else 0.82f, floatSpec, label = "lyricScale")
  val lineAlpha by animateFloatAsState(
    targetValue = if (active) 1f else computeLyricLineAlpha(distance),
    animationSpec = if (reducedMotion) snap() else tween(durationMillis = 320),
    label = "lyricAlpha",
  )
  val focus by animateFloatAsState(
    targetValue = if (active) 1f else 0f,
    animationSpec = if (reducedMotion) snap() else tween(durationMillis = 260),
    label = "lyricFocus",
  )
  val mainIdle = scheme.onSurfaceVariant
  val mainActive = scheme.primary
  val subActive = scheme.onSurface
  val centered = LocalTextStyle.current.merge(
    textAlign = TextAlign.Center,
    letterSpacing = 0.sp,
    lineBreak = LineBreak.Heading,
  )

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .graphicsLayer {
        scaleX = scale
        scaleY = scale
        alpha = lineAlpha.coerceIn(0f, 1f)
        compositingStrategy = CompositingStrategy.ModulateAlpha
      }
      .combinedClickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onClick = onClick,
        onLongClick = onLongClick,
      )
      .padding(vertical = if (carMode) 6.dp else 4.dp, horizontal = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    BasicText(
      text = line.text,
      style = centered.merge(
        fontSize = if (carMode) 25.sp else 21.sp,
        lineHeight = if (carMode) 34.sp else 29.sp,
        fontWeight = FontWeight.Bold,
      ),
      color = { lerp(mainIdle, mainActive, focus) },
    )
    val translation = if (showTranslation) line.extendedLyrics.firstOrNull() else null
    if (!translation.isNullOrBlank()) {
      Spacer(Modifier.height(3.dp))
      BasicText(
        text = translation,
        style = centered.merge(
          fontSize = if (carMode) 17.sp else 15.5.sp,
          lineHeight = if (carMode) 23.sp else 21.sp,
          fontWeight = XmusicSecondaryWeight,
        ),
        color = { lerp(mainIdle, subActive, focus).copy(alpha = 0.9f) },
      )
    }
    if (!roma.isNullOrBlank()) {
      Spacer(Modifier.height(2.dp))
      BasicText(
        text = roma,
        style = centered.merge(
          fontSize = if (carMode) 15.5.sp else 14.sp,
          lineHeight = if (carMode) 21.sp else 19.sp,
          fontWeight = XmusicSecondaryWeight,
        ),
        color = { lerp(mainIdle, subActive, focus).copy(alpha = 0.8f) },
      )
    }
  }
}
