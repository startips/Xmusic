package com.startips.xmusic

import androidx.annotation.OptIn
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.exoplayer.ExoPlaybackException
import com.startips.xmusic.playback.PlaybackManager
import com.startips.xmusic.playback.PlaybackManager.Companion.CachedTrackEntry
import com.startips.xmusic.playback.XmusicPlayerController
import com.startips.xmusic.playback.cache.PlayerMediaCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(UnstableApi::class)
class MediaCachePlaybackUnitTest {

  @Test
  fun spanPrefixComplete_acceptsFullFlacAndMp3MissingId3v1Tail() {
    // Full FLAC
    assertTrue(PlayerMediaCache.isSpanPrefixComplete(31_646_511L, 31_646_511L))
    // MP3 missing 128-byte ID3v1 trailer (real observed values)
    assertTrue(PlayerMediaCache.isSpanPrefixComplete(7_403_308L, 7_403_180L))
    assertTrue(PlayerMediaCache.isSpanPrefixComplete(2_961_451L, 2_961_323L))
    // Boundary at 256-byte tolerance
    assertTrue(PlayerMediaCache.isSpanPrefixComplete(1_000_000L, 1_000_000L - 256L))
    assertFalse(PlayerMediaCache.isSpanPrefixComplete(1_000_000L, 1_000_000L - 257L))
    // Partially prefetched track (5 MB / 31 MB) must not count as fully cached
    assertFalse(PlayerMediaCache.isSpanPrefixComplete(31_386_542L, 5_242_880L))
    // Small payloads <= 4096 bytes require exact full length
    assertTrue(PlayerMediaCache.isSpanPrefixComplete(4096L, 4096L))
    assertFalse(PlayerMediaCache.isSpanPrefixComplete(4096L, 4095L))
    // Unknown or invalid lengths
    assertFalse(PlayerMediaCache.isSpanPrefixComplete(0L, 0L))
    assertFalse(PlayerMediaCache.isSpanPrefixComplete(-1L, 1024L))
  }

  @Test
  fun mediaCacheIndex_roundTripsSerializationAndHandlesCrossSourceEntries() {
    val entries = listOf(
      CachedTrackEntry(
        trackId = "wy_108914",
        apiId = "api_1",
        requestedQuality = "flac",
        actualQuality = "flac",
        effectiveTrackId = "wy_108914",
        effectiveSource = "wy",
        effectiveImg = "https://example.com/a.jpg",
        cacheKey = "api_1_wy_108914_flac",
        lastUrl = "https://cdn.example.com/a.flac",
        updatedAtMs = 1000L,
      ),
      CachedTrackEntry(
        trackId = "tx_001",
        apiId = "api_1",
        requestedQuality = "flac",
        actualQuality = "320k",
        effectiveTrackId = "wy_999",
        effectiveSource = "wy",
        effectiveImg = null,
        cacheKey = "api_1_wy_999_320k",
        lastUrl = "",
        updatedAtMs = 2000L,
      ),
    )

    val json = PlaybackManager.serializeMediaCacheIndex(entries)
    val parsed = PlaybackManager.parseMediaCacheIndex(json)

    assertEquals(2, parsed.size)
    // Sorted newest first
    assertEquals("tx_001", parsed[0].trackId)
    assertEquals("wy_999", parsed[0].effectiveTrackId)
    assertEquals("wy", parsed[0].effectiveSource)
    assertEquals("flac", parsed[0].requestedQuality)
    assertEquals("320k", parsed[0].actualQuality)
    assertEquals("${PlaybackManager.CACHE_ONLY_PLACEHOLDER_PREFIX}api_1_wy_999_320k", parsed[0].lastUrl)

    assertEquals("wy_108914", parsed[1].trackId)
    assertEquals("https://example.com/a.jpg", parsed[1].effectiveImg)
    assertEquals("https://cdn.example.com/a.flac", parsed[1].lastUrl)
  }

  @Test
  fun selectCachedTrackEntry_respectsApiIdQualityAndDiskCacheState() {
    val downgradedEntry = CachedTrackEntry(
      trackId = "tx_1",
      apiId = "api_1",
      requestedQuality = "flac",
      actualQuality = "320k",
      effectiveTrackId = "wy_1",
      effectiveSource = "wy",
      cacheKey = "api_1_wy_1_320k",
      lastUrl = "https://cdn.example.com/1.mp3",
      updatedAtMs = 100L,
    )
    val exactFlacEntry = CachedTrackEntry(
      trackId = "wy_2",
      apiId = "api_1",
      requestedQuality = "flac",
      actualQuality = "flac",
      effectiveTrackId = "wy_2",
      effectiveSource = "wy",
      cacheKey = "api_1_wy_2_flac",
      lastUrl = "https://cdn.example.com/2.flac",
      updatedAtMs = 200L,
    )
    val only320kRequested = CachedTrackEntry(
      trackId = "wy_3",
      apiId = "api_1",
      requestedQuality = "320k",
      actualQuality = "320k",
      effectiveTrackId = "wy_3",
      effectiveSource = "wy",
      cacheKey = "api_1_wy_3_320k",
      lastUrl = "https://cdn.example.com/3.mp3",
      updatedAtMs = 300L,
    )
    val entries = listOf(downgradedEntry, exactFlacEntry, only320kRequested)
    val cachedKeys = setOf("api_1_wy_1_320k", "api_1_wy_2_flac", "api_1_wy_3_320k")

    // Cross-source + downgraded quality matches when preferredQuality == "flac"
    val hit1 = PlaybackManager.selectCachedTrackEntry(entries, "tx_1", "api_1", "flac") { it in cachedKeys }
    assertNotNull(hit1)
    assertEquals("api_1_wy_1_320k", hit1!!.cacheKey)
    assertEquals("wy", hit1.effectiveSource)

    // Also matches if user later switches preferredQuality down to "320k"
    val hit1At320 = PlaybackManager.selectCachedTrackEntry(entries, "tx_1", "api_1", "320k") { it in cachedKeys }
    assertNotNull(hit1At320)
    assertEquals("api_1_wy_1_320k", hit1At320!!.cacheKey)

    // Does NOT serve 320k cache when user upgraded preferredQuality from 320k -> flac
    val missUpgrade = PlaybackManager.selectCachedTrackEntry(entries, "wy_3", "api_1", "flac") { it in cachedKeys }
    assertNull(missUpgrade)

    // Does NOT match different active custom source API
    val missApi = PlaybackManager.selectCachedTrackEntry(entries, "wy_2", "api_other", "flac") { it in cachedKeys }
    assertNull(missApi)

    // Does NOT match if SimpleCache evicted or only partially cached the key
    val missDisk = PlaybackManager.selectCachedTrackEntry(entries, "wy_2", "api_1", "flac") { false }
    assertNull(missDisk)
  }

  @Test
  fun shouldEvictCacheOnError_preservesCacheOnHttpExpiryAndEvictsOnParseOrCacheCorruption() {
    val http410Error = PlaybackException(
      "HTTP 410 Gone",
      IOException("Response code: 410"),
      PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    )
    assertFalse(XmusicPlayerController.shouldEvictCacheOnError(http410Error))

    val netTimeoutError = PlaybackException(
      "Network timeout",
      IOException("timeout"),
      PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    )
    assertFalse(XmusicPlayerController.shouldEvictCacheOnError(netTimeoutError))

    val offlineError = PlaybackException(
      "Network unreachable",
      IOException("Unable to resolve host"),
      PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    )
    assertFalse(XmusicPlayerController.shouldEvictCacheOnError(offlineError))

    val parseEx = ParserException.createForMalformedContainer("not audio", null)
    val parseError = ExoPlaybackException.createForSource(parseEx, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED)
    assertTrue(XmusicPlayerController.shouldEvictCacheOnError(parseError))

    val unsupportedContainerError = PlaybackException(
      "Unsupported container",
      null,
      PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    )
    assertTrue(XmusicPlayerController.shouldEvictCacheOnError(unsupportedContainerError))

    val cacheEx = Cache.CacheException("corrupt span")
    val cacheError = ExoPlaybackException.createForSource(cacheEx, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
    assertTrue(XmusicPlayerController.shouldEvictCacheOnError(cacheError))
  }
}
