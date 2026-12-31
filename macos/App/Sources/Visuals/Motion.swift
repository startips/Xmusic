import AppKit
import SwiftUI
import XmusicCore

/// Central motion tokens. Controls may bounce; content (rows, body text, full-bleed surfaces) stays steady.
///
/// `lively` overshoots visibly, `calm` barely does, and the system Reduce Motion setting
/// replaces both with short fades and no scaling.
@MainActor
enum Motion {
    private(set) static var style: InterfaceMotion = .lively
    private(set) static var isReduced = NSWorkspace.shared.accessibilityDisplayShouldReduceMotion
    private static var observer: NSObjectProtocol?

    static var isLively: Bool { !isReduced && style == .lively }

    static func apply(_ next: InterfaceMotion) {
        style = next
        guard observer == nil else { return }
        observer = NSWorkspace.shared.notificationCenter.addObserver(
            forName: NSWorkspace.accessibilityDisplayOptionsDidChangeNotification,
            object: nil,
            queue: .main
        ) { _ in
            MainActor.assumeIsolated {
                isReduced = NSWorkspace.shared.accessibilityDisplayShouldReduceMotion
            }
        }
    }

    // MARK: Animations

    /// Button release.
    static var press: Animation { spring(lively: (0.30, 0.50), calm: (0.22, 0.80)) }
    /// Things appearing: toast, palette, cards, icons.
    static var pop: Animation { spring(lively: (0.36, 0.62), calm: (0.28, 0.84)) }
    /// Pointer hover on standalone controls.
    static var hover: Animation { spring(lively: (0.28, 0.65), calm: (0.22, 0.80)) }
    /// Selection pills and reordering.
    static var glide: Animation { spring(lively: (0.36, 0.70), calm: (0.28, 0.84)) }
    /// Hover highlight in dense lists; deliberately identical in both styles.
    static var row: Animation { spring(lively: (0.24, 0.80), calm: (0.24, 0.80)) }
    /// Artwork play/pause breathing.
    static var breath: Animation { spring(lively: (0.50, 0.58), calm: (0.45, 0.82)) }
    /// Active lyric line focus.
    static var lyric: Animation { spring(lively: (0.44, 0.64), calm: (0.42, 0.90)) }
    /// Artwork travelling from the dock into Now Playing, and back.
    static var coverOpen: Animation { spring(lively: (0.46, 0.80), calm: (0.40, 0.94)) }
    static var coverClose: Animation { spring(lively: (0.40, 0.88), calm: (0.36, 0.96)) }
    /// Now Playing text and controls settling in behind the artwork.
    static var contentIn: Animation { spring(lively: (0.42, 0.82), calm: (0.38, 0.94)) }
    /// Directional content swaps when switching platforms, tabs, or filters.
    static var swap: Animation { spring(lively: (0.30, 0.84), calm: (0.24, 0.92)) }
    /// Slower, high-damping swap for dense bars, leaderboard tabs, and playlist headers.
    static var gentleSwap: Animation { spring(lively: (0.46, 0.94), calm: (0.36, 0.96)) }
    /// Subtle page cross-fade for main sidebar navigation and settings panes.
    static var pageFade: Animation { .easeOut(duration: 0.16) }
    static var fade: Animation { .easeOut(duration: 0.22) }

    private static func spring(lively: (Double, Double), calm: (Double, Double)) -> Animation {
        if isReduced { return .easeOut(duration: 0.16) }
        let (response, damping) = style == .lively ? lively : calm
        return .spring(response: response, dampingFraction: damping)
    }

    /// Scales a deviation from 1.0: full in `lively`, softened in `calm`, none under Reduce Motion.
    static func scale(_ value: CGFloat) -> CGFloat {
        if isReduced { return 1 }
        return style == .lively ? value : 1 + (value - 1) * 0.35
    }

    /// Scales an angular offset in degrees: full in `lively`, softened in `calm`, none under Reduce Motion.
    static func degrees(_ value: Double) -> Double {
        if isReduced { return 0 }
        return style == .lively ? value : value * 0.35
    }

    // MARK: Transitions

    static var symbolSwap: ContentTransition {
        isReduced ? .opacity : .symbolEffect(.replace)
    }

    /// New content slides in along the skip direction. Removal is direction-neutral because the outgoing
    /// view keeps the transition it was created with.
    static func trackSwap(direction: Int, distance: CGFloat) -> AnyTransition {
        if isReduced { return .opacity }
        return .asymmetric(
            insertion: .offset(x: CGFloat(direction) * distance)
                .combined(with: .scale(scale: scale(0.80)))
                .combined(with: .opacity),
            // Leaves faster than the new content arrives so overlapping titles never read as a smear.
            removal: .scale(scale: scale(0.86)).combined(with: .opacity).animation(.easeOut(duration: 0.10))
        )
    }

    static var toast: AnyTransition {
        if isReduced { return .opacity }
        return .offset(y: -36).combined(with: .scale(scale: scale(0.80), anchor: .top)).combined(with: .opacity)
    }

    static var lyricLine: AnyTransition {
        if isReduced { return .opacity }
        return .asymmetric(
            insertion: .offset(y: 12).combined(with: .opacity),
            removal: .offset(y: -10).combined(with: .opacity).animation(.easeOut(duration: 0.10))
        )
    }

    /// Fast-out, delayed gentle-in opacity transition so outgoing text clears before incoming text appears.
    static var crispPageFade: AnyTransition {
        .asymmetric(
            insertion: .opacity.animation(.easeOut(duration: isReduced ? 0.16 : 0.24).delay(0.05)),
            removal: .opacity.animation(.easeOut(duration: 0.06))
        )
    }

    /// Directional horizontal glide + cross-fade for platform/tab text bars and summary strips.
    /// Outgoing text vanishes briskly while incoming text glides in gently to avoid overlapping glyphs.
    static func slideSwap(direction: Int, distance: CGFloat = 16) -> AnyTransition {
        if isReduced { return crispPageFade }
        let sign: CGFloat = direction < 0 ? -1 : 1
        let dx = sign * (style == .lively ? distance : distance * 0.45)
        return .asymmetric(
            insertion: .offset(x: dx).combined(with: .opacity).animation(swap.delay(0.055)),
            removal: .opacity.animation(.easeOut(duration: 0.065))
        )
    }

    /// Gentler horizontal cross-glide for leaderboards: crisp exit, unhurried entrance.
    static func gentleSlideSwap(direction: Int, distance: CGFloat = 12) -> AnyTransition {
        if isReduced { return crispPageFade }
        let sign: CGFloat = direction < 0 ? -1 : 1
        let dx = sign * (style == .lively ? distance : distance * 0.45)
        return .asymmetric(
            insertion: .offset(x: dx).combined(with: .opacity).animation(gentleSwap.delay(0.065)),
            removal: .opacity.animation(.easeOut(duration: 0.065))
        )
    }

    /// Soft vertical cross-glide matching sidebar list order when switching playlists.
    /// Outgoing title clears immediately before the incoming title settles in gently.
    static func gentleVerticalSwap(direction: Int, distance: CGFloat = 12) -> AnyTransition {
        if isReduced { return crispPageFade }
        let sign: CGFloat = direction < 0 ? -1 : 1
        let dy = sign * (style == .lively ? distance : distance * 0.45)
        return .asymmetric(
            insertion: .offset(y: dy).combined(with: .opacity).animation(gentleSwap.delay(0.065)),
            removal: .opacity.animation(.easeOut(duration: 0.065))
        )
    }

    /// Gentle scale + fade dissolve for hero playlist artwork swaps.
    static var gentleCoverSwap: AnyTransition {
        if isReduced { return crispPageFade }
        return .asymmetric(
            insertion: .scale(scale: scale(0.95)).combined(with: .opacity).animation(gentleSwap.delay(0.05)),
            removal: .opacity.animation(.easeOut(duration: 0.075))
        )
    }

    /// Subtle upward settle + fade for newly switched track lists or filtered sections.
    static func softRise(distance: CGFloat = 8) -> AnyTransition {
        if isReduced { return crispPageFade }
        let dy: CGFloat = style == .lively ? distance : distance * 0.4
        return .asymmetric(
            insertion: .offset(y: dy).combined(with: .opacity).animation(gentleSwap.delay(0.06)),
            removal: .opacity.animation(.easeOut(duration: 0.065))
        )
    }
}

/// Plain button that squeezes on press and springs back on release.
struct BouncyButtonStyle: ButtonStyle {
    var pressedScale: CGFloat = 0.86
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        let pressed = configuration.isPressed
        configuration.label
            .scaleEffect(pressed ? Motion.scale(pressedScale) : 1)
            .opacity(isEnabled ? (pressed && Motion.isReduced ? 0.7 : 1) : 0.5)
            .animation(pressed ? .easeOut(duration: 0.08) : Motion.press, value: pressed)
    }
}

// MARK: - Like burst

/// Identifies whose like state is shown, so skipping to an already-liked track does not celebrate.
struct LikeState: Equatable {
    let trackId: String?
    let isLiked: Bool
}

private struct LikeBurstModifier: ViewModifier {
    let state: LikeState?
    let radius: CGFloat
    @State private var burstCount = 0

    private struct Frame {
        var scale: CGFloat = 1
        var progress: CGFloat = 0
    }

    func body(content: Content) -> some View {
        let showsSparks = Motion.isLively
        content
            .keyframeAnimator(initialValue: Frame(), trigger: burstCount) { view, frame in
                view
                    .scaleEffect(frame.scale)
                    .overlay {
                        if showsSparks && frame.progress > 0 && frame.progress < 1 {
                            LikeSparks(progress: frame.progress, radius: radius)
                        }
                    }
            } keyframes: { _ in
                KeyframeTrack(\.scale) {
                    CubicKeyframe(Motion.scale(0.70), duration: 0.09)
                    CubicKeyframe(Motion.scale(1.32), duration: 0.14)
                    SpringKeyframe(1, duration: 0.45, spring: Spring(response: 0.30, dampingRatio: 0.42))
                }
                KeyframeTrack(\.progress) {
                    LinearKeyframe(0, duration: 0.10)
                    CubicKeyframe(1, duration: 0.46)
                }
            }
            .onChange(of: state) { old, new in
                guard let old, let new, old.trackId == new.trackId, !old.isLiked, new.isLiked, !Motion.isReduced else { return }
                burstCount += 1
            }
    }
}

private struct LikeSparks: View {
    let progress: CGFloat
    let radius: CGFloat

    var body: some View {
        ZStack {
            ForEach(0..<8, id: \.self) { i in
                let angle = Double(i) / 8 * 2 * .pi - .pi / 2
                let distance = radius * (0.55 + 0.65 * progress)
                Circle()
                    .fill(i.isMultiple(of: 2) ? Color.red : Color.pink.opacity(0.8))
                    .frame(width: 3.2, height: 3.2)
                    .scaleEffect(1.15 - progress)
                    .offset(x: cos(angle) * distance, y: sin(angle) * distance)
            }
        }
        .opacity(Double(1 - progress * progress))
        .allowsHitTesting(false)
    }
}

// MARK: - Jelly selection pill

/// Stretches a freshly matched selection pill along its travel axis, then squashes it on arrival.
private struct JellyModifier: ViewModifier {
    let axis: Axis
    @State private var trigger = 0

    func body(content: Content) -> some View {
        content
            .keyframeAnimator(initialValue: CGFloat(0), trigger: trigger) { view, stretch in
                let along = 1 + stretch * (axis == .horizontal ? 0.16 : 0.30)
                let across = 1 - stretch * (axis == .horizontal ? 0.14 : 0.05)
                view.scaleEffect(
                    x: axis == .horizontal ? along : across,
                    y: axis == .horizontal ? across : along
                )
            } keyframes: { _ in
                KeyframeTrack {
                    CubicKeyframe(1, duration: 0.11)
                    CubicKeyframe(-0.45, duration: 0.15)
                    SpringKeyframe(0, duration: 0.40, spring: Spring(response: 0.26, dampingRatio: 0.45))
                }
            }
            .onAppear {
                if Motion.isLively { trigger += 1 }
            }
    }
}

// MARK: - Staggered entrance

/// Lets only the first screenful of a newly loaded batch animate in; cards revealed later by scrolling
/// or by returning to the same batch appear immediately.
@MainActor
final class EntranceGate {
    private static let window: CFTimeInterval = 0.5
    private var batch: String?
    private var openedAt: CFTimeInterval = 0

    /// Call while building the batch; keyed by its first item so appended pages do not replay it.
    func isOpen(for key: String?) -> Bool {
        guard let key else { return false }
        if key != batch {
            batch = key
            openedAt = CACurrentMediaTime()
        }
        return CACurrentMediaTime() - openedAt < Self.window
    }
}

private struct PopInModifier: ViewModifier {
    let delay: Double
    @State private var isShown: Bool

    init(isActive: Bool, delay: Double) {
        self.delay = delay
        _isShown = State(initialValue: !isActive || Motion.isReduced)
    }

    func body(content: Content) -> some View {
        content
            .scaleEffect(isShown ? 1 : Motion.scale(0.78))
            .offset(y: isShown || !Motion.isLively ? 0 : 22)
            .opacity(isShown ? 1 : 0)
            .onAppear {
                guard !isShown else { return }
                withAnimation(Motion.pop.delay(delay)) { isShown = true }
            }
    }
}

extension View {
    func likeBurst(_ state: LikeState?, radius: CGFloat) -> some View {
        modifier(LikeBurstModifier(state: state, radius: radius))
    }

    func jelly(_ axis: Axis) -> some View {
        modifier(JellyModifier(axis: axis))
    }

    func popIn(isActive: Bool, index: Int) -> some View {
        modifier(PopInModifier(isActive: isActive && index < 15, delay: Double(index) * 0.035))
    }
}

// MARK: - Growing stats

/// Runs its content from 0 to 1 once on appearance, for bars that grow into place.
struct GrowIn<Content: View>: View {
    var delay: Double = 0
    @ViewBuilder let content: (CGFloat) -> Content
    @State private var isGrown = false

    var body: some View {
        content(isGrown || Motion.isReduced ? 1 : 0)
            .onAppear {
                withAnimation(Motion.pop.delay(delay)) { isGrown = true }
            }
    }
}

/// Rolls digits up from zero on appearance and between later values.
struct RollingNumberText: View {
    let value: Int64
    let format: (Int64) -> String
    @State private var shown: Int64 = 0

    var body: some View {
        Text(format(Motion.isReduced ? value : shown))
            .contentTransition(.numericText(value: Double(shown)))
            .onAppear {
                withAnimation(.snappy(duration: 0.55)) { shown = value }
            }
            .onChange(of: value) { _, next in
                withAnimation(.snappy(duration: 0.35)) { shown = next }
            }
    }
}
