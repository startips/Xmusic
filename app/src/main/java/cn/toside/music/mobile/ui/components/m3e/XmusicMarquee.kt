package cn.toside.music.mobile.ui.components.m3e

import androidx.compose.foundation.MarqueeAnimationMode
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.basicMarquee
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.toside.music.mobile.utils.PowerSaveMonitor

/**
 * Applies a gentle leftward marquee scroll only when content overflows its bounds
 * and power-save / reduced-motion mode is off.
 */
@Composable
fun Modifier.xmusicMarquee(enabled: Boolean = true): Modifier {
  if (!enabled) return this
  val reducedMotion = PowerSaveMonitor.isPowerSaveMode(LocalContext.current)
  if (reducedMotion) return this
  return this.basicMarquee(
    iterations = Int.MAX_VALUE,
    animationMode = MarqueeAnimationMode.Immediately,
    repeatDelayMillis = 1800,
    initialDelayMillis = 1500,
    spacing = MarqueeSpacing(32.dp),
    velocity = 24.dp,
  )
}
