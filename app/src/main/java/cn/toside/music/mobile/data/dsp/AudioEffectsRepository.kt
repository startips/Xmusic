package cn.toside.music.mobile.data.dsp

import androidx.compose.runtime.Immutable
import cn.toside.music.mobile.data.storage.SettingsRepository
import cn.toside.music.mobile.player.dsp.XmusicDspConfig
import cn.toside.music.mobile.storage.XmusicStorageEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

@Immutable
data class EqCustomProfile(
  val id: String,
  val name: String,
  val bands: List<Int>,
  val bassBoost: Int,
  val loudnessGain: Int,
  val updatedAt: Long,
)

@Immutable
data class AudioEffectsState(
  val enabled: Boolean = false,
  val presetId: String = "flat",
  val bands: List<Int> = listOf(0, 0, 0, 0, 0),
  val bassBoost: Int = 0,
  val loudnessGain: Int = 0,
  val volumeNorm: Boolean = false,
  val customProfiles: List<EqCustomProfile> = emptyList(),
)

/**
 * Manages built-in/custom EQ profiles, synchronizes `@setting_v1` + `@xmusic_eq_profiles_v1`,
 * and pushes live float parameters directly into [XmusicDspConfig].
 */
class AudioEffectsRepository(
  private val storageEngine: XmusicStorageEngine,
  private val settingsRepository: SettingsRepository,
  private val scope: CoroutineScope,
) {
  companion object {
    const val KEY_PROFILES = "@xmusic_eq_profiles_v1"

    val CENTER_FREQS_HZ: List<Int> = listOf(60, 230, 910, 3600, 14000)

    val BUILTIN_PRESETS: Map<String, List<Int>> = linkedMapOf(
      "flat" to listOf(0, 0, 0, 0, 0),
      "pop" to listOf(-100, 280, 450, 180, -120),
      "rock" to listOf(480, 260, -140, 320, 500),
      "classical" to listOf(420, 260, -160, 340, 420),
      "jazz" to listOf(360, 180, -140, 220, 440),
      "vocal" to listOf(-220, 120, 520, 380, 80),
      "bass" to listOf(680, 450, 60, -80, -120),
    )

    internal fun clampBands(raw: List<Int>): List<Int> {
      return List(5) { idx -> raw.getOrElse(idx) { 0 }.coerceIn(-1500, 1500) }
    }

    internal fun parseProfilesJson(raw: String?): List<EqCustomProfile> {
      if (raw.isNullOrBlank()) return emptyList()
      return try {
        val root = JSONObject(raw)
        val arr = root.optJSONArray("customProfiles") ?: return emptyList()
        buildList(arr.length()) {
          for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            val name = obj.optString("name", "").trim()
            if (id.isEmpty() || name.isEmpty()) continue
            val bArr = obj.optJSONArray("bands")
            val bands = if (bArr != null && bArr.length() == 5) {
              List(5) { idx -> bArr.optInt(idx, 0).coerceIn(-1500, 1500) }
            } else {
              listOf(0, 0, 0, 0, 0)
            }
            add(
              EqCustomProfile(
                id = id,
                name = name,
                bands = bands,
                bassBoost = obj.optInt("bassBoost", 0).coerceIn(0, 1000),
                loudnessGain = obj.optInt("loudnessGain", 0).coerceIn(0, 1500),
                updatedAt = obj.optLong("updatedAt", 0L),
              ),
            )
          }
        }
      } catch (_: Exception) {
        emptyList()
      }
    }

    internal fun serializeProfilesJson(existingRaw: String?, profiles: List<EqCustomProfile>): String {
      val root = try {
        if (existingRaw.isNullOrBlank()) JSONObject() else JSONObject(existingRaw)
      } catch (_: Exception) {
        JSONObject()
      }
      val arr = JSONArray()
      for (p in profiles) {
        val bandsArr = JSONArray().apply { clampBands(p.bands).forEach { put(it) } }
        arr.put(JSONObject().apply {
          put("id", p.id)
          put("name", p.name)
          put("bands", bandsArr)
          put("bassBoost", p.bassBoost.coerceIn(0, 1000))
          put("loudnessGain", p.loudnessGain.coerceIn(0, 1500))
          put("updatedAt", p.updatedAt)
        })
      }
      root.put("customProfiles", arr)
      if (!root.has("deviceProfiles")) root.put("deviceProfiles", JSONObject())
      return root.toString()
    }
  }

  private val writeLock = Any()
  private val _state = MutableStateFlow(buildInitialState())
  val state: StateFlow<AudioEffectsState> = _state.asStateFlow()

  init {
    pushToNativeDsp(_state.value)
    scope.launch {
      settingsRepository.settings.collect { s ->
        val next = _state.value.copy(
          enabled = s.eqEnabled,
          presetId = s.eqPreset,
          bands = clampBands(s.eqBands),
          bassBoost = s.bassBoost.coerceIn(0, 1000),
          loudnessGain = s.loudnessGain.coerceIn(0, 1500),
          volumeNorm = s.volumeNorm,
        )
        if (next != _state.value) {
          _state.value = next
          pushToNativeDsp(next)
        }
      }
    }
  }

  private fun buildInitialState(): AudioEffectsState {
    val s = settingsRepository.settings.value
    val profiles = parseProfilesJson(storageEngine.getItem(KEY_PROFILES))
    return AudioEffectsState(
      enabled = s.eqEnabled,
      presetId = s.eqPreset,
      bands = clampBands(s.eqBands),
      bassBoost = s.bassBoost.coerceIn(0, 1000),
      loudnessGain = s.loudnessGain.coerceIn(0, 1500),
      volumeNorm = s.volumeNorm,
      customProfiles = profiles,
    )
  }

  private fun pushToNativeDsp(st: AudioEffectsState) {
    XmusicDspConfig.updateConfig(
      isEnabled = st.enabled,
      nextBandsMb = clampBands(st.bands).toIntArray(),
      nextBassStrength = st.bassBoost.coerceIn(0, 1000),
      nextLoudnessGainMb = st.loudnessGain.coerceIn(0, 1500),
    )
    XmusicDspConfig.updateVolumeNorm(st.volumeNorm)
  }

  fun setEnabled(enabled: Boolean) {
    settingsRepository.update { it.copy(eqEnabled = enabled) }
  }

  fun setVolumeNorm(enabled: Boolean) {
    settingsRepository.update { it.copy(volumeNorm = enabled) }
  }

  fun selectPreset(presetId: String) {
    val builtin = BUILTIN_PRESETS[presetId]
    if (builtin != null) {
      settingsRepository.update {
        it.copy(
          eqEnabled = true,
          eqPreset = presetId,
          eqBands = builtin,
          bassBoost = if (presetId == "flat") 0 else it.bassBoost,
          loudnessGain = if (presetId == "flat") 0 else it.loudnessGain,
        )
      }
      return
    }
    val custom = _state.value.customProfiles.firstOrNull { it.id == presetId } ?: return
    settingsRepository.update {
      it.copy(
        eqEnabled = true,
        eqPreset = custom.id,
        eqBands = clampBands(custom.bands),
        bassBoost = custom.bassBoost.coerceIn(0, 1000),
        loudnessGain = custom.loudnessGain.coerceIn(0, 1500),
      )
    }
  }

  fun updateBand(index: Int, millibels: Int) {
    if (index !in 0 until 5) return
    val clamped = millibels.coerceIn(-1500, 1500)
    settingsRepository.update { current ->
      val nextBands = clampBands(current.eqBands).toMutableList()
      nextBands[index] = clamped
      current.copy(
        eqEnabled = true,
        eqPreset = "custom",
        eqBands = nextBands,
      )
    }
  }

  fun updateBassBoost(strength: Int) {
    val clamped = strength.coerceIn(0, 1000)
    settingsRepository.update {
      it.copy(
        eqEnabled = true,
        bassBoost = clamped,
      )
    }
  }

  fun updateLoudnessGain(millibels: Int) {
    val clamped = millibels.coerceIn(0, 1500)
    settingsRepository.update {
      it.copy(
        eqEnabled = true,
        loudnessGain = clamped,
      )
    }
  }

  fun saveCustomProfile(name: String): EqCustomProfile? {
    val clean = name.trim()
    if (clean.isEmpty()) return null
    val cur = _state.value
    val existing = cur.customProfiles.firstOrNull { it.name.equals(clean, ignoreCase = true) }
    val profile = EqCustomProfile(
      id = existing?.id ?: "custom_${UUID.randomUUID().toString().replace("-", "").take(10)}",
      name = clean,
      bands = clampBands(cur.bands),
      bassBoost = cur.bassBoost.coerceIn(0, 1000),
      loudnessGain = cur.loudnessGain.coerceIn(0, 1500),
      updatedAt = System.currentTimeMillis(),
    )
    val nextList = (cur.customProfiles.filterNot { it.id == profile.id } + profile)
      .sortedByDescending { it.updatedAt }
    _state.value = cur.copy(customProfiles = nextList, presetId = profile.id)
    settingsRepository.update { it.copy(eqPreset = profile.id) }
    persistProfiles(nextList)
    return profile
  }

  fun deleteCustomProfile(id: String) {
    val cur = _state.value
    val nextList = cur.customProfiles.filterNot { it.id == id }
    val nextPreset = if (cur.presetId == id) "custom" else cur.presetId
    _state.value = cur.copy(customProfiles = nextList, presetId = nextPreset)
    if (cur.presetId == id) {
      settingsRepository.update { it.copy(eqPreset = "custom") }
    }
    persistProfiles(nextList)
  }

  fun reloadFromStorage() {
    val profiles = parseProfilesJson(storageEngine.getItem(KEY_PROFILES))
    val s = settingsRepository.settings.value
    val next = AudioEffectsState(
      enabled = s.eqEnabled,
      presetId = s.eqPreset,
      bands = clampBands(s.eqBands),
      bassBoost = s.bassBoost.coerceIn(0, 1000),
      loudnessGain = s.loudnessGain.coerceIn(0, 1500),
      volumeNorm = s.volumeNorm,
      customProfiles = profiles,
    )
    _state.value = next
    pushToNativeDsp(next)
  }

  private fun persistProfiles(profiles: List<EqCustomProfile>) {
    scope.launch(Dispatchers.IO) {
      synchronized(writeLock) {
        val raw = storageEngine.getItem(KEY_PROFILES)
        storageEngine.setItem(KEY_PROFILES, serializeProfilesJson(raw, profiles))
      }
    }
  }
}
