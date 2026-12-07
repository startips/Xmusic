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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.storage.AppSettings
import cn.toside.music.mobile.data.storage.ThemeMode
import cn.toside.music.mobile.splash.SplashThemeStore

val LocalShowAlbumName = staticCompositionLocalOf { false }

private val XmusicPlatformTextStyle = PlatformTextStyle(includeFontPadding = false)
private val XmusicLineHeightStyle = LineHeightStyle(
  alignment = LineHeightStyle.Alignment.Center,
  trim = LineHeightStyle.Trim.None,
)

private val XmusicTypography = Typography(
  headlineMedium = TextStyle(
    fontSize = 22.sp,
    fontWeight = FontWeight.Bold,
    lineHeight = 28.sp,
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
    fontSize = 18.sp,
    fontWeight = FontWeight.SemiBold,
    lineHeight = 24.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  titleMedium = TextStyle(
    fontSize = 15.sp,
    fontWeight = FontWeight.Medium,
    lineHeight = 20.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  titleSmall = TextStyle(
    fontSize = 14.sp,
    fontWeight = FontWeight.SemiBold,
    lineHeight = 19.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  bodyLarge = TextStyle(
    fontSize = 14.5.sp,
    fontWeight = FontWeight.Normal,
    lineHeight = 20.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  bodyMedium = TextStyle(
    fontSize = 13.sp,
    fontWeight = FontWeight.Normal,
    lineHeight = 18.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  bodySmall = TextStyle(
    fontSize = 12.5.sp,
    fontWeight = FontWeight.Normal,
    lineHeight = 17.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  labelLarge = TextStyle(
    fontSize = 13.sp,
    fontWeight = FontWeight.Normal,
    lineHeight = 18.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  labelMedium = TextStyle(
    fontSize = 11.5.sp,
    fontWeight = FontWeight.Normal,
    lineHeight = 15.sp,
    letterSpacing = 0.sp,
    platformStyle = XmusicPlatformTextStyle,
    lineHeightStyle = XmusicLineHeightStyle,
  ),
  labelSmall = TextStyle(
    fontSize = 10.sp,
    fontWeight = FontWeight.Medium,
    lineHeight = 13.sp,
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

  CompositionLocalProvider(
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
