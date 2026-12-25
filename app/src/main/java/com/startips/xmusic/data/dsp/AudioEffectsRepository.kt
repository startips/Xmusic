package com.startips.xmusic.data.dsp

import androidx.compose.runtime.Immutable
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.playback.dsp.XmusicDspConfig
import com.startips.xmusic.data.storage.XmusicStorageEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
                loudnessGain = obj.optInt("loudnessGain", 0).coerceIn(0, 1200),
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
          put("loudnessGain", p.loudnessGain.coerceIn(0, 1200))
          put("updatedAt", p.updatedAt)
        })
      }
      root.put("customProfiles", arr)
      if (!root.has("deviceProfiles")) root.put("deviceProfiles", JSONObject())
      return root.toString()
    }

    internal fun mergePendingSliderSettings(
      base: AppSettings,
      state: AudioEffectsState,
      hasPendingSlider: Boolean,
      enabledOverride: Boolean? = null,
      volumeNormOverride: Boolean? = null,
      presetOverride: String? = null,
    ): AppSettings {
      val withSlider = if (hasPendingSlider) {
        base.copy(
          eqEnabled = state.enabled,
          eqPreset = state.presetId,
          eqBands = clampBands(state.bands),
          bassBoost = state.bassBoost.coerceIn(0, 1000),
          loudnessGain = state.loudnessGain.coerceIn(0, 1200),
        )
      } else {
        base
      }
      return withSlider.copy(
        eqEnabled = enabledOverride ?: withSlider.eqEnabled,
        volumeNorm = volumeNormOverride ?: withSlider.volumeNorm,
        eqPreset = presetOverride ?: withSlider.eqPreset,
      )
    }
  }

  private val writeLock = Any()
  private var profilesMutated = false
  private var sliderPersistJob: Job? = null
  private val _state = MutableStateFlow(buildInitialStateFromSettings())
  val state: StateFlow<AudioEffectsState> = _state.asStateFlow()

  @Volatile
  var onLocalProfilesMutated: (() -> Unit)? = null

  init {
    pushToNativeDsp(_state.value)
    scope.launch(storageEngine.ioWriteDispatcher) {
      val profiles = parseProfilesJson(runCatching { storageEngine.getItem(KEY_PROFILES) }.getOrNull())
      synchronized(writeLock) {
        if (!profilesMutated) {
          _state.update { it.copy(customProfiles = profiles) }
        }
      }
    }
    scope.launch {
      settingsRepository.settings.collect { s ->
        if (sliderPersistJob?.isActive == true) return@collect
        var changed: AudioEffectsState? = null
        _state.update { cur ->
          val next = cur.copy(
            enabled = s.eqEnabled,
            presetId = s.eqPreset,
            bands = clampBands(s.eqBands),
            bassBoost = s.bassBoost.coerceIn(0, 1000),
            loudnessGain = s.loudnessGain.coerceIn(0, 1200),
            volumeNorm = s.volumeNorm,
          )
          if (next != cur) changed = next
          next
        }
        changed?.let { pushToNativeDsp(it) }
      }
    }
  }

  private fun buildInitialStateFromSettings(): AudioEffectsState {
    val s = settingsRepository.settings.value
    return AudioEffectsState(
      enabled = s.eqEnabled,
      presetId = s.eqPreset,
      bands = clampBands(s.eqBands),
      bassBoost = s.bassBoost.coerceIn(0, 1000),
      loudnessGain = s.loudnessGain.coerceIn(0, 1200),
      volumeNorm = s.volumeNorm,
      customProfiles = emptyList(),
    )
  }

  private fun pushToNativeDsp(st: AudioEffectsState) {
    XmusicDspConfig.updateConfig(
      isEnabled = st.enabled,
      nextBandsMb = clampBands(st.bands).toIntArray(),
      nextBassStrength = st.bassBoost.coerceIn(0, 1000),
      nextLoudnessGainMb = st.loudnessGain.coerceIn(0, 1200),
    )
    XmusicDspConfig.updateVolumeNorm(st.volumeNorm)
  }

  private fun scheduleSliderPersist() {
    sliderPersistJob?.cancel()
    sliderPersistJob = scope.launch {
      delay(250L)
      val snap = _state.value
      settingsRepository.update {
        it.copy(
          eqEnabled = snap.enabled,
          eqPreset = snap.presetId,
          eqBands = clampBands(snap.bands),
          bassBoost = snap.bassBoost.coerceIn(0, 1000),
          loudnessGain = snap.loudnessGain.coerceIn(0, 1200),
        )
      }
    }
  }

  fun setEnabled(enabled: Boolean) {
    val hasPending = sliderPersistJob?.isActive == true
    sliderPersistJob?.cancel()
    sliderPersistJob = null
    val snap = _state.value
    settingsRepository.update {
      mergePendingSliderSettings(it, snap, hasPendingSlider = hasPending, enabledOverride = enabled)
    }
  }

  fun setVolumeNorm(enabled: Boolean) {
    val hasPending = sliderPersistJob?.isActive == true
    sliderPersistJob?.cancel()
    sliderPersistJob = null
    val snap = _state.value
    settingsRepository.update {
      mergePendingSliderSettings(it, snap, hasPendingSlider = hasPending, volumeNormOverride = enabled)
    }
  }

  fun selectPreset(presetId: String) {
    val hasPending = sliderPersistJob?.isActive == true
    sliderPersistJob?.cancel()
    sliderPersistJob = null
    val snap = _state.value
    val builtin = BUILTIN_PRESETS[presetId]
    if (builtin != null) {
      settingsRepository.update {
        val base = mergePendingSliderSettings(it, snap, hasPendingSlider = hasPending)
        base.copy(
          eqEnabled = true,
          eqPreset = presetId,
          eqBands = builtin,
          bassBoost = if (presetId == "flat") 0 else base.bassBoost,
          loudnessGain = if (presetId == "flat") 0 else base.loudnessGain.coerceIn(0, 1200),
        )
      }
      return
    }
    val custom = snap.customProfiles.firstOrNull { it.id == presetId } ?: return
    settingsRepository.update {
      it.copy(
        eqEnabled = true,
        eqPreset = custom.id,
        eqBands = clampBands(custom.bands),
        bassBoost = custom.bassBoost.coerceIn(0, 1000),
        loudnessGain = custom.loudnessGain.coerceIn(0, 1200),
      )
    }
  }

  fun updateBand(index: Int, millibels: Int) {
    if (index !in 0 until 5) return
    val clamped = millibels.coerceIn(-1500, 1500)
    var updated: AudioEffectsState? = null
    _state.update { current ->
      val nextBands = clampBands(current.bands).toMutableList()
      nextBands[index] = clamped
      current.copy(
        enabled = true,
        presetId = "custom",
        bands = nextBands,
      ).also { updated = it }
    }
    updated?.let { pushToNativeDsp(it) }
    scheduleSliderPersist()
  }

  fun updateBassBoost(strength: Int) {
    val clamped = strength.coerceIn(0, 1000)
    var updated: AudioEffectsState? = null
    _state.update {
      it.copy(
        enabled = true,
        presetId = "custom",
        bassBoost = clamped,
      ).also { next -> updated = next }
    }
    updated?.let { pushToNativeDsp(it) }
    scheduleSliderPersist()
  }

  fun updateLoudnessGain(millibels: Int) {
    val clamped = millibels.coerceIn(0, 1200)
    var updated: AudioEffectsState? = null
    _state.update {
      it.copy(
        enabled = true,
        presetId = "custom",
        loudnessGain = clamped,
      ).also { next -> updated = next }
    }
    updated?.let { pushToNativeDsp(it) }
    scheduleSliderPersist()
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
      loudnessGain = cur.loudnessGain.coerceIn(0, 1200),
      updatedAt = System.currentTimeMillis(),
    )
    val nextList = synchronized(writeLock) {
      profilesMutated = true
      var updatedProfiles: List<EqCustomProfile> = emptyList()
      _state.update { st ->
        updatedProfiles = (st.customProfiles.filterNot { it.id == profile.id } + profile)
          .sortedByDescending { it.updatedAt }
        st.copy(customProfiles = updatedProfiles, presetId = profile.id)
      }
      updatedProfiles
    }
    val hasPending = sliderPersistJob?.isActive == true
    sliderPersistJob?.cancel()
    sliderPersistJob = null
    val snap = _state.value
    settingsRepository.update {
      mergePendingSliderSettings(it, snap, hasPendingSlider = hasPending, presetOverride = profile.id)
    }
    persistProfiles(nextList)
    onLocalProfilesMutated?.invoke()
    return profile
  }

  fun deleteCustomProfile(id: String) {
    var shouldResetPreset = false
    val nextList = synchronized(writeLock) {
      profilesMutated = true
      var updatedProfiles: List<EqCustomProfile> = emptyList()
      _state.update { st ->
        updatedProfiles = st.customProfiles.filterNot { it.id == id }
        val nextPreset = if (st.presetId == id) {
          shouldResetPreset = true
          "custom"
        } else {
          st.presetId
        }
        st.copy(customProfiles = updatedProfiles, presetId = nextPreset)
      }
      updatedProfiles
    }
    if (shouldResetPreset) {
      settingsRepository.update { it.copy(eqPreset = "custom") }
    }
    persistProfiles(nextList)
    onLocalProfilesMutated?.invoke()
  }

  fun exportSyncableProfilesJson(): JSONObject {
    val serialized = serializeProfilesJson(null, _state.value.customProfiles)
    return JSONObject().apply {
      put("customProfiles", JSONObject(serialized).optJSONArray("customProfiles") ?: JSONArray())
    }
  }

  fun applySyncedProfilesJson(remoteObj: JSONObject) {
    val parsed = parseProfilesJson(remoteObj.toString())
    synchronized(writeLock) {
      profilesMutated = true
      val existingRaw = storageEngine.getItem(KEY_PROFILES)
      storageEngine.setItem(KEY_PROFILES, serializeProfilesJson(existingRaw, parsed))
      _state.update { it.copy(customProfiles = parsed) }
    }
  }

  fun reloadFromStorage() {
    val profiles = parseProfilesJson(storageEngine.getItem(KEY_PROFILES))
    val s = settingsRepository.settings.value
    val next = AudioEffectsState(
      enabled = s.eqEnabled,
      presetId = s.eqPreset,
      bands = clampBands(s.eqBands),
      bassBoost = s.bassBoost.coerceIn(0, 1000),
      loudnessGain = s.loudnessGain.coerceIn(0, 1200),
      volumeNorm = s.volumeNorm,
      customProfiles = profiles,
    )
    synchronized(writeLock) {
      profilesMutated = true
      _state.value = next
    }
    pushToNativeDsp(next)
  }

  private fun persistProfiles(profiles: List<EqCustomProfile>) {
    scope.launch(storageEngine.ioWriteDispatcher) {
      synchronized(writeLock) {
        val raw = storageEngine.getItem(KEY_PROFILES)
        storageEngine.setItem(KEY_PROFILES, serializeProfilesJson(raw, profiles))
      }
    }
  }
}
