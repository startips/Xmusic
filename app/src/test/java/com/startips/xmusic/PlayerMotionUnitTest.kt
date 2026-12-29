package com.startips.xmusic

import com.startips.xmusic.ui.components.m3e.computeGlowExpansion
import com.startips.xmusic.ui.components.m3e.computeGlowFillAlpha
import com.startips.xmusic.ui.components.m3e.computeGlowRingAlpha
import com.startips.xmusic.ui.screen.detail.computeLyricLineAlpha
import com.startips.xmusic.ui.screen.detail.shouldDismissPlayDetail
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
}
