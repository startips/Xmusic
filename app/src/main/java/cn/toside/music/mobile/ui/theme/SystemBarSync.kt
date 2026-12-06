package cn.toside.music.mobile.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/**
 * Keeps ModalBottomSheet / Dialog system bar icon contrast aligned with the active light/dark theme.
 */
@Composable
fun SyncDialogSystemBars() {
  val view = LocalView.current
  val isDark = LocalXmusicExtraColors.current.isDark
  LaunchedEffect(view, isDark) {
    val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
    val controller = WindowCompat.getInsetsController(window, view)
    controller.isAppearanceLightStatusBars = !isDark
    controller.isAppearanceLightNavigationBars = !isDark
  }
}
