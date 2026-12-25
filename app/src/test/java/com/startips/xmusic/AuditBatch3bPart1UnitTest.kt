package com.startips.xmusic

import com.startips.xmusic.core.util.PowerSaveMonitor
import com.startips.xmusic.data.dsp.AudioEffectsRepository
import com.startips.xmusic.data.dsp.AudioEffectsState
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.playback.PlayMode
import com.startips.xmusic.playback.PlaybackManager
import com.startips.xmusic.playback.PlaybackRecoveryStore
import com.startips.xmusic.playback.lyric.LyricLine
import com.startips.xmusic.playback.lyric.LyricPlayer
import com.startips.xmusic.playback.session.XmusicMediaNotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditBatch3bPart1UnitTest {

  private fun track(id: String, durationSec: Double = 180.0) = MusicTrack(
    id = id,
    songId = id,
    source = "wy",
    name = "Song $id",
    singer = "Artist",
    albumName = "",
    durationSec = durationSec,
  )

  @Test
  fun playProgress_roundTripAndTrackIdMatchingRestore() {
    val progress = PlaybackManager.Companion.SavedPlayProgress(
      trackId = "wy_42",
      positionSec = 95.5,
      durationSec = 240.0,
    )
    val parsed = PlaybackManager.parsePlayProgress(PlaybackManager.serializePlayProgress(progress))
    assertNotNull(parsed)
    assertEquals("wy_42", parsed!!.trackId)
    assertEquals(95.5, parsed.positionSec, 0.001)
    assertEquals(240.0, parsed.durationSec, 0.001)

    // Malformed / negative / NaN guards
    assertNull(PlaybackManager.parsePlayProgress(null))
    assertNull(PlaybackManager.parsePlayProgress("not json"))
    assertNull(PlaybackManager.parsePlayProgress("""{"trackId":""}"""))
    val clamped = PlaybackManager.parsePlayProgress("""{"trackId":"wy_1","positionSec":-5,"durationSec":-10}""")!!
    assertEquals(0.0, clamped.positionSec, 0.001)
    assertEquals(0.0, clamped.durationSec, 0.001)

    val t = track("wy_42", durationSec = 180.0)
    val session = PlaybackManager.Companion.SavedPlaySession(
      queue = listOf(t),
      currentIndex = 0,
      playMode = PlayMode.LIST_LOOP,
      positionSec = 12.0,
      durationSec = 180.0,
      activeQuality = "320k",
      resolvedSource = "wy",
    )

    // Matching trackId overrides session position & duration
    val (matchedPos, matchedDur) = PlaybackManager.resolveRestoredPositionAndDuration(session, t, parsed)
    assertEquals(95.5, matchedPos, 0.001)
    assertEquals(240.0, matchedDur, 0.001)

    // Mismatched trackId falls back to session values
    val other = PlaybackManager.Companion.SavedPlayProgress("wy_other", 77.0, 300.0)
    val (fallbackPos, fallbackDur) = PlaybackManager.resolveRestoredPositionAndDuration(session, t, other)
    assertEquals(12.0, fallbackPos, 0.001)
    assertEquals(180.0, fallbackDur, 0.001)

    // Null progress falls back to legacy session values
    val (legacyPos, legacyDur) = PlaybackManager.resolveRestoredPositionAndDuration(session, t, null)
    assertEquals(12.0, legacyPos, 0.001)
    assertEquals(180.0, legacyDur, 0.001)
  }

  @Test
  fun resolveEffectiveDurationMs_prefersDecodedPlayerDurationWhenActive() {
    // Trial preview (30s decoded) beats catalog duration (240s) when active & not switching
    assertEquals(
      30_000L,
      XmusicMediaNotificationManager.resolveEffectiveDurationMs(
        explicitDurationMs = 240_000L,
        playerDurationMs = 30_000L,
        isSwitchingTrack = false,
        hasActiveTrack = true,
      ),
    )
    // Falls back to catalog duration while switching or when decoded duration unavailable
    assertEquals(
      240_000L,
      XmusicMediaNotificationManager.resolveEffectiveDurationMs(
        explicitDurationMs = 240_000L,
        playerDurationMs = 30_000L,
        isSwitchingTrack = true,
        hasActiveTrack = true,
      ),
    )
    assertEquals(
      240_000L,
      XmusicMediaNotificationManager.resolveEffectiveDurationMs(
        explicitDurationMs = 240_000L,
        playerDurationMs = 0L,
        isSwitchingTrack = false,
        hasActiveTrack = true,
      ),
    )
  }

  @Test
  fun lyricPlayer_fourPlusDecimalDigitsNoPhantomLinesAndTreeMapTranslation() {
    val parsed = ArrayList<LyricLine>()
    val player = object : LyricPlayer() {
      override fun onSetLyric(lines: List<LyricLine>) {
        parsed.clear()
        parsed.addAll(lines)
      }
    }
    player.setLyric(
      "[00:12.3456]Hello\n[00:15.345678]World\n[00:20.000]Third",
      listOf("[00:12.380]你好\n[00:15.300]世界\n[00:21.500]忽略过远翻译"),
    )
    assertEquals(3, parsed.size)
    assertEquals(12_345, parsed[0].time)
    assertEquals("Hello", parsed[0].text)
    assertEquals(listOf("你好"), parsed[0].extendedLyrics)
    assertEquals(15_345, parsed[1].time)
    assertEquals("World", parsed[1].text)
    assertEquals(listOf("世界"), parsed[1].extendedLyrics)
    assertEquals(20_000, parsed[2].time)
    assertTrue(parsed[2].extendedLyrics.isEmpty())
  }

  @Test
  fun lyricPlayer_treeMapTranslationHandlesLargeLyricSet() {
    val main = StringBuilder()
    val trans = StringBuilder()
    for (i in 0 until 1000) {
      val mm = i / 60
      val ss = i % 60
      main.append(String.format("[%02d:%02d.00]Line %d\n", mm, ss, i))
      trans.append(String.format("[%02d:%02d.04]Trans %d\n", mm, ss, i))
    }
    val parsed = ArrayList<LyricLine>()
    val player = object : LyricPlayer() {
      override fun onSetLyric(lines: List<LyricLine>) {
        parsed.clear()
        parsed.addAll(lines)
      }
    }
    player.setLyric(main.toString(), listOf(trans.toString()))
    assertEquals(1000, parsed.size)
    assertEquals(listOf("Trans 0"), parsed[0].extendedLyrics)
    assertEquals(listOf("Trans 999"), parsed[999].extendedLyrics)
  }

  @Test
  fun lyricPlayer_setPlaybackRatePreservesAudioPositionWithoutOffsetDrift() {
    var fakeNowMs = 1_000L
    val playedIndices = ArrayList<Int>()
    val player = object : LyricPlayer() {
      override fun getNow(): Long = fakeNowMs
      override fun onPlay(lineNum: Int) {
        playedIndices.add(lineNum)
      }
    }
    player.setLyric(
      "[offset:500]\n[00:00.00]Start\n[01:00.00]OneMin\n[01:30.00]NinetySec\n[02:00.00]TwoMin",
      null,
    )
    player.play(0)
    assertEquals(0, playedIndices.last())

    // Advance 60 seconds at 1.0x -> audio time is 60s (with +500ms offset + 150ms = 60.65s -> line 1)
    fakeNowMs = 61_000L
    player.setPlaybackRate(2.0f)
    // Must stay at line 1 (OneMin), NOT jump to line 3 (TwoMin, 120s)!
    assertEquals(1, playedIndices.last())

    // Repeated rate changes at same instant must not drift forward due to tagOffset/offset
    player.setPlaybackRate(1.5f)
    player.setPlaybackRate(1.0f)
    assertEquals(1, playedIndices.last())
  }

  @Test
  fun powerSaveMonitor_stateFlowAndListenersReactWithoutDuplicates() {
    val events = ArrayList<Boolean>()
    PowerSaveMonitor.updateForTest(false)

    val field = PowerSaveMonitor::class.java.getDeclaredField("_powerSaveMode")
    field.isAccessible = true
    @Suppress("UNCHECKED_CAST")
    val flow = field.get(PowerSaveMonitor) as kotlinx.coroutines.flow.MutableStateFlow<Boolean>
    val listenersField = PowerSaveMonitor::class.java.getDeclaredField("listeners")
    listenersField.isAccessible = true
    @Suppress("UNCHECKED_CAST")
    val listeners = listenersField.get(PowerSaveMonitor) as java.util.concurrent.CopyOnWriteArraySet<(Boolean) -> Unit>
    val cb: (Boolean) -> Unit = { events.add(it) }
    listeners.add(cb)
    try {
      PowerSaveMonitor.updateForTest(true)
      PowerSaveMonitor.updateForTest(true) // duplicate should not notify again
      PowerSaveMonitor.updateForTest(false)
      assertFalse(flow.value)
      assertEquals(listOf(true, false), events)
    } finally {
      listeners.remove(cb)
    }
  }

  @Test
  fun playbackManager_computePollIntervalThrottlesScreenOff() {
    assertEquals(200L, PlaybackManager.computePollIntervalMs(isScreenInteractive = true, showBluetoothLyric = false, hasLyrics = true))
    assertEquals(500L, PlaybackManager.computePollIntervalMs(isScreenInteractive = false, showBluetoothLyric = true, hasLyrics = true))
    assertEquals(2_000L, PlaybackManager.computePollIntervalMs(isScreenInteractive = false, showBluetoothLyric = true, hasLyrics = false))
    assertEquals(2_000L, PlaybackManager.computePollIntervalMs(isScreenInteractive = false, showBluetoothLyric = false, hasLyrics = true))
  }

  @Test
  fun audioEffectsRepository_mergePendingSliderSettingsFlushesOnToggle() {
    val base = AppSettings(
      eqEnabled = false,
      eqPreset = "flat",
      eqBands = listOf(0, 0, 0, 0, 0),
      bassBoost = 0,
      loudnessGain = 0,
      volumeNorm = false,
    )
    val state = AudioEffectsState(
      enabled = true,
      presetId = "custom",
      bands = listOf(300, 100, -200, 400, 500),
      bassBoost = 350,
      loudnessGain = 200,
      volumeNorm = false,
    )
    val flushed = AudioEffectsRepository.mergePendingSliderSettings(
      base = base,
      state = state,
      hasPendingSlider = true,
      enabledOverride = false,
      volumeNormOverride = true,
    )
    assertFalse(flushed.eqEnabled)
    assertTrue(flushed.volumeNorm)
    assertEquals("custom", flushed.eqPreset)
    assertEquals(listOf(300, 100, -200, 400, 500), flushed.eqBands)
    assertEquals(350, flushed.bassBoost)
    assertEquals(200, flushed.loudnessGain)

    val untouched = AudioEffectsRepository.mergePendingSliderSettings(
      base = base,
      state = state,
      hasPendingSlider = false,
      enabledOverride = true,
    )
    assertTrue(untouched.eqEnabled)
    assertEquals("flat", untouched.eqPreset)
    assertEquals(listOf(0, 0, 0, 0, 0), untouched.eqBands)
  }

  @Test
  fun playbackRecoveryStore_clearsStaleDurationOnTrackChange() {
    assertEquals(0L, PlaybackRecoveryStore.resolveStoredTrackDurationMs(0L, 240_000L, isSameTrack = false))
    assertEquals(185_000L, PlaybackRecoveryStore.resolveStoredTrackDurationMs(185_000L, 240_000L, isSameTrack = false))
    assertEquals(240_000L, PlaybackRecoveryStore.resolveStoredTrackDurationMs(0L, 240_000L, isSameTrack = true))
    assertEquals(199_000L, PlaybackRecoveryStore.resolveStoredTrackDurationMs(199_000L, 240_000L, isSameTrack = true))
  }
}
