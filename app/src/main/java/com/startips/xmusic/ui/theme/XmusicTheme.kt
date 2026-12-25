package com.startips.xmusic.ui.theme

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.startips.xmusic.MainActivity
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.LocaleManager
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.storage.ThemeMode
import com.startips.xmusic.ui.splash.SplashThemeStore

val LocalShowAlbumName = staticCompositionLocalOf { false }
val LocalCarMode = staticCompositionLocalOf { false }
/**
 * Unscaled system [Density] captured before Car Mode / adaptive boosts.
 * Used by modal Dialog hosts (e.g., [com.startips.xmusic.ui.components.m3e.XmusicBottomSheet])
 * so Material 3's `remember(view, density)` dialog window is never torn down and recreated
 * when toggling Car Mode or adjusting Car UI scale live.
 */
val LocalBaseDensity = staticCompositionLocalOf<Density?> { null }

/**
 * Optical secondary weight (450): visibly fuller than wispy MiSans 400 on HyperOS,
 * while maintaining clear visual hierarchy beneath 500 Medium primary titles.
 */
val XmusicSecondaryWeight = FontWeight(450)

internal fun computeAdaptiveFontBoost(smallestWidthDp: Int, systemFontScale: Float): Float {
  if (systemFontScale > 1.15f || smallestWidthDp <= 380) return 1.0f
  val ratio = ((smallestWidthDp - 380f) / 50f).coerceIn(0f, 1f)
  return 1.0f + ratio * 0.05f
}

internal fun computeCarDisplayScale(carMode: Boolean, scalePercent: Int): Float {
  if (!carMode) return 1.0f
  return scalePercent.coerceIn(
    SettingsRepository.CAR_UI_SCALE_MIN_PERCENT,
    SettingsRepository.CAR_UI_SCALE_MAX_PERCENT,
  ) / 100f
}

internal fun resolveHorizontalLayout(
  maxWidthDp: Float,
  maxHeightDp: Float,
  carMode: Boolean,
): Boolean {
  if (maxHeightDp <= 0f) return false
  val aspect = maxWidthDp / maxHeightDp
  return if (carMode) {
    maxWidthDp >= 420f && aspect > 1.05f
  } else {
    maxWidthDp >= 600f && aspect > 1.15f
  }
}

private val XmusicPlatformTextStyle = PlatformTextStyle(includeFontPadding = false)
private val XmusicLineHeightStyle = LineHeightStyle(
  alignment = LineHeightStyle.Alignment.Center,
  trim = LineHeightStyle.Trim.None,
)

private val XmusicShapes = Shapes(
  extraSmall = RoundedCornerShape(XmusicRadius.xs),
  small = RoundedCornerShape(XmusicRadius.sm),
  medium = RoundedCornerShape(XmusicRadius.md),
  large = RoundedCornerShape(XmusicRadius.lg),
  extraLarge = RoundedCornerShape(XmusicRadius.xl),
)

private val XmusicTypography = Typography(
  headlineMedium = TextStyle(
    fontSize = 23.sp,
    fontWeight = FontWeight.Bold,
    lineHeight = 29.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  headlineSmall = TextStyle(
    fontSize = 20.sp,
    fontWeight = FontWeight.Bold,
    lineHeight = 26.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  titleLarge = TextStyle(
    fontSize = 18.5.sp,
    fontWeight = FontWeight.Bold,
    lineHeight = 25.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  titleMedium = TextStyle(
    fontSize = 16.sp,
    fontWeight = FontWeight.Medium,
    lineHeight = 22.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  titleSmall = TextStyle(
    fontSize = 15.sp,
    fontWeight = FontWeight.SemiBold,
    lineHeight = 20.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  bodyLarge = TextStyle(
    fontSize = 15.5.sp,
    fontWeight = FontWeight.Medium,
    lineHeight = 21.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  bodyMedium = TextStyle(
    fontSize = 14.sp,
    fontWeight = FontWeight.Medium,
    lineHeight = 19.5.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  bodySmall = TextStyle(
    fontSize = 13.sp,
    fontWeight = XmusicSecondaryWeight,
    lineHeight = 18.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  labelLarge = TextStyle(
    fontSize = 14.sp,
    fontWeight = FontWeight.Medium,
    lineHeight = 19.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  labelMedium = TextStyle(
    fontSize = 12.5.sp,
    fontWeight = FontWeight.Medium,
    lineHeight = 16.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  labelSmall = TextStyle(
    fontSize = 10.5.sp,
    fontWeight = FontWeight.SemiBold,
    lineHeight = 14.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
)

@Composable
fun XmusicTheme(
  settings: AppSettings,
  coverSeedColor: Color? = null,
  content: @Composable () -> Unit,
) {
  val systemDark = isSystemInDarkTheme()
  val isDark = when (settings.themeMode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> systemDark
  }

  val context = LocalContext.current
  val view = LocalView.current

  val useSystemDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
    settings.themeSeedId == XmusicThemeSeeds.DYNAMIC_SEED_ID &&
    settings.customSeedColor.isNullOrBlank()

  val baseSeed = remember(settings.themeSeedId, settings.customSeedColor) {
    if (!settings.customSeedColor.isNullOrBlank()) {
      XmusicColorEngine.parseColor(settings.customSeedColor)
    } else {
      XmusicThemeSeeds.findById(settings.themeSeedId).seed
    }
  }
  val hasCoverOverride = settings.dynamicCoverColor && coverSeedColor != null
  val effectiveSeed = if (hasCoverOverride) coverSeedColor!! else baseSeed
  val palette = remember(useSystemDynamic, hasCoverOverride, effectiveSeed, isDark, context) {
    if (useSystemDynamic && !hasCoverOverride && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      val dynScheme = if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
      XmusicPalette(
        colorScheme = dynScheme,
        extra = XmusicColorEngine.buildExtraFromScheme(dynScheme, isDark, dynScheme.primary),
      )
    } else {
      XmusicColorEngine.buildPalette(effectiveSeed, isDark)
    }
  }

  LaunchedEffect(settings.themeMode, baseSeed, useSystemDynamic) {
    val snapshot = if (useSystemDynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      XmusicColorEngine.toSplashThemeSnapshotFromSchemes(
        themeMode = settings.themeMode.settingValue,
        isCustomSeed = true,
        light = dynamicLightColorScheme(context),
        dark = dynamicDarkColorScheme(context),
      )
    } else {
      XmusicColorEngine.toSplashThemeSnapshot(settings.themeMode.settingValue, baseSeed)
    }
    SplashThemeStore.save(context, snapshot)
  }

  DisposableEffect(isDark, view) {
    val activity = view.context.findActivity()
    if (activity is MainActivity) {
      activity.updateSystemBarAppearance(isDark)
    } else {
      activity?.window?.let { applyWindowSystemBarAppearance(it, isDark) }
    }
    onDispose {}
  }

  val keepScreenOn = settings.carMode && settings.carKeepScreenOn
  DisposableEffect(keepScreenOn, view) {
    val window = view.context.findActivity()?.window
    if (window != null && keepScreenOn) {
      window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
      window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    onDispose {
      if (keepScreenOn) {
        window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      }
    }
  }

  val hapticsDispatcher = remember(settings.enableHaptics, view) {
    XmusicHapticsDispatcher { hapticType ->
      if (settings.enableHaptics) {
        AppGraph.systemUiHelper.performHaptic(view, hapticType)
      }
    }
  }

  val baseConfig = LocalConfiguration.current
  val baseDensity = LocalDensity.current
  val (localizedContext, localizedConfig) = remember(
    context,
    settings.langId,
    baseConfig.locales.toLanguageTags(),
    baseConfig.layoutDirection,
    baseConfig.orientation,
    baseConfig.screenWidthDp,
    baseConfig.screenHeightDp,
    baseConfig.uiMode,
    baseConfig.fontScale,
  ) {
    LocaleManager.createLocalizedContext(context, settings.langId)
  }
  val carScale = remember(settings.carMode, settings.carUiScalePercent) {
    computeCarDisplayScale(settings.carMode, settings.carUiScalePercent)
  }
  val effectiveDensity = remember(
    baseConfig.smallestScreenWidthDp,
    baseConfig.screenWidthDp,
    baseConfig.screenHeightDp,
    baseDensity.density,
    baseDensity.fontScale,
    settings.carMode,
    carScale,
  ) {
    val smallestWidth = baseConfig.smallestScreenWidthDp.takeIf { it > 0 } ?: minOf(baseConfig.screenWidthDp, baseConfig.screenHeightDp)
    val boost = if (settings.carMode) 1.0f else computeAdaptiveFontBoost(smallestWidth, baseDensity.fontScale)
    Density(baseDensity.density * carScale, baseDensity.fontScale * boost)
  }

  CompositionLocalProvider(
    LocalContext provides localizedContext,
    LocalConfiguration provides localizedConfig,
    LocalBaseDensity provides baseDensity,
    LocalDensity provides effectiveDensity,
    LocalShowAlbumName provides settings.showAlbumName,
    LocalCarMode provides settings.carMode,
    LocalXmusicExtraColors provides palette.extra,
    LocalXmusicHaptics provides hapticsDispatcher,
  ) {
    MaterialTheme(
      colorScheme = palette.colorScheme,
      shapes = XmusicShapes,
      typography = XmusicTypography,
    ) {
      CompositionLocalProvider(LocalTextStyle provides XmusicTypography.bodyLarge, content = content)
    }
  }
}
