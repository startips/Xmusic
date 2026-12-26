import SwiftUI
import XmusicCore

/// Central macOS 26 Tahoe Liquid Glass design tokens & native SwiftUI components
/// following Plan A: Pure Apple Music Tahoe aesthetics (airy translucency, restrained chrome,
/// concentric geometry, Hero artwork with `.backgroundExtensionEffect()`, and floating glass islands).
enum LiquidGlassMetrics {
    /// Bottom clearance added inside scrollable content so rows glide seamlessly beneath
    /// the floating Liquid Glass Player Island and never get trapped at the end of a scroll.
    static let floatingDockScrollClearance: CGFloat = 104
    static let pageHorizontalPadding: CGFloat = 28
    static let heroCoverSize: CGFloat = 164
    static let heroCornerRadius: CGFloat = 18
    static let cardCornerRadius: CGFloat = 16
    static let dockHeight: CGFloat = 68
    static let dockMaxWidth: CGFloat = 780
}

/// Tracks whether the pointer is currently inside a top-layer floating island/overlay
/// (e.g. Floating Player Dock, Command Palette, Now Playing) so underlying ScrollView
/// rows and cards suppress their hover highlight and never bleed through.
@Observable
@MainActor
final class HoverOcclusionModel {
    var isOverDock: Bool = false
    var isOverModal: Bool = false

    var isBackgroundOccluded: Bool {
        isOverDock || isOverModal
    }
}

/// Crisp SwiftUI vector rotating arc spinner that respects exact foreground color regardless
/// of macOS dark/light appearance (avoids AppKit NSProgressIndicator white-on-white bug).
struct LiquidLoadingSpinner: View {
    var color: Color = .primary
    var size: CGFloat = 18
    var lineWidth: CGFloat = 2.4

    @State private var isSpinning = false

    var body: some View {
        ZStack {
            Circle()
                .stroke(color.opacity(0.18), lineWidth: lineWidth)
            Circle()
                .trim(from: 0.06, to: 0.72)
                .stroke(color, style: StrokeStyle(lineWidth: lineWidth, lineCap: .round))
                .rotationEffect(.degrees(isSpinning ? 360 : 0))
                .animation(.linear(duration: 0.85).repeatForever(autoreverses: false), value: isSpinning)
        }
        .frame(width: size, height: size)
        .onAppear { isSpinning = true }
    }
}

/// Shared sliding capsule background used with `@Namespace` + `.matchedGeometryEffect`
/// so hover & selection pills glide fluidly from one menu item to another.
struct SlidingCapsuleHighlight: View {
    enum Kind {
        case hover
        case selected(Color)
    }

    let kind: Kind
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        switch kind {
        case .hover:
            Capsule(style: .continuous)
                .fill(colorScheme == .dark ? Color.white.opacity(0.09) : Color.black.opacity(0.055))
                .overlay(
                    Capsule(style: .continuous)
                        .strokeBorder(
                            colorScheme == .dark ? Color.white.opacity(0.12) : Color.black.opacity(0.07),
                            lineWidth: 0.6
                        )
                )
        case .selected(let accent):
            Capsule(style: .continuous)
                .fill(accent.opacity(colorScheme == .dark ? 0.22 : 0.14))
                .overlay(
                    Capsule(style: .continuous)
                        .strokeBorder(accent.opacity(colorScheme == .dark ? 0.34 : 0.24), lineWidth: 0.7)
                )
        }
    }
}

/// Atmospheric Apple Music Tahoe top hero wash that softly extends artwork color
/// underneath the floating macOS 26 Liquid Glass sidebar and toolbar via `.backgroundExtensionEffect()`.
///
/// Performance note: downsamples artwork to 64px and rasterizes the blur inside `.drawingGroup()`
/// without a per-frame `GeometryReader`, keeping sidebar collapse/expand animations locked at high FPS.
struct LiquidGlassHeroBackdrop: View {
    let artworkURL: String?
    let accentColor: Color
    var height: CGFloat = 320
    var useCoverArtwork: Bool = true
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        ZStack {
            if useCoverArtwork, let artworkURL, !artworkURL.isEmpty {
                CachedAsyncImage(urlString: artworkURL, maxPixelSize: 64) {
                    accentGradient
                }
                .scaledToFill()
                .frame(maxWidth: .infinity)
                .frame(height: height)
                .blur(radius: 36, opaque: true)
                .saturation(colorScheme == .dark ? 1.24 : 1.05)
                .opacity(colorScheme == .dark ? 0.34 : 0.20)
                .drawingGroup(opaque: false)
            } else {
                accentGradient
            }

            LinearGradient(
                stops: [
                    .init(color: Color(nsColor: .windowBackgroundColor).opacity(colorScheme == .dark ? 0.08 : 0.18), location: 0.0),
                    .init(color: Color(nsColor: .windowBackgroundColor).opacity(colorScheme == .dark ? 0.52 : 0.65), location: 0.55),
                    .init(color: Color(nsColor: .windowBackgroundColor).opacity(0.94), location: 0.86),
                    .init(color: Color(nsColor: .windowBackgroundColor), location: 1.0),
                ],
                startPoint: .top,
                endPoint: .bottom
            )
        }
        .frame(maxWidth: .infinity)
        .frame(height: height)
        .clipped()
        .ignoresSafeArea(edges: .top)
        .backgroundExtensionEffect()
        .allowsHitTesting(false)
    }

    private var accentGradient: some View {
        RadialGradient(
            stops: [
                .init(color: accentColor.opacity(colorScheme == .dark ? 0.32 : 0.22), location: 0.0),
                .init(color: accentColor.opacity(colorScheme == .dark ? 0.12 : 0.08), location: 0.48),
                .init(color: Color.clear, location: 1.0),
            ],
            center: UnitPoint(x: 0.16, y: 0.08),
            startRadius: 16,
            endRadius: max(height * 1.15, 420)
        )
    }
}

/// Pure Liquid Glass capsule segmented picker replacing legacy macOS grey `segmented` controls.
struct LiquidGlassSegmentPicker<Option: Hashable & Identifiable>: View {
    let options: [Option]
    @Binding var selection: Option
    let title: (Option) -> LocalizedStringKey
    let accentColor: Color

    @Namespace private var glassNamespace
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        GlassEffectContainer(spacing: 4) {
            HStack(spacing: 2) {
                ForEach(options) { option in
                    let isSelected = option == selection
                    Button {
                        withAnimation(.spring(response: 0.32, dampingFraction: 0.84)) {
                            selection = option
                        }
                    } label: {
                        Text(title(option))
                            .font(.system(size: 12, weight: isSelected ? .semibold : .medium))
                            .foregroundStyle(isSelected ? Color.primary : Color.secondary)
                            .lineLimit(1)
                            .padding(.horizontal, 11)
                            .padding(.vertical, 5.5)
                            .background {
                                if isSelected {
                                    Capsule(style: .continuous)
                                        .fill(accentColor.opacity(colorScheme == .dark ? 0.26 : 0.16))
                                        .matchedGeometryEffect(id: "activeSegmentPill", in: glassNamespace)
                                }
                            }
                            .contentShape(Capsule(style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(3)
            .glassEffect(.regular.interactive(), in: .capsule)
        }
    }
}

/// Floating Apple Music Tahoe Liquid Glass capsule search bar.
struct LiquidGlassSearchField: View {
    let placeholder: LocalizedStringKey
    @Binding var text: String
    var isLoading: Bool = false
    var focusBinding: FocusState<Bool>.Binding? = nil
    var compact: Bool = false
    var onSubmit: (() -> Void)? = nil

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .font(.system(size: compact ? 12 : 13.5, weight: .medium))
                .foregroundStyle(.secondary)

            textFieldCore
                .textFieldStyle(.plain)
                .font(.system(size: compact ? 12.5 : 14))
                .onSubmit {
                    onSubmit?()
                }

            if isLoading {
                ProgressView()
                    .controlSize(.small)
            } else if !text.isEmpty {
                Button {
                    text = ""
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: compact ? 12 : 13))
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, compact ? 12 : 15)
        .padding(.vertical, compact ? 7 : 9.5)
        .frame(maxWidth: .infinity, alignment: .leading)
        .glassEffect(.regular.interactive(), in: .capsule)
    }

    @ViewBuilder
    private var textFieldCore: some View {
        if let focusBinding {
            TextField(placeholder, text: $text)
                .focused(focusBinding)
        } else {
            TextField(placeholder, text: $text)
        }
    }
}

/// Animated 3-bar mini audio level indicator shown on the currently playing track row.
struct LiquidGlassPlayingBars: View {
    let isPlaying: Bool
    let tint: Color
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let active = isPlaying && !reduceMotion
        TimelineView(.animation(minimumInterval: 1.0 / 20.0, paused: !active)) { timeline in
            let t = active ? timeline.date.timeIntervalSinceReferenceDate : 0.0
            HStack(alignment: .bottom, spacing: 2) {
                bar(height: active ? (5 + 7 * abs(sin(t * 5.2))) : 5)
                bar(height: active ? (4 + 9 * abs(sin(t * 6.8 + 1.1))) : 9)
                bar(height: active ? (5 + 6 * abs(sin(t * 4.5 + 2.3))) : 6)
            }
            .frame(width: 12, height: 13, alignment: .bottom)
        }
    }

    private func bar(height: CGFloat) -> some View {
        Capsule(style: .continuous)
            .fill(tint)
            .frame(width: 2.5, height: height)
    }
}

/// Subtle circular glass icon button used on floating bars & media overlays.
struct LiquidGlassCircleButton: View {
    let systemImage: String
    var fontSize: CGFloat = 13.5
    var size: CGFloat = 32
    var tint: Color? = nil
    var useClearGlass: Bool = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: fontSize, weight: .medium))
                .foregroundStyle(tint ?? .primary)
                .frame(width: size, height: size)
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .glassEffect(
            useClearGlass ? .clear.interactive() : .regular.interactive(),
            in: .circle
        )
    }
}

/// Reusable tactile circular hover-capsule icon button for dense bars (Floating Dock, Track rows, MiniPlayer).
struct HoverCapsuleIconButton: View {
    let systemImage: String
    var fontSize: CGFloat = 13.5
    var fontWeight: Font.Weight = .medium
    var size: CGFloat = 28
    var foreground: Color = .secondary
    var hoverForeground: Color? = nil
    var hoverFillOpacity: Double? = nil
    let action: () -> Void

    @State private var isHovered = false
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let baseFill = hoverFillOpacity ?? (colorScheme == .dark ? 0.11 : 0.07)
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: fontSize, weight: fontWeight))
                .foregroundStyle(isHovered ? (hoverForeground ?? foreground) : foreground)
                .frame(width: size, height: size)
                .background(
                    Capsule(style: .continuous)
                        .fill(Color.primary.opacity(isHovered ? baseFill : 0.0))
                        .overlay(
                            Capsule(style: .continuous)
                                .strokeBorder(
                                    Color.white.opacity(isHovered && colorScheme == .dark ? 0.12 : 0.0),
                                    lineWidth: 0.5
                                )
                        )
                )
                .scaleEffect(isHovered ? 1.06 : 1.0)
                .contentShape(Capsule(style: .continuous))
        }
        .buttonStyle(.plain)
        .onHover { isHovered = $0 }
        .animation(.spring(response: 0.22, dampingFraction: 0.78), value: isHovered)
    }
}

/// Reusable hover-capsule modifier for sidebar menu rows and command palette items.
struct HoverCapsuleModifier: ViewModifier {
    var isSelected: Bool = false
    var accentColor: Color = .accentColor
    var horizontalPadding: CGFloat = 10
    var verticalPadding: CGFloat = 6

    @State private var isHovered = false
    @Environment(\.colorScheme) private var colorScheme

    func body(content: Content) -> some View {
        let fill: Color = {
            if isSelected {
                return accentColor.opacity(colorScheme == .dark ? 0.20 : 0.13)
            } else if isHovered {
                return colorScheme == .dark ? Color.white.opacity(0.085) : Color.black.opacity(0.055)
            }
            return .clear
        }()

        let stroke: Color = {
            if isSelected {
                return accentColor.opacity(colorScheme == .dark ? 0.30 : 0.22)
            } else if isHovered {
                return colorScheme == .dark ? Color.white.opacity(0.11) : Color.black.opacity(0.06)
            }
            return .clear
        }()

        content
            .padding(.horizontal, horizontalPadding)
            .padding(.vertical, verticalPadding)
            .background {
                Capsule(style: .continuous)
                    .fill(fill)
                    .overlay(
                        Capsule(style: .continuous)
                            .strokeBorder(stroke, lineWidth: 0.6)
                    )
            }
            .contentShape(Capsule(style: .continuous))
            .onHover { isHovered = $0 }
            .animation(.spring(response: 0.22, dampingFraction: 0.84), value: isHovered)
            .animation(.spring(response: 0.24, dampingFraction: 0.86), value: isSelected)
    }
}

extension View {
    func hoverCapsule(
        isSelected: Bool = false,
        accentColor: Color = .accentColor,
        horizontalPadding: CGFloat = 10,
        verticalPadding: CGFloat = 6
    ) -> some View {
        modifier(
            HoverCapsuleModifier(
                isSelected: isSelected,
                accentColor: accentColor,
                horizontalPadding: horizontalPadding,
                verticalPadding: verticalPadding
            )
        )
    }
}

/// Unified Apple Music Tahoe elastic luminous progress scrubber shared by both
/// the Home Floating Player Dock and the Immersive Now Playing screen.
///
/// Features:
/// - Smooth spring vertical expansion on hover/drag
/// - Specular gradient fill with soft luminous playhead glow
/// - Glowing translucent playhead thumb emerging on interaction
/// - Floating pointer-tracking time tooltip capsule during hover & scrubbing
struct LiquidProgressScrubber: View {
    enum Style {
        case dock
        case immersive
    }

    @Environment(AppStateModel.self) private var app
    let style: Style
    let accentColor: Color
    let onSeek: (Double) -> Void

    @State private var isHovered = false
    @State private var hoverRatio: Double? = nil
    @State private var draggingRatio: Double? = nil

    var body: some View {
        let dur = max(app.progress.durationSeconds, 0.0)
        let playbackRatio = dur > 0 ? min(max(app.progress.currentSeconds / dur, 0.0), 1.0) : 0.0
        let ratio = draggingRatio ?? playbackRatio
        let displayedSec = dur > 0 ? dur * ratio : 0.0
        let previewRatio = draggingRatio ?? hoverRatio
        let activeBar = isHovered || draggingRatio != nil

        let restHeight: CGFloat = style == .dock ? 3.0 : 4.5
        let activeHeight: CGFloat = style == .dock ? 5.5 : 8.0
        let thumbSize: CGFloat = style == .dock ? 10.5 : 13.0
        let hitHeight: CGFloat = style == .dock ? 12.0 : 20.0

        VStack(spacing: style == .immersive ? 7 : 0) {
            GeometryReader { geo in
                let width = max(1, geo.size.width)
                let filledWidth = max(0, width * ratio)
                let barHeight = activeBar ? activeHeight : restHeight

                ZStack(alignment: .leading) {
                    // Base rail
                    Capsule(style: .continuous)
                        .fill(trackBackground)
                        .frame(height: barHeight)

                    // Subtle hover ghost preview fill
                    if let hr = hoverRatio, draggingRatio == nil, dur > 0 {
                        Capsule(style: .continuous)
                            .fill(style == .immersive ? Color.white.opacity(0.16) : accentColor.opacity(0.22))
                            .frame(width: max(0, width * hr), height: barHeight)
                    }

                    // Active luminous progress fill
                    Capsule(style: .continuous)
                        .fill(activeFillGradient)
                        .frame(width: filledWidth, height: barHeight)
                        .shadow(
                            color: glowColor.opacity(activeBar ? 0.62 : 0.30),
                            radius: activeBar ? 8 : 4,
                            x: 0,
                            y: 0
                        )

                    // Specular playhead orb on hover / scrub
                    if dur > 0 {
                        Circle()
                            .fill(Color.white)
                            .overlay(
                                Circle()
                                    .strokeBorder(glowColor.opacity(0.55), lineWidth: 1.2)
                            )
                            .frame(width: thumbSize, height: thumbSize)
                            .shadow(color: glowColor.opacity(0.65), radius: 6, y: 0)
                            .shadow(color: .black.opacity(0.25), radius: 3, y: 1)
                            .scaleEffect(activeBar ? 1.0 : 0.01)
                            .opacity(activeBar ? 1.0 : 0.0)
                            .position(
                                x: min(max(thumbSize / 2, filledWidth), max(thumbSize / 2, width - thumbSize / 2)),
                                y: hitHeight / 2
                            )
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .overlay(alignment: .topLeading) {
                    if let pr = previewRatio, dur > 0, activeBar {
                        let previewSec = dur * pr
                        let clampedX = min(max(26, width * pr), max(26, width - 26))
                        Text(formatPlayTime(previewSec))
                            .font(.system(size: 10, weight: .semibold))
                            .monospacedDigit()
                            .foregroundStyle(style == .immersive ? Color.white : Color.primary)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 3)
                            .background {
                                Capsule(style: .continuous)
                                    .fill(style == .immersive ? Color.black.opacity(0.58) : Color(nsColor: .controlBackgroundColor).opacity(0.92))
                                    .overlay(
                                        Capsule(style: .continuous)
                                            .strokeBorder(Color.white.opacity(style == .immersive ? 0.22 : 0.14), lineWidth: 0.6)
                                    )
                            }
                            .shadow(color: .black.opacity(0.22), radius: 8, y: 3)
                            .position(x: clampedX, y: -12)
                            .allowsHitTesting(false)
                            .transition(.opacity.combined(with: .scale(scale: 0.90)))
                    }
                }
                .contentShape(Rectangle())
                .onContinuousHover { phase in
                    switch phase {
                    case .active(let location):
                        isHovered = true
                        if dur > 0 {
                            hoverRatio = min(max(location.x / width, 0.0), 1.0)
                        }
                    case .ended:
                        isHovered = false
                        hoverRatio = nil
                    }
                }
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { value in
                            guard dur > 0 else { return }
                            draggingRatio = min(max(value.location.x / width, 0.0), 1.0)
                        }
                        .onEnded { value in
                            defer { draggingRatio = nil }
                            guard dur > 0 else { return }
                            let targetRatio = min(max(value.location.x / width, 0.0), 1.0)
                            onSeek(dur * targetRatio)
                        }
                )
            }
            .frame(height: hitHeight)
            .animation(.spring(response: 0.22, dampingFraction: 0.80), value: activeBar)

            if style == .immersive {
                HStack {
                    Text(formatPlayTime(displayedSec))
                        .font(.system(size: 11, weight: .medium))
                        .monospacedDigit()
                        .foregroundStyle(.white.opacity(0.72))
                    Spacer()
                    Text(formatPlayTime(dur))
                        .font(.system(size: 11, weight: .medium))
                        .monospacedDigit()
                        .foregroundStyle(.white.opacity(0.72))
                }
            }
        }
    }

    private var trackBackground: Color {
        style == .immersive ? Color.white.opacity(0.18) : Color.primary.opacity(0.11)
    }

    private var glowColor: Color {
        style == .immersive ? Color.white : accentColor
    }

    private var activeFillGradient: LinearGradient {
        if style == .immersive {
            return LinearGradient(
                colors: [Color.white.opacity(0.76), Color.white.opacity(0.98)],
                startPoint: .leading,
                endPoint: .trailing
            )
        } else {
            return LinearGradient(
                colors: [accentColor.opacity(0.78), accentColor],
                startPoint: .leading,
                endPoint: .trailing
            )
        }
    }
}
