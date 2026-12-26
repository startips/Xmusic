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
    static let dockHeight: CGFloat = 66
    static let dockMaxWidth: CGFloat = 780
}

/// Atmospheric Apple Music Tahoe top hero wash that softly extends artwork color
/// underneath the floating macOS 26 Liquid Glass sidebar and toolbar via `.backgroundExtensionEffect()`.
struct LiquidGlassHeroBackdrop: View {
    let artworkURL: String?
    let accentColor: Color
    var height: CGFloat = 320
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        GeometryReader { geo in
            ZStack {
                if let artworkURL, !artworkURL.isEmpty {
                    CachedAsyncImage(urlString: artworkURL, maxPixelSize: 320) {
                        accentGradient(width: geo.size.width)
                    }
                    .scaledToFill()
                    .frame(width: geo.size.width, height: height)
                    .blur(radius: 64, opaque: true)
                    .saturation(colorScheme == .dark ? 1.22 : 1.04)
                    .opacity(colorScheme == .dark ? 0.34 : 0.20)
                } else {
                    accentGradient(width: geo.size.width)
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
            .frame(width: geo.size.width, height: height)
            .clipped()
        }
        .frame(maxWidth: .infinity)
        .frame(height: height)
        .ignoresSafeArea(edges: .top)
        .backgroundExtensionEffect()
        .allowsHitTesting(false)
    }

    private func accentGradient(width: CGFloat) -> some View {
        RadialGradient(
            stops: [
                .init(color: accentColor.opacity(colorScheme == .dark ? 0.32 : 0.22), location: 0.0),
                .init(color: accentColor.opacity(colorScheme == .dark ? 0.12 : 0.08), location: 0.48),
                .init(color: Color.clear, location: 1.0),
            ],
            center: UnitPoint(x: 0.16, y: 0.08),
            startRadius: 16,
            endRadius: max(height * 0.92, width * 0.55)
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
