package cn.toside.music.mobile.core

import android.content.Context
import cn.toside.music.mobile.data.download.TrackDownloadManager
import cn.toside.music.mobile.data.local.LocalMusicRepository
import cn.toside.music.mobile.data.musicsdk.MusicSdkRegistry
import cn.toside.music.mobile.data.musicsdk.wy.WyMusicSdk
import cn.toside.music.mobile.data.player.PlaybackManager
import cn.toside.music.mobile.data.storage.CacheManagerRepository
import cn.toside.music.mobile.data.storage.PlaylistRepository
import cn.toside.music.mobile.data.storage.SearchHistoryRepository
import cn.toside.music.mobile.data.storage.SettingsRepository
import cn.toside.music.mobile.data.userapi.UserApiRepository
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
      )
      playbackManager = PlaybackManager(
        context = ctx,
        scope = appScope,
        settingsRepository = settingsRepository,
        userApiRepository = userApiRepository,
        playlistRepository = playlistRepository,
        musicSdkRegistry = musicSdkRegistry,
        trackDownloadManager = trackDownloadManager,
      )
      permissionHelper = DevicePermissionHelper(ctx)
      posterShareHelper = PosterShareHelper(ctx)
      systemUiHelper = SystemUiHelper(ctx)
      initialized = true
    }
  }
}
