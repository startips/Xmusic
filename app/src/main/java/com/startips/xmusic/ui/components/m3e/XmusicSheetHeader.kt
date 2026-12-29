package com.startips.xmusic.ui.components.m3e

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.startips.xmusic.R
import com.startips.xmusic.ui.theme.XmusicMotion
import com.startips.xmusic.ui.theme.XmusicSecondaryWeight

/**
 * Standardized Material 3 Expressive header for modal bottom sheets, featuring
 * consistent typography, optional subtitle/badge/actions, and a shape-morphing close button.
 */
@Composable
fun XmusicSheetHeader(
  title: String,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  subtitleTnum: Boolean = false,
  titleBadge: (@Composable () -> Unit)? = null,
  actions: (@Composable RowScope.() -> Unit)? = null,
  closeTestTag: String? = null,
) {
  val scheme = MaterialTheme.colorScheme
  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = title,
          color = scheme.onSurface,
          fontSize = 18.5.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f, fill = false),
        )
        titleBadge?.invoke()
      }
      if (!subtitle.isNullOrBlank()) {
        Spacer(Modifier.height(2.dp))
        Text(
          text = subtitle,
          color = scheme.onSurfaceVariant,
          fontSize = 12.sp,
          fontWeight = XmusicSecondaryWeight,
          style = if (subtitleTnum) {
            LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
          } else {
            LocalTextStyle.current
          },
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    if (actions != null) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        content = actions,
      )
    }
    ExpressiveIconButton(
      onClick = onClose,
      size = 36.dp,
      backgroundColor = XmusicGlass.cardContainerHighest(),
      contentColor = scheme.onSurfaceVariant,
      icon = Icons.Rounded.Close,
      iconSize = 18.dp,
      iconMotion = ExpressiveIconMotion.TwistClose,
      actionDelayMs = XmusicMotion.SHEET_OPEN_DELAY_MS,
      contentDescription = stringResource(R.string.close),
      modifier = if (closeTestTag != null) Modifier.testTag(closeTestTag) else Modifier,
    )
  }
}
