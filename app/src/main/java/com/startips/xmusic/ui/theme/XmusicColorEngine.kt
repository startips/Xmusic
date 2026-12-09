package com.startips.xmusic.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.startips.xmusic.ui.splash.SplashThemeSnapshot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

@Immutable
data class XmusicExtraColors(
  val isDark: Boolean,
  val seedColor: Color,
  val scrim: Color,
  val badgePrimary: Color,
  val badgeSecondary: Color,
  val badgeTertiary: Color,
  val updateDot: Color,
)

@Immutable
data class XmusicPalette(
  val colorScheme: ColorScheme,
  val extra: XmusicExtraColors,
)

/**
 * Direct Kotlin port of Xmusic's Material 3 Expressive tonal color generator (`src/theme/m3.ts`).
 * Generates a balanced, WCAG AA–conscious ColorScheme from a single seed color and avoids
 * pure `#000000` backgrounds in dark mode.
 */
object XmusicColorEngine {
  private data class Rgb(val r: Float, val g: Float, val b: Float)
  private data class Hsl(val h: Float, val s: Float, val l: Float)

  private val RGB_REGEX = Regex("""rgba?\(\s*([\d.]+)\s*,\s*([\d.]+)\s*,\s*([\d.]+)""", RegexOption.IGNORE_CASE)

  fun parseColor(colorStr: String?, fallback: Color = XmusicThemeSeeds.DEFAULT_SEED_COLOR): Color {
    val trimmed = colorStr?.trim().orEmpty()
    if (trimmed.isEmpty()) return fallback
    if (trimmed.startsWith("#")) {
      val hex = trimmed.substring(1)
      try {
        if (hex.length == 3 || hex.length == 4) {
          val r = (hex[0].toString() + hex[0]).toInt(16)
          val g = (hex[1].toString() + hex[1]).toInt(16)
          val b = (hex[2].toString() + hex[2]).toInt(16)
          return Color(r, g, b)
        }
        if (hex.length == 6 || hex.length == 8) {
          val r = hex.substring(0, 2).toInt(16)
          val g = hex.substring(2, 4).toInt(16)
          val b = hex.substring(4, 6).toInt(16)
          return Color(r, g, b)
        }
      } catch (_: Exception) {
        return fallback
      }
    }
    val match = RGB_REGEX.find(trimmed)
    if (match != null) {
      val r = match.groupValues[1].toFloatOrNull()?.roundToInt()?.coerceIn(0, 255) ?: 77
      val g = match.groupValues[2].toFloatOrNull()?.roundToInt()?.coerceIn(0, 255) ?: 175
      val b = match.groupValues[3].toFloatOrNull()?.roundToInt()?.coerceIn(0, 255) ?: 124
      return Color(r, g, b)
    }
    return fallback
  }

  fun shiftColor(color: Color, hueDeltaDeg: Float = 0f, saturationFactor: Float = 1f, lightnessDelta: Float = 0f): Color {
    val hsl = rgbToHsl(toRgb(color))
    val h = (((hsl.h + hueDeltaDeg / 360f) % 1f) + 1f) % 1f
    val s = (hsl.s * saturationFactor).coerceIn(0f, 1f)
    val l = (hsl.l + lightnessDelta).coerceIn(0f, 1f)
    return toColor(hslToRgb(Hsl(h, s, l)))
  }

  fun buildPalette(seedColor: Color, isDark: Boolean): XmusicPalette {
    val seed = toRgb(seedColor)
    val white = Rgb(255f, 255f, 255f)
    val charcoal = Rgb(14f, 16f, 15f)

    val secondarySeed = rgbToHsl(seed).let { baseHsl ->
      hslToRgb(
        Hsl(
          h = baseHsl.h,
          s = (baseHsl.s * 0.42f).coerceIn(0f, 1f),
          l = (baseHsl.l + (if (isDark) 0.16f else -0.04f)).coerceIn(0f, 1f),
        ),
      )
    }
    val tertiarySeed = rgbToHsl(seed).let { baseHsl ->
      hslToRgb(
        Hsl(
          h = (((baseHsl.h + 58f / 360f) % 1f) + 1f) % 1f,
          s = (baseHsl.s * 0.92f).coerceIn(0f, 1f),
          l = (baseHsl.l + (if (isDark) 0.14f else 0f)).coerceIn(0f, 1f),
        ),
      )
    }

    val colorScheme = if (isDark) {
      val seedLum = relativeLuminance(seed)
      val primaryRgb = if (seedLum < 0.25f) blendRgb(seed, white, 0.35f) else blendRgb(seed, white, 0.12f)
      val onPrimary = if (relativeLuminance(primaryRgb) > 0.38f) Color(0xFF181C19) else Color.White
      val secondaryRgb = blendRgb(secondarySeed, white, 0.24f)
      val onSecondary = if (relativeLuminance(secondaryRgb) > 0.38f) Color(0xFF181C19) else Color.White
      val tertiaryRgb = blendRgb(tertiarySeed, white, 0.20f)
      val onTertiary = if (relativeLuminance(tertiaryRgb) > 0.38f) Color(0xFF181C19) else Color.White

      val bg = toColor(blendRgb(Rgb(12f, 15f, 13f), seed, 0.03f))
      val surface = toColor(blendRgb(Rgb(16f, 18f, 17f), seed, 0.03f))
      val onSurface = Color(0xFFE2E3E1)
      val onSurfaceVariant = Color(0xFFB3BCB7)

      darkColorScheme(
        primary = toColor(primaryRgb),
        onPrimary = onPrimary,
        primaryContainer = toColor(blendRgb(charcoal, seed, 0.28f)),
        onPrimaryContainer = toColor(blendRgb(white, seed, 0.22f)),
        inversePrimary = toColor(blendRgb(seed, charcoal, 0.42f)),

        secondary = toColor(secondaryRgb),
        onSecondary = onSecondary,
        secondaryContainer = toColor(blendRgb(charcoal, secondarySeed, 0.34f)),
        onSecondaryContainer = toColor(blendRgb(white, secondarySeed, 0.18f)),

        tertiary = toColor(tertiaryRgb),
        onTertiary = onTertiary,
        tertiaryContainer = toColor(blendRgb(charcoal, tertiarySeed, 0.30f)),
        onTertiaryContainer = toColor(blendRgb(white, tertiarySeed, 0.20f)),

        background = bg,
        onBackground = onSurface,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = toColor(blendRgb(Rgb(38f, 42f, 40f), seed, 0.08f)),
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = toColor(primaryRgb),
        inverseSurface = toColor(blendRgb(Rgb(226f, 227f, 225f), seed, 0.03f)),
        inverseOnSurface = Color(0xFF303331),

        error = Color(0xFFF2B8B5),
        onError = Color(0xFF601410),
        errorContainer = Color(0xFF8C1D18),
        onErrorContainer = Color(0xFFF9DEDC),

        outline = Color.White.copy(alpha = 0.22f),
        outlineVariant = Color.White.copy(alpha = 0.10f),
        scrim = Color.Black.copy(alpha = 0.52f),

        surfaceBright = toColor(blendRgb(Rgb(47f, 52f, 49f), seed, 0.11f)),
        surfaceDim = Color(0xFF0B0D0C),
        surfaceContainerLowest = Color(0xFF0B0D0C),
        surfaceContainerLow = toColor(blendRgb(Rgb(24f, 26f, 25f), seed, 0.05f)),
        surfaceContainer = toColor(blendRgb(Rgb(30f, 33f, 31f), seed, 0.07f)),
        surfaceContainerHigh = toColor(blendRgb(Rgb(38f, 42f, 40f), seed, 0.09f)),
        surfaceContainerHighest = toColor(blendRgb(Rgb(47f, 52f, 49f), seed, 0.11f)),
      )
    } else {
      val seedLum = relativeLuminance(seed)
      val primaryRgb = if (seedLum > 0.175f) {
        val darkenRatio = min(0.52f, max(0.18f, (seedLum - 0.14f) / max(0.22f, seedLum)))
        blendRgb(seed, charcoal, darkenRatio)
      } else {
        seed
      }
      val onPrimary = if (relativeLuminance(primaryRgb) > 0.36f) Color(0xFF1E1B16) else Color.White
      val secondaryRgb = rgbToHsl(primaryRgb).let { hsl ->
        hslToRgb(
          Hsl(
            h = hsl.h,
            s = (hsl.s * 0.58f).coerceIn(0f, 1f),
            l = (hsl.l - 0.06f).coerceIn(0f, 1f),
          ),
        )
      }
      var tertiaryRgb = rgbToHsl(seed).let { hsl ->
        hslToRgb(
          Hsl(
            h = (((hsl.h + 58f / 360f) % 1f) + 1f) % 1f,
            s = (hsl.s * 0.88f).coerceIn(0f, 1f),
            l = (hsl.l - 0.14f).coerceIn(0f, 1f),
          ),
        )
      }
      if (relativeLuminance(tertiaryRgb) > 0.19f) {
        tertiaryRgb = blendRgb(tertiaryRgb, charcoal, 0.32f)
      }

      val onSecondary = if (relativeLuminance(secondaryRgb) > 0.44f) Color(0xFF1E1B16) else Color.White
      val onTertiary = if (relativeLuminance(tertiaryRgb) > 0.44f) Color(0xFF1E1B16) else Color.White
      val onSurface = Color(0xFF191C1A)
      val onSurfaceVariant = Color(0xFF5C6460)

      lightColorScheme(
        primary = toColor(primaryRgb),
        onPrimary = onPrimary,
        primaryContainer = toColor(blendRgb(white, seed, 0.18f)),
        onPrimaryContainer = toColor(blendRgb(charcoal, seed, 0.50f)),
        inversePrimary = toColor(blendRgb(seed, white, 0.38f)),

        secondary = toColor(secondaryRgb),
        onSecondary = onSecondary,
        secondaryContainer = toColor(blendRgb(white, secondaryRgb, 0.18f)),
        onSecondaryContainer = toColor(blendRgb(charcoal, secondaryRgb, 0.52f)),

        tertiary = toColor(tertiaryRgb),
        onTertiary = onTertiary,
        tertiaryContainer = toColor(blendRgb(white, tertiaryRgb, 0.18f)),
        onTertiaryContainer = toColor(blendRgb(charcoal, tertiaryRgb, 0.52f)),

        background = toColor(blendRgb(white, seed, 0.02f)),
        onBackground = onSurface,
        surface = toColor(blendRgb(white, seed, 0.02f)),
        onSurface = onSurface,
        surfaceVariant = toColor(blendRgb(white, seed, 0.10f)),
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = toColor(primaryRgb),
        inverseSurface = toColor(blendRgb(Rgb(48f, 51f, 49f), seed, 0.05f)),
        inverseOnSurface = Color(0xFFF0F1EF),

        error = Color(0xFFB3261E),
        onError = Color.White,
        errorContainer = Color(0xFFF9DEDC),
        onErrorContainer = Color(0xFF410E0B),

        outline = toColor(blendRgb(Rgb(120f, 125f, 122f), seed, 0.25f)).copy(alpha = 0.55f),
        outlineVariant = toColor(blendRgb(Rgb(140f, 145f, 142f), seed, 0.22f)).copy(alpha = 0.16f),
        scrim = Color.Black.copy(alpha = 0.36f),

        surfaceBright = Color.White,
        surfaceDim = toColor(blendRgb(white, seed, 0.12f)),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = toColor(blendRgb(white, seed, 0.045f)),
        surfaceContainer = toColor(blendRgb(white, seed, 0.075f)),
        surfaceContainerHigh = toColor(blendRgb(white, seed, 0.115f)),
        surfaceContainerHighest = toColor(blendRgb(white, seed, 0.155f)),
      )
    }

    val extra = buildExtraFromScheme(colorScheme = colorScheme, isDark = isDark, seedColor = seedColor)

    return XmusicPalette(colorScheme = colorScheme, extra = extra)
  }

  fun buildExtraFromScheme(
    colorScheme: ColorScheme,
    isDark: Boolean,
    seedColor: Color = colorScheme.primary,
  ): XmusicExtraColors = XmusicExtraColors(
    isDark = isDark,
    seedColor = seedColor,
    scrim = colorScheme.scrim,
    badgePrimary = colorScheme.primary,
    badgeSecondary = colorScheme.tertiary,
    badgeTertiary = colorScheme.secondary,
    updateDot = if (isDark) Color(0xFFFF453A) else Color(0xFFE53935),
  )

  fun toSplashThemeSnapshot(themeMode: String, seedColor: Color): SplashThemeSnapshot {
    val light = buildPalette(seedColor, isDark = false).colorScheme
    val dark = buildPalette(seedColor, isDark = true).colorScheme
    return toSplashThemeSnapshotFromSchemes(
      themeMode = themeMode,
      isCustomSeed = seedColor != XmusicThemeSeeds.DEFAULT_SEED_COLOR,
      light = light,
      dark = dark,
    )
  }

  fun toSplashThemeSnapshotFromSchemes(
    themeMode: String,
    isCustomSeed: Boolean,
    light: ColorScheme,
    dark: ColorScheme,
  ): SplashThemeSnapshot {
    return SplashThemeSnapshot(
      themeMode = themeMode,
      isCustomSeed = isCustomSeed,
      primaryLight = light.primary.toArgb(),
      primaryDark = dark.primary.toArgb(),
      primaryContainerLight = light.primaryContainer.toArgb(),
      primaryContainerDark = dark.primaryContainer.toArgb(),
      secondaryLight = light.secondary.toArgb(),
      secondaryDark = dark.secondary.toArgb(),
      tertiaryLight = light.tertiary.toArgb(),
      tertiaryDark = dark.tertiary.toArgb(),
      backgroundLight = light.background.toArgb(),
      backgroundDark = dark.background.toArgb(),
      onSurfaceLight = light.onSurface.toArgb(),
      onSurfaceDark = dark.onSurface.toArgb(),
    )
  }

  private fun toRgb(color: Color): Rgb = Rgb(color.red * 255f, color.green * 255f, color.blue * 255f)

  private fun toColor(rgb: Rgb): Color = Color(
    red = rgb.r.roundToInt().coerceIn(0, 255),
    green = rgb.g.roundToInt().coerceIn(0, 255),
    blue = rgb.b.roundToInt().coerceIn(0, 255),
  )

  private fun blendRgb(base: Rgb, tint: Rgb, ratio: Float): Rgb {
    val p = ratio.coerceIn(0f, 1f)
    return Rgb(
      r = base.r * (1f - p) + tint.r * p,
      g = base.g * (1f - p) + tint.g * p,
      b = base.b * (1f - p) + tint.b * p,
    )
  }

  private fun relativeLuminance(rgb: Rgb): Float {
    fun linearize(v: Float): Float {
      val s = v / 255f
      return if (s <= 0.03928f) s / 12.92f else ((s + 0.055f) / 1.055f).pow(2.4f)
    }
    return 0.2126f * linearize(rgb.r) + 0.7152f * linearize(rgb.g) + 0.0722f * linearize(rgb.b)
  }

  private fun rgbToHsl(rgb: Rgb): Hsl {
    val rr = rgb.r / 255f
    val gg = rgb.g / 255f
    val bb = rgb.b / 255f
    val maxVal = max(rr, max(gg, bb))
    val minVal = min(rr, min(gg, bb))
    val l = (maxVal + minVal) / 2f
    if (maxVal == minVal) return Hsl(0f, 0f, l)

    val d = maxVal - minVal
    val s = if (l > 0.5f) d / (2f - maxVal - minVal) else d / (maxVal + minVal)
    val h = when (maxVal) {
      rr -> (gg - bb) / d + (if (gg < bb) 6f else 0f)
      gg -> (bb - rr) / d + 2f
      else -> (rr - gg) / d + 4f
    }
    return Hsl(h / 6f, s, l)
  }

  private fun hslToRgb(hsl: Hsl): Rgb {
    if (hsl.s == 0f) {
      val v = hsl.l * 255f
      return Rgb(v, v, v)
    }
    fun hue2rgb(p: Float, q: Float, rawT: Float): Float {
      var t = rawT
      if (t < 0f) t += 1f
      if (t > 1f) t -= 1f
      return when {
        t < 1f / 6f -> p + (q - p) * 6f * t
        t < 1f / 2f -> q
        t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
        else -> p
      }
    }
    val q = if (hsl.l < 0.5f) hsl.l * (1f + hsl.s) else hsl.l + hsl.s - hsl.l * hsl.s
    val p = 2f * hsl.l - q
    return Rgb(
      r = hue2rgb(p, q, hsl.h + 1f / 3f) * 255f,
      g = hue2rgb(p, q, hsl.h) * 255f,
      b = hue2rgb(p, q, hsl.h - 1f / 3f) * 255f,
    )
  }
}
