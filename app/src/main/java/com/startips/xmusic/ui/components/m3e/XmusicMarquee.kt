package com.startips.xmusic.ui.components.m3e

import androidx.compose.foundation.MarqueeAnimationMode
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.basicMarquee
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import com.startips.xmusic.core.util.PowerSaveMonitor

/**
 * Applies a gentle leftward marquee scroll only when content overflows its bounds
 * and power-save / reduced-motion mode is off.
 */
@Composable
fun Modifier.xmusicMarquee(enabled: Boolean = true): Modifier {
  if (!enabled || !LocalContentActive.current) return this
  val reducedMotion = PowerSaveMonitor.rememberPowerSaveMode()
  if (reducedMotion) return this
  return this
    .clipToBounds()
    .basicMarquee(
      iterations = Int.MAX_VALUE,
      animationMode = MarqueeAnimationMode.Immediately,
      repeatDelayMillis = 1800,
      initialDelayMillis = 1500,
      spacing = MarqueeSpacing(32.dp),
      velocity = 24.dp,
    )
}
