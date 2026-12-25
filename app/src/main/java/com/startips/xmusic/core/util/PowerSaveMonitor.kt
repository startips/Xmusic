package com.startips.xmusic.core.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Process-wide reactive battery-saver observer that replaces repeated synchronous
 * `PowerManager.isPowerSaveMode` Binder IPC calls from animated views and Compose.
 */
object PowerSaveMonitor {
  private val initLock = Any()
  @Volatile
  private var initialized = false
  private val _powerSaveMode = MutableStateFlow(false)
  private val listeners = CopyOnWriteArraySet<(Boolean) -> Unit>()

  fun isPowerSaveMode(context: Context): Boolean {
    ensureInitialized(context.applicationContext)
    return _powerSaveMode.value
  }

  fun observePowerSaveMode(context: Context): StateFlow<Boolean> {
    ensureInitialized(context.applicationContext)
    return _powerSaveMode.asStateFlow()
  }

  @Composable
  fun rememberPowerSaveMode(): Boolean {
    val context = LocalContext.current
    return observePowerSaveMode(context).collectAsStateWithLifecycle().value
  }

  fun addListener(context: Context, listener: (Boolean) -> Unit): () -> Unit {
    ensureInitialized(context.applicationContext)
    listeners.add(listener)
    return { listeners.remove(listener) }
  }

  internal fun updateForTest(enabled: Boolean) {
    publish(enabled)
  }

  private fun publish(enabled: Boolean) {
    val changed = _powerSaveMode.value != enabled
    _powerSaveMode.value = enabled
    if (changed) {
      for (listener in listeners) {
        runCatching { listener(enabled) }
      }
    }
  }

  private fun ensureInitialized(appContext: Context) {
    if (initialized) return
    synchronized(initLock) {
      if (initialized) return
      val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
      _powerSaveMode.value = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false)
      runCatching {
        ContextCompat.registerReceiver(
          appContext,
          object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
              publish(runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false))
            }
          },
          IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
          ContextCompat.RECEIVER_NOT_EXPORTED,
        )
      }
      initialized = true
    }
  }
}
