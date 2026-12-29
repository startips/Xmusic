package com.startips.xmusic.data.storage

import android.content.Context
import com.startips.xmusic.data.musicsdk.common.SongListTag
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
  val autoSwitchApiSource: Boolean = true,
  val autoSwitchPlatform: Boolean = true,
  val autoSwitchQuality: Boolean = true,
  val apiSourcePriority: List<String> = emptyList(),
  val apiSourceDisabledFallbackIds: List<String> = emptyList(),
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
  val searchSource: String = "all",
  val searchMode: String = "music",
  val songListSource: String = "wy",
  val songListTagBySource: Map<String, String> = emptyMap(),
  val leaderboardSource: String = "wy",
  val leaderboardIdBySource: Map<String, String> = emptyMap(),
  val sourceOrder: List<String> = SettingsRepository.ALL_SOURCE_IDS,
  val songListTagOrderBySource: Map<String, List<String>> = emptyMap(),
  val builtinTileOrder: List<String> = SettingsRepository.DEFAULT_BUILTIN_TILE_ORDER,
  val enableUserApiLog: Boolean = false,
  val enableSyncLog: Boolean = false,
  val carMode: Boolean = false,
  val carUiScalePercent: Int = SettingsRepository.CAR_UI_SCALE_DEFAULT_PERCENT,
  val carKeepScreenOn: Boolean = true,
  val carIgnoreAudioFocus: Boolean = false,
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
    const val CAR_UI_SCALE_MIN_PERCENT = 85
    const val CAR_UI_SCALE_MAX_PERCENT = 160
    const val CAR_UI_SCALE_DEFAULT_PERCENT = 125
    const val CAR_UI_SCALE_STEP_PERCENT = 5
    private const val PREFS_FAST_CACHE = "xmusic_settings_fast_cache"
    private const val KEY_FAST_RAW = "raw_setting_v1"

    val PLATFORM_SOURCE_IDS: List<String> = listOf("wy", "kw", "tx", "kg", "mg")
    val ALL_SOURCE_IDS: List<String> = listOf("all") + PLATFORM_SOURCE_IDS
    const val TILE_ID_RADIO = "__radio__"
    const val TILE_ID_STATS = "__stats__"
    val DEFAULT_BUILTIN_TILE_ORDER: List<String> = listOf(
      TILE_ID_RADIO,
      TILE_ID_STATS,
      PlaylistRepository.LIST_ID_LOVE,
      PlaylistRepository.LIST_ID_DEFAULT,
      PlaylistRepository.LIST_ID_LOCAL,
      PlaylistRepository.LIST_ID_DOWNLOAD,
    )

    internal fun normalizeSourceOrder(raw: List<String>): List<String> {
      val valid = ALL_SOURCE_IDS.toSet()
      val seen = LinkedHashSet<String>(ALL_SOURCE_IDS.size)
      for (id in raw) {
        if (id in valid) seen.add(id)
      }
      for (id in ALL_SOURCE_IDS) {
        seen.add(id)
      }
      return seen.toList()
    }

    internal fun mergePlatformSourceOrder(
      currentFullOrder: List<String>,
      reorderedPlatformSources: List<String>,
    ): List<String> {
      val normalizedCurrent = normalizeSourceOrder(currentFullOrder)
      val allIdx = normalizedCurrent.indexOf("all").coerceIn(0, PLATFORM_SOURCE_IDS.size)
      val validPlatforms = PLATFORM_SOURCE_IDS.toSet()
      val seen = LinkedHashSet<String>(PLATFORM_SOURCE_IDS.size)
      for (id in reorderedPlatformSources) {
        if (id in validPlatforms) seen.add(id)
      }
      for (id in normalizedCurrent) {
        if (id in validPlatforms) seen.add(id)
      }
      val out = seen.toMutableList()
      out.add(allIdx.coerceIn(0, out.size), "all")
      return out
    }

    internal fun normalizeBuiltinTileOrder(raw: List<String>): List<String> {
      val valid = DEFAULT_BUILTIN_TILE_ORDER.toSet()
      val seen = LinkedHashSet<String>(DEFAULT_BUILTIN_TILE_ORDER.size)
      for (id in raw) {
        if (id in valid) seen.add(id)
      }
      val leadingMissing = listOf(TILE_ID_RADIO, TILE_ID_STATS).filter { it !in seen }
      val result = ArrayList<String>(DEFAULT_BUILTIN_TILE_ORDER.size)
      result.addAll(leadingMissing)
      result.addAll(seen)
      for (id in DEFAULT_BUILTIN_TILE_ORDER) {
        if (id !in result) result.add(id)
      }
      return result
    }

    internal fun applyTagOrder(
      tags: List<SongListTag>,
      savedOrder: List<String>,
    ): List<SongListTag> {
      val unique = tags.distinctBy { it.id }
      if (unique.size <= 1 || savedOrder.isEmpty()) return unique
      val byId = unique.associateBy { it.id }
      val seen = HashSet<String>(unique.size)
      val out = ArrayList<SongListTag>(unique.size)
      for (id in savedOrder) {
        if (seen.add(id)) {
          byId[id]?.let(out::add)
        }
      }
      for (tag in unique) {
        if (seen.add(tag.id)) {
          out.add(tag)
        }
      }
      return out
    }

    private fun parseStringMap(obj: JSONObject?): Map<String, String> {
      if (obj == null) return emptyMap()
      val out = LinkedHashMap<String, String>()
      val keys = obj.keys()
      while (keys.hasNext()) {
        val k = keys.next()
        val v = obj.opt(k)?.takeIf { it !== JSONObject.NULL }?.toString()
        if (v != null) out[k] = v
      }
      return out
    }

    private fun parseStringList(arr: JSONArray?): List<String> {
      if (arr == null) return emptyList()
      val out = ArrayList<String>(arr.length())
      for (i in 0 until arr.length()) {
        val v = arr.optString(i, "").trim()
        if (v.isNotEmpty()) out.add(v)
      }
      return out
    }

    private fun parseStringListMap(obj: JSONObject?): Map<String, List<String>> {
      if (obj == null) return emptyMap()
      val out = LinkedHashMap<String, List<String>>()
      val keys = obj.keys()
      while (keys.hasNext()) {
        val k = keys.next()
        val list = parseStringList(obj.optJSONArray(k))
        if (list.isNotEmpty()) out[k] = list
      }
      return out
    }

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
        autoSwitchApiSource = obj.optBoolean("player.autoSwitchApiSource", true),
        autoSwitchPlatform = obj.optBoolean("player.autoSwitchPlatform", true),
        autoSwitchQuality = obj.optBoolean("player.autoSwitchQuality", true),
        apiSourcePriority = parseStringList(obj.optJSONArray("common.apiSourcePriority")),
        apiSourceDisabledFallbackIds = parseStringList(obj.optJSONArray("common.apiSourceDisabledFallbackIds")),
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
        searchSource = obj.optString("browse.searchSource", "all").let { s ->
          if (s in ALL_SOURCE_IDS) s else "all"
        },
        searchMode = obj.optString("browse.searchMode", "music").let { m ->
          if (m == "songlist") "songlist" else "music"
        },
        songListSource = obj.optString("browse.songListSource", "wy").let { s ->
          if (s in PLATFORM_SOURCE_IDS) s else "wy"
        },
        songListTagBySource = parseStringMap(obj.optJSONObject("browse.songListTagBySource")),
        leaderboardSource = obj.optString("browse.leaderboardSource", "wy").let { s ->
          if (s in PLATFORM_SOURCE_IDS) s else "wy"
        },
        leaderboardIdBySource = parseStringMap(obj.optJSONObject("browse.leaderboardIdBySource")),
        sourceOrder = normalizeSourceOrder(parseStringList(obj.optJSONArray("browse.sourceOrder"))),
        songListTagOrderBySource = parseStringListMap(obj.optJSONObject("browse.songListTagOrderBySource")),
        builtinTileOrder = normalizeBuiltinTileOrder(parseStringList(obj.optJSONArray("library.builtinTileOrder"))),
        enableUserApiLog = obj.optBoolean("common.isEnableUserApiLog", false),
        enableSyncLog = obj.optBoolean("common.isEnableSyncLog", false),
        carMode = obj.optBoolean("car.mode", false),
        carUiScalePercent = obj.optInt("car.uiScalePercent", CAR_UI_SCALE_DEFAULT_PERCENT)
          .coerceIn(CAR_UI_SCALE_MIN_PERCENT, CAR_UI_SCALE_MAX_PERCENT),
        carKeepScreenOn = obj.optBoolean("car.keepScreenOn", true),
        carIgnoreAudioFocus = obj.optBoolean("car.ignoreAudioFocus", false),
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
        obj.put("theme.customSeed", JSONObject.NULL)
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
      obj.put("player.autoSwitchApiSource", settings.autoSwitchApiSource)
      obj.put("player.autoSwitchPlatform", settings.autoSwitchPlatform)
      obj.put("player.autoSwitchQuality", settings.autoSwitchQuality)
      obj.put("common.apiSourcePriority", JSONArray().apply {
        settings.apiSourcePriority.distinct().forEach { put(it) }
      })
      obj.put("common.apiSourceDisabledFallbackIds", JSONArray().apply {
        settings.apiSourceDisabledFallbackIds.distinct().forEach { put(it) }
      })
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
      obj.put("browse.searchSource", if (settings.searchSource in ALL_SOURCE_IDS) settings.searchSource else "all")
      obj.put("browse.searchMode", if (settings.searchMode == "songlist") "songlist" else "music")
      obj.put("browse.songListSource", if (settings.songListSource in PLATFORM_SOURCE_IDS) settings.songListSource else "wy")
      obj.put("browse.songListTagBySource", JSONObject().apply {
        settings.songListTagBySource.forEach { (k, v) -> put(k, v) }
      })
      obj.put("browse.leaderboardSource", if (settings.leaderboardSource in PLATFORM_SOURCE_IDS) settings.leaderboardSource else "wy")
      obj.put("browse.leaderboardIdBySource", JSONObject().apply {
        settings.leaderboardIdBySource.forEach { (k, v) -> put(k, v) }
      })
      obj.put("browse.sourceOrder", JSONArray().apply {
        normalizeSourceOrder(settings.sourceOrder).forEach { put(it) }
      })
      obj.put("browse.songListTagOrderBySource", JSONObject().apply {
        settings.songListTagOrderBySource.forEach { (k, list) ->
          put(k, JSONArray().apply { list.forEach { put(it) } })
        }
      })
      obj.put("library.builtinTileOrder", JSONArray().apply {
        normalizeBuiltinTileOrder(settings.builtinTileOrder).forEach { put(it) }
      })
      obj.put("common.isEnableUserApiLog", settings.enableUserApiLog)
      obj.put("common.isEnableSyncLog", settings.enableSyncLog)
      obj.put("car.mode", settings.carMode)
      obj.put(
        "car.uiScalePercent",
        settings.carUiScalePercent.coerceIn(CAR_UI_SCALE_MIN_PERCENT, CAR_UI_SCALE_MAX_PERCENT),
      )
      obj.put("car.keepScreenOn", settings.carKeepScreenOn)
      obj.put("car.ignoreAudioFocus", settings.carIgnoreAudioFocus)
      return obj.toString()
    }

    val LOCAL_ONLY_SETTING_KEYS: Set<String> = setOf(
      "desktopLyric.enable",
      "desktopLyric.isLock",
      "player.cacheSize",
      "common.isEnableUserApiLog",
      "common.isEnableSyncLog",
      "car.mode",
      "car.uiScalePercent",
      "car.keepScreenOn",
      "car.ignoreAudioFocus",
    )

    val API_SOURCE_SETTING_KEYS: Set<String> = setOf(
      "common.apiSource",
      "common.apiSourcePriority",
      "common.apiSourceDisabledFallbackIds",
    )

    internal fun isLocalOnlyKey(key: String): Boolean =
      key in LOCAL_ONLY_SETTING_KEYS || key.startsWith("macos.")

    internal fun exportSyncableSettingsJson(rawJson: String?, includeApiSource: Boolean): JSONObject {
      val src = try {
        if (rawJson.isNullOrBlank()) JSONObject() else JSONObject(rawJson)
      } catch (_: Exception) {
        JSONObject()
      }
      val out = JSONObject()
      val keys = src.keys()
      while (keys.hasNext()) {
        val k = keys.next()
        if (isLocalOnlyKey(k)) continue
        if (!includeApiSource && k in API_SOURCE_SETTING_KEYS) continue
        out.put(k, src.get(k))
      }
      return out
    }

    internal fun mergeRemoteSettingsPreservingLocal(
      currentRawJson: String?,
      remoteObj: JSONObject,
      includeApiSource: Boolean,
    ): String {
      val current = try {
        if (currentRawJson.isNullOrBlank()) JSONObject() else JSONObject(currentRawJson)
      } catch (_: Exception) {
        JSONObject()
      }
      // Start from all local keys so remote revisions authored by another platform (e.g. macOS)
      // or older/partial clients never clobber platform-specific or unknown local keys.
      val merged = JSONObject()
      val cKeys = current.keys()
      while (cKeys.hasNext()) {
        val k = cKeys.next()
        merged.put(k, current.get(k))
      }
      val rKeys = remoteObj.keys()
      while (rKeys.hasNext()) {
        val k = rKeys.next()
        if (isLocalOnlyKey(k)) continue
        if (!includeApiSource && k in API_SOURCE_SETTING_KEYS) continue
        merged.put(k, remoteObj.get(k))
      }
      if (!merged.has("version")) merged.put("version", "2.1")
      return merged.toString()
    }
  }

  private val stateLock = Any()
  private val writeLock = Any()
  private var localMutated = false
  private val _settings = MutableStateFlow(loadFastBootCache())
  val settings: StateFlow<AppSettings> = _settings.asStateFlow()

  @Volatile
  var onLocalSettingsMutated: (() -> Unit)? = null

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

  fun update(notifySync: Boolean = true, transform: (AppSettings) -> AppSettings) {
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
    if (notifySync) {
      onLocalSettingsMutated?.invoke()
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
