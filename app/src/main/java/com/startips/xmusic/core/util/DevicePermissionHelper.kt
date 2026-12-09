package com.startips.xmusic.core.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.Log
import androidx.core.app.LocaleManagerCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.system.exitProcess

class DevicePermissionHelper(
  context: Context,
) {
  companion object {
    private const val TAG = "DevicePermissionHelper"
  }

  private val appContext = context.applicationContext

  fun exitApp(activity: Activity? = null) {
    Log.d(TAG, "Exit app...")
    if (activity == null) {
      Log.d(TAG, "killProcess")
      Process.killProcess(Process.myPid())
    } else {
      activity.finishAndRemoveTask()
      exitProcess(0)
    }
  }

  fun getSupportedAbis(): List<String> = Build.SUPPORTED_ABIS.toList()

  fun installApk(filePath: String, fileProviderAuthority: String = "${appContext.packageName}.provider"): Boolean {
    val file = File(filePath)
    require(file.exists()) { "installApk: file does not exist '$filePath'" }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !appContext.packageManager.canRequestPackageInstalls()) {
      val settingsIntent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${appContext.packageName}"),
      ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      runCatching { appContext.startActivity(settingsIntent) }
      return false
    }
    val contentUri = FileProvider.getUriForFile(appContext, fileProviderAuthority, file)
    val installApp = Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(contentUri, "application/vnd.android.package-archive")
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    appContext.startActivity(installApp)
    return true
  }

  suspend fun getWifiIpv4Address(): String? = withContext(Dispatchers.IO) {
    try {
      val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return@withContext null
      @Suppress("DEPRECATION")
      val ipAddress = wifi.connectionInfo?.ipAddress ?: 0
      String.format(
        Locale.US,
        "%d.%d.%d.%d",
        ipAddress and 0xff,
        ipAddress shr 8 and 0xff,
        ipAddress shr 16 and 0xff,
        ipAddress shr 24 and 0xff,
      )
    } catch (_: Exception) {
      null
    }
  }

  fun getDeviceName(): String {
    val manufacturer = Build.MANUFACTURER ?: ""
    val model = Build.MODEL ?: ""
    return if (model.startsWith(manufacturer)) {
      capitalize(model)
    } else {
      "${capitalize(manufacturer)} $model"
    }
  }

  private fun capitalize(s: String?): String {
    if (s.isNullOrEmpty()) return ""
    val first = s[0]
    return if (first.isUpperCase()) s else first.uppercaseChar() + s.substring(1)
  }

  suspend fun isNotificationsEnabled(): Boolean = withContext(Dispatchers.IO) {
    NotificationPermissionUtil.isNotificationsEnabled(appContext)
  }

  suspend fun openNotificationPermissionActivity(): Boolean = withContext(Dispatchers.IO) {
    NotificationPermissionUtil.openNotificationPermissionActivity(appContext)
  }

  fun shareText(activity: Activity? = null, shareTitle: String?, title: String?, text: String?) {
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
      type = "text/plain"
      putExtra(Intent.EXTRA_TEXT, text)
      putExtra(Intent.EXTRA_SUBJECT, title)
    }
    val chooser = Intent.createChooser(shareIntent, shareTitle)
    if (activity != null) {
      activity.startActivity(chooser)
    } else {
      chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      appContext.startActivity(chooser)
    }
  }

  fun getSystemLocaleTag(): String? {
    val locale: Locale? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val list = LocaleManagerCompat.getSystemLocales(appContext)
      if (!list.isEmpty) list[0] else return null
    } else {
      Locale.getDefault()
    }
    if (locale == null) return ""
    val language = locale.language.lowercase(Locale.ROOT)
    val country = locale.country.lowercase(Locale.ROOT)
    return if (country.isNotEmpty()) "${language}_$country" else language
  }

  suspend fun isIgnoringBatteryOptimization(): Boolean = withContext(Dispatchers.IO) {
    BatteryOptimizationUtil.isIgnoringBatteryOptimization(appContext, appContext.packageName)
  }

  suspend fun requestIgnoreBatteryOptimization(): Boolean = withContext(Dispatchers.IO) {
    BatteryOptimizationUtil.requestIgnoreBatteryOptimization(appContext, appContext.packageName)
  }
}
