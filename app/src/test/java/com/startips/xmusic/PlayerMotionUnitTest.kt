package com.startips.xmusic

import androidx.compose.ui.unit.dp
import com.startips.xmusic.ui.components.m3e.computeGlowExpansion
import com.startips.xmusic.ui.components.m3e.computeGlowFillAlpha
import com.startips.xmusic.ui.components.m3e.computeGlowRingAlpha
import com.startips.xmusic.ui.screen.detail.computeLyricLineAlpha
import com.startips.xmusic.ui.screen.detail.morphRamp
import com.startips.xmusic.ui.screen.detail.morphTravel
import com.startips.xmusic.ui.screen.detail.shouldDismissPlayDetail
import com.startips.xmusic.ui.shell.isCompactLandscape
import com.startips.xmusic.ui.shell.resolveSwipeSkip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerMotionUnitTest {
  @Test
  fun glowStartsAndEndsInvisible() {
    assertEquals(0f, computeGlowRingAlpha(0f), 1e-4f)
    assertEquals(0f, computeGlowFillAlpha(0f), 1e-4f)
    assertEquals(0f, computeGlowRingAlpha(1f), 1e-4f)
    assertEquals(0f, computeGlowFillAlpha(1f), 1e-4f)
  }

  @Test
  fun glowStaysBrightWhileItIsStillSpreading() {
    assertTrue(computeGlowExpansion(0.5f) > 0.8f)
    assertTrue(computeGlowRingAlpha(0.5f) > 0.6f)
  }

  @Test
  fun glowExpansionAcceleratesSoftlyAndNeverShrinks() {
    assertTrue(computeGlowExpansion(0.02f) < 0.03f)
    var prev = 0f
    for (i in 0..100) {
      val cur = computeGlowExpansion(i / 100f)
      assertTrue(cur >= prev - 1e-4f)
      prev = cur
    }
    assertEquals(1f, prev, 1e-3f)
  }

  @Test
  fun lyricAlphaFallsOffWithDistanceButStaysReadableWhileBrowsing() {
    assertEquals(1f, computeLyricLineAlpha(0), 1e-4f)
    for (d in 0..5) assertTrue(computeLyricLineAlpha(d) >= computeLyricLineAlpha(d + 1))
    assertTrue(computeLyricLineAlpha(-1) > computeLyricLineAlpha(1))
  }

  @Test
  fun playDetailDismissesOnLongPullOrShortFlickOnly() {
    fun decide(drag: Float, velocity: Float) = shouldDismissPlayDetail(drag, velocity, 300f, 50f, 2400f)
    assertTrue(decide(320f, 0f))
    assertTrue(decide(80f, 3000f))
    assertFalse(decide(80f, 500f))
    assertFalse(decide(20f, 5000f))
    assertFalse(decide(400f, -3000f))
  }

  @Test
  fun miniPlayerSkipsOnLongDragOrQuickFlick() {
    fun decide(drag: Float, velocity: Float) = resolveSwipeSkip(drag, velocity, 100f, 30f, 1700f)
    assertEquals(1, decide(-120f, 0f))
    assertEquals(-1, decide(120f, 0f))
    assertEquals(1, decide(-40f, -2500f))
    assertEquals(-1, decide(40f, 2500f))
    assertEquals(0, decide(-40f, -300f))
    assertEquals(0, decide(-15f, -4000f))
    assertEquals(0, decide(-120f, 2500f))
  }

  @Test
  fun playerMorphRampIsClampedAndMonotonic() {
    assertEquals(0f, morphRamp(0.1f, 0.3f, 0.8f), 1e-4f)
    assertEquals(1f, morphRamp(0.9f, 0.3f, 0.8f), 1e-4f)
    var prev = 0f
    for (i in 0..50) {
      val cur = morphRamp(i / 50f, 0.3f, 0.8f)
      assertTrue(cur >= prev)
      prev = cur
    }
  }

  @Test
  fun playerMorphTravelIsContinuousAndDocksEarly() {
    assertEquals(0f, morphTravel(0f), 1e-4f)
    assertEquals(1f, morphTravel(1f), 1e-4f)
    assertTrue(morphTravel(0.08f) < 0.02f)
    for (i in 1..200) {
      val step = morphTravel(i / 200f) - morphTravel((i - 1) / 200f)
      assertTrue(step in 0f..0.01f)
    }
  }

  @Test
  fun titleBarOnlyCollapsesOnShortNonCarLandscape() {
    assertTrue(isCompactLandscape(411.dp, carLayout = false))
    assertFalse(isCompactLandscape(411.dp, carLayout = true))
    assertFalse(isCompactLandscape(800.dp, carLayout = false))
  }
}
