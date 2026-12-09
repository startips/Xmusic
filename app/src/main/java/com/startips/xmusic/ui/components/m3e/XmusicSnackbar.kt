package com.startips.xmusic.ui.components.m3e

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
  SnackbarHost(
    hostState = hostState,
    modifier = modifier.padding(horizontal = XmusicSpacing.md),
  ) { data ->
    Snackbar(
      shape = RoundedCornerShape(XmusicRadius.md),
      containerColor = scheme.inverseSurface,
      contentColor = scheme.inverseOnSurface,
      actionContentColor = scheme.inversePrimary,
      action = data.visuals.actionLabel?.let { label ->
        {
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
      },
    ) {
      Text(
        text = data.visuals.message,
        color = scheme.inverseOnSurface,
        fontSize = 13.5.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}
