package cn.toside.music.mobile

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import cn.toside.music.mobile.artwork.CoverArtworkRepository
import cn.toside.music.mobile.data.dsp.AudioEffectsRepository
import cn.toside.music.mobile.data.dsp.EqCustomProfile
import cn.toside.music.mobile.player.dsp.XmusicDspAudioProcessor
import cn.toside.music.mobile.player.dsp.XmusicDspConfig
import cn.toside.music.mobile.ui.screen.home.SearchMode
import cn.toside.music.mobile.ui.screen.home.SearchViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class Batch4P2P3FixesUnitTest {

  @OptIn(UnstableApi::class)
  @Test
  fun dspAudioProcessor_precomputedReplayGainAttenuatesPcmCleanlyWithoutClipping() {
    val proc = XmusicDspAudioProcessor.createForTest()
    val sr = 44100
    val ch = 2
    val frames = 4410 // 100ms, enough for 40ms slew + 10ms de-click ramp
    fun makeSineBuffer(): ByteBuffer {
      val buf = ByteBuffer.allocate(frames * ch * 2).order(ByteOrder.nativeOrder())
      for (f in 0 until frames) {
        val v = (sin(2.0 * PI * 440.0 * f / sr) * 16000.0).toInt().toShort()
        buf.putShort(v)
        buf.putShort(v)
      }
      buf.flip()
      return buf
    }

    fun measureTailRms(out: ByteBuffer): Double {
      out.order(ByteOrder.nativeOrder())
      val totalSamples = out.remaining() / 2
      val skip = totalSamples / 2
      var sumSq = 0.0
      var count = 0
      for (i in 0 until totalSamples) {
        val s = out.short.toInt()
        assertTrue("Sample out of 16-bit range", s in -32768..32767)
        if (i >= skip) {
          sumSq += s.toDouble() * s.toDouble()
          count++
        }
      }
      return sqrt(sumSq / count.coerceAtLeast(1))
    }

    try {
      // 1. Unity bypass
      XmusicDspConfig.updateConfig(false, intArrayOf(0, 0, 0, 0, 0), 0, 0)
      XmusicDspConfig.updateVolumeNorm(false)
      XmusicDspConfig.clearTrackReplayGain()
      proc.configure(AudioFormat(sr, ch, C.ENCODING_PCM_16BIT))
      proc.flush()
      proc.queueInput(makeSineBuffer())
      val bypassRms = measureTailRms(proc.output)

      // 2. ReplayGain -6 dB (~0.5x amplitude)
      XmusicDspConfig.updateVolumeNorm(true)
      XmusicDspConfig.setTrackReplayGain(-6.0f, 0.9f)
      proc.flush()
      // Feed two 100ms chunks so fastNormSlew (40ms) converges near 0.5x
      proc.queueInput(makeSineBuffer())
      proc.output
      proc.queueInput(makeSineBuffer())
      val attenuatedRms = measureTailRms(proc.output)

      val ratio = attenuatedRms / bypassRms
      assertTrue("Expected ~0.5x ReplayGain attenuation ratio, got $ratio", ratio in 0.42..0.58)
      assertTrue("Output RMS must stay positive and finite", attenuatedRms.isFinite() && attenuatedRms > 1000.0)
    } finally {
      XmusicDspConfig.updateConfig(false, intArrayOf(0, 0, 0, 0, 0), 0, 0)
      XmusicDspConfig.updateVolumeNorm(false)
      XmusicDspConfig.clearTrackReplayGain()
      proc.reset()
    }
  }

  @Test
  fun searchViewModel_statefulTransitionsWorkWithoutAndroidContext() {
    val vm = SearchViewModel(
      browseCacheProvider = { null },
      sdkRegistryProvider = { null },
      searchHistoryProvider = { null },
      autoLoadHotWords = false,
    )
    assertEquals("all", vm.uiState.value.selectedSource)
    assertEquals(SearchMode.MUSIC, vm.uiState.value.searchMode)

    vm.onQueryChange("Jay Chou")
    assertEquals("Jay Chou", vm.uiState.value.query)

    vm.selectSource("wy")
    assertEquals("wy", vm.uiState.value.selectedSource)

    vm.selectMode(SearchMode.SONGLIST)
    assertEquals(SearchMode.SONGLIST, vm.uiState.value.searchMode)

    vm.clearSearch()
    assertEquals("", vm.uiState.value.query)
    assertEquals("", vm.uiState.value.submittedQuery)
    assertTrue(vm.uiState.value.results.isEmpty())
    assertTrue(vm.uiState.value.playlistResults.isEmpty())
  }

  @Test
  fun coverArtworkRepository_computeInSampleSize_downsamplesByPowersOfTwo() {
    assertEquals(1, CoverArtworkRepository.computeInSampleSize(48, 48, 64))
    assertEquals(1, CoverArtworkRepository.computeInSampleSize(64, 64, 64))
    assertEquals(16, CoverArtworkRepository.computeInSampleSize(1024, 1024, 64))
    assertEquals(2, CoverArtworkRepository.computeInSampleSize(512, 512, 192))
  }

  @Test
  fun dspAndAudioEffectsRepository_alignLoudnessClampTo1200Mb() {
    val serialized = AudioEffectsRepository.serializeProfilesJson(
      existingRaw = null,
      profiles = listOf(
        EqCustomProfile(
          id = "custom_1",
          name = "Loud",
          bands = listOf(0, 0, 0, 0, 0),
          bassBoost = 500,
          loudnessGain = 1500,
          updatedAt = 1L,
        ),
      ),
    )
    val parsed = AudioEffectsRepository.parseProfilesJson(serialized)
    assertEquals(1, parsed.size)
    assertEquals(1200, parsed.first().loudnessGain)

    val bands = IntArray(5)
    val extra = IntArray(4)
    val replay = FloatArray(2)
    try {
      XmusicDspConfig.updateConfig(true, intArrayOf(0, 0, 0, 0, 0), 500, 1500)
      XmusicDspConfig.copySnapshot(bands, extra, replay)
      assertEquals(1200, extra[2])
    } finally {
      XmusicDspConfig.updateConfig(false, intArrayOf(0, 0, 0, 0, 0), 0, 0)
    }
  }
}
