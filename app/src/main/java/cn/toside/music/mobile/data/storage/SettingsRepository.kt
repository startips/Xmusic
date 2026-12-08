package cn.toside.music.mobile.data.storage

import android.content.Context
import cn.toside.music.mobile.storage.XmusicStorageEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

enum class ThemeMode(val settingValue: String) {
  SYSTEM("system"),
  LIGHT("light"),
  DARK("dark"),
  ;

  companion object {
    fun fromSetting(value: String?): ThemeMode {
      return when (value?.lowercase()) {
        "light" -> LIGHT
        "dark" -> DARK
        else -> SYSTEM
      }
    }
  }
}

data class AppSettings(
  val themeMode: ThemeMode = ThemeMode.SYSTEM,
  val themeSeedId: String = "xmusic",
  val customSeedColor: String? = null,
  val dynamicBg: Boolean = true,
  val dynamicCoverColor: Boolean = true,
  val langId: String? = null,
  val enableHaptics: Boolean = true,
  val autoHidePlayBar: Boolean = true,
  val alwaysKeepStatusbarHeight: Boolean = false,
  val apiSource: String = "",
  val playQuality: String = "320k",
  val showLyricTranslation: Boolean = true,
  val showLyricRoma: Boolean = false,
  val showAlbumName: Boolean = false,
  val visualizerMode: String = "off",
  val cacheMaxSizeMb: Int = 1024,
  val eqEnabled: Boolean = false,
  val eqPreset: String = "flat",
  val eqBands: List<Int> = listOf(0, 0, 0, 0, 0),
  val bassBoost: Int = 0,
  val loudnessGain: Int = 0,
  val volumeNorm: Boolean = false,
  val softPlayPause: Boolean = true,
  val savePlayTime: Boolean = true,
  val crossfadeDurationSec: Int = 2,
  val showBluetoothLyric: Boolean = false,
  val desktopLyricEnabled: Boolean = false,
  val desktopLyricLocked: Boolean = false,
  val desktopLyricFontSize: Int = 18,
  val updateChannel: String = "stable",
)

/**
 * Reads and persists `@setting_v1` in [XmusicStorageEngine] while preserving any
 * additional v3.x keys untouched inside the underlying JSON object.
 */
class SettingsRepository(
  private val storageEngine: XmusicStorageEngine,
  private val scope: CoroutineScope,
) {
  companion object {
    const val KEY_SETTING = "@setting_v1"
    private const val PREFS_FAST_CACHE = "xmusic_settings_fast_cache"
    private const val KEY_FAST_RAW = "raw_setting_v1"

    internal fun parseSettingsJson(rawJson: String?): AppSettings {
      if (rawJson.isNullOrBlank()) return AppSettings()
      val obj = try {
        JSONObject(rawJson)
      } catch (_: Exception) {
        return AppSettings()
      }
      val langRaw = obj.opt("common.langId")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }
      val customSeedRaw = obj.opt("theme.customSeed")?.takeIf { it !== JSONObject.NULL }?.toString()?.takeIf { it.isNotBlank() }
      val cacheRaw = obj.opt("player.cacheSize")?.takeIf { it !== JSONObject.NULL }?.toString()?.trim()
      val cacheMaxSizeMb = cacheRaw?.toIntOrNull()?.coerceIn(0, 65_536) ?: 1024
      val eqBandsArray = obj.optJSONArray("player.eqBands")
      val eqBands = if (eqBandsArray != null && eqBandsArray.length() == 5) {
        List(5) { idx -> eqBandsArray.optInt(idx, 0).coerceIn(-1500, 1500) }
      } else {
        listOf(0, 0, 0, 0, 0)
      }
      val crossfadeRaw = obj.opt("player.crossfadeDuration")?.takeIf { it !== JSONObject.NULL }?.toString()?.trim()
      val crossfadeDurationSec = crossfadeRaw?.toIntOrNull()?.coerceIn(0, 12) ?: 2
      return AppSettings(
        themeMode = ThemeMode.fromSetting(obj.optString("common.themeMode", "system")),
        themeSeedId = obj.optString("theme.id", "xmusic").ifBlank { "xmusic" },
        customSeedColor = customSeedRaw,
        dynamicBg = obj.optBoolean("theme.dynamicBg", true),
        dynamicCoverColor = obj.optBoolean("theme.dynamicCoverColor", true),
        langId = langRaw,
        enableHaptics = obj.optBoolean("common.enableHaptics", true),
        autoHidePlayBar = obj.optBoolean("common.autoHidePlayBar", true),
        alwaysKeepStatusbarHeight = obj.optBoolean("common.alwaysKeepStatusbarHeight", false),
        apiSource = obj.optString("common.apiSource", ""),
        playQuality = obj.optString("player.playQuality", "320k").ifBlank { "320k" },
        showLyricTranslation = obj.optBoolean("player.isShowLyricTranslation", true),
        showLyricRoma = obj.optBoolean("player.isShowLyricRoma", false),
        showAlbumName = obj.optBoolean("list.isShowAlbumName", false),
        visualizerMode = obj.optString("playDetail.visualizerMode", "off").let { mode ->
          when (mode) {
            "ambient", "bars", "ribbon" -> mode
            else -> "off"
          }
        },
        cacheMaxSizeMb = cacheMaxSizeMb,
        eqEnabled = obj.optBoolean("player.eqEnabled", false),
        eqPreset = obj.optString("player.eqPreset", "flat").ifBlank { "flat" },
        eqBands = eqBands,
        bassBoost = obj.optInt("player.bassBoost", 0).coerceIn(0, 1000),
        loudnessGain = obj.optInt("player.loudnessGain", 0).coerceIn(0, 1500),
        volumeNorm = obj.optBoolean("player.volumeNorm", false),
        softPlayPause = obj.optBoolean("player.isSoftPlayPause", true),
        savePlayTime = obj.optBoolean("player.isSavePlayTime", true),
        crossfadeDurationSec = crossfadeDurationSec,
        showBluetoothLyric = obj.optBoolean("player.isShowBluetoothLyric", false),
        desktopLyricEnabled = obj.optBoolean("desktopLyric.enable", false),
        desktopLyricLocked = obj.optBoolean("desktopLyric.isLock", false),
        desktopLyricFontSize = obj.optInt("desktopLyric.textSize", 18).coerceIn(12, 32),
        updateChannel = obj.optString("common.updateChannel", "stable").let { ch ->
          if (ch == "dev") "dev" else "stable"
        },
      )
    }

    internal fun mergeSettingsJson(existingRawJson: String?, settings: AppSettings): String {
      val obj = try {
        if (existingRawJson.isNullOrBlank()) JSONObject() else JSONObject(existingRawJson)
      } catch (_: Exception) {
        JSONObject()
      }
      if (!obj.has("version")) obj.put("version", "2.1")
      obj.put("common.themeMode", settings.themeMode.settingValue)
      obj.put("theme.id", settings.themeSeedId)
      if (settings.customSeedColor.isNullOrBlank()) {
        obj.remove("theme.customSeed")
      } else {
        obj.put("theme.customSeed", settings.customSeedColor)
      }
      obj.put("theme.dynamicBg", settings.dynamicBg)
      obj.put("theme.dynamicCoverColor", settings.dynamicCoverColor)
      if (settings.langId.isNullOrBlank()) {
        obj.put("common.langId", JSONObject.NULL)
      } else {
        obj.put("common.langId", settings.langId)
      }
      obj.put("common.enableHaptics", settings.enableHaptics)
      obj.put("common.autoHidePlayBar", settings.autoHidePlayBar)
      obj.put("common.alwaysKeepStatusbarHeight", settings.alwaysKeepStatusbarHeight)
      obj.put("common.apiSource", settings.apiSource)
      obj.put("player.playQuality", settings.playQuality)
      obj.put("player.isShowLyricTranslation", settings.showLyricTranslation)
      obj.put("player.isShowLyricRoma", settings.showLyricRoma)
      obj.put("list.isShowAlbumName", settings.showAlbumName)
      obj.put("playDetail.visualizerMode", settings.visualizerMode)
      obj.put("player.cacheSize", settings.cacheMaxSizeMb.coerceIn(0, 65_536).toString())
      obj.put("player.eqEnabled", settings.eqEnabled)
      obj.put("player.eqPreset", settings.eqPreset)
      val bandsArr = JSONArray()
      val normalizedBands = if (settings.eqBands.size == 5) settings.eqBands else listOf(0, 0, 0, 0, 0)
      normalizedBands.forEach { bandsArr.put(it.coerceIn(-1500, 1500)) }
      obj.put("player.eqBands", bandsArr)
      obj.put("player.bassBoost", settings.bassBoost.coerceIn(0, 1000))
      obj.put("player.loudnessGain", settings.loudnessGain.coerceIn(0, 1500))
      obj.put("player.volumeNorm", settings.volumeNorm)
      obj.put("player.isSoftPlayPause", settings.softPlayPause)
      obj.put("player.isSavePlayTime", settings.savePlayTime)
      obj.put("player.crossfadeDuration", settings.crossfadeDurationSec.coerceIn(0, 12).toString())
      obj.put("player.isShowBluetoothLyric", settings.showBluetoothLyric)
      obj.put("desktopLyric.enable", settings.desktopLyricEnabled)
      obj.put("desktopLyric.isLock", settings.desktopLyricLocked)
      obj.put("desktopLyric.textSize", settings.desktopLyricFontSize.coerceIn(12, 32))
      obj.put("common.updateChannel", if (settings.updateChannel == "dev") "dev" else "stable")
      return obj.toString()
    }
  }

  private val stateLock = Any()
  private val writeLock = Any()
  private var localMutated = false
  private val _settings = MutableStateFlow(loadFastBootCache())
  val settings: StateFlow<AppSettings> = _settings.asStateFlow()

  init {
    scope.launch(storageEngine.ioWriteDispatcher) {
      val raw = runCatching { storageEngine.getItem(KEY_SETTING) }.getOrNull()
      if (!raw.isNullOrBlank()) {
        saveFastBootCache(raw)
        val parsed = parseSettingsJson(raw)
        synchronized(stateLock) {
          if (!localMutated) {
            _settings.value = parsed
          }
        }
      }
    }
  }

  private fun loadFastBootCache(): AppSettings {
    val raw = runCatching {
      storageEngine.context
        .getSharedPreferences(PREFS_FAST_CACHE, Context.MODE_PRIVATE)
        .getString(KEY_FAST_RAW, null)
    }.getOrNull()
    return parseSettingsJson(raw)
  }

  private fun saveFastBootCache(rawJson: String) {
    runCatching {
      storageEngine.context
        .getSharedPreferences(PREFS_FAST_CACHE, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_FAST_RAW, rawJson)
        .apply()
    }
  }

  fun update(transform: (AppSettings) -> AppSettings) {
    val next = synchronized(stateLock) {
      val current = _settings.value
      val updated = transform(current)
      if (updated == current) return
      _settings.value = updated
      localMutated = true
      updated
    }
    scope.launch(storageEngine.ioWriteDispatcher) {
      synchronized(writeLock) {
        val currentRaw = storageEngine.getItem(KEY_SETTING)
        val merged = mergeSettingsJson(currentRaw, next)
        storageEngine.setItem(KEY_SETTING, merged)
        saveFastBootCache(merged)
      }
    }
  }

  fun applyRestoredSettingsSync(rawJson: String) {
    val parsed = parseSettingsJson(rawJson)
    synchronized(writeLock) {
      storageEngine.setItem(KEY_SETTING, rawJson)
      saveFastBootCache(rawJson)
    }
    synchronized(stateLock) {
      localMutated = true
      _settings.value = parsed
    }
  }
}
