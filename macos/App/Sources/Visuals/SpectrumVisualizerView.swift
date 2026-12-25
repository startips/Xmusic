import AppKit
import SwiftUI
import XmusicCore

/// Real-time 1024-pt FFT visualizer supporting `bars` and `ribbon` modes.
/// Automatically registers/unregisters as a spectrum consumer and pauses `TimelineView`
/// when not playing, occluded, miniaturized, closed, or when the app is hidden.
struct SpectrumVisualizerView: View {
    let analyzer: AudioSpectrumAnalyzer
    let mode: String
    let isPlaying: Bool
    let tint: Color

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isWindowVisible = true
    @State private var isConsumerRegistered = false

    var body: some View {
        let active = isPlaying && mode != "off" && !reduceMotion && isWindowVisible
        if mode == "off" {
            EmptyView()
        } else {
            TimelineView(.animation(minimumInterval: 1.0 / 60.0, paused: !active)) { _ in
                Canvas { context, size in
                    let snap = analyzer.sampleSpectrum()
                    let bars = snap.bars
                    guard !bars.isEmpty, size.width > 0, size.height > 0 else { return }

                    if mode == "ribbon" {
                        var path = Path()
                        let midY = size.height * 0.5
                        for i in 0..<bars.count {
                            let x = size.width * CGFloat(i) / CGFloat(max(1, bars.count - 1))
                            let amp = CGFloat(bars[i]) * (size.height * 0.44)
                            let y = midY - ((i % 2 == 0 ? 1 : -1) * amp)
                            if i == 0 {
                                path.move(to: CGPoint(x: x, y: y))
                            } else {
                                path.addLine(to: CGPoint(x: x, y: y))
                            }
                        }
                        context.stroke(
                            path,
                            with: .color(tint.opacity(0.85)),
                            style: StrokeStyle(lineWidth: 2.0, lineCap: .round, lineJoin: .round)
                        )
                    } else if mode == "ambient" {
                        let energy = bars.reduce(Float(0), +) / Float(max(1, bars.count))
                        let midY = size.height * 0.55
                        var wave = Path()
                        wave.move(to: CGPoint(x: 0, y: size.height))
                        for i in 0..<bars.count {
                            let x = size.width * CGFloat(i) / CGFloat(max(1, bars.count - 1))
                            let smoothed = CGFloat(bars[i] * 0.65 + energy * 0.35)
                            let y = max(2, midY - smoothed * size.height * 0.45)
                            wave.addLine(to: CGPoint(x: x, y: y))
                        }
                        wave.addLine(to: CGPoint(x: size.width, y: size.height))
                        wave.closeSubpath()
                        context.fill(
                            wave,
                            with: .linearGradient(
                                Gradient(colors: [tint.opacity(0.45), tint.opacity(0.05)]),
                                startPoint: CGPoint(x: size.width * 0.5, y: 0),
                                endPoint: CGPoint(x: size.width * 0.5, y: size.height)
                            )
                        )
                    } else {
                        let count = bars.count
                        let gap: CGFloat = 3
                        let barW = max(2, (size.width - CGFloat(count - 1) * gap) / CGFloat(count))
                        for i in 0..<count {
                            let h = max(3, CGFloat(bars[i]) * size.height)
                            let x = CGFloat(i) * (barW + gap)
                            let rect = CGRect(x: x, y: size.height - h, width: barW, height: h)
                            let rounded = Path(roundedRect: rect, cornerRadius: barW * 0.5)
                            context.fill(rounded, with: .color(tint.opacity(0.38 + 0.62 * Double(bars[i]))))
                        }
                    }
                }
            }
            .background(
                WindowVisibilityObserverView { visible in
                    isWindowVisible = visible
                    syncConsumer(shouldRegister: isPlaying && mode != "off" && !reduceMotion && visible)
                }
            )
            .onAppear { syncConsumer(shouldRegister: active) }
            .onChange(of: active) { _, next in syncConsumer(shouldRegister: next) }
            .onDisappear { syncConsumer(shouldRegister: false) }
        }
    }

    private func syncConsumer(shouldRegister: Bool) {
        if shouldRegister && !isConsumerRegistered {
            isConsumerRegistered = true
            analyzer.registerConsumer()
        } else if !shouldRegister && isConsumerRegistered {
            isConsumerRegistered = false
            analyzer.unregisterConsumer()
        }
    }
}

private final class VisibilityObservingNSView: NSView {
    var onVisibilityChanged: ((Bool) -> Void)?
    private var windowObservers: [NSObjectProtocol] = []
    private var appObservers: [NSObjectProtocol] = []
    private var lastReported: Bool?

    override func viewWillMove(toWindow newWindow: NSWindow?) {
        super.viewWillMove(toWindow: newWindow)
        clearWindowObservers()
        if newWindow == nil {
            clearAppObservers()
            report(false)
        }
    }

    override func viewDidMoveToWindow() {
        super.viewDidMoveToWindow()
        guard let window else {
            report(false)
            return
        }
        installObservers(for: window)
        refreshVisibility()
    }

    func tearDown() {
        clearWindowObservers()
        clearAppObservers()
    }

    private func installObservers(for window: NSWindow) {
        clearWindowObservers()
        let nc = NotificationCenter.default
        let windowNames: [Notification.Name] = [
            NSWindow.didChangeOcclusionStateNotification,
            NSWindow.didMiniaturizeNotification,
            NSWindow.didDeminiaturizeNotification,
            NSWindow.willCloseNotification,
        ]
        for name in windowNames {
            let isClose = (name == NSWindow.willCloseNotification)
            windowObservers.append(nc.addObserver(forName: name, object: window, queue: .main) { [weak self] _ in
                Task { @MainActor in
                    if isClose {
                        self?.report(false)
                    } else {
                        self?.refreshVisibility()
                    }
                }
            })
        }
        if appObservers.isEmpty {
            appObservers.append(nc.addObserver(forName: NSApplication.didHideNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor in self?.report(false) }
            })
            appObservers.append(nc.addObserver(forName: NSApplication.didUnhideNotification, object: nil, queue: .main) { [weak self] _ in
                Task { @MainActor in self?.refreshVisibility() }
            })
        }
    }

    private func refreshVisibility() {
        guard let window else {
            report(false)
            return
        }
        let visible = !NSApp.isHidden && window.isVisible && !window.isMiniaturized && window.occlusionState.contains(.visible)
        report(visible)
    }

    private func report(_ visible: Bool) {
        guard lastReported != visible else { return }
        lastReported = visible
        onVisibilityChanged?(visible)
    }

    private func clearWindowObservers() {
        let nc = NotificationCenter.default
        for obs in windowObservers { nc.removeObserver(obs) }
        windowObservers.removeAll()
    }

    private func clearAppObservers() {
        let nc = NotificationCenter.default
        for obs in appObservers { nc.removeObserver(obs) }
        appObservers.removeAll()
    }
}

private struct WindowVisibilityObserverView: NSViewRepresentable {
    let onVisibilityChanged: (Bool) -> Void

    func makeNSView(context: Context) -> VisibilityObservingNSView {
        let view = VisibilityObservingNSView()
        view.onVisibilityChanged = onVisibilityChanged
        return view
    }

    func updateNSView(_ nsView: VisibilityObservingNSView, context: Context) {
        nsView.onVisibilityChanged = onVisibilityChanged
    }

    static func dismantleNSView(_ nsView: VisibilityObservingNSView, coordinator: ()) {
        nsView.tearDown()
    }
}
