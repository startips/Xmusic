package cn.toside.music.mobile.ui.components.m3e

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import cn.toside.music.mobile.ui.theme.SyncDialogSystemBars
import cn.toside.music.mobile.ui.theme.XmusicRadius
import cn.toside.music.mobile.utils.PowerSaveMonitor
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
internal class BottomSheetFlingGuardNestedScrollConnection : NestedScrollConnection {
  private var sheetDraggedDownByUser = false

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
      return if (available.y < 0f) Offset(0f, available.y) else Offset.Zero
    }
    return Offset.Zero
  }

  override suspend fun onPostFling(
    consumed: Velocity,
    available: Velocity,
  ): Velocity {
    val allowSheetSettle = sheetDraggedDownByUser
    sheetDraggedDownByUser = false
    return if (allowSheetSettle && available.y >= 0f) {
      Velocity.Zero
    } else {
      Velocity(0f, available.y)
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XmusicBottomSheet(
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  skipPartiallyExpanded: Boolean = true,
  containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
  scrimColor: Color = MaterialTheme.colorScheme.scrim,
  shape: Shape = RoundedCornerShape(topStart = XmusicRadius.xl, topEnd = XmusicRadius.xl),
  dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
  content: @Composable ColumnScope.(XmusicBottomSheetScope) -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded)
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val density = LocalDensity.current
  val reducedMotion = PowerSaveMonitor.isPowerSaveMode(context)
  var dismissing by remember { mutableStateOf(false) }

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

  val enterProgress = remember(reducedMotion) { Animatable(if (reducedMotion) 1f else 0f) }
  LaunchedEffect(reducedMotion) {
    if (!reducedMotion && enterProgress.value < 1f) {
      enterProgress.animateTo(
        targetValue = 1f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
      )
    }
  }
  val enterOffsetPx = with(density) { 14.dp.toPx() }
  val flingGuard = remember(sheetState) { BottomSheetFlingGuardNestedScrollConnection() }

  ModalBottomSheet(
    onDismissRequest = {
      if (!dismissing) {
        dismissing = true
        onDismissRequest()
      }
    },
    modifier = modifier,
    sheetState = sheetState,
    containerColor = containerColor,
    scrimColor = scrimColor,
    shape = shape,
    dragHandle = dragHandle,
  ) {
    SyncDialogSystemBars()
    Column(
      modifier = Modifier
        .fillMaxWidth()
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
