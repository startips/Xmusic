package com.startips.xmusic.core.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide cached battery-saver observer that replaces repeated synchronous
 * `PowerManager.isPowerSaveMode` Binder IPC calls from animated views.
 */
object PowerSaveMonitor {
  private val initialized = AtomicBoolean(false)

  @Volatile
  private var cachedPowerSave: Boolean = false

  fun isPowerSaveMode(context: Context): Boolean {
    ensureInitialized(context.applicationContext)
    return cachedPowerSave
  }

  private fun ensureInitialized(appContext: Context) {
    if (!initialized.compareAndSet(false, true)) return
    val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    cachedPowerSave = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false)
    runCatching {
      ContextCompat.registerReceiver(
        appContext,
        object : BroadcastReceiver() {
          override fun onReceive(ctx: Context?, intent: Intent?) {
            cachedPowerSave = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false)
          }
        },
        IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
        ContextCompat.RECEIVER_NOT_EXPORTED,
      )
    }
  }
}
