package com.startips.xmusic

import androidx.compose.ui.graphics.Color
import com.startips.xmusic.data.stats.ListeningStatsSessionTracker
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.playback.PlaybackManager
import com.startips.xmusic.ui.components.m3e.DOCK_RIM_PEAK_INTENSITY
import com.startips.xmusic.ui.components.m3e.DOCK_RIM_REST_INTENSITY
import com.startips.xmusic.ui.components.m3e.DOCK_RIM_SCRUB_INTENSITY
import com.startips.xmusic.ui.components.m3e.computeDockRimFocusPx
import com.startips.xmusic.ui.components.m3e.computeDockRimHighlightAlpha
import com.startips.xmusic.ui.screen.detail.computeFadeArtworkScale
import com.startips.xmusic.ui.screen.home.shouldAnimateLibraryTrackItem
import com.startips.xmusic.ui.splash.SplashTimingPolicy
import com.startips.xmusic.ui.theme.XmusicColorEngine
import com.startips.xmusic.ui.theme.XmusicThemeSeeds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

  @Test
  fun splashAcousticStringPhysics_anchorsEndpointsAndDecaysSmoothly() {
    // Fixed harmonic anchor nodes at both string ends
    assertEquals(0f, SplashTimingPolicy.pluckedStringDisplacement(0f, 0.25f), 0.0001f)
    assertEquals(0f, SplashTimingPolicy.pluckedStringDisplacement(1f, 0.25f), 0.0001f)

    // Mid-string displacement oscillates strongly early and decays toward rest late
    var earlyPeak = 0f
    var latePeak = 0f
    for (step in 1..40) {
      val early = kotlin.math.abs(SplashTimingPolicy.pluckedStringDisplacement(0.5f, step / 200f))
      val late = kotlin.math.abs(SplashTimingPolicy.pluckedStringDisplacement(0.5f, 0.75f + step / 160f))
      if (early > earlyPeak) earlyPeak = early
      if (late > latePeak) latePeak = late
    }
    assertTrue("Expected noticeable initial string pluck amplitude, got $earlyPeak", earlyPeak > 0.35f)
    assertTrue("Expected late string amplitude to decay below early peak: early=$earlyPeak late=$latePeak", latePeak < earlyPeak * 0.25f)

    // Wordmark tracking converges monotonically from 1 -> 0
    assertEquals(1f, SplashTimingPolicy.wordmarkTrackingFactor(0f), 0.0001f)
    assertEquals(0f, SplashTimingPolicy.wordmarkTrackingFactor(1f), 0.0001f)
    assertTrue(SplashTimingPolicy.wordmarkTrackingFactor(0.5f) < SplashTimingPolicy.wordmarkTrackingFactor(0.15f))
  }

  @Test
  fun splashFestiveHatNodAndSnowWindSwayAreBoundedAndConverge() {
    assertEquals(0f, SplashTimingPolicy.festiveHatNodDegrees(0f), 0.0001f)
    assertEquals(0f, SplashTimingPolicy.festiveHatNodDegrees(1f), 0.0001f)

    var earlyNodPeak = 0f
    var lateNodPeak = 0f
    for (step in 1..40) {
      val early = kotlin.math.abs(SplashTimingPolicy.festiveHatNodDegrees(step / 120f))
      val late = kotlin.math.abs(SplashTimingPolicy.festiveHatNodDegrees(0.75f + step / 160f))
      if (early > earlyNodPeak) earlyNodPeak = early
      if (late > lateNodPeak) lateNodPeak = late
    }
    assertTrue("Expected noticeable initial festive hat nod, got $earlyNodPeak", earlyNodPeak > 2.5f)
    assertTrue("Expected festive hat nod to settle cleanly: early=$earlyNodPeak late=$lateNodPeak", lateNodPeak < earlyNodPeak * 0.35f)

    assertEquals(0f, SplashTimingPolicy.snowWindSway(1.2f, 0.5f, 0f), 0.0001f)
    for (step in 0..30) {
      val sway = SplashTimingPolicy.snowWindSway(step * 0.1f, 0.8f, 12f)
      assertTrue("Snow wind sway must stay within [-12, 12], got $sway", sway in -12.001f..12.001f)
    }
  }

  @Test
  fun listeningStatsSessionTrackerRequiresOver15SecondsToQualify() {
    val tracker = ListeningStatsSessionTracker()
    tracker.onTrackSessionStarted("track_a")

    // Exact 15,000ms does NOT qualify yet (must exceed 15s)
    var r = tracker.onPlaybackTick("track_a", 10_000L)
    assertFalse(r.justQualified)
    assertEquals(0L, r.secondsToRecord)

    // Pause and resume for another 5,000ms -> total 15,000ms still not > 15s
    r = tracker.onPlaybackTick("track_a", 5_000L)
    assertFalse(r.justQualified)
    assertEquals(0L, r.secondsToRecord)

    // Crossing > 15,000ms (15,200ms) qualifies and flushes the accumulated 15s
    r = tracker.onPlaybackTick("track_a", 200L)
    assertTrue(r.justQualified)
    assertEquals(15L, r.secondsToRecord)

    // Remaining 200ms + 800ms flushes 1s without re-triggering justQualified
    r = tracker.onPlaybackTick("track_a", 800L)
    assertFalse(r.justQualified)
    assertEquals(1L, r.secondsToRecord)

    // Quality switch / URL refresh on same track preserves session without double-counting
    tracker.onTrackSessionStarted("track_a", preserveIfSameTrack = true)
    r = tracker.onPlaybackTick("track_a", 1_000L)
    assertFalse(r.justQualified)
    assertEquals(1L, r.secondsToRecord)

    // Explicit replay / single-loop starts a fresh session requiring > 15s again
    tracker.onTrackSessionStarted("track_a", preserveIfSameTrack = false)
    r = tracker.onPlaybackTick("track_a", 14_000L)
    assertFalse(r.justQualified)
    assertEquals(0L, r.secondsToRecord)

    // Skipping to another track before 15s discards accumulated progress completely
    tracker.onTrackSessionStarted("track_b", preserveIfSameTrack = false)
    r = tracker.onPlaybackTick("track_b", 5_000L)
    assertFalse(r.justQualified)
    assertEquals(0L, r.secondsToRecord)

    r = tracker.onPlaybackTick("track_b", 10_500L)
    assertTrue(r.justQualified)
    assertEquals(15L, r.secondsToRecord)
  }

  @Test
  fun fadeArtworkScaleNeverShrinksBelowFullWidth() {
    val paused = computeFadeArtworkScale(isActive = false, reducedMotion = false)
    val playing = computeFadeArtworkScale(isActive = true, reducedMotion = false)
    val reducedActive = computeFadeArtworkScale(isActive = true, reducedMotion = true)
    val reducedPaused = computeFadeArtworkScale(isActive = false, reducedMotion = true)

    assertEquals(1f, paused, 0.0001f)
    assertEquals(1f, reducedActive, 0.0001f)
    assertEquals(1f, reducedPaused, 0.0001f)
    assertTrue("Expected active full-bleed cover scale > 1f, got $playing", playing > 1f)
    assertTrue("Expected active cover scale bounded <= 1.06f, got $playing", playing <= 1.06f)
  }

  @Test
  fun dockSpecularRimHighlightTracksFocusAndScalesAlphaCleanly() {
    assertEquals(0f, computeDockRimHighlightAlpha(0f, isDark = true), 0.0001f)
    assertEquals(0f, computeDockRimHighlightAlpha(-0.5f, isDark = false), 0.0001f)
    assertEquals(0f, computeDockRimHighlightAlpha(Float.NaN, isDark = true), 0.0001f)

    val darkRest = computeDockRimHighlightAlpha(DOCK_RIM_REST_INTENSITY, isDark = true)
    val darkScrub = computeDockRimHighlightAlpha(DOCK_RIM_SCRUB_INTENSITY, isDark = true)
    val darkPeak = computeDockRimHighlightAlpha(DOCK_RIM_PEAK_INTENSITY, isDark = true)
    assertTrue("Resting rim highlight should stay subtle", darkRest in 0.15f..0.28f)
    assertTrue("Scrub rim highlight should brighten above rest", darkScrub > darkRest)
    assertTrue("Peak transition rim highlight should be brightest", darkPeak > darkScrub && darkPeak <= 0.55f)

    val lightRest = computeDockRimHighlightAlpha(DOCK_RIM_REST_INTENSITY, isDark = false)
    val lightPeak = computeDockRimHighlightAlpha(DOCK_RIM_PEAK_INTENSITY, isDark = false)
    assertTrue("Light mode resting rim should remain visible yet restrained", lightRest in 0.12f..0.25f)
    assertTrue("Light mode peak rim should stay <= 0.50f", lightPeak > lightRest && lightPeak <= 0.50f)

    // Focal coordinate includes inner padding and clamps within dock bounds
    assertEquals(65f, computeDockRimFocusPx(pillStartPx = 10f, pillLengthPx = 100f, innerPaddingPx = 5f, dockSpanPx = 400f), 0.001f)
    assertEquals(400f, computeDockRimFocusPx(pillStartPx = 380f, pillLengthPx = 100f, innerPaddingPx = 5f, dockSpanPx = 400f), 0.001f)
    assertEquals(0f, computeDockRimFocusPx(pillStartPx = -50f, pillLengthPx = 20f, innerPaddingPx = 0f, dockSpanPx = 400f), 0.001f)
    assertEquals(0f, computeDockRimFocusPx(pillStartPx = 10f, pillLengthPx = 50f, innerPaddingPx = 5f, dockSpanPx = 0f), 0.001f)
  }

  @Test
  fun recentListDisablesPlacementAnimationOutsideDrag() {
    assertFalse(
      shouldAnimateLibraryTrackItem(
        selectedListId = PlaylistRepository.LIST_ID_DEFAULT,
        isDragged = false,
        isAnyDragged = false,
      ),
    )
    assertTrue(
      shouldAnimateLibraryTrackItem(
        selectedListId = PlaylistRepository.LIST_ID_DEFAULT,
        isDragged = false,
        isAnyDragged = true,
      ),
    )
    assertFalse(
      shouldAnimateLibraryTrackItem(
        selectedListId = PlaylistRepository.LIST_ID_DEFAULT,
        isDragged = true,
        isAnyDragged = true,
      ),
    )
    assertTrue(
      shouldAnimateLibraryTrackItem(
        selectedListId = PlaylistRepository.LIST_ID_LOVE,
        isDragged = false,
        isAnyDragged = false,
      ),
    )
    assertFalse(
      shouldAnimateLibraryTrackItem(
        selectedListId = PlaylistRepository.LIST_ID_LOVE,
        isDragged = true,
        isAnyDragged = true,
      ),
    )
  }

  @Test
  fun coverPaletteReuseMatchesIdenticalNonBlankArtworkOnly() {
    assertTrue(
      PlaybackManager.shouldReuseCoverPalette(
        previousUrl = "https://example.com/a.jpg",
        nextUrl = "https://example.com/a.jpg",
        hasActivePalette = true,
      ),
    )
    assertFalse(
      PlaybackManager.shouldReuseCoverPalette(
        previousUrl = "https://example.com/a.jpg",
        nextUrl = "https://example.com/b.jpg",
        hasActivePalette = true,
      ),
    )
    assertFalse(
      PlaybackManager.shouldReuseCoverPalette(
        previousUrl = "https://example.com/a.jpg",
        nextUrl = "https://example.com/a.jpg",
        hasActivePalette = false,
      ),
    )
    assertFalse(
      PlaybackManager.shouldReuseCoverPalette(
        previousUrl = "",
        nextUrl = "",
        hasActivePalette = true,
      ),
    )
  }
}
