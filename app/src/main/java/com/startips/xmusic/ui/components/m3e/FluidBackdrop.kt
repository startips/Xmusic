package com.startips.xmusic.ui.components.m3e

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import com.startips.xmusic.ui.theme.LocalXmusicExtraColors
import com.startips.xmusic.ui.theme.XmusicColorEngine
import com.startips.xmusic.ui.view.FluidBgView

private val DARK_ALPHAS = floatArrayOf(0.38f, 0.31f, 0.26f, 0.22f)
private val LIGHT_ALPHAS = floatArrayOf(0.24f, 0.19f, 0.16f, 0.13f)

@Composable
fun FluidBackdrop(
  enabled: Boolean,
  playing: Boolean,
  modifier: Modifier = Modifier,
  audioReactive: Boolean = false,
  occluded: Boolean = false,
  coverPaletteColors: List<androidx.compose.ui.graphics.Color>? = null,
) {
  if (!enabled) return

  val scheme = MaterialTheme.colorScheme
  val extra = LocalXmusicExtraColors.current
  val baseColorArgb = scheme.background.toArgb()

  val orbColorsArgb = remember(scheme, extra.isDark, coverPaletteColors) {
    val surfaceColor = scheme.background
    val rawPalette = if (coverPaletteColors != null && coverPaletteColors.size >= 4) {
      coverPaletteColors.take(4)
    } else {
      listOf(
        scheme.primary,
        scheme.tertiary,
        scheme.secondary,
        XmusicColorEngine.shiftColor(scheme.primary, hueDeltaDeg = 38f, saturationFactor = 0.92f),
      )
    }
    val alphas = if (extra.isDark) DARK_ALPHAS else LIGHT_ALPHAS
    val tintRatio = if (extra.isDark) 0.78f else 0.50f
    IntArray(4) { idx ->
      val harmonized = lerp(surfaceColor, rawPalette[idx], tintRatio)
      harmonized.copy(alpha = alphas[idx]).toArgb()
    }
  }

  val shouldAnimate = playing && !occluded
  val latestShouldAnimate by rememberUpdatedState(shouldAnimate)
  val viewHolder = remember { arrayOfNulls<FluidBgView>(1) }

  LifecycleStartEffect(Unit) {
    viewHolder[0]?.setPlaying(latestShouldAnimate)
    onStopOrDispose {
      viewHolder[0]?.setPlaying(false)
    }
  }

  AndroidView(
    factory = { context ->
      FluidBgView(context).apply {
        setBaseColorValue(baseColorArgb)
        setOrbColors(orbColorsArgb)
        setAudioReactive(audioReactive && shouldAnimate)
        setPlaying(shouldAnimate)
        viewHolder[0] = this
      }
    },
    update = { view ->
      viewHolder[0] = view
      view.setBaseColorValue(baseColorArgb)
      view.setOrbColors(orbColorsArgb)
      view.setAudioReactive(audioReactive && shouldAnimate)
      view.setPlaying(shouldAnimate)
    },
    modifier = modifier,
  )
}
