package com.startips.xmusic

import com.startips.xmusic.playback.lyric.LyricLine
import com.startips.xmusic.playback.lyric.LyricPlayer
import com.startips.xmusic.playback.PlaybackRecoveryStore
import com.startips.xmusic.playback.cache.PlayerMediaCache
import com.startips.xmusic.playback.dsp.AudioSpectrumEngine
import com.startips.xmusic.playback.dsp.XmusicDspAudioProcessor
import com.startips.xmusic.playback.dsp.XmusicDspConfig
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import com.startips.xmusic.playback.session.XmusicMediaNotificationManager
import com.startips.xmusic.ui.splash.SplashTimingPolicy
import com.startips.xmusic.data.musicsdk.nativebridge.AndroidHostHttpClient
import com.startips.xmusic.data.storage.XmusicStorageEngine
import com.startips.xmusic.sdk.NativeHttpMethod
import com.startips.xmusic.sdk.NativeHttpRequest
import com.startips.xmusic.sdk.NativeSdkConfig
import com.startips.xmusic.sdk.NativeUserApiScriptInfo
import com.startips.xmusic.sdk.NativeUserApiStatus
import com.startips.xmusic.sdk.NativeXmusicSdk
import com.startips.xmusic.widget.XmusicWidgetUpdater
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.Executors

class XmusicCoreUnitTest {
  @Test
  fun dspConfig_clampsValuesAndIncrementsVersion() {
    val beforeVer = XmusicDspConfig.getConfigVersion()
    XmusicDspConfig.updateConfig(
      isEnabled = true,
      nextBandsMb = intArrayOf(-2000, 2000, 300, -500, 0),
      nextBassStrength = 1500,
      nextLoudnessGainMb = -200,
    )
    val bandsOut = IntArray(5)
    val extraOut = IntArray(3)
    val afterVer = XmusicDspConfig.copySnapshot(bandsOut, extraOut)

    assertTrue(afterVer > beforeVer)
    assertTrue(XmusicDspConfig.isEnabled())
    assertEquals(-1500, bandsOut[0])
    assertEquals(1500, bandsOut[1])
    assertEquals(300, bandsOut[2])
    assertEquals(-500, bandsOut[3])
    assertEquals(0, bandsOut[4])
    assertEquals(1, extraOut[0])
    assertEquals(1000, extraOut[1])
    assertEquals(0, extraOut[2])
  }

  @Test
  fun lyricPlayer_parsesCentisecondLrcAndTranslations() {
    var parsed: List<LyricLine> = emptyList()
    val player = object : LyricPlayer() {
      override fun onSetLyric(lines: List<LyricLine>) {
        parsed = lines
      }
    }
    val lrc = """
      [ti:Test Song]
      [offset:100]
      [00:01.50]First line
      [00:03.25]Second line
    """.trimIndent()
    val trans = """
      [00:01.50]第一行
      [00:03.25]第二行
    """.trimIndent()

    player.setLyric(lrc, listOf(trans))
    assertEquals(2, parsed.size)
    assertEquals(1500, parsed[0].time)
    assertEquals("First line", parsed[0].text)
    assertEquals(listOf("第一行"), parsed[0].extendedLyrics)
    assertEquals(3250, parsed[1].time)
    assertEquals("Second line", parsed[1].text)
    assertEquals(listOf("第二行"), parsed[1].extendedLyrics)
  }

  @Test
  fun lyricPlayer_parsesMillisecondLrcWithLeadingZeros() {
    var parsed: List<LyricLine> = emptyList()
    val player = object : LyricPlayer() {
      override fun onSetLyric(lines: List<LyricLine>) {
        parsed = lines
      }
    }
    val lrc = """
      [00:01.050]Line A
      [00:03.250]Line B
    """.trimIndent()
    player.setLyric(lrc, emptyList())
    assertEquals(2, parsed.size)
    assertEquals(1050, parsed[0].time)
    assertEquals(3250, parsed[1].time)
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun storageWriteDispatcher_preservesStrictFifoOrder() = runBlocking {
    val fifo = Dispatchers.IO.limitedParallelism(1)
    val observed = Collections.synchronizedList(ArrayList<Int>())
    val jobs = (1..200).map { seq ->
      launch(fifo) {
        observed.add(seq)
      }
    }
    jobs.joinAll()
    assertEquals((1..200).toList(), observed)
  }

  @Test
  fun playerMediaCache_returnsFalseSafelyWhenUninitialized() {
    assertFalse(PlayerMediaCache.isCached("nonexistent_key"))
    assertFalse(PlayerMediaCache.isLeadingCached("nonexistent_key"))
  }

  @Test
  fun rustQuickJsUserApi_executesLoopbackHttpBridgeAndResolvesUrl() {
    val server = ServerSocket(0)
    val port = server.localPort
    val pool = Executors.newCachedThreadPool()
    val serverThread = Thread {
      try {
        while (!server.isClosed) {
          val sock = server.accept()
          pool.execute {
            try {
              val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
              val requestLine = reader.readLine() ?: ""
              while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
              }
              val body = """{"status":"ok","url":"https://cdn.example.test/resolved.flac","path":"$requestLine"}"""
              val resp = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: ${body.toByteArray(StandardCharsets.UTF_8).size}\r\n" +
                "Connection: close\r\n\r\n" +
                body
              sock.getOutputStream().write(resp.toByteArray(StandardCharsets.UTF_8))
              sock.getOutputStream().flush()
            } catch (_: Exception) {
            } finally {
              try { sock.close() } catch (_: Exception) {}
            }
          }
        }
      } catch (_: Exception) {}
    }
    serverThread.isDaemon = true
    serverThread.start()

    val hostHttp = AndroidHostHttpClient()
    AndroidHostHttpClient.allowLoopbackForTest = true
    val sdk = NativeXmusicSdk(
      http = hostHttp,
      config = NativeSdkConfig(cacheDir = null, hotUpdatePublicKeyB64 = null, hotUpdateManifestUrl = null),
    )
    sdk.userApiSetAllowLoopbackForTest(true)
    try {
      // Direct host HTTP loopback check
      val resp = hostHttp.execute(
        NativeHttpRequest(
          method = NativeHttpMethod.GET,
          url = "http://127.0.0.1:$port/fast",
          headers = emptyList(),
          body = null,
          timeoutMs = 5_000u,
          enforceSsrf = true,
        ),
      )
      assertEquals(200u.toUShort(), resp.statusCode)
      assertEquals("ok", JSONObject(String(resp.body, StandardCharsets.UTF_8)).getString("status"))

      // End-to-end Rust QuickJS-NG custom source script hitting local server via AndroidHostHttpClient
      val script = """
        /**
         * @name LoopbackApi
         * @description Integration test script
         * @version 1.0.0
         * @author Xmusic
         * @homepage https://example.test
         */
        const { EVENT_NAMES, on, send, request } = globalThis.lx;
        on(EVENT_NAMES.request, ({ source, action, info }) => {
          return new Promise((resolve, reject) => {
            request('http://127.0.0.1:$port/resolve', { method: 'get' }, (err, r, body) => {
              if (err) return reject(err);
              resolve(body.url);
            });
          });
        });
        send(EVENT_NAMES.inited, {
          openDevTools: false,
          sources: { wy: { name: 'wy', type: 'music', actions: ['musicUrl'], qualitys: ['128k', 'flac'] } }
        });
      """.trimIndent()

      val st = sdk.userApiLoadScript(
        NativeUserApiScriptInfo("loop_test", "LoopbackApi", "desc", "1.0.0", "Xmusic", "https://example.test", script),
        5_000u,
      )
      assertTrue("Expected Ready status, got $st", st is NativeUserApiStatus.Ready)

      val resolved = sdk.userApiResolveMusicUrl(
        com.startips.xmusic.sdk.NativeMusicTrack(
          id = "wy_1",
          source = "wy",
          songId = "1",
          name = "晴天",
          singer = "周杰伦",
          albumName = "叶惠美",
          albumId = null,
          interval = "04:29",
          durationSec = 269.0,
          img = null,
          qualities = listOf(com.startips.xmusic.sdk.NativeQualityInfo("flac", "30MB", null)),
          hash = null,
          strMediaMid = null,
          albumMid = null,
          txSongId = null,
          copyrightId = null,
          lrcUrl = null,
          mrcUrl = null,
          trcUrl = null,
        ),
        "flac",
        false,
      )
      assertEquals("https://cdn.example.test/resolved.flac", resolved.url)
      assertEquals("flac", resolved.actualQuality)
      sdk.userApiUnloadScript()
    } finally {
      sdk.userApiSetAllowLoopbackForTest(false)
      AndroidHostHttpClient.allowLoopbackForTest = false
      sdk.close()
      try { server.close() } catch (_: Exception) {}
      pool.shutdownNow()
    }
  }

  @Test
  fun storageEngine_parsesPlaylistEntriesAndComputesO1InsertPositions() {
    val json = """[{"id":"a","name":"Song A"},{"id":"b","name":"Song B"},{"id":"a","name":"Dup A"}]"""
    val parsed = XmusicStorageEngine.parsePlaylistJsonEntries(json)
    assertEquals(2, parsed.size)
    assertEquals("a", parsed[0].first)
    assertEquals("b", parsed[1].first)

    // Top insert into [0, 1] -> [-2, -1] (preserves order before 0 with zero shifts!)
    val topPos = XmusicStorageEngine.computeInsertPositions(minPos = 0L, maxPos = 1L, count = 2, atTop = true)
    assertEquals(listOf(-2L, -1L), topPos.toList())

    // Bottom insert into [-2, 1] -> [2, 3]
    val botPos = XmusicStorageEngine.computeInsertPositions(minPos = -2L, maxPos = 1L, count = 2, atTop = false)
    assertEquals(listOf(2L, 3L), botPos.toList())

    // Empty playlist insert
    val emptyBot = XmusicStorageEngine.computeInsertPositions(minPos = null, maxPos = null, count = 3, atTop = false)
    assertEquals(listOf(0L, 1L, 2L), emptyBot.toList())
  }

  @Test
  fun playbackRecoveryStore_roundTripsHeaders() {
    val serialized = PlaybackRecoveryStore.serializeHeaders(mapOf("Referer" to "https://example.com", "Cookie" to "a=1"))
    val deserialized = PlaybackRecoveryStore.deserializeHeaders(serialized)
    assertNotNull(deserialized)
    assertEquals("https://example.com", deserialized!!["Referer"])
    assertEquals("a=1", deserialized["Cookie"])
    assertNull(PlaybackRecoveryStore.deserializeHeaders(""))
  }

  @Test
  fun audioSpectrumEngine_detectsLowVsHighFrequencyTones() {
    AudioSpectrumEngine.reset()
    val sr = 48000
    val bands = FloatArray(AudioSpectrumEngine.BAND_COUNT)
    val energies = FloatArray(3)
    var ts = 1_000_000_000L

    // Feed 3 frames of 100 Hz bass tone
    for (i in 0 until AudioSpectrumEngine.FFT_SIZE * 3) {
      val s = (0.65 * sin(2.0 * PI * 100.0 * i / sr)).toFloat()
      ts += 20_833L
      AudioSpectrumEngine.pushMonoSample(s, sr, ts)
    }
    assertTrue(AudioSpectrumEngine.sampleSpectrum(bands, energies, ts + 180_000_000L))
    for (b in bands) assertTrue("Band out of [0,1]: $b", b in 0f..1f)
    assertTrue("Expected bass > treble for 100Hz, got bass=${energies[0]} treble=${energies[2]}", energies[0] > energies[2] + 0.2f)

    // Reset and feed 3 frames of 6000 Hz treble tone
    AudioSpectrumEngine.reset()
    for (i in 0 until AudioSpectrumEngine.FFT_SIZE * 3) {
      val s = (0.65 * sin(2.0 * PI * 6000.0 * i / sr)).toFloat()
      ts += 20_833L
      AudioSpectrumEngine.pushMonoSample(s, sr, ts)
    }
    assertTrue(AudioSpectrumEngine.sampleSpectrum(bands, energies, ts + 180_000_000L))
    assertTrue("Expected treble > bass for 6000Hz, got treble=${energies[2]} bass=${energies[0]}", energies[2] > energies[0] + 0.2f)
  }

  @Test
  fun audioSpectrumEngine_consumerRefCountAndPresenceCallback() {
    while (AudioSpectrumEngine.hasConsumers()) AudioSpectrumEngine.unregisterConsumer()
    val events = mutableListOf<Boolean>()
    AudioSpectrumEngine.onConsumerPresenceChanged = { events.add(it) }
    try {
      AudioSpectrumEngine.registerConsumer()
      AudioSpectrumEngine.registerConsumer()
      assertTrue(AudioSpectrumEngine.hasConsumers())
      AudioSpectrumEngine.unregisterConsumer()
      assertTrue(AudioSpectrumEngine.hasConsumers())
      AudioSpectrumEngine.unregisterConsumer()
      assertFalse(AudioSpectrumEngine.hasConsumers())
      // Extra unregister must not underflow
      AudioSpectrumEngine.unregisterConsumer()
      assertFalse(AudioSpectrumEngine.hasConsumers())
      assertEquals(listOf(true, false), events)
    } finally {
      AudioSpectrumEngine.onConsumerPresenceChanged = null
    }
  }

  @Test
  fun audioSpectrumEngine_latencyAlignedSamplingAndStaleDecay() {
    AudioSpectrumEngine.reset()
    val sr = 48000
    val bands = FloatArray(AudioSpectrumEngine.BAND_COUNT)
    val energies = FloatArray(3)
    var ts = 5_000_000_000L

    // Earlier burst: 100Hz bass around ts = 5.05s
    for (i in 0 until AudioSpectrumEngine.FFT_SIZE * 2) {
      ts += 20_833L
      AudioSpectrumEngine.pushMonoSample((0.6f * sin(2.0 * PI * 100.0 * i / sr)).toFloat(), sr, ts)
    }
    val bassFrameTs = ts

    // 180ms later burst: 7000Hz treble
    for (i in 0 until AudioSpectrumEngine.FFT_SIZE * 8) {
      ts += 20_833L
      AudioSpectrumEngine.pushMonoSample((0.6f * sin(2.0 * PI * 7000.0 * i / sr)).toFloat(), sr, ts)
    }

    // Sampling with 180ms A/V latency near bassFrameTs + 180ms should pick the earlier bass frame
    assertTrue(AudioSpectrumEngine.sampleSpectrum(bands, energies, nowNs = bassFrameTs + 180_000_000L, latencyNs = 180_000_000L))
    assertTrue("Expected latency-aligned bass frame, got bass=${energies[0]} treble=${energies[2]}", energies[0] > energies[2])

    // Past stale timeout -> returns false and zeros outputs
    assertFalse(AudioSpectrumEngine.sampleSpectrum(bands, energies, nowNs = ts + 1_000_000_000L, latencyNs = 180_000_000L))
    assertEquals(0f, energies[0], 0.0001f)
    assertEquals(0f, bands[0], 0.0001f)
  }

  @Test
  fun mediaNotification_resolveEffectiveDurationUsesPlayerFallbackOnGaplessAutoAdvance() {
    val resolved = XmusicMediaNotificationManager.resolveEffectiveDurationMs(
      explicitDurationMs = 0L,
      playerDurationMs = 245_000L,
      isSwitchingTrack = false,
      hasActiveTrack = true,
    )
    assertEquals(245_000L, resolved)
  }

  @Test
  fun mediaNotification_resolveEffectiveDurationSuppressesStaleDurationWhileSwitching() {
    val resolved = XmusicMediaNotificationManager.resolveEffectiveDurationMs(
      explicitDurationMs = 0L,
      playerDurationMs = 245_000L,
      isSwitchingTrack = true,
      hasActiveTrack = true,
    )
    assertEquals(0L, resolved)
  }

  @Test
  fun mediaNotification_resolveEffectiveDurationPrefersExplicitAndGuardsInvalidValues() {
    assertEquals(
      180_000L,
      XmusicMediaNotificationManager.resolveEffectiveDurationMs(
        explicitDurationMs = 180_000L,
        playerDurationMs = 245_000L,
        isSwitchingTrack = true,
        hasActiveTrack = false,
      ),
    )
    assertEquals(
      0L,
      XmusicMediaNotificationManager.resolveEffectiveDurationMs(
        explicitDurationMs = 0L,
        playerDurationMs = -1L,
        isSwitchingTrack = false,
        hasActiveTrack = true,
      ),
    )
    assertEquals(
      0L,
      XmusicMediaNotificationManager.resolveEffectiveDurationMs(
        explicitDurationMs = 0L,
        playerDurationMs = 200_000L,
        isSwitchingTrack = false,
        hasActiveTrack = false,
      ),
    )
  }

  @Test
  fun mediaNotification_shouldSyncDurationUpdateDeduplicatesAndIgnoresNonPositive() {
    assertTrue(XmusicMediaNotificationManager.shouldSyncDurationUpdate(0L, 215_000L))
    assertFalse(XmusicMediaNotificationManager.shouldSyncDurationUpdate(215_000L, 215_000L))
    assertTrue(XmusicMediaNotificationManager.shouldSyncDurationUpdate(215_000L, 198_000L))
    assertFalse(XmusicMediaNotificationManager.shouldSyncDurationUpdate(215_000L, 0L))
    assertFalse(XmusicMediaNotificationManager.shouldSyncDurationUpdate(0L, -500L))
  }

  @Test
  fun splashTimingPolicy_respectsMinHoldTapSkipAndReducedMotion() {
    assertEquals(
      SplashTimingPolicy.MIN_DISPLAY_MS - 400L,
      SplashTimingPolicy.computeRemainingHoldMs(elapsedMs = 400L, reducedMotion = false, userSkipped = false),
    )
    assertEquals(
      0L,
      SplashTimingPolicy.computeRemainingHoldMs(elapsedMs = 2200L, reducedMotion = false, userSkipped = false),
    )
    // Tap-to-skip bypasses remaining hold after guard window
    assertEquals(
      0L,
      SplashTimingPolicy.computeRemainingHoldMs(elapsedMs = 500L, reducedMotion = false, userSkipped = true),
    )
    // Early tap before guard window does not immediately skip
    assertTrue(
      SplashTimingPolicy.computeRemainingHoldMs(elapsedMs = 100L, reducedMotion = false, userSkipped = true) > 0L,
    )
    // Reduced motion shortens hold cleanly
    assertEquals(
      80L,
      SplashTimingPolicy.computeRemainingHoldMs(elapsedMs = 200L, reducedMotion = true, userSkipped = false),
    )
  }

  @Test
  fun splashTimingPolicy_emergenceEaseIsBoundedAndMonotonic() {
    assertEquals(0f, SplashTimingPolicy.emergenceEase(0f), 0.0001f)
    assertEquals(1f, SplashTimingPolicy.emergenceEase(1f), 0.0001f)
    var prev = 0f
    for (i in 1..100) {
      val cur = SplashTimingPolicy.emergenceEase(i / 100f)
      assertTrue("Expected monotonic emergence curve at step $i: prev=$prev cur=$cur", cur >= prev)
      assertTrue("Expected value in [0,1]: $cur", cur in 0f..1f)
      prev = cur
    }
  }

  @Test
  fun lyricPlayer_parsesLeadingZeroCentisecondsAndMatchesTranslations() {
    var parsed: List<LyricLine> = emptyList()
    val player = object : LyricPlayer() {
      override fun onSetLyric(lines: List<LyricLine>) {
        parsed = lines
      }
    }
    val lrc = """
      [00:01.05]Line A
      [00:02.5]Line B
      [00:03.005]Line C
    """.trimIndent()
    val trans = "[0:1.050]第一行"

    player.setLyric(lrc, listOf(trans))
    assertEquals(3, parsed.size)
    assertEquals(1050, parsed[0].time)
    assertEquals("Line A", parsed[0].text)
    assertEquals(listOf("第一行"), parsed[0].extendedLyrics)
    assertEquals(2500, parsed[1].time)
    assertEquals(3005, parsed[2].time)
  }

  @Test
  fun dspConfig_notifiesOnEnabledChangedOnlyOnTransitions() {
    XmusicDspConfig.updateVolumeNorm(false)
    XmusicDspConfig.updateConfig(false, intArrayOf(0, 0, 0, 0, 0), 0, 0)
    val events = mutableListOf<Boolean>()
    XmusicDspConfig.onEnabledChanged = { events.add(it) }
    try {
      XmusicDspConfig.updateConfig(false, intArrayOf(100, 0, 0, 0, 0), 0, 0)
      XmusicDspConfig.updateConfig(true, intArrayOf(100, 0, 0, 0, 0), 0, 0)
      XmusicDspConfig.updateConfig(true, intArrayOf(200, 0, 0, 0, 0), 100, 50)
      XmusicDspConfig.updateConfig(false, intArrayOf(0, 0, 0, 0, 0), 0, 0)
      assertEquals(listOf(true, false), events)
    } finally {
      XmusicDspConfig.onEnabledChanged = null
      XmusicDspConfig.updateVolumeNorm(false)
    }
  }

  @Test
  fun dspConfig_replayGainAndR128ParsersHandleValidAndInvalidInputs() {
    assertEquals(-6.42f, XmusicDspConfig.parseReplayGainDb("-6.42 dB"), 0.001f)
    assertEquals(3.5f, XmusicDspConfig.parseReplayGainDb("+3.5dB"), 0.001f)
    assertTrue(XmusicDspConfig.parseReplayGainDb("invalid").isNaN())

    assertEquals(0.985f, XmusicDspConfig.parseReplayPeak("0.985000"), 0.0001f)
    assertTrue(XmusicDspConfig.parseReplayPeak("0").isNaN())
    assertTrue(XmusicDspConfig.parseReplayPeak("abc").isNaN())

    assertEquals(5.0f, XmusicDspConfig.parseR128GainDb("0"), 0.001f)
    assertEquals(3.0f, XmusicDspConfig.parseR128GainDb("-512"), 0.001f)
    assertTrue(XmusicDspConfig.parseR128GainDb("bad").isNaN())
  }

  @Test
  fun dspConfig_volumeNormTracksCombinedDspActiveState() {
    XmusicDspConfig.updateVolumeNorm(false)
    XmusicDspConfig.updateConfig(false, intArrayOf(0, 0, 0, 0, 0), 0, 0)
    assertFalse(XmusicDspConfig.isDspActive())

    val events = mutableListOf<Boolean>()
    XmusicDspConfig.onEnabledChanged = { events.add(it) }
    try {
      XmusicDspConfig.updateVolumeNorm(true)
      assertTrue(XmusicDspConfig.isDspActive())
      XmusicDspConfig.updateConfig(true, intArrayOf(0, 0, 0, 0, 0), 0, 0)
      XmusicDspConfig.updateConfig(false, intArrayOf(0, 0, 0, 0, 0), 0, 0)
      assertTrue(XmusicDspConfig.isDspActive())
      XmusicDspConfig.updateVolumeNorm(false)
      assertFalse(XmusicDspConfig.isDspActive())
      assertEquals(listOf(true, false), events)
    } finally {
      XmusicDspConfig.onEnabledChanged = null
      XmusicDspConfig.updateVolumeNorm(false)
      XmusicDspConfig.updateConfig(false, intArrayOf(0, 0, 0, 0, 0), 0, 0)
    }
  }

  @Test
  fun dspAudioProcessor_stereoLinkedLimiterClampsHighGainAndPreservesBalance() {
    val proc = XmusicDspAudioProcessor.instance
    try {
      XmusicDspConfig.clearTrackReplayGain()
      XmusicDspConfig.updateVolumeNorm(false)
      // +12dB loudness gain on a 0.9 amplitude L / 0.45 amplitude R stereo signal would clip to >3.5 without limiter
      XmusicDspConfig.updateConfig(true, intArrayOf(0, 0, 0, 0, 0), 0, 1200)
      proc.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
      proc.flush()

      val frames = 2048
      val inBuf = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
      for (i in 0 until frames) {
        val phase = 2.0 * PI * 440.0 * i / 48000.0
        val left = (0.9 * sin(phase) * 32767.0).toInt().toShort()
        val right = (0.45 * sin(phase) * 32767.0).toInt().toShort()
        inBuf.putShort(left)
        inBuf.putShort(right)
      }
      inBuf.flip()
      proc.queueInput(inBuf)
      val outBuf = proc.output.order(ByteOrder.nativeOrder())
      assertEquals(frames * 4, outBuf.remaining())

      // Skip first 512 frames (~10ms de-click + 1ms limiter attack settle), check steady-state envelope & 2:1 L/R ratio
      outBuf.position(512 * 4)
      var peakL = 0
      var peakR = 0
      while (outBuf.hasRemaining()) {
        val l = abs(outBuf.short.toInt())
        val r = abs(outBuf.short.toInt())
        if (l > peakL) peakL = l
        if (r > peakR) peakR = r
      }
      // Limiter ceiling is 0.96 -> steady peak should be near ~31457, strictly under hard clipping (32767)
      assertTrue("Expected limited left peak <= 32500, got $peakL", peakL in 25000..32500)
      val ratio = peakL.toDouble() / peakR.toDouble()
      assertTrue("Expected stereo L/R ratio preserved near 2.0, got $ratio", ratio in 1.85..2.15)
    } finally {
      XmusicDspConfig.updateConfig(false, intArrayOf(0, 0, 0, 0, 0), 0, 0)
      proc.reset()
    }
  }

  @Test
  fun storageEngine_strictPlaylistParserRejectsMalformedJson() {
    assertTrue(XmusicStorageEngine.parsePlaylistJsonEntriesStrict("").isEmpty())
    assertTrue(XmusicStorageEngine.parsePlaylistJsonEntriesStrict("[]").isEmpty())
    val valid = XmusicStorageEngine.parsePlaylistJsonEntriesStrict("""[{"id":"t1","name":"One"}]""")
    assertEquals(1, valid.size)
    assertEquals("t1", valid[0].first)
    try {
      XmusicStorageEngine.parsePlaylistJsonEntriesStrict("{broken")
      fail("Expected JSONException for malformed playlist JSON")
    } catch (_: JSONException) {
    }
  }

  @Test
  fun audioSpectrumEngine_defaultTimestampSamplesWithoutExplicitNowNs() {
    AudioSpectrumEngine.reset()
    val sr = 48000
    val bands = FloatArray(AudioSpectrumEngine.BAND_COUNT)
    val energies = FloatArray(3)
    for (i in 0 until AudioSpectrumEngine.FFT_SIZE * 2) {
      val s = (0.5 * sin(2.0 * PI * 220.0 * i / sr)).toFloat()
      AudioSpectrumEngine.pushMonoSample(s, sr)
    }
    assertTrue(AudioSpectrumEngine.sampleSpectrum(bands, energies))
  }

  @Test
  fun loadErrorPolicy_classifiesFastFailAndRetryableHttpCodes() {
    for (code in intArrayOf(400, 401, 403, 404, 410, 416)) {
      assertTrue("Expected fast-fail for HTTP $code", PlayerMediaCache.XmusicLoadErrorHandlingPolicy.isFastFailHttpStatus(code))
    }
    for (code in intArrayOf(408, 429, 500, 502, 503, 504)) {
      assertFalse("Expected retryable for HTTP $code", PlayerMediaCache.XmusicLoadErrorHandlingPolicy.isFastFailHttpStatus(code))
    }
  }

  @Test
  fun userApiUrlCache_enforcesTtlExpiration() {
    val ttl = com.startips.xmusic.data.script.UserApiRepository.URL_CACHE_TTL_MS
    val t0 = 1_700_000_000_000L
    assertTrue(com.startips.xmusic.data.script.UserApiRepository.isUrlCacheEntryFresh(t0, t0))
    assertTrue(com.startips.xmusic.data.script.UserApiRepository.isUrlCacheEntryFresh(t0, t0 + ttl - 1L))
    assertFalse(com.startips.xmusic.data.script.UserApiRepository.isUrlCacheEntryFresh(t0, t0 + ttl))
    assertFalse(com.startips.xmusic.data.script.UserApiRepository.isUrlCacheEntryFresh(t0, t0 + ttl + 60_000L))
    assertFalse(com.startips.xmusic.data.script.UserApiRepository.isUrlCacheEntryFresh(0L, t0))
    assertFalse(com.startips.xmusic.data.script.UserApiRepository.isUrlCacheEntryFresh(t0, t0 - 1_000L))
  }

  @Test
  fun playbackSourceErrorRecovery_preservesMidSongPositionAndClampsNearEof() {
    // Mid-song 410/416 resumes at current playback position rather than restarting from 00:00
    assertEquals(95.4, com.startips.xmusic.playback.PlaybackManager.computeSourceErrorResumeSec(95.4, 95.1, 240.0), 1e-6)
    assertEquals(128.0, com.startips.xmusic.playback.PlaybackManager.computeSourceErrorResumeSec(0.0, 128.0, 240.0), 1e-6)
    // Startup failures (< 1s) restart cleanly from 0.0
    assertEquals(0.0, com.startips.xmusic.playback.PlaybackManager.computeSourceErrorResumeSec(0.4, 0.2, 240.0), 1e-6)
    // Near-EOF failures clamp safely 2 seconds before duration to avoid seeking past EOF
    assertEquals(238.0, com.startips.xmusic.playback.PlaybackManager.computeSourceErrorResumeSec(239.5, 239.2, 240.0), 1e-6)
    // Unknown duration (0.0) still preserves valid playback position
    assertEquals(63.2, com.startips.xmusic.playback.PlaybackManager.computeSourceErrorResumeSec(63.2, 63.0, 0.0), 1e-6)
    // Non-finite values are safely ignored
    assertEquals(42.0, com.startips.xmusic.playback.PlaybackManager.computeSourceErrorResumeSec(Double.NaN, 42.0, 200.0), 1e-6)
  }

  @Test
  fun playerController_isolatesQueuedNextTrackErrorsEvenWithoutPeriodId() {
    val curUrl = "https://cdn.example.com/track-a.flac"
    val nextUrl = "https://cdn.example.com/track-b.flac"
    // Case 1: failedPeriodIndex > 0 isolates queued next error
    assertTrue(
      com.startips.xmusic.playback.XmusicPlayerController.isErrorFromQueuedNextTrack(
        failedPeriodIndex = 1,
        currentMediaItemIndex = 0,
        hasActiveTrack = true,
        queuedNextUrl = nextUrl,
        currentTrackUrl = curUrl,
        failedHttpUrl = null,
      ),
    )
    // Case 2: mediaPeriodId == null (failedPeriodIndex == INDEX_UNSET), but HTTP URI matches queuedNextUrl
    assertTrue(
      com.startips.xmusic.playback.XmusicPlayerController.isErrorFromQueuedNextTrack(
        failedPeriodIndex = androidx.media3.common.C.INDEX_UNSET,
        currentMediaItemIndex = 0,
        hasActiveTrack = true,
        queuedNextUrl = nextUrl,
        currentTrackUrl = curUrl,
        failedHttpUrl = nextUrl,
      ),
    )
    // Case 3: HTTP URI matches currentTrackUrl -> must NOT be swallowed as a next-track error
    assertFalse(
      com.startips.xmusic.playback.XmusicPlayerController.isErrorFromQueuedNextTrack(
        failedPeriodIndex = androidx.media3.common.C.INDEX_UNSET,
        currentMediaItemIndex = 0,
        hasActiveTrack = true,
        queuedNextUrl = nextUrl,
        currentTrackUrl = curUrl,
        failedHttpUrl = curUrl,
      ),
    )
    // Case 4: Same URL or inactive track -> must NOT be misclassified
    assertFalse(
      com.startips.xmusic.playback.XmusicPlayerController.isErrorFromQueuedNextTrack(
        failedPeriodIndex = androidx.media3.common.C.INDEX_UNSET,
        currentMediaItemIndex = 0,
        hasActiveTrack = true,
        queuedNextUrl = curUrl,
        currentTrackUrl = curUrl,
        failedHttpUrl = curUrl,
      ),
    )
    assertFalse(
      com.startips.xmusic.playback.XmusicPlayerController.isErrorFromQueuedNextTrack(
        failedPeriodIndex = 1,
        currentMediaItemIndex = 1,
        hasActiveTrack = true,
        queuedNextUrl = nextUrl,
        currentTrackUrl = curUrl,
        failedHttpUrl = nextUrl,
      ),
    )
  }

  @Test
  fun storageEngine_extractsLowercaseSearchFieldsAndEscapesLikeTerms() {
    val obj = JSONObject("""{"id":"t1","name":"晴天 (Live)","singer":"Jay Chou 周杰伦","meta":{"albumName":"Yeh Hui-Mei"}}""")
    val (name, singer, album) = XmusicStorageEngine.extractSearchFields(obj)
    assertEquals("晴天 (live)", name)
    assertEquals("jay chou 周杰伦", singer)
    assertEquals("yeh hui-mei", album)
    assertEquals("100\\%\\_a\\\\b", XmusicStorageEngine.escapeLikeTerm("100%_a\\b"))
    assertEquals("plain", XmusicStorageEngine.escapeLikeTerm("plain"))
  }

  @Test
  fun widgetUpdater_adaptsLyricContrastAndPrimaryIconTintForDayAndNight() {
    val emerald = 0xFF4DAF7C.toInt()
    val darkLyric = XmusicWidgetUpdater.resolveWidgetLyricColor(emerald, isNight = true)
    val lightLyric = XmusicWidgetUpdater.resolveWidgetLyricColor(emerald, isNight = false)
    val darkG = (darkLyric ushr 8) and 0xFF
    val lightG = (lightLyric ushr 8) and 0xFF
    assertTrue("Night lyric should brighten ($darkG) vs Day lyric ($lightG)", darkG > lightG)

    assertEquals(0xFF1A191E.toInt(), XmusicWidgetUpdater.resolveWidgetPrimaryIconTint(0xFFFFFFFF.toInt()))
    assertEquals(0xFFFFFFFF.toInt(), XmusicWidgetUpdater.resolveWidgetPrimaryIconTint(0xFF184A38.toInt()))
  }
}
