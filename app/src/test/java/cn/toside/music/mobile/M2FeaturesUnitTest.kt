package cn.toside.music.mobile

import cn.toside.music.mobile.data.storage.SearchHistoryRepository
import cn.toside.music.mobile.data.storage.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class M2FeaturesUnitTest {

  @Test
  fun searchHistoryParseDeduplicatesTrimsAndCapsAtMax() {
    val rawItems = (1..25).map { "\"track_$it\"" }
    val json = """["  Mojito  ", "", "mojito", "晴天", ${rawItems.joinToString(",")}]"""
    val parsed = SearchHistoryRepository.parseHistoryJson(json)
    assertEquals(SearchHistoryRepository.MAX_HISTORY_ITEMS, parsed.size)
    assertEquals("Mojito", parsed[0])
    assertEquals("晴天", parsed[1])
    assertFalse(parsed.any { it == "mojito" })

    val reSerialized = SearchHistoryRepository.serializeHistoryJson(parsed)
    assertEquals(parsed, SearchHistoryRepository.parseHistoryJson(reSerialized))
  }

  @Test
  fun settingsRepositoryPersistsRomaLyricsAndVisualizerModeWhilePreservingExtras() {
    val legacyJson = """{"version":"2.1","common.themeMode":"dark","custom.legacyFlag":42}"""
    val defaults = SettingsRepository.parseSettingsJson(legacyJson)
    assertFalse(defaults.showLyricRoma)
    assertEquals("off", defaults.visualizerMode)

    val updated = defaults.copy(showLyricRoma = true, visualizerMode = "bars")
    val merged = SettingsRepository.mergeSettingsJson(legacyJson, updated)
    val reparsed = SettingsRepository.parseSettingsJson(merged)
    assertTrue(reparsed.showLyricRoma)
    assertEquals("bars", reparsed.visualizerMode)
    assertTrue(merged.contains("\"custom.legacyFlag\":42"))

    val invalidVis = SettingsRepository.parseSettingsJson("""{"playDetail.visualizerMode":"unknown"}""")
    assertEquals("off", invalidVis.visualizerMode)
  }
}
