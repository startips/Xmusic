package cn.toside.music.mobile.core

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

enum class AppLanguage(val settingValue: String?, val languageTag: String?) {
  SYSTEM(null, null),
  ZH_CN("zh_cn", "zh-CN"),
  ZH_TW("zh_tw", "zh-TW"),
  EN_US("en_us", "en-US"),
  ;

  companion object {
    fun fromSetting(value: String?): AppLanguage {
      return when (value?.lowercase()) {
        "zh_cn", "zh-cn" -> ZH_CN
        "zh_tw", "zh-tw" -> ZH_TW
        "en_us", "en-us" -> EN_US
        else -> SYSTEM
      }
    }
  }
}

object LocaleManager {
  fun applyLanguage(langId: String?) {
    val language = AppLanguage.fromSetting(langId)
    val locales = if (language.languageTag == null) {
      LocaleListCompat.getEmptyLocaleList()
    } else {
      LocaleListCompat.forLanguageTags(language.languageTag)
    }
    if (AppCompatDelegate.getApplicationLocales() != locales) {
      AppCompatDelegate.setApplicationLocales(locales)
    }
  }

  /**
   * Replaces `{name}` placeholders in migrated LX/Xmusic string templates.
   */
  fun formatTemplate(raw: String, vararg args: Pair<String, Any?>): String {
    var result = raw
    for ((key, value) in args) {
      result = result.replace("{$key}", value?.toString().orEmpty())
    }
    return result
  }
}
