import AppKit
import SwiftUI
import XmusicCore

/// Compact `312 × 96` floating Mini Player `NSPanel` toggled via `⌘⇧M`.
@MainActor
final class MiniPlayerPanelController {
    private var panel: NSPanel?
    private weak var appModel: AppStateModel?
    private var onShowMainWindow: (() -> Void)?
    private var screenObserver: NSObjectProtocol?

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

        let screen = NSScreen.main?.visibleFrame ?? NSRect(x: 0, y: 0, width: 1440, height: 900)
        let w: CGFloat = 332
        let h: CGFloat = 98
        let rect = NSRect(x: screen.maxX - w - 24, y: screen.minY + 24, width: w, height: h)

        let p = NSPanel(
            contentRect: rect,
            styleMask: [.borderless, .nonactivatingPanel],
            backing: .buffered,
            defer: false
        )
        p.isOpaque = false
        p.backgroundColor = .clear
        p.hasShadow = true
        p.level = .floating
        p.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        p.isMovableByWindowBackground = true
        p.hidesOnDeactivate = false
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
    @State private var isHovered = false

    var body: some View {
        GlassEffectContainer(spacing: 8) {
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
                                        .contentShape(Circle())
                                }
                                .buttonStyle(.plain)
                                .glassEffect(.regular.interactive(), in: .circle)
                            }
                        }

                        Text(app.playback.activeLyricText ?? app.playback.currentTrack?.singer ?? String(localized: "dock.no_artist"))
                            .font(.system(size: 11.5))
                            .foregroundStyle(.secondary)
                            .lineLimit(1)

                        HStack(spacing: 13) {
                            Button { app.cyclePlayMode() } label: {
                                Image(systemName: app.playback.playMode.symbolName)
                                    .font(.system(size: 11))
                                    .foregroundStyle(app.playback.playMode == .listLoop ? Color.secondary : app.effectiveAccentColor)
                            }
                            .help(app.playModeLabel(app.playback.playMode))
                            Button { app.playPreviousTrack() } label: {
                                Image(systemName: "backward.fill")
                            }
                            Button { app.togglePlayPause() } label: {
                                Image(systemName: app.playback.isPlaying ? "pause.fill" : "play.fill")
                                    .foregroundStyle(app.effectiveAccentColor)
                            }
                            Button { app.playNextTrack() } label: {
                                Image(systemName: "forward.fill")
                            }
                            Spacer()
                            Button {
                                if let cur = app.playback.currentTrack {
                                    app.toggleFavorite(cur)
                                }
                            } label: {
                                Image(systemName: app.playback.isCurrentLiked ? "heart.fill" : "heart")
                                    .foregroundStyle(app.playback.isCurrentLiked ? Color.red : Color.secondary)
                            }
                            Button(action: onExpandMain) {
                                Image(systemName: "arrow.up.left.and.arrow.down.right")
                                    .font(.system(size: 10.5))
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .buttonStyle(.plain)
                        .font(.system(size: 12.5))
                    }
                }
                .padding(.horizontal, 14)
                .padding(.top, 12)
                .padding(.bottom, 8)

                MiniPlayerProgressBar(accentColor: app.effectiveAccentColor)
                    .padding(.horizontal, 18)
                    .padding(.bottom, 6)
            }
            .frame(width: 332, height: 98)
            .glassEffect(.regular.interactive(), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .onHover { isHovered = $0 }
        }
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
