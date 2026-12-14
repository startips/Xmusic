package com.startips.xmusic.ui.components.m3e

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState

/**
 * Material 3 Expressive floating pill toolbar for contextual/batch actions,
 * rendered with borderless frosted glass and soft diffuse shadow.
 */
@Composable
fun XmusicFloatingToolbar(
  modifier: Modifier = Modifier,
  containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
  contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
  hazeState: HazeState? = null,
  content: @Composable RowScope.() -> Unit,
) {
  XmusicFrostedSurface(
    shape = CircleShape,
    tintColor = containerColor.copy(alpha = 0.80f),
    fallbackColor = containerColor.copy(alpha = 0.94f),
    hazeState = hazeState,
    blurRadius = XmusicGlass.SubtleBlurRadius,
    shadowElevation = 6.dp,
    modifier = modifier,
  ) {
    CompositionLocalProvider(LocalContentColor provides contentColor) {
      Row(
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
      )
    }
  }
}
