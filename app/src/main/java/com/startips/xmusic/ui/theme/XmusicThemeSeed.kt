package com.startips.xmusic.ui.theme

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import com.startips.xmusic.R

data class XmusicThemeSeedOption(
  val id: String,
  val seed: Color,
  val seedRgb: String,
  @param:StringRes val nameRes: Int,
)

object XmusicThemeSeeds {
  const val DEFAULT_SEED_ID = "xmusic"
  const val DYNAMIC_SEED_ID = "dynamic"
  val DEFAULT_SEED_COLOR = Color(77, 175, 124)

  val options: List<XmusicThemeSeedOption> = listOf(
    XmusicThemeSeedOption(
      id = "xmusic",
      seed = Color(77, 175, 124),
      seedRgb = "rgb(77, 175, 124)",
      nameRes = R.string.setting_basic_theme_seed_xmusic,
    ),
    XmusicThemeSeedOption(
      id = "ocean",
      seed = Color(59, 130, 206),
      seedRgb = "rgb(59, 130, 206)",
      nameRes = R.string.setting_basic_theme_seed_ocean,
    ),
    XmusicThemeSeedOption(
      id = "iris",
      seed = Color(124, 92, 204),
      seedRgb = "rgb(124, 92, 204)",
      nameRes = R.string.setting_basic_theme_seed_iris,
    ),
    XmusicThemeSeedOption(
      id = "coral",
      seed = Color(218, 92, 114),
      seedRgb = "rgb(218, 92, 114)",
      nameRes = R.string.setting_basic_theme_seed_coral,
    ),
    XmusicThemeSeedOption(
      id = "amber",
      seed = Color(212, 132, 42),
      seedRgb = "rgb(212, 132, 42)",
      nameRes = R.string.setting_basic_theme_seed_amber,
    ),
    XmusicThemeSeedOption(
      id = "slate",
      seed = Color(92, 118, 130),
      seedRgb = "rgb(92, 118, 130)",
      nameRes = R.string.setting_basic_theme_seed_slate,
    ),
  )

  fun findById(seedId: String?): XmusicThemeSeedOption {
    return options.firstOrNull { it.id == seedId } ?: options[0]
  }
}
