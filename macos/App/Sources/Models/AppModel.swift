import Foundation
import Observation
import SwiftUI
import XmusicCore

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

enum SearchSourceFilter: String, CaseIterable, Identifiable {
    case all
    case wy
    case tx

    var id: String { rawValue }

    var labelKey: LocalizedStringKey {
        switch self {
        case .all: return "search.source.all"
        case .wy: return "search.source.wy"
        case .tx: return "search.source.tx"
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
    var isPlaying: Bool = false
    var isLoading: Bool = false
    var actualQuality: String = ""
    var errorMessage: String?
    var volume: Double = 0.8

    var isCurrentLiked: Bool {
        guard let id = currentTrack?.id else { return false }
        return likedIds.contains(id)
    }

    func toggleLike(_ trackId: String) {
        if likedIds.contains(trackId) {
            likedIds.remove(trackId)
        } else {
            likedIds.insert(trackId)
        }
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

@Observable
@MainActor
final class AppStateModel {
    var selectedSection: NavigationSection = .search
    var isInspectorPresented: Bool = false
    var isCommandPalettePresented: Bool = false
    var commandQuery: String = ""

    // Search state
    var searchKeyword: String = ""
    var searchSource: SearchSourceFilter = .all
    var searchResults: [MusicTrack] = []
    var isSearching: Bool = false
    var searchError: String?

    // Settings & Custom source state
    var settings: AppSettings = AppSettings()
    var userApis: [UserApiInfo] = []
    var activeApiId: String = ""
    var userApiStatus: UserApiStatus = .idle
    var sourceImportURL: String = ""
    var isImportingSource: Bool = false
    var sourceImportError: String?

    let playback = PlaybackStateModel()
    let progress = PlaybackProgressModel()

    private let storage: XmusicStorageEngine?
    private let wySdk = WyMusicSdk()
    private let txSdk = TxMusicSdk()
    private let userApiRepo: UserApiRepository
    private let audioBackend = AVPlayerBackend()
    private var searchTask: Task<Void, Never>?
    private var playTask: Task<Void, Never>?

    init() {
        let appSupport = FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)
            .first?
            .appendingPathComponent("Xmusic", isDirectory: true)
        let db = appSupport.flatMap { try? XmusicStorageEngine(directoryURL: $0) }
        self.storage = db
        self.userApiRepo = UserApiRepository(storage: db)

        if let rawSettings = try? db?.getItem(SettingsCodec.keySetting) {
            self.settings = SettingsCodec.parseSettingsJSON(rawSettings)
        }

        let snap = userApiRepo.snapshot()
        self.userApis = snap.apis
        self.activeApiId = snap.activeApiId
        self.userApiStatus = snap.status

        userApiRepo.onStateChanged = { [weak self] apis, status, activeId in
            Task { @MainActor in
                guard let self else { return }
                self.userApis = apis
                self.userApiStatus = status
                self.activeApiId = activeId
                self.settings.apiSource = activeId
                self.persistSettings()
            }
        }

        audioBackend.volume = Float(playback.volume)
        audioBackend.softPlayPause = settings.softPlayPause
        audioBackend.onProgressChanged = { [weak self] cur, dur, buf in
            guard let self else { return }
            self.progress.currentSeconds = cur
            if dur > 0 { self.progress.durationSeconds = dur }
            self.progress.bufferedSeconds = buf
        }
        audioBackend.onStateChanged = { [weak self] st in
            guard let self else { return }
            switch st {
            case .playing:
                self.playback.isPlaying = true
                self.playback.isLoading = false
            case .paused, .idle:
                self.playback.isPlaying = false
                self.playback.isLoading = false
            case .buffering:
                self.playback.isLoading = true
            case .ended:
                self.playback.isPlaying = false
                self.playNextTrack()
            case .failed(let msg):
                self.playback.isPlaying = false
                self.playback.isLoading = false
                self.playback.errorMessage = msg
            }
        }
        audioBackend.onRemoteTogglePlayPause = { [weak self] in self?.togglePlayPause() }
        audioBackend.onRemoteNext = { [weak self] in self?.playNextTrack() }
        audioBackend.onRemotePrevious = { [weak self] in self?.playPreviousTrack() }

        // Auto-activate saved or first imported custom source
        if !settings.apiSource.isEmpty && userApis.contains(where: { $0.id == settings.apiSource }) {
            userApiRepo.activateApi(settings.apiSource)
        } else if let first = userApis.first {
            userApiRepo.activateApi(first.id)
        }
    }

    var effectiveAccentColor: Color {
        if settings.macUseSystemAccent {
            return .accentColor
        }
        let seed = XmusicThemeSeeds.find(id: settings.themeSeedId).color
        return Color(red: seed.r, green: seed.g, blue: seed.b)
    }

    var preferredColorScheme: ColorScheme? {
        switch settings.themeMode {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }

    func persistSettings() {
        guard let storage else { return }
        let existing = try? storage.getItem(SettingsCodec.keySetting)
        if let json = try? SettingsCodec.mergeSettingsJSON(existingRawJSON: existing, settings: settings) {
            try? storage.setItem(SettingsCodec.keySetting, value: json)
        }
        audioBackend.softPlayPause = settings.softPlayPause
    }

    func cycleThemeMode() {
        switch settings.themeMode {
        case .system: settings.themeMode = .light
        case .light: settings.themeMode = .dark
        case .dark: settings.themeMode = .system
        }
        persistSettings()
    }

    // MARK: - Search

    func performSearch() {
        let keyword = searchKeyword.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !keyword.isEmpty else { return }
        searchTask?.cancel()
        isSearching = true
        searchError = nil
        let source = searchSource

        searchTask = Task { [weak self] in
            guard let self else { return }
            do {
                let tracks: [MusicTrack]
                switch source {
                case .wy:
                    tracks = try await self.wySdk.searchMusic(keyword: keyword, page: 1, limit: 30).list
                case .tx:
                    tracks = try await self.txSdk.searchMusic(keyword: keyword, page: 1, limit: 30).list
                case .all:
                    async let wyRes = try? self.wySdk.searchMusic(keyword: keyword, page: 1, limit: 20).list
                    async let txRes = try? self.txSdk.searchMusic(keyword: keyword, page: 1, limit: 20).list
                    let (w, t) = await (wyRes ?? [], txRes ?? [])
                    var interleaved: [MusicTrack] = []
                    for i in 0..<max(w.count, t.count) {
                        if i < w.count { interleaved.append(w[i]) }
                        if i < t.count { interleaved.append(t[i]) }
                    }
                    tracks = interleaved
                }
                guard !Task.isCancelled else { return }
                self.searchResults = tracks
                self.isSearching = false
                if tracks.isEmpty {
                    self.searchError = String(localized: "search.empty")
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self.isSearching = false
                self.searchError = error.localizedDescription
            }
        }
    }

    // MARK: - Playback

    func playTrack(_ track: MusicTrack, fromList list: [MusicTrack]? = nil) {
        if let list, !list.isEmpty {
            playback.queue = list
        } else if !playback.queue.contains(where: { $0.id == track.id }) {
            playback.queue.append(track)
        }
        playback.currentTrack = track
        playback.errorMessage = nil
        playback.isLoading = true
        progress.currentSeconds = 0.0
        progress.durationSeconds = track.durationSec
        progress.bufferedSeconds = 0.0
        audioBackend.updateMetadata(
            title: track.name,
            artist: track.singer,
            album: track.albumName,
            duration: track.durationSec
        )

        playTask?.cancel()
        playTask = Task { [weak self] in
            guard let self else { return }
            do {
                let resolved = try await self.userApiRepo.resolveMusicUrl(
                    track: track,
                    preferredQuality: self.settings.playQuality
                )
                guard !Task.isCancelled, let url = URL(string: resolved.url) else { return }
                self.playback.actualQuality = resolved.actualQuality
                try await self.audioBackend.load(AudioStreamRequest(url: url), autoPlay: true)
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self.playback.isLoading = false
                self.playback.isPlaying = false
                self.playback.errorMessage = error.localizedDescription
            }
        }
    }

    func togglePlayPause() {
        if playback.currentTrack == nil {
            if let first = playback.queue.first ?? searchResults.first {
                playTrack(first, fromList: searchResults.isEmpty ? nil : searchResults)
            }
            return
        }
        if playback.isPlaying {
            audioBackend.pause()
        } else {
            audioBackend.play()
        }
    }

    func playNextTrack() {
        guard !playback.queue.isEmpty else { return }
        if let cur = playback.currentTrack,
           let idx = playback.queue.firstIndex(where: { $0.id == cur.id }) {
            let nextIdx = (idx + 1) % playback.queue.count
            playTrack(playback.queue[nextIdx])
        } else {
            playTrack(playback.queue[0])
        }
    }

    func playPreviousTrack() {
        guard !playback.queue.isEmpty else { return }
        if let cur = playback.currentTrack,
           let idx = playback.queue.firstIndex(where: { $0.id == cur.id }) {
            let prevIdx = (idx - 1 + playback.queue.count) % playback.queue.count
            playTrack(playback.queue[prevIdx])
        } else {
            playTrack(playback.queue[0])
        }
    }

    func enqueueNext(_ track: MusicTrack) {
        playback.queue.removeAll { $0.id == track.id }
        if let cur = playback.currentTrack,
           let idx = playback.queue.firstIndex(where: { $0.id == cur.id }) {
            playback.queue.insert(track, at: min(idx + 1, playback.queue.count))
        } else {
            playback.queue.append(track)
        }
    }

    func seek(to seconds: Double) {
        Task { [weak self] in
            await self?.audioBackend.seek(to: seconds)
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
        Task { [weak self] in
            guard let self else { return }
            do {
                _ = try await self.userApiRepo.importFromURL(raw)
                self.isImportingSource = false
                self.sourceImportURL = ""
            } catch {
                self.isImportingSource = false
                self.sourceImportError = error.localizedDescription
            }
        }
    }

    func activateSource(_ apiId: String) {
        userApiRepo.activateApi(apiId)
    }

    func removeSource(_ apiId: String) {
        userApiRepo.removeApi(apiId)
    }
}
