import SwiftUI

/// Connects the dock artwork with the Now Playing artwork so opening and closing reads as one cover travelling
/// between them.
@Observable
@MainActor
final class NowPlayingTransitionModel {
    /// Dock artwork slot in global coordinates.
    var dockCoverFrame: CGRect = .zero
    /// `true` from the moment Now Playing takes over the cover until it has landed back in the dock.
    var isCoverAway = false
}

/// Fades and lifts one block of Now Playing content. Blocks arrive slightly after the cover sets off and
/// leave before it returns, so the two screens never show overlapping text.
private struct NowPlayingContentModifier: ViewModifier {
    let isExpanded: Bool
    let order: Int

    func body(content: Content) -> some View {
        content
            .opacity(isExpanded ? 1 : 0)
            .offset(y: isExpanded || Motion.isReduced ? 0 : 28)
            .animation(
                isExpanded ? Motion.contentIn.delay(0.07 + Double(order) * 0.03) : .easeOut(duration: 0.12),
                value: isExpanded
            )
    }
}

extension View {
    func nowPlayingContent(isExpanded: Bool, order: Int) -> some View {
        modifier(NowPlayingContentModifier(isExpanded: isExpanded, order: order))
    }
}

/// Now Playing artwork that rests in its slot while expanded and on top of the dock artwork while collapsed.
struct NowPlayingCoverView<Artwork: View>: View {
    let isExpanded: Bool
    let side: CGFloat
    let cornerRadius: CGFloat
    /// Receives the corner radius to clip with, compensated for the current scale.
    @ViewBuilder let artwork: (CGFloat) -> Artwork

    @Environment(NowPlayingTransitionModel.self) private var transition
    @State private var slotFrame: CGRect = .zero

    private static var dockCornerRadius: CGFloat { 10 }

    var body: some View {
        let dock = transition.dockCoverFrame
        let travels = !Motion.isReduced && dock.width > 0 && slotFrame.width > 0
        let collapsedScale = travels ? dock.width / slotFrame.width : 1
        let isCollapsed = !isExpanded && travels

        ZStack {
            // Measured outside the moving artwork, whose transform would otherwise feed back into its own target.
            Color.clear
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { slotFrame = $0 }

            artwork(isCollapsed ? Self.dockCornerRadius / collapsedScale : cornerRadius)
                .scaleEffect(isCollapsed ? collapsedScale : 1)
                .offset(
                    x: isCollapsed ? dock.midX - slotFrame.midX : 0,
                    y: isCollapsed ? dock.midY - slotFrame.midY : 0
                )
                .opacity(isExpanded || travels ? 1 : 0)
                .animation(isExpanded ? Motion.coverOpen : Motion.coverClose, value: isExpanded)
        }
        .frame(width: side, height: side)
    }
}
