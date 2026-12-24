import AppKit
import SwiftUI

extension Notification.Name {
    static let xmusicFocusSearch = Notification.Name("com.startips.xmusic.focusSearch")
}

final class AppDelegate: NSObject, NSApplicationDelegate {
    var hideToMenuBarOnClose: () -> Bool = { true }
    var onSpaceKeyPressed: (() -> Void)?
    var onSeekRelative: ((Double) -> Void)?
    var onDidBecomeActive: (() -> Void)?
    var onWillTerminateApp: (() -> Void)?
    private var keyMonitor: Any?

    func applicationDidFinishLaunching(_ notification: Notification) {
        keyMonitor = NSEvent.addLocalMonitorForEvents(matching: .keyDown) { [weak self] event in
            // Never intercept keys while user is editing text.
            guard !(NSApp.keyWindow?.firstResponder is NSText) else {
                return event
            }
            let mods = event.modifierFlags.intersection([.command, .option, .control, .shift])
            // Bare Space -> Play / Pause
            if event.keyCode == 49 && mods.isEmpty {
                self?.onSpaceKeyPressed?()
                return nil
            }
            // Option + Left/Right -> Seek -5s / +5s (per DESIGN.md)
            if mods == [.option] {
                if event.keyCode == 123 {
                    self?.onSeekRelative?(-5.0)
                    return nil
                } else if event.keyCode == 124 {
                    self?.onSeekRelative?(5.0)
                    return nil
                }
            }
            return event
        }
    }

    func applicationDidBecomeActive(_ notification: Notification) {
        onDidBecomeActive?()
    }

    func applicationWillTerminate(_ notification: Notification) {
        onWillTerminateApp?()
        if let keyMonitor {
            NSEvent.removeMonitor(keyMonitor)
            self.keyMonitor = nil
        }
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        !hideToMenuBarOnClose()
    }

    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        if !flag {
            showMainWindow()
        }
        return true
    }

    func showMainWindow() {
        NSApp.activate(ignoringOtherApps: true)
        for window in NSApp.windows where window.canBecomeMain {
            window.makeKeyAndOrderFront(nil)
            break
        }
    }
}

@main
struct XmusicMacApp: App {
    @NSApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @State private var appModel = AppStateModel()

    init() {}

    var body: some Scene {
        Window("Xmusic", id: "main") {
            MainWindowView()
                .environment(appModel)
                .preferredColorScheme(appModel.preferredColorScheme)
                .frame(minWidth: 880, minHeight: 580)
                .onAppear {
                    let model = appModel
                    let delegate = appDelegate
                    appDelegate.hideToMenuBarOnClose = { [weak model] in
                        model?.settings.macHideToMenuBarOnClose ?? true
                    }
                    appDelegate.onSpaceKeyPressed = { [weak model] in
                        Task { @MainActor in
                            model?.togglePlayPause()
                        }
                    }
                    appDelegate.onSeekRelative = { [weak model] delta in
                        Task { @MainActor in
                            model?.seekBy(deltaSeconds: delta)
                        }
                    }
                    appDelegate.onDidBecomeActive = { [weak model] in
                        Task { @MainActor in
                            model?.onAppDidBecomeActive()
                        }
                    }
                    appDelegate.onWillTerminateApp = { [weak model] in
                        Task { @MainActor in
                            model?.onAppWillTerminate()
                        }
                    }
                    model.attachDesktopSurfaces {
                        delegate.showMainWindow()
                    }
                }
        }
        .windowStyle(.hiddenTitleBar)
        .defaultSize(width: 1200, height: 780)
        .commands {
            CommandGroup(after: .newItem) {
                Button("command.palette.open") {
                    appModel.isCommandPalettePresented.toggle()
                }
                .keyboardShortcut("k", modifiers: .command)

                Button("nav.search") {
                    NotificationCenter.default.post(name: .xmusicFocusSearch, object: nil)
                }
                .keyboardShortcut("f", modifiers: .command)
            }
            CommandMenu("menu.playback") {
                Button("dock.play_pause") {
                    appModel.togglePlayPause()
                }

                Button("dock.previous") {
                    appModel.playPreviousTrack()
                }
                .keyboardShortcut(.leftArrow, modifiers: .command)

                Button("dock.next") {
                    appModel.playNextTrack()
                }
                .keyboardShortcut(.rightArrow, modifiers: .command)

                Button("play_mode.cycle") {
                    appModel.cyclePlayMode()
                }
                .keyboardShortcut("p", modifiers: [.shift, .command])

                Divider()

                Button("menu.volume_up") {
                    appModel.adjustVolume(delta: 0.05)
                }
                .keyboardShortcut(.upArrow, modifiers: .command)

                Button("menu.volume_down") {
                    appModel.adjustVolume(delta: -0.05)
                }
                .keyboardShortcut(.downArrow, modifiers: .command)

                Divider()

                Button("dock.like") {
                    if let cur = appModel.playback.currentTrack {
                        appModel.toggleFavorite(cur)
                    }
                }
                .keyboardShortcut("l", modifiers: .command)

                Button("menu.sync_refresh") {
                    if appModel.syncState.isPaired {
                        appModel.syncNow()
                    }
                    if appModel.selectedSidebar == .songLists {
                        if appModel.activeSongListDetail != nil {
                            appModel.refreshActiveSongListDetail()
                        } else {
                            appModel.loadSongLists(force: true)
                        }
                    } else if appModel.selectedSidebar == .leaderboards {
                        appModel.refreshActiveLeaderboard()
                    } else if appModel.selectedSidebar == .search {
                        appModel.performSearch(force: true)
                    } else if appModel.selectedSidebar == .local {
                        appModel.refreshLocalTracks()
                    } else if case .userPlaylist(let listId) = appModel.selectedSidebar,
                              let pl = appModel.userPlaylists.first(where: { $0.id == listId }),
                              appModel.canRefreshUserPlaylist(pl) {
                        appModel.refreshUserPlaylist(pl)
                    }
                }
                .keyboardShortcut("r", modifiers: .command)
            }
            CommandGroup(after: .sidebar) {
                Button("command.palette.now_playing") {
                    withAnimation(.spring(response: 0.30, dampingFraction: 0.88)) {
                        appModel.isNowPlayingPresented.toggle()
                    }
                }

                Button("menu.toggle_lyrics") {
                    appModel.toggleDesktopLyrics()
                }
                .keyboardShortcut("l", modifiers: [.shift, .command])

                Button("menu.toggle_mini_player") {
                    appModel.toggleMiniPlayer()
                }
                .keyboardShortcut("m", modifiers: [.shift, .command])

                Button("command.palette.toggle_inspector") {
                    withAnimation(.spring(response: 0.30, dampingFraction: 0.88)) {
                        appModel.isInspectorPresented.toggle()
                    }
                }
                // Matches Apple Music macOS Up Next shortcut; avoids system ⌘⇧Q / ⌥⌘Q / ⌃⌘Q.
                .keyboardShortcut("u", modifiers: [.option, .command])

                Divider()

                Button("nav.search") { appModel.selectedSidebar = .search }
                    .keyboardShortcut("1", modifiers: .command)
                Button("nav.song_lists") { appModel.selectedSidebar = .songLists }
                    .keyboardShortcut("2", modifiers: .command)
                Button("nav.leaderboards") { appModel.selectedSidebar = .leaderboards }
                    .keyboardShortcut("3", modifiers: .command)
                Button("nav.private_radio") { appModel.selectedSidebar = .privateRadio }
                    .keyboardShortcut("4", modifiers: .command)
                Button("nav.favorites") { appModel.selectedSidebar = .favorites }
                    .keyboardShortcut("5", modifiers: .command)
            }
        }

        Settings {
            SettingsView()
                .environment(appModel)
                .preferredColorScheme(appModel.preferredColorScheme)
        }
    }
}
