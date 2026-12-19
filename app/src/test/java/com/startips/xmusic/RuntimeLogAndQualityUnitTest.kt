package com.startips.xmusic

import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogEntry
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.storage.AppSettings
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.playback.AudioFormatSnapshot
import com.startips.xmusic.playback.PlaybackUiState
import com.startips.xmusic.ui.dialog.QualityCardNotice
import com.startips.xmusic.ui.dialog.resolveEffectivePlaybackQuality
import com.startips.xmusic.ui.dialog.resolveQualityCardNotice
import com.startips.xmusic.ui.dialog.resolveQualityOptionRowState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeLogAndQualityUnitTest {

  @Test
  fun appLogRepositoryEnforcesFiveMbCapAtCleanNewlineBoundary() {
    assertEquals(5L * 1024L * 1024L, AppLogRepository.MAX_LOG_FILE_BYTES)

    val small = "line1\nline2\n".toByteArray(Charsets.UTF_8)
    assertEquals(small.size, AppLogRepository.trimLogBytesIfNeeded(small, maxBytes = 100, targetBytes = 80).size)

    val lines = (1..200).joinToString("\n") { "2026-12-09 10:00:00.000 [I] [APP/Test] entry_$it" } + "\n"
    val raw = lines.toByteArray(Charsets.UTF_8)
    val trimmed = AppLogRepository.trimLogBytesIfNeeded(raw, maxBytes = 1000, targetBytes = 800)
    assertTrue("Trimmed bytes should be <= targetBytes", trimmed.size <= 800)
    val text = trimmed.toString(Charsets.UTF_8)
    assertTrue("Trimmed output should start cleanly on a full log line", text.startsWith("2026-12-09 "))
    assertTrue("Newest entry should be preserved", text.contains("entry_200"))
    assertFalse("Oldest entry should be dropped", text.contains("entry_1\n"))
  }

  @Test
  fun appLogRepositoryFormatsAndParsesStructuredLines() {
    val entry = LogEntry(
      id = 42L,
      timestampMs = 1_765_000_000_123L,
      level = LogLevel.WARN,
      category = LogCategory.PLAYBACK,
      tag = "Fallback",
      message = "Switched source\nsecond line",
    )
    val line = AppLogRepository.formatEntryLine(entry)
    val parsed = AppLogRepository.parseLogLine(line, id = 99L)
    assertNotNull(parsed)
    assertEquals(LogLevel.WARN, parsed!!.level)
    assertEquals(LogCategory.PLAYBACK, parsed.category)
    assertEquals("Fallback", parsed.tag)
    assertEquals("Switched source\nsecond line", parsed.message)
  }

  @Test
  fun appLogRepositoryRoundTripsAllEightCategories() {
    assertEquals(8, LogCategory.entries.size)
    for (category in LogCategory.entries) {
      val entry = LogEntry(
        id = 1L,
        timestampMs = 1_765_000_000_000L,
        level = LogLevel.INFO,
        category = category,
        tag = "UnitTag",
        message = "check ${category.name}",
      )
      val line = AppLogRepository.formatEntryLine(entry)
      val parsed = AppLogRepository.parseLogLine(line, id = 2L)
      assertNotNull("Failed to parse line for $category: $line", parsed)
      assertEquals(category, parsed!!.category)
      assertEquals("UnitTag", parsed.tag)
      assertEquals("check ${category.name}", parsed.message)
    }
  }

  @Test
  fun appLogRepositoryRedactsSensitiveCredentialsAndTokens() {
    val raw = buildString {
      append("Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.secret ")
      append("https://alice:hunter2@dav.example.com/xmusic?vkey=998877&token=tok_abc&page=1 ")
      append("""{"syncKey":"super-secret","password":"my_pw","host":"ok"}""")
    }
    val redacted = AppLogRepository.redactSensitive(raw)
    assertFalse("Bearer token must be redacted", redacted.contains("eyJhbGciOiJIUzI1NiJ9"))
    assertFalse("URL password must be redacted", redacted.contains("hunter2"))
    assertFalse("Query vkey must be redacted", redacted.contains("998877"))
    assertFalse("Query token must be redacted", redacted.contains("tok_abc"))
    assertFalse("JSON syncKey must be redacted", redacted.contains("super-secret"))
    assertFalse("JSON password must be redacted", redacted.contains("my_pw"))
    assertTrue("Non-sensitive host should remain", redacted.contains("dav.example.com/xmusic"))
    assertTrue("Non-sensitive query param should remain", redacted.contains("page=1"))
    assertTrue("Non-sensitive JSON field should remain", redacted.contains("\"host\":\"ok\""))
  }

  @Test
  fun settingsRepositoryPersistsRuntimeLogSwitches() {
    val saved = SettingsRepository.mergeSettingsJson(
      existingRawJson = "{}",
      settings = AppSettings(enableUserApiLog = true, enableSyncLog = true),
    )
    val restored = SettingsRepository.parseSettingsJson(saved)
    assertTrue(restored.enableUserApiLog)
    assertTrue(restored.enableSyncLog)

    val defaults = SettingsRepository.parseSettingsJson("{}")
    assertFalse(defaults.enableUserApiLog)
    assertFalse(defaults.enableSyncLog)
  }

  @Test
  fun qualitySheetDoesNotShowUnsupportedWhenActualDecodedMatchesPreferredHr() {
    val state = PlaybackUiState(
      activeQuality = "flac",
      audioFormat = AudioFormatSnapshot(
        codec = "FLAC",
        mimeType = "audio/flac",
        sampleRate = 48_000,
        bitDepth = 24,
        bitrate = 0,
        channelCount = 2,
      ),
    )
    val effective = resolveEffectivePlaybackQuality(state, preferredQuality = "flac24bit")
    assertEquals("HR", effective.badgeLabel)

    val apiQualities = setOf("128k", "320k", "flac")
    val notice = resolveQualityCardNotice(
      effective = effective,
      isLocal = false,
      preferredQuality = "flac24bit",
      apiQualities = apiQualities,
    )
    assertEquals(QualityCardNotice.NONE, notice)

    val hrRow = resolveQualityOptionRowState(
      isLocal = false,
      isActualPlaying = true,
      trackHasQuality = true,
      apiHasQuality = false,
    )
    assertTrue(hrRow.isSupported)
    assertFalse(hrRow.showSourceUndeclaredTip)
    assertFalse(hrRow.showTrackUnsupportedTip)
  }

  @Test
  fun qualitySheetShowsDowngradeAndUndeclaredTipWhenNotActivelyPlayingHigherTier() {
    val state = PlaybackUiState(
      activeQuality = "320k",
      audioFormat = AudioFormatSnapshot(
        codec = "MP3",
        mimeType = "audio/mpeg",
        sampleRate = 44_100,
        bitDepth = 0,
        bitrate = 320_000,
        channelCount = 2,
      ),
    )
    val effective = resolveEffectivePlaybackQuality(state, preferredQuality = "flac24bit")
    val notice = resolveQualityCardNotice(
      effective = effective,
      isLocal = false,
      preferredQuality = "flac24bit",
      apiQualities = setOf("128k", "320k"),
    )
    assertEquals(QualityCardNotice.DOWNGRADED, notice)

    val hrRow = resolveQualityOptionRowState(
      isLocal = false,
      isActualPlaying = false,
      trackHasQuality = true,
      apiHasQuality = false,
    )
    assertFalse(hrRow.isSupported)
    assertTrue(hrRow.showSourceUndeclaredTip)
  }
}
