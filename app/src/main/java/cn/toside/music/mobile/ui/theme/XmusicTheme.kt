package cn.toside.music.mobile.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import cn.toside.music.mobile.core.AppGraph
import cn.toside.music.mobile.data.storage.AppSettings
import cn.toside.music.mobile.data.storage.ThemeMode
import cn.toside.music.mobile.splash.SplashThemeStore

private val XmusicTypography = Typography(
  headlineMedium = TextStyle(
    fontSize = 21.sp,
    fontWeight = FontWeight.Bold,
    lineHeight = 28.sp,
  ),
  headlineSmall = TextStyle(
    fontSize = 20.sp,
    fontWeight = FontWeight.Bold,
    lineHeight = 26.sp,
  ),
  titleMedium = TextStyle(
    fontSize = 16.sp,
    fontWeight = FontWeight.SemiBold,
    lineHeight = 22.sp,
  ),
  bodyLarge = TextStyle(
    fontSize = 15.sp,
    fontWeight = FontWeight.Normal,
    lineHeight = 21.sp,
  ),
  bodyMedium = TextStyle(
    fontSize = 14.sp,
    fontWeight = FontWeight.Normal,
    lineHeight = 20.sp,
  ),
  bodySmall = TextStyle(
    fontSize = 12.sp,
    fontWeight = FontWeight.Normal,
    lineHeight = 16.sp,
  ),
  labelLarge = TextStyle(
    fontSize = 14.sp,
    fontWeight = FontWeight.SemiBold,
    lineHeight = 18.sp,
  ),
  labelMedium = TextStyle(
    fontSize = 12.sp,
    fontWeight = FontWeight.SemiBold,
    lineHeight = 16.sp,
  ),
  labelSmall = TextStyle(
    fontSize = 11.sp,
    fontWeight = FontWeight.Medium,
    lineHeight = 14.sp,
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
    LocalXmusicExtraColors provides palette.extra,
    LocalXmusicHaptics provides hapticsDispatcher,
  ) {
    MaterialTheme(
      colorScheme = palette.colorScheme,
      typography = XmusicTypography,
      content = content,
    )
  }
}
