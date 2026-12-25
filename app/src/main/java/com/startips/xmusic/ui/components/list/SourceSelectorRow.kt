package com.startips.xmusic.ui.components.list

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.startips.xmusic.R
import com.startips.xmusic.ui.components.m3e.XmusicGlass
import com.startips.xmusic.ui.theme.HomeHeaderMetrics
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.core.util.PowerSaveMonitor

@StringRes
fun sourceDisplayNameRes(sourceId: String): Int = when (sourceId) {
  "all" -> R.string.source_alias_all
  "wy" -> R.string.source_alias_wy
  "kw" -> R.string.source_alias_kw
  "tx" -> R.string.source_alias_tx
  "kg" -> R.string.source_alias_kg
  "mg" -> R.string.source_alias_mg
  "local" -> R.string.source_alias_local
  "xmusic_stats" -> R.string.source_alias_stats
  else -> R.string.source_alias_all
}

@Composable
fun SourceSelectorRow(
  sources: List<String>,
  selectedSource: String,
  onSelect: (String) -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = HomeHeaderMetrics.HorizontalPadding),
  onReorderSources: ((List<String>) -> Unit)? = null,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val context = LocalContext.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val density = LocalDensity.current
  val rowState = rememberLazyListState()

  var draggingId by remember { mutableStateOf<String?>(null) }
  var dragDeltaX by remember { mutableFloatStateOf(0f) }
  var autoScrollSpeed by remember { mutableFloatStateOf(0f) }
  var workingSources by remember { mutableStateOf(sources) }
  LaunchedEffect(sources, draggingId) {
    if (draggingId == null) {
      workingSources = sources
    }
  }
  LaunchedEffect(selectedSource, workingSources) {
    if (draggingId != null) return@LaunchedEffect
    val idx = workingSources.indexOf(selectedSource)
    if (idx < 0) return@LaunchedEffect
    val layoutInfo = rowState.layoutInfo
    val viewportWidth = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset
    val visible = layoutInfo.visibleItemsInfo.firstOrNull { it.index == idx }
    if (viewportWidth > 0) {
      if (visible == null || visible.offset < 0 || visible.offset + visible.size > viewportWidth) {
        val targetOffset = -(viewportWidth / 3)
        rowState.animateScrollToItem(idx, scrollOffset = targetOffset)
      }
    }
  }

  val edgeZonePx = with(density) { 44.dp.toPx() }
  val maxEdgeStepPx = with(density) { 8.dp.toPx() }
  val latestWorking by rememberUpdatedState(workingSources)
  val latestSources by rememberUpdatedState(sources)
  val latestOnReorder by rememberUpdatedState(onReorderSources)

  fun checkHorizontalSwap(state: LazyListState) {
    val currentId = draggingId ?: return
    val list = workingSources
    val fromIdx = list.indexOf(currentId)
    if (fromIdx < 0) return
    val visible = state.layoutInfo.visibleItemsInfo
    val draggedInfo = visible.firstOrNull { it.key == currentId } ?: return
    val draggedCenterX = draggedInfo.offset + dragDeltaX + draggedInfo.size / 2f
    val toIdx = when {
      dragDeltaX > 0f && fromIdx < list.lastIndex -> {
        val nextInfo = visible.firstOrNull { it.key == list[fromIdx + 1] }
        if (nextInfo != null && draggedCenterX > nextInfo.offset + nextInfo.size / 2f) fromIdx + 1 else -1
      }
      dragDeltaX < 0f && fromIdx > 0 -> {
        val prevInfo = visible.firstOrNull { it.key == list[fromIdx - 1] }
        if (prevInfo != null && draggedCenterX < prevInfo.offset + prevInfo.size / 2f) fromIdx - 1 else -1
      }
      else -> -1
    }
    if (toIdx in list.indices && toIdx != fromIdx) {
      val targetInfo = visible.firstOrNull { it.key == list[toIdx] } ?: return
      val mutable = list.toMutableList()
      val moved = mutable.removeAt(fromIdx)
      mutable.add(toIdx, moved)
      workingSources = mutable
      dragDeltaX -= (targetInfo.offset - draggedInfo.offset)
      haptics.perform(HapticType.TICK)
    }
  }

  LaunchedEffect(draggingId, rowState) {
    while (draggingId != null) {
      withFrameNanos {}
      val speed = autoScrollSpeed
      if (speed != 0f) {
        val canScroll = if (speed < 0f) rowState.canScrollBackward else rowState.canScrollForward
        if (canScroll) {
          val scrolled = rowState.scrollBy(speed)
          if (scrolled != 0f) {
            checkHorizontalSwap(rowState)
          }
        }
      }
    }
  }

  fun finishDrag() {
    autoScrollSpeed = 0f
    val finalOrder = latestWorking
    val originalOrder = latestSources
    draggingId = null
    dragDeltaX = 0f
    if (finalOrder != originalOrder) {
      latestOnReorder?.invoke(finalOrder)
    }
  }

  val dragModifier = if (onReorderSources != null) {
    Modifier.pointerInput(rowState) {
      detectDragGesturesAfterLongPress(
        onDragStart = { offset ->
          val list = latestWorking
          if (list.size < 2) return@detectDragGesturesAfterLongPress
          val idSet = list.toHashSet()
          val x = offset.x.toInt()
          val hit = rowState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
            info.key in idSet && x in info.offset..(info.offset + info.size)
          } ?: return@detectDragGesturesAfterLongPress
          draggingId = hit.key as String
          dragDeltaX = 0f
          autoScrollSpeed = 0f
          haptics.perform(HapticType.CONFIRM)
        },
        onDrag = { change, dragAmount ->
          val currentId = draggingId ?: return@detectDragGesturesAfterLongPress
          change.consume()
          dragDeltaX += dragAmount.x
          val list = latestWorking
          val fromIdx = list.indexOf(currentId)
          if (fromIdx == 0 && dragDeltaX < -24f) {
            dragDeltaX = -24f
          } else if (fromIdx == list.lastIndex && dragDeltaX > 24f) {
            dragDeltaX = 24f
          }
          checkHorizontalSwap(rowState)
          val layoutInfo = rowState.layoutInfo
          val draggedInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == currentId }
          if (draggedInfo != null) {
            val draggedLeft = draggedInfo.offset + dragDeltaX
            val draggedRight = draggedLeft + draggedInfo.size
            val vpStart = layoutInfo.viewportStartOffset.toFloat()
            val vpEnd = layoutInfo.viewportEndOffset.toFloat()
            autoScrollSpeed = when {
              draggedRight > vpEnd - edgeZonePx && dragDeltaX > 0f -> {
                val frac = ((draggedRight - (vpEnd - edgeZonePx)) / edgeZonePx).coerceIn(0.2f, 1f)
                maxEdgeStepPx * frac
              }
              draggedLeft < vpStart + edgeZonePx && dragDeltaX < 0f -> {
                val frac = (((vpStart + edgeZonePx) - draggedLeft) / edgeZonePx).coerceIn(0.2f, 1f)
                -maxEdgeStepPx * frac
              }
              else -> 0f
            }
          }
        },
        onDragEnd = { finishDrag() },
        onDragCancel = { finishDrag() },
      )
    }
  } else {
    Modifier
  }

  LazyRow(
    state = rowState,
    userScrollEnabled = draggingId == null,
    modifier = modifier.then(dragModifier),
    contentPadding = contentPadding,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    items(workingSources, key = { it }) { src ->
      val selected = src == selectedSource
      val isDragged = draggingId == src
      val isAnyDragged = draggingId != null
      val interactionSource = remember(src) { MutableInteractionSource() }
      val pressed by interactionSource.collectIsPressedAsState()
      var prevSelected by remember(src) { mutableStateOf(selected) }
      val selectPulse = remember(src) { Animatable(1f) }
      LaunchedEffect(selected, reducedMotion) {
        val wasSelected = prevSelected
        prevSelected = selected
        if (!reducedMotion && selected && !wasSelected) {
          selectPulse.animateTo(1.05f, tween(durationMillis = 80, easing = FastOutSlowInEasing))
          selectPulse.animateTo(1f, XmusicMotion.expressiveBounce())
        }
      }
      val dragScale by animateFloatAsState(
        targetValue = when {
          isDragged -> 1.05f
          isAnyDragged -> 0.97f
          pressed -> 0.96f
          else -> 1f
        },
        animationSpec = if (pressed && !isDragged) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
        label = "srcDragScale",
      )
      val chipAlpha by animateFloatAsState(
        targetValue = if (isAnyDragged && !isDragged) 0.80f else 1f,
        label = "srcDragAlpha",
      )
      val dragElev by animateDpAsState(if (isDragged) 8.dp else 0.dp, label = "srcDragElev")
      // Keep the chip's resting shape steady during long-press drag so it never snaps capsule <-> square.
      val chipRadius by animateDpAsState(
        targetValue = if (selected) 10.dp else HomeHeaderMetrics.ChipHeight / 2f,
        animationSpec = XmusicMotion.shapeMorph(),
        label = "srcChipRadius",
      )
      val borderColor by animateColorAsState(
        targetValue = if (isDragged) scheme.primary.copy(alpha = 0.45f) else Color.Transparent,
        label = "srcBorderColor",
      )
      val chipShape = RoundedCornerShape(chipRadius.coerceAtLeast(0.dp))
      Box(
        modifier = Modifier
          .then(if (!isDragged) Modifier.animateItem() else Modifier)
          .zIndex(if (isDragged) 1f else 0f)
          .graphicsLayer {
            val totalScale = dragScale * selectPulse.value
            translationX = if (isDragged) dragDeltaX else 0f
            scaleX = totalScale
            scaleY = totalScale
            alpha = chipAlpha
            shape = chipShape
            clip = false
            shadowElevation = dragElev.toPx()
            ambientShadowColor = scheme.primary.copy(alpha = 0.25f)
            spotShadowColor = scheme.scrim.copy(alpha = 0.30f)
          }
          .testTag("source_chip_$src")
          .height(HomeHeaderMetrics.ChipHeight)
          .clip(chipShape)
          .background(
            when {
              isDragged -> scheme.primaryContainer
              selected -> scheme.secondaryContainer
              else -> XmusicGlass.chipContainer()
            },
          )
          .then(if (isDragged) Modifier.border(BorderStroke(1.dp, borderColor), chipShape) else Modifier)
          .clickable(
            enabled = draggingId == null,
            interactionSource = interactionSource,
            indication = null,
          ) {
            haptics.perform(HapticType.TICK)
            onSelect(src)
          }
          .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = stringResource(sourceDisplayNameRes(src)),
          color = when {
            isDragged -> scheme.onPrimaryContainer
            selected -> scheme.onSecondaryContainer
            else -> scheme.onSurfaceVariant
          },
          fontSize = 14.sp,
          fontWeight = if (selected || isDragged) FontWeight.SemiBold else FontWeight.Medium,
          letterSpacing = 0.sp,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
fun SourceTagBadge(
  sourceId: String,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  Box(
    modifier = modifier
      .clip(RoundedCornerShape(6.dp))
      .background(scheme.secondaryContainer)
      .padding(horizontal = 5.dp, vertical = 1.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = stringResource(sourceDisplayNameRes(sourceId)),
      color = scheme.onSecondaryContainer,
      style = MaterialTheme.typography.labelSmall,
      fontSize = 10.5.sp,
      fontWeight = FontWeight.SemiBold,
      letterSpacing = 0.sp,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
