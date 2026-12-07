package cn.toside.music.mobile.core

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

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
  fun resolveLocale(langId: String?): Locale {
    return when (AppLanguage.fromSetting(langId)) {
      AppLanguage.ZH_CN -> Locale.SIMPLIFIED_CHINESE
      AppLanguage.ZH_TW -> Locale.TRADITIONAL_CHINESE
      AppLanguage.EN_US -> Locale.US
      AppLanguage.SYSTEM -> {
        val sysConfig = Resources.getSystem().configuration
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
          sysConfig.locales.takeIf { !it.isEmpty }?.get(0) ?: Locale.getDefault()
        } else {
          @Suppress("DEPRECATION")
          sysConfig.locale ?: Locale.getDefault()
        }
      }
    }
  }

  /**
   * Creates a lightweight [ContextWrapper] backed by a localized [Resources] instance
   * while keeping the original Activity as [ContextWrapper.getBaseContext], enabling
   * instant zero-flicker Compose locale switching without Activity recreation.
   */
  fun createLocalizedContext(base: Context, langId: String?): Pair<Context, Configuration> {
    val targetLocale = resolveLocale(langId)
    val localizedConfig = Configuration(base.resources.configuration).apply {
      setLocale(targetLocale)
      setLayoutDirection(targetLocale)
    }
    val resContext = base.createConfigurationContext(localizedConfig)
    val wrapped = object : ContextWrapper(base) {
      override fun getResources(): Resources = resContext.resources
      override fun createConfigurationContext(overrideConfiguration: Configuration): Context {
        return base.createConfigurationContext(overrideConfiguration)
      }
    }
    return wrapped to localizedConfig
  }

  fun applyLanguage(langId: String?, fromStartup: Boolean = false) {
    // On API < 33, AppCompatDelegate.setApplicationLocales may recreate the Activity even with
    // configChanges="locale|layoutDirection"; Compose already updates in-app UI immediately via
    // createLocalizedContext, so only sync AppCompatDelegate on API 33+ or cold startup.
    if (!fromStartup && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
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
