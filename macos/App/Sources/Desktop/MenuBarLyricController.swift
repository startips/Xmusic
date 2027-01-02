import AppKit
import SwiftUI
import XmusicCore

/// macOS top menu bar live scrolling lyric item (`NSStatusItem` + `NSPopover`)
/// with native Retina vector Xmusic monogram template icon.
@MainActor
final class MenuBarLyricController: NSObject {
    private var statusItem: NSStatusItem?
    private let popover = NSPopover()
    private weak var appModel: AppStateModel?
    private var onShowMainWindow: (() -> Void)?
    private lazy var brandLogoImage: NSImage = Self.makeXmusicLogoTemplate(pointSize: 16)

    func attach(appModel: AppStateModel, onShowMainWindow: @escaping () -> Void) {
        self.appModel = appModel
        self.onShowMainWindow = onShowMainWindow
        sync(visible: appModel.settings.macMenuBarIconEnabled)
    }

    func sync(visible: Bool) {
        guard visible else {
            teardown()
            return
        }
        guard statusItem == nil, let appModel, let onShowMainWindow else { return }

        let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        item.autosaveName = "com.startips.xmusic.menubar.lyric"
        item.isVisible = true
        if let button = item.button {
            button.image = brandLogoImage
            button.imagePosition = .imageLeading
            button.action = #selector(togglePopover(_:))
            button.target = self
            button.font = NSFont.systemFont(ofSize: 12, weight: .medium)
        }
        statusItem = item

        popover.behavior = .transient
        let hostingController = NSHostingController(
            rootView: MenuBarPopoverView(onShowMainWindow: onShowMainWindow).environment(appModel)
        )
        hostingController.sizingOptions = .preferredContentSize
        popover.contentViewController = hostingController
        updateTitle(text: nil, showLyrics: appModel.settings.macMenuBarLyricEnabled)
    }

    func updateTitle(text: String?, showLyrics: Bool) {
        guard let button = statusItem?.button else { return }
        button.image = brandLogoImage
        guard showLyrics, let raw = text?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else {
            button.title = ""
            button.imagePosition = .imageOnly
            return
        }
        // Keep menu bar width compact (<= 16 chars alongside the Xmusic logo) so crowded
        // menu bars and MacBook notches are far less likely to hide the item.
        let maxChars = 16
        let truncated = raw.count > maxChars ? String(raw.prefix(maxChars - 1)) + "…" : raw
        button.title = " " + truncated
        button.imagePosition = .imageLeading
    }

    /// Renders the official Xmusic X + eighth-note monogram as a crisp, resolution-independent
    /// macOS template image (`isTemplate = true`) with subtle dual-tone alpha depth that adapts
    /// natively to both Light and Dark menu bar appearances.
    private static func makeXmusicLogoTemplate(pointSize: CGFloat) -> NSImage {
        let img = NSImage(size: NSSize(width: pointSize, height: pointSize), flipped: true) { _ in
            guard let ctx = NSGraphicsContext.current?.cgContext else { return false }
            let srcMinX: CGFloat = 26.5
            let srcMinY: CGFloat = 25.0
            let srcW: CGFloat = 54.45
            let srcH: CGFloat = 58.5
            let inset: CGFloat = pointSize * 0.05
            let avail = pointSize - inset * 2
            let scale = min(avail / srcW, avail / srcH)
            let offsetX = (pointSize - srcW * scale) * 0.5 - srcMinX * scale
            let offsetY = (pointSize - srcH * scale) * 0.5 - srcMinY * scale

            ctx.saveGState()
            ctx.translateBy(x: offsetX, y: offsetY)
            ctx.scaleBy(x: scale, y: scale)
            ctx.setAllowsAntialiasing(true)
            ctx.setShouldAntialias(true)

            // Top-left diagonal arm (subtle lighter template alpha preserving two-tone depth)
            let armPath = CGMutablePath()
            armPath.move(to: CGPoint(x: 28.20, y: 33.22))
            armPath.addCurve(to: CGPoint(x: 28.42, y: 26.64), control1: CGPoint(x: 26.45, y: 31.34), control2: CGPoint(x: 26.55, y: 28.40))
            armPath.addCurve(to: CGPoint(x: 35.00, y: 26.87), control1: CGPoint(x: 30.30, y: 24.89), control2: CGPoint(x: 33.24, y: 24.99))
            armPath.addLine(to: CGPoint(x: 69.72, y: 64.00))
            armPath.addCurve(to: CGPoint(x: 65.22, y: 65.80), control1: CGPoint(x: 68.16, y: 64.39), control2: CGPoint(x: 66.64, y: 65.00))
            armPath.addCurve(to: CGPoint(x: 61.38, y: 68.70), control1: CGPoint(x: 63.80, y: 66.60), control2: CGPoint(x: 62.50, y: 67.58))
            armPath.closeSubpath()

            // Main X-slash + vertical stem (optically bolstered for 16pt Retina clarity) + oval note head
            let notePath = CGMutablePath()
            notePath.move(to: CGPoint(x: 28.20, y: 74.78))
            notePath.addLine(to: CGPoint(x: 73.04, y: 26.83))
            notePath.addCurve(to: CGPoint(x: 78.03, y: 25.71), control1: CGPoint(x: 74.31, y: 25.47), control2: CGPoint(x: 76.29, y: 25.02))
            notePath.addCurve(to: CGPoint(x: 80.91, y: 29.94), control1: CGPoint(x: 79.77, y: 26.39), control2: CGPoint(x: 80.91, y: 28.07))
            notePath.addLine(to: CGPoint(x: 80.91, y: 72.76))
            notePath.addCurve(to: CGPoint(x: 77.09, y: 79.77), control1: CGPoint(x: 80.91, y: 75.14), control2: CGPoint(x: 79.50, y: 77.72))
            notePath.addCurve(to: CGPoint(x: 68.53, y: 83.27), control1: CGPoint(x: 74.68, y: 81.82), control2: CGPoint(x: 71.53, y: 83.11))
            notePath.addCurve(to: CGPoint(x: 61.74, y: 80.61), control1: CGPoint(x: 65.54, y: 83.44), control2: CGPoint(x: 63.04, y: 82.45))
            notePath.addCurve(to: CGPoint(x: 61.86, y: 73.80), control1: CGPoint(x: 60.43, y: 78.76), control2: CGPoint(x: 60.48, y: 76.25))
            notePath.addCurve(to: CGPoint(x: 68.81, y: 68.01), control1: CGPoint(x: 63.24, y: 71.34), control2: CGPoint(x: 65.80, y: 69.21))
            notePath.addCurve(to: CGPoint(x: 75.60, y: 67.35), control1: CGPoint(x: 71.40, y: 66.95), control2: CGPoint(x: 73.80, y: 66.75))
            notePath.addLine(to: CGPoint(x: 75.60, y: 41.80))
            notePath.addCurve(to: CGPoint(x: 74.45, y: 40.05), control1: CGPoint(x: 75.60, y: 40.95), control2: CGPoint(x: 75.15, y: 40.32))
            notePath.addCurve(to: CGPoint(x: 72.35, y: 40.55), control1: CGPoint(x: 73.75, y: 39.78), control2: CGPoint(x: 72.92, y: 39.96))
            notePath.addLine(to: CGPoint(x: 35.00, y: 81.13))
            notePath.addCurve(to: CGPoint(x: 28.42, y: 81.36), control1: CGPoint(x: 33.24, y: 83.01), control2: CGPoint(x: 30.30, y: 83.11))
            notePath.addCurve(to: CGPoint(x: 28.20, y: 74.78), control1: CGPoint(x: 26.55, y: 79.60), control2: CGPoint(x: 26.45, y: 76.66))
            notePath.closeSubpath()

            // Center overlap diamond
            let diamondPath = CGMutablePath()
            diamondPath.move(to: CGPoint(x: 54.00, y: 47.19))
            diamondPath.addLine(to: CGPoint(x: 60.37, y: 54.00))
            diamondPath.addLine(to: CGPoint(x: 54.00, y: 60.81))
            diamondPath.addLine(to: CGPoint(x: 47.63, y: 54.00))
            diamondPath.closeSubpath()

            ctx.addPath(armPath)
            ctx.setFillColor(NSColor.black.withAlphaComponent(0.62).cgColor)
            ctx.fillPath()

            ctx.addPath(notePath)
            ctx.setFillColor(NSColor.black.withAlphaComponent(0.95).cgColor)
            ctx.fillPath()

            ctx.addPath(diamondPath)
            ctx.setFillColor(NSColor.black.cgColor)
            ctx.fillPath()

            ctx.restoreGState()
            return true
        }
        img.isTemplate = true
        img.accessibilityDescription = "Xmusic"
        return img
    }

    func teardown() {
        if popover.isShown {
            // Finish closing before removing the status button that anchors the popover.
            popover.animates = false
            popover.close()
            popover.animates = true
        }
        popover.contentViewController = nil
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

            HStack(spacing: 8) {
                Spacer()
                HoverCapsuleIconButton(
                    systemImage: app.playback.playMode.symbolName,
                    fontSize: 12,
                    size: 28,
                    foreground: app.playback.playMode == .listLoop ? Color.secondary : app.effectiveAccentColor,
                    hoverForeground: app.playback.playMode == .listLoop ? Color.primary : app.effectiveAccentColor
                ) {
                    app.cyclePlayMode()
                }

                HoverCapsuleIconButton(
                    systemImage: "backward.fill",
                    fontSize: 13,
                    size: 28,
                    foreground: .primary
                ) {
                    app.playPreviousTrack()
                }

                Button { app.togglePlayPause() } label: {
                    ZStack {
                        Circle().fill(app.effectiveAccentColor)
                        Image(systemName: app.playback.isPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(.white)
                            .contentTransition(Motion.symbolSwap)
                    }
                    .animation(Motion.pop, value: app.playback.isPlaying)
                    .frame(width: 32, height: 32)
                }
                .buttonStyle(BouncyButtonStyle())

                HoverCapsuleIconButton(
                    systemImage: "forward.fill",
                    fontSize: 13,
                    size: 28,
                    foreground: .primary
                ) {
                    app.playNextTrack()
                }

                HoverCapsuleIconButton(
                    systemImage: app.playback.isCurrentLiked ? "heart.fill" : "heart",
                    fontSize: 13,
                    size: 28,
                    foreground: app.playback.isCurrentLiked ? Color.red : Color.secondary,
                    hoverForeground: app.playback.isCurrentLiked ? Color.red : Color.primary,
                    likeState: LikeState(trackId: app.playback.currentTrack?.id, isLiked: app.playback.isCurrentLiked)
                ) {
                    if let cur = app.playback.currentTrack {
                        app.toggleFavorite(cur)
                    }
                }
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

                if app.updater.hasAvailableUpdate {
                    Button {
                        app.checkForUpdates()
                    } label: {
                        HStack(spacing: 6) {
                            Circle()
                                .fill(Color.red)
                                .frame(width: 7, height: 7)
                            Text(
                                app.updater.availableUpdateVersion.map {
                                    String(format: String(localized: "update.available_short_fmt"), $0)
                                } ?? String(localized: "update.status.available")
                            )
                            .font(.system(size: 12, weight: .medium))
                            .foregroundStyle(app.effectiveAccentColor)
                        }
                    }
                    .buttonStyle(.plain)
                }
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
