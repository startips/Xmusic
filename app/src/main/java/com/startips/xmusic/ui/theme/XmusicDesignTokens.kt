package com.startips.xmusic.ui.theme

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.startips.xmusic.core.util.HapticType

object XmusicSpacing {
  val xxs: Dp = 4.dp
  val xs: Dp = 8.dp
  val sm: Dp = 12.dp
  val md: Dp = 16.dp
  val lg: Dp = 20.dp
  val xl: Dp = 24.dp
  val xxl: Dp = 32.dp
}

object HomeHeaderMetrics {
  val HorizontalPadding: Dp = XmusicSpacing.md // 16.dp
  val PrimaryRowHeight: Dp = 40.dp
  val SecondaryRowHeight: Dp = 34.dp
  val ChipHeight: Dp = 34.dp
  val RowGap: Dp = XmusicSpacing.xs // 8.dp
  val HeaderBottomGap: Dp = XmusicSpacing.xs // 8.dp

  const val TAB_ENTER_MS: Int = 260
  const val TAB_EXIT_MS: Int = 180
  const val TAB_FADE_IN_MS: Int = 200
  const val TAB_FADE_DELAY_MS: Int = 40
  const val TAB_FADE_OUT_MS: Int = 130
  const val TAB_ENTER_OFFSET_FRACTION: Float = 0.08f
  const val TAB_EXIT_OFFSET_FRACTION: Float = 0.06f
  const val TAB_VERTICAL_ENTER_FRACTION: Float = 0.05f
  const val TAB_VERTICAL_EXIT_FRACTION: Float = 0.04f
  const val TAB_ENTER_SCALE: Float = 0.985f
}

object XmusicRadius {
  val normal: Dp = 4.dp
  val xs: Dp = 8.dp
  val sm: Dp = 12.dp
  val md: Dp = 16.dp
  val lg: Dp = 20.dp
  val xl: Dp = 28.dp
  val full: Dp = 9999.dp
}

/**
 * Material 3 Expressive spring physics matching DESIGN.md (`M3Motion`).
 * In Compose, `dampingRatio = damping / (2 * sqrt(stiffness * mass))` approximates
 * RN Animated spring damping/stiffness/mass behavior natively on the UI thread.
 */
object XmusicMotion {
  /** Tap-to-open delay for sheets: the bounce keeps playing while the sheet rises over it. */
  const val SHEET_OPEN_DELAY_MS: Long = 40L

  /** Accent cross-fade on track change, applied only to a few draw-phase colors. */
  const val TRACK_COLOR_MS: Int = 520

  fun <T> spatialFast(): SpringSpec<T> = spring(
    dampingRatio = 0.58f,
    stiffness = 329f,
  )

  fun <T> spatialDefault(): SpringSpec<T> = spring(
    dampingRatio = 0.69f,
    stiffness = 210f,
  )

  fun <T> expressiveBounce(): SpringSpec<T> = spring(
    dampingRatio = 0.42f,
    stiffness = 410f,
  )

  fun <T> shapeMorph(): SpringSpec<T> = spring(
    dampingRatio = 0.56f,
    stiffness = 362f,
  )

  fun <T> pressSpring(): SpringSpec<T> = spring(
    dampingRatio = 0.45f,
    stiffness = 472f,
  )

  fun <T> jellyLead(): SpringSpec<T> = spring(
    dampingRatio = 0.54f,
    stiffness = 540f,
  )

  fun <T> jellyTrail(): SpringSpec<T> = spring(
    dampingRatio = 0.62f,
    stiffness = 320f,
  )

  fun <T> jellySettle(): SpringSpec<T> = spring(
    dampingRatio = 0.50f,
    stiffness = 430f,
  )

  fun <T> spatialSmooth(): SpringSpec<T> = spring(
    dampingRatio = 0.78f,
    stiffness = 360f,
  )

  /** Gentle lyric line focus / re-centering glide. */
  fun <T> lyricFocus(): SpringSpec<T> = spring(
    dampingRatio = 0.80f,
    stiffness = 170f,
  )

  fun <T> dialogPop(): SpringSpec<T> = spring(
    dampingRatio = 0.64f,
    stiffness = 480f,
  )
}

/**
 * Bottom overlay clearance provided by the floating player bar & floating bottom nav dock
 * so scrollable home screens keep their last items cleanly visible above the floating chrome.
 */
val LocalHomeBottomInset = staticCompositionLocalOf<Dp> { 0.dp }

fun interface XmusicHapticsDispatcher {
  fun perform(type: HapticType)
}

val LocalXmusicHaptics = staticCompositionLocalOf {
  XmusicHapticsDispatcher {}
}

val LocalXmusicExtraColors = compositionLocalOf {
  XmusicExtraColors(
    isDark = false,
    seedColor = XmusicThemeSeeds.DEFAULT_SEED_COLOR,
    scrim = Color.Black.copy(alpha = 0.36f),
    badgePrimary = XmusicThemeSeeds.DEFAULT_SEED_COLOR,
    badgeSecondary = XmusicThemeSeeds.DEFAULT_SEED_COLOR,
    badgeTertiary = XmusicThemeSeeds.DEFAULT_SEED_COLOR,
    updateDot = Color(0xFFE53935),
  )
}
