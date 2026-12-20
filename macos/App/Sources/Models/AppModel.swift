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

/// Low-frequency playback state (isolated from frame-by-frame progress ticks).
@Observable
@MainActor
final class PlaybackStateModel {
    var currentTrack: MusicTrack?
    var queue: [MusicTrack] = []
    var isPlaying: Bool = false
    var isLiked: Bool = false
    var volume: Double = 0.8

    func togglePlayPause() {
        guard currentTrack != nil else { return }
        isPlaying.toggle()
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
    var searchQuery: String = ""
    var settings: AppSettings = AppSettings()

    let playback = PlaybackStateModel()
    let progress = PlaybackProgressModel()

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

    func cycleThemeMode() {
        switch settings.themeMode {
        case .system: settings.themeMode = .light
        case .light: settings.themeMode = .dark
        case .dark: settings.themeMode = .system
        }
    }
}
