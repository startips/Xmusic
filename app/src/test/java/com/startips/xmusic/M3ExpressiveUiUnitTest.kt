package com.startips.xmusic

import androidx.compose.ui.graphics.Color
import com.startips.xmusic.ui.splash.SplashTimingPolicy
import com.startips.xmusic.ui.theme.XmusicColorEngine
import com.startips.xmusic.ui.theme.XmusicThemeSeeds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class M3ExpressiveUiUnitTest {

  @Test
  fun dynamicSeedIdFallsBackToDefaultOptionSafely() {
    assertEquals("dynamic", XmusicThemeSeeds.DYNAMIC_SEED_ID)
    val fallback = XmusicThemeSeeds.findById(XmusicThemeSeeds.DYNAMIC_SEED_ID)
    assertEquals(XmusicThemeSeeds.DEFAULT_SEED_ID, fallback.id)
    assertEquals(XmusicThemeSeeds.DEFAULT_SEED_COLOR, fallback.seed)
  }

  @Test
  fun buildExtraAndSplashSnapshotFromSchemesPreserveRoles() {
    val light = XmusicColorEngine.buildPalette(Color(0xFF3B82CE), isDark = false).colorScheme
    val dark = XmusicColorEngine.buildPalette(Color(0xFF3B82CE), isDark = true).colorScheme

    val extraDark = XmusicColorEngine.buildExtraFromScheme(dark, isDark = true, seedColor = dark.primary)
    assertTrue(extraDark.isDark)
    assertEquals(dark.primary, extraDark.badgePrimary)
    assertEquals(dark.tertiary, extraDark.badgeSecondary)
    assertEquals(dark.secondary, extraDark.badgeTertiary)

    val snapshot = XmusicColorEngine.toSplashThemeSnapshotFromSchemes(
      themeMode = "system",
      isCustomSeed = true,
      light = light,
      dark = dark,
    )
    assertTrue(snapshot.isCustomSeed)
    assertNotEquals(snapshot.backgroundLight, snapshot.backgroundDark)
    assertNotEquals(snapshot.primaryLight, 0)
    assertNotEquals(snapshot.primaryDark, 0)
    assertNotEquals(snapshot.primaryContainerLight, snapshot.primaryContainerDark)
  }

  @Test
  fun splashSpringOvershootAndScallopMorphAreBoundedAndPeriodic() {
    assertEquals(0f, SplashTimingPolicy.springOvershoot(0f), 0.0001f)
    assertEquals(1f, SplashTimingPolicy.springOvershoot(1f), 0.0001f)

    var maxMid = 0f
    for (i in 1..99) {
      val v = SplashTimingPolicy.springOvershoot(i / 100f)
      if (v > maxMid) maxMid = v
    }
    assertTrue("Expected mild M3E spring overshoot > 1.01, got $maxMid", maxMid > 1.01f)
    assertTrue("Expected bounded overshoot < 1.15, got $maxMid", maxMid < 1.15f)

    val r0 = SplashTimingPolicy.morphScallopRadius(100f, 0f, 0.068f, lobes = 8)
    val rQuarter = SplashTimingPolicy.morphScallopRadius(100f, (PI / 4.0).toFloat(), 0.068f, lobes = 8)
    val rValley = SplashTimingPolicy.morphScallopRadius(100f, (PI / 8.0).toFloat(), 0.068f, lobes = 8)
    assertEquals(r0, rQuarter, 0.001f)
    assertTrue("Peak radius should exceed valley radius", r0 > rValley)
    assertEquals(106.8f, r0, 0.01f)
    assertEquals(93.2f, rValley, 0.01f)
  }
}
