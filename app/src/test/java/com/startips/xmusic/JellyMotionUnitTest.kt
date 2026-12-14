package com.startips.xmusic

import com.startips.xmusic.ui.components.m3e.computeElasticDragOffset
import com.startips.xmusic.ui.components.m3e.computeJellyCrossAxisScale
import com.startips.xmusic.ui.components.m3e.resolveScrubIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyMotionUnitTest {
  @Test
  fun crossAxisScale_returnsOneAtRestOrInvalidInput() {
    assertEquals(1f, computeJellyCrossAxisScale(100f, 100f), 1e-4f)
    assertEquals(1f, computeJellyCrossAxisScale(80f, 100f), 1e-4f)
    assertEquals(1f, computeJellyCrossAxisScale(100f, 0f), 1e-4f)
    assertEquals(1f, computeJellyCrossAxisScale(Float.NaN, 100f), 1e-4f)
  }

  @Test
  fun crossAxisScale_squashesSmoothlyWithinBoundsWhenStretched() {
    val mild = computeJellyCrossAxisScale(150f, 100f, maxSquash = 0.14f)
    val extreme = computeJellyCrossAxisScale(400f, 100f, maxSquash = 0.14f)
    assertTrue("Mild stretch should squash gently: $mild", mild in 0.90f..0.96f)
    assertEquals(0.86f, extreme, 1e-4f)
  }

  @Test
  fun resolveScrubIndex_clampsAcrossSlots() {
    assertEquals(0, resolveScrubIndex(-40f, 400f, 4))
    assertEquals(0, resolveScrubIndex(50f, 400f, 4))
    assertEquals(1, resolveScrubIndex(150f, 400f, 4))
    assertEquals(2, resolveScrubIndex(250f, 400f, 4))
    assertEquals(3, resolveScrubIndex(399f, 400f, 4))
    assertEquals(3, resolveScrubIndex(999f, 400f, 4))
    assertEquals(0, resolveScrubIndex(100f, 0f, 4))
  }

  @Test
  fun elasticDragOffset_isSymmetricAndBounded() {
    val pos = computeElasticDragOffset(120f, 48f)
    val neg = computeElasticDragOffset(-120f, 48f)
    assertEquals(-pos, neg, 1e-4f)
    assertTrue("Offset must stay below max: $pos", pos in 30f..48f)
    assertEquals(0f, computeElasticDragOffset(0f, 48f), 1e-4f)
    assertEquals(0f, computeElasticDragOffset(50f, 0f), 1e-4f)
  }
}
