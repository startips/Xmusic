package cn.toside.music.mobile

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import cn.toside.music.mobile.core.LocaleManager
import cn.toside.music.mobile.data.storage.AppSettings
import cn.toside.music.mobile.data.storage.SettingsRepository
import cn.toside.music.mobile.data.storage.ThemeMode
import cn.toside.music.mobile.ui.theme.XmusicColorEngine
import cn.toside.music.mobile.ui.theme.XmusicThemeSeeds
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class M0FoundationUnitTest {

  private fun contrastRatio(a: Color, b: Color): Float {
    val l1 = a.luminance()
    val l2 = b.luminance()
    return (max(l1, l2) + 0.05f) / (min(l1, l2) + 0.05f)
  }

  @Test
  fun colorEngine_preservesWcagContrastAndNonPureBlackDarkMode() {
    for (seed in XmusicThemeSeeds.options) {
      val light = XmusicColorEngine.buildPalette(seed.seed, isDark = false).colorScheme
      assertTrue(
        "Light primary contrast >= 4.5 for ${seed.id}",
        contrastRatio(light.primary, light.onPrimary) >= 4.5f,
      )
      assertTrue(
        "Light surfaceContainerLowest >= low >= default >= high >= highest luminance",
        light.surfaceContainerLowest.luminance() >= light.surfaceContainerLow.luminance() &&
          light.surfaceContainerLow.luminance() >= light.surfaceContainer.luminance() &&
          light.surfaceContainer.luminance() >= light.surfaceContainerHigh.luminance() &&
          light.surfaceContainerHigh.luminance() >= light.surfaceContainerHighest.luminance(),
      )

      val dark = XmusicColorEngine.buildPalette(seed.seed, isDark = true).colorScheme
      assertNotEquals("Dark background must not be pure #000000", Color.Black, dark.background)
      assertNotEquals("Dark surface must not be pure #000000", Color.Black, dark.surface)
      assertTrue(
        "Dark surfaceContainerLowest <= low <= default <= high <= highest luminance",
        dark.surfaceContainerLowest.luminance() <= dark.surfaceContainerLow.luminance() &&
          dark.surfaceContainerLow.luminance() <= dark.surfaceContainer.luminance() &&
          dark.surfaceContainer.luminance() <= dark.surfaceContainerHigh.luminance() &&
          dark.surfaceContainerHigh.luminance() <= dark.surfaceContainerHighest.luminance(),
      )
    }
  }

  @Test
  fun settingsRepository_preservesUnknownV3FieldsLosslessly() {
    val v3Json = """
      {
        "version": "2.1",
        "common.themeMode": "dark",
        "common.langId": "zh_cn",
        "common.enableHaptics": false,
        "theme.id": "ocean",
        "theme.dynamicBg": false,
        "player.playQuality": "flac24bit",
        "download.fileName": "歌名 - 歌手"
      }
    """.trimIndent()

    val parsed = SettingsRepository.parseSettingsJson(v3Json)
    assertEquals(ThemeMode.DARK, parsed.themeMode)
    assertEquals("zh_cn", parsed.langId)
    assertFalse(parsed.enableHaptics)
    assertEquals("ocean", parsed.themeSeedId)
    assertFalse(parsed.dynamicBg)

    val updated = parsed.copy(themeSeedId = "iris", themeMode = ThemeMode.LIGHT)
    val mergedRaw = SettingsRepository.mergeSettingsJson(v3Json, updated)
    val mergedObj = JSONObject(mergedRaw)

    assertEquals("light", mergedObj.getString("common.themeMode"))
    assertEquals("iris", mergedObj.getString("theme.id"))
    assertEquals("flac24bit", mergedObj.getString("player.playQuality"))
    assertEquals("歌名 - 歌手", mergedObj.getString("download.fileName"))
    assertEquals("2.1", mergedObj.getString("version"))
  }

  @Test
  fun localeManager_formatsTemplatePlaceholders() {
    val tpl = "The server is busy. Try again in {time} seconds..."
    assertEquals(
      "The server is busy. Try again in 5 seconds...",
      LocaleManager.formatTemplate(tpl, "time" to 5),
    )
    assertEquals(
      AppSettings().themeSeedId,
      "xmusic",
    )
  }
}
