package cn.toside.music.mobile.data.storage

import cn.toside.music.mobile.storage.XmusicStorageEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
  val visualizerMode: String = "off",
  val cacheMaxSizeMb: Int = 1024,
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
        visualizerMode = obj.optString("playDetail.visualizerMode", "off").let { mode ->
          when (mode) {
            "ambient", "bars", "ribbon" -> mode
            else -> "off"
          }
        },
        cacheMaxSizeMb = cacheMaxSizeMb,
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
      obj.put("playDetail.visualizerMode", settings.visualizerMode)
      obj.put("player.cacheSize", settings.cacheMaxSizeMb.coerceIn(0, 65_536).toString())
      return obj.toString()
    }
  }

  private val writeLock = Any()
  private val _settings = MutableStateFlow(loadInitial())
  val settings: StateFlow<AppSettings> = _settings.asStateFlow()

  private fun loadInitial(): AppSettings {
    return parseSettingsJson(storageEngine.getItem(KEY_SETTING))
  }

  fun update(transform: (AppSettings) -> AppSettings) {
    val next = transform(_settings.value)
    if (next == _settings.value) return
    _settings.value = next
    scope.launch(Dispatchers.IO) {
      synchronized(writeLock) {
        val currentRaw = storageEngine.getItem(KEY_SETTING)
        val merged = mergeSettingsJson(currentRaw, next)
        storageEngine.setItem(KEY_SETTING, merged)
      }
    }
  }
}
