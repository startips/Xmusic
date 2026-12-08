package cn.toside.music.mobile.data.storage

import cn.toside.music.mobile.storage.XmusicStorageEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.util.Locale

/**
 * Persists user search keywords under v3-compatible `@search_history_list` in [XmusicStorageEngine].
 */
class SearchHistoryRepository(
  private val storageEngine: XmusicStorageEngine,
  private val scope: CoroutineScope,
) {
  companion object {
    const val KEY_SEARCH_HISTORY = "@search_history_list"
    const val MAX_HISTORY_ITEMS = 20

    internal fun parseHistoryJson(raw: String?): List<String> {
      if (raw.isNullOrBlank()) return emptyList()
      return try {
        val arr = JSONArray(raw)
        val seen = HashSet<String>()
        val result = ArrayList<String>(arr.length().coerceAtMost(MAX_HISTORY_ITEMS))
        for (i in 0 until arr.length()) {
          val clean = arr.optString(i, "").trim()
          if (clean.isEmpty()) continue
          if (seen.add(clean.lowercase(Locale.ROOT))) {
            result.add(clean)
            if (result.size >= MAX_HISTORY_ITEMS) break
          }
        }
        result
      } catch (_: Exception) {
        emptyList()
      }
    }

    internal fun serializeHistoryJson(items: List<String>): String {
      val arr = JSONArray()
      for (item in items) arr.put(item)
      return arr.toString()
    }
  }

  private val writeLock = Any()
  private var localMutated = false
  private val _history = MutableStateFlow<List<String>>(emptyList())
  val history: StateFlow<List<String>> = _history.asStateFlow()

  init {
    scope.launch(storageEngine.ioWriteDispatcher) {
      val loaded = parseHistoryJson(runCatching { storageEngine.getItem(KEY_SEARCH_HISTORY) }.getOrNull())
      synchronized(writeLock) {
        if (!localMutated) {
          _history.value = loaded
        }
      }
    }
  }

  fun add(keyword: String) {
    val clean = keyword.trim()
    if (clean.isEmpty()) return
    val next = synchronized(writeLock) {
      localMutated = true
      val filtered = _history.value.filterNot { it.equals(clean, ignoreCase = true) }
      (listOf(clean) + filtered).take(MAX_HISTORY_ITEMS).also { updated ->
        _history.value = updated
      }
    }
    persist(next)
  }

  fun remove(keyword: String) {
    val next = synchronized(writeLock) {
      localMutated = true
      _history.value.filterNot { it.equals(keyword, ignoreCase = true) }.also { updated ->
        _history.value = updated
      }
    }
    persist(next)
  }

  fun clear() {
    synchronized(writeLock) {
      localMutated = true
      _history.value = emptyList()
    }
    persist(emptyList())
  }

  private fun persist(items: List<String>) {
    val json = serializeHistoryJson(items)
    scope.launch(storageEngine.ioWriteDispatcher) {
      storageEngine.setItem(KEY_SEARCH_HISTORY, json)
    }
  }
}
