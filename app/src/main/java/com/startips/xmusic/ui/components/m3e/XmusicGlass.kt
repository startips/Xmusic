package com.startips.xmusic.ui.components.m3e

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.ui.theme.LocalXmusicExtraColors
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import java.util.Locale

/**
 * Shared backdrop source for top-level floating chrome (BottomNavBar, FloatingPlayerBar,
 * FloatingNavRail, XmusicSnackbarHost). Never apply hazeEffect with this state on a child
 * inside the matching hazeSource subtree.
 */
val LocalXmusicHazeState = compositionLocalOf<HazeState?> { null }

/**
 * Unified frosted-glass ("matte translucent") material tokens for Xmusic.
 *
 * Designed for Apple-like frosted depth without sacrificing readability:
 * - Floating chrome uses real GPU RenderEffect backdrop blur via Haze (API 31+) with soft
 *   diffuse elevation shadows and zero hard outline borders.
 * - Content cards & chips over FluidBackdrop use matching translucent mist tints so ambient
 *   fluid light softly illuminates the entire interface at 120Hz.
 * - Bottom sheets & dialogs combine native cross-window blur (API 31+) with creamy frosted
 *   surfaces and translucent segmented card groups.
 */
object XmusicGlass {
  val DefaultBlurRadius: Dp = 20.dp
  val SubtleBlurRadius: Dp = 15.dp
  const val DefaultNoiseFactor: Float = 0f
  const val DefaultInputScale: Float = 0.35f

  internal fun isSoftwareRenderedDevice(
    hardware: String = Build.HARDWARE,
    brand: String = Build.BRAND,
    fingerprint: String = Build.FINGERPRINT,
  ): Boolean {
    val hw = hardware.lowercase(Locale.ROOT)
    val br = brand.lowercase(Locale.ROOT)
    val fp = fingerprint.lowercase(Locale.ROOT)
    return hw.contains("redroid") ||
      hw.contains("ranchu") ||
      hw.contains("goldfish") ||
      br.contains("redroid") ||
      fp.contains("generic")
  }

  fun supportsRealtimeBlur(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    if (am?.isLowRamDevice == true) return false
    return !isSoftwareRenderedDevice()
  }

  @Composable
  fun isRealtimeBlurEnabled(): Boolean {
    val context = LocalContext.current
    val supported = remember(context) { supportsRealtimeBlur(context) }
    return supported && !PowerSaveMonitor.isPowerSaveMode(context)
  }

  /** Soft diffuse shadow tint so floating frosted pills cast a natural halo without harsh edges. */
  @Composable
  fun diffuseShadowColor(): Color {
    val isDark = LocalXmusicExtraColors.current.isDark
    return Color.Black.copy(alpha = if (isDark) 0.42f else 0.16f)
  }

  /** Primary floating nav dock / rail frosted tint (rich matte opacity for crisp legibility). */
  @Composable
  fun navDockTint(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalXmusicExtraColors.current.isDark
    return scheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.86f else 0.88f)
  }

  @Composable
  fun navDockFallback(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalXmusicExtraColors.current.isDark
    return scheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.93f else 0.94f)
  }

  /** Floating mini-player bar frosted tint (slightly denser than nav dock for crisp track info). */
  @Composable
  fun playerBarTint(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalXmusicExtraColors.current.isDark
    return scheme.surfaceContainerHighest.copy(alpha = if (isDark) 0.88f else 0.90f)
  }

  @Composable
  fun playerBarFallback(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalXmusicExtraColors.current.isDark
    return scheme.surfaceContainerHighest.copy(alpha = if (isDark) 0.94f else 0.95f)
  }

  /** Active jelly pill lens inside the frosted nav dock / rail. */
  @Composable
  fun navActivePill(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalXmusicExtraColors.current.isDark
    return scheme.secondaryContainer.copy(alpha = if (isDark) 0.92f else 0.95f)
  }

  /** Translucent mist surface for content cards over FluidBackdrop. */
  @Composable
  fun cardContainer(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalXmusicExtraColors.current.isDark
    return scheme.surfaceContainer.copy(alpha = if (isDark) 0.74f else 0.80f)
  }

  @Composable
  fun cardContainerHigh(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalXmusicExtraColors.current.isDark
    return scheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.76f else 0.82f)
  }

  @Composable
  fun cardContainerHighest(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalXmusicExtraColors.current.isDark
    return scheme.surfaceContainerHighest.copy(alpha = if (isDark) 0.80f else 0.85f)
  }

  @Composable
  fun chipContainer(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalXmusicExtraColors.current.isDark
    return scheme.surfaceContainer.copy(alpha = if (isDark) 0.72f else 0.78f)
  }

  @Composable
  fun pillTrack(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalXmusicExtraColors.current.isDark
    return scheme.surfaceContainerHigh.copy(alpha = if (isDark) 0.72f else 0.78f)
  }

  /** Bottom sheet & dialog frosted containers (higher opacity for long-form reading clarity). */
  @Composable
  fun sheetContainer(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalXmusicExtraColors.current.isDark
    val realtime = isRealtimeBlurEnabled()
    val alpha = when {
      realtime && isDark -> 0.90f
      realtime -> 0.93f
      isDark -> 0.96f
      else -> 0.98f
    }
    return scheme.surfaceContainerLow.copy(alpha = alpha)
  }

  @Composable
  fun dialogContainer(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalXmusicExtraColors.current.isDark
    val realtime = isRealtimeBlurEnabled()
    val alpha = when {
      realtime && isDark -> 0.91f
      realtime -> 0.94f
      isDark -> 0.96f
      else -> 0.98f
    }
    return scheme.surfaceContainerHigh.copy(alpha = alpha)
  }

  /**
   * Segmented cards inside frosted sheets: luminous white-frosted cards over tinted sheet
   * in Light mode (iOS/M3E clarity), elevated frosted mist in Dark mode.
   */
  @Composable
  fun sheetCard(): Color {
    val scheme = MaterialTheme.colorScheme
    val isDark = LocalXmusicExtraColors.current.isDark
    return if (isDark) {
      scheme.surfaceContainerHigh.copy(alpha = 0.78f)
    } else {
      scheme.surfaceContainerLowest.copy(alpha = 0.88f)
    }
  }

  @Composable
  fun sheetScrim(): Color {
    val isDark = LocalXmusicExtraColors.current.isDark
    return Color.Black.copy(alpha = if (isDark) 0.42f else 0.26f)
  }
}

/**
 * Borderless frosted glass floating container with real GPU backdrop blur (via Haze on API 31+),
 * soft diffuse elevation shadow, and automatic matte-translucent fallback on older Android
 * versions, low-RAM/software-rendered devices, or power-save mode.
 */
@OptIn(ExperimentalHazeApi::class)
@Composable
fun XmusicFrostedSurface(
  shape: Shape,
  tintColor: Color,
  fallbackColor: Color,
  modifier: Modifier = Modifier,
  hazeState: HazeState? = LocalXmusicHazeState.current,
  blurRadius: Dp = XmusicGlass.DefaultBlurRadius,
  noiseFactor: Float = XmusicGlass.DefaultNoiseFactor,
  shadowElevation: Dp = 5.dp,
  contentAlignment: Alignment = Alignment.TopStart,
  content: @Composable BoxScope.() -> Unit,
) {
  val scheme = MaterialTheme.colorScheme
  val isDark = LocalXmusicExtraColors.current.isDark
  val useBlur = hazeState != null && XmusicGlass.isRealtimeBlurEnabled()
  val shadowColor = XmusicGlass.diffuseShadowColor()
  val hazeStyle = remember(scheme.surfaceContainer, tintColor, blurRadius, noiseFactor) {
    HazeStyle(
      backgroundColor = Color.Transparent,
      tint = HazeTint(tintColor),
      blurRadius = blurRadius,
      noiseFactor = noiseFactor,
    )
  }
  val glassSheenBrush = remember(isDark) {
    val topSheen = if (isDark) Color.White.copy(alpha = 0.055f) else Color.White.copy(alpha = 0.24f)
    val bottomTint = if (isDark) Color.Black.copy(alpha = 0.04f) else Color.Transparent
    Brush.verticalGradient(0f to topSheen, 0.55f to Color.Transparent, 1f to bottomTint)
  }

  Box(
    modifier = modifier
      .then(
        if (shadowElevation > 0.dp) {
          Modifier.shadow(
            elevation = shadowElevation,
            shape = shape,
            clip = false,
            ambientColor = shadowColor,
            spotColor = shadowColor,
          )
        } else {
          Modifier
        },
      )
      .clip(shape)
      .then(
        if (useBlur) {
          Modifier.hazeEffect(state = hazeState, style = hazeStyle) {
            blurEnabled = true
            inputScale = HazeInputScale.Fixed(XmusicGlass.DefaultInputScale)
            fallbackTint = HazeTint(fallbackColor)
          }
        } else {
          Modifier.background(fallbackColor)
        },
      )
      .background(glassSheenBrush),
    contentAlignment = contentAlignment,
    content = content,
  )
}
