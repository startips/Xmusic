import AppKit
import Foundation
import Observation
import SwiftUI
import XmusicCore

enum SidebarSelection: Hashable {
    case search
    case songLists
    case leaderboards
    case privateRadio
    case favorites
    case local
    case downloads
    case stats
    case userPlaylist(String)
}

enum NavigationSection: String, CaseIterable, Identifiable {
    case search
    case songLists
    case leaderboards
    case privateRadio
    case favorites
    case local
    case downloads
    case stats

    var id: String { rawValue }

    var selection: SidebarSelection {
        switch self {
        case .search: return .search
        case .songLists: return .songLists
        case .leaderboards: return .leaderboards
        case .privateRadio: return .privateRadio
        case .favorites: return .favorites
        case .local: return .local
        case .downloads: return .downloads
        case .stats: return .stats
        }
    }

    var titleKey: LocalizedStringKey {
        switch self {
        case .search: return "nav.search"
        case .songLists: return "nav.song_lists"
        case .leaderboards: return "nav.leaderboards"
        case .privateRadio: return "nav.private_radio"
        case .favorites: return "nav.favorites"
        case .local: return "nav.local"
        case .downloads: return "nav.downloads"
        case .stats: return "nav.stats"
        }
    }

    var systemImage: String {
        switch self {
        case .search: return "magnifyingglass"
        case .songLists: return "square.grid.2x2"
        case .leaderboards: return "chart.bar"
        case .privateRadio: return "dot.radiowaves.left.and.right"
        case .favorites: return "heart"
        case .local: return "internaldrive"
        case .downloads: return "arrow.down.circle"
        case .stats: return "clock.arrow.circlepath"
        }
    }

    static let discover: [NavigationSection] = [.search, .songLists, .leaderboards, .privateRadio]
    static let library: [NavigationSection] = [.favorites, .local, .downloads, .stats]
}

enum PlatformSource: String, CaseIterable, Identifiable {
    case wy
    case kw
    case tx
    case kg
    case mg

    var id: String { rawValue }

    var labelKey: LocalizedStringKey {
        switch self {
        case .wy: return "search.source.wy"
        case .kw: return "search.source.kw"
        case .tx: return "search.source.tx"
        case .kg: return "search.source.kg"
        case .mg: return "search.source.mg"
        }
    }

    var localizedKeyString: String {
        switch self {
        case .wy: return "search.source.wy"
        case .kw: return "search.source.kw"
        case .tx: return "search.source.tx"
        case .kg: return "search.source.kg"
        case .mg: return "search.source.mg"
        }
    }
}

enum SearchMode: String, CaseIterable, Identifiable {
    case music
    case songlist

    var id: String { rawValue }

    var labelKey: LocalizedStringKey {
        switch self {
        case .music: return "search.mode.music"
        case .songlist: return "search.mode.songlist"
        }
    }
}

enum SearchSourceFilter: String, CaseIterable, Identifiable {
    case all
    case wy
    case kw
    case tx
    case kg
    case mg

    var id: String { rawValue }

    var labelKey: LocalizedStringKey {
        switch self {
        case .all: return "search.source.all"
        case .wy: return "search.source.wy"
        case .kw: return "search.source.kw"
        case .tx: return "search.source.tx"
        case .kg: return "search.source.kg"
        case .mg: return "search.source.mg"
        }
    }
}

enum CommentTabOption: String, CaseIterable, Identifiable {
    case hot
    case latest

    var id: String { rawValue }

    var labelKey: LocalizedStringKey {
        switch self {
        case .hot: return "comments.tab.hot"
        case .latest: return "comments.tab.latest"
        }
    }
}

/// Low-frequency playback state (isolated from frame-by-frame progress ticks).
@Observable
@MainActor
final class PlaybackStateModel {
    var currentTrack: MusicTrack?
    var queue: [MusicTrack] = []
    var likedIds: Set<String> = []
    var playMode: PlayMode = .listLoop
    var prefetchedTrackId: String?
    var isPlaying: Bool = false
    var isLoading: Bool = false
    var actualQuality: String = ""
    var resolvedSource: String?
    var resolvedApiId: String?
    var resolvedApiName: String?
    var errorMessage: String?
    var volume: Double = 1.0
    /// Direction new artwork and titles slide in from: 1 for next/direct play, -1 for previous.
    var trackSwapDirection: Int = 1
    /// Incremented on every "Play Next" so the queue button can acknowledge it.
    var queueInsertCount: Int = 0

    // M3: Parsed lyrics & cover-derived fluid colors
    var lyrics: ParsedLyrics = .empty
    var isLoadingLyrics: Bool = false
    var activeLyricIndex: Int = -1
    var fluidColors: FluidPaletteColors = .defaultForSeed(XmusicThemeSeeds.defaultSeedColor)

    var isCurrentLiked: Bool {
        guard let id = currentTrack?.id else { return false }
        return likedIds.contains(id)
    }

    var activeLyricLine: ParsedLyricLine? {
        guard activeLyricIndex >= 0, activeLyricIndex < lyrics.lines.count else { return nil }
        return lyrics.lines[activeLyricIndex]
    }

    var activeLyricText: String? {
        activeLyricLine?.text
    }
}

/// High-frequency progress state subscribed only by scrubbers & lyric views.
@Observable
@MainActor
final class PlaybackProgressModel {
    var currentSeconds: Double = 0.0
    var durationSeconds: Double = 0.0
    var bufferedSeconds: Double = 0.0
}

enum SettingsTab: Hashable {
    case general
    case audio
    case dsp
    case sources
    case sync
    case storage
    case shortcuts
    case logs
    case about
}

struct CommandPaletteTrackMatch: Identifiable {
    let track: MusicTrack
    let listId: String
    let playlistName: String

    var id: String { "\(listId):\(track.id)" }
}

@Observable
@MainActor
final class AppStateModel {
    /// Visual direction (+1 downward, -1 upward) of the latest sidebar navigation change.
    @ObservationIgnored var sidebarSwitchDirection: Int = 1
    var selectedSidebar: SidebarSelection? = .search {
        willSet {
            guard let old = selectedSidebar, let next = newValue, old != next else { return }
            if let oldIdx = sidebarVisualIndex(for: old),
               let nextIdx = sidebarVisualIndex(for: next),
               oldIdx != nextIdx {
                sidebarSwitchDirection = nextIdx > oldIdx ? 1 : -1
            }
        }
    }

    private func sidebarVisualIndex(for selection: SidebarSelection) -> Int? {
        switch selection {
        case .search: return 0
        case .songLists: return 1
        case .leaderboards: return 2
        case .privateRadio: return 3
        case .favorites: return 4
        case .local: return 5
        case .downloads: return 6
        case .stats: return 7
        case .userPlaylist(let id):
            return userPlaylists.firstIndex(where: { $0.id == id }).map { 8 + $0 }
        }
    }
    var isQueuePresented: Bool = false
    var isCommentsPresented: Bool = false
    var isCommandPalettePresented: Bool = false
    var isNowPlayingPresented: Bool = false
    var selectedSettingsTab: SettingsTab = .general
    var isMiniPlayerPresented: Bool = false {
        didSet {
            miniPlayerController.sync(visible: isMiniPlayerPresented)
        }
    }
    var commandQuery: String = ""
    var toastMessage: String?

    // Search state (all 5 platforms + All; tracks & playlists)
    var searchKeyword: String = ""
    var searchSubmittedKeyword: String = ""
    var searchSource: SearchSourceFilter = .all
    var searchMode: SearchMode = .music
    var searchResults: [MusicTrack] = []
    var searchSongListResults: [SongListItem] = []
    var searchSongListPage: Int = 1
    var searchSongListHasMore: Bool = false
    var isLoadingMoreSearchSongLists: Bool = false
    var searchActiveSongListId: String?
    var searchActiveSongListDetail: SongListDetailResult?
    var isLoadingSearchSongListDetail: Bool = false
    var isSearching: Bool = false
    var searchError: String?
    var hotSearchWords: [String] = []
    var isLoadingHotSearch: Bool = false
    var searchHistory: [String] = []
    var searchTips: [String] = []
    var showSearchTips: Bool = false

    // SongList Square state
    var songListSource: PlatformSource = .wy
    var songListHotTags: [SongListTag] = []
    var songListTagGroups: [SongListTagGroup] = []
    var selectedSongListTagId: String = ""
    var isLoadingSongListTags: Bool = false
    var songLists: [SongListItem] = []
    /// Tracks the `(source|tagId)` key of the currently populated `songLists` batch so
    /// platform switches and category switches (cached or uncached) share the exact same
    /// `.popIn` entrance animation without leaking `Motion.glide` into the card grid.
    var songListLoadedContext: String = ""
    var isLoadingSongLists: Bool = false
    var songListError: String?
    var activeSongListId: String?
    var activeSongListDetail: SongListDetailResult?
    var isLoadingSongListDetail: Bool = false

    // Leaderboards state
    var leaderboardSource: PlatformSource = .wy
    var leaderboards: [LeaderboardItem] = []
    var selectedLeaderboardId: String?
    var leaderboardTracks: [MusicTrack] = []
    var isLoadingLeaderboards: Bool = false
    var isLoadingLeaderboardTracks: Bool = false
    var leaderboardError: String?

    // Persistent Playlists & Listening Stats
    struct PendingPlaylistRefresh: Identifiable {
        let playlist: UserPlaylistInfo
        let freshTracks: [MusicTrack]
        var id: String { playlist.id }
    }

    var favoriteTracks: [MusicTrack] = []
    var localTracks: [MusicTrack] = []
    var downloadTracks: [MusicTrack] = []
    var recentTracks: [MusicTrack] = []
    var userPlaylists: [UserPlaylistInfo] = []
    var userPlaylistCounts: [String: Int] = [:]
    var playlistTracksRevision: Int = 0
    var refreshingPlaylistId: String?
    var autoRefreshingPlaylistId: String?
    var pendingAutoRefreshPlaylistIds: Set<String> = []
    var pendingPlaylistRefreshConfirm: PendingPlaylistRefresh?
    var isRefreshingLocalTracks: Bool = false
    var statsSnapshot: ListeningStatsSnapshot = ListeningStatsSnapshot()

    // Settings & Custom source state
    var settings: AppSettings = AppSettings()
    var userApis: [UserApiInfo] = []
    var activeApiId: String = ""
    var userApiStatus: UserApiStatus = .idle
    var userApiStatusesById: [String: UserApiStatus] = [:]
    var userApiHealthSnapshots: [String: UserApiHealthSnapshot] = [:]
    var sourceImportURL: String = ""
    var isImportingSource: Bool = false
    var sourceImportError: String?
    var isRefreshingSources: Bool = false
    var sourceRefreshMessage: String?
    var sourceRefreshIsError: Bool = false

    // Cloud Sync state
    var syncState: XmusicSyncState = XmusicSyncState()
    var syncServerUrlInput: String = ""
    var syncSecretInput: String = ""
    var syncDeviceNameInput: String = Host.current().localizedName ?? "Mac"
    var syncDevices: [XmusicSyncDevice] = []
    var isLoadingSyncDevices: Bool = false

    // M4: CoreAudio Output Devices, Custom EQ Profiles, Audio Cache & Private Radio
    var outputDevices: [AudioOutputDeviceInfo] = []
    var customEqProfiles: [EqCustomProfile] = []
    var audioCacheSizeBytes: Int64 = 0
    var radioCandidates: [RadioCandidate] = []
    var isLoadingRadio: Bool = false
    var isRadioModeActive: Bool = false
    var tasteSummary: TasteProfileSummary = TasteProfileSummary()

    // Runtime Logs state
    var logEntries: [LogEntry] = []
    var logFileSizeBytes: Int64 = 0
    var sourcesBundleInfo: SourcesBundleInfo?

    // Comments Drawer state (two-tier BrowseCacheRepository cached)
    var commentsTab: CommentTabOption = .hot
    var comments: [CommentItem] = []
    var commentsTotal: Int = 0
    var commentsPage: Int = 1
    var commentsHasMore: Bool = false
    var isLoadingComments: Bool = false
    var isLoadingMoreComments: Bool = false
    var commentsError: String?
    var commentsTrackId: String?

    // Online Playlist URL/ID Import state
    var isImportingOnlinePlaylist: Bool = false
    var onlinePlaylistImportError: String?

    let playback = PlaybackStateModel()
    let progress = PlaybackProgressModel()
    let updater: AppUpdaterController

    private struct PreparedNextTrack {
        let trackId: String
        let effectiveTrack: MusicTrack
        let resolved: ResolvedMusicUrl
        let preferredQuality: String
        let apiId: String
        let cacheKey: String
    }

    private let storage: XmusicStorageEngine?
    private let logRepo: AppLogRepository
    private let sdkRegistry = MusicSdkRegistry()
    private let userApiRepo: UserApiRepository
    private let playlistRepo: PlaylistRepository?
    private let statsRepo: ListeningStatsRepository?
    private let browseCache: BrowseCacheRepository
    private let tasteStore: TasteProfileStore?
    private let radioEngine: PrivateRadioEngine?
    private var syncClient: XmusicSyncClient?
    private let settingsBox: SettingsMirrorBox
    private let audioBackend: CoreAudioEngineBackend
    private let queuePlanner = PlaybackQueuePlanner()
    private let statsTracker = ListeningStatsSessionTracker()
    private let ioQueue = DispatchQueue(label: "com.startips.xmusic.sqlite.io", qos: .utility)
    private let desktopLyricsController = DesktopLyricsPanelController()
    private let menuBarController = MenuBarLyricController()
    private let miniPlayerController = MiniPlayerPanelController()
    private var desktopSurfacesAttached = false

    private struct AutoRefreshJob: Equatable {
        let playlistId: String
        let enforceTtl: Bool
    }

    private var lastProgressTickWall: Date?
    private var lastRecoverySaveWall: Date?
    private var pendingRestorePositionSec: Double?
    private var activeRestoreLoads = 0
    private var isTerminating = false
    private var isRestoringPlayback: Bool { activeRestoreLoads > 0 }
    private var pendingStatsTrack: MusicTrack?
    private var pendingStatsSeconds: Int64 = 0
    private var searchTask: Task<Void, Never>?
    private var searchLoadMoreTask: Task<Void, Never>?
    private var searchSongListDetailTask: Task<Void, Never>?
    private var searchTipTask: Task<Void, Never>?
    private var hotSearchTask: Task<Void, Never>?
    private var searchTipCache: [String: [String]] = [:]
    private var searchTipCacheOrder: [String] = []
    private var playTask: Task<Void, Never>?
    private var radioTask: Task<Void, Never>?
    private var switchSourceTask: Task<Void, Never>?
    private var playRequestEpoch: UInt64 = 0
    private var prefetchTask: Task<Void, Never>?
    private var lyricTask: Task<Void, Never>?
    private var paletteTask: Task<Void, Never>?
    private var songListTask: Task<Void, Never>?
    private var songListTagsTask: Task<Void, Never>?
    private var songListDetailTask: Task<Void, Never>?
    private var leaderboardTask: Task<Void, Never>?
    private var leaderboardDetailTask: Task<Void, Never>?
    private var commentsTask: Task<Void, Never>?
    private var onlineImportTask: Task<Void, Never>?
    private var toastTask: Task<Void, Never>?
    private var startupAutoRefreshTask: Task<Void, Never>?
    private var statsAutoRefreshTask: Task<Void, Never>?
    private var autoRefreshWorkerTask: Task<Void, Never>?
    private var pendingAutoRefreshJobs: [AutoRefreshJob] = []
    private var lastAutoSweepAtMs: Int64 = 0
    private var lastLocalAutoScanAtMs: Int64 = 0
    private nonisolated static let keyLocalFolders = "@macos_local_folders_v1"
    private var managedLocalFolders: [String] = []
    private var autoRefreshFailureBackoffMs: [String: Int64] = [:]
    private var preparedNextTrack: PreparedNextTrack?
    private var lyricMemoryCache: [String: ParsedLyrics] = [:]
    private var isApplyingRemoteSettings = false

    init() {
        let appSupport = FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)
            .first?
            .appendingPathComponent("Xmusic", isDirectory: true)
        let db = appSupport.flatMap { try? XmusicStorageEngine(directoryURL: $0) }
        self.storage = db
        self.userApiRepo = UserApiRepository(storage: db, nativeSdk: self.sdkRegistry.nativeSdk)

        let loadedSettings: AppSettings
        if let rawSettings = try? db?.getItem(SettingsCodec.keySetting) {
            loadedSettings = SettingsCodec.parseSettingsJSON(rawSettings)
        } else {
            loadedSettings = AppSettings()
        }

        let pRepo = db.map { PlaylistRepository(storage: $0) }
        let sRepo = db.map { ListeningStatsRepository(storage: $0) }
        let tStore: TasteProfileStore?
        let rEngine: PrivateRadioEngine?
        if let db, let pRepo, let sRepo {
            let store = TasteProfileStore(storage: db, playlists: pRepo, stats: sRepo)
            tStore = store
            rEngine = PrivateRadioEngine(tasteStore: store, playlists: pRepo, sdkRegistry: self.sdkRegistry)
        } else {
            tStore = nil
            rEngine = nil
        }

        let cacheDir = (FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory)
            .appendingPathComponent("Xmusic/AudioCache", isDirectory: true)
        self.audioBackend = CoreAudioEngineBackend(
            cacheDirectory: cacheDir,
            maxCacheSizeMb: loadedSettings.cacheMaxSizeMb
        )

        let box = SettingsMirrorBox(loadedSettings)
        let logDir = (FileManager.default.urls(for: .libraryDirectory, in: .userDomainMask).first?
            .appendingPathComponent("Logs/Xmusic", isDirectory: true))
            ?? (appSupport?.appendingPathComponent("Logs", isDirectory: true))
            ?? FileManager.default.temporaryDirectory.appendingPathComponent("XmusicLogs", isDirectory: true)
        let logger = AppLogRepository(directoryURL: logDir, getSettings: { box.get() })
        self.logRepo = logger
        self.playlistRepo = pRepo
        self.statsRepo = sRepo
        self.browseCache = BrowseCacheRepository(storage: db)
        self.tasteStore = tStore
        self.radioEngine = rEngine
        self.settingsBox = box
        self.syncClient = nil
        self.updater = AppUpdaterController(
            initialChannel: loadedSettings.macUpdateChannel ?? AppUpdaterController.buildDefaultChannel
        )

        // All stored properties are now initialized; safe to set @Observable properties and capture `self`.
        self.settings = loadedSettings
        Motion.apply(loadedSettings.macInterfaceMotion)
        let initialLogSnap = logger.snapshot()
        self.logEntries = initialLogSnap.entries
        self.logFileSizeBytes = initialLogSnap.fileSizeBytes
        logger.onLogsChanged = { [weak self] entries, size in
            Task { @MainActor in
                self?.logEntries = entries
                self?.logFileSizeBytes = size
            }
        }
        AppleHostHttpClient.setDiagnosticLogger { level, tag, message in
            logger.log(level: LogLevel.fromToken(level), category: .userApi, tag: tag, message: message)
        }
        let registryForHotUpdate = self.sdkRegistry
        let browseCacheForHotUpdate = self.browseCache
        let loggerForHotUpdate = logger
        let initialSourcesInfo = registryForHotUpdate.currentSourcesInfo()
        self.sourcesBundleInfo = initialSourcesInfo
        Task.detached(priority: .utility) { [weak self] in
            loggerForHotUpdate.log(
                level: .info,
                category: .sdk,
                tag: "XmusicSDK",
                message: "Loaded WASM sources v\(initialSourcesInfo.version) (builtin=\(initialSourcesInfo.isBuiltin), abi=\(initialSourcesInfo.abiVersion))",
                alwaysRecord: true
            )
            do {
                let outcome = try await registryForHotUpdate.checkAndApplyHotUpdate()
                let updatedInfo = registryForHotUpdate.currentSourcesInfo()
                await MainActor.run { [weak self] in
                    self?.sourcesBundleInfo = updatedInfo
                }
                switch outcome.status {
                case .updated:
                    browseCacheForHotUpdate.clearAll()
                    loggerForHotUpdate.log(
                        level: .info,
                        category: .sdk,
                        tag: "XmusicSDK",
                        message: "Hot-updated WASM sources -> v\(outcome.activeVersion) (\(outcome.message)); cleared browse cache",
                        alwaysRecord: true
                    )
                case .rolledBack:
                    browseCacheForHotUpdate.clearAll()
                    loggerForHotUpdate.log(
                        level: .warn,
                        category: .sdk,
                        tag: "XmusicSDK",
                        message: "Rolled back WASM sources -> v\(outcome.activeVersion) (\(outcome.message)); cleared browse cache",
                        alwaysRecord: true
                    )
                case .upToDate:
                    loggerForHotUpdate.log(
                        level: .info,
                        category: .sdk,
                        tag: "XmusicSDK",
                        message: "WASM sources up to date (v\(outcome.activeVersion))"
                    )
                case .disabled:
                    loggerForHotUpdate.log(
                        level: .info,
                        category: .sdk,
                        tag: "XmusicSDK",
                        message: "WASM hot-update disabled (\(outcome.message))"
                    )
                }
            } catch {
                loggerForHotUpdate.log(
                    level: .warn,
                    category: .sdk,
                    tag: "XmusicSDK",
                    message: "WASM hot-update check failed: \(error.localizedDescription)"
                )
            }
        }
        self.userApiRepo.onLog = { level, message in
            logger.log(level: LogLevel.fromToken(level), category: .userApi, tag: "UserApi", message: message)
        }
        self.userApiRepo.onLifecycleLog = { level, message in
            logger.log(level: LogLevel.fromToken(level), category: .userApi, tag: "UserApi", message: message, alwaysRecord: true)
        }
        self.userApiRepo.onAutoSwitchLog = { level, message in
            logger.log(level: LogLevel.fromToken(level), category: .playback, tag: "AutoSwitch", message: message)
        }
        self.audioBackend.onDiagnosticLog = { level, tag, message in
            logger.log(level: level, category: .playback, tag: tag, message: message)
        }
        if let rawFolders = try? db?.getItem(Self.keyLocalFolders),
           let data = rawFolders.data(using: .utf8),
           let paths = try? JSONDecoder().decode([String].self, from: data) {
            self.managedLocalFolders = LocalAudioScanner.deduplicateDirectories(paths.map { URL(fileURLWithPath: $0) }).map(\.path)
        }
        self.playback.playMode = loadedSettings.macPlayMode
        self.searchSource = SearchSourceFilter(rawValue: loadedSettings.searchSource) ?? .all
        self.searchMode = SearchMode(rawValue: loadedSettings.searchMode) ?? .music
        self.songListSource = PlatformSource(rawValue: loadedSettings.songListSource) ?? .wy
        self.selectedSongListTagId = loadedSettings.songListTagBySource[self.songListSource.rawValue] ?? ""
        self.leaderboardSource = PlatformSource(rawValue: loadedSettings.leaderboardSource) ?? .wy
        self.searchHistory = self.browseCache.loadSearchHistory()

        if let db, let pRepo, let sRepo {
            let tokenStore: any SyncTokenStore
            if let appSupport {
                tokenStore = AdaptiveSyncTokenStore(directoryURL: appSupport)
            } else {
                tokenStore = KeychainSyncTokenStore()
            }
            self.syncClient = XmusicSyncClient(
                storage: db,
                playlists: pRepo,
                stats: sRepo,
                userApis: self.userApiRepo,
                tokenStore: tokenStore,
                getCurrentSettings: { box.get() },
                applyRestoredSettings: { [weak self] parsed, _ in
                    box.set(parsed)
                    Task { @MainActor in
                        self?.applyRemoteSettings(parsed)
                    }
                },
                onEqProfilesRestored: { [weak self] in
                    Task { @MainActor in
                        self?.reloadEqProfilesFromStorage()
                    }
                },
                onStateChanged: { [weak self] newState in
                    Task { @MainActor in
                        self?.syncState = newState
                    }
                },
                onLog: { level, tag, message in
                    logger.log(level: level, category: .sync, tag: tag, message: message)
                },
                onLifecycleLog: { level, tag, message in
                    logger.log(level: level, category: .sync, tag: tag, message: message, alwaysRecord: true)
                }
            )
        }

        // Load initial playlist & stats snapshots
        refreshPlaylistSnapshots()
        if let sRepo {
            self.statsSnapshot = sRepo.snapshot()
        }

        let snap = userApiRepo.snapshot()
        self.userApis = snap.apis
        self.activeApiId = snap.activeApiId
        self.userApiStatus = snap.status

        // Wire repository change notifications -> UI & Cloud Sync
        pRepo?.onPlaylistsChanged = { [weak self] in
            Task { @MainActor in
                self?.refreshPlaylistSnapshots()
            }
        }
        pRepo?.onLocalPlaylistMutated = { [weak self] in
            Task {
                await self?.syncClient?.markDirty(.playlists)
            }
        }
        sRepo?.onStatsChanged = { [weak self] newSnap in
            Task { @MainActor in
                self?.statsSnapshot = newSnap
                self?.scheduleStatsPlaylistsAutoRefresh()
            }
        }
        sRepo?.onLocalStatsMutated = { [weak self] in
            Task {
                await self?.syncClient?.markDirty(.listeningStats)
            }
        }
        userApiRepo.onStateChanged = { [weak self] apis, status, activeId in
            Task { @MainActor in
                self?.handleUserApiStateChanged(apis: apis, status: status, activeId: activeId, fromRemoteSync: false)
            }
        }
        userApiRepo.onRemoteStateChanged = { [weak self] apis, status, activeId in
            Task { @MainActor in
                self?.handleUserApiStateChanged(apis: apis, status: status, activeId: activeId, fromRemoteSync: true)
            }
        }
        userApiRepo.onPoolStateChanged = { [weak self] statusesById, healthSnapshots in
            Task { @MainActor in
                self?.userApiStatusesById = statusesById
                self?.userApiHealthSnapshots = healthSnapshots
            }
        }
        userApiRepo.onAutoPromotedPrimary = { [weak self] fromName, toName in
            Task { @MainActor in
                self?.logRepo.log(
                    level: .warn,
                    category: .playback,
                    tag: "AutoSwitch",
                    message: "Primary source unavailable (\(fromName ?? "?")); promoted standby -> \(toName)"
                )
            }
        }
        userApiRepo.onLocalApisMutated = { [weak self] in
            Task {
                await self?.syncClient?.markDirty(.userApis)
            }
        }

        // Wire audio backend
        audioBackend.volume = Float(playback.volume)
        audioBackend.softPlayPause = settings.softPlayPause
        audioBackend.setOutputDevice(uid: settings.macOutputDeviceUID)
        syncDspToBackend()
        reloadEqProfilesFromStorage()
        refreshOutputDevices()
        refreshAudioCacheStats()
        if let tasteStore {
            self.tasteSummary = tasteStore.buildSummary()
        }
        playback.fluidColors = .defaultForSeed(XmusicThemeSeeds.find(id: settings.themeSeedId).color)
        audioBackend.onOutputDevicesChanged = { [weak self] in
            self?.refreshOutputDevices()
        }
        audioBackend.onProgressChanged = { [weak self] cur, dur, buf in
            guard let self, !self.isTerminating else { return }
            if self.isRestoringPlayback {
                if dur > 0 { self.progress.durationSeconds = dur }
                self.progress.bufferedSeconds = buf
                return
            }
            self.progress.currentSeconds = cur
            if dur > 0 { self.progress.durationSeconds = dur }
            self.progress.bufferedSeconds = buf
            self.updateActiveLyricIfNeeded(positionSec: cur)
            self.handleListeningStatsTick()
            self.checkpointPlaybackRecoveryIfNeeded()
        }
        audioBackend.onStateChanged = { [weak self] st in
            guard let self, !self.isTerminating else { return }
            switch st {
            case .playing:
                self.playback.isPlaying = true
                self.playback.isLoading = false
                self.lastProgressTickWall = Date()
                self.persistPlaybackRecovery()
            case .paused:
                self.playback.isPlaying = false
                if !self.isRestoringPlayback {
                    self.playback.isLoading = false
                }
                self.lastProgressTickWall = nil
                self.flushPendingListeningStats()
                if !self.isRestoringPlayback {
                    self.persistPlaybackRecovery()
                }
            case .idle:
                self.playback.isPlaying = false
                self.playback.isLoading = false
                self.lastProgressTickWall = nil
                self.flushPendingListeningStats()
            case .buffering:
                self.playback.isLoading = true
                self.lastProgressTickWall = nil
            case .ended:
                self.playback.isPlaying = false
                self.lastProgressTickWall = nil
                self.flushPendingListeningStats()
                if let cur = self.playback.currentTrack {
                    let store = self.tasteStore
                    self.ioQueue.async { store?.recordPositiveSignal(cur, strong: false) }
                }
                self.persistPlaybackRecovery()
                self.handleTrackEnded()
            case .failed(let msg):
                self.playback.isPlaying = false
                self.playback.isLoading = false
                self.lastProgressTickWall = nil
                self.flushPendingListeningStats()
                self.playback.errorMessage = msg
                self.logRepo.log(level: .error, category: .playback, tag: "AudioBackend", message: "Backend failed: \(msg)")
            }
        }
        audioBackend.onRemotePlay = { [weak self] in self?.resumePlaybackFromRemote() }
        audioBackend.onRemoteTogglePlayPause = { [weak self] in self?.togglePlayPause() }
        audioBackend.onRemoteNext = { [weak self] in self?.playNextTrack() }
        audioBackend.onRemotePrevious = { [weak self] in self?.playPreviousTrack() }

        let appVer = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.1"
        let appBuild = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "0"
        logRepo.log(
            level: .info,
            category: .app,
            tag: "App",
            message: "Xmusic macOS v\(appVer) (\(appBuild)) initialized · quality=\(settings.playQuality) · sources=\(userApis.count)"
        )

        // Auto-activate saved or first imported custom source
        if !settings.apiSource.isEmpty && userApis.contains(where: { $0.id == settings.apiSource }) {
            userApiRepo.activateApi(settings.apiSource)
        } else if let first = userApis.first {
            userApiRepo.activateApi(first.id)
        }

        // Start Cloud Sync if paired
        if let syncClient {
            Task { [weak self] in
                let st = await syncClient.currentState()
                await MainActor.run {
                    self?.syncState = st
                    if !st.serverUrl.isEmpty {
                        self?.syncServerUrlInput = st.serverUrl
                    }
                    if !st.deviceName.isEmpty {
                        self?.syncDeviceNameInput = st.deviceName
                    }
                }
                await syncClient.startIfPaired()
            }
        }

        // Schedule zero-config auto-refresh after startup settles & initial sync completes
        scheduleStartupAutoRefresh()
        restorePlaybackRecoveryIfNeeded()
    }

    var sdkCoreVersion: String {
        MusicSdkRegistry.coreVersion
    }

    var spectrumAnalyzer: AudioSpectrumAnalyzer {
        audioBackend.dspProcessor.spectrum
    }

    var hasLiveSpectrum: Bool {
        audioBackend.hasLiveSpectrum
    }

    var effectiveAccentColor: Color {
        if settings.dynamicCoverColor, let coverRGB = dynamicCoverAccent {
            return Color(red: coverRGB.r, green: coverRGB.g, blue: coverRGB.b)
        }
        if settings.macUseSystemAccent {
            return .accentColor
        }
        let seed = XmusicThemeSeeds.find(id: settings.themeSeedId).color
        return Color(red: seed.r, green: seed.g, blue: seed.b)
    }

    var dynamicCoverAccent: XmusicCore.RGBColor? = nil

    var preferredColorScheme: ColorScheme? {
        switch settings.themeMode {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }

    func showToast(_ message: String) {
        toastMessage = message
        toastTask?.cancel()
        toastTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 3_500_000_000)
            guard !Task.isCancelled else { return }
            self?.toastMessage = nil
        }
    }

    private func handleUserApiStateChanged(apis: [UserApiInfo], status: UserApiStatus, activeId: String, fromRemoteSync: Bool) {
        let apiChanged = self.activeApiId != activeId
        self.userApis = apis
        self.userApiStatus = status
        self.activeApiId = activeId
        switch status {
        case .ready(_, let name, let sources):
            logRepo.log(
                level: .info,
                category: .userApi,
                tag: "UserApi",
                message: "Custom source ready: \(name) [\(sources.keys.sorted().joined(separator: ","))]",
                alwaysRecord: true
            )
        case .failed(let failedId, let name, let err):
            logRepo.log(
                level: .error,
                category: .userApi,
                tag: "UserApi",
                message: "Custom source failed (\(name)): \(err)"
            )
            if !fromRemoteSync && settings.autoSwitchApiSource && failedId == activeId {
                userApiRepo.healthTracker.recordFailure(apiId: failedId, platform: "", kind: .initFailed)
                userApiRepo.tryPromoteStandbyPrimary(failedApiId: failedId, settings: settings)
            }
        default:
            break
        }
        if self.settings.apiSource != activeId {
            self.settings.apiSource = activeId
            self.persistSettings(markSync: !fromRemoteSync)
        }
        if apiChanged {
            self.cancelNextTrackPrefetch()
            if self.playback.isPlaying {
                self.scheduleNextTrackPrefetch()
            }
        }
    }

    // MARK: - Runtime Logs

    var logFileURL: URL {
        logRepo.logFileURL
    }

    private func activeApiDiagnosticSummary() -> String? {
        userApiRepo.buildMultiSourceDiagnosticSummary(settings: settings)
    }

    func refreshLogsFromDisk() {
        logRepo.refreshFromDisk()
    }

    func clearLogs() {
        logRepo.clearLogs()
        showToast(String(localized: "toast.logs_cleared"))
    }

    func copyLogsToClipboard(entries: [LogEntry]) {
        let ver = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.1"
        let build = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "0"
        let text = logRepo.buildExportText(
            entries: entries,
            includeHeader: true,
            appVersion: ver,
            buildNumber: build,
            activeApiSummary: activeApiDiagnosticSummary(),
            sdkVersion: sdkCoreVersion
        )
        let pb = NSPasteboard.general
        pb.clearContents()
        pb.setString(text, forType: .string)
        showToast(String(localized: "toast.logs_copied"))
    }

    func exportFullLogsText() -> String {
        let ver = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.1"
        let build = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "0"
        return logRepo.readFullDiskLogWithHeader(
            appVersion: ver,
            buildNumber: build,
            activeApiSummary: activeApiDiagnosticSummary(),
            sdkVersion: sdkCoreVersion
        )
    }

    func revealLogFileInFinder() {
        logRepo.flushSync()
        let fileURL = logRepo.logFileURL
        if FileManager.default.fileExists(atPath: fileURL.path) {
            NSWorkspace.shared.activateFileViewerSelecting([fileURL])
        } else {
            let dir = fileURL.deletingLastPathComponent()
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            NSWorkspace.shared.open(dir)
        }
    }

    func persistSettings(markSync overrideMarkSync: Bool? = nil) {
        let prevSnapshot = settingsBox.get()
        let snapshot = settings
        settingsBox.set(snapshot)
        applySettingsSideEffects(from: prevSnapshot, to: snapshot)
        let db = self.storage
        let markSync = overrideMarkSync ?? !isApplyingRemoteSettings
        let client = self.syncClient
        ioQueue.async {
            if let db {
                let existing = try? db.getItem(SettingsCodec.keySetting)
                if let json = try? SettingsCodec.mergeSettingsJSON(existingRawJSON: existing, settings: snapshot) {
                    try? db.setItem(SettingsCodec.keySetting, value: json)
                }
            }
            if markSync, let client {
                Task { await client.markDirty(.settings) }
            }
        }
    }

    private func applySettingsSideEffects(from prev: AppSettings, to next: AppSettings) {
        Motion.apply(next.macInterfaceMotion)
        audioBackend.softPlayPause = next.softPlayPause
        audioBackend.setOutputDevice(uid: next.macOutputDeviceUID)
        syncDspToBackend()
        if prev.cacheMaxSizeMb != next.cacheMaxSizeMb {
            let maxCacheMb = next.cacheMaxSizeMb
            Task { [audioBackend] in
                await audioBackend.streamCache.setMaxSizeMb(maxCacheMb)
            }
        }
        if prev.playQuality != next.playQuality || prev.cacheMaxSizeMb != next.cacheMaxSizeMb {
            cancelNextTrackPrefetch()
            if playback.isPlaying {
                scheduleNextTrackPrefetch()
            }
        }
        desktopLyricsController.sync(
            enabled: next.desktopLyricEnabled,
            locked: next.desktopLyricLocked
        )
        if prev.macMenuBarIconEnabled != next.macMenuBarIconEnabled {
            menuBarController.sync(visible: next.macMenuBarIconEnabled)
        }
        refreshMenuBarTitle()
        if !next.dynamicCoverColor || playback.currentTrack?.img == nil {
            paletteTask?.cancel()
            paletteTask = nil
            dynamicCoverAccent = nil
            playback.fluidColors = .defaultForSeed(XmusicThemeSeeds.find(id: next.themeSeedId).color)
        } else if !prev.dynamicCoverColor, let cur = playback.currentTrack {
            loadCoverPalette(for: cur)
        }
    }

    func syncDspToBackend() {
        audioBackend.updateDspParameters(
            XmusicDspParameters(
                enabled: settings.eqEnabled,
                bands: settings.eqBands,
                bassBoost: settings.bassBoost,
                loudnessGain: settings.loudnessGain,
                volumeNorm: settings.volumeNorm
            )
        )
    }

    func applyEqPreset(_ presetId: String) {
        if let builtin = DspConfig.builtinPresets[presetId] {
            settings.eqPreset = presetId
            settings.eqBands = builtin
            settings.eqEnabled = true
            persistSettings()
        } else if let custom = customEqProfiles.first(where: { $0.id == presetId }) {
            settings.eqPreset = custom.id
            settings.eqBands = custom.bands
            settings.bassBoost = custom.bassBoost
            settings.loudnessGain = custom.loudnessGain
            settings.eqEnabled = true
            persistSettings()
        }
    }

    func saveCustomEqProfile(name: String) {
        let clean = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, let storage else { return }
        let profile = EqCustomProfile(
            id: "eq_\(UUID().uuidString.replacingOccurrences(of: "-", with: "").prefix(8).lowercased())",
            name: clean,
            bands: DspConfig.clampBands(settings.eqBands),
            bassBoost: settings.bassBoost,
            loudnessGain: min(settings.loudnessGain, DspConfig.profileMaxLoudnessGainMb),
            updatedAt: Int64(Date().timeIntervalSince1970 * 1000)
        )
        customEqProfiles.append(profile)
        settings.eqPreset = profile.id
        persistEqProfiles(storage: storage)
        persistSettings()
        showToast(String(format: String(localized: "eq.toast.saved"), clean))
    }

    func deleteCustomEqProfile(id: String) {
        guard let storage else { return }
        customEqProfiles.removeAll { $0.id == id }
        if settings.eqPreset == id { settings.eqPreset = "custom" }
        persistEqProfiles(storage: storage)
    }

    private func reloadEqProfilesFromStorage() {
        guard let raw = try? storage?.getItem(DspConfig.keyProfiles),
              let data = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            customEqProfiles = []
            return
        }
        customEqProfiles = DspConfig.parseCustomProfiles(from: obj)
    }

    private func persistEqProfiles(storage: XmusicStorageEngine) {
        let profilesSnapshot = customEqProfiles
        let client = self.syncClient
        ioQueue.async {
            let existing = try? storage.getItem(DspConfig.keyProfiles)
            if let serialized = try? DspConfig.serializeProfilesJSON(existingRaw: existing, profiles: profilesSnapshot) {
                try? storage.setItem(DspConfig.keyProfiles, value: serialized)
                if let client {
                    Task { await client.markDirty(.eqProfiles) }
                }
            }
        }
    }

    func refreshOutputDevices() {
        outputDevices = CoreAudioDeviceManager.listOutputDevices()
    }

    func refreshAudioCacheStats() {
        Task { [weak self] in
            guard let self else { return }
            let sz = await self.audioBackend.streamCache.currentCacheSizeBytes()
            self.audioCacheSizeBytes = sz
        }
    }

    func clearAudioCache() {
        cancelNextTrackPrefetch()
        Task { [weak self] in
            guard let self else { return }
            await self.audioBackend.streamCache.clearAll()
            self.audioCacheSizeBytes = 0
            self.showToast(String(localized: "storage.cache.cleared"))
        }
    }

    func clearBrowseCache() {
        lyricMemoryCache.removeAll()
        let cache = self.browseCache
        ioQueue.async {
            cache.clearAll()
        }
        showToast(String(localized: "storage.browse_cache.cleared"))
    }

    // MARK: - Private Radio

    func refreshRadioTasteSummary() {
        guard let tasteStore else { return }
        tasteSummary = tasteStore.buildSummary()
    }

    func toggleRadioSeedGenre(_ genreId: String) {
        guard let tasteStore else { return }
        var seeds = tasteSummary.seedGenreIds
        if let idx = seeds.firstIndex(of: genreId) {
            seeds.remove(at: idx)
        } else {
            if seeds.count >= 4 { seeds.removeFirst() }
            seeds.append(genreId)
        }
        tasteStore.setSeedGenres(seeds)
        tasteSummary = tasteStore.buildSummary()
    }

    func startPrivateRadio(autoPlay: Bool = true) {
        guard let radioEngine else { return }
        radioTask?.cancel()
        isLoadingRadio = true
        isRadioModeActive = true
        refreshRadioTasteSummary()
        let requestEpoch = playRequestEpoch
        radioTask = Task { [weak self] in
            guard let self else { return }
            let batch = await radioEngine.generateBatch(targetCount: 20)
            guard !Task.isCancelled else { return }
            self.radioCandidates = batch
            self.isLoadingRadio = false
            if autoPlay, self.playRequestEpoch == requestEpoch, let first = batch.first {
                self.playTrack(first.track, fromList: batch.map(\.track))
            }
        }
    }

    func dislikeRadioTrack(_ candidate: RadioCandidate) {
        tasteStore?.recordDislike(candidate.track)
        radioCandidates.removeAll { $0.id == candidate.id }
        let wasCurrent = playback.currentTrack?.id == candidate.track.id
        let wasPrefetched = playback.prefetchedTrackId == candidate.track.id || preparedNextTrack?.trackId == candidate.track.id
        playback.queue.removeAll { $0.id == candidate.track.id }
        queuePlanner.syncQueue(playback.queue, anchorTrackId: wasCurrent ? nil : playback.currentTrack?.id)
        refreshRadioTasteSummary()
        if wasCurrent {
            if let next = playback.queue.first {
                playTrack(next)
            } else {
                stopAndResetPlayback()
            }
        } else if wasPrefetched {
            cancelNextTrackPrefetch()
            if playback.isPlaying {
                scheduleNextTrackPrefetch()
            }
        }
        showToast(String(localized: "radio.toast.disliked"))
    }

    private func stopAndResetPlayback() {
        playRequestEpoch &+= 1
        playTask?.cancel()
        playTask = nil
        radioTask?.cancel()
        radioTask = nil
        switchSourceTask?.cancel()
        switchSourceTask = nil
        lyricTask?.cancel()
        lyricTask = nil
        paletteTask?.cancel()
        paletteTask = nil
        cancelNextTrackPrefetch()
        pendingRestorePositionSec = nil
        playback.currentTrack = nil
        audioBackend.stop()
        playback.isPlaying = false
        playback.isLoading = false
        playback.actualQuality = ""
        playback.errorMessage = nil
        playback.lyrics = .empty
        playback.activeLyricIndex = -1
        playback.isLoadingLyrics = false
        progress.currentSeconds = 0.0
        progress.durationSeconds = 0.0
        progress.bufferedSeconds = 0.0
        lastProgressTickWall = nil
        let seed = XmusicThemeSeeds.find(id: settings.themeSeedId).color
        playback.fluidColors = .defaultForSeed(seed)
        refreshMenuBarTitle()
        persistPlaybackRecovery()
    }

    private func checkpointPlaybackRecoveryIfNeeded() {
        guard !isTerminating, !isRestoringPlayback, playback.isPlaying, playback.currentTrack != nil else { return }
        let now = Date()
        if let last = lastRecoverySaveWall, now.timeIntervalSince(last) < 5.0 { return }
        lastRecoverySaveWall = now
        persistPlaybackRecovery()
    }

    private func persistPlaybackRecovery(sync: Bool = false) {
        let db = self.storage
        let track = playback.currentTrack
        let queue = playback.queue
        let position = progress.currentSeconds
        let duration = max(progress.durationSeconds, track?.durationSec ?? 0)
        let now = Date().timeIntervalSince1970
        let write: @Sendable () -> Void = {
            guard let db else { return }
            if let state = PlaybackRecoveryCodec.makeState(
                currentTrack: track,
                queue: queue,
                positionSec: position,
                durationSec: duration,
                now: now
            ), let raw = PlaybackRecoveryCodec.encode(state) {
                try? db.setItem(PlaybackRecoveryCodec.storageKey, value: raw)
            } else {
                try? db.removeItem(PlaybackRecoveryCodec.storageKey)
            }
        }
        if sync {
            ioQueue.sync(execute: write)
        } else {
            ioQueue.async(execute: write)
        }
    }

    private func restorePlaybackRecoveryIfNeeded() {
        guard let raw = try? storage?.getItem(PlaybackRecoveryCodec.storageKey),
              let state = PlaybackRecoveryCodec.decode(raw),
              let track = state.currentTrack else {
            return
        }
        if track.isLocal {
            guard let path = track.localFilePath, !path.isEmpty,
                  FileManager.default.fileExists(atPath: path) else {
                persistPlaybackRecovery(sync: true)
                return
            }
        }
        playback.currentTrack = track
        playback.queue = state.queue
        queuePlanner.syncQueue(state.queue, anchorTrackId: track.id)
        playback.isPlaying = false
        playback.isLoading = false
        playback.errorMessage = nil
        playback.actualQuality = ""
        playback.resolvedSource = track.source
        playback.resolvedApiId = nil
        playback.resolvedApiName = nil
        playback.lyrics = .empty
        playback.activeLyricIndex = -1
        playback.isLoadingLyrics = true
        progress.currentSeconds = state.positionSec
        progress.durationSeconds = max(state.durationSec, track.durationSec)
        progress.bufferedSeconds = 0
        pendingRestorePositionSec = state.positionSec > 0.01 ? state.positionSec : nil
        lastProgressTickWall = nil
        lastRecoverySaveWall = nil
        audioBackend.updateMetadata(
            title: track.name,
            artist: track.singer,
            album: track.albumName,
            duration: track.durationSec
        )
        audioBackend.updateArtwork(nil)
        loadLyrics(for: track)
        loadCoverPalette(for: track)
        refreshMenuBarTitle()
        logRepo.log(
            level: .info,
            category: .playback,
            tag: "Recovery",
            message: "Restored [\(track.source)] \(track.name) at \(String(format: "%.1f", state.positionSec))s (paused)"
        )
    }

    private func resumePlaybackFromRemote() {
        guard let cur = playback.currentTrack else {
            togglePlayPause()
            return
        }
        if playback.isPlaying { return }
        if playback.errorMessage != nil || !audioBackend.hasLoadedMedia {
            playTrack(cur)
        } else {
            audioBackend.play()
        }
    }

    private func applyRemoteSettings(_ parsed: AppSettings) {
        let prev = settings
        isApplyingRemoteSettings = true
        defer { isApplyingRemoteSettings = false }
        settingsBox.set(parsed)
        settings = parsed
        applySettingsSideEffects(from: prev, to: parsed)
    }

    func cycleThemeMode() {
        switch settings.themeMode {
        case .system: settings.themeMode = .light
        case .light: settings.themeMode = .dark
        case .dark: settings.themeMode = .system
        }
        persistSettings()
    }

    func attachDesktopSurfaces(onShowMainWindow: @escaping () -> Void) {
        guard !desktopSurfacesAttached else { return }
        desktopSurfacesAttached = true
        desktopLyricsController.attach(appModel: self)
        menuBarController.attach(appModel: self, onShowMainWindow: onShowMainWindow)
        miniPlayerController.attach(appModel: self, onShowMainWindow: onShowMainWindow)
        refreshMenuBarTitle()
        updater.startIfNeeded()
    }

    var effectiveUpdateChannel: MacUpdateChannel {
        settings.macUpdateChannel ?? AppUpdaterController.buildDefaultChannel
    }

    func setUpdateChannel(_ channel: MacUpdateChannel) {
        settings.macUpdateChannel = channel
        persistSettings(markSync: false)
        updater.setChannel(channel, triggerBackgroundCheck: true)
    }

    func checkForUpdates() {
        updater.checkForUpdates()
    }

    func toggleDesktopLyrics() {
        settings.desktopLyricEnabled.toggle()
        persistSettings()
    }

    func toggleDesktopLyricsLock() {
        settings.desktopLyricLocked.toggle()
        persistSettings()
    }

    func adjustDesktopLyricFontSize(delta: Int) {
        settings.desktopLyricFontSize = min(max(settings.desktopLyricFontSize + delta, 12), 32)
        persistSettings()
    }

    func toggleMiniPlayer() {
        isMiniPlayerPresented.toggle()
    }

    func seekBy(deltaSeconds: Double) {
        let dur = max(progress.durationSeconds, playback.currentTrack?.durationSec ?? 0.0)
        guard dur > 0 else { return }
        let target = min(max(progress.currentSeconds + deltaSeconds, 0.0), dur)
        seek(to: target)
    }

    func adjustVolume(delta: Double) {
        setVolume(playback.volume + delta)
    }

    func matchesUserPlaylist(_ playlist: UserPlaylistInfo, query: String) -> Bool {
        let tokens = query
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
            .split(whereSeparator: \.isWhitespace)
            .map(String.init)
        guard !tokens.isEmpty else { return true }

        let name = playlist.name.lowercased()
        let rawSource = (playlist.source ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let localizedSource: String = {
            if let platform = PlatformSource(rawValue: rawSource) {
                return String(localized: String.LocalizationValue(platform.localizedKeyString)).lowercased()
            }
            return rawSource
        }()
        let haystack = "\(name) \(rawSource) \(localizedSource)"
        return tokens.allSatisfy { haystack.contains($0) }
    }

    func commandPaletteMatches(for query: String) -> (playlists: [UserPlaylistInfo], tracks: [CommandPaletteTrackMatch]) {
        let tokens = query
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
            .split(whereSeparator: \.isWhitespace)
            .map(String.init)
        guard !tokens.isEmpty else { return ([], []) }

        let matchedPlaylists = userPlaylists
            .filter { matchesUserPlaylist($0, query: query) }
            .prefix(8)

        var seenTrackIds = Set<String>()
        var matchedTracks: [CommandPaletteTrackMatch] = []
        let maxTrackMatches = 12

        func collectMatches(from tracks: [MusicTrack], listId: String, playlistName: String) {
            guard matchedTracks.count < maxTrackMatches else { return }
            for track in tracks {
                guard matchedTracks.count < maxTrackMatches else { break }
                guard !seenTrackIds.contains(track.id) else { continue }
                let searchable = "\(track.name) \(track.singer) \(track.albumName)".lowercased()
                if tokens.allSatisfy({ searchable.contains($0) }) {
                    seenTrackIds.insert(track.id)
                    matchedTracks.append(
                        CommandPaletteTrackMatch(
                            track: track,
                            listId: listId,
                            playlistName: playlistName
                        )
                    )
                }
            }
        }

        for pl in userPlaylists {
            collectMatches(from: tracksForPlaylist(pl.id), listId: pl.id, playlistName: pl.name)
        }
        collectMatches(
            from: favoriteTracks,
            listId: PlaylistRepository.listIdLove,
            playlistName: String(localized: "nav.favorites")
        )
        collectMatches(
            from: localTracks,
            listId: PlaylistRepository.listIdLocal,
            playlistName: String(localized: "nav.local")
        )
        collectMatches(
            from: downloadTracks,
            listId: PlaylistRepository.listIdDownload,
            playlistName: String(localized: "nav.downloads")
        )
        collectMatches(
            from: recentTracks,
            listId: PlaylistRepository.listIdDefault,
            playlistName: String(localized: "stats.tab.recent")
        )

        return (Array(matchedPlaylists), matchedTracks)
    }

    private func refreshMenuBarTitle() {
        let text = playback.activeLyricText ?? playback.currentTrack?.name
        menuBarController.updateTitle(text: text, showLyrics: settings.macMenuBarLyricEnabled)
    }

    private func updateActiveLyricIfNeeded(positionSec: Double) {
        guard !playback.lyrics.lines.isEmpty else { return }
        let idx = LyricEngine.activeLineIndex(in: playback.lyrics, positionMs: Int(positionSec * 1000.0))
        if idx != playback.activeLyricIndex {
            playback.activeLyricIndex = idx
            refreshMenuBarTitle()
        }
    }

    func onAppDidBecomeActive() {
        triggerAutoRefreshSweepIfNeeded()
        guard let syncClient else { return }
        Task { await syncClient.startIfPaired() }
    }

    func onSystemWillSleep() {
        persistPlaybackRecovery(sync: true)
        guard let syncClient else { return }
        Task { await syncClient.onSystemWillSleep() }
    }

    func onSystemDidWake() {
        guard let syncClient else { return }
        Task { await syncClient.onSystemDidWake() }
    }

    func onAppWillTerminate() {
        persistPlaybackRecovery(sync: true)
        isTerminating = true
        audioBackend.onProgressChanged = nil
        audioBackend.onStateChanged = nil
        cancelNextTrackPrefetch()
        playTask?.cancel()
        radioTask?.cancel()
        switchSourceTask?.cancel()
        lyricTask?.cancel()
        paletteTask?.cancel()
        startupAutoRefreshTask?.cancel()
        statsAutoRefreshTask?.cancel()
        autoRefreshWorkerTask?.cancel()
        pendingAutoRefreshJobs.removeAll()
        flushPendingListeningStats(synchronous: true)
        ioQueue.sync {}
        statsRepo?.flushSync()
        playlistRepo?.flushSync()
        tasteStore?.flushSync()
        logRepo.flushSync()
        audioBackend.stop()
        desktopLyricsController.teardown()
        menuBarController.teardown()
        miniPlayerController.teardown()
        guard let syncClient else { return }
        Task { await syncClient.onAppInactive() }
    }

    // MARK: - Playlists

    private func refreshPlaylistSnapshots() {
        guard let playlistRepo else { return }
        let fav = playlistRepo.tracks(for: PlaylistRepository.listIdLove)
        if favoriteTracks != fav { favoriteTracks = fav }
        let loc = playlistRepo.tracks(for: PlaylistRepository.listIdLocal)
        if localTracks != loc { localTracks = loc }
        let dl = playlistRepo.tracks(for: PlaylistRepository.listIdDownload)
        if downloadTracks != dl { downloadTracks = dl }
        let rec = playlistRepo.tracks(for: PlaylistRepository.listIdDefault)
        if recentTracks != rec { recentTracks = rec }
        let lists = playlistRepo.userPlaylists()
        if userPlaylists != lists { userPlaylists = lists }
        var counts: [String: Int] = [:]
        counts.reserveCapacity(lists.count)
        for pl in lists {
            counts[pl.id] = playlistRepo.trackCount(for: pl.id)
        }
        if userPlaylistCounts != counts { userPlaylistCounts = counts }
        let validIds = Set(lists.map(\.id))
        pendingAutoRefreshPlaylistIds = pendingAutoRefreshPlaylistIds.intersection(validIds)
        autoRefreshFailureBackoffMs = autoRefreshFailureBackoffMs.filter { validIds.contains($0.key) }
        let liked = playlistRepo.favoriteTrackIds()
        if playback.likedIds != liked { playback.likedIds = liked }
        playlistTracksRevision += 1
    }

    func playlistTrackCount(_ listId: String) -> Int {
        userPlaylistCounts[listId] ?? 0
    }

    func tracksForPlaylist(_ listId: String) -> [MusicTrack] {
        _ = playlistTracksRevision
        return playlistRepo?.tracks(for: listId) ?? []
    }

    func toggleFavorite(_ track: MusicTrack) {
        guard let playlistRepo else { return }
        _ = playlistRepo.toggleFavorite(track)
    }

    func createUserPlaylist(name: String, initialTracks: [MusicTrack] = []) {
        guard let playlistRepo else { return }
        let created = playlistRepo.createUserPlaylist(name: name, initialTracks: initialTracks)
        selectedSidebar = .userPlaylist(created.id)
    }

    func renameUserPlaylist(id: String, newName: String) {
        playlistRepo?.renameUserPlaylist(id: id, newName: newName)
    }

    func deleteUserPlaylist(id: String) {
        if selectedSidebar == .userPlaylist(id) {
            selectedSidebar = .favorites
        }
        pendingAutoRefreshPlaylistIds.remove(id)
        autoRefreshFailureBackoffMs.removeValue(forKey: id)
        playlistRepo?.deleteUserPlaylist(id: id)
    }

    func reorderUserPlaylists(orderedIds: [String]) {
        guard orderedIds.count > 1 else { return }
        let byId = Dictionary(uniqueKeysWithValues: userPlaylists.map { ($0.id, $0) })
        var reordered: [UserPlaylistInfo] = []
        var seen = Set<String>()
        for id in orderedIds {
            if let info = byId[id], seen.insert(id).inserted {
                reordered.append(info)
            }
        }
        for info in userPlaylists where seen.insert(info.id).inserted {
            reordered.append(info)
        }
        if reordered.map(\.id) != userPlaylists.map(\.id) {
            userPlaylists = reordered
        }
        playlistRepo?.reorderUserPlaylists(orderedIds: orderedIds)
    }

    func importOnlinePlaylist(
        rawInput: String,
        source: String,
        onSuccess: @escaping @MainActor () -> Void
    ) {
        let clean = rawInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, !isImportingOnlinePlaylist else { return }
        let resolvedSource = BackupCodec.detectSourceFromPlaylistInput(clean, fallbackSource: source)
        guard let sdk = sdkRegistry.get(resolvedSource) ?? sdkRegistry.get("wy"),
              let playlistRepo else {
            onlinePlaylistImportError = String(localized: "playlist.import_url.failed")
            return
        }
        onlinePlaylistImportError = nil
        isImportingOnlinePlaylist = true
        onlineImportTask?.cancel()
        onlineImportTask = Task { [weak self] in
            guard let self else { return }
            do {
                let normalizedId = PlaylistRepository.normalizePlaylistSourceListId(
                    source: resolvedSource,
                    rawInput: clean,
                    miguExtractor: { self.sdkRegistry.extractMiguPlaylistId($0) }
                )
                let fetched = try await PlaylistRepository.fetchOnlinePlaylistFull(
                    fetchPage: { page in try await sdk.getSongListDetail(id: clean, page: page) }
                )
                guard !Task.isCancelled else { return }
                guard !fetched.tracks.isEmpty else {
                    self.isImportingOnlinePlaylist = false
                    self.onlinePlaylistImportError = String(localized: "playlist.import_url.failed")
                    return
                }
                let rawName = fetched.info?.name.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let title = rawName.isEmpty ? normalizedId : rawName
                let created = playlistRepo.createUserPlaylist(
                    name: title,
                    source: resolvedSource,
                    sourceListId: normalizedId,
                    initialTracks: fetched.tracks
                )
                self.isImportingOnlinePlaylist = false
                self.selectedSidebar = .userPlaylist(created.id)
                self.showToast("\(created.name) (\(fetched.tracks.count))")
                onSuccess()
            } catch is CancellationError {
                self.isImportingOnlinePlaylist = false
            } catch {
                guard !Task.isCancelled else { return }
                self.isImportingOnlinePlaylist = false
                self.onlinePlaylistImportError = error.localizedDescription.isEmpty
                    ? String(localized: "playlist.import_url.failed")
                    : error.localizedDescription
            }
        }
    }

    // MARK: - Track Comments (Two-Tier BrowseCacheRepository Cache + SWR)

    var canShowCommentsForCurrentTrack: Bool {
        guard let track = playback.currentTrack else { return false }
        return !track.isLocal && sdkRegistry.get(track.source) != nil
    }

    func toggleComments() {
        withAnimation(.spring(response: 0.28, dampingFraction: 0.90)) {
            if isCommentsPresented {
                isCommentsPresented = false
            } else {
                isQueuePresented = false
                isCommentsPresented = true
            }
        }
        if isCommentsPresented, let track = playback.currentTrack {
            loadComments(for: track, tab: commentsTab, page: 1, force: false)
        }
    }

    func toggleQueue() {
        if !isQueuePresented {
            // Both would cover the card.
            isCommentsPresented = false
            isNowPlayingPresented = false
        }
        isQueuePresented.toggle()
    }

    func selectCommentsTab(_ tab: CommentTabOption) {
        guard commentsTab != tab else { return }
        commentsTab = tab
        if let track = playback.currentTrack {
            loadComments(for: track, tab: tab, page: 1, force: false)
        }
    }

    func refreshComments() {
        guard let track = playback.currentTrack else { return }
        loadComments(for: track, tab: commentsTab, page: 1, force: true)
    }

    func loadMoreComments() {
        guard commentsHasMore, !isLoadingComments, !isLoadingMoreComments,
              let track = playback.currentTrack else { return }
        loadComments(for: track, tab: commentsTab, page: commentsPage + 1, force: false)
    }

    func loadComments(
        for track: MusicTrack,
        tab: CommentTabOption,
        page: Int = 1,
        force: Bool = false
    ) {
        guard !track.isLocal, let sdk = sdkRegistry.get(track.source) else {
            commentsTask?.cancel()
            commentsTrackId = track.id
            comments = []
            commentsTotal = 0
            commentsPage = 1
            commentsHasMore = false
            isLoadingComments = false
            isLoadingMoreComments = false
            commentsError = String(localized: "comments.unsupported")
            return
        }

        let tabKey = tab.rawValue
        let targetTrackId = track.id
        let isFirstPage = (page == 1)

        if isFirstPage {
            commentsTask?.cancel()
            commentsTrackId = targetTrackId
            commentsError = nil
            commentsPage = 1
            commentsHasMore = false
        } else {
            isLoadingMoreComments = true
            commentsError = nil
        }

        var displayedCached = false
        if !force, let mem = browseCache.peekComments(source: track.source, trackId: targetTrackId, tab: tabKey, page: page) {
            applyCommentsPage(mem.data, isFirstPage: isFirstPage)
            displayedCached = !mem.data.comments.isEmpty
            if !mem.isStale {
                isLoadingComments = false
                isLoadingMoreComments = false
                return
            }
        } else if isFirstPage && !force {
            comments = []
            commentsTotal = 0
        }

        if isFirstPage {
            isLoadingComments = !displayedCached
        }

        let cache = self.browseCache
        let queue = self.ioQueue
        let limit = (tab == .hot) ? 25 : 20

        commentsTask = Task { [weak self] in
            guard let self else { return }
            var hasFallbackData = displayedCached
            if !force && !displayedCached {
                let diskLookup = await Self.runOnQueue(queue) {
                    cache.loadCommentsFromDisk(source: track.source, trackId: targetTrackId, tab: tabKey, page: page)
                }
                guard !Task.isCancelled,
                      self.commentsTrackId == targetTrackId,
                      self.commentsTab == tab else { return }
                if let diskLookup {
                    self.applyCommentsPage(diskLookup.data, isFirstPage: isFirstPage)
                    hasFallbackData = !diskLookup.data.comments.isEmpty
                    if !diskLookup.isStale {
                        self.isLoadingComments = false
                        self.isLoadingMoreComments = false
                        return
                    }
                }
            }

            do {
                let res = (tab == .hot)
                    ? try await sdk.getHotComments(track: track, page: page, limit: limit)
                    : try await sdk.getComments(track: track, page: page, limit: limit)
                guard !Task.isCancelled,
                      self.commentsTrackId == targetTrackId,
                      self.commentsTab == tab else { return }
                self.applyCommentsPage(res, isFirstPage: isFirstPage)
                self.isLoadingComments = false
                self.isLoadingMoreComments = false
                if !res.comments.isEmpty {
                    queue.async { cache.saveComments(res, trackId: targetTrackId, tab: tabKey) }
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled,
                      self.commentsTrackId == targetTrackId,
                      self.commentsTab == tab else { return }
                self.isLoadingComments = false
                self.isLoadingMoreComments = false
                if hasFallbackData {
                    self.showToast(error.localizedDescription)
                } else {
                    self.commentsError = error.localizedDescription
                }
            }
        }
    }

    private func applyCommentsPage(_ res: CommentPageResult, isFirstPage: Bool) {
        if isFirstPage {
            var seen = Set<String>()
            let unique = res.comments.filter { seen.insert($0.id).inserted }
            comments = unique
            commentsTotal = res.total
            commentsPage = res.page
            commentsHasMore = res.page < res.maxPage && !unique.isEmpty
        } else {
            var seen = Set(comments.map(\.id))
            let added = res.comments.filter { seen.insert($0.id).inserted }
            comments.append(contentsOf: added)
            if res.total > 0 { commentsTotal = res.total }
            commentsPage = res.page
            commentsHasMore = res.page < res.maxPage && !added.isEmpty
        }
    }

    func addTracks(_ tracks: [MusicTrack], toPlaylist listId: String) {
        guard let playlistRepo else { return }
        let added = playlistRepo.addTracks(tracks, to: listId)
        if added > 0 {
            showToast(String(localized: "toast.added_to_playlist"))
        }
    }

    func removeTrack(_ track: MusicTrack, fromPlaylist listId: String) {
        playlistRepo?.removeTrack(trackId: track.id, from: listId)
    }

    func canRefreshUserPlaylist(_ playlist: UserPlaylistInfo) -> Bool {
        playlist.isRefreshable(supportedOnlineSources: Set(sdkRegistry.orderedSources))
    }

    func refreshUserPlaylist(_ playlist: UserPlaylistInfo) {
        guard refreshingPlaylistId == nil,
              autoRefreshingPlaylistId != playlist.id,
              canRefreshUserPlaylist(playlist),
              let src = playlist.source?.trimmingCharacters(in: .whitespacesAndNewlines),
              let srcListId = playlist.sourceListId?.trimmingCharacters(in: .whitespacesAndNewlines),
              !src.isEmpty,
              !srcListId.isEmpty,
              let playlistRepo else {
            return
        }
        refreshingPlaylistId = playlist.id
        let statsRepo = self.statsRepo
        let sdkRegistry = self.sdkRegistry
        Task { [weak self] in
            guard let self else { return }
            defer { self.refreshingPlaylistId = nil }
            do {
                let freshTracks: [MusicTrack]
                if src == ListeningStatsRepository.sourceStats {
                    freshTracks = statsRepo?.resolveTracksForStatsPlaylist(sourceListId: srcListId) ?? []
                } else {
                    guard let sdk = sdkRegistry.get(src) else {
                        self.showToast(String(format: String(localized: "toast.playlist_refresh_failed"), playlist.name))
                        return
                    }
                    freshTracks = try await PlaylistRepository.fetchOnlinePlaylistTracks(
                        fetchPage: { page in try await sdk.getSongListDetail(id: srcListId, page: page) }
                    )
                }
                guard !freshTracks.isEmpty else {
                    self.showToast(String(format: String(localized: "toast.playlist_refresh_failed"), playlist.name))
                    return
                }
                let existing = playlistRepo.tracks(for: playlist.id)
                let freshIds = Set(freshTracks.map(\.id))
                let hasLocalExtras = existing.contains { !freshIds.contains($0.id) }
                if hasLocalExtras {
                    self.pendingPlaylistRefreshConfirm = PendingPlaylistRefresh(
                        playlist: playlist,
                        freshTracks: freshTracks
                    )
                } else {
                    self.applyRefreshedPlaylist(playlist, freshTracks: freshTracks)
                }
            } catch {
                self.showToast(String(format: String(localized: "toast.playlist_refresh_failed"), playlist.name))
            }
        }
    }

    func confirmPendingPlaylistRefresh() {
        guard let pending = pendingPlaylistRefreshConfirm else { return }
        pendingPlaylistRefreshConfirm = nil
        applyRefreshedPlaylist(pending.playlist, freshTracks: pending.freshTracks)
    }

    func cancelPendingPlaylistRefresh() {
        pendingPlaylistRefreshConfirm = nil
    }

    private func applyRefreshedPlaylist(_ playlist: UserPlaylistInfo, freshTracks: [MusicTrack]) {
        playlistRepo?.updateOnlinePlaylistTracks(id: playlist.id, tracks: freshTracks)
        pendingAutoRefreshPlaylistIds.remove(playlist.id)
        autoRefreshFailureBackoffMs.removeValue(forKey: playlist.id)
        showToast(String(format: String(localized: "toast.playlist_refreshed"), playlist.name, Int64(freshTracks.count)))
    }

    func onSidebarSelectionChanged(_ selection: SidebarSelection?) {
        guard let selection else { return }
        switch selection {
        case .local:
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            guard !localTracks.isEmpty,
                  !isRefreshingLocalTracks,
                  (nowMs - lastLocalAutoScanAtMs) >= PlaylistAutoRefreshPolicy.localScanCooldownMs else {
                return
            }
            refreshLocalTracks(silent: true)
        case .userPlaylist(let listId):
            checkAutoRefreshForUserPlaylist(id: listId)
        default:
            break
        }
    }

    private func enqueueAutoRefreshJobs(_ jobs: [AutoRefreshJob]) {
        var added = false
        for job in jobs {
            if let existingIdx = pendingAutoRefreshJobs.firstIndex(where: { $0.playlistId == job.playlistId }) {
                if !job.enforceTtl && pendingAutoRefreshJobs[existingIdx].enforceTtl {
                    pendingAutoRefreshJobs[existingIdx] = job
                }
            } else {
                pendingAutoRefreshJobs.append(job)
                added = true
            }
        }
        guard added || autoRefreshWorkerTask == nil else { return }
        drainAutoRefreshQueue()
    }

    private func drainAutoRefreshQueue() {
        guard autoRefreshWorkerTask == nil else { return }
        autoRefreshWorkerTask = Task { [weak self] in
            guard let self else { return }
            defer { self.autoRefreshWorkerTask = nil }
            let gapNs = UInt64(PlaylistAutoRefreshPolicy.interPlaylistDelaySec * 1_000_000_000.0)
            while !Task.isCancelled && !self.pendingAutoRefreshJobs.isEmpty {
                let job = self.pendingAutoRefreshJobs.removeFirst()
                guard let pl = self.playlistRepo?.userPlaylists().first(where: { $0.id == job.playlistId }) else {
                    continue
                }
                await self.runSilentRefresh(for: pl, enforceTtl: job.enforceTtl)
                if job.enforceTtl && !self.pendingAutoRefreshJobs.isEmpty && !Task.isCancelled {
                    try? await Task.sleep(nanoseconds: gapNs)
                }
            }
        }
    }

    private func scheduleStartupAutoRefresh() {
        startupAutoRefreshTask?.cancel()
        startupAutoRefreshTask = Task { [weak self] in
            let delayNs = UInt64(PlaylistAutoRefreshPolicy.startupDelaySec * 1_000_000_000.0)
            try? await Task.sleep(nanoseconds: delayNs)
            guard !Task.isCancelled, let self else { return }
            self.enqueueStatsPlaylistsAutoRefresh()
            self.runOnlineAutoRefreshSweep(ignoreCooldown: true)
        }
    }

    private func scheduleStatsPlaylistsAutoRefresh() {
        statsAutoRefreshTask?.cancel()
        statsAutoRefreshTask = Task { [weak self] in
            let delayNs = UInt64(PlaylistAutoRefreshPolicy.statsDebounceSec * 1_000_000_000.0)
            try? await Task.sleep(nanoseconds: delayNs)
            guard !Task.isCancelled, let self else { return }
            self.enqueueStatsPlaylistsAutoRefresh()
        }
    }

    private func enqueueStatsPlaylistsAutoRefresh() {
        guard let playlistRepo else { return }
        let jobs = playlistRepo.userPlaylists()
            .filter {
                $0.source == ListeningStatsRepository.sourceStats &&
                    ListeningStatsRepository.isValidStatsSourceListId($0.sourceListId)
            }
            .map { AutoRefreshJob(playlistId: $0.id, enforceTtl: false) }
        enqueueAutoRefreshJobs(jobs)
    }

    private func triggerAutoRefreshSweepIfNeeded() {
        runOnlineAutoRefreshSweep(ignoreCooldown: false)
    }

    private func runOnlineAutoRefreshSweep(ignoreCooldown: Bool) {
        guard let playlistRepo else { return }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        if !ignoreCooldown && (nowMs - lastAutoSweepAtMs) < PlaylistAutoRefreshPolicy.sweepCooldownMs {
            return
        }
        lastAutoSweepAtMs = nowMs
        let supported = Set(sdkRegistry.orderedSources)
        let due = PlaylistAutoRefreshPolicy.selectDueOnlinePlaylists(
            from: playlistRepo.userPlaylists(),
            supportedOnlineSources: supported,
            nowMs: nowMs,
            lastFailedAtMs: autoRefreshFailureBackoffMs
        )
        guard !due.isEmpty else { return }
        enqueueAutoRefreshJobs(due.map { AutoRefreshJob(playlistId: $0.id, enforceTtl: true) })
    }

    private func checkAutoRefreshForUserPlaylist(id: String) {
        guard let playlistRepo,
              let pl = playlistRepo.userPlaylists().first(where: { $0.id == id }) else {
            return
        }
        let src = pl.source?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let sid = pl.sourceListId?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !src.isEmpty, !sid.isEmpty else { return }

        let isStats = (src == ListeningStatsRepository.sourceStats && ListeningStatsRepository.isValidStatsSourceListId(sid))
        if !isStats {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            let supported = Set(sdkRegistry.orderedSources)
            guard PlaylistAutoRefreshPolicy.isOnlinePlaylistDue(
                pl,
                supportedOnlineSources: supported,
                nowMs: nowMs,
                lastFailedAtMs: autoRefreshFailureBackoffMs
            ) else {
                return
            }
        }

        enqueueAutoRefreshJobs([AutoRefreshJob(playlistId: pl.id, enforceTtl: !isStats)])
    }

    private func runSilentRefresh(for playlist: UserPlaylistInfo, enforceTtl: Bool) async {
        guard let playlistRepo,
              let currentPl = playlistRepo.userPlaylists().first(where: { $0.id == playlist.id }),
              refreshingPlaylistId != currentPl.id else {
            return
        }
        let src = currentPl.source?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let sid = currentPl.sourceListId?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !src.isEmpty, !sid.isEmpty else { return }

        let isStats = (src == ListeningStatsRepository.sourceStats)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        if !isStats && enforceTtl {
            let supported = Set(sdkRegistry.orderedSources)
            guard PlaylistAutoRefreshPolicy.isOnlinePlaylistDue(
                currentPl,
                supportedOnlineSources: supported,
                nowMs: nowMs,
                lastFailedAtMs: autoRefreshFailureBackoffMs
            ) else {
                return
            }
        }

        autoRefreshingPlaylistId = currentPl.id
        defer {
            if autoRefreshingPlaylistId == currentPl.id {
                autoRefreshingPlaylistId = nil
            }
        }

        do {
            let freshTracks: [MusicTrack]
            if isStats {
                freshTracks = statsRepo?.resolveTracksForStatsPlaylist(sourceListId: sid) ?? []
            } else {
                guard let sdk = sdkRegistry.get(src) else { return }
                freshTracks = try await PlaylistRepository.fetchOnlinePlaylistTracks(
                    fetchPage: { page in try await sdk.getSongListDetail(id: sid, page: page) }
                )
            }
            let finishedAtMs = Int64(Date().timeIntervalSince1970 * 1000)
            guard !freshTracks.isEmpty else {
                if !isStats {
                    autoRefreshFailureBackoffMs[currentPl.id] = finishedAtMs
                }
                return
            }
            guard playlistRepo.userPlaylists().contains(where: { $0.id == currentPl.id }) else {
                return
            }

            let existing = playlistRepo.tracks(for: currentPl.id)
            switch PlaylistAutoRefreshPolicy.evaluateRefreshDiff(existing: existing, fresh: freshTracks) {
            case .noChange:
                playlistRepo.touchPlaylistUpdateTime(id: currentPl.id, updatedTimeMs: finishedAtMs)
                pendingAutoRefreshPlaylistIds.remove(currentPl.id)
                autoRefreshFailureBackoffMs.removeValue(forKey: currentPl.id)
            case .applySilently:
                playlistRepo.updateOnlinePlaylistTracks(id: currentPl.id, tracks: freshTracks, updatedTimeMs: finishedAtMs)
                pendingAutoRefreshPlaylistIds.remove(currentPl.id)
                autoRefreshFailureBackoffMs.removeValue(forKey: currentPl.id)
            case .needsConfirm:
                playlistRepo.touchPlaylistUpdateTime(id: currentPl.id, updatedTimeMs: finishedAtMs)
                autoRefreshFailureBackoffMs.removeValue(forKey: currentPl.id)
                pendingAutoRefreshPlaylistIds.insert(currentPl.id)
            }
        } catch {
            if !isStats {
                autoRefreshFailureBackoffMs[currentPl.id] = Int64(Date().timeIntervalSince1970 * 1000)
            }
        }
    }

    func refreshLocalTracks(silent: Bool = false) {
        guard !isRefreshingLocalTracks, let playlistRepo else { return }
        isRefreshingLocalTracks = true
        lastLocalAutoScanAtMs = Int64(Date().timeIntervalSince1970 * 1000)
        let foldersSnapshot = managedLocalFolders
        Task { [weak self] in
            guard let self else { return }
            defer { self.isRefreshingLocalTracks = false }
            let existing = playlistRepo.tracks(for: PlaylistRepository.listIdLocal)
            let (missingIds, existingDirs) = await Task.detached(priority: .utility) { () -> (Set<String>, [URL]) in
                let missing = Set(LocalAudioScanner.findMissingLocalTrackIds(in: existing))
                let fm = FileManager.default
                let validDirs = foldersSnapshot.compactMap { path -> URL? in
                    var isDir: ObjCBool = false
                    guard fm.fileExists(atPath: path, isDirectory: &isDir), isDir.boolValue else { return nil }
                    return URL(fileURLWithPath: path)
                }
                return (missing, LocalAudioScanner.deduplicateDirectories(validDirs))
            }.value
            let removed = missingIds.isEmpty ? 0 : playlistRepo.removeTracks(trackIds: missingIds, from: PlaylistRepository.listIdLocal)
            let added: Int
            if !existingDirs.isEmpty {
                let scanned = await LocalAudioScanner.scan(urls: existingDirs)
                added = scanned.isEmpty ? 0 : playlistRepo.addTracks(scanned, to: PlaylistRepository.listIdLocal, prepend: true)
            } else {
                added = 0
            }
            guard !silent else { return }
            if added > 0 || removed > 0 {
                self.showToast(String(format: String(localized: "toast.local_refreshed"), Int64(added), Int64(removed)))
            } else {
                self.showToast(String(localized: "toast.local_up_to_date"))
            }
        }
    }

    func collectActiveSongList() {
        guard let detail = activeSongListDetail else { return }
        collectSongListDetail(detail, listId: activeSongListId)
    }

    func collectSearchSongList() {
        guard let detail = searchActiveSongListDetail else { return }
        collectSongListDetail(detail, listId: searchActiveSongListId)
    }

    private func collectSongListDetail(_ detail: SongListDetailResult, listId: String?) {
        guard let playlistRepo else { return }
        let initialTracks = detail.list
        let created = playlistRepo.createUserPlaylist(
            name: detail.info.name,
            source: detail.source,
            sourceListId: listId,
            initialTracks: initialTracks
        )
        showToast(String(format: String(localized: "toast.playlist_collected"), created.name))

        if let listId,
           !listId.isEmpty,
           detail.total > initialTracks.count,
           let sdk = sdkRegistry.get(detail.source) {
            Task { [weak self] in
                guard let self else { return }
                let fullTracks = try? await PlaylistRepository.fetchOnlinePlaylistTracks(
                    fetchPage: { page in try await sdk.getSongListDetail(id: listId, page: page) }
                )
                guard let fullTracks,
                      fullTracks.count > initialTracks.count,
                      let repo = self.playlistRepo,
                      repo.userPlaylists().contains(where: { $0.id == created.id }) else {
                    return
                }
                repo.addTracks(fullTracks, to: created.id, prepend: false)
            }
        }
    }

    // MARK: - Search, Hot Search, Suggestions & Cross-Source Matching

    func loadHotSearch(force: Bool = false) {
        let targetSource = searchSource == .all ? "wy" : searchSource.rawValue
        hotSearchTask?.cancel()

        var displayedCached = false
        if !force, let mem = browseCache.peekHotSearch(source: targetSource) {
            hotSearchWords = mem.data
            displayedCached = !mem.data.isEmpty
            if !mem.isStale {
                isLoadingHotSearch = false
                return
            }
        }

        isLoadingHotSearch = !displayedCached
        let cache = self.browseCache
        let queue = self.ioQueue
        hotSearchTask = Task { [weak self] in
            guard let self else { return }
            if !force && !displayedCached {
                let diskLookup = await Self.runOnQueue(queue) {
                    cache.loadHotSearchFromDisk(source: targetSource)
                }
                guard !Task.isCancelled else { return }
                if let diskLookup {
                    self.hotSearchWords = diskLookup.data
                    self.isLoadingHotSearch = false
                    if !diskLookup.isStale {
                        return
                    }
                }
            }
            do {
                guard let sdk = self.sdkRegistry.get(targetSource) else {
                    self.isLoadingHotSearch = false
                    return
                }
                let rawWords = try await sdk.getHotSearch()
                guard !Task.isCancelled else { return }
                var seen = Set<String>()
                let words = rawWords
                    .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                    .filter { !$0.isEmpty && seen.insert($0.lowercased()).inserted }
                self.isLoadingHotSearch = false
                if !words.isEmpty {
                    self.hotSearchWords = words
                    queue.async { cache.saveHotSearch(source: targetSource, words: words) }
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self.isLoadingHotSearch = false
            }
        }
    }

    func onSearchKeywordChanged(_ next: String) {
        let clean = next.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.isEmpty {
            searchTipTask?.cancel()
            searchTask?.cancel()
            searchLoadMoreTask?.cancel()
            closeSearchSongListDetail()
            isSearching = false
            isLoadingMoreSearchSongLists = false
            searchTips = []
            showSearchTips = false
            searchSubmittedKeyword = ""
            searchResults = []
            searchSongListResults = []
            searchSongListPage = 1
            searchSongListHasMore = false
            searchError = nil
            return
        }

        // If the user just submitted this exact keyword, don't re-open the dropdown immediately.
        if clean == searchSubmittedKeyword {
            showSearchTips = false
            return
        }

        let cacheKey = clean.lowercased()
        if let cached = searchTipCache[cacheKey], !cached.isEmpty {
            searchTips = cached
            showSearchTips = true
            return
        }

        searchTipTask?.cancel()
        searchTipTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(240))
            guard let self, !Task.isCancelled else { return }
            let fetched: [String]
            do {
                let raw = try await self.sdkRegistry.getSearchTips(keyword: clean)
                var seen = Set<String>()
                fetched = raw
                    .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                    .filter { !$0.isEmpty && seen.insert($0.lowercased()).inserted }
            } catch {
                fetched = []
            }
            guard !Task.isCancelled else { return }
            guard self.searchKeyword.trimmingCharacters(in: .whitespacesAndNewlines) == clean,
                  self.searchSubmittedKeyword != clean else {
                return
            }
            if !fetched.isEmpty {
                self.putSearchTipCache(key: cacheKey, tips: fetched)
            }
            self.searchTips = fetched
            self.showSearchTips = !fetched.isEmpty
        }
    }

    func onSearchFieldFocused() {
        let clean = searchKeyword.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, clean != searchSubmittedKeyword else { return }
        if !searchTips.isEmpty {
            showSearchTips = true
        } else {
            onSearchKeywordChanged(clean)
        }
    }

    func dismissSearchTips() {
        showSearchTips = false
    }

    func selectSearchKeyword(_ word: String) {
        let clean = word.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return }
        searchTipTask?.cancel()
        showSearchTips = false
        searchKeyword = clean
        performSearch()
    }

    func clearSearchHistory() {
        searchHistory = []
        let cache = self.browseCache
        ioQueue.async {
            cache.clearSearchHistory()
        }
    }

    private func putSearchTipCache(key: String, tips: [String]) {
        searchTipCache[key] = tips
        searchTipCacheOrder.removeAll(where: { $0 == key })
        searchTipCacheOrder.append(key)
        if searchTipCacheOrder.count > 40 {
            let evicted = searchTipCacheOrder.removeFirst()
            searchTipCache.removeValue(forKey: evicted)
        }
    }

    func performSearch(force: Bool = false) {
        let keyword = searchKeyword.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !keyword.isEmpty else { return }
        searchTipTask?.cancel()
        showSearchTips = false
        searchSubmittedKeyword = keyword
        searchTask?.cancel()
        searchLoadMoreTask?.cancel()
        closeSearchSongListDetail()
        isLoadingMoreSearchSongLists = false
        searchError = nil
        let source = searchSource
        let mode = searchMode
        var settingsChanged = false
        if settings.searchSource != source.rawValue {
            settings.searchSource = source.rawValue
            settingsChanged = true
        }
        if settings.searchMode != mode.rawValue {
            settings.searchMode = mode.rawValue
            settingsChanged = true
        }
        if settingsChanged {
            persistSettings()
        }

        // Update search history immediately in memory and persist asynchronously
        var updatedHistory = searchHistory.filter { $0.caseInsensitiveCompare(keyword) != .orderedSame }
        updatedHistory.insert(keyword, at: 0)
        if updatedHistory.count > 20 {
            updatedHistory = Array(updatedHistory.prefix(20))
        }
        searchHistory = updatedHistory
        let cache = self.browseCache
        ioQueue.async {
            _ = cache.recordSearchHistory(keyword)
        }

        if mode == .songlist {
            var hadCachedResults = false
            if !force, let cached = browseCache.peekSearchSongLists(sourceFilter: source.rawValue, keyword: keyword) {
                searchSongListResults = cached.data.list
                searchSongListPage = 1
                searchSongListHasMore = cached.data.hasMore
                hadCachedResults = !cached.data.list.isEmpty
                if !cached.isStale {
                    isSearching = false
                    return
                }
            } else {
                searchSongListResults = []
                searchSongListPage = 1
                searchSongListHasMore = false
            }
            isSearching = true

            searchTask = Task { [weak self] in
                guard let self else { return }
                do {
                    let list: [SongListItem]
                    let hasMore: Bool
                    if source == .all {
                        let aggregated = await self.sdkRegistry.searchSongListsAggregated(
                            keyword: keyword,
                            page: 1,
                            limit: 15
                        )
                        list = aggregated.list
                        hasMore = aggregated.hasMore
                    } else if let sdk = self.sdkRegistry.get(source.rawValue) {
                        let pageResult = try await sdk.searchSongLists(
                            keyword: keyword,
                            page: 1,
                            limit: 20
                        )
                        list = MusicSdkRegistry.mergeUniqueSongLists(existing: [], incoming: pageResult.list).merged
                        hasMore = !pageResult.list.isEmpty && pageResult.limit > 0 && pageResult.limit < pageResult.total
                    } else {
                        list = []
                        hasMore = false
                    }
                    guard !Task.isCancelled else { return }
                    self.searchSongListResults = list
                    self.searchSongListPage = 1
                    self.searchSongListHasMore = hasMore
                    self.isSearching = false
                    if list.isEmpty {
                        self.searchError = String(localized: "search.songlist.empty")
                    } else {
                        self.browseCache.saveSearchSongLists(
                            sourceFilter: source.rawValue,
                            keyword: keyword,
                            list: list,
                            hasMore: hasMore
                        )
                    }
                } catch is CancellationError {
                    return
                } catch {
                    guard !Task.isCancelled else { return }
                    self.isSearching = false
                    if hadCachedResults {
                        self.showToast(error.localizedDescription)
                    } else {
                        self.searchError = error.localizedDescription
                    }
                }
            }
            return
        }

        var hadCachedResults = false
        if !force, let cached = browseCache.peekSearch(sourceFilter: source.rawValue, keyword: keyword) {
            searchResults = cached.data
            hadCachedResults = !cached.data.isEmpty
            if !cached.isStale {
                isSearching = false
                return
            }
        }
        isSearching = true

        searchTask = Task { [weak self] in
            guard let self else { return }
            do {
                let tracks: [MusicTrack]
                if source == .all {
                    tracks = try await self.sdkRegistry.searchAggregated(
                        keyword: keyword,
                        page: 1,
                        limit: 20
                    ).list
                } else if let sdk = self.sdkRegistry.get(source.rawValue) {
                    tracks = try await sdk.searchMusic(
                        keyword: keyword,
                        page: 1,
                        limit: 30
                    ).list
                } else {
                    tracks = []
                }
                guard !Task.isCancelled else { return }
                self.searchResults = tracks
                self.isSearching = false
                if tracks.isEmpty {
                    self.searchError = String(localized: "search.empty")
                } else {
                    self.browseCache.saveSearch(sourceFilter: source.rawValue, keyword: keyword, tracks: tracks)
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self.isSearching = false
                if hadCachedResults {
                    self.showToast(error.localizedDescription)
                } else {
                    self.searchError = error.localizedDescription
                }
            }
        }
    }

    func loadMoreSearchSongLists() {
        let keyword = searchSubmittedKeyword.trimmingCharacters(in: .whitespacesAndNewlines)
        guard searchMode == .songlist,
              !keyword.isEmpty,
              !isSearching,
              !isLoadingMoreSearchSongLists,
              searchSongListHasMore else {
            return
        }
        let source = searchSource
        let nextPage = searchSongListPage + 1
        isLoadingMoreSearchSongLists = true
        searchLoadMoreTask?.cancel()
        searchLoadMoreTask = Task { [weak self] in
            guard let self else { return }
            do {
                let incoming: [SongListItem]
                let pageHasMore: Bool
                if source == .all {
                    let aggregated = await self.sdkRegistry.searchSongListsAggregated(
                        keyword: keyword,
                        page: nextPage,
                        limit: 15
                    )
                    incoming = aggregated.list
                    pageHasMore = aggregated.hasMore
                } else if let sdk = self.sdkRegistry.get(source.rawValue) {
                    let pageResult = try await sdk.searchSongLists(
                        keyword: keyword,
                        page: nextPage,
                        limit: 20
                    )
                    incoming = pageResult.list
                    pageHasMore = !pageResult.list.isEmpty && nextPage * max(1, pageResult.limit) < pageResult.total
                } else {
                    incoming = []
                    pageHasMore = false
                }
                guard !Task.isCancelled else { return }
                guard self.searchMode == .songlist,
                      self.searchSource == source,
                      self.searchSubmittedKeyword == keyword else {
                    self.isLoadingMoreSearchSongLists = false
                    return
                }
                let merged = MusicSdkRegistry.mergeUniqueSongLists(
                    existing: self.searchSongListResults,
                    incoming: incoming
                )
                self.searchSongListResults = merged.merged
                self.searchSongListPage = nextPage
                self.searchSongListHasMore = pageHasMore && merged.addedCount > 0
                self.isLoadingMoreSearchSongLists = false
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self.isLoadingMoreSearchSongLists = false
                self.showToast(error.localizedDescription)
            }
        }
    }

    func openSearchSongList(_ item: SongListItem, force: Bool = false) {
        searchSongListDetailTask?.cancel()

        var displayedCached = false
        if !force, let mem = browseCache.peekSongListDetail(source: item.source, playlistId: item.id) {
            searchActiveSongListId = item.id
            searchActiveSongListDetail = mem.data
            displayedCached = true
            if !mem.isStale {
                isLoadingSearchSongListDetail = false
                return
            }
        }

        isLoadingSearchSongListDetail = true
        let cache = self.browseCache
        let queue = self.ioQueue
        searchSongListDetailTask = Task { [weak self] in
            guard let self else { return }
            var hasFallbackData = displayedCached
            if !force && !displayedCached {
                let diskLookup = await Self.runOnQueue(queue) {
                    cache.loadSongListDetailFromDisk(source: item.source, playlistId: item.id)
                }
                guard !Task.isCancelled else { return }
                if let diskLookup {
                    self.searchActiveSongListId = item.id
                    self.searchActiveSongListDetail = diskLookup.data
                    hasFallbackData = true
                    if !diskLookup.isStale {
                        self.isLoadingSearchSongListDetail = false
                        return
                    }
                }
            }

            do {
                guard let sdk = self.sdkRegistry.get(item.source) else {
                    self.isLoadingSearchSongListDetail = false
                    return
                }
                let detail = try await sdk.getSongListDetail(id: item.id, page: 1)
                guard !Task.isCancelled else { return }
                self.searchActiveSongListId = item.id
                self.searchActiveSongListDetail = detail
                self.isLoadingSearchSongListDetail = false
                queue.async { cache.saveSongListDetail(detail, playlistId: item.id) }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self.isLoadingSearchSongListDetail = false
                if !hasFallbackData {
                    self.showToast(error.localizedDescription)
                }
            }
        }
    }

    func refreshSearchSongListDetail() {
        guard let listId = searchActiveSongListId, let detail = searchActiveSongListDetail else { return }
        let stub = SongListItem(
            id: listId,
            name: detail.info.name,
            author: detail.info.author,
            img: detail.info.img,
            playCount: detail.info.playCount,
            source: detail.source
        )
        openSearchSongList(stub, force: true)
    }

    func closeSearchSongListDetail() {
        searchSongListDetailTask?.cancel()
        searchActiveSongListId = nil
        searchActiveSongListDetail = nil
        isLoadingSearchSongListDetail = false
    }

    func switchTrackSource(_ track: MusicTrack) {
        switchSourceTask?.cancel()
        showToast(String(localized: "toast.switching_source"))
        let requestEpoch = playRequestEpoch
        switchSourceTask = Task { [weak self] in
            guard let self else { return }
            let candidates = await self.sdkRegistry.findOtherSources(for: track)
            guard !Task.isCancelled, self.playRequestEpoch == requestEpoch else { return }
            guard let best = candidates.first else {
                self.showToast(String(localized: "toast.no_alt_source"))
                return
            }
            self.showToast("\(best.source.uppercased()): \(best.name)")
            self.playTrack(best)
        }
    }

    // MARK: - SongLists Square (Tags + Two-Tier Memory + SQLite Cache + SWR)

    func loadSongListTags(for src: PlatformSource, force: Bool = false) {
        songListTagsTask?.cancel()

        var displayedCached = false
        if !force, let mem = browseCache.peekSongListTags(source: src.rawValue) {
            songListHotTags = mem.data.hotTags
            songListTagGroups = mem.data.tags
            displayedCached = !mem.data.hotTags.isEmpty || !mem.data.tags.isEmpty
            if !mem.isStale {
                isLoadingSongListTags = false
                return
            }
        } else if !force {
            if songListHotTags.first?.source != src.rawValue {
                songListHotTags = []
                songListTagGroups = []
            }
        }

        isLoadingSongListTags = !displayedCached
        let cache = self.browseCache
        let queue = self.ioQueue
        songListTagsTask = Task { [weak self] in
            guard let self else { return }
            if !force && !displayedCached {
                let diskLookup = await Self.runOnQueue(queue) {
                    cache.loadSongListTagsFromDisk(source: src.rawValue)
                }
                guard !Task.isCancelled, self.songListSource == src else { return }
                if let diskLookup {
                    self.songListHotTags = diskLookup.data.hotTags
                    self.songListTagGroups = diskLookup.data.tags
                    self.isLoadingSongListTags = false
                    if !diskLookup.isStale {
                        return
                    }
                }
            }
            do {
                guard let sdk = self.sdkRegistry.get(src.rawValue) else {
                    self.isLoadingSongListTags = false
                    return
                }
                let result = try await sdk.getSongListTags()
                guard !Task.isCancelled, self.songListSource == src else { return }
                self.songListHotTags = result.hotTags
                self.songListTagGroups = result.tags
                self.isLoadingSongListTags = false
                if !result.hotTags.isEmpty || !result.tags.isEmpty {
                    queue.async { cache.saveSongListTags(source: src.rawValue, result: result) }
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.songListSource == src else { return }
                self.isLoadingSongListTags = false
            }
        }
    }

    func selectSongListTag(_ tagId: String) {
        let src = songListSource
        guard selectedSongListTagId != tagId else { return }
        selectedSongListTagId = tagId
        browseCache.setLastSongListTag(tagId, forSource: src.rawValue)
        if settings.songListTagBySource[src.rawValue] != tagId {
            settings.songListTagBySource[src.rawValue] = tagId
            persistSettings()
        }
        loadSongLists(force: false, closeDetail: false, reloadTags: false)
    }

    func loadSongLists(force: Bool = false, closeDetail: Bool = false, reloadTags: Bool = true) {
        let src = songListSource
        let sourceChanged = settings.songListSource != src.rawValue
        if sourceChanged {
            settings.songListSource = src.rawValue
            persistSettings()
        }
        if sourceChanged || reloadTags {
            let savedTag = settings.songListTagBySource[src.rawValue] ?? browseCache.lastSongListTag(forSource: src.rawValue)
            selectedSongListTagId = savedTag
            browseCache.setLastSongListTag(savedTag, forSource: src.rawValue)
            loadSongListTags(for: src, force: force)
        }
        let activeTagId = selectedSongListTagId

        if closeDetail {
            activeSongListId = nil
            activeSongListDetail = nil
            isLoadingSongListDetail = false
        }
        songListTask?.cancel()
        songListError = nil

        var displayedCached = false
        if !force, let mem = browseCache.peekSongLists(source: src.rawValue, sortId: "hot", tagId: activeTagId, page: 1) {
            songLists = mem.data.list
            songListLoadedContext = mem.data.list.isEmpty ? "" : "\(src.rawValue)|\(activeTagId)"
            displayedCached = !mem.data.list.isEmpty
            if !mem.isStale {
                isLoadingSongLists = false
                return
            }
        } else if !force {
            // Avoid briefly showing another platform's or tag's cards while loading from disk/network.
            songLists = []
            songListLoadedContext = ""
        }

        isLoadingSongLists = true
        let cache = self.browseCache
        let queue = self.ioQueue
        songListTask = Task { [weak self] in
            guard let self else { return }
            var hasFallbackData = displayedCached
            if !force && !displayedCached {
                let diskLookup = await Self.runOnQueue(queue) {
                    cache.loadSongListsFromDisk(source: src.rawValue, sortId: "hot", tagId: activeTagId, page: 1)
                }
                guard !Task.isCancelled, self.songListSource == src, self.selectedSongListTagId == activeTagId else { return }
                if let diskLookup {
                    self.songLists = diskLookup.data.list
                    self.songListLoadedContext = diskLookup.data.list.isEmpty ? "" : "\(src.rawValue)|\(activeTagId)"
                    hasFallbackData = !diskLookup.data.list.isEmpty
                    if !diskLookup.isStale {
                        self.isLoadingSongLists = false
                        return
                    }
                }
            }

            do {
                guard let sdk = self.sdkRegistry.get(src.rawValue) else {
                    self.isLoadingSongLists = false
                    return
                }
                let res = try await sdk.getSongLists(sortId: "hot", tagId: activeTagId, page: 1)
                guard !Task.isCancelled, self.songListSource == src, self.selectedSongListTagId == activeTagId else { return }
                self.songLists = res.list
                self.songListLoadedContext = res.list.isEmpty ? "" : "\(src.rawValue)|\(activeTagId)"
                self.isLoadingSongLists = false
                if res.list.isEmpty {
                    self.songListError = String(localized: "songlists.empty")
                } else {
                    queue.async { cache.saveSongLists(res, sortId: "hot", tagId: activeTagId) }
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.songListSource == src, self.selectedSongListTagId == activeTagId else { return }
                self.isLoadingSongLists = false
                if hasFallbackData {
                    self.showToast(error.localizedDescription)
                } else {
                    self.songListError = error.localizedDescription
                }
            }
        }
    }

    func openSongList(_ item: SongListItem, force: Bool = false) {
        songListDetailTask?.cancel()
        songListError = nil

        var displayedCached = false
        if !force, let mem = browseCache.peekSongListDetail(source: item.source, playlistId: item.id) {
            activeSongListId = item.id
            activeSongListDetail = mem.data
            displayedCached = true
            if !mem.isStale {
                isLoadingSongListDetail = false
                return
            }
        }

        isLoadingSongListDetail = true
        let cache = self.browseCache
        let queue = self.ioQueue
        songListDetailTask = Task { [weak self] in
            guard let self else { return }
            var hasFallbackData = displayedCached
            if !force && !displayedCached {
                let diskLookup = await Self.runOnQueue(queue) {
                    cache.loadSongListDetailFromDisk(source: item.source, playlistId: item.id)
                }
                guard !Task.isCancelled else { return }
                if let diskLookup {
                    self.activeSongListId = item.id
                    self.activeSongListDetail = diskLookup.data
                    hasFallbackData = true
                    if !diskLookup.isStale {
                        self.isLoadingSongListDetail = false
                        return
                    }
                }
            }

            do {
                guard let sdk = self.sdkRegistry.get(item.source) else {
                    self.isLoadingSongListDetail = false
                    return
                }
                let detail = try await sdk.getSongListDetail(id: item.id, page: 1)
                guard !Task.isCancelled else { return }
                self.activeSongListId = item.id
                self.activeSongListDetail = detail
                self.isLoadingSongListDetail = false
                queue.async { cache.saveSongListDetail(detail, playlistId: item.id) }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self.isLoadingSongListDetail = false
                if !hasFallbackData {
                    self.showToast(error.localizedDescription)
                }
            }
        }
    }

    func refreshActiveSongListDetail() {
        guard let listId = activeSongListId, let detail = activeSongListDetail else { return }
        let stub = SongListItem(
            id: listId,
            name: detail.info.name,
            author: detail.info.author,
            img: detail.info.img,
            playCount: detail.info.playCount,
            source: detail.source
        )
        openSongList(stub, force: true)
    }

    func closeSongListDetail() {
        songListDetailTask?.cancel()
        activeSongListId = nil
        activeSongListDetail = nil
        isLoadingSongListDetail = false
    }

    // MARK: - Leaderboards (Two-Tier Memory + SQLite Cache + SWR)

    func loadLeaderboards(force: Bool = false) {
        let src = leaderboardSource
        if settings.leaderboardSource != src.rawValue {
            settings.leaderboardSource = src.rawValue
            persistSettings()
        }
        leaderboardTask?.cancel()
        leaderboardDetailTask?.cancel()
        leaderboardError = nil

        guard let sdk = sdkRegistry.get(src.rawValue) else { return }
        let boards = sdk.getLeaderboards()
        self.leaderboards = boards
        self.isLoadingLeaderboards = false

        let rememberedId = browseCache.lastLeaderboardId(forSource: src.rawValue)
        let targetBoard = rememberedId.flatMap { id in boards.first(where: { $0.id == id }) } ?? boards.first
        if let targetBoard {
            self.selectLeaderboard(targetBoard, force: force)
        } else {
            self.selectedLeaderboardId = nil
            self.leaderboardTracks = []
            self.leaderboardError = String(localized: "leaderboards.empty")
        }
    }

    func selectLeaderboard(_ board: LeaderboardItem, force: Bool = false) {
        selectedLeaderboardId = board.id
        browseCache.setLastLeaderboardId(board.id, forSource: board.source)
        leaderboardDetailTask?.cancel()
        leaderboardError = nil

        var displayedCached = false
        if !force, let mem = browseCache.peekLeaderboardDetail(source: board.source, bangId: board.bangId) {
            leaderboardTracks = mem.data.list
            displayedCached = !mem.data.list.isEmpty
            if !mem.isStale {
                isLoadingLeaderboardTracks = false
                return
            }
        } else if !force {
            leaderboardTracks = []
        }

        isLoadingLeaderboardTracks = true
        let cache = self.browseCache
        let queue = self.ioQueue
        leaderboardDetailTask = Task { [weak self] in
            guard let self else { return }
            var hasFallbackData = displayedCached
            if !force && !displayedCached {
                let diskLookup = await Self.runOnQueue(queue) {
                    cache.loadLeaderboardDetailFromDisk(source: board.source, bangId: board.bangId)
                }
                guard !Task.isCancelled else { return }
                if let diskLookup {
                    self.leaderboardTracks = diskLookup.data.list
                    hasFallbackData = !diskLookup.data.list.isEmpty
                    if !diskLookup.isStale {
                        self.isLoadingLeaderboardTracks = false
                        return
                    }
                }
            }

            do {
                guard let sdk = self.sdkRegistry.get(board.source) else {
                    self.isLoadingLeaderboardTracks = false
                    return
                }
                let detail = try await sdk.getLeaderboardDetail(bangId: board.bangId, page: 1)
                guard !Task.isCancelled else { return }
                self.leaderboardTracks = detail.list
                self.isLoadingLeaderboardTracks = false
                if !detail.list.isEmpty {
                    queue.async { cache.saveLeaderboardDetail(detail, bangId: board.bangId) }
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self.isLoadingLeaderboardTracks = false
                if hasFallbackData {
                    self.showToast(error.localizedDescription)
                } else {
                    self.leaderboardError = error.localizedDescription
                }
            }
        }
    }

    func refreshActiveLeaderboard() {
        if let id = selectedLeaderboardId, let board = leaderboards.first(where: { $0.id == id }) {
            selectLeaderboard(board, force: true)
        } else {
            loadLeaderboards(force: true)
        }
    }

    private static func runOnQueue<T: Sendable>(_ queue: DispatchQueue, _ work: @escaping @Sendable () -> T) async -> T {
        await withCheckedContinuation { cont in
            queue.async {
                cont.resume(returning: work())
            }
        }
    }

    // MARK: - Playback, PlayMode & Next-Track Pre-caching

    func playModeLabel(_ mode: PlayMode) -> String {
        switch mode {
        case .listLoop: return String(localized: "play_mode.list_loop")
        case .random: return String(localized: "play_mode.random")
        case .list: return String(localized: "play_mode.list")
        case .singleLoop: return String(localized: "play_mode.single_loop")
        }
    }

    func cyclePlayMode() {
        setPlayMode(playback.playMode.next, showFeedback: false)
    }

    func setPlayMode(_ mode: PlayMode, showFeedback: Bool = true) {
        playback.playMode = mode
        settings.macPlayMode = mode
        if mode == .random {
            queuePlanner.resetShuffle(for: playback.queue, anchorTrackId: playback.currentTrack?.id)
        }
        persistSettings()
        if showFeedback {
            showToast(playModeLabel(mode))
        }
        if playback.currentTrack != nil {
            scheduleNextTrackPrefetch()
        }
    }

    func playTrack(_ track: MusicTrack, fromList list: [MusicTrack]? = nil, swapDirection: Int = 1) {
        playRequestEpoch &+= 1
        let currentEpoch = playRequestEpoch
        let previousTrackId = playback.currentTrack?.id
        let startPosition: Double
        if previousTrackId == track.id, let pending = pendingRestorePositionSec {
            startPosition = pending
        } else {
            startPosition = 0
            if previousTrackId != track.id {
                pendingRestorePositionSec = nil
            }
        }
        radioTask?.cancel()
        switchSourceTask?.cancel()
        flushPendingListeningStats()
        if let list, !list.isEmpty {
            playback.queue = list
        } else if !playback.queue.contains(where: { $0.id == track.id }) {
            playback.queue.append(track)
        }
        queuePlanner.syncQueue(playback.queue, anchorTrackId: track.id)

        let matchingPrepared: PreparedNextTrack?
        if let prepared = preparedNextTrack,
           prepared.trackId == track.id,
           prepared.preferredQuality == settings.playQuality,
           prepared.apiId == activeApiId {
            matchingPrepared = prepared
        } else {
            matchingPrepared = nil
        }
        cancelNextTrackPrefetch(keepCacheKey: matchingPrepared?.cacheKey)

        playback.trackSwapDirection = swapDirection
        playback.currentTrack = track
        if isCommentsPresented {
            loadComments(for: track, tab: commentsTab, page: 1, force: false)
        }
        playback.errorMessage = nil
        playback.actualQuality = ""
        playback.resolvedSource = track.source
        playback.resolvedApiId = nil
        playback.resolvedApiName = nil
        playback.isLoading = true
        playback.lyrics = .empty
        playback.activeLyricIndex = -1
        playback.isLoadingLyrics = true
        progress.currentSeconds = startPosition
        progress.durationSeconds = startPosition > 0.01 ? max(progress.durationSeconds, track.durationSec) : track.durationSec
        progress.bufferedSeconds = 0.0
        statsTracker.onTrackSessionStarted(trackId: track.id, preserveIfSameTrack: false)
        lastProgressTickWall = nil
        refreshMenuBarTitle()

        audioBackend.updateArtwork(nil)
        loadLyrics(for: track)
        loadCoverPalette(for: track)

        let pRepo = self.playlistRepo
        ioQueue.async {
            pRepo?.recordRecentPlay(track)
        }
        audioBackend.updateMetadata(
            title: track.name,
            artist: track.singer,
            album: track.albumName,
            duration: track.durationSec
        )
        logRepo.log(
            level: .info,
            category: .playback,
            tag: "Player",
            message: "Play request: [\(track.source)] \(track.name) - \(track.singer) (quality=\(settings.playQuality))"
        )
        persistPlaybackRecovery()

        playTask?.cancel()
        playTask = Task { [weak self] in
            guard let self else { return }
            do {
                if track.isLocal, let path = track.localFilePath, !path.isEmpty {
                    let fileURL = URL(fileURLWithPath: path)
                    guard FileManager.default.fileExists(atPath: path) else {
                        throw NSError(domain: "Xmusic", code: 404, userInfo: [NSLocalizedDescriptionKey: String(localized: "error.local_file_missing")])
                    }
                    guard !Task.isCancelled, self.playRequestEpoch == currentEpoch else { return }
                    self.playback.actualQuality = (track.localExt ?? "LOCAL").uppercased()
                    try await self.loadBackendWithOptionalResume(
                        AudioStreamRequest(url: fileURL, isLocalFile: true),
                        startPositionSec: startPosition
                    )
                    guard !Task.isCancelled, self.playRequestEpoch == currentEpoch else { return }
                    self.pendingRestorePositionSec = nil
                    self.scheduleNextTrackPrefetch()
                } else {
                    try await self.resolveAndPlayWithFallback(track: track, prepared: matchingPrepared, startPositionSec: startPosition)
                    guard !Task.isCancelled, self.playRequestEpoch == currentEpoch else { return }
                    self.pendingRestorePositionSec = nil
                    self.refreshAudioCacheStats()
                    self.scheduleNextTrackPrefetch()
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.playRequestEpoch == currentEpoch else { return }
                self.playback.isLoading = false
                self.playback.isPlaying = false
                self.playback.errorMessage = error.localizedDescription
                self.logRepo.log(
                    level: .error,
                    category: .playback,
                    tag: "Player",
                    message: "Playback failed for [\(track.source)] \(track.name): \(error.localizedDescription)"
                )
            }
        }
    }

    private func cancelNextTrackPrefetch(keepCacheKey: String? = nil) {
        prefetchTask?.cancel()
        prefetchTask = nil
        preparedNextTrack = nil
        playback.prefetchedTrackId = nil
        if keepCacheKey == nil {
            let cache = audioBackend.streamCache
            Task { await cache.cancelAllPrefetches() }
        }
    }

    private func scheduleNextTrackPrefetch() {
        cancelNextTrackPrefetch()
        guard settings.cacheMaxSizeMb > 0,
              let currentTrack = playback.currentTrack else {
            return
        }
        guard let nextTrack = queuePlanner.peekNextTrack(
            queue: playback.queue,
            currentTrackId: currentTrack.id,
            mode: playback.playMode,
            fromTrackEnd: true
        ) else {
            return
        }
        // Skip single-loop replay of current track or local files.
        guard nextTrack.id != currentTrack.id, !nextTrack.isLocal else { return }

        let anchorTrackId = currentTrack.id
        let preferredQuality = settings.playQuality
        let apiId = activeApiId

        prefetchTask = Task(priority: .utility) { [weak self] in
            // Polite delay so current track playback start, lyrics, and cover palette get full bandwidth.
            try? await Task.sleep(nanoseconds: 1_800_000_000)
            guard !Task.isCancelled, let self, self.playback.currentTrack?.id == anchorTrackId else { return }

            do {
                let stream = try await self.resolvePlayableStream(
                    track: nextTrack,
                    preferredQuality: preferredQuality,
                    reasonTag: "prefetch"
                )
                let effectiveTrack = stream.effectiveTrack
                let resolved = stream.resolved
                guard !Task.isCancelled,
                      self.playback.currentTrack?.id == anchorTrackId,
                      let url = URL(string: resolved.url) else {
                    return
                }

                let resolvedApiId = resolved.apiId.isEmpty ? apiId : resolved.apiId
                let cacheKey = "\(resolvedApiId)_\(effectiveTrack.id)_\(resolved.actualQuality)"
                self.preparedNextTrack = PreparedNextTrack(
                    trackId: nextTrack.id,
                    effectiveTrack: effectiveTrack,
                    resolved: resolved,
                    preferredQuality: preferredQuality,
                    apiId: resolvedApiId,
                    cacheKey: cacheKey
                )

                let headers = Self.streamHeaders(for: effectiveTrack.source)
                let cachedURL = await self.audioBackend.streamCache.prefetch(
                    url: url,
                    cacheKey: cacheKey,
                    headers: headers
                )

                // Also pre-warm lyrics in memory so track switch shows lyrics in 0ms.
                if self.lyricMemoryCache[nextTrack.id] == nil,
                   let sdk = self.sdkRegistry.get(effectiveTrack.source),
                   let info = try? await sdk.getLyric(track: effectiveTrack) {
                    let parsed = LyricEngine.parse(info)
                    if !parsed.lines.isEmpty {
                        self.storeCachedLyrics(parsed, forTrackId: nextTrack.id)
                    }
                }

                guard !Task.isCancelled, self.playback.currentTrack?.id == anchorTrackId else { return }
                if cachedURL != nil {
                    self.playback.prefetchedTrackId = nextTrack.id
                    self.refreshAudioCacheStats()
                }
            } catch {
                // Best-effort background prefetch: never disturb active playback.
            }
        }
    }

    private func resolvePlayableStream(
        track: MusicTrack,
        preferredQuality: String,
        forceRefresh: Bool = false,
        excludedPairs: Set<ApiPlatformPair> = [],
        reasonTag: String = "play"
    ) async throws -> ResolvedTrackStream {
        try await userApiRepo.resolveMusicUrlWithAutoSwitch(
            track: track,
            preferredQuality: preferredQuality,
            sdkRegistry: sdkRegistry,
            settings: settings,
            forceRefresh: forceRefresh,
            excludedPairs: excludedPairs,
            reasonTag: reasonTag
        )
    }

    private func loadBackendWithOptionalResume(_ request: AudioStreamRequest, startPositionSec: Double) async throws {
        let shouldResume = startPositionSec > 0.01
        var holdingRestoreGuard = false
        if shouldResume {
            activeRestoreLoads += 1
            holdingRestoreGuard = true
        }
        defer {
            if holdingRestoreGuard {
                activeRestoreLoads = max(0, activeRestoreLoads - 1)
            }
        }
        try await audioBackend.load(request, autoPlay: !shouldResume)
        if shouldResume {
            try Task.checkCancellation()
            await audioBackend.seek(to: startPositionSec)
            try Task.checkCancellation()
            if holdingRestoreGuard {
                activeRestoreLoads = max(0, activeRestoreLoads - 1)
                holdingRestoreGuard = false
            }
            let dur = audioBackend.durationSec
            if dur > 0 {
                progress.durationSeconds = dur
                progress.currentSeconds = min(startPositionSec, dur)
            } else {
                progress.currentSeconds = startPositionSec
            }
            progress.bufferedSeconds = audioBackend.bufferedSec
            updateActiveLyricIfNeeded(positionSec: progress.currentSeconds)
            audioBackend.play()
        }
    }

    private func resolveAndPlayWithFallback(track: MusicTrack, prepared: PreparedNextTrack? = nil, startPositionSec: Double = 0) async throws {
        let preferred = self.settings.playQuality
        var lastError: Error?

        // 0. Instant hit from prefetched next-track cache (disk or shared in-flight download)
        if let prepared, let url = URL(string: prepared.resolved.url) {
            do {
                playback.actualQuality = prepared.resolved.actualQuality
                playback.resolvedSource = prepared.effectiveTrack.source
                playback.resolvedApiId = prepared.resolved.apiId.isEmpty ? prepared.apiId : prepared.resolved.apiId
                playback.resolvedApiName = prepared.resolved.apiName.isEmpty ? nil : prepared.resolved.apiName
                let headers = Self.streamHeaders(for: prepared.effectiveTrack.source)
                try await loadBackendWithOptionalResume(
                    AudioStreamRequest(url: url, headers: headers, cacheKey: prepared.cacheKey),
                    startPositionSec: startPositionSec
                )
                let srcDesc = prepared.effectiveTrack.source != track.source
                    ? "\(track.source)->\(prepared.effectiveTrack.source)"
                    : prepared.effectiveTrack.source
                let apiLabel = prepared.resolved.apiName.isEmpty ? prepared.apiId : prepared.resolved.apiName
                logRepo.log(
                    level: .info,
                    category: .playback,
                    tag: "Play",
                    message: "Loaded prefetched [\(srcDesc)] \(track.name) (\(prepared.resolved.actualQuality) via \(apiLabel))"
                )
                return
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                logRepo.log(level: .warn, category: .playback, tag: "Fallback", message: "Prefetched load failed: \(error.localizedDescription)")
                lastError = error
            }
        }

        // Unified auto-switch loop: supports standby scripts, quality-insufficient upgrade,
        // cross-platform fallback, AND playback-time stream load failure failover (up to 3 attempts).
        var excludedPairs: Set<ApiPlatformPair> = []
        for attempt in 0..<3 {
            try Task.checkCancellation()
            let stream: ResolvedTrackStream
            do {
                stream = try await resolvePlayableStream(
                    track: track,
                    preferredQuality: preferred,
                    forceRefresh: attempt > 0,
                    excludedPairs: excludedPairs
                )
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                lastError = error
                break
            }

            try Task.checkCancellation()
            guard let url = URL(string: stream.resolved.url) else {
                let pair = ApiPlatformPair(apiId: stream.apiId, platform: stream.effectiveTrack.source)
                excludedPairs.insert(pair)
                userApiRepo.recordPlaybackError(apiId: stream.apiId, platform: stream.effectiveTrack.source, settings: settings)
                lastError = UserApiError.invalidResolvedURL
                continue
            }

            do {
                playback.actualQuality = stream.resolved.actualQuality
                playback.resolvedSource = stream.effectiveTrack.source
                playback.resolvedApiId = stream.apiId
                playback.resolvedApiName = stream.apiName
                let cacheKey = "\(stream.apiId)_\(stream.effectiveTrack.id)_\(stream.resolved.actualQuality)"
                let headers = Self.streamHeaders(for: stream.effectiveTrack.source)
                try await loadBackendWithOptionalResume(
                    AudioStreamRequest(url: url, headers: headers, cacheKey: cacheKey),
                    startPositionSec: startPositionSec
                )
                logResolvedPlaybackStream(track: track, stream: stream)
                return
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                let pair = ApiPlatformPair(apiId: stream.apiId, platform: stream.effectiveTrack.source)
                excludedPairs.insert(pair)
                userApiRepo.recordPlaybackError(apiId: stream.apiId, platform: stream.effectiveTrack.source, settings: settings)
                logRepo.log(
                    level: .warn,
                    category: .playback,
                    tag: "Fallback",
                    message: "Stream load failed on [\(stream.apiName)/\(stream.effectiveTrack.source)] (attempt \(attempt + 1)): \(error.localizedDescription)"
                )
                lastError = error
                if !settings.autoSwitchApiSource && !settings.autoSwitchPlatform {
                    break
                }
            }
        }

        if let lastError {
            throw lastError
        }
    }

    private func logResolvedPlaybackStream(track: MusicTrack, stream: ResolvedTrackStream) {
        let srcDesc = stream.switchedPlatform
            ? "\(track.source)->\(stream.effectiveTrack.source)"
            : stream.effectiveTrack.source
        let apiPart = stream.apiName.isEmpty ? "" : " via \(stream.apiName)"
        var flags: [String] = []
        if stream.switchedApi { flags.append("api") }
        if stream.switchedPlatform { flags.append("platform") }
        if stream.upgradedQuality { flags.append("quality-upgrade") }
        let flagPart = flags.isEmpty ? "" : " [auto:\(flags.joined(separator: ","))]"
        logRepo.log(
            level: .info,
            category: .playback,
            tag: flags.isEmpty ? "Play" : "AutoSwitch",
            message: "Loaded [\(srcDesc)] \(track.name) (\(stream.resolved.actualQuality)\(apiPart)\(flagPart))"
        )
    }

    private static func streamHeaders(for source: String) -> [String: String] {
        var headers = [
            "User-Agent": "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        ]
        switch source {
        case "wy": headers["Referer"] = "https://music.163.com/"
        case "tx": headers["Referer"] = "https://y.qq.com/"
        case "kw": headers["Referer"] = "https://www.kuwo.cn/"
        case "kg": headers["Referer"] = "https://www.kugou.com/"
        case "mg": headers["Referer"] = "https://music.migu.cn/"
        default: break
        }
        return headers
    }

    private func storeCachedLyrics(_ parsed: ParsedLyrics, forTrackId trackId: String) {
        if lyricMemoryCache.count >= 30, lyricMemoryCache[trackId] == nil, let firstKey = lyricMemoryCache.keys.first {
            lyricMemoryCache.removeValue(forKey: firstKey)
        }
        lyricMemoryCache[trackId] = parsed
    }

    private func loadLyrics(for track: MusicTrack) {
        lyricTask?.cancel()
        let trackId = track.id
        if let cached = lyricMemoryCache[trackId] {
            playback.lyrics = cached
            playback.isLoadingLyrics = false
            playback.activeLyricIndex = LyricEngine.activeLineIndex(
                in: cached,
                positionMs: Int(progress.currentSeconds * 1000.0)
            )
            refreshMenuBarTitle()
            return
        }
        lyricTask = Task { [weak self] in
            guard let self else { return }
            var parsed = ParsedLyrics.empty
            if track.isLocal {
                var localLrc = track.localLyric?.trimmingCharacters(in: .whitespacesAndNewlines)
                if (localLrc?.isEmpty ?? true), let filePath = track.localFilePath, !filePath.isEmpty {
                    let sidecarURL = URL(fileURLWithPath: filePath)
                        .deletingPathExtension()
                        .appendingPathExtension("lrc")
                    if let text = try? String(contentsOf: sidecarURL, encoding: .utf8) {
                        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
                        if !trimmed.isEmpty {
                            localLrc = trimmed
                        }
                    }
                }
                if let localLrc, !localLrc.isEmpty {
                    parsed = LyricEngine.parse(lrcText: localLrc)
                } else {
                    let matches = await self.sdkRegistry.findOtherSources(for: track, limit: 8)
                    for alt in matches {
                        if let sdk = self.sdkRegistry.get(alt.source),
                           let info = try? await sdk.getLyric(track: alt) {
                            let p = LyricEngine.parse(info)
                            if !p.lines.isEmpty {
                                parsed = p
                                break
                            }
                        }
                    }
                }
            } else if let sdk = self.sdkRegistry.get(track.source),
                      let info = try? await sdk.getLyric(track: track) {
                parsed = LyricEngine.parse(info)
            }
            guard !Task.isCancelled, self.playback.currentTrack?.id == trackId else { return }
            if !parsed.lines.isEmpty {
                self.storeCachedLyrics(parsed, forTrackId: trackId)
            }
            self.playback.lyrics = parsed
            self.playback.isLoadingLyrics = false
            self.playback.activeLyricIndex = LyricEngine.activeLineIndex(
                in: parsed,
                positionMs: Int(self.progress.currentSeconds * 1000.0)
            )
            self.refreshMenuBarTitle()
        }
    }

    private func loadCoverPalette(for track: MusicTrack) {
        paletteTask?.cancel()
        let seed = XmusicThemeSeeds.find(id: settings.themeSeedId).color
        guard let img = track.img, !img.isEmpty else {
            dynamicCoverAccent = nil
            playback.fluidColors = .defaultForSeed(seed)
            return
        }
        let trackId = track.id
        let extractColors = settings.dynamicCoverColor
        if !extractColors {
            dynamicCoverAccent = nil
            playback.fluidColors = .defaultForSeed(seed)
        }
        paletteTask = Task { [weak self] in
            let (result, image) = await CoverPaletteExtractor.extractFull(from: img, fallbackSeed: seed)
            guard !Task.isCancelled,
                  let self,
                  self.playback.currentTrack?.id == trackId else { return }
            if let image {
                self.audioBackend.updateArtwork(image)
            }
            if self.settings.dynamicCoverColor {
                self.playback.fluidColors = result.fluidColors
                self.dynamicCoverAccent = result.accentColor
            } else {
                self.dynamicCoverAccent = nil
            }
        }
    }

    // MARK: - Listening Stats Helpers (Android ListeningStatsSheet Parity)

    func statsTopTracks(forArtist artist: String?) -> [StatTrackEntry] {
        guard let statsRepo else { return statsSnapshot.topTracks }
        return statsRepo.topTracksForArtist(artist, limit: 20)
    }

    func resolveRecentTrack(_ entry: RecentPlayEntry) -> MusicTrack? {
        statsRepo?.resolveRecentTrack(entry)
    }

    @discardableResult
    func syncStatsTopPlaylist(artist: String?) -> Int {
        guard let statsRepo, let playlistRepo else { return 0 }
        let trimmedArtist = artist?.trimmingCharacters(in: .whitespacesAndNewlines)
        let isArtistFiltered = !(trimmedArtist?.isEmpty ?? true)
        let sourceListId = isArtistFiltered
            ? "\(ListeningStatsRepository.sourceListIdArtistPrefix)\(trimmedArtist!)"
            : ListeningStatsRepository.sourceListIdTop20
        let playlistName: String = isArtistFiltered
            ? String(format: String(localized: "stats.artist_playlist_name"), trimmedArtist!)
            : String(localized: "stats.smart_playlist_name")
        let tracks = statsRepo.resolveTracksForStatsPlaylist(sourceListId: sourceListId)
        guard !tracks.isEmpty else { return 0 }

        let target = playlistRepo.createUserPlaylist(
            name: playlistName,
            source: ListeningStatsRepository.sourceStats,
            sourceListId: sourceListId
        )
        playlistRepo.updateOnlinePlaylistTracks(id: target.id, tracks: tracks)
        refreshPlaylistSnapshots()
        let msg: String = isArtistFiltered
            ? String(format: String(localized: "stats.artist_synced_toast"), playlistName, tracks.count)
            : String(format: String(localized: "stats.synced_toast"), tracks.count)
        showToast(msg)
        return tracks.count
    }

    private func handleListeningStatsTick() {
        guard playback.isPlaying, let track = playback.currentTrack else {
            lastProgressTickWall = nil
            return
        }
        let now = Date()
        if let prev = lastProgressTickWall {
            let deltaMs = Int64(now.timeIntervalSince(prev) * 1000.0)
            if deltaMs > 0 && deltaMs < 10_000 {
                let tick = statsTracker.onPlaybackTick(trackId: track.id, elapsedMs: deltaMs)
                if tick.justQualified {
                    let secs = tick.secondsToRecord + pendingStatsSeconds
                    pendingStatsSeconds = 0
                    pendingStatsTrack = track
                    let repo = self.statsRepo
                    ioQueue.async {
                        repo?.recordQualifiedPlay(track: track, incrementPlayCount: true, deltaSeconds: secs, now: now)
                    }
                } else if tick.secondsToRecord > 0 {
                    pendingStatsTrack = track
                    pendingStatsSeconds += tick.secondsToRecord
                    if pendingStatsSeconds >= 15 {
                        flushPendingListeningStats(now: now)
                    }
                }
            }
        }
        lastProgressTickWall = now
    }

    private func flushPendingListeningStats(now: Date = Date(), synchronous: Bool = false) {
        guard pendingStatsSeconds > 0, let track = pendingStatsTrack else { return }
        let secs = pendingStatsSeconds
        pendingStatsSeconds = 0
        let repo = self.statsRepo
        if synchronous {
            ioQueue.sync {
                repo?.recordQualifiedPlay(track: track, incrementPlayCount: false, deltaSeconds: secs, now: now)
            }
        } else {
            ioQueue.async {
                repo?.recordQualifiedPlay(track: track, incrementPlayCount: false, deltaSeconds: secs, now: now)
            }
        }
    }

    func togglePlayPause() {
        guard let cur = playback.currentTrack else {
            if let first = playback.queue.first {
                playTrack(first, fromList: playback.queue)
            } else if let first = searchResults.first {
                playTrack(first, fromList: searchResults)
            } else if let first = favoriteTracks.first {
                playTrack(first, fromList: favoriteTracks)
            } else if let first = localTracks.first {
                playTrack(first, fromList: localTracks)
            }
            return
        }
        if playback.isPlaying {
            audioBackend.pause()
        } else if playback.errorMessage != nil || !audioBackend.hasLoadedMedia {
            playTrack(cur)
        } else {
            audioBackend.play()
        }
    }

    private func handleTrackEnded() {
        guard !playback.queue.isEmpty else { return }
        guard let next = queuePlanner.advanceNextTrack(
            queue: playback.queue,
            currentTrackId: playback.currentTrack?.id,
            mode: playback.playMode,
            fromTrackEnd: true
        ) else {
            return
        }
        // In-place fast replay for single-loop AND 1-track listLoop/random queues so the
        // current track restarts from 0s without re-resolving URL or reloading lyrics/cover.
        if let cur = playback.currentTrack, next.id == cur.id, playback.errorMessage == nil {
            playback.activeLyricIndex = -1
            progress.currentSeconds = 0.0
            statsTracker.onTrackSessionStarted(trackId: cur.id, preserveIfSameTrack: false)
            playTask?.cancel()
            playTask = Task { [weak self] in
                guard let self else { return }
                await self.audioBackend.seek(to: 0.0)
                guard !Task.isCancelled, self.playback.currentTrack?.id == cur.id else { return }
                self.audioBackend.play()
            }
            return
        }
        playTrack(next)
    }

    func playNextTrack() {
        guard let next = queuePlanner.advanceNextTrack(
            queue: playback.queue,
            currentTrackId: playback.currentTrack?.id,
            mode: playback.playMode,
            fromTrackEnd: false
        ) else {
            return
        }
        playTrack(next)
    }

    func playPreviousTrack() {
        guard let prev = queuePlanner.previousTrack(
            queue: playback.queue,
            currentTrackId: playback.currentTrack?.id,
            mode: playback.playMode
        ) else {
            return
        }
        playTrack(prev, swapDirection: -1)
    }

    func enqueueNext(_ track: MusicTrack) {
        playback.queue.removeAll { $0.id == track.id }
        if let cur = playback.currentTrack,
           let idx = playback.queue.firstIndex(where: { $0.id == cur.id }) {
            playback.queue.insert(track, at: min(idx + 1, playback.queue.count))
        } else {
            playback.queue.append(track)
        }
        queuePlanner.insertUpNext(track.id, after: playback.currentTrack?.id, in: playback.queue)
        playback.queueInsertCount += 1
        persistPlaybackRecovery()
        if playback.currentTrack != nil {
            scheduleNextTrackPrefetch()
        }
    }

    func seek(to seconds: Double) {
        let dur = max(progress.durationSeconds, playback.currentTrack?.durationSec ?? 0.0)
        let clamped = dur > 0 ? min(max(0.0, seconds), dur) : max(0.0, seconds)
        if !audioBackend.hasLoadedMedia, !playback.isLoading, playback.currentTrack != nil {
            progress.currentSeconds = clamped
            pendingRestorePositionSec = clamped > 0.01 ? clamped : nil
            updateActiveLyricIfNeeded(positionSec: clamped)
            persistPlaybackRecovery()
            return
        }
        Task { [weak self] in
            guard let self else { return }
            await self.audioBackend.seek(to: clamped)
            self.persistPlaybackRecovery()
        }
    }

    func setVolume(_ value: Double) {
        let clamped = min(max(value, 0.0), 1.0)
        playback.volume = clamped
        audioBackend.volume = Float(clamped)
    }

    // MARK: - Custom Source Management

    func importSourceFromURL() {
        let raw = sourceImportURL.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty else { return }
        isImportingSource = true
        sourceImportError = nil
        sourceRefreshMessage = nil
        Task { [weak self] in
            guard let self else { return }
            do {
                let info = try await self.userApiRepo.importFromURL(raw)
                self.isImportingSource = false
                self.sourceImportURL = ""
                self.logRepo.log(level: .info, category: .userApi, tag: "UserApi", message: "Imported custom source from URL: \(info.name) v\(info.version)", alwaysRecord: true)
                self.showToast(String(format: String(localized: "toast.source_imported"), info.name))
            } catch {
                self.isImportingSource = false
                self.sourceImportError = error.localizedDescription
                self.logRepo.log(level: .error, category: .userApi, tag: "UserApi", message: "Failed to import source from URL: \(error.localizedDescription)")
            }
        }
    }

    func refreshSubscribedSources() {
        guard !isRefreshingSources, !isImportingSource else { return }
        isRefreshingSources = true
        sourceRefreshMessage = nil
        sourceRefreshIsError = false
        Task { [weak self] in
            guard let self else { return }
            let result = await self.userApiRepo.refreshAllSubscriptions()
            self.isRefreshingSources = false
            guard result.totalCount > 0 else { return }
            let firstFailure = result.failed.first.map { "\($0.name): \($0.reason)" } ?? ""
            let msg: String
            if !result.failed.isEmpty && result.updatedCount > 0 {
                self.sourceRefreshIsError = true
                msg = String(
                    format: String(localized: "settings.sources.refresh_failed_partial"),
                    result.updatedCount,
                    result.failed.count,
                    firstFailure
                )
            } else if !result.failed.isEmpty {
                self.sourceRefreshIsError = true
                msg = String(
                    format: String(localized: "settings.sources.refresh_failed_only"),
                    firstFailure
                )
            } else if result.updatedCount > 0 && result.upToDateCount > 0 {
                self.sourceRefreshIsError = false
                msg = String(
                    format: String(localized: "settings.sources.refresh_updated_partial"),
                    result.updatedCount,
                    result.upToDateCount
                )
            } else if result.updatedCount > 0 {
                self.sourceRefreshIsError = false
                msg = String(
                    format: String(localized: "settings.sources.refresh_updated_all"),
                    result.updatedCount
                )
            } else {
                self.sourceRefreshIsError = false
                msg = String(localized: "settings.sources.refresh_up_to_date")
            }
            self.sourceRefreshMessage = msg
            self.showToast(msg)
        }
    }

    func importSourceFromFile(_ url: URL) {
        sourceImportError = nil
        do {
            let text = try String(contentsOf: url, encoding: .utf8)
            let info = try userApiRepo.importFromScript(text)
            logRepo.log(level: .info, category: .userApi, tag: "UserApi", message: "Imported custom source from file: \(info.name) v\(info.version)", alwaysRecord: true)
            showToast(String(format: String(localized: "toast.source_imported"), info.name))
        } catch {
            sourceImportError = error.localizedDescription
            logRepo.log(level: .error, category: .userApi, tag: "UserApi", message: "Failed to import source file: \(error.localizedDescription)")
        }
    }

    var orderedUserApis: [UserApiInfo] {
        UserApiAutoSwitchOrchestrator.orderApisByPriority(userApis, priorityIds: settings.apiSourcePriority)
    }

    func activateSource(_ apiId: String) {
        userApiRepo.activateApi(apiId)
    }

    func reorderSources(_ orderedIds: [String]) {
        let valid = Set(userApis.map(\.id))
        var cleaned: [String] = []
        var seen: Set<String> = []
        for id in orderedIds where valid.contains(id) && seen.insert(id).inserted {
            cleaned.append(id)
        }
        for api in userApis where seen.insert(api.id).inserted {
            cleaned.append(api.id)
        }
        settings.apiSourcePriority = cleaned
        persistSettings()
    }

    func setSourceFallbackEnabled(_ apiId: String, enabled: Bool) {
        var disabled = Set(settings.apiSourceDisabledFallbackIds)
        if enabled {
            disabled.remove(apiId)
        } else {
            disabled.insert(apiId)
        }
        settings.apiSourceDisabledFallbackIds = Array(disabled).sorted()
        persistSettings()
    }

    func removeSource(_ apiId: String) {
        settings.apiSourcePriority.removeAll { $0 == apiId }
        settings.apiSourceDisabledFallbackIds.removeAll { $0 == apiId }
        persistSettings()
        userApiRepo.removeApi(apiId)
    }

    // MARK: - Cloud Sync

    func pairSyncServer() {
        guard let syncClient else { return }
        let url = syncServerUrlInput
        let secret = syncSecretInput
        let name = syncDeviceNameInput
        Task { [weak self] in
            do {
                try await syncClient.pair(serverUrl: url, secret: secret, deviceName: name)
                await MainActor.run {
                    self?.syncSecretInput = ""
                    self?.showToast(String(localized: "sync.toast.paired"))
                }
                await self?.refreshSyncDevicesAsync()
            } catch {
                await MainActor.run {
                    self?.showToast(error.localizedDescription)
                }
            }
        }
    }

    func unpairSyncServer() {
        guard let syncClient else { return }
        Task { [weak self] in
            await syncClient.unpair()
            await MainActor.run {
                self?.syncDevices = []
                self?.showToast(String(localized: "sync.toast.unpaired"))
            }
        }
    }

    func syncNow() {
        guard let syncClient else { return }
        Task {
            await syncClient.syncNow()
        }
    }

    func setSyncModule(_ module: SyncModule, enabled: Bool) {
        guard let syncClient else { return }
        Task {
            await syncClient.setModuleEnabled(module, enabled: enabled)
        }
    }

    func refreshSyncDevices() {
        Task { [weak self] in
            await self?.refreshSyncDevicesAsync()
        }
    }

    private func refreshSyncDevicesAsync() async {
        guard let syncClient else { return }
        isLoadingSyncDevices = true
        defer { isLoadingSyncDevices = false }
        if let list = try? await syncClient.listDevices() {
            syncDevices = list
        }
    }

    func revokeSyncDevice(_ deviceId: String) {
        guard let syncClient else { return }
        Task { [weak self] in
            try? await syncClient.revokeDevice(deviceId)
            await self?.refreshSyncDevicesAsync()
        }
    }

    // MARK: - Backup & Drag-and-Drop Import

    func exportAllBackupJSON() -> String? {
        guard let storage, let playlistRepo else { return nil }
        do {
            let json = try BackupCodec.exportAllBackupJSON(
                storage: storage,
                playlists: playlistRepo,
                currentSettings: settings
            )
            logRepo.log(
                level: .info,
                category: .data,
                tag: "Backup",
                message: "Exported full backup JSON (\(json.utf8.count) bytes)",
                alwaysRecord: true
            )
            return json
        } catch {
            logRepo.log(
                level: .error,
                category: .data,
                tag: "Backup",
                message: "Failed to export full backup: \(error.localizedDescription)"
            )
            return nil
        }
    }

    func handleDroppedURLs(_ urls: [URL]) {
        guard !urls.isEmpty else { return }
        var scriptURLs: [URL] = []
        var backupURLs: [URL] = []
        var folderURLs: [URL] = []
        var audioFileURLs: [URL] = []
        let fm = FileManager.default

        for url in urls {
            let ext = url.pathExtension.lowercased()
            var isDir: ObjCBool = false
            fm.fileExists(atPath: url.path, isDirectory: &isDir)
            if isDir.boolValue {
                folderURLs.append(url.standardizedFileURL)
            } else if LocalAudioScanner.isAudioFile(url) {
                audioFileURLs.append(url.standardizedFileURL)
            } else if ext == "js" {
                scriptURLs.append(url)
            } else if ext == "json" || ext == "lxmc" {
                backupURLs.append(url)
            }
        }

        if !folderURLs.isEmpty {
            let combined = (managedLocalFolders.map { URL(fileURLWithPath: $0) }) + folderURLs
            let merged = LocalAudioScanner.deduplicateDirectories(combined).map(\.path)
            if merged != managedLocalFolders {
                managedLocalFolders = merged
                let db = self.storage
                let snapshot = merged
                ioQueue.async {
                    if let db, let data = try? JSONEncoder().encode(snapshot) {
                        try? db.setItem(Self.keyLocalFolders, value: String(decoding: data, as: UTF8.self))
                    }
                }
            }
        }

        let mediaURLs = folderURLs + audioFileURLs

        // 1. Custom JS sources
        for sURL in scriptURLs {
            do {
                let text = try String(contentsOf: sURL, encoding: .utf8)
                let info = try userApiRepo.importFromScript(text)
                logRepo.log(
                    level: .info,
                    category: .userApi,
                    tag: "UserApi",
                    message: "Imported custom source from drop: \(info.name) v\(info.version)",
                    alwaysRecord: true
                )
                showToast(String(format: String(localized: "toast.source_imported"), info.name))
            } catch {
                logRepo.log(
                    level: .error,
                    category: .userApi,
                    tag: "UserApi",
                    message: "Failed to import dropped source (\(sURL.lastPathComponent)): \(error.localizedDescription)"
                )
                showToast(error.localizedDescription)
            }
        }

        // 2. Backups (.json xmusic_all_v1) or single playlists (.lxmc / .json)
        for bURL in backupURLs {
            importBackupOrPlaylist(from: bURL)
        }

        // 3. Local audio files / directories
        if !mediaURLs.isEmpty {
            Task { [weak self] in
                guard let self, let playlistRepo = self.playlistRepo else { return }
                let scanned = await LocalAudioScanner.scan(urls: mediaURLs)
                guard !scanned.isEmpty else { return }
                let added = playlistRepo.addTracks(scanned, to: PlaylistRepository.listIdLocal, prepend: true)
                if added > 0 {
                    self.selectedSidebar = .local
                    self.showToast(String(format: String(localized: "toast.local_imported"), added))
                }
            }
        }
    }

    func importBackupOrPlaylist(from url: URL) {
        guard let storage, let playlistRepo else { return }
        do {
            let data = try Data(contentsOf: url)
            if BackupCodec.isFullBackupData(data) {
                let raw = String(decoding: data, as: UTF8.self)
                let summary = try BackupCodec.restoreAllBackupJSON(
                    raw,
                    storage: storage,
                    playlists: playlistRepo,
                    stats: statsRepo
                ) { [weak self] parsed, _ in
                    self?.settingsBox.set(parsed)
                    self?.applyRemoteSettings(parsed)
                }
                reloadEqProfilesFromStorage()
                tasteStore?.reloadFromStorage()
                if let tasteStore {
                    self.tasteSummary = tasteStore.buildSummary()
                }
                logRepo.log(
                    level: .info,
                    category: .data,
                    tag: "Backup",
                    message: "Restored full backup (playlists=\(summary.restoredPlaylistCount), tracks=\(summary.restoredTrackCount))",
                    alwaysRecord: true
                )
                showToast(String(format: String(localized: "toast.backup_restored"), summary.restoredPlaylistCount, summary.restoredTrackCount))
            } else {
                let (name, tracks) = try BackupCodec.parseSinglePlaylistData(data)
                let created = playlistRepo.createUserPlaylist(name: name, initialTracks: tracks)
                selectedSidebar = .userPlaylist(created.id)
                logRepo.log(
                    level: .info,
                    category: .data,
                    tag: "Backup",
                    message: "Imported playlist '\(created.name)' (\(tracks.count) tracks)",
                    alwaysRecord: true
                )
                showToast(String(format: String(localized: "toast.playlist_imported"), created.name, tracks.count))
            }
        } catch {
            logRepo.log(
                level: .error,
                category: .data,
                tag: "Backup",
                message: "Failed to import backup/playlist (\(url.lastPathComponent)): \(error.localizedDescription)"
            )
            showToast(error.localizedDescription)
        }
    }
}

/// Thread-safe mirror of `AppSettings` so `XmusicSyncClient` actor can read latest settings synchronously.
private final class SettingsMirrorBox: @unchecked Sendable {
    private let lock = NSLock()
    private var value: AppSettings

    init(_ initial: AppSettings) {
        self.value = initial
    }

    func get() -> AppSettings {
        lock.withLock { value }
    }

    func set(_ next: AppSettings) {
        lock.withLock { value = next }
    }
}
