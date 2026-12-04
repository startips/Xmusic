package cn.toside.music.mobile.player.dsp

/**
 * Thread-safe DSP parameter store shared across the RN bridge and ExoPlayer audio thread.
 */
object XmusicDspConfig {
  val CENTER_FREQS_HZ: IntArray = intArrayOf(60, 230, 910, 3600, 14000)
  const val NUM_EQ_BANDS: Int = 5

  private val GAIN_NUMBER_REGEX = Regex("""([+-]?\d+(?:\.\d+)?)""")

  private val lock = Any()
  private var enabled: Boolean = false
  private var volumeNormEnabled: Boolean = false
  private val bandsMb: IntArray = intArrayOf(0, 0, 0, 0, 0)
  private var bassStrength: Int = 0
  private var loudnessGainMb: Int = 0
  private var trackReplayGainDb: Float = Float.NaN
  private var trackReplayPeak: Float = Float.NaN

  @Volatile
  private var configVersion: Int = 1

  @Volatile
  var onEnabledChanged: ((Boolean) -> Unit)? = null

  fun updateConfig(
    isEnabled: Boolean,
    nextBandsMb: IntArray?,
    nextBassStrength: Int,
    nextLoudnessGainMb: Int,
  ) {
    val activeChanged: Boolean
    val nextActive: Boolean
    synchronized(lock) {
      val prevActive = enabled || volumeNormEnabled
      enabled = isEnabled
      for (i in 0 until NUM_EQ_BANDS) {
        val v = if (nextBandsMb != null && i < nextBandsMb.size) nextBandsMb[i] else 0
        bandsMb[i] = v.coerceIn(-1500, 1500)
      }
      bassStrength = nextBassStrength.coerceIn(0, 1000)
      loudnessGainMb = nextLoudnessGainMb.coerceIn(0, 1200)
      configVersion++
      nextActive = enabled || volumeNormEnabled
      activeChanged = prevActive != nextActive
    }
    if (activeChanged) {
      onEnabledChanged?.invoke(nextActive)
    }
  }

  fun updateVolumeNorm(isNormEnabled: Boolean) {
    val activeChanged: Boolean
    val nextActive: Boolean
    synchronized(lock) {
      if (volumeNormEnabled == isNormEnabled) return
      val prevActive = enabled || volumeNormEnabled
      volumeNormEnabled = isNormEnabled
      configVersion++
      nextActive = enabled || volumeNormEnabled
      activeChanged = prevActive != nextActive
    }
    if (activeChanged) {
      onEnabledChanged?.invoke(nextActive)
    }
  }

  fun setTrackReplayGain(gainDb: Float, peak: Float) {
    synchronized(lock) {
      trackReplayGainDb = if (gainDb.isFinite()) gainDb.coerceIn(-18f, 12f) else Float.NaN
      trackReplayPeak = if (peak.isFinite() && peak > 0.001f) peak.coerceIn(0.001f, 10f) else Float.NaN
      configVersion++
    }
  }

  fun clearTrackReplayGain() {
    synchronized(lock) {
      if (trackReplayGainDb.isNaN() && trackReplayPeak.isNaN()) return
      trackReplayGainDb = Float.NaN
      trackReplayPeak = Float.NaN
      configVersion++
    }
  }

  fun getConfigVersion(): Int = configVersion

  fun isEnabled(): Boolean = synchronized(lock) { enabled }

  fun isVolumeNormEnabled(): Boolean = synchronized(lock) { volumeNormEnabled }

  fun isDspActive(): Boolean = synchronized(lock) { enabled || volumeNormEnabled }

  fun copySnapshot(
    bandsOut: IntArray?,
    extraOut: IntArray?,
    replayOut: FloatArray? = null,
  ): Int {
    synchronized(lock) {
      if (bandsOut != null) {
        val copyLen = minOf(bandsOut.size, NUM_EQ_BANDS)
        System.arraycopy(bandsMb, 0, bandsOut, 0, copyLen)
      }
      if (extraOut != null) {
        if (extraOut.size >= 3) {
          extraOut[0] = if (enabled) 1 else 0
          extraOut[1] = bassStrength
          extraOut[2] = loudnessGainMb
        }
        if (extraOut.size >= 4) {
          extraOut[3] = if (volumeNormEnabled) 1 else 0
        }
      }
      if (replayOut != null && replayOut.size >= 2) {
        replayOut[0] = trackReplayGainDb
        replayOut[1] = trackReplayPeak
      }
      return configVersion
    }
  }

  fun parseReplayGainDb(raw: String?): Float {
    val text = raw?.trim() ?: return Float.NaN
    val match = GAIN_NUMBER_REGEX.find(text) ?: return Float.NaN
    val value = match.groupValues[1].toFloatOrNull() ?: return Float.NaN
    return if (value.isFinite()) value.coerceIn(-18f, 12f) else Float.NaN
  }

  fun parseReplayPeak(raw: String?): Float {
    val value = raw?.trim()?.toFloatOrNull() ?: return Float.NaN
    if (!value.isFinite() || value <= 0.001f || value > 10f) return Float.NaN
    return value
  }

  fun parseR128GainDb(raw: String?): Float {
    val q78 = raw?.trim()?.toIntOrNull() ?: return Float.NaN
    // R128_TRACK_GAIN is Q7.8 fixed-point referenced to -23 LUFS; shift +5 dB to match ReplayGain (-18 LUFS).
    val db = (q78 / 256.0f) + 5.0f
    return if (db.isFinite()) db.coerceIn(-18f, 12f) else Float.NaN
  }
}
