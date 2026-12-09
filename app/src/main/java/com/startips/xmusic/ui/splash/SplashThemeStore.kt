package com.startips.xmusic.ui.splash

import android.content.Context
import android.content.res.Configuration

data class SplashPalette(
  val isDark: Boolean,
  val isCustomSeed: Boolean,
  val backgroundColor: Int,
  val primaryColor: Int,
  val primaryContainerColor: Int,
  val secondaryColor: Int,
  val tertiaryColor: Int,
  val onSurfaceColor: Int,
)

data class SplashThemeSnapshot(
  val themeMode: String,
  val isCustomSeed: Boolean,
  val primaryLight: Int,
  val primaryDark: Int,
  val primaryContainerLight: Int = 0xFFD9EFE3.toInt(),
  val primaryContainerDark: Int = 0xFF1F382B.toInt(),
  val secondaryLight: Int,
  val secondaryDark: Int,
  val tertiaryLight: Int,
  val tertiaryDark: Int,
  val backgroundLight: Int,
  val backgroundDark: Int,
  val onSurfaceLight: Int,
  val onSurfaceDark: Int,
)

/**
 * Persists lightweight theme color & mode snapshots so the native cold-start splash
 * renders with the user's active theme immediately before the first Compose frame.
 */
object SplashThemeStore {
  private const val PREFS_NAME = "xmusic_splash_theme"

  private const val DEFAULT_BG_LIGHT = 0xFFF7FBF8.toInt()
  private const val DEFAULT_PRIMARY_LIGHT = 0xFF29CA87.toInt()
  private const val DEFAULT_PRIMARY_CONTAINER_LIGHT = 0xFFD9EFE3.toInt()
  private const val DEFAULT_SECONDARY_LIGHT = 0xFF0B7665.toInt()
  private const val DEFAULT_TERTIARY_LIGHT = 0xFF1E7E8C.toInt()
  private const val DEFAULT_ON_SURFACE_LIGHT = 0xFF171D1A.toInt()

  private const val DEFAULT_BG_DARK = 0xFF101412.toInt()
  private const val DEFAULT_PRIMARY_DARK = 0xFF4DAF7C.toInt()
  private const val DEFAULT_PRIMARY_CONTAINER_DARK = 0xFF1F382B.toInt()
  private const val DEFAULT_SECONDARY_DARK = 0xFF2B7A68.toInt()
  private const val DEFAULT_TERTIARY_DARK = 0xFF4AA5B5.toInt()
  private const val DEFAULT_ON_SURFACE_DARK = 0xFFE1E8E4.toInt()

  fun save(context: Context, snapshot: SplashThemeSnapshot) {
    val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    prefs.edit()
      .putString("themeMode", snapshot.themeMode)
      .putBoolean("isCustomSeed", snapshot.isCustomSeed)
      .putInt("primaryLight", snapshot.primaryLight)
      .putInt("primaryDark", snapshot.primaryDark)
      .putInt("primaryContainerLight", snapshot.primaryContainerLight)
      .putInt("primaryContainerDark", snapshot.primaryContainerDark)
      .putInt("secondaryLight", snapshot.secondaryLight)
      .putInt("secondaryDark", snapshot.secondaryDark)
      .putInt("tertiaryLight", snapshot.tertiaryLight)
      .putInt("tertiaryDark", snapshot.tertiaryDark)
      .putInt("backgroundLight", snapshot.backgroundLight)
      .putInt("backgroundDark", snapshot.backgroundDark)
      .putInt("onSurfaceLight", snapshot.onSurfaceLight)
      .putInt("onSurfaceDark", snapshot.onSurfaceDark)
      .apply()
  }

  fun resolve(context: Context): SplashPalette {
    val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val themeMode = prefs.getString("themeMode", "system") ?: "system"
    val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
      Configuration.UI_MODE_NIGHT_YES
    val isDark = when (themeMode) {
      "dark" -> true
      "light" -> false
      else -> systemDark
    }
    val isCustomSeed = prefs.getBoolean("isCustomSeed", false)

    return if (isDark) {
      SplashPalette(
        isDark = true,
        isCustomSeed = isCustomSeed,
        backgroundColor = prefs.getInt("backgroundDark", DEFAULT_BG_DARK),
        primaryColor = prefs.getInt("primaryDark", DEFAULT_PRIMARY_DARK),
        primaryContainerColor = prefs.getInt("primaryContainerDark", DEFAULT_PRIMARY_CONTAINER_DARK),
        secondaryColor = prefs.getInt("secondaryDark", DEFAULT_SECONDARY_DARK),
        tertiaryColor = prefs.getInt("tertiaryDark", DEFAULT_TERTIARY_DARK),
        onSurfaceColor = prefs.getInt("onSurfaceDark", DEFAULT_ON_SURFACE_DARK),
      )
    } else {
      SplashPalette(
        isDark = false,
        isCustomSeed = isCustomSeed,
        backgroundColor = prefs.getInt("backgroundLight", DEFAULT_BG_LIGHT),
        primaryColor = prefs.getInt("primaryLight", DEFAULT_PRIMARY_LIGHT),
        primaryContainerColor = prefs.getInt("primaryContainerLight", DEFAULT_PRIMARY_CONTAINER_LIGHT),
        secondaryColor = prefs.getInt("secondaryLight", DEFAULT_SECONDARY_LIGHT),
        tertiaryColor = prefs.getInt("tertiaryLight", DEFAULT_TERTIARY_LIGHT),
        onSurfaceColor = prefs.getInt("onSurfaceLight", DEFAULT_ON_SURFACE_LIGHT),
      )
    }
  }
}
