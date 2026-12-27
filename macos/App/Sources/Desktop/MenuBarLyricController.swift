import AppKit
import SwiftUI
import XmusicCore

/// macOS top menu bar live scrolling lyric item (`NSStatusItem` + `NSPopover`).
@MainActor
final class MenuBarLyricController: NSObject {
    private var statusItem: NSStatusItem?
    private let popover = NSPopover()
    private weak var appModel: AppStateModel?
    private var onShowMainWindow: (() -> Void)?

    func attach(appModel: AppStateModel, onShowMainWindow: @escaping () -> Void) {
        self.appModel = appModel
        self.onShowMainWindow = onShowMainWindow

        let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        item.autosaveName = "com.startips.xmusic.menubar.lyric"
        if let button = item.button {
            button.image = NSImage(systemSymbolName: "waveform", accessibilityDescription: "Xmusic")
            button.imagePosition = .imageLeading
            button.action = #selector(togglePopover(_:))
            button.target = self
            button.font = NSFont.systemFont(ofSize: 12, weight: .medium)
        }
        statusItem = item

        popover.behavior = .transient
        popover.contentSize = NSSize(width: 288, height: 228)
        popover.contentViewController = NSHostingController(
            rootView: MenuBarPopoverView(onShowMainWindow: onShowMainWindow).environment(appModel)
        )
        updateTitle(text: nil, showLyrics: appModel.settings.macMenuBarLyricEnabled)
    }

    func updateTitle(text: String?, showLyrics: Bool) {
        guard let button = statusItem?.button else { return }
        guard showLyrics, let raw = text?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else {
            button.image = NSImage(systemSymbolName: "waveform", accessibilityDescription: "Xmusic")
            button.imagePosition = .imageOnly
            button.title = ""
            return
        }
        // Keep menu bar width compact (<= 18 chars & text-only) so crowded menu bars / MacBook notches
        // are far less likely to auto-hide the item.
        let maxChars = 18
        let truncated = raw.count > maxChars ? String(raw.prefix(maxChars - 1)) + "…" : raw
        button.image = nil
        button.imagePosition = .noImage
        button.title = truncated
    }

    func teardown() {
        popover.performClose(nil)
        if let statusItem {
            NSStatusBar.system.removeStatusItem(statusItem)
            self.statusItem = nil
        }
    }

    @objc private func togglePopover(_ sender: AnyObject?) {
        guard let button = statusItem?.button else { return }
        if popover.isShown {
            popover.performClose(sender)
        } else {
            popover.show(relativeTo: button.bounds, of: button, preferredEdge: .minY)
            popover.contentViewController?.view.window?.makeKey()
        }
    }
}

private struct MenuBarPopoverView: View {
    @Environment(AppStateModel.self) private var app
    let onShowMainWindow: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                CachedAsyncImage(urlString: app.playback.currentTrack?.img, maxPixelSize: 140) {
                    placeholderCover
                }
                .frame(width: 48, height: 48)
                .clipShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
                .shadow(color: .black.opacity(0.16), radius: 6, y: 2)

                VStack(alignment: .leading, spacing: 2) {
                    Text(app.playback.currentTrack?.name ?? String(localized: "dock.no_track"))
                        .font(.system(size: 13, weight: .semibold))
                        .lineLimit(1)
                    Text(app.playback.activeLyricText ?? app.playback.currentTrack?.singer ?? String(localized: "dock.no_artist"))
                        .font(.system(size: 11))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer()
            }

            HStack(spacing: 16) {
                Spacer()
                Button { app.cyclePlayMode() } label: {
                    Image(systemName: app.playback.playMode.symbolName)
                        .font(.system(size: 12))
                        .foregroundStyle(app.playback.playMode == .listLoop ? Color.secondary : app.effectiveAccentColor)
                }
                .buttonStyle(.plain)
                .help(app.playModeLabel(app.playback.playMode))

                Button { app.playPreviousTrack() } label: {
                    Image(systemName: "backward.fill")
                }
                .buttonStyle(.plain)

                Button { app.togglePlayPause() } label: {
                    ZStack {
                        Circle().fill(app.effectiveAccentColor)
                        Image(systemName: app.playback.isPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(.white)
                    }
                    .frame(width: 32, height: 32)
                }
                .buttonStyle(.plain)

                Button { app.playNextTrack() } label: {
                    Image(systemName: "forward.fill")
                }
                .buttonStyle(.plain)

                Button {
                    if let cur = app.playback.currentTrack {
                        app.toggleFavorite(cur)
                    }
                } label: {
                    Image(systemName: app.playback.isCurrentLiked ? "heart.fill" : "heart")
                        .foregroundStyle(app.playback.isCurrentLiked ? Color.red : Color.secondary)
                }
                .buttonStyle(.plain)
                Spacer()
            }

            Divider()

            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Toggle("menu.toggle_lyrics", isOn: Binding(
                        get: { app.settings.desktopLyricEnabled },
                        set: { _ in app.toggleDesktopLyrics() }
                    ))
                    .toggleStyle(.switch)
                    .controlSize(.mini)
                    .font(.system(size: 12))
                }

                if app.settings.desktopLyricEnabled {
                    Button {
                        app.toggleDesktopLyricsLock()
                    } label: {
                        Label(
                            app.settings.desktopLyricLocked ? "desktop_lyrics.unlock" : "desktop_lyrics.lock",
                            systemImage: app.settings.desktopLyricLocked ? "lock.open" : "lock"
                        )
                        .font(.system(size: 12))
                    }
                    .buttonStyle(.plain)
                }

                Button {
                    app.toggleMiniPlayer()
                } label: {
                    Label("menu.toggle_mini_player", systemImage: "rectangle.inset.bottomright.filled")
                        .font(.system(size: 12))
                }
                .buttonStyle(.plain)
            }

            Divider()

            HStack {
                Button("menubar.show_window") {
                    onShowMainWindow()
                }
                .buttonStyle(SoftGlassPillButtonStyle(compact: true))

                Spacer()

                Button("menubar.quit") {
                    NSApp.terminate(nil)
                }
                .buttonStyle(.plain)
                .font(.system(size: 12))
                .foregroundStyle(.secondary)
            }
        }
        .padding(14)
        .frame(width: 288)
        .tint(app.effectiveAccentColor)
    }

    private var placeholderCover: some View {
        RoundedRectangle(cornerRadius: 11, style: .continuous)
            .fill(app.effectiveAccentColor.opacity(0.16))
            .overlay(Image(systemName: "music.note").foregroundStyle(app.effectiveAccentColor))
    }
}
