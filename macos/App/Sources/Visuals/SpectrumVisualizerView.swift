import AppKit
import SwiftUI
import XmusicCore

/// Real-time 1024-pt FFT visualizer supporting `bars`, `ribbon`, and `ambient` modes.
/// Positioned cleanly as a full-width ambient layer along the bottom edge of Now Playing
/// (never stacked above the progress scrubber!) so it never mimics a second progress bar.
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
        if mode == "off" || mode == "ambient" {
            EmptyView()
        } else {
            TimelineView(.animation(minimumInterval: 1.0 / 60.0, paused: !active)) { _ in
                Canvas { context, size in
                    let snap = analyzer.sampleSpectrum()
                    let bars = snap.bars
                    guard !bars.isEmpty, size.width > 0, size.height > 0 else { return }

                    if mode == "ribbon" {
                        // Smooth full-width dual silk ribbons along bottom edge
                        let points = bars.count
                        var upper = Path()
                        var fillPath = Path()
                        let baseline = size.height
                        fillPath.move(to: CGPoint(x: 0, y: baseline))
                        for i in 0..<points {
                            let x = size.width * CGFloat(i) / CGFloat(max(1, points - 1))
                            let prev = bars[max(0, i - 1)]
                            let curr = bars[i]
                            let next = bars[min(points - 1, i + 1)]
                            let smooth = CGFloat((prev + curr * 2 + next) * 0.25)
                            let y = max(4, baseline - (6 + smooth * (size.height - 10)))
                            if i == 0 {
                                upper.move(to: CGPoint(x: x, y: y))
                            } else {
                                let prevX = size.width * CGFloat(i - 1) / CGFloat(max(1, points - 1))
                                let midX = (prevX + x) * 0.5
                                upper.addQuadCurve(to: CGPoint(x: x, y: y), control: CGPoint(x: midX, y: y))
                            }
                            fillPath.addLine(to: CGPoint(x: x, y: y))
                        }
                        fillPath.addLine(to: CGPoint(x: size.width, y: baseline))
                        fillPath.closeSubpath()

                        context.fill(
                            fillPath,
                            with: .linearGradient(
                                Gradient(colors: [tint.opacity(0.22), tint.opacity(0.02)]),
                                startPoint: CGPoint(x: size.width * 0.5, y: 0),
                                endPoint: CGPoint(x: size.width * 0.5, y: size.height)
                            )
                        )
                        context.stroke(
                            upper,
                            with: .color(tint.opacity(0.42)),
                            style: StrokeStyle(lineWidth: 1.8, lineCap: .round, lineJoin: .round)
                        )
                    } else {
                        // Subtle glass bottom-edge frequency bars (low-contrast ambient rhythm)
                        let count = bars.count
                        let gap: CGFloat = 5
                        let barW = max(2.5, (size.width - CGFloat(count - 1) * gap) / CGFloat(count))
                        for i in 0..<count {
                            let norm = CGFloat(bars[i])
                            let h = max(2.5, norm * (size.height - 4))
                            let x = CGFloat(i) * (barW + gap)
                            let rect = CGRect(x: x, y: size.height - h, width: barW, height: h)
                            let rounded = Path(roundedRect: rect, cornerRadius: barW * 0.5)
                            context.fill(
                                rounded,
                                with: .linearGradient(
                                    Gradient(colors: [
                                        tint.opacity(0.18 + 0.36 * Double(norm)),
                                        tint.opacity(0.04)
                                    ]),
                                    startPoint: CGPoint(x: x, y: size.height - h),
                                    endPoint: CGPoint(x: x, y: size.height)
                                )
                            )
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
            .allowsHitTesting(false)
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

/// Real-time FFT bass-energy breathing aura rendered directly behind the Now Playing
/// album artwork when `visualizerMode == "ambient"` (zero extra UI chrome).
struct CoverBeatAuraView: View {
    let analyzer: AudioSpectrumAnalyzer
    let color: Color
    let isPlaying: Bool
    let enabled: Bool

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isWindowVisible = true
    @State private var isConsumerRegistered = false

    var body: some View {
        let active = enabled && isPlaying && !reduceMotion && isWindowVisible
        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: !active)) { _ in
            let energy: Double = {
                guard active else { return 0.0 }
                let bars = analyzer.sampleSpectrum().bars
                guard !bars.isEmpty else { return 0.0 }
                let lowSlice = bars.prefix(6)
                let avg = lowSlice.reduce(Float(0), +) / Float(lowSlice.count)
                return min(1.0, max(0.0, Double(avg)))
            }()

            Circle()
                .fill(
                    RadialGradient(
                        colors: [
                            color.opacity(0.32 + 0.34 * energy),
                            color.opacity(0.10 + 0.14 * energy),
                            Color.clear
                        ],
                        center: .center,
                        startRadius: 20,
                        endRadius: 220
                    )
                )
                .scaleEffect(1.0 + 0.18 * energy)
                .blur(radius: 24)
        }
        .background(
            WindowVisibilityObserverView { visible in
                isWindowVisible = visible
                syncConsumer(shouldRegister: enabled && isPlaying && !reduceMotion && visible)
            }
        )
        .onAppear { syncConsumer(shouldRegister: active) }
        .onChange(of: active) { _, next in syncConsumer(shouldRegister: next) }
        .onDisappear { syncConsumer(shouldRegister: false) }
        .allowsHitTesting(false)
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
