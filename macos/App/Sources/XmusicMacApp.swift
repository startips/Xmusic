import AppKit
import SwiftUI

extension Notification.Name {
    static let xmusicFocusSearch = Notification.Name("com.startips.xmusic.focusSearch")
}

final class AppDelegate: NSObject, NSApplicationDelegate {
    var hideToMenuBarOnClose: () -> Bool = { true }
    var onSpaceKeyPressed: (() -> Void)?
    var onDidBecomeActive: (() -> Void)?
    var onWillTerminateApp: (() -> Void)?
    private var keyMonitor: Any?

    func applicationDidFinishLaunching(_ notification: Notification) {
        keyMonitor = NSEvent.addLocalMonitorForEvents(matching: .keyDown) { [weak self] event in
            // Only treat bare Space as Play/Pause when focus is NOT in a text editor.
            guard event.keyCode == 49,
                  event.modifierFlags.intersection([.command, .option, .control, .shift]).isEmpty,
                  !(NSApp.keyWindow?.firstResponder is NSText) else {
                return event
            }
            self?.onSpaceKeyPressed?()
            return nil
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
            for window in sender.windows where window.canBecomeMain {
                window.makeKeyAndOrderFront(nil)
                break
            }
        }
        return true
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
                    appDelegate.hideToMenuBarOnClose = { [weak model] in
                        model?.settings.macHideToMenuBarOnClose ?? true
                    }
                    appDelegate.onSpaceKeyPressed = { [weak model] in
                        Task { @MainActor in
                            model?.togglePlayPause()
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
                    } else if appModel.selectedSidebar == .songLists {
                        appModel.loadSongLists(force: true)
                    } else if appModel.selectedSidebar == .leaderboards {
                        appModel.loadLeaderboards(force: true)
                    } else {
                        appModel.performSearch()
                    }
                }
                .keyboardShortcut("r", modifiers: .command)
            }
            CommandGroup(after: .sidebar) {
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
