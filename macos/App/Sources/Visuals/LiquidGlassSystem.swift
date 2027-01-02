import AppKit
import SwiftUI
import XmusicCore

/// Central macOS 26 Tahoe Liquid Glass design tokens & native SwiftUI components
/// following Plan A: Pure Apple Music Tahoe aesthetics (airy translucency, restrained chrome,
/// concentric geometry, Hero artwork with `.backgroundExtensionEffect()`, and floating glass islands).
enum LiquidGlassMetrics {
    /// Bottom clearance added inside scrollable content so rows glide seamlessly beneath
    /// the floating Player Island and never get trapped at the end of a scroll.
    static let floatingDockScrollClearance: CGFloat = 94
    static let pageHorizontalPadding: CGFloat = 28
    static let heroCoverSize: CGFloat = 164
    static let heroCornerRadius: CGFloat = 18
    static let cardCornerRadius: CGFloat = 16
    static let dockHeight: CGFloat = 60
    static let dockMaxWidth: CGFloat = 580
}

/// Tracks whether the pointer is currently inside a top-layer floating island/overlay
/// (e.g. Floating Player Dock, Command Palette, Now Playing) so underlying ScrollView
/// rows and cards suppress their hover highlight and never bleed through.
@Observable
@MainActor
final class HoverOcclusionModel {
    var isOverDock: Bool = false
    var isOverModal: Bool = false
    var isOverOverlay: Bool = false
    var isUnderQueue: Bool = false

    var isBackgroundOccluded: Bool {
        isOverDock || isOverModal || isOverOverlay || isUnderQueue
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
/// so hover & selection pills glide fluidly from one menu item to another (borderless).
struct SlidingCapsuleHighlight: View {
    enum Kind {
        case hover
        case selected(Color)
    }

    let kind: Kind
    /// Direction the pill travels between items.
    var axis: Axis = .horizontal
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        switch kind {
        case .hover:
            Capsule(style: .continuous)
                .fill(colorScheme == .dark ? Color.white.opacity(0.095) : Color.black.opacity(0.055))
        case .selected(let accent):
            Capsule(style: .continuous)
                .fill(accent.opacity(colorScheme == .dark ? 0.24 : 0.15))
                .jelly(axis)
        }
    }
}

/// Magnetic sliding hover highlight for song rows (matches sidebar menu glide physics
/// using concentric rounded geometry instead of full semicircle caps).
struct SlidingRowHighlight: View {
    var cornerRadius: CGFloat = 12
    var subtle: Bool = false
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let opacity: Double = {
            if colorScheme == .dark {
                return subtle ? 0.055 : 0.095
            } else {
                return subtle ? 0.035 : 0.055
            }
        }()
        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
            .fill(colorScheme == .dark ? Color.white.opacity(opacity) : Color.black.opacity(opacity))
    }
}

/// Borderless soft translucent glass surface styles (replaces macOS 26 `.glassEffect`
/// harsh specular edge rims with clean, diffused translucent layers).
enum SoftGlassStyle {
    case control
    case surface
    case floatingIsland
    case immersive
}

struct SoftGlassBackground<S: InsettableShape>: ViewModifier {
    let style: SoftGlassStyle
    let shape: S
    var tint: Color? = nil
    var isHovered: Bool = false

    @Environment(\.colorScheme) private var colorScheme

    func body(content: Content) -> some View {
        content
            .background {
                ZStack {
                    if style == .floatingIsland || style == .surface {
                        shape.fill(.ultraThinMaterial)
                    }
                    shape.fill(baseFill)
                    if let tint {
                        shape.fill(tint)
                    }
                }
            }
            .clipShape(shape)
    }

    private var baseFill: Color {
        switch style {
        case .control:
            if colorScheme == .dark {
                return Color.white.opacity(isHovered ? 0.13 : 0.08)
            } else {
                return Color.black.opacity(isHovered ? 0.08 : 0.048)
            }
        case .surface:
            if colorScheme == .dark {
                return Color.white.opacity(isHovered ? 0.075 : 0.045)
            } else {
                return Color.white.opacity(isHovered ? 0.56 : 0.42)
            }
        case .floatingIsland:
            if colorScheme == .dark {
                return Color(white: 0.14).opacity(0.54)
            } else {
                return Color.white.opacity(0.58)
            }
        case .immersive:
            return Color.white.opacity(isHovered ? 0.18 : 0.11)
        }
    }
}

extension View {
    func softGlass<S: InsettableShape>(
        _ style: SoftGlassStyle = .control,
        in shape: S,
        tint: Color? = nil,
        isHovered: Bool = false
    ) -> some View {
        modifier(SoftGlassBackground(style: style, shape: shape, tint: tint, isHovered: isHovered))
    }
}

/// Borderless translucent pill button style replacing `.buttonStyle(.glass)`.
struct SoftGlassPillButtonStyle: ButtonStyle {
    var style: SoftGlassStyle = .control
    var prominentTint: Color? = nil
    var compact: Bool = false

    @State private var isHovered = false
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        let pressed = configuration.isPressed
        configuration.label
            .foregroundStyle(prominentTint != nil ? Color.white : Color.primary)
            .padding(.horizontal, compact ? 11 : 15)
            .padding(.vertical, compact ? 5.5 : 8)
            .background {
                if let prominentTint {
                    Capsule(style: .continuous)
                        .fill(prominentTint.opacity(pressed ? 0.80 : (isHovered ? 1.0 : 0.92)))
                        .shadow(color: prominentTint.opacity(isHovered ? 0.34 : 0.22), radius: isHovered ? 10 : 6, y: 2)
                }
            }
            .modifier(
                ConditionalSoftGlassModifier(
                    enabled: prominentTint == nil,
                    style: style,
                    isHovered: isHovered || pressed
                )
            )
            .scaleEffect(pressed ? Motion.scale(0.93) : 1.0)
            .opacity(isEnabled ? 1.0 : 0.48)
            .contentShape(Capsule(style: .continuous))
            .onHover { isHovered = $0 }
            .animation(Motion.hover, value: isHovered)
            .animation(pressed ? .easeOut(duration: 0.08) : Motion.press, value: pressed)
    }
}

private struct ConditionalSoftGlassModifier: ViewModifier {
    let enabled: Bool
    let style: SoftGlassStyle
    let isHovered: Bool

    @ViewBuilder
    func body(content: Content) -> some View {
        if enabled {
            content.softGlass(style, in: Capsule(style: .continuous), isHovered: isHovered)
        } else {
            content
        }
    }
}

/// Native wrapping FlowLayout for Search History & Hot Search chips.
struct FlowChipLayout: Layout {
    var horizontalSpacing: CGFloat = 8
    var verticalSpacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        var x: CGFloat = 0
        var y: CGFloat = 0
        var rowHeight: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x > 0 && x + size.width > maxWidth {
                x = 0
                y += rowHeight + verticalSpacing
                rowHeight = 0
            }
            x += size.width + horizontalSpacing
            rowHeight = max(rowHeight, size.height)
        }
        return CGSize(width: proposal.width ?? x, height: y + rowHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX
        var y = bounds.minY
        var rowHeight: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x > bounds.minX && x + size.width > bounds.maxX {
                x = bounds.minX
                y += rowHeight + verticalSpacing
                rowHeight = 0
            }
            subview.place(
                at: CGPoint(x: x, y: y),
                proposal: ProposedViewSize(width: size.width, height: size.height)
            )
            x += size.width + horizontalSpacing
            rowHeight = max(rowHeight, size.height)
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
            // Steady ambient base prevents any grey flash while a new playlist's artwork decodes.
            accentGradient

            if useCoverArtwork, let artworkURL, !artworkURL.isEmpty {
                CachedAsyncImage(urlString: artworkURL, maxPixelSize: 64, keepPreviousWhileLoading: true) {
                    Color.clear
                }
                .scaledToFill()
                .frame(maxWidth: .infinity)
                .frame(height: height)
                .blur(radius: 36, opaque: true)
                .saturation(colorScheme == .dark ? 1.24 : 1.05)
                .opacity(colorScheme == .dark ? 0.34 : 0.20)
                .drawingGroup(opaque: false)
                .transition(.opacity)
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
        .animation(.easeInOut(duration: 0.32), value: artworkURL)
        .animation(.easeInOut(duration: 0.32), value: height)
        .animation(.easeInOut(duration: 0.32), value: accentColor)
        .frame(maxWidth: .infinity)
        .frame(height: height)
        .clipped()
        .ignoresSafeArea(edges: .top)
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

/// Borderless soft-glass segmented picker with magnetic sliding hover & selection capsules.
struct LiquidGlassSegmentPicker<Option: Hashable & Identifiable>: View {
    let options: [Option]
    @Binding var selection: Option
    let title: (Option) -> LocalizedStringKey
    let accentColor: Color

    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @State private var hoveredOption: Option? = nil
    @Namespace private var selectedNamespace
    @Namespace private var hoverNamespace
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let activeHover: Option? = hoverOcclusion.isBackgroundOccluded ? nil : hoveredOption
        HStack(spacing: 2) {
            ForEach(options) { option in
                let isSelected = option == selection
                let isHovered = activeHover == option && !isSelected
                Button {
                    withAnimation(Motion.glide) {
                        selection = option
                    }
                } label: {
                    Text(title(option))
                        .font(.system(size: 12, weight: isSelected ? .semibold : .medium))
                        .foregroundStyle(isSelected ? Color.primary : (isHovered ? Color.primary.opacity(0.92) : Color.secondary))
                        .lineLimit(1)
                        .padding(.horizontal, 11)
                        .padding(.vertical, 5.5)
                        .background {
                            if isSelected {
                                Capsule(style: .continuous)
                                    .fill(accentColor.opacity(colorScheme == .dark ? 0.26 : 0.16))
                                    .jelly(.horizontal)
                                    .matchedGeometryEffect(id: "activeSegmentPill", in: selectedNamespace)
                            } else if isHovered {
                                Capsule(style: .continuous)
                                    .fill(colorScheme == .dark ? Color.white.opacity(0.10) : Color.black.opacity(0.06))
                                    .matchedGeometryEffect(id: "hoverSegmentPill", in: hoverNamespace)
                            }
                        }
                        .contentShape(Capsule(style: .continuous))
                }
                .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
                .onHover { inside in
                    withAnimation(Motion.hover) {
                        if inside {
                            hoveredOption = option
                        } else if hoveredOption == option {
                            hoveredOption = nil
                        }
                    }
                }
            }
        }
        .padding(3)
        .softGlass(.control, in: Capsule(style: .continuous))
        .onHover { inside in
            if !inside {
                withAnimation(Motion.hover) {
                    hoveredOption = nil
                }
            }
        }
    }
}

/// Floating borderless soft-glass capsule search bar.
struct LiquidGlassSearchField: View {
    let placeholder: LocalizedStringKey
    @Binding var text: String
    var isLoading: Bool = false
    var focusBinding: FocusState<Bool>.Binding? = nil
    var compact: Bool = false
    var onSubmit: (() -> Void)? = nil
    var onClear: (() -> Void)? = nil

    @State private var isHovered = false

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
                LiquidLoadingSpinner(color: .secondary, size: compact ? 12 : 14, lineWidth: 1.8)
            } else if !text.isEmpty {
                Button {
                    text = ""
                    onClear?()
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
        .softGlass(.control, in: Capsule(style: .continuous), isHovered: isHovered)
        .onHover { isHovered = $0 }
        .animation(.easeOut(duration: 0.16), value: isHovered)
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

/// Subtle borderless circular glass icon button used on floating bars & media overlays.
struct LiquidGlassCircleButton: View {
    let systemImage: String
    var fontSize: CGFloat = 13.5
    var size: CGFloat = 32
    var tint: Color? = nil
    var useClearGlass: Bool = false
    var likeState: LikeState? = nil
    let action: () -> Void

    @State private var isHovered = false

    var body: some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: fontSize, weight: .medium))
                .foregroundStyle(tint ?? .primary)
                .contentTransition(Motion.symbolSwap)
                .animation(Motion.pop, value: systemImage)
                .frame(width: size, height: size)
                .softGlass(useClearGlass ? .immersive : .control, in: Circle(), isHovered: isHovered)
                .likeBurst(likeState, radius: size * 0.62)
                .scaleEffect(isHovered ? Motion.scale(1.07) : 1.0)
                .contentShape(Circle())
        }
        .buttonStyle(BouncyButtonStyle())
        .onHover { isHovered = $0 }
        .animation(Motion.hover, value: isHovered)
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
    var likeState: LikeState? = nil
    /// Bounces the icon whenever this value changes.
    var bounceTrigger: Int = 0
    let action: () -> Void

    @State private var isHovered = false
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.isEnabled) private var isEnabled

    var body: some View {
        let activeHover = isHovered && isEnabled
        let baseFill = hoverFillOpacity ?? (colorScheme == .dark ? 0.11 : 0.07)
        Button(action: action) {
            Image(systemName: systemImage)
                .font(.system(size: fontSize, weight: fontWeight))
                .foregroundStyle(activeHover ? (hoverForeground ?? foreground) : foreground)
                .contentTransition(Motion.symbolSwap)
                .animation(Motion.pop, value: systemImage)
                .symbolEffect(.bounce.up, options: .speed(1.2), value: Motion.isReduced ? 0 : bounceTrigger)
                .likeBurst(likeState, radius: size * 0.62)
                .frame(width: size, height: size)
                .background(
                    Capsule(style: .continuous)
                        .fill(Color.primary.opacity(activeHover ? baseFill : 0.0))
                )
                .scaleEffect(activeHover ? Motion.scale(1.08) : 1.0)
                .opacity(isEnabled ? 1.0 : 0.36)
                .contentShape(Capsule(style: .continuous))
        }
        .buttonStyle(BouncyButtonStyle())
        .onHover { isHovered = $0 }
        .animation(Motion.hover, value: activeHover)
    }
}

/// Reusable borderless hover-capsule modifier for sidebar menu rows and command palette items.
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
                return accentColor.opacity(colorScheme == .dark ? 0.22 : 0.14)
            } else if isHovered {
                return colorScheme == .dark ? Color.white.opacity(0.095) : Color.black.opacity(0.055)
            }
            return .clear
        }()

        content
            .padding(.horizontal, horizontalPadding)
            .padding(.vertical, verticalPadding)
            .background {
                Capsule(style: .continuous)
                    .fill(fill)
            }
            .contentShape(Capsule(style: .continuous))
            .onHover { isHovered = $0 }
            .animation(Motion.hover, value: isHovered)
            .animation(Motion.glide, value: isSelected)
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
/// - Optional music-reactive resting state (`ProgressEffectLayer`) that yields to the plain rail on interaction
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
    @State private var isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let dur = max(app.progress.durationSeconds, 0.0)
        let playbackRatio = dur > 0 ? min(max(app.progress.currentSeconds / dur, 0.0), 1.0) : 0.0
        let ratio = draggingRatio ?? playbackRatio
        let displayedSec = dur > 0 ? dur * ratio : 0.0
        let previewRatio = draggingRatio ?? hoverRatio
        let activeBar = isHovered || draggingRatio != nil
        let effectKind = app.settings.macProgressEffect.kind
        let effectEngaged = effectKind != nil
            && app.playback.isPlaying
            && !app.playback.isLoading
            && dur > 0
            && !activeBar
            && !reduceMotion
            && !isLowPower

        let restHeight: CGFloat = style == .dock ? 2.5 : 4.5
        let activeHeight: CGFloat = style == .dock ? 5.0 : 8.0
        let thumbSize: CGFloat = style == .dock ? 9.5 : 13.0
        let hitHeight: CGFloat = style == .dock ? 10.0 : 20.0

        VStack(spacing: style == .immersive ? 7 : 0) {
            GeometryReader { geo in
                let width = max(1, geo.size.width)
                let filledWidth = max(0, width * ratio)
                let barHeight = activeBar ? activeHeight : restHeight

                ZStack(alignment: .leading) {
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
                    }
                    .opacity(effectEngaged ? 0 : 1)
                    .animation(.easeInOut(duration: 0.28), value: effectEngaged)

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
                .background {
                    if let effectKind {
                        ProgressEffectLayer(
                            kind: effectKind,
                            style: style,
                            ratio: ratio,
                            accentColor: accentColor,
                            trackColor: trackBackground,
                            isEngaged: effectEngaged,
                            isSurfaceActive: app.isNowPlayingPresented == (style == .immersive)
                        )
                        .frame(height: style == .dock ? hitHeight : 28)
                        .opacity(effectEngaged ? 1 : 0)
                        .animation(.easeInOut(duration: 0.28), value: effectEngaged)
                    }
                }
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
                                    .fill(style == .immersive ? Color.black.opacity(0.62) : Color(nsColor: .controlBackgroundColor).opacity(0.94))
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
            .animation(Motion.hover, value: activeBar)
            .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange).receive(on: RunLoop.main)) { _ in
                isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
            }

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

/// Single-line text that truncates cleanly with ellipsis at rest, and glides smoothly
/// right-to-left as a continuous marquee on hover when (and only when) the text overflows.
struct HoverMarqueeText: View {
    let text: String
    let font: Font
    let color: Color
    let isHovered: Bool
    var speed: CGFloat = 38
    var initialDelay: TimeInterval = 0.30
    var loopGap: CGFloat = 36

    @State private var containerWidth: CGFloat = 0
    @State private var textWidth: CGFloat = 0
    @State private var hoverStartDate: Date? = nil

    private var isOverflowing: Bool {
        containerWidth > 4 && textWidth > containerWidth + 1.5
    }

    private var isActive: Bool {
        isHovered && isOverflowing
    }

    var body: some View {
        // Layout-defining single-line base keeps exact height & flexible container width
        Text(text)
            .font(font)
            .foregroundStyle(color)
            .lineLimit(1)
            .truncationMode(.tail)
            .opacity(isActive ? 0 : 1)
            .frame(maxWidth: .infinity, alignment: .leading)
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { w in
                if abs(w - containerWidth) > 0.5 {
                    containerWidth = w
                }
            }
            .background(alignment: .leading) {
                // Hidden intrinsic-width measurement text (never influences parent layout)
                Text(text)
                    .font(font)
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
                    .hidden()
                    .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { w in
                        if abs(w - textWidth) > 0.5 {
                            textWidth = w
                        }
                    }
            }
            .overlay(alignment: .leading) {
                if isActive {
                    TimelineView(.animation(minimumInterval: 1.0 / 60.0, paused: false)) { timeline in
                        let elapsed = hoverStartDate.map { max(0, timeline.date.timeIntervalSince($0)) } ?? 0
                        let movingTime = max(0, elapsed - initialDelay)
                        let loopDistance = max(1, textWidth + loopGap)
                        let offset = -((CGFloat(movingTime) * speed).truncatingRemainder(dividingBy: loopDistance))
                        let hasStartedMoving = offset < -0.5

                        HStack(spacing: loopGap) {
                            Text(text)
                                .font(font)
                                .foregroundStyle(color)
                                .lineLimit(1)
                                .fixedSize(horizontal: true, vertical: false)
                            Text(text)
                                .font(font)
                                .foregroundStyle(color)
                                .lineLimit(1)
                                .fixedSize(horizontal: true, vertical: false)
                        }
                        .offset(x: offset)
                        .frame(width: containerWidth, alignment: .leading)
                        .clipped()
                        .mask(
                            HStack(spacing: 0) {
                                if hasStartedMoving {
                                    LinearGradient(colors: [.clear, .black], startPoint: .leading, endPoint: .trailing)
                                        .frame(width: 12)
                                }
                                Rectangle().fill(.black)
                                LinearGradient(colors: [.black, .clear], startPoint: .leading, endPoint: .trailing)
                                    .frame(width: 14)
                            }
                        )
                    }
                }
            }
            .onChange(of: isActive) { _, active in
                hoverStartDate = active ? Date() : nil
            }
            .onChange(of: text) { _, _ in
                if isActive {
                    hoverStartDate = Date()
                }
            }
            .onAppear {
                if isActive && hoverStartDate == nil {
                    hoverStartDate = Date()
                }
            }
    }
}

// MARK: - Mouse Wheel Horizontal Scroll Bridge

/// Converts vertical mouse wheel scrolling while hovering over a horizontal `ScrollView`
/// into smooth horizontal scrolling, while preserving native trackpad two-finger horizontal gestures.
private struct WheelHorizontalScrollModifier: ViewModifier {
    var isEnabled: Bool = true
    var passThroughAtEdges: Bool = false
    var discreteOnly: Bool = false

    func body(content: Content) -> some View {
        content.background(
            WheelHorizontalScrollProbe(
                isEnabled: isEnabled,
                passThroughAtEdges: passThroughAtEdges,
                discreteOnly: discreteOnly
            )
            .allowsHitTesting(false)
        )
    }
}

extension View {
    /// Attach to the **inner content** of a `ScrollView(.horizontal)` so mouse-wheel scrolling
    /// over the bar smoothly scrolls it horizontally.
    func wheelHorizontalScroll(
        isEnabled: Bool = true,
        passThroughAtEdges: Bool = false,
        discreteOnly: Bool = false
    ) -> some View {
        modifier(
            WheelHorizontalScrollModifier(
                isEnabled: isEnabled,
                passThroughAtEdges: passThroughAtEdges,
                discreteOnly: discreteOnly
            )
        )
    }
}

private struct WheelHorizontalScrollProbe: NSViewRepresentable {
    let isEnabled: Bool
    let passThroughAtEdges: Bool
    let discreteOnly: Bool

    func makeNSView(context: Context) -> WheelHorizontalScrollProbeView {
        let view = WheelHorizontalScrollProbeView()
        view.isWheelEnabled = isEnabled
        view.passThroughAtEdges = passThroughAtEdges
        view.discreteOnly = discreteOnly
        return view
    }

    func updateNSView(_ nsView: WheelHorizontalScrollProbeView, context: Context) {
        nsView.isWheelEnabled = isEnabled
        nsView.passThroughAtEdges = passThroughAtEdges
        nsView.discreteOnly = discreteOnly
    }
}

private final class WheelHorizontalScrollProbeView: NSView {
    var isWheelEnabled: Bool = true
    var passThroughAtEdges: Bool = false
    var discreteOnly: Bool = false

    private var monitor: Any?
    private weak var targetScrollView: NSScrollView?
    private var smoothTimer: Timer?
    private var smoothTargetX: CGFloat?

    override func hitTest(_ point: NSPoint) -> NSView? {
        nil
    }

    override func viewDidMoveToWindow() {
        super.viewDidMoveToWindow()
        if window != nil {
            resolveScrollView()
            installMonitorIfNeeded()
        } else {
            teardown()
        }
    }

    override func viewWillMove(toWindow newWindow: NSWindow?) {
        if newWindow == nil {
            teardown()
        }
        super.viewWillMove(toWindow: newWindow)
    }

    deinit {
        if let monitor {
            NSEvent.removeMonitor(monitor)
        }
        smoothTimer?.invalidate()
    }

    private func teardown() {
        if let monitor {
            NSEvent.removeMonitor(monitor)
            self.monitor = nil
        }
        smoothTimer?.invalidate()
        smoothTimer = nil
        smoothTargetX = nil
        targetScrollView = nil
    }

    private func resolveScrollView() {
        if let enclosing = enclosingScrollView {
            targetScrollView = enclosing
            return
        }
        var cursor: NSView? = superview
        while let current = cursor {
            if let sv = current as? NSScrollView {
                targetScrollView = sv
                return
            }
            cursor = current.superview
        }
    }

    private func installMonitorIfNeeded() {
        guard monitor == nil else { return }
        monitor = NSEvent.addLocalMonitorForEvents(matching: .scrollWheel) { [weak self] event in
            guard let self else { return event }
            return self.handleScrollWheel(event)
        }
    }

    private func handleScrollWheel(_ event: NSEvent) -> NSEvent? {
        guard isWheelEnabled, let window = self.window, event.window === window else {
            return event
        }
        if targetScrollView == nil || targetScrollView?.window !== window {
            resolveScrollView()
        }
        guard let scrollView = targetScrollView,
              let documentView = scrollView.documentView,
              !scrollView.isHiddenOrHasHiddenAncestor else {
            return event
        }

        // Only handle events when cursor is hovering inside this horizontal scroll bar.
        let localPoint = scrollView.convert(event.locationInWindow, from: nil)
        guard scrollView.bounds.contains(localPoint) else {
            return event
        }

        let clipView = scrollView.contentView
        let docSize = documentView.frame.size
        let visibleSize = clipView.bounds.size
        let maxX = max(0, docSize.width - visibleSize.width)

        // Ensure this is a horizontal-only bar rather than an outer vertical scroll container.
        guard docSize.height <= visibleSize.height + 24 else {
            return event
        }

        let deltaX = event.scrollingDeltaX
        let deltaY = event.scrollingDeltaY

        // Let native horizontal gestures (trackpad two-finger swipe / horizontal tilt wheel) pass through.
        if abs(deltaX) > 0.01 && abs(deltaX) >= abs(deltaY) {
            cancelSmoothScroll()
            return event
        }

        guard abs(deltaY) > 0.001 else {
            return event
        }

        let isPrecise = event.hasPreciseScrollingDeltas
        if discreteOnly && isPrecise {
            return event
        }

        guard maxX > 1 else {
            return passThroughAtEdges ? event : nil
        }

        let currentX = clipView.bounds.origin.x
        let horizontalStep: CGFloat = isPrecise ? -deltaY : (-deltaY * 36.0)

        if passThroughAtEdges {
            let atLeadingEdge = currentX <= 0.5 && horizontalStep < 0
            let atTrailingEdge = currentX >= maxX - 0.5 && horizontalStep > 0
            if atLeadingEdge || atTrailingEdge {
                cancelSmoothScroll()
                return event
            }
        }

        if isPrecise {
            cancelSmoothScroll()
            let nextX = min(max(0, currentX + horizontalStep), maxX)
            clipView.scroll(to: NSPoint(x: nextX, y: clipView.bounds.origin.y))
            scrollView.reflectScrolledClipView(clipView)
        } else {
            let base = smoothTargetX ?? currentX
            let nextTarget = min(max(0, base + horizontalStep), maxX)
            smoothTargetX = nextTarget
            startSmoothScrollTimer()
        }

        return nil
    }

    private func startSmoothScrollTimer() {
        guard smoothTimer == nil else { return }
        let timer = Timer(timeInterval: 1.0 / 60.0, repeats: true) { [weak self] _ in
            self?.stepSmoothScroll()
        }
        RunLoop.main.add(timer, forMode: .common)
        smoothTimer = timer
    }

    private func stepSmoothScroll() {
        guard let scrollView = targetScrollView,
              let documentView = scrollView.documentView,
              let target = smoothTargetX else {
            cancelSmoothScroll()
            return
        }
        let clipView = scrollView.contentView
        let maxX = max(0, documentView.frame.width - clipView.bounds.width)
        let clampedTarget = min(max(0, target), maxX)
        let currentX = clipView.bounds.origin.x
        let diff = clampedTarget - currentX

        if abs(diff) < 0.6 {
            clipView.scroll(to: NSPoint(x: clampedTarget, y: clipView.bounds.origin.y))
            scrollView.reflectScrolledClipView(clipView)
            cancelSmoothScroll()
            return
        }

        let nextX = currentX + diff * 0.28
        clipView.scroll(to: NSPoint(x: nextX, y: clipView.bounds.origin.y))
        scrollView.reflectScrolledClipView(clipView)
    }

    private func cancelSmoothScroll() {
        smoothTimer?.invalidate()
        smoothTimer = nil
        smoothTargetX = nil
    }
}
