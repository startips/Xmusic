package cn.toside.music.mobile.core

import android.content.Context
import cn.toside.music.mobile.data.backup.BackupRepository
import cn.toside.music.mobile.data.backup.WebDavRepository
import cn.toside.music.mobile.data.download.TrackDownloadManager
import cn.toside.music.mobile.data.dsp.AudioEffectsRepository
import cn.toside.music.mobile.data.local.LocalMusicRepository
import cn.toside.music.mobile.data.musicsdk.MusicSdkRegistry
import cn.toside.music.mobile.data.musicsdk.wy.WyMusicSdk
import cn.toside.music.mobile.data.player.PlaybackManager
import cn.toside.music.mobile.data.stats.ListeningStatsRepository
import cn.toside.music.mobile.data.storage.BrowseCacheRepository
import cn.toside.music.mobile.data.storage.CacheManagerRepository
import cn.toside.music.mobile.data.storage.PlaylistRepository
import cn.toside.music.mobile.data.storage.SearchHistoryRepository
import cn.toside.music.mobile.data.storage.SettingsRepository
import cn.toside.music.mobile.data.sync.LxSyncClient
import cn.toside.music.mobile.data.update.AppUpdateRepository
import cn.toside.music.mobile.data.userapi.UserApiRepository
import cn.toside.music.mobile.lyric.DesktopLyricOverlay
import cn.toside.music.mobile.storage.XmusicStorageEngine
import cn.toside.music.mobile.userApi.QuickJsEngine
import cn.toside.music.mobile.utils.DevicePermissionHelper
import cn.toside.music.mobile.utils.NativeDownloadHelper
import cn.toside.music.mobile.utils.PosterShareHelper
import cn.toside.music.mobile.utils.SystemUiHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Lightweight manual dependency graph for Xmusic v4.0.
 */
object AppGraph {
  @Volatile
  private var initialized = false

  lateinit var appContext: Context
    private set
  lateinit var appScope: CoroutineScope
    private set
  lateinit var storageEngine: XmusicStorageEngine
    private set
  lateinit var settingsRepository: SettingsRepository
    private set
  lateinit var playlistRepository: PlaylistRepository
    private set
  lateinit var searchHistoryRepository: SearchHistoryRepository
    private set
  lateinit var quickJsEngine: QuickJsEngine
    private set
  lateinit var userApiRepository: UserApiRepository
    private set
  lateinit var musicSdkRegistry: MusicSdkRegistry
    private set
  lateinit var browseCacheRepository: BrowseCacheRepository
    private set
  val wySdk: WyMusicSdk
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
  lateinit var backupRepository: BackupRepository
    private set
  lateinit var webDavRepository: WebDavRepository
    private set
  lateinit var lxSyncClient: LxSyncClient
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
      playlistRepository = PlaylistRepository(storageEngine, appScope)
      searchHistoryRepository = SearchHistoryRepository(storageEngine, appScope)
      quickJsEngine = QuickJsEngine(ctx)
      userApiRepository = UserApiRepository(storageEngine, settingsRepository, quickJsEngine, appScope)
      musicSdkRegistry = MusicSdkRegistry()
      browseCacheRepository = BrowseCacheRepository(storageEngine, musicSdkRegistry, appScope)
      downloadHelper = NativeDownloadHelper()
      localMusicRepository = LocalMusicRepository(
        context = ctx,
        storageEngine = storageEngine,
        playlistRepository = playlistRepository,
        downloadsDirProvider = { TrackDownloadManager.resolveDownloadsDir(ctx) },
        scope = appScope,
      )
      trackDownloadManager = TrackDownloadManager(
        context = ctx,
        downloadHelper = downloadHelper,
        userApiRepository = userApiRepository,
        musicSdkRegistry = musicSdkRegistry,
        playlistRepository = playlistRepository,
        settingsRepository = settingsRepository,
        scope = appScope,
      )
      cacheManagerRepository = CacheManagerRepository(
        context = ctx,
        storageEngine = storageEngine,
        downloadsDirProvider = { TrackDownloadManager.resolveDownloadsDir(ctx) },
        scope = appScope,
        onClearExtraCaches = { browseCacheRepository.clearMemory() },
      )
      permissionHelper = DevicePermissionHelper(ctx)
      posterShareHelper = PosterShareHelper(ctx)
      systemUiHelper = SystemUiHelper(ctx)
      audioEffectsRepository = AudioEffectsRepository(storageEngine, settingsRepository, appScope)
      listeningStatsRepository = ListeningStatsRepository(storageEngine, playlistRepository, appScope)
      backupRepository = BackupRepository(
        context = ctx,
        storageEngine = storageEngine,
        settingsRepository = settingsRepository,
        playlistRepository = playlistRepository,
        audioEffectsRepository = audioEffectsRepository,
        listeningStatsRepository = listeningStatsRepository,
      )
      webDavRepository = WebDavRepository(storageEngine, backupRepository, appScope)
      lxSyncClient = LxSyncClient(storageEngine, playlistRepository, permissionHelper, appScope)
      desktopLyricOverlay = DesktopLyricOverlay(ctx)
      appUpdateRepository = AppUpdateRepository(ctx, downloadHelper, permissionHelper, appScope)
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
      )
      initialized = true
    }
  }
}
