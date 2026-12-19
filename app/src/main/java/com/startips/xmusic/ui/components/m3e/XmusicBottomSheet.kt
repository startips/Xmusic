package com.startips.xmusic.ui.components.m3e

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.overscroll
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.startips.xmusic.ui.theme.LocalBaseDensity
import com.startips.xmusic.ui.theme.LocalCarMode
import com.startips.xmusic.ui.theme.SyncDialogSystemBars
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.core.util.PowerSaveMonitor
import kotlinx.coroutines.launch

class XmusicBottomSheetScope internal constructor(
  private val requestDismiss: ((() -> Unit)?) -> Unit,
) {
  fun dismiss() = requestDismiss(null)
  fun dismissThen(afterDismiss: () -> Unit) = requestDismiss(afterDismiss)
}

/**
 * Guards against the Material 3 (1.4+/1.5.0, b/384959324 & b/486562294) ModalBottomSheet
 * nested-scroll fling oscillation bug: when an inner LazyColumn / verticalScroll inertially
 * flings to its top (or bottom) boundary, leftover velocity leaks into the sheet's
 * AnchoredDraggable onPostFling and triggers underdamped spring bounce/scale jitter.
 */
internal class BottomSheetFlingGuardNestedScrollConnection(
  private val overscrollEffect: OverscrollEffect? = null,
) : NestedScrollConnection {
  private var sheetDraggedDownByUser = false

  override fun onPreScroll(
    available: Offset,
    source: NestedScrollSource,
  ): Offset {
    val effect = overscrollEffect ?: return Offset.Zero
    if (!effect.isInProgress || available.y == 0f) return Offset.Zero
    // Pass a performScroll that claims all remaining delta after destretch so
    // leftForOverscroll is zero and no opposite-edge pull occurs during pre-scroll.
    var passedToChildY = 0f
    effect.applyToScroll(Offset(0f, available.y), source) { remaining ->
      passedToChildY = remaining.y
      remaining
    }
    val destretchConsumedY = available.y - passedToChildY
    return if (destretchConsumedY != 0f) Offset(0f, destretchConsumedY) else Offset.Zero
  }

  override suspend fun onPreFling(available: Velocity): Velocity {
    val effect = overscrollEffect ?: return Velocity.Zero
    if (!effect.isInProgress || available.y == 0f) return Velocity.Zero
    var passedToChildY = 0f
    effect.applyToFling(Velocity(0f, available.y)) { remaining ->
      passedToChildY = remaining.y
      remaining
    }
    val relaxConsumedY = available.y - passedToChildY
    return if (relaxConsumedY != 0f) Velocity(0f, relaxConsumedY) else Velocity.Zero
  }

  override fun onPostScroll(
    consumed: Offset,
    available: Offset,
    source: NestedScrollSource,
  ): Offset {
    if (source == NestedScrollSource.UserInput) {
      if (available.y > 0f) {
        sheetDraggedDownByUser = true
        return Offset.Zero
      }
      if (consumed.y < 0f) {
        sheetDraggedDownByUser = false
      }
      if (available.y < 0f) {
        sheetDraggedDownByUser = false
        overscrollEffect?.applyToScroll(Offset(0f, available.y), source) { Offset.Zero }
        return Offset(0f, available.y)
      }
      return Offset.Zero
    }
    if (available.y < 0f) {
      return Offset(0f, available.y)
    }
    return Offset.Zero
  }

  override suspend fun onPostFling(
    consumed: Velocity,
    available: Velocity,
  ): Velocity {
    val allowSheetSettle = sheetDraggedDownByUser
    sheetDraggedDownByUser = false
    if (allowSheetSettle && available.y >= 0f) {
      return Velocity.Zero
    }
    val effect = overscrollEffect
    if (effect != null && (available.y != 0f || effect.isInProgress)) {
      effect.applyToFling(Velocity(0f, available.y)) { Velocity.Zero }
    }
    return Velocity(0f, available.y)
  }
}

@OptIn(ExperimentalMaterial3Api::class)
internal fun shouldEnableSheetGestures(
  currentValue: SheetValue,
  hasExpandedOnce: Boolean,
  requestedEnabled: Boolean = true,
): Boolean = requestedEnabled && (hasExpandedOnce || currentValue != SheetValue.Hidden)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XmusicBottomSheet(
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  skipPartiallyExpanded: Boolean = true,
  sheetGesturesEnabled: Boolean = true,
  containerColor: Color = XmusicGlass.sheetContainer(),
  scrimColor: Color = XmusicGlass.sheetScrim(),
  shape: Shape = RoundedCornerShape(topStart = XmusicRadius.xl, topEnd = XmusicRadius.xl),
  dragHandle: @Composable (() -> Unit)? = null,
  content: @Composable ColumnScope.(XmusicBottomSheetScope) -> Unit,
) {
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val activeDensity = LocalDensity.current
  val stableDialogDensity = LocalBaseDensity.current ?: activeDensity
  val carMode = LocalCarMode.current
  val reducedMotion = PowerSaveMonitor.isPowerSaveMode(context)
  var dismissing by remember { mutableStateOf(false) }

  val enterProgress = remember(reducedMotion) { Animatable(if (reducedMotion) 1f else 0f) }
  LaunchedEffect(reducedMotion) {
    if (!reducedMotion && enterProgress.value < 1f) {
      enterProgress.animateTo(
        targetValue = 1f,
        animationSpec = XmusicMotion.spatialSmooth(),
      )
    }
  }
  val enterOffsetPx = with(activeDensity) { 16.dp.toPx() }

  // Material 3's ModalBottomSheetDialog keys its Dialog window on remember(view, density).
  // Providing the unscaled base density to ModalBottomSheet keeps the Dialog window alive
  // when toggling Car Mode or adjusting Car UI scale, preventing window teardown flicker and
  // scroll-position resets, while re-providing activeDensity inside the sheet scales content live.
  CompositionLocalProvider(LocalDensity provides stableDialogDensity) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded)
    var hasExpandedOnce by remember(sheetState) { mutableStateOf(false) }
    LaunchedEffect(sheetState.currentValue) {
      if (sheetState.currentValue != SheetValue.Hidden) {
        hasExpandedOnce = true
      }
    }

    val sheetScope = remember(sheetState, onDismissRequest) {
      XmusicBottomSheetScope { afterDismiss ->
        if (dismissing) return@XmusicBottomSheetScope
        dismissing = true
        scope.launch {
          try {
            sheetState.hide()
          } finally {
            onDismissRequest()
            afterDismiss?.invoke()
          }
        }
      }
    }

    val resolvedDragHandle: @Composable (() -> Unit) = {
      CompositionLocalProvider(LocalDensity provides activeDensity) {
        if (dragHandle != null) {
          dragHandle()
        } else {
          val isSheetMoving = sheetState.currentValue != sheetState.targetValue
          val handleWidth by animateDpAsState(
            targetValue = if (isSheetMoving && !reducedMotion) 44.dp else 32.dp,
            animationSpec = XmusicMotion.expressiveBounce(),
            label = "sheetDragHandleW",
          )
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .padding(top = 12.dp, bottom = 8.dp),
            contentAlignment = Alignment.Center,
          ) {
            Box(
              modifier = Modifier
                .size(width = handleWidth, height = 4.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
            )
          }
        }
      }
    }
    val platformOverscroll = rememberOverscrollEffect()
    val activeOverscroll = if (reducedMotion) null else platformOverscroll
    val flingGuard = remember(sheetState, activeOverscroll) {
      BottomSheetFlingGuardNestedScrollConnection(activeOverscroll)
    }

    ModalBottomSheet(
      onDismissRequest = {
        if (!dismissing) {
          dismissing = true
          onDismissRequest()
        }
      },
      modifier = modifier,
      sheetState = sheetState,
      sheetMaxWidth = if (carMode) 720.dp else BottomSheetDefaults.SheetMaxWidth,
      sheetGesturesEnabled = shouldEnableSheetGestures(
        currentValue = sheetState.currentValue,
        hasExpandedOnce = hasExpandedOnce,
        requestedEnabled = sheetGesturesEnabled,
      ),
      containerColor = containerColor,
      scrimColor = scrimColor,
      shape = shape,
      dragHandle = resolvedDragHandle,
    ) {
      CompositionLocalProvider(LocalDensity provides activeDensity) {
        SyncDialogSystemBars()
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .then(if (activeOverscroll != null) Modifier.overscroll(activeOverscroll) else Modifier)
            .nestedScroll(flingGuard)
            .graphicsLayer {
              val p = enterProgress.value
              alpha = 0.72f + 0.28f * p
              translationY = (1f - p) * enterOffsetPx
            },
        ) {
          content(sheetScope)
        }
      }
    }
  }
}
