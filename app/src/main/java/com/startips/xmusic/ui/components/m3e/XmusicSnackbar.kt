package com.startips.xmusic.ui.components.m3e

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.ui.theme.XmusicRadius
import com.startips.xmusic.ui.theme.XmusicSpacing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Stable
class XmusicSnackbarController(
  val hostState: SnackbarHostState,
  private val scope: CoroutineScope,
) {
  private var currentJob: Job? = null

  fun show(
    message: String,
    actionLabel: String? = null,
    duration: SnackbarDuration = SnackbarDuration.Short,
    onAction: (() -> Unit)? = null,
  ) {
    if (message.isBlank()) return
    currentJob?.cancel()
    hostState.currentSnackbarData?.dismiss()
    currentJob = scope.launch {
      val result = hostState.showSnackbar(
        message = message,
        actionLabel = actionLabel,
        withDismissAction = false,
        duration = duration,
      )
      if (result == SnackbarResult.ActionPerformed) {
        onAction?.invoke()
      }
    }
  }
}

val LocalXmusicSnackbar = staticCompositionLocalOf<XmusicSnackbarController?> { null }

@Composable
fun XmusicSnackbarHost(
  hostState: SnackbarHostState,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val context = LocalContext.current
  val density = LocalDensity.current
  val reducedMotion = PowerSaveMonitor.isPowerSaveMode(context)
  val enterOffsetPx = with(density) { 22.dp.toPx() }
  SnackbarHost(
    hostState = hostState,
    modifier = modifier.padding(horizontal = XmusicSpacing.md),
  ) { data ->
    val popProgress = remember(data, reducedMotion) { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(data, reducedMotion) {
      if (!reducedMotion) {
        popProgress.animateTo(
          targetValue = 1f,
          animationSpec = spring(dampingRatio = 0.56f, stiffness = 440f),
        )
      }
    }
    val p = popProgress.value
    val snackbarShape = RoundedCornerShape(XmusicRadius.md)
    XmusicFrostedSurface(
      shape = snackbarShape,
      tintColor = scheme.inverseSurface.copy(alpha = 0.82f),
      fallbackColor = scheme.inverseSurface.copy(alpha = 0.93f),
      blurRadius = XmusicGlass.SubtleBlurRadius,
      shadowElevation = 6.dp,
      modifier = Modifier
        .fillMaxWidth()
        .graphicsLayer {
          val safeScale = (0.92f + 0.08f * p).coerceIn(0.88f, 1.06f)
          scaleX = safeScale
          scaleY = safeScale
          translationY = (1f - p) * enterOffsetPx
        },
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = data.visuals.message,
          color = scheme.inverseOnSurface,
          fontSize = 13.5.sp,
          fontWeight = FontWeight.Medium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        data.visuals.actionLabel?.let { label ->
          TextButton(onClick = { data.performAction() }) {
            Text(
              text = label,
              color = scheme.inversePrimary,
              fontSize = 13.5.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
            )
          }
        }
      }
    }
  }
}
