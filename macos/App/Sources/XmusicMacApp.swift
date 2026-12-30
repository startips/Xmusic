import AppKit
import SwiftUI

extension Notification.Name {
    static let xmusicFocusSearch = Notification.Name("com.startips.xmusic.focusSearch")
}

final class AppDelegate: NSObject, NSApplicationDelegate {
    weak var mainWindow: NSWindow?
    var openMainWindow: (@MainActor () -> Void)?
    var hideToMenuBarOnClose: () -> Bool = { true }
    var onSpaceKeyPressed: (() -> Void)?
    var onSeekRelative: ((Double) -> Void)?
    var onDidBecomeActive: (() -> Void)?
    var onWillTerminateApp: (@MainActor () -> Void)?
    var onWillSleep: (@MainActor () -> Void)?
    var onDidWake: (@MainActor () -> Void)?
    private var keyMonitor: Any?
    private var sleepObservers: [NSObjectProtocol] = []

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
        let center = NSWorkspace.shared.notificationCenter
        sleepObservers = [
            center.addObserver(forName: NSWorkspace.willSleepNotification, object: nil, queue: .main) { [weak self] _ in
                MainActor.assumeIsolated { self?.onWillSleep?() }
            },
            center.addObserver(forName: NSWorkspace.didWakeNotification, object: nil, queue: .main) { [weak self] _ in
                MainActor.assumeIsolated { self?.onDidWake?() }
            },
        ]
    }

    func applicationDidBecomeActive(_ notification: Notification) {
        onDidBecomeActive?()
    }

    func applicationWillTerminate(_ notification: Notification) {
        MainActor.assumeIsolated {
            onWillTerminateApp?()
        }
        if let keyMonitor {
            NSEvent.removeMonitor(keyMonitor)
            self.keyMonitor = nil
        }
        for observer in sleepObservers {
            NSWorkspace.shared.notificationCenter.removeObserver(observer)
        }
        sleepObservers.removeAll()
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        !hideToMenuBarOnClose()
    }

    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        MainActor.assumeIsolated {
            let mainVisible = mainWindow.map { $0.isVisible && !$0.isMiniaturized } ?? false
            if !flag || !mainVisible {
                showMainWindow()
            }
        }
        return true
    }

    @MainActor
    func showMainWindow() {
        NSApp.activate(ignoringOtherApps: true)
        if let win = mainWindow {
            if win.isMiniaturized {
                win.deminiaturize(nil)
            }
            win.makeKeyAndOrderFront(nil)
            return
        }
        if let candidate = NSApp.windows.first(where: { win in
            guard win.canBecomeMain, !(win is NSPanel) else { return false }
            let id = win.identifier?.rawValue ?? ""
            return !id.localizedCaseInsensitiveContains("settings") && !id.localizedCaseInsensitiveContains("preferences")
        }) {
            mainWindow = candidate
            if candidate.isMiniaturized {
                candidate.deminiaturize(nil)
            }
            candidate.makeKeyAndOrderFront(nil)
            return
        }
        openMainWindow?()
    }
}

private struct MainWindowAccessor: NSViewRepresentable {
    let onResolve: @MainActor (NSWindow) -> Void

    func makeNSView(context: Context) -> NSView {
        let view = NSView()
        let resolve = onResolve
        Task { @MainActor [weak view] in
            if let window = view?.window {
                resolve(window)
            }
        }
        return view
    }

    func updateNSView(_ nsView: NSView, context: Context) {
        let resolve = onResolve
        Task { @MainActor [weak nsView] in
            if let window = nsView?.window {
                resolve(window)
            }
        }
    }
}

private struct MainWindowSceneHost<Content: View>: View {
    @Environment(\.openWindow) private var openWindow
    let appDelegate: AppDelegate
    @ViewBuilder let content: () -> Content

    var body: some View {
        content()
            .background(
                MainWindowAccessor { window in
                    appDelegate.mainWindow = window
                }
            )
            .onAppear {
                let open = openWindow
                appDelegate.openMainWindow = {
                    open(id: "main")
                }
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
            MainWindowSceneHost(appDelegate: appDelegate) {
                MainWindowView()
                    .environment(appModel)
                    .preferredColorScheme(appModel.preferredColorScheme)
                    .frame(minWidth: 880, minHeight: 600)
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
                            model?.onAppWillTerminate()
                        }
                        appDelegate.onWillSleep = { [weak model] in
                            model?.onSystemWillSleep()
                        }
                        appDelegate.onDidWake = { [weak model] in
                            model?.onSystemDidWake()
                        }
                        model.attachDesktopSurfaces {
                            Task { @MainActor in
                                delegate.showMainWindow()
                            }
                        }
                    }
            }
        }
        .windowStyle(.hiddenTitleBar)
        .defaultSize(width: 1240, height: 800)
        .commands {
            CommandGroup(after: .appInfo) {
                Button("update.check_for_updates") {
                    appModel.checkForUpdates()
                }
                .disabled(!appModel.updater.canCheckForUpdates)
            }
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
                    appModel.isNowPlayingPresented.toggle()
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
                    appModel.toggleQueue()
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
