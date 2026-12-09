package com.startips.xmusic.ui.components.m3e

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.ui.theme.SyncDialogSystemBars
import com.startips.xmusic.ui.theme.XmusicRadius

/**
 * Unified Material 3 Expressive modal dialog with 28dp rounded surface, optional semantic icon,
 * consistent ExpressiveButton actions, and automatic system bar icon contrast sync.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun XmusicDialog(
  onDismissRequest: () -> Unit,
  title: String,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  confirmText: String? = null,
  onConfirm: (() -> Unit)? = null,
  confirmEnabled: Boolean = true,
  confirmTestTag: String? = null,
  isDestructive: Boolean = false,
  dismissText: String? = null,
  onDismissClick: (() -> Unit)? = onDismissRequest,
  content: @Composable () -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  AlertDialog(
    onDismissRequest = onDismissRequest,
    modifier = modifier.semantics { testTagsAsResourceId = true },
    shape = RoundedCornerShape(XmusicRadius.xl),
    containerColor = scheme.surfaceContainerHigh,
    iconContentColor = if (isDestructive) scheme.error else scheme.primary,
    titleContentColor = scheme.onSurface,
    textContentColor = scheme.onSurfaceVariant,
    icon = icon?.let { vec ->
      {
        Icon(
          imageVector = vec,
          contentDescription = null,
          modifier = Modifier.size(24.dp),
        )
      }
    },
    title = {
      Text(
        text = title,
        fontSize = 18.5.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    },
    text = {
      Box(modifier = Modifier.fillMaxWidth()) {
        SyncDialogSystemBars()
        content()
      }
    },
    confirmButton = {
      if (confirmText != null && onConfirm != null) {
        ExpressiveButton(
          text = confirmText,
          onClick = onConfirm,
          enabled = confirmEnabled,
          variant = if (isDestructive) ExpressiveButtonVariant.Destructive else ExpressiveButtonVariant.Filled,
          size = ExpressiveButtonSize.Sm,
          modifier = if (confirmTestTag != null) {
            Modifier
              .semantics { testTagsAsResourceId = true }
              .testTag(confirmTestTag)
          } else {
            Modifier
          },
        )
      }
    },
    dismissButton = if (dismissText != null && onDismissClick != null) {
      {
        ExpressiveButton(
          text = dismissText,
          onClick = onDismissClick,
          variant = ExpressiveButtonVariant.Surface,
          size = ExpressiveButtonSize.Sm,
        )
      }
    } else {
      null
    },
  )
}
