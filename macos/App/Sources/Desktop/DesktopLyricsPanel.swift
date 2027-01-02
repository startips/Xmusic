import AppKit
import SwiftUI
import XmusicCore

/// Borderless, click-through-capable floating Desktop Lyrics `NSPanel` (`⌘⇧L`).
/// Supports smooth screen-coordinate dragging anywhere on the panel when unlocked,
/// and true click-through (`ignoresMouseEvents = true`) when locked.
@MainActor
final class DesktopLyricsPanelController {
    nonisolated private static let originXKey = "xmusic.desktopLyrics.originX"
    nonisolated private static let originYKey = "xmusic.desktopLyrics.originY"

    private var panel: NSPanel?
    private weak var appModel: AppStateModel?
    private var dragStartMouse: NSPoint?
    private var dragStartOrigin: NSPoint?
    private var screenObserver: NSObjectProtocol?

    func attach(appModel: AppStateModel) {
        self.appModel = appModel
        if screenObserver == nil {
            screenObserver = NotificationCenter.default.addObserver(
                forName: NSApplication.didChangeScreenParametersNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                Task { @MainActor in self?.clampPanelToScreens() }
            }
        }
        sync(enabled: appModel.settings.desktopLyricEnabled, locked: appModel.settings.desktopLyricLocked)
    }

    func sync(enabled: Bool, locked: Bool) {
        if enabled {
            ensurePanel()
            attachHostingViewIfNeeded()
            applyLockState(locked)
            clampPanelToScreens()
            panel?.orderFrontRegardless()
        } else {
            panel?.orderOut(nil)
            // Detach SwiftUI hosting tree so hidden panel stops subscribing to high-frequency progress ticks.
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
        guard let panel, !panel.ignoresMouseEvents else { return }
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
        let clamped = Self.clampedOrigin(for: panel.frame, visibleScreenFrames: screens)
        if clamped != panel.frame.origin {
            panel.setFrameOrigin(clamped)
        }
    }

    static func clampedOrigin(for frame: NSRect, visibleScreenFrames: [NSRect]) -> NSPoint {
        guard !visibleScreenFrames.isEmpty else { return frame.origin }
        let targetScreen = visibleScreenFrames.first { $0.intersects(frame) }
            ?? visibleScreenFrames.min(by: {
                let d0 = hypot(frame.midX - $0.midX, frame.midY - $0.midY)
                let d1 = hypot(frame.midX - $1.midX, frame.midY - $1.midY)
                return d0 < d1
            })!
        let maxX = max(targetScreen.minX, targetScreen.maxX - frame.width)
        let maxY = max(targetScreen.minY, targetScreen.maxY - frame.height)
        return NSPoint(
            x: min(max(frame.origin.x, targetScreen.minX), maxX),
            y: min(max(frame.origin.y, targetScreen.minY), maxY)
        )
    }

    private func ensurePanel() {
        guard panel == nil else { return }

        let defaultWidth: CGFloat = 680
        let defaultHeight: CGFloat = 118
        let screens = NSScreen.screens.map(\.visibleFrame)
        let screenFrame = NSScreen.main?.visibleFrame ?? screens.first ?? NSRect(x: 0, y: 0, width: 1440, height: 900)
        let savedX = UserDefaults.standard.object(forKey: Self.originXKey) as? Double
        let savedY = UserDefaults.standard.object(forKey: Self.originYKey) as? Double
        let rawOrigin = NSPoint(
            x: savedX.map { CGFloat($0) } ?? (screenFrame.midX - defaultWidth / 2),
            y: savedY.map { CGFloat($0) } ?? (screenFrame.minY + 64)
        )
        let initialOrigin = screens.isEmpty
            ? rawOrigin
            : Self.clampedOrigin(
                for: NSRect(origin: rawOrigin, size: NSSize(width: defaultWidth, height: defaultHeight)),
                visibleScreenFrames: screens
            )

        let p = NSPanel(
            contentRect: NSRect(origin: initialOrigin, size: NSSize(width: defaultWidth, height: defaultHeight)),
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
        p.acceptsMouseMovedEvents = true
        p.contentView = NSView()
        self.panel = p
    }

    private func attachHostingViewIfNeeded() {
        guard let panel, let appModel else { return }
        if panel.contentView is NSHostingView<AnyView> { return }
        let host = NSHostingView(
            rootView: AnyView(
                DesktopLyricsOverlayView(
                    onDragChanged: { [weak self] in self?.handleDragChanged() },
                    onDragEnded: { [weak self] in self?.handleDragEnded() }
                )
                .environment(appModel)
            )
        )
        host.wantsLayer = true
        host.layer?.backgroundColor = NSColor.clear.cgColor
        panel.contentView = host
    }

    private func applyLockState(_ locked: Bool) {
        guard let panel else { return }
        panel.ignoresMouseEvents = locked
        panel.isMovableByWindowBackground = false
        if locked {
            dragStartMouse = nil
            dragStartOrigin = nil
        }
    }
}

private struct DesktopLyricsOverlayView: View {
    @Environment(AppStateModel.self) private var app
    let onDragChanged: () -> Void
    let onDragEnded: () -> Void
    @State private var isHovered = false

    var body: some View {
        let fontSize = CGFloat(min(max(app.settings.desktopLyricFontSize, 12), 32))
        let locked = app.settings.desktopLyricLocked
        let activeLine = app.playback.activeLyricLine

        VStack(spacing: 4) {
            if isHovered && !locked {
                HStack(spacing: 4) {
                    Image(systemName: "line.3.horizontal")
                        .font(.system(size: 11))
                        .foregroundStyle(.white.opacity(0.65))
                        .padding(.horizontal, 4)
                    DesktopLyricToolbarButton {
                        app.playPreviousTrack()
                    } label: {
                        Image(systemName: "backward.fill")
                    }
                    DesktopLyricToolbarButton {
                        app.togglePlayPause()
                    } label: {
                        Image(systemName: app.playback.isPlaying ? "pause.fill" : "play.fill")
                    }
                    DesktopLyricToolbarButton {
                        app.playNextTrack()
                    } label: {
                        Image(systemName: "forward.fill")
                    }
                    Divider().frame(height: 12).padding(.horizontal, 2)
                    DesktopLyricToolbarButton {
                        app.adjustDesktopLyricFontSize(delta: -2)
                    } label: {
                        Text("A-").font(.system(size: 11, weight: .semibold))
                    }
                    DesktopLyricToolbarButton {
                        app.adjustDesktopLyricFontSize(delta: 2)
                    } label: {
                        Text("A+").font(.system(size: 11, weight: .semibold))
                    }
                    Divider().frame(height: 12).padding(.horizontal, 2)
                    DesktopLyricToolbarButton {
                        app.toggleDesktopLyricsLock()
                    } label: {
                        Image(systemName: "lock.fill")
                    }
                    .help(String(localized: "desktop_lyrics.lock"))

                    DesktopLyricToolbarButton {
                        app.toggleDesktopLyrics()
                    } label: {
                        Image(systemName: "xmark")
                    }
                }
                .font(.system(size: 11.5))
                .foregroundStyle(.white.opacity(0.94))
                .padding(.horizontal, 8)
                .padding(.vertical, 3)
                .softGlass(.immersive, in: Capsule(style: .continuous))
            }

            ZStack {
                if let line = activeLine {
                    VStack(spacing: 4) {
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
                    }
                    .id(line.id)
                    .transition(Motion.lyricLine)
                } else {
                    Text(app.playback.currentTrack?.name ?? String(localized: "desktop_lyrics.idle"))
                        .font(.system(size: fontSize * 0.85, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.85))
                        .lineLimit(1)
                        .shadow(color: .black.opacity(0.85), radius: 4, y: 1)
                        .transition(Motion.lyricLine)
                }
            }
            .animation(Motion.lyric, value: activeLine?.id)
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background {
            if !locked && isHovered {
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .fill(Color.black.opacity(0.32))
            } else {
                // Non-zero hit alpha (0.02) when unlocked ensures macOS WindowServer delivers hover & drag events reliably.
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .fill(locked ? Color.clear : Color.black.opacity(0.02))
            }
        }
        .contentShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        .onHover { inside in
            isHovered = inside
        }
        .gesture(
            DragGesture(minimumDistance: 2)
                .onChanged { _ in onDragChanged() }
                .onEnded { _ in onDragEnded() }
        )
    }
}

private struct DesktopLyricToolbarButton<Label: View>: View {
    let action: () -> Void
    @ViewBuilder let label: () -> Label

    @State private var isHovered = false

    var body: some View {
        Button(action: action) {
            label()
                .frame(minWidth: 24, minHeight: 22)
                .padding(.horizontal, 3)
                .background(
                    Capsule(style: .continuous)
                        .fill(Color.white.opacity(isHovered ? 0.20 : 0.0))
                )
                .scaleEffect(isHovered ? Motion.scale(1.08) : 1.0)
                .contentShape(Capsule(style: .continuous))
        }
        .buttonStyle(BouncyButtonStyle())
        .onHover { isHovered = $0 }
        .animation(Motion.hover, value: isHovered)
    }
}
