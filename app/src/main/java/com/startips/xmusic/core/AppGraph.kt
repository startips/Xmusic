package com.startips.xmusic.core

import android.content.Context
import com.startips.xmusic.data.backup.BackupRepository
import com.startips.xmusic.data.backup.WebDavRepository
import com.startips.xmusic.data.download.TrackDownloadManager
import com.startips.xmusic.data.dsp.AudioEffectsRepository
import com.startips.xmusic.data.local.LocalMusicRepository
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.musicsdk.MusicSdkRegistry
import com.startips.xmusic.data.musicsdk.WyPlatformSdk
import com.startips.xmusic.data.musicsdk.common.SdkHttp
import com.startips.xmusic.data.musicsdk.nativebridge.XmusicNativeSdkHolder
import com.startips.xmusic.sdk.NativeHotUpdateStatus
import com.startips.xmusic.sdk.NativeSourcesBundleInfo
import com.startips.xmusic.data.radio.CachedMusicSdkRadioClient
import com.startips.xmusic.data.radio.PrivateRadioChannelCache
import com.startips.xmusic.data.radio.PrivateRadioEngine
import com.startips.xmusic.data.radio.TasteProfileRepository
import com.startips.xmusic.data.script.UserApiStatus
import com.startips.xmusic.playback.PlaybackManager
import com.startips.xmusic.data.stats.ListeningStatsRepository
import com.startips.xmusic.data.storage.BrowseCacheRepository
import com.startips.xmusic.data.storage.CacheManagerRepository
import com.startips.xmusic.data.storage.PlaylistAutoRefreshManager
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.SearchHistoryRepository
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.sync.LxSyncClient
import com.startips.xmusic.data.sync.XmusicSyncClient
import com.startips.xmusic.data.update.AppUpdateRepository
import com.startips.xmusic.data.script.UserApiRepository
import com.startips.xmusic.playback.lyric.DesktopLyricOverlay
import com.startips.xmusic.data.storage.XmusicStorageEngine
import com.startips.xmusic.core.util.DevicePermissionHelper
import com.startips.xmusic.core.util.NativeDownloadHelper
import com.startips.xmusic.core.util.PosterShareHelper
import com.startips.xmusic.core.util.SystemUiHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Pending destructive or code-executing external import received from an Android Intent / deep link,
 * queued for explicit user confirmation in the UI before executing.
 */
sealed interface PendingExternalImport {
  data class RemoteScript(val url: String) : PendingExternalImport
  data class LocalScript(
    val displayName: String,
    val scriptText: String,
    val metaName: String,
    val metaAuthor: String,
  ) : PendingExternalImport
  data class FullBackup(
    val displayName: String,
    val rawJson: String,
  ) : PendingExternalImport
}

/**
 * Lightweight manual dependency graph for Xmusic v4.0.
 */
object AppGraph {
  val pendingExternalImport = MutableStateFlow<PendingExternalImport?>(null)
  private val _sourcesBundleInfo = MutableStateFlow<NativeSourcesBundleInfo?>(null)
  val sourcesBundleInfo: StateFlow<NativeSourcesBundleInfo?> = _sourcesBundleInfo.asStateFlow()
  @Volatile
  private var initialized = false

  fun isInitialized(): Boolean = initialized

  lateinit var appContext: Context
    private set
  lateinit var appScope: CoroutineScope
    private set
  lateinit var storageEngine: XmusicStorageEngine
    private set
  lateinit var settingsRepository: SettingsRepository
    private set
  lateinit var appLogRepository: AppLogRepository
    private set
  lateinit var playlistRepository: PlaylistRepository
    private set
  lateinit var searchHistoryRepository: SearchHistoryRepository
    private set
  lateinit var nativeSdkHolder: XmusicNativeSdkHolder
    private set
  lateinit var userApiRepository: UserApiRepository
    private set
  lateinit var musicSdkRegistry: MusicSdkRegistry
    private set
  lateinit var browseCacheRepository: BrowseCacheRepository
    private set
  val wySdk: WyPlatformSdk
    get() = musicSdkRegistry.wy
  lateinit var downloadHelper: NativeDownloadHelper
    private set
  lateinit var localMusicRepository: LocalMusicRepository
    private set
  lateinit var trackDownloadManager: TrackDownloadManager
    private set
  lateinit var cacheManagerRepository: CacheManagerRepository
    private set
  lateinit var playbackManager: PlaybackManager
    private set
  lateinit var permissionHelper: DevicePermissionHelper
    private set
  lateinit var posterShareHelper: PosterShareHelper
    private set
  lateinit var systemUiHelper: SystemUiHelper
    private set
  lateinit var audioEffectsRepository: AudioEffectsRepository
    private set
  lateinit var listeningStatsRepository: ListeningStatsRepository
    private set
  lateinit var playlistAutoRefreshManager: PlaylistAutoRefreshManager
    private set
  lateinit var tasteProfileRepository: TasteProfileRepository
    private set
  lateinit var privateRadioChannelCache: PrivateRadioChannelCache
    private set
  lateinit var privateRadioEngine: PrivateRadioEngine
    private set
  lateinit var backupRepository: BackupRepository
    private set
  lateinit var webDavRepository: WebDavRepository
    private set
  lateinit var lxSyncClient: LxSyncClient
    private set
  lateinit var xmusicSyncClient: XmusicSyncClient
    private set
  lateinit var desktopLyricOverlay: DesktopLyricOverlay
    private set
  lateinit var appUpdateRepository: AppUpdateRepository
    private set

  fun init(context: Context) {
    if (initialized) return
    synchronized(this) {
      if (initialized) return
      val ctx = context.applicationContext
      appContext = ctx
      appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
      storageEngine = XmusicStorageEngine.getInstance(ctx)
      settingsRepository = SettingsRepository(storageEngine, appScope)
      appLogRepository = AppLogRepository(ctx, settingsRepository, appScope).apply {
        installCrashHandler()
        logStartupEnvironment()
      }
      SdkHttp.onDiagnostic = { isError, tag, message, err ->
        appLogRepository.log(
          level = if (isError) LogLevel.ERROR else LogLevel.WARN,
          category = LogCategory.SDK,
          tag = tag,
          message = message,
          throwable = err,
        )
      }
      playlistRepository = PlaylistRepository(storageEngine, appScope)
      searchHistoryRepository = SearchHistoryRepository(storageEngine, appScope)
      nativeSdkHolder = XmusicNativeSdkHolder.createForApp(ctx)
      userApiRepository = UserApiRepository(storageEngine, settingsRepository, nativeSdkHolder.sdk, appScope, appLogRepository)
      musicSdkRegistry = MusicSdkRegistry(appLogRepository, nativeSdkHolder.sdk)
      _sourcesBundleInfo.value = runCatching { musicSdkRegistry.currentSourcesInfo() }.getOrNull()
      browseCacheRepository = BrowseCacheRepository(storageEngine, musicSdkRegistry, appScope)
      appScope.launch(Dispatchers.IO) {
        val current = _sourcesBundleInfo.value ?: runCatching { musicSdkRegistry.currentSourcesInfo() }.getOrNull()
        if (current != null) {
          _sourcesBundleInfo.value = current
          appLogRepository.log(
            LogLevel.INFO,
            LogCategory.SDK,
            "XmusicSDK",
            "Loaded WASM sources v${current.version} (builtin=${current.isBuiltin}, abi=${current.abiVersion})",
            alwaysRecord = true,
          )
        }
        runCatching { musicSdkRegistry.checkAndApplyHotUpdate() }
          .onSuccess { outcome ->
            _sourcesBundleInfo.value = outcome.activeBundle
            when (outcome.status) {
              NativeHotUpdateStatus.UPDATED -> {
                runCatching { browseCacheRepository.clearAll() }
                appLogRepository.log(
                  LogLevel.INFO,
                  LogCategory.SDK,
                  "XmusicSDK",
                  "Hot-updated WASM sources -> v${outcome.activeBundle.version} (${outcome.message}); cleared browse cache",
                  alwaysRecord = true,
                )
              }
              NativeHotUpdateStatus.ROLLED_BACK -> {
                runCatching { browseCacheRepository.clearAll() }
                appLogRepository.log(
                  LogLevel.WARN,
                  LogCategory.SDK,
                  "XmusicSDK",
                  "Rolled back WASM sources -> v${outcome.activeBundle.version} (${outcome.message}); cleared browse cache",
                  alwaysRecord = true,
                )
              }
              NativeHotUpdateStatus.UP_TO_DATE -> {
                appLogRepository.log(
                  LogLevel.INFO,
                  LogCategory.SDK,
                  "XmusicSDK",
                  "WASM sources up to date (v${outcome.activeBundle.version})",
                )
              }
              NativeHotUpdateStatus.DISABLED -> {
                appLogRepository.log(
                  LogLevel.INFO,
                  LogCategory.SDK,
                  "XmusicSDK",
                  "WASM hot-update disabled (${outcome.message})",
                )
              }
            }
          }
          .onFailure { err ->
            appLogRepository.log(
              LogLevel.WARN,
              LogCategory.SDK,
              "XmusicSDK",
              "WASM hot-update check failed: ${err.message ?: err.javaClass.simpleName}",
              throwable = err,
            )
          }
      }
      downloadHelper = NativeDownloadHelper()
      localMusicRepository = LocalMusicRepository(
        context = ctx,
        storageEngine = storageEngine,
        playlistRepository = playlistRepository,
        downloadsDirProvider = { TrackDownloadManager.resolveDownloadsDir(ctx) },
        scope = appScope,
        appLogRepository = appLogRepository,
      )
      trackDownloadManager = TrackDownloadManager(
        context = ctx,
        downloadHelper = downloadHelper,
        userApiRepository = userApiRepository,
        musicSdkRegistry = musicSdkRegistry,
        playlistRepository = playlistRepository,
        settingsRepository = settingsRepository,
        scope = appScope,
        appLogRepository = appLogRepository,
      )
      val radioCatalogClient = CachedMusicSdkRadioClient(musicSdkRegistry)
      privateRadioChannelCache = PrivateRadioChannelCache(storageEngine, appScope)
      cacheManagerRepository = CacheManagerRepository(
        context = ctx,
        storageEngine = storageEngine,
        downloadsDirProvider = { TrackDownloadManager.resolveDownloadsDir(ctx) },
        scope = appScope,
        onClearExtraCaches = {
          browseCacheRepository.clearMemory()
          radioCatalogClient.clearCache()
          privateRadioChannelCache.clearAll()
          if (::playbackManager.isInitialized) {
            playbackManager.clearMediaCacheIndex()
          }
        },
        appLogRepository = appLogRepository,
      )
      permissionHelper = DevicePermissionHelper(ctx)
      posterShareHelper = PosterShareHelper(ctx)
      systemUiHelper = SystemUiHelper(ctx)
      audioEffectsRepository = AudioEffectsRepository(storageEngine, settingsRepository, appScope)
      listeningStatsRepository = ListeningStatsRepository(storageEngine, playlistRepository, appScope)
        playlistAutoRefreshManager = PlaylistAutoRefreshManager(
        context = ctx,
        playlistRepository = playlistRepository,
        musicSdkRegistry = musicSdkRegistry,
        listeningStatsRepository = listeningStatsRepository,
        localMusicRepository = localMusicRepository,
        scope = appScope,
        appLogRepository = appLogRepository,
        storageEngine = storageEngine,
      )
      listeningStatsRepository.onStatsUpdated = {
        playlistAutoRefreshManager.onStatsUpdated()
      }
      tasteProfileRepository = TasteProfileRepository(
        storageEngine = storageEngine,
        playlistRepository = playlistRepository,
        listeningStatsRepository = listeningStatsRepository,
        searchHistoryRepository = searchHistoryRepository,
        scope = appScope,
      )
      privateRadioEngine = PrivateRadioEngine(
        catalogClient = radioCatalogClient,
        profileProvider = { tasteProfileRepository.buildTasteProfile() },
        supportedSourcesProvider = {
          val st = userApiRepository.status.value
          if (st is UserApiStatus.Ready) st.sources.keys else emptySet()
        },
      )
      backupRepository = BackupRepository(
        context = ctx,
        storageEngine = storageEngine,
        settingsRepository = settingsRepository,
        playlistRepository = playlistRepository,
        audioEffectsRepository = audioEffectsRepository,
        listeningStatsRepository = listeningStatsRepository,
        tasteProfileRepository = tasteProfileRepository,
        appLogRepository = appLogRepository,
      )
      webDavRepository = WebDavRepository(storageEngine, backupRepository, appScope, appLogRepository)
      lxSyncClient = LxSyncClient(storageEngine, playlistRepository, permissionHelper, appScope, appLogRepository)
      xmusicSyncClient = XmusicSyncClient(
        storageEngine = storageEngine,
        playlistRepository = playlistRepository,
        settingsRepository = settingsRepository,
        audioEffectsRepository = audioEffectsRepository,
        listeningStatsRepository = listeningStatsRepository,
        userApiRepository = userApiRepository,
        permissionHelper = permissionHelper,
        scope = appScope,
        appLogRepository = appLogRepository,
      )
      playlistRepository.onLocalPlaylistMutated = {
        xmusicSyncClient.markDirty(XmusicSyncClient.MODULE_PLAYLISTS)
      }
      settingsRepository.onLocalSettingsMutated = {
        xmusicSyncClient.markDirty(XmusicSyncClient.MODULE_SETTINGS)
      }
      audioEffectsRepository.onLocalProfilesMutated = {
        xmusicSyncClient.markDirty(XmusicSyncClient.MODULE_EQ_PROFILES)
      }
      listeningStatsRepository.onLocalStatsMutated = {
        xmusicSyncClient.markDirty(XmusicSyncClient.MODULE_LISTENING_STATS)
      }
      userApiRepository.onLocalApisMutated = {
        xmusicSyncClient.markDirty(XmusicSyncClient.MODULE_USER_APIS)
      }
      backupRepository.onModulesRestored = { modules ->
        modules.forEach { xmusicSyncClient.markDirty(it) }
      }
      desktopLyricOverlay = DesktopLyricOverlay(ctx)
      appUpdateRepository = AppUpdateRepository(ctx, downloadHelper, permissionHelper, appScope, appLogRepository)
      playbackManager = PlaybackManager(
        context = ctx,
        scope = appScope,
        storageEngine = storageEngine,
        settingsRepository = settingsRepository,
        userApiRepository = userApiRepository,
        playlistRepository = playlistRepository,
        musicSdkRegistry = musicSdkRegistry,
        trackDownloadManager = trackDownloadManager,
        listeningStatsRepository = listeningStatsRepository,
        desktopLyricOverlay = desktopLyricOverlay,
        appLogRepository = appLogRepository,
        tasteProfileRepository = tasteProfileRepository,
        privateRadioEngine = privateRadioEngine,
        privateRadioChannelCache = privateRadioChannelCache,
      )
      trackDownloadManager.onDownloadedTracksRemoved = { deletedIds ->
        playbackManager.clearDownloadedLocalFilePaths(deletedIds)
      }
      trackDownloadManager.onDownloadFilesChanged = {
        cacheManagerRepository.refreshStats()
      }
      playlistAutoRefreshManager.onAppStarted()
      initialized = true
    }
  }
}
