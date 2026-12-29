import AppKit
import SwiftUI
import XmusicCore

enum ProgressEffectKind {
    case wave
    case bars
}

extension ProgressEffect {
    func kind(for style: LiquidProgressScrubber.Style) -> ProgressEffectKind? {
        switch self {
        case .auto: return style == .dock ? .wave : .bars
        case .wave: return .wave
        case .bars: return .bars
        case .off: return nil
        }
    }
}

/// Animated replacement for the resting progress rail: a slow liquid wave or mirrored spectrum capsules.
///
/// Drawn with `CAShapeLayer`s from a display link instead of `TimelineView` + `Canvas`, which would
/// re-evaluate the SwiftUI hierarchy on every frame.
struct ProgressEffectLayer: NSViewRepresentable {
    let kind: ProgressEffectKind
    let style: LiquidProgressScrubber.Style
    let ratio: Double
    let accentColor: Color
    let trackColor: Color
    let isEngaged: Bool
    /// `false` while the hosting surface is covered (dock behind Now Playing and vice versa).
    let isSurfaceActive: Bool

    @Environment(AppStateModel.self) private var app

    func makeNSView(context: Context) -> ProgressEffectNSView {
        let model = app
        return ProgressEffectNSView(
            analyzer: model.spectrumAnalyzer,
            hasLiveSpectrum: { [weak model] in model?.hasLiveSpectrum ?? false }
        )
    }

    func updateNSView(_ nsView: ProgressEffectNSView, context: Context) {
        let fill: Color = style == .immersive ? .white.opacity(0.94) : accentColor
        nsView.update(
            kind: kind,
            isImmersive: style == .immersive,
            ratio: ratio,
            fillColor: fill.resolve(in: context.environment).cgColor,
            trackColor: trackColor.resolve(in: context.environment).cgColor,
            isEngaged: isEngaged,
            isSurfaceActive: isSurfaceActive
        )
    }

    static func dismantleNSView(_ nsView: ProgressEffectNSView, coordinator: ()) {
        nsView.tearDown()
    }
}

/// Ticks only while engaged (plus a short settle) and while its window is actually visible,
/// so paused, occluded, or minimized playback costs nothing.
final class ProgressEffectNSView: NSView {
    private static let settleSeconds: CFTimeInterval = 0.6

    private let analyzer: AudioSpectrumAnalyzer
    private let hasLiveSpectrum: () -> Bool
    private var motion = ProgressEffectMotion()

    private let trackLayer = CAShapeLayer()
    private let fillLayer = CAShapeLayer()
    /// Wave playhead dot, or the capsule the playhead is currently crossing.
    private let headLayer = CAShapeLayer()

    private var kind: ProgressEffectKind = .wave
    private var isImmersive = false
    private var ratio: Double = 0
    private var isEngaged = false
    private var isSurfaceActive = false

    private var link: CADisplayLink?
    private var lastTimestamp: CFTimeInterval?
    private var disengagedAt: CFTimeInterval = 0
    private var isConsuming = false
    private var occlusionObserver: NSObjectProtocol?

    init(analyzer: AudioSpectrumAnalyzer, hasLiveSpectrum: @escaping () -> Bool) {
        self.analyzer = analyzer
        self.hasLiveSpectrum = hasLiveSpectrum
        super.init(frame: .zero)
        wantsLayer = true
        for shape in [trackLayer, fillLayer, headLayer] {
            shape.lineCap = .round
            shape.lineJoin = .round
            layer?.addSublayer(shape)
        }
        setAccessibilityElement(false)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { nil }

    override func hitTest(_ point: NSPoint) -> NSView? { nil }

    func update(
        kind: ProgressEffectKind,
        isImmersive: Bool,
        ratio: Double,
        fillColor: CGColor,
        trackColor: CGColor,
        isEngaged: Bool,
        isSurfaceActive: Bool
    ) {
        self.kind = kind
        self.isImmersive = isImmersive
        self.ratio = ratio
        self.isSurfaceActive = isSurfaceActive
        if self.isEngaged && !isEngaged {
            disengagedAt = CACurrentMediaTime()
        }
        self.isEngaged = isEngaged

        withoutImplicitAnimations {
            let filled = kind == .bars
            trackLayer.fillColor = filled ? trackColor : nil
            trackLayer.strokeColor = filled ? nil : trackColor
            fillLayer.fillColor = filled ? fillColor : nil
            fillLayer.strokeColor = filled ? nil : fillColor
            headLayer.fillColor = fillColor
            redraw()
        }
        syncTicking()
    }

    func tearDown() {
        link?.invalidate()
        link = nil
        setConsuming(false)
        if let occlusionObserver {
            NotificationCenter.default.removeObserver(occlusionObserver)
        }
        occlusionObserver = nil
    }

    override func viewDidMoveToWindow() {
        super.viewDidMoveToWindow()
        tearDown()
        guard let window else { return }
        occlusionObserver = NotificationCenter.default.addObserver(
            forName: NSWindow.didChangeOcclusionStateNotification,
            object: window,
            queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.syncTicking() }
        }
        viewDidChangeBackingProperties()
        syncTicking()
    }

    override func viewDidChangeBackingProperties() {
        super.viewDidChangeBackingProperties()
        let scale = window?.backingScaleFactor ?? 2
        withoutImplicitAnimations {
            for shape in [trackLayer, fillLayer, headLayer] { shape.contentsScale = scale }
        }
    }

    override func layout() {
        super.layout()
        withoutImplicitAnimations { redraw() }
    }

    private func syncTicking() {
        let settling = CACurrentMediaTime() - disengagedAt < Self.settleSeconds
        let isVisible = window?.occlusionState.contains(.visible) ?? false
        let shouldTick = isVisible && isSurfaceActive && (isEngaged || settling)
        setConsuming(shouldTick)
        guard shouldTick else {
            link?.isPaused = true
            lastTimestamp = nil
            return
        }
        if link == nil {
            let newLink = displayLink(target: self, selector: #selector(tick(_:)))
            newLink.preferredFrameRateRange = CAFrameRateRange(minimum: 30, maximum: 60, preferred: 60)
            newLink.add(to: .main, forMode: .common)
            link = newLink
        }
        link?.isPaused = false
    }

    private func setConsuming(_ consuming: Bool) {
        guard consuming != isConsuming else { return }
        isConsuming = consuming
        if consuming {
            analyzer.registerConsumer()
        } else {
            analyzer.unregisterConsumer()
        }
    }

    @objc private func tick(_ sender: CADisplayLink) {
        let dt = lastTimestamp.map { min(max(sender.timestamp - $0, 0), 0.05) } ?? 0
        lastTimestamp = sender.timestamp
        motion.advance(by: dt, isEngaged: isEngaged, analyzer: hasLiveSpectrum() ? analyzer : nil)
        withoutImplicitAnimations { redraw() }
        if !isEngaged { syncTicking() }
    }

    private func withoutImplicitAnimations(_ body: () -> Void) {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        body()
        CATransaction.commit()
    }

    // MARK: - Drawing

    private func redraw() {
        guard bounds.width > 1, bounds.height > 1 else { return }
        switch kind {
        case .wave: drawWave(size: bounds.size)
        case .bars: drawBars(size: bounds.size)
        }
    }

    private func drawWave(size: CGSize) {
        let lineWidth: CGFloat = isImmersive ? 4.0 : 2.5
        let maxAmplitude: CGFloat = isImmersive ? 6.0 : 2.6
        let wavelength: Double = isImmersive ? 44 : 34
        let headRadius: CGFloat = isImmersive ? 4.5 : 3.0

        let cy = size.height / 2
        let startX = lineWidth / 2
        let endX = size.width - startX
        let head = min(max(size.width * ratio, headRadius), size.width - headRadius)

        let rail = CGMutablePath()
        let railStart = head + headRadius + lineWidth
        if railStart < endX {
            rail.move(to: CGPoint(x: railStart, y: cy))
            rail.addLine(to: CGPoint(x: endX, y: cy))
        }

        let k = 2.0 * Double.pi / wavelength
        let amplitude = maxAmplitude * motion.amplitude
        let wave = CGMutablePath()
        wave.move(to: CGPoint(x: startX, y: cy))
        var x = startX + 2
        while x < head {
            let edge = min(1, min((x - startX) / 16, (head - x) / 20))
            let envelope = edge * edge * (3 - 2 * edge)
            let theta = Double(x) * k - motion.phase
            let shape = 0.8 * sin(theta) + 0.2 * sin(theta * 0.53 + 1.1)
            wave.addLine(to: CGPoint(x: x, y: cy + amplitude * envelope * CGFloat(shape)))
            x += 2
        }
        wave.addLine(to: CGPoint(x: max(head, startX), y: cy))

        trackLayer.lineWidth = lineWidth
        trackLayer.path = rail
        fillLayer.lineWidth = lineWidth
        fillLayer.path = wave
        headLayer.opacity = 1
        headLayer.path = CGPath(
            ellipseIn: CGRect(x: head - headRadius, y: cy - headRadius, width: headRadius * 2, height: headRadius * 2),
            transform: nil
        )
    }

    private func drawBars(size: CGSize) {
        let targetPitch: CGFloat = isImmersive ? 6.5 : 5.0
        let barWidth: CGFloat = isImmersive ? 3.2 : 2.4
        let count = max(8, Int(size.width / targetPitch))
        let pitch = size.width / CGFloat(count)
        let maxHeight = size.height - 1
        let head = size.width * ratio
        let cy = size.height / 2

        let played = CGMutablePath()
        let upcoming = CGMutablePath()
        var crossing: CGPath?
        var crossingFraction: CGFloat = 0

        for i in 0..<count {
            let cx = pitch * (CGFloat(i) + 0.5)
            // Mirrored layout: bass in the middle, treble toward both ends.
            let distance = abs(2 * (Double(i) + 0.5) / Double(count) - 1)
            let height = barWidth + (maxHeight - barWidth) * motion.level(at: distance)
            let rect = CGRect(x: cx - barWidth / 2, y: cy - height / 2, width: barWidth, height: height)

            let fraction = (head - rect.minX) / barWidth
            let target = fraction >= 1 ? played : upcoming
            target.addRoundedRect(in: rect, cornerWidth: barWidth / 2, cornerHeight: barWidth / 2)
            if fraction > 0 && fraction < 1 {
                crossing = CGPath(roundedRect: rect, cornerWidth: barWidth / 2, cornerHeight: barWidth / 2, transform: nil)
                crossingFraction = fraction
            }
        }

        trackLayer.path = upcoming
        fillLayer.path = played
        headLayer.path = crossing
        headLayer.opacity = Float(crossingFraction)
    }
}

/// Frame-rate-independent wave and spectrum motion shared by both effects.
private struct ProgressEffectMotion {
    private(set) var phase: Double = 0
    /// Wave height, 0...1.
    private(set) var amplitude: CGFloat = 0
    /// Display-shaped spectrum levels, 0...1, bass first.
    private var levels = [Double](repeating: 0, count: AudioSpectrumAnalyzer.barCount)
    private var averages = [Double](repeating: 0, count: AudioSpectrumAnalyzer.barCount)
    private var bassAverage: Double = 0
    private var clock: Double = 0

    /// Interpolated level at a normalized 0 (bass) ... 1 (treble) position.
    func level(at position: Double) -> CGFloat {
        let p = min(max(position, 0), 1) * Double(levels.count - 1)
        let lower = Int(p)
        let upper = min(lower + 1, levels.count - 1)
        return CGFloat(levels[lower] + (levels[upper] - levels[lower]) * (p - Double(lower)))
    }

    /// - Parameter analyzer: `nil` when playback has no spectrum tap; a gentle fixed motion is used instead.
    mutating func advance(by dt: Double, isEngaged: Bool, analyzer: AudioSpectrumAnalyzer?) {
        guard dt > 0 else { return }
        clock += dt

        var targetAmplitude = 0.0
        var speed = 1.0
        var targets = [Double](repeating: 0, count: levels.count)

        if isEngaged, let analyzer {
            let snapshot = analyzer.sampleSpectrum()
            let averaging = 1 - exp(-dt * 1.4)
            let bass = Double(snapshot.bass)
            bassAverage += (bass - bassAverage) * averaging
            let beat = min(1, max(0, bass - bassAverage) * 4)
            targetAmplitude = min(1, 0.18 + 0.42 * bass + 0.55 * beat)
            speed = 1 + 0.5 * bass
            for i in targets.indices {
                // Loud masters keep the bass near full scale, so sustained level only fills part of the
                // capsule and movement above each bar's recent average supplies the rest.
                let tilt = 1 + 0.55 * Double(i) / Double(targets.count - 1)
                let value = min(1, Double(snapshot.bars[i]) * tilt)
                averages[i] += (value - averages[i]) * averaging
                targets[i] = min(1, 0.62 * pow(value, 1.8) + 1.5 * max(0, value - averages[i]))
            }
        } else if isEngaged {
            targetAmplitude = 0.5 + 0.12 * sin(clock * 1.3)
            for i in targets.indices {
                let x = Double(i)
                targets[i] = 0.26 + 0.12 * sin(clock * 2.1 + x * 0.55) + 0.08 * sin(clock * 3.4 - x * 0.9)
            }
        }

        let attack = 1 - exp(-dt * 28)
        let release = 1 - exp(-dt * 9)
        for i in targets.indices {
            let delta = targets[i] - levels[i]
            levels[i] += delta * (delta > 0 ? attack : release)
        }
        let amplitudeDelta = targetAmplitude - Double(amplitude)
        amplitude += CGFloat(amplitudeDelta * (1 - exp(-dt * (amplitudeDelta > 0 ? 12 : 5))))
        phase += dt * 3.2 * speed
    }
}
