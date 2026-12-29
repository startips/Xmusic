import AppKit
import SwiftUI
import XmusicCore

/// Compact `332 × 98` floating Mini Player `NSPanel` toggled via `⌘⇧M`.
/// Uses transparent shadow padding around the rounded card (`hasShadow = false` on the NSPanel)
/// so macOS WindowServer never clips the shadow into a rectangular corner bezel, and tracks
/// screen-coordinate dragging smoothly with persisted window position.
@MainActor
final class MiniPlayerPanelController {
    nonisolated private static let originXKey = "xmusic.miniPlayer.originX"
    nonisolated private static let originYKey = "xmusic.miniPlayer.originY"
    static let cardWidth: CGFloat = 332
    static let cardHeight: CGFloat = 98
    static let shadowPadding: CGFloat = 24

    private var panel: NSPanel?
    private weak var appModel: AppStateModel?
    private var onShowMainWindow: (() -> Void)?
    private var screenObserver: NSObjectProtocol?
    private var dragStartMouse: NSPoint?
    private var dragStartOrigin: NSPoint?

    func attach(appModel: AppStateModel, onShowMainWindow: @escaping () -> Void) {
        self.appModel = appModel
        self.onShowMainWindow = onShowMainWindow
        if screenObserver == nil {
            screenObserver = NotificationCenter.default.addObserver(
                forName: NSApplication.didChangeScreenParametersNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                Task { @MainActor in self?.clampPanelToScreens() }
            }
        }
    }

    func sync(visible: Bool) {
        if visible {
            ensurePanel()
            attachHostingViewIfNeeded()
            clampPanelToScreens()
            panel?.orderFrontRegardless()
        } else {
            panel?.orderOut(nil)
            panel?.contentView = NSView()
        }
    }

    func teardown() {
        if let screenObserver {
            NotificationCenter.default.removeObserver(screenObserver)
            self.screenObserver = nil
        }
        panel?.contentView = NSView()
        panel?.close()
        panel = nil
    }

    func handleDragChanged() {
        guard let panel else { return }
        let mouse = NSEvent.mouseLocation
        if dragStartMouse == nil {
            dragStartMouse = mouse
            dragStartOrigin = panel.frame.origin
        }
        guard let startMouse = dragStartMouse, let startOrigin = dragStartOrigin else { return }
        let nextOrigin = NSPoint(
            x: startOrigin.x + (mouse.x - startMouse.x),
            y: startOrigin.y + (mouse.y - startMouse.y)
        )
        panel.setFrameOrigin(nextOrigin)
    }

    func handleDragEnded() {
        dragStartMouse = nil
        dragStartOrigin = nil
        clampPanelToScreens()
        if let frame = panel?.frame {
            UserDefaults.standard.set(Double(frame.origin.x), forKey: Self.originXKey)
            UserDefaults.standard.set(Double(frame.origin.y), forKey: Self.originYKey)
        }
    }

    private func clampPanelToScreens() {
        guard let panel else { return }
        let screens = NSScreen.screens.map(\.visibleFrame)
        guard !screens.isEmpty else { return }
        let clamped = DesktopLyricsPanelController.clampedOrigin(for: panel.frame, visibleScreenFrames: screens)
        if clamped != panel.frame.origin {
            panel.setFrameOrigin(clamped)
        }
    }

    private func ensurePanel() {
        guard panel == nil else { return }

        let screens = NSScreen.screens.map(\.visibleFrame)
        let screen = NSScreen.main?.visibleFrame ?? screens.first ?? NSRect(x: 0, y: 0, width: 1440, height: 900)
        let panelW = Self.cardWidth + Self.shadowPadding * 2
        let panelH = Self.cardHeight + Self.shadowPadding * 2
        let savedX = UserDefaults.standard.object(forKey: Self.originXKey) as? Double
        let savedY = UserDefaults.standard.object(forKey: Self.originYKey) as? Double
        let rawOrigin = NSPoint(
            x: savedX.map { CGFloat($0) } ?? (screen.maxX - panelW - 8),
            y: savedY.map { CGFloat($0) } ?? (screen.minY + 8)
        )
        let origin = screens.isEmpty
            ? rawOrigin
            : DesktopLyricsPanelController.clampedOrigin(
                for: NSRect(origin: rawOrigin, size: NSSize(width: panelW, height: panelH)),
                visibleScreenFrames: screens
            )

        let p = NSPanel(
            contentRect: NSRect(origin: origin, size: NSSize(width: panelW, height: panelH)),
            styleMask: [.borderless, .nonactivatingPanel],
            backing: .buffered,
            defer: false
        )
        p.isOpaque = false
        p.backgroundColor = .clear
        // Render organic rounded shadow inside padded SwiftUI view so WindowServer never draws a rectangular bezel.
        p.hasShadow = false
        p.level = .floating
        p.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        p.isMovableByWindowBackground = false
        p.hidesOnDeactivate = false
        p.acceptsMouseMovedEvents = true
        p.contentView = NSView()
        self.panel = p
    }

    private func attachHostingViewIfNeeded() {
        guard let panel, let appModel, let onShowMainWindow else { return }
        if panel.contentView is NSHostingView<AnyView> { return }
        let host = NSHostingView(
            rootView: AnyView(
                MiniPlayerContentView(
                    onExpandMain: { [weak appModel] in
                        appModel?.isMiniPlayerPresented = false
                        onShowMainWindow()
                    },
                    onClose: { [weak appModel] in
                        appModel?.isMiniPlayerPresented = false
                    },
                    onDragChanged: { [weak self] in
                        self?.handleDragChanged()
                    },
                    onDragEnded: { [weak self] in
                        self?.handleDragEnded()
                    }
                )
                .environment(appModel)
            )
        )
        host.wantsLayer = true
        host.layer?.backgroundColor = NSColor.clear.cgColor
        panel.contentView = host
    }
}

private struct MiniPlayerContentView: View {
    @Environment(AppStateModel.self) private var app
    let onExpandMain: () -> Void
    let onClose: () -> Void
    let onDragChanged: () -> Void
    let onDragEnded: () -> Void
    @State private var isHovered = false

    var body: some View {
        VStack(spacing: 0) {
                HStack(spacing: 12) {
                    CachedAsyncImage(urlString: app.playback.currentTrack?.img, maxPixelSize: 160) {
                        placeholderCover
                    }
                    .frame(width: 58, height: 58)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .shadow(color: .black.opacity(0.18), radius: 8, y: 3)
                    .onTapGesture(perform: onExpandMain)

                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 6) {
                            Text(app.playback.currentTrack?.name ?? String(localized: "dock.no_track"))
                                .font(.system(size: 13.5, weight: .semibold))
                                .lineLimit(1)
                            Spacer()
                            if isHovered {
                                Button(action: onClose) {
                                    Image(systemName: "xmark")
                                        .font(.system(size: 9.5, weight: .bold))
                                        .foregroundStyle(.secondary)
                                        .frame(width: 18, height: 18)
                                        .softGlass(.control, in: Circle())
                                        .contentShape(Circle())
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        let idleFallback = app.userApis.isEmpty
                            ? String(localized: "dock.no_artist")
                            : String(localized: "dock.ready_hint")
                        Text(app.playback.activeLyricText ?? app.playback.currentTrack?.singer ?? idleFallback)
                            .font(.system(size: 11.5))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)

                        HStack(spacing: 4) {
                            HoverCapsuleIconButton(
                                systemImage: app.playback.playMode.symbolName,
                                fontSize: 11,
                                size: 24,
                                foreground: app.playback.playMode == .listLoop ? Color.secondary : app.effectiveAccentColor,
                                hoverForeground: app.playback.playMode == .listLoop ? Color.primary : app.effectiveAccentColor
                            ) {
                                app.cyclePlayMode()
                            }

                            HoverCapsuleIconButton(
                                systemImage: "backward.fill",
                                fontSize: 12,
                                size: 24,
                                foreground: .primary
                            ) {
                                app.playPreviousTrack()
                            }

                            HoverCapsuleIconButton(
                                systemImage: app.playback.isPlaying ? "pause.fill" : "play.fill",
                                fontSize: 13,
                                size: 26,
                                foreground: app.effectiveAccentColor
                            ) {
                                app.togglePlayPause()
                            }

                            HoverCapsuleIconButton(
                                systemImage: "forward.fill",
                                fontSize: 12,
                                size: 24,
                                foreground: .primary
                            ) {
                                app.playNextTrack()
                            }

                            Spacer()

                            HoverCapsuleIconButton(
                                systemImage: app.playback.isCurrentLiked ? "heart.fill" : "heart",
                                fontSize: 12,
                                size: 24,
                                foreground: app.playback.isCurrentLiked ? Color.red : Color.secondary,
                                hoverForeground: app.playback.isCurrentLiked ? Color.red : Color.primary,
                                likeState: LikeState(
                                    trackId: app.playback.currentTrack?.id,
                                    isLiked: app.playback.isCurrentLiked
                                )
                            ) {
                                if let cur = app.playback.currentTrack {
                                    app.toggleFavorite(cur)
                                }
                            }

                            HoverCapsuleIconButton(
                                systemImage: "arrow.up.left.and.arrow.down.right",
                                fontSize: 10.5,
                                size: 24,
                                foreground: .secondary,
                                hoverForeground: .primary,
                                action: onExpandMain
                            )
                        }
                    }
                }
                .padding(.horizontal, 14)
                .padding(.top, 12)
                .padding(.bottom, 8)

            MiniPlayerProgressBar(accentColor: app.effectiveAccentColor)
                .padding(.horizontal, 18)
                .padding(.bottom, 6)
        }
        .frame(width: MiniPlayerPanelController.cardWidth, height: MiniPlayerPanelController.cardHeight)
        .softGlass(.floatingIsland, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
        .shadow(color: .black.opacity(0.18), radius: 14, y: 6)
        .contentShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
        .onHover { isHovered = $0 }
        .gesture(
            DragGesture(minimumDistance: 2)
                .onChanged { _ in onDragChanged() }
                .onEnded { _ in onDragEnded() }
        )
        .padding(MiniPlayerPanelController.shadowPadding)
    }

    private var placeholderCover: some View {
        RoundedRectangle(cornerRadius: 14, style: .continuous)
            .fill(app.effectiveAccentColor.opacity(0.16))
            .overlay(Image(systemName: "music.note").foregroundStyle(app.effectiveAccentColor))
    }
}

private struct MiniPlayerProgressBar: View {
    @Environment(AppStateModel.self) private var app
    let accentColor: Color

    var body: some View {
        GeometryReader { geo in
            let dur = max(app.progress.durationSeconds, 0.0)
            let ratio = dur > 0 ? min(max(app.progress.currentSeconds / dur, 0.0), 1.0) : 0.0
            ZStack(alignment: .leading) {
                Capsule(style: .continuous).fill(Color.primary.opacity(0.10))
                Capsule(style: .continuous).fill(accentColor).frame(width: max(0, geo.size.width * ratio))
            }
        }
        .frame(height: 3)
    }
}
