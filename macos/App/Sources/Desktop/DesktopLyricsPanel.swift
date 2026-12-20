import AppKit
import SwiftUI
import XmusicCore

/// Borderless, click-through-capable floating Desktop Lyrics `NSPanel` (`⌘⇧L`).
/// Respects synced `settings.desktopLyricFontSize` (12–32pt) and local `settings.desktopLyricLocked`.
@MainActor
final class DesktopLyricsPanelController {
    nonisolated private static let originXKey = "xmusic.desktopLyrics.originX"
    nonisolated private static let originYKey = "xmusic.desktopLyrics.originY"

    private var panel: NSPanel?
    private weak var appModel: AppStateModel?
    private var moveObserver: NSObjectProtocol?

    func attach(appModel: AppStateModel) {
        self.appModel = appModel
        sync(enabled: appModel.settings.desktopLyricEnabled, locked: appModel.settings.desktopLyricLocked)
    }

    func sync(enabled: Bool, locked: Bool) {
        if enabled {
            ensurePanel()
            applyLockState(locked)
            panel?.orderFrontRegardless()
        } else {
            panel?.orderOut(nil)
        }
    }

    func teardown() {
        if let moveObserver {
            NotificationCenter.default.removeObserver(moveObserver)
            self.moveObserver = nil
        }
        panel?.close()
        panel = nil
    }

    private func ensurePanel() {
        guard panel == nil, let appModel else { return }

        let defaultWidth: CGFloat = 680
        let defaultHeight: CGFloat = 112
        let screenFrame = NSScreen.main?.visibleFrame ?? NSRect(x: 0, y: 0, width: 1440, height: 900)
        let savedX = UserDefaults.standard.object(forKey: Self.originXKey) as? Double
        let savedY = UserDefaults.standard.object(forKey: Self.originYKey) as? Double
        let originX: CGFloat = savedX.map { CGFloat($0) } ?? (screenFrame.midX - defaultWidth / 2)
        let originY: CGFloat = savedY.map { CGFloat($0) } ?? (screenFrame.minY + 64)

        let p = NSPanel(
            contentRect: NSRect(x: originX, y: originY, width: defaultWidth, height: defaultHeight),
            styleMask: [.borderless, .nonactivatingPanel],
            backing: .buffered,
            defer: false
        )
        p.isOpaque = false
        p.backgroundColor = .clear
        p.hasShadow = false
        p.level = .floating
        p.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        p.hidesOnDeactivate = false

        let host = NSHostingView(rootView: DesktopLyricsOverlayView().environment(appModel))
        host.wantsLayer = true
        host.layer?.backgroundColor = NSColor.clear.cgColor
        p.contentView = host

        moveObserver = NotificationCenter.default.addObserver(
            forName: NSWindow.didMoveNotification,
            object: p,
            queue: .main
        ) { [weak p] _ in
            Task { @MainActor in
                guard let frame = p?.frame else { return }
                UserDefaults.standard.set(Double(frame.origin.x), forKey: DesktopLyricsPanelController.originXKey)
                UserDefaults.standard.set(Double(frame.origin.y), forKey: DesktopLyricsPanelController.originYKey)
            }
        }

        self.panel = p
    }

    private func applyLockState(_ locked: Bool) {
        guard let panel else { return }
        panel.ignoresMouseEvents = locked
        panel.isMovableByWindowBackground = !locked
    }
}

private struct DesktopLyricsOverlayView: View {
    @Environment(AppStateModel.self) private var app
    @State private var isHovered = false

    var body: some View {
        let fontSize = CGFloat(min(max(app.settings.desktopLyricFontSize, 12), 32))
        let locked = app.settings.desktopLyricLocked
        let activeLine = app.playback.activeLyricLine

        VStack(spacing: 4) {
            if isHovered && !locked {
                HStack(spacing: 12) {
                    Button { app.playPreviousTrack() } label: {
                        Image(systemName: "backward.fill")
                    }
                    Button { app.togglePlayPause() } label: {
                        Image(systemName: app.playback.isPlaying ? "pause.fill" : "play.fill")
                    }
                    Button { app.playNextTrack() } label: {
                        Image(systemName: "forward.fill")
                    }
                    Divider().frame(height: 12)
                    Button {
                        app.adjustDesktopLyricFontSize(delta: -2)
                    } label: {
                        Text("A-").font(.system(size: 11, weight: .semibold))
                    }
                    Button {
                        app.adjustDesktopLyricFontSize(delta: 2)
                    } label: {
                        Text("A+").font(.system(size: 11, weight: .semibold))
                    }
                    Divider().frame(height: 12)
                    Button {
                        app.toggleDesktopLyricsLock()
                    } label: {
                        Image(systemName: "lock.fill")
                    }
                    .help(String(localized: "desktop_lyrics.lock"))

                    Button {
                        app.toggleDesktopLyrics()
                    } label: {
                        Image(systemName: "xmark")
                    }
                }
                .buttonStyle(.plain)
                .font(.system(size: 11.5))
                .foregroundStyle(.white.opacity(0.92))
                .padding(.horizontal, 12)
                .padding(.vertical, 4)
                .background(Color.black.opacity(0.55), in: Capsule())
            }

            if let line = activeLine {
                ActiveWordLyricText(line: line, offsetMs: app.playback.lyrics.offsetMs, fontSize: fontSize)
                    .multilineTextAlignment(.center)
                    .lineLimit(1)
                    .shadow(color: .black.opacity(0.85), radius: 4, y: 1)

                if app.settings.showLyricTranslation, let trans = line.translation, !trans.isEmpty {
                    Text(trans)
                        .font(.system(size: max(11, fontSize * 0.62), weight: .medium))
                        .foregroundStyle(.white.opacity(0.88))
                        .lineLimit(1)
                        .shadow(color: .black.opacity(0.85), radius: 3, y: 1)
                }
            } else {
                Text(app.playback.currentTrack?.name ?? String(localized: "desktop_lyrics.idle"))
                    .font(.system(size: fontSize * 0.85, weight: .semibold))
                    .foregroundStyle(.white.opacity(0.85))
                    .lineLimit(1)
                    .shadow(color: .black.opacity(0.85), radius: 4, y: 1)
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(isHovered && !locked ? Color.black.opacity(0.36) : Color.clear)
        )
        .onHover { inside in
            isHovered = inside
        }
    }
}
