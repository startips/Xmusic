package com.startips.xmusic

import com.startips.xmusic.ui.components.m3e.XmusicGlass
import com.startips.xmusic.ui.dialog.CACHE_LIMIT_DEFAULT_GB
import com.startips.xmusic.ui.dialog.parsePositiveCacheGb
import com.startips.xmusic.ui.dialog.resolveDisplayCacheLimitGb
import com.startips.xmusic.ui.dialog.sanitizePositiveCacheGbInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCacheLimitUnitTest {
  @Test
  fun defaultDisplayLimitIsOneGb() {
    assertEquals(CACHE_LIMIT_DEFAULT_GB, resolveDisplayCacheLimitGb(0))
    assertEquals(CACHE_LIMIT_DEFAULT_GB, resolveDisplayCacheLimitGb(-1024))
    assertEquals(1, resolveDisplayCacheLimitGb(1024))
    assertEquals(4, resolveDisplayCacheLimitGb(4096))
    assertEquals(64, resolveDisplayCacheLimitGb(99_999))
  }

  @Test
  fun sanitizerRejectsZeroNegativesAndNonDigits() {
    assertEquals("", sanitizePositiveCacheGbInput("0"))
    assertEquals("", sanitizePositiveCacheGbInput("000"))
    assertEquals("5", sanitizePositiveCacheGbInput("005"))
    assertEquals("12", sanitizePositiveCacheGbInput("-12.5gb"))
    assertEquals("24", sanitizePositiveCacheGbInput("246"))
    assertEquals("", sanitizePositiveCacheGbInput("abc"))
  }

  @Test
  fun parserOnlyAcceptsPositiveIntegersInRange() {
    assertNull(parsePositiveCacheGb(""))
    assertNull(parsePositiveCacheGb("0"))
    assertNull(parsePositiveCacheGb("-1"))
    assertNull(parsePositiveCacheGb("1.5"))
    assertNull(parsePositiveCacheGb("65"))
    assertNull(parsePositiveCacheGb("99"))
    assertEquals(1, parsePositiveCacheGb("1"))
    assertEquals(8, parsePositiveCacheGb("8"))
    assertEquals(64, parsePositiveCacheGb("64"))
  }

  @Test
  fun hardwareBlurDetectionAllowsRealPhonesAndSkipsSoftwareRenderers() {
    assertFalse(
      XmusicGlass.isSoftwareRenderedDevice(
        hardware = "qcom",
        brand = "Xiaomi",
        fingerprint = "Xiaomi/aurora/aurora:15/AQ3A.240912.001/OS2.0.100:user/release-keys",
      ),
    )
    assertFalse(
      XmusicGlass.isSoftwareRenderedDevice(
        hardware = "husky",
        brand = "google",
        fingerprint = "google/husky/husky:15/AP3A.241005.015/12366759:user/release-keys",
      ),
    )
    assertTrue(
      XmusicGlass.isSoftwareRenderedDevice(
        hardware = "redroid",
        brand = "redroid",
        fingerprint = "redroid/redroid_arm64_only/redroid_arm64_only:15/BP1A:userdebug/test-keys",
      ),
    )
    assertTrue(
      XmusicGlass.isSoftwareRenderedDevice(
        hardware = "ranchu",
        brand = "google",
        fingerprint = "google/sdk_gphone64_arm64/emu64a:15/AE3A:userdebug/dev-keys",
      ),
    )
  }
}
