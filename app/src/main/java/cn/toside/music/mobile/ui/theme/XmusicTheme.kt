package cn.toside.music.mobile.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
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
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.core.LocaleManager
import cn.toside.music.mobile.data.storage.AppSettings
import cn.toside.music.mobile.data.storage.ThemeMode
import cn.toside.music.mobile.splash.SplashThemeStore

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

  val baseSeed = remember(settings.themeSeedId, settings.customSeedColor) {
    if (!settings.customSeedColor.isNullOrBlank()) {
      XmusicColorEngine.parseColor(settings.customSeedColor)
    } else {
      XmusicThemeSeeds.findById(settings.themeSeedId).seed
    }
  }
  val effectiveSeed = if (settings.dynamicCoverColor && coverSeedColor != null) coverSeedColor else baseSeed
  val palette = remember(effectiveSeed, isDark) {
    XmusicColorEngine.buildPalette(effectiveSeed, isDark)
  }

  val context = LocalContext.current
  val view = LocalView.current

  LaunchedEffect(settings.themeMode, baseSeed) {
    SplashThemeStore.save(
      context,
      XmusicColorEngine.toSplashThemeSnapshot(settings.themeMode.settingValue, baseSeed),
    )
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
      typography = XmusicTypography,
    ) {
      CompositionLocalProvider(LocalTextStyle provides XmusicTypography.bodyLarge, content = content)
    }
  }
}
