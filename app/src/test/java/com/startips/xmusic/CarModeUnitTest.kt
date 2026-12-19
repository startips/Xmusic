package com.startips.xmusic

import android.view.KeyEvent
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.ui.theme.computeCarDisplayScale
import com.startips.xmusic.ui.theme.resolveHorizontalLayout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarModeUnitTest {

  @Test
  fun carSettingsPersistClampAndStayLocalOnlyAcrossSync() {
    val custom = AppSettings(
      carMode = true,
      carUiScalePercent = 220, // above max -> clamped to 160
      carKeepScreenOn = false,
      carIgnoreAudioFocus = true,
    )
    val raw = SettingsRepository.mergeSettingsJson(null, custom)
    val parsed = SettingsRepository.parseSettingsJson(raw)
    assertTrue(parsed.carMode)
    assertEquals(SettingsRepository.CAR_UI_SCALE_MAX_PERCENT, parsed.carUiScalePercent)
    assertFalse(parsed.carKeepScreenOn)
    assertTrue(parsed.carIgnoreAudioFocus)

    val low = SettingsRepository.parseSettingsJson(
      """{"car.mode":true,"car.uiScalePercent":40}""",
    )
    assertEquals(SettingsRepository.CAR_UI_SCALE_MIN_PERCENT, low.carUiScalePercent)

    val syncExport = SettingsRepository.exportSyncableSettingsJson(raw, includeApiSource = true)
    assertFalse(syncExport.has("car.mode"))
    assertFalse(syncExport.has("car.uiScalePercent"))
    assertFalse(syncExport.has("car.keepScreenOn"))
    assertFalse(syncExport.has("car.ignoreAudioFocus"))

    val remote = JSONObject().apply {
      put("car.mode", false)
      put("car.uiScalePercent", 100)
      put("car.keepScreenOn", true)
      put("car.ignoreAudioFocus", false)
      put("common.themeMode", "dark")
    }
    val mergedRaw = SettingsRepository.mergeRemoteSettingsPreservingLocal(
      currentRawJson = raw,
      remoteObj = remote,
      includeApiSource = false,
    )
    val merged = SettingsRepository.parseSettingsJson(mergedRaw)
    assertTrue(merged.carMode)
    assertEquals(160, merged.carUiScalePercent)
    assertFalse(merged.carKeepScreenOn)
    assertTrue(merged.carIgnoreAudioFocus)
  }

  @Test
  fun carDisplayScaleAndZeekr7xHorizontalLayoutRemainStableAcrossScales() {
    assertEquals(1.0f, computeCarDisplayScale(carMode = false, scalePercent = 140), 0.0001f)
    assertEquals(1.25f, computeCarDisplayScale(carMode = true, scalePercent = 125), 0.0001f)
    assertEquals(0.85f, computeCarDisplayScale(carMode = true, scalePercent = 50), 0.0001f)
    assertEquals(1.60f, computeCarDisplayScale(carMode = true, scalePercent = 200), 0.0001f)

    // ZEEKR 7X 3200x1920 @ 480dpi (1066x640dp), 2560x1536 @ 400dpi (1024x614dp),
    // and Zeekr container 1920x1152 @ 320dpi (960x576dp) across all car scale steps (85%..160%)
    val baseViewports = listOf(
      1066f to 640f,
      1024f to 614f,
      960f to 576f,
      800f to 480f,
    )
    val scales = listOf(85, 100, 115, 125, 140, 155, 160)
    for ((w, h) in baseViewports) {
      for (pct in scales) {
        val factor = computeCarDisplayScale(carMode = true, scalePercent = pct)
        assertTrue(
          "Expected horizontal car layout for ${w}x${h}dp @ $pct%",
          resolveHorizontalLayout(w / factor, h / factor, carMode = true),
        )
      }
    }

    // Standard phone portrait stays vertical even if carMode is accidentally enabled
    assertFalse(resolveHorizontalLayout(412f, 915f, carMode = false))
    assertFalse(resolveHorizontalLayout(330f, 732f, carMode = true))

    // Non-car threshold unchanged for phones/tablets
    assertFalse(resolveHorizontalLayout(580f, 400f, carMode = false))
    assertTrue(resolveHorizontalLayout(800f, 500f, carMode = false))
  }

  @Test
  fun hardwareMediaKeyResolutionCoversSteeringWheelControls() {
    assertEquals("toggle", MainActivity.resolveMediaKeyAction(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
    assertEquals("toggle", MainActivity.resolveMediaKeyAction(KeyEvent.KEYCODE_HEADSETHOOK))
    assertEquals("play", MainActivity.resolveMediaKeyAction(KeyEvent.KEYCODE_MEDIA_PLAY))
    assertEquals("pause", MainActivity.resolveMediaKeyAction(KeyEvent.KEYCODE_MEDIA_PAUSE))
    assertEquals("stop", MainActivity.resolveMediaKeyAction(KeyEvent.KEYCODE_MEDIA_STOP))
    assertEquals("next", MainActivity.resolveMediaKeyAction(KeyEvent.KEYCODE_MEDIA_NEXT))
    assertEquals("previous", MainActivity.resolveMediaKeyAction(KeyEvent.KEYCODE_MEDIA_PREVIOUS))
    assertNull(MainActivity.resolveMediaKeyAction(KeyEvent.KEYCODE_VOLUME_UP))
    assertNull(MainActivity.resolveMediaKeyAction(KeyEvent.KEYCODE_BACK))
  }
}
