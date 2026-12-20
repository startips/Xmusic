import SwiftUI
import XmusicCore

/// Real-time 1024-pt FFT visualizer supporting `bars` and `ribbon` modes.
/// Automatically registers/unregisters as a spectrum consumer and pauses `TimelineView` when not playing or hidden.
struct SpectrumVisualizerView: View {
    let analyzer: AudioSpectrumAnalyzer
    let mode: String
    let isPlaying: Bool
    let tint: Color

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let active = isPlaying && mode != "off" && !reduceMotion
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
            .onAppear { analyzer.registerConsumer() }
            .onDisappear { analyzer.unregisterConsumer() }
        }
    }
}
