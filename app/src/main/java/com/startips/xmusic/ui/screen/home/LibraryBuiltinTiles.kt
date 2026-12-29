package com.startips.xmusic.ui.screen.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.startips.xmusic.R
import com.startips.xmusic.ui.components.m3e.ExpressiveIconMotion
import com.startips.xmusic.ui.components.m3e.rememberIconMotionModifier
import com.startips.xmusic.ui.theme.LocalXmusicHaptics
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight
import com.startips.xmusic.core.util.HapticType
import com.startips.xmusic.core.util.PowerSaveMonitor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class BuiltinPlaylistTileSpec(
  val id: String,
  val title: String,
  val icon: ImageVector,
  val iconBg: Color,
  val iconTint: Color,
  val testTag: String,
  val iconMotion: ExpressiveIconMotion,
  val count: Int? = null,
  val activeTaskBadge: Int = 0,
  val isHighlighted: Boolean = false,
  val isPlaying: Boolean = false,
  val isLoading: Boolean = false,
)

internal class BuiltinTileMotionState {
  var lastSlotIndex = -1
  var syncShift by mutableStateOf(Offset.Zero)
  val animOffset = Animatable(Offset.Zero, Offset.VectorConverter)
  var animToken by mutableIntStateOf(0)
}

@Composable
internal fun BuiltinTileReorderGrid(
  specs: List<BuiltinPlaylistTileSpec>,
  draggingId: String?,
  externalDragging: Boolean,
  onDragStart: (String) -> Unit,
  onReorderWorking: (List<String>) -> Unit,
  onDragFinish: () -> Unit,
  onTileClick: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val density = LocalDensity.current
  val haptics = LocalXmusicHaptics.current
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val gapPx = with(density) { 10.dp.roundToPx() }
  val minCellHPx = with(density) { 68.dp.roundToPx() }
  val maxOverscrollPx = with(density) { 26.dp.toPx() }

  var dragOffset by remember { mutableStateOf(Offset.Zero) }
  var settlingId by remember { mutableStateOf<String?>(null) }
  var measuredCellW by remember { mutableFloatStateOf(0f) }
  var measuredCellH by remember { mutableFloatStateOf(0f) }
  val tileMotions = remember { HashMap<String, BuiltinTileMotionState>() }

  val latestSpecs by rememberUpdatedState(specs)
  val latestDraggingId by rememberUpdatedState(draggingId)
  val latestReducedMotion by rememberUpdatedState(reducedMotion)
  val latestOnDragStart by rememberUpdatedState(onDragStart)
  val latestOnReorderWorking by rememberUpdatedState(onReorderWorking)
  val latestOnDragFinish by rememberUpdatedState(onDragFinish)

  fun finishDrag() {
    val activeId = latestDraggingId
    val residual = dragOffset
    if (activeId != null && !latestReducedMotion && (residual.x != 0f || residual.y != 0f)) {
      val motion = tileMotions.getOrPut(activeId) { BuiltinTileMotionState() }
      motion.syncShift += residual
      motion.animToken++
      settlingId = activeId
    } else {
      settlingId = null
    }
    dragOffset = Offset.Zero
    latestOnDragFinish()
  }

  Layout(
    modifier = modifier.pointerInput(gapPx) {
      detectDragGesturesAfterLongPress(
        onDragStart = { offset ->
          val currentSpecs = latestSpecs
          val cellW = measuredCellW
          val cellH = measuredCellH
          if (currentSpecs.isEmpty() || cellW <= 0f || cellH <= 0f) return@detectDragGesturesAfterLongPress
          val stepX = cellW + gapPx
          val stepY = cellH + gapPx
          val rowCount = (currentSpecs.size + 1) / 2
          val col = if (offset.x < cellW + gapPx / 2f) 0 else 1
          val row = (offset.y / stepY).toInt().coerceIn(0, rowCount - 1)
          val idx = (row * 2 + col).coerceIn(0, currentSpecs.lastIndex)
          val hitId = currentSpecs[idx].id
          settlingId = null
          dragOffset = Offset.Zero
          latestOnDragStart(hitId)
          haptics.perform(HapticType.CONFIRM)
        },
        onDrag = { change, dragAmount ->
          val activeId = latestDraggingId ?: return@detectDragGesturesAfterLongPress
          val currentSpecs = latestSpecs
          val cellW = measuredCellW
          val cellH = measuredCellH
          if (currentSpecs.isEmpty() || cellW <= 0f || cellH <= 0f) return@detectDragGesturesAfterLongPress
          change.consume()

          val stepX = cellW + gapPx
          val stepY = cellH + gapPx
          val rowCount = (currentSpecs.size + 1) / 2
          val order = currentSpecs.map { it.id }
          val fromIdx = order.indexOf(activeId)
          if (fromIdx !in order.indices) return@detectDragGesturesAfterLongPress
          val fromCol = fromIdx % 2
          val fromRow = fromIdx / 2
          val baseX = fromCol * stepX
          val baseY = fromRow * stepY
          val gridW = cellW * 2f + gapPx
          val gridH = cellH * rowCount + gapPx * (rowCount - 1)

          val nextOffset = dragOffset + dragAmount
          val minDx = -baseX - maxOverscrollPx
          val maxDx = (gridW - cellW) - baseX + maxOverscrollPx
          val minDy = -baseY - maxOverscrollPx
          val maxDy = (gridH - cellH) - baseY + maxOverscrollPx
          dragOffset = Offset(
            x = nextOffset.x.coerceIn(minDx, maxDx),
            y = nextOffset.y.coerceIn(minDy, maxDy),
          )

          val centerX = baseX + cellW / 2f + dragOffset.x
          val centerY = baseY + cellH / 2f + dragOffset.y
          val seamX = cellW + gapPx / 2f
          val hystX = cellW * 0.10f
          val targetCol = when (fromCol) {
            0 -> if (centerX > seamX + hystX) 1 else 0
            else -> if (centerX < seamX - hystX) 0 else 1
          }

          val hystY = cellH * 0.14f
          val targetRow = when {
            centerY > (fromRow + 1) * stepY - gapPx / 2f + hystY ->
              (centerY / stepY).toInt().coerceIn(0, rowCount - 1)
            centerY < fromRow * stepY - gapPx / 2f - hystY ->
              (centerY / stepY).toInt().coerceIn(0, rowCount - 1)
            else -> fromRow
          }

          val toIdx = (targetRow * 2 + targetCol).coerceIn(0, order.lastIndex)
          if (toIdx != fromIdx) {
            val mutable = order.toMutableList()
            val moved = mutable.removeAt(fromIdx)
            mutable.add(toIdx, moved)
            latestOnReorderWorking(mutable)
            val newCol = toIdx % 2
            val newRow = toIdx / 2
            dragOffset -= Offset(
              x = (newCol - fromCol) * stepX,
              y = (newRow - fromRow) * stepY,
            )
            haptics.perform(HapticType.TICK)
          }
        },
        onDragEnd = { finishDrag() },
        onDragCancel = { finishDrag() },
      )
    },
    content = {
      val stepX = measuredCellW + gapPx
      val stepY = measuredCellH + gapPx
      specs.forEachIndexed { slotIndex, spec ->
        key(spec.id) {
          val isDragged = draggingId == spec.id
          val isSettling = settlingId == spec.id
          val motion = remember(spec.id) { tileMotions.getOrPut(spec.id) { BuiltinTileMotionState() } }

          if (motion.lastSlotIndex == -1) {
            motion.lastSlotIndex = slotIndex
          } else if (motion.lastSlotIndex != slotIndex) {
            if (!isDragged && !reducedMotion && measuredCellW > 0f && measuredCellH > 0f) {
              val oldPos = Offset(
                x = (motion.lastSlotIndex % 2) * stepX,
                y = (motion.lastSlotIndex / 2) * stepY,
              )
              val newPos = Offset(
                x = (slotIndex % 2) * stepX,
                y = (slotIndex / 2) * stepY,
              )
              motion.syncShift += (oldPos - newPos)
              motion.animToken++
            }
            motion.lastSlotIndex = slotIndex
          }

          LaunchedEffect(motion.animToken, isDragged, reducedMotion) {
            if (isDragged) {
              motion.syncShift = Offset.Zero
              if (motion.animOffset.value != Offset.Zero) {
                motion.animOffset.snapTo(Offset.Zero)
              }
              return@LaunchedEffect
            }
            if (reducedMotion) {
              motion.syncShift = Offset.Zero
              if (motion.animOffset.value != Offset.Zero) {
                motion.animOffset.snapTo(Offset.Zero)
              }
              if (settlingId == spec.id) settlingId = null
              return@LaunchedEffect
            }
            val start = motion.animOffset.value + motion.syncShift
            if (start != Offset.Zero) {
              motion.animOffset.snapTo(start)
              motion.syncShift = Offset.Zero
              motion.animOffset.animateTo(
                targetValue = Offset.Zero,
                animationSpec = XmusicMotion.spatialSmooth(),
              )
            }
            if (settlingId == spec.id) {
              settlingId = null
            }
          }

          val visualOffset = if (isDragged) {
            dragOffset
          } else {
            motion.animOffset.value + motion.syncShift
          }
          val zOrder = when {
            isDragged -> 10f
            isSettling -> 5f
            else -> 0f
          }

          BuiltinPlaylistTile(
            spec = spec,
            isDragged = isDragged,
            isAnyDragged = draggingId != null,
            dragOffset = visualOffset,
            zOrder = zOrder,
            enabled = draggingId == null && !externalDragging,
            onClick = { onTileClick(spec.id) },
          )
        }
      }
    },
  ) { measurables, constraints ->
    val count = measurables.size
    if (count == 0) {
      layout(constraints.minWidth, 0) {}
    } else {
      val totalW = constraints.maxWidth
      val cellW = ((totalW - gapPx) / 2).coerceAtLeast(0)
      val maxIntrinsicH = measurables.maxOfOrNull { it.maxIntrinsicHeight(cellW) } ?: minCellHPx
      val cellH = maxOf(minCellHPx, maxIntrinsicH)
      val cellConstraints = Constraints.fixed(cellW, cellH)
      val placeables = measurables.map { it.measure(cellConstraints) }
      val rowCount = (count + 1) / 2
      val totalH = rowCount * cellH + (rowCount - 1).coerceAtLeast(0) * gapPx

      if (measuredCellW != cellW.toFloat()) measuredCellW = cellW.toFloat()
      if (measuredCellH != cellH.toFloat()) measuredCellH = cellH.toFloat()

      layout(totalW, totalH) {
        placeables.forEachIndexed { idx, placeable ->
          val col = idx % 2
          val row = idx / 2
          placeable.placeRelative(
            x = col * (cellW + gapPx),
            y = row * (cellH + gapPx),
          )
        }
      }
    }
  }
}

@Composable
internal fun BuiltinPlaylistTile(
  spec: BuiltinPlaylistTileSpec,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  isDragged: Boolean = false,
  isAnyDragged: Boolean = false,
  dragOffset: Offset = Offset.Zero,
  zOrder: Float = if (isDragged) 1f else 0f,
  enabled: Boolean = true,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val scope = rememberCoroutineScope()
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  var motionTrigger by remember { mutableIntStateOf(0) }
  var isClickPending by remember { mutableStateOf(false) }
  val clickScale = remember { Animatable(1f) }
  val iconBoxScale = remember { Animatable(1f) }
  val iconMotionMod = rememberIconMotionModifier(spec.iconMotion, motionTrigger)

  val tileScale by animateFloatAsState(
    targetValue = when {
      isDragged -> 1.03f
      isAnyDragged -> 0.985f
      pressed && enabled -> 0.96f
      else -> 1f
    },
    animationSpec = if (pressed && !isDragged) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "bTileScale",
  )
  val tileAlpha by animateFloatAsState(
    targetValue = if (isAnyDragged && !isDragged) 0.84f else 1f,
    label = "bTileAlpha",
  )
  val dragElev by animateDpAsState(if (isDragged) 10.dp else 0.dp, label = "bTileElev")
  // Switch to opaque surfaceContainerHighest immediately on drag so shadow never bleeds through.
  val cardColor by animateColorAsState(
    targetValue = when {
      isDragged -> scheme.surfaceContainerHighest
      spec.isHighlighted && spec.isPlaying -> scheme.primaryContainer
      spec.isHighlighted -> scheme.primaryContainer.copy(alpha = 0.82f)
      pressed && enabled -> scheme.surfaceContainerHigh
      else -> scheme.surfaceContainerHigh.copy(alpha = 0.78f)
    },
    label = "bTileCardColor",
  )
  val iconBg by animateColorAsState(
    targetValue = when {
      spec.isHighlighted && spec.isPlaying -> scheme.primary
      spec.isHighlighted -> scheme.primary.copy(alpha = 0.86f)
      else -> spec.iconBg
    },
    label = "bTileIconBg",
  )
  val iconTint by animateColorAsState(
    targetValue = if (spec.isHighlighted) scheme.onPrimary else spec.iconTint,
    label = "bTileIconTint",
  )
  val titleColor by animateColorAsState(
    targetValue = if (spec.isHighlighted) scheme.onPrimaryContainer else scheme.onSurface,
    label = "bTileTitleColor",
  )
  val tileShape = RoundedCornerShape(XmusicRadius.md)

  Surface(
    shape = tileShape,
    color = cardColor,
    modifier = modifier
      .zIndex(zOrder)
      .graphicsLayer {
        val totalScale = tileScale * clickScale.value
        translationX = dragOffset.x
        translationY = dragOffset.y
        scaleX = totalScale
        scaleY = totalScale
        alpha = tileAlpha
        shape = tileShape
        clip = false
        shadowElevation = dragElev.toPx()
        ambientShadowColor = scheme.primary.copy(alpha = 0.25f)
        spotShadowColor = scheme.scrim.copy(alpha = 0.34f)
      }
      .testTag(spec.testTag)
      .clip(tileShape)
      .clickable(
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
        onClick = {
          if (reducedMotion) {
            haptics.perform(HapticType.LIGHT)
            onClick()
            return@clickable
          }
          if (isClickPending) return@clickable
          isClickPending = true
          motionTrigger++
          haptics.perform(HapticType.LIGHT)
          scope.launch {
            try {
              launch {
                clickScale.snapTo(1f)
                clickScale.animateTo(0.91f, tween(durationMillis = 65, easing = FastOutSlowInEasing))
                clickScale.animateTo(1f, spring(dampingRatio = 0.36f, stiffness = 440f))
              }
              launch {
                iconBoxScale.snapTo(1f)
                iconBoxScale.animateTo(1.14f, tween(durationMillis = 75, easing = FastOutSlowInEasing))
                iconBoxScale.animateTo(1f, spring(dampingRatio = 0.38f, stiffness = 420f))
              }
              delay(175L)
              onClick()
            } finally {
              isClickPending = false
            }
          }
        },
      ),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 68.dp)
        .padding(horizontal = 12.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Box(
        modifier = Modifier
          .size(38.dp)
          .graphicsLayer {
            scaleX = iconBoxScale.value
            scaleY = iconBoxScale.value
          }
          .clip(RoundedCornerShape(12.dp))
          .background(iconBg),
        contentAlignment = Alignment.Center,
      ) {
        if (spec.isLoading) {
          CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
            color = iconTint,
          )
        } else {
          Icon(
            imageVector = spec.icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier
              .size(20.dp)
              .then(iconMotionMod),
          )
        }
      }
      if (spec.count == null) {
        Text(
          text = spec.title,
          color = titleColor,
          fontSize = 14.sp,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
      } else {
        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            Text(
              text = spec.title,
              color = titleColor,
              fontSize = 14.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            if (spec.activeTaskBadge > 0) {
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(XmusicRadius.full))
                  .background(scheme.primary)
                  .padding(horizontal = 5.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "${spec.activeTaskBadge}",
                  color = scheme.onPrimary,
                  fontSize = 10.sp,
                  fontWeight = FontWeight.Bold,
                  maxLines = 1,
                )
              }
            }
          }
          Text(
            text = stringResource(R.string.library_track_count, spec.count),
            color = scheme.onSurfaceVariant,
            fontSize = 12.sp,
            fontWeight = XmusicSecondaryWeight,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@Composable
internal fun LandscapeBuiltinRow(
  spec: BuiltinPlaylistTileSpec,
  selected: Boolean,
  isDragged: Boolean,
  isAnyDragged: Boolean,
  dragDeltaY: Float,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val haptics = LocalXmusicHaptics.current
  val scope = rememberCoroutineScope()
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  val interactionSource = remember { MutableInteractionSource() }
  val pressed by interactionSource.collectIsPressedAsState()
  var motionTrigger by remember { mutableIntStateOf(0) }
  var isClickPending by remember { mutableStateOf(false) }
  val clickScale = remember { Animatable(1f) }
  val iconMotionMod = rememberIconMotionModifier(spec.iconMotion, motionTrigger)
  val dragScale by animateFloatAsState(
    targetValue = when {
      isDragged -> 1.02f
      isAnyDragged -> 0.988f
      pressed && enabled -> 0.98f
      else -> 1f
    },
    animationSpec = if (pressed && !isDragged) XmusicMotion.pressSpring() else XmusicMotion.expressiveBounce(),
    label = "bDragScaleLand",
  )
  val rowAlpha by animateFloatAsState(
    targetValue = if (isAnyDragged && !isDragged) 0.84f else 1f,
    label = "bDragAlphaLand",
  )
  val dragElevation by animateDpAsState(if (isDragged) 10.dp else 0.dp, label = "bDragElevLand")
  val rowStateColor = when {
    isDragged -> scheme.surfaceContainerHighest
    spec.isHighlighted && spec.isPlaying -> scheme.primaryContainer
    spec.isHighlighted -> scheme.primaryContainer.copy(alpha = 0.72f)
    selected -> scheme.secondaryContainer
    else -> Color.Transparent
  }
  val rowPressAlpha by animateFloatAsState(
    targetValue = if (pressed && enabled && !isDragged && !spec.isHighlighted && !selected) 0.05f else 0f,
    animationSpec = tween(durationMillis = 90),
    label = "bLandRowPress",
  )
  val iconBg by animateColorAsState(
    targetValue = if (spec.isHighlighted) scheme.primary else spec.iconBg,
    label = "bLandIconBg",
  )
  val iconTint by animateColorAsState(
    targetValue = if (spec.isHighlighted) scheme.onPrimary else spec.iconTint,
    label = "bLandIconTint",
  )
  val itemShape = RoundedCornerShape(XmusicRadius.sm)

  Row(
    modifier = modifier
      .zIndex(if (isDragged) 1f else 0f)
      .graphicsLayer {
        val totalScale = dragScale * clickScale.value
        translationY = dragDeltaY
        scaleX = totalScale
        scaleY = totalScale
        alpha = rowAlpha
        shape = itemShape
        clip = false
        shadowElevation = dragElevation.toPx()
        ambientShadowColor = scheme.primary.copy(alpha = 0.25f)
        spotShadowColor = scheme.scrim.copy(alpha = 0.32f)
      }
      .testTag(spec.testTag)
      .clip(itemShape)
      .background(rowStateColor)
      .then(if (rowPressAlpha > 0.001f) Modifier.background(scheme.onSurface.copy(alpha = rowPressAlpha)) else Modifier)
      .clickable(
        enabled = enabled,
        interactionSource = interactionSource,
        indication = null,
      ) {
        if (reducedMotion) {
          haptics.perform(HapticType.LIGHT)
          onClick()
          return@clickable
        }
        if (isClickPending) return@clickable
        isClickPending = true
        motionTrigger++
        haptics.perform(HapticType.LIGHT)
        scope.launch {
          try {
            launch {
              clickScale.snapTo(1f)
              clickScale.animateTo(0.93f, tween(durationMillis = 60, easing = FastOutSlowInEasing))
              clickScale.animateTo(1f, spring(dampingRatio = 0.38f, stiffness = 440f))
            }
            delay(175L)
            onClick()
          } finally {
            isClickPending = false
          }
        }
      }
      .padding(horizontal = 10.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Box(
      modifier = Modifier
        .size(30.dp)
        .clip(RoundedCornerShape(8.dp))
        .background(iconBg),
      contentAlignment = Alignment.Center,
    ) {
      if (spec.isLoading) {
        CircularProgressIndicator(
          modifier = Modifier.size(15.dp),
          strokeWidth = 2.dp,
          color = iconTint,
        )
      } else {
        Icon(
          imageVector = spec.icon,
          contentDescription = null,
          tint = iconTint,
          modifier = Modifier
            .size(16.dp)
            .then(iconMotionMod),
        )
      }
    }
    Text(
      text = spec.title,
      color = when {
        spec.isHighlighted -> scheme.onPrimaryContainer
        selected -> scheme.onSecondaryContainer
        else -> scheme.onSurface
      },
      fontSize = 13.5.sp,
      fontWeight = if (selected || spec.isHighlighted) FontWeight.SemiBold else FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (spec.activeTaskBadge > 0) {
      Box(
        modifier = Modifier
          .size(7.dp)
          .clip(CircleShape)
          .background(scheme.primary),
      )
    }
    if (spec.count != null) {
      Text(
        text = "${spec.count}",
        color = if (selected) scheme.onSecondaryContainer.copy(alpha = 0.8f) else scheme.onSurfaceVariant,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
      )
    }
  }
}
