package com.startips.xmusic.ui.theme

import android.app.Activity
import android.os.Build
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
import androidx.core.view.WindowCompat
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.LocaleManager
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.data.storage.ThemeMode
import com.startips.xmusic.ui.splash.SplashThemeStore

val LocalShowAlbumName = staticCompositionLocalOf { false }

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

  LaunchedEffect(isDark, view) {
    val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
    val controller = WindowCompat.getInsetsController(window, view)
    controller.isAppearanceLightStatusBars = !isDark
    controller.isAppearanceLightNavigationBars = !isDark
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
    baseConfig.orientation,
    baseConfig.screenWidthDp,
    baseConfig.screenHeightDp,
    baseConfig.uiMode,
    baseConfig.fontScale,
  ) {
    LocaleManager.createLocalizedContext(context, settings.langId)
  }
  val effectiveDensity = remember(baseConfig.smallestScreenWidthDp, baseConfig.screenWidthDp, baseConfig.screenHeightDp, baseDensity.density, baseDensity.fontScale) {
    val smallestWidth = baseConfig.smallestScreenWidthDp.takeIf { it > 0 } ?: minOf(baseConfig.screenWidthDp, baseConfig.screenHeightDp)
    val boost = computeAdaptiveFontBoost(smallestWidth, baseDensity.fontScale)
    Density(baseDensity.density, baseDensity.fontScale * boost)
  }

  CompositionLocalProvider(
    LocalContext provides localizedContext,
    LocalConfiguration provides localizedConfig,
    LocalDensity provides effectiveDensity,
    LocalShowAlbumName provides settings.showAlbumName,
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
