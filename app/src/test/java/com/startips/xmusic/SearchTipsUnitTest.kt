package com.startips.xmusic

import androidx.compose.ui.graphics.Color
import com.startips.xmusic.data.musicsdk.kg.KgMusicSdk
import com.startips.xmusic.ui.screen.home.SearchViewModel
import com.startips.xmusic.ui.screen.home.buildHighlightedSuggestionText
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class SearchTipsUnitTest {

  @Test
  fun kgParseSearchTipsResponse_decodesDeduplicatesAndCaps() {
    val payload = """
      {
        "status": 1,
        "error_code": 0,
        "data": [
          {
            "RecordDatas": [
              {"HintInfo": "周杰伦"},
              {"HintInfo": "  周杰伦 晴天  "},
              {"HintInfo": "周杰伦"},
              {"HintInfo": "Taylor &amp; Swift"},
              {"HintInfo": "taylor &amp; swift"},
              {"HintInfo": ""},
              {"HintInfo": "稻香"}
            ]
          }
        ]
      }
    """.trimIndent()

    val parsed = KgMusicSdk.parseSearchTipsResponse(payload, limit = 3)
    assertEquals(listOf("周杰伦", "周杰伦 晴天", "Taylor & Swift"), parsed)

    val allParsed = KgMusicSdk.parseSearchTipsResponse(payload, limit = 10)
    assertEquals(listOf("周杰伦", "周杰伦 晴天", "Taylor & Swift", "稻香"), allParsed)

    assertTrue(KgMusicSdk.parseSearchTipsResponse("").isEmpty())
    assertTrue(KgMusicSdk.parseSearchTipsResponse("""{"status":0,"error_code":400,"data":[]}""").isEmpty())
  }

  @Test
  fun buildHighlightedSuggestionText_highlightsWholeAndTokenMatches() {
    val primary = Color(0xFF3366FF)

    val whole = buildHighlightedSuggestionText("晴天 周杰伦", "晴天", primary)
    assertEquals("晴天 周杰伦", whole.text)
    assertEquals(1, whole.spanStyles.size)
    assertEquals(0, whole.spanStyles[0].start)
    assertEquals(2, whole.spanStyles[0].end)
    assertEquals(primary, whole.spanStyles[0].item.color)

    val caseInsensitive = buildHighlightedSuggestionText("Taylor Swift Love Story", "taylor", primary)
    assertEquals(1, caseInsensitive.spanStyles.size)
    assertEquals(0, caseInsensitive.spanStyles[0].start)
    assertEquals(6, caseInsensitive.spanStyles[0].end)

    val multiToken = buildHighlightedSuggestionText("晴天 周杰伦 伴奏", "周杰伦 晴天", primary)
    assertEquals(2, multiToken.spanStyles.size)
    assertEquals(0, multiToken.spanStyles[0].start)
    assertEquals(2, multiToken.spanStyles[0].end)
    assertEquals(3, multiToken.spanStyles[1].start)
    assertEquals(6, multiToken.spanStyles[1].end)

    val noMatch = buildHighlightedSuggestionText("稻香", "Mojito", primary)
    assertTrue(noMatch.spanStyles.isEmpty())
  }

  @Test
  fun searchViewModel_debouncesCachesDismissesAndRefocusesTips() = runBlocking {
    val calls = CopyOnWriteArrayList<String>()
    val vm = SearchViewModel(
      browseCacheProvider = { null },
      sdkRegistryProvider = { null },
      searchHistoryProvider = { null },
      autoLoadHotWords = false,
      tipDebounceMs = 150L,
      tipScopeProvider = { this },
      tipFetcher = { kw ->
        calls.add(kw)
        listOf(kw, "$kw 周杰伦", "$kw 伴奏")
      },
    )

    // Rapid typing should coalesce into a single debounced request
    vm.onQueryChange("晴")
    delay(20)
    vm.onQueryChange("晴天")
    val deadlineMs = System.currentTimeMillis() + 2_000L
    while (!vm.uiState.value.showSearchTips && System.currentTimeMillis() < deadlineMs) {
      delay(20)
    }

    assertEquals(listOf("晴天"), calls)
    assertTrue(vm.uiState.value.showSearchTips)
    assertEquals(listOf("晴天", "晴天 周杰伦", "晴天 伴奏"), vm.uiState.value.searchTips)

    // Dismiss hides overlay while retaining cached tips for refocus
    vm.dismissSearchTips()
    assertFalse(vm.uiState.value.showSearchTips)

    // Refocus re-opens cached suggestions without another network request
    vm.onSearchInputFocused()
    assertTrue(vm.uiState.value.showSearchTips)
    assertEquals(listOf("晴天"), calls)

    // Clearing search empties tips and hides overlay
    vm.clearSearch()
    assertFalse(vm.uiState.value.showSearchTips)
    assertTrue(vm.uiState.value.searchTips.isEmpty())

    // Typing a previously cached word serves from cache immediately without new network call
    vm.onQueryChange("晴天")
    assertTrue(vm.uiState.value.showSearchTips)
    assertEquals(listOf("晴天"), calls)

    // Submitting search hides overlay
    vm.submitSearch("晴天 周杰伦")
    assertFalse(vm.uiState.value.showSearchTips)
    assertEquals("晴天 周杰伦", vm.uiState.value.submittedQuery)
  }
}
