package com.startips.xmusic

import android.content.Intent
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.startips.xmusic.core.AppGraph
import com.startips.xmusic.core.LocaleManager
import com.startips.xmusic.core.PendingExternalImport
import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.local.LocalAudioTagEditor
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.musicsdk.common.formatPlayTime
import com.startips.xmusic.data.musicsdk.nativebridge.AndroidHostHttpClient
import com.startips.xmusic.data.script.UserApiRepository
import com.startips.xmusic.playback.XmusicPlayerEventBus
import com.startips.xmusic.ui.splash.SplashThemeStore
import com.startips.xmusic.ui.splash.XmusicSplashController
import com.startips.xmusic.ui.shell.XmusicApp
import com.startips.xmusic.ui.theme.applyWindowSystemBarAppearance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import androidx.compose.ui.contentcapture.ContentCaptureManager
import androidx.compose.ui.ExperimentalComposeUiApi

class MainActivity : AppCompatActivity() {

  internal enum class IncomingIntentKind {
    AUDIO,
    SCRIPT_JS,
    BACKUP_OR_LIST,
    DEEPLINK_LXMUSIC,
    NONE,
  }

  companion object {
    private const val MAX_SCRIPT_BYTES = 2 * 1024 * 1024
    private const val MAX_BACKUP_BYTES = 24 * 1024 * 1024
    private val AUDIO_EXTS = setOf("mp3", "flac", "m4a", "ogg", "wav", "aac", "opus", "ape")

    internal fun resolveMediaKeyAction(keyCode: Int): String? = when (keyCode) {
      KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
      KeyEvent.KEYCODE_HEADSETHOOK -> "toggle"
      KeyEvent.KEYCODE_MEDIA_PLAY -> "play"
      KeyEvent.KEYCODE_MEDIA_PAUSE -> "pause"
      KeyEvent.KEYCODE_MEDIA_STOP -> "stop"
      KeyEvent.KEYCODE_MEDIA_NEXT -> "next"
      KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "previous"
      else -> null
    }

    internal fun classifyIncomingUri(
      uriString: String?,
      mimeType: String?,
      displayName: String?,
    ): IncomingIntentKind {
      val rawUri = uriString?.trim().orEmpty()
      if (rawUri.isEmpty()) return IncomingIntentKind.NONE
      if (rawUri.startsWith("xmusic://", ignoreCase = true) || rawUri.startsWith("lxmusic://", ignoreCase = true)) {
        return IncomingIntentKind.DEEPLINK_LXMUSIC
      }
      val mime = mimeType?.trim()?.lowercase(Locale.ROOT).orEmpty()
      val name = (displayName?.takeIf { it.isNotBlank() } ?: rawUri.substringBefore('?').substringAfterLast('/'))
        .lowercase(Locale.ROOT)
      val ext = name.substringAfterLast('.', "")
      if (mime.startsWith("audio/") || mime == "application/ogg" || mime == "application/x-ogg" || ext in AUDIO_EXTS) {
        return IncomingIntentKind.AUDIO
      }
      if ("javascript" in mime || ext == "js") {
        return IncomingIntentKind.SCRIPT_JS
      }
      if (mime == "application/json" || ext == "json" || ext == "lxmc") {
        return IncomingIntentKind.BACKUP_OR_LIST
      }
      return IncomingIntentKind.NONE
    }

    private fun readCappedStream(stream: InputStream, maxBytes: Int): ByteArray {
      val out = ByteArrayOutputStream(8192)
      val buf = ByteArray(16 * 1024)
      var total = 0
      while (true) {
        val read = stream.read(buf)
        if (read < 0) break
        if (read == 0) continue
        total += read
        if (total > maxBytes) {
          throw IOException("File exceeds limit ($maxBytes bytes)")
        }
        out.write(buf, 0, read)
      }
      return out.toByteArray()
    }

    private suspend fun processIncomingIntent(
      appContext: android.content.Context,
      kind: IncomingIntentKind,
      uri: Uri,
      displayName: String?,
      localFallbackSinger: String,
      failedFallbackMsg: String,
    ) {
      try {
        when (kind) {
          IncomingIntentKind.AUDIO -> handleExternalAudio(appContext, uri, displayName, localFallbackSinger)
          IncomingIntentKind.SCRIPT_JS -> handleExternalScript(appContext, uri, displayName)
          IncomingIntentKind.BACKUP_OR_LIST -> handleExternalBackupOrList(appContext, uri, displayName)
          IncomingIntentKind.DEEPLINK_LXMUSIC -> handleLxMusicDeepLink(uri)
          IncomingIntentKind.NONE -> Unit
        }
      } catch (ce: CancellationException) {
        throw ce
      } catch (e: Exception) {
        showToast(appContext, e.message ?: failedFallbackMsg)
      }
    }

    private suspend fun handleExternalAudio(
      appContext: android.content.Context,
      uri: Uri,
      displayName: String?,
      localFallbackSinger: String,
    ) {
      val uriStr = uri.toString()
      val meta = LocalAudioTagEditor.readMetadata(appContext, uriStr)
      val fallbackName = (displayName ?: uri.lastPathSegment ?: "Local Audio").substringBeforeLast('.')
      val ext = LocalAudioTagEditor.extractExtension(displayName ?: uriStr)
      val trackName = meta.title.ifBlank { fallbackName }
      val trackSinger = meta.artist.ifBlank { localFallbackSinger }
      val durSec = meta.durationSec.coerceAtLeast(0.0)
      val songKey = "intent_${uriStr.hashCode()}"
      val track = MusicTrack(
        id = "local_$songKey",
        songId = songKey,
        source = "local",
        name = trackName,
        singer = trackSinger,
        albumName = meta.album,
        interval = if (durSec > 0.0) formatPlayTime(durSec) else "",
        durationSec = durSec,
        localFilePath = uriStr,
        localExt = ext,
        localLyric = meta.lyric.ifBlank { null },
      )
      withContext(Dispatchers.Main) {
        AppGraph.playbackManager.playTrack(track, listOf(track))
      }
    }

    private suspend fun handleExternalScript(
      appContext: android.content.Context,
      uri: Uri,
      displayName: String?,
    ) {
      val bytes = appContext.contentResolver.openInputStream(uri)?.use { readCappedStream(it, MAX_SCRIPT_BYTES) }
        ?: error("Cannot open script file")
      val scriptText = String(bytes, StandardCharsets.UTF_8)
      val meta = UserApiRepository.parseScriptHeader(scriptText)
        ?: throw IllegalArgumentException("Invalid custom source script header")
      AppGraph.pendingExternalImport.value = PendingExternalImport.LocalScript(
        displayName = displayName?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty().ifBlank { "script.js" },
        scriptText = scriptText,
        metaName = meta.name,
        metaAuthor = meta.author,
      )
    }

    private suspend fun handleExternalBackupOrList(
      appContext: android.content.Context,
      uri: Uri,
      displayName: String?,
    ) {
      val lowerName = displayName?.lowercase(Locale.ROOT).orEmpty()
      if (lowerName.endsWith(".lxmc")) {
        val (pl, count) = AppGraph.backupRepository.importSinglePlaylistFromUri(uri)
        showToast(appContext, "${pl.name} ($count)")
        return
      }
      val bytes = appContext.contentResolver.openInputStream(uri)?.use { readCappedStream(it, MAX_BACKUP_BYTES) }
        ?: error("Cannot open backup file")
      val raw = String(bytes, StandardCharsets.UTF_8)
      if (BackupRepository.isFullBackupJson(raw)) {
        AppGraph.pendingExternalImport.value = PendingExternalImport.FullBackup(
          displayName = displayName?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty().ifBlank { "backup.json" },
          rawJson = raw,
        )
      } else {
        val (pl, count) = AppGraph.backupRepository.importSinglePlaylistFromUri(uri)
        showToast(appContext, "${pl.name} ($count)")
      }
    }

    private suspend fun handleLxMusicDeepLink(uri: Uri) {
      val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
      val path = uri.path?.lowercase(Locale.ROOT).orEmpty()
      if (host == "script" || path.contains("script")) {
        val scriptUrl = uri.getQueryParameter("url")?.trim().orEmpty()
        if (scriptUrl.startsWith("http://", ignoreCase = true) || scriptUrl.startsWith("https://", ignoreCase = true)) {
          AndroidHostHttpClient.validateSsrfUrl(scriptUrl)
          AppGraph.pendingExternalImport.value = PendingExternalImport.RemoteScript(url = scriptUrl)
          return
        }
      }
      if (host == "music" && path.contains("play")) {
        val source = uri.getQueryParameter("source")?.trim().orEmpty()
        val name = uri.getQueryParameter("name")?.trim().orEmpty()
        val singer = uri.getQueryParameter("singer")?.trim().orEmpty()
        val query = "$name $singer".trim()
        if (query.isNotEmpty()) {
          val sdk = AppGraph.musicSdkRegistry.get(source) ?: AppGraph.wySdk
          val res = sdk.searchMusic(query, page = 1, limit = 10)
          val first = res.list.firstOrNull()
          if (first != null) {
            withContext(Dispatchers.Main) {
              AppGraph.playbackManager.playTrack(first, res.list)
            }
            return
          }
        }
      }
    }

    private suspend fun showToast(appContext: android.content.Context, message: String) {
      if (message.isBlank()) return
      withContext(Dispatchers.Main) {
        Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
      }
    }
  }

  @Volatile
  private var activeDarkTheme: Boolean? = null

  internal fun updateSystemBarAppearance(isDark: Boolean) {
    activeDarkTheme = isDark
    window?.let { applyWindowSystemBarAppearance(it, isDark) }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    val splashScreen = installSplashScreen()
    splashScreen.setOnExitAnimationListener { provider ->
      provider.remove()
      // core-splashscreen 1.0.1 ViewImpl31.remove() resets WindowInsetsController appearance
      // from the static XML theme; immediately re-sync with the app's active light/dark mode.
      val isDark = activeDarkTheme ?: SplashThemeStore.resolve(this).isDark
      window?.let { applyWindowSystemBarAppearance(it, isDark) }
    }
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)

    AppGraph.init(applicationContext)
    LocaleManager.applyLanguage(AppGraph.settingsRepository.settings.value.langId, fromStartup = true)
    volumeControlStream = AudioManager.STREAM_MUSIC

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      window?.let { win ->
        val lp = win.attributes
        lp.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
          WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        win.attributes = lp
      }
    }

    if (savedInstanceState == null) {
      handleIncomingIntent(intent)
    }

    // Content capture re-registers every on-screen text on the main thread after each page change
    // (10-15 ms on a Pixel 10), which drops a frame on every tab switch.
    @OptIn(ExperimentalComposeUiApi::class)
    ContentCaptureManager.isEnabled = false
    setContent {
      LaunchedEffect(Unit) {
        XmusicSplashController.requestHide()
      }
      XmusicApp()
    }

    // Attach AFTER setContent so AppCompat/EdgeToEdge sub-decor is already installed and the
    // splash overlay receives normal View attachInfo & VSYNC invalidations on Android 12-16.
    XmusicSplashController.attachIfColdStart(this, savedInstanceState)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleIncomingIntent(intent)
  }

  private fun queryDisplayName(uri: Uri): String? {
    if (uri.scheme != "content") return uri.lastPathSegment
    return runCatching {
      contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
      }
    }.getOrNull() ?: uri.lastPathSegment
  }

  private fun handleIncomingIntent(incoming: Intent?) {
    if (incoming == null || incoming.action != Intent.ACTION_VIEW) return
    val uri = incoming.data ?: return
    val mimeType = incoming.type ?: runCatching { contentResolver.getType(uri) }.getOrNull()
    val displayName = queryDisplayName(uri)
    val kind = classifyIncomingUri(uri.toString(), mimeType, displayName)
    if (kind == IncomingIntentKind.NONE) return

    val appCtx = applicationContext
    val localFallbackSinger = getString(R.string.list_name_local)
    val failedFallbackMsg = getString(R.string.list_import_tip__failed)
    AppGraph.appScope.launch(Dispatchers.IO) {
      processIncomingIntent(
        appContext = appCtx,
        kind = kind,
        uri = uri,
        displayName = displayName,
        localFallbackSinger = localFallbackSinger,
        failedFallbackMsg = failedFallbackMsg,
      )
    }
  }

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
  }

  override fun dispatchKeyEvent(event: KeyEvent): Boolean {
    val action = resolveMediaKeyAction(event.keyCode)
    if (action != null) {
      if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
        when (action) {
          "toggle" -> {
            if (AppGraph.playbackManager.state.value.currentTrack == null) {
              XmusicPlayerEventBus.emit("remote-play")
            } else {
              AppGraph.playbackManager.togglePlayPause()
            }
          }
          "play" -> XmusicPlayerEventBus.emit("remote-play")
          "pause" -> XmusicPlayerEventBus.emit("remote-pause")
          "stop" -> XmusicPlayerEventBus.emit("remote-stop")
          "next" -> XmusicPlayerEventBus.emit("remote-next")
          "previous" -> XmusicPlayerEventBus.emit("remote-previous")
        }
      }
      return true
    }
    return super.dispatchKeyEvent(event)
  }

  override fun onWindowFocusChanged(hasFocus: Boolean) {
    super.onWindowFocusChanged(hasFocus)
    if (hasFocus) {
      val isDark = activeDarkTheme ?: return
      window?.let { applyWindowSystemBarAppearance(it, isDark) }
    }
  }

  override fun onStart() {
    super.onStart()
    runCatching { AppGraph.xmusicSyncClient.onAppForeground() }
    runCatching { AppGraph.playlistAutoRefreshManager.onAppForeground() }
    runCatching { AppGraph.webDavRepository.onAppForeground() }
  }

  override fun onStop() {
    runCatching { AppGraph.playbackManager.persistPlaybackSnapshot(sync = true) }
    runCatching { AppGraph.listeningStatsRepository.flushAsync() }
    runCatching { AppGraph.xmusicSyncClient.onAppBackground() }
    super.onStop()
  }

  override fun onDestroy() {
    runCatching { AppGraph.playbackManager.persistPlaybackSnapshot(sync = true) }
    XmusicSplashController.onActivityDestroyed(this)
    super.onDestroy()
  }
}
