import AppKit
import SwiftUI
import XmusicCore

/// Minimalist immersive full-window Now Playing overlay with cached Metal 4-Orb fluid background,
/// fused cover + SD/HQ/SQ/HR metadata, single elastic luminous scrubber, and vertically-aligned
/// horizontally-centered word-by-word lyric stream.
struct NowPlayingOverlayView: View {
    @Environment(AppStateModel.self) private var app
    let isPresented: Bool
    let onDismiss: () -> Void
    @Environment(NowPlayingTransitionModel.self) private var transition
    @State private var isDismissHovered = false
    /// Page exists on screen, including while it is still animating out.
    @State private var isMounted = false
    /// Drives every open/close animation.
    @State private var isExpanded = false
    @State private var stageTask: Task<Void, Never>?

    var body: some View {
        page
            .opacity(isMounted ? 1 : 0)
            .onChange(of: isPresented, initial: true) { _, presented in
                stageTask?.cancel()
                if presented { open() } else { close() }
            }
    }

    private func setMounted(_ mounted: Bool) {
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction) {
            isMounted = mounted
            transition.isCoverAway = mounted
        }
    }

    private func open() {
        setMounted(true)
        stageTask = Task { @MainActor in
            // Lets the lyric list build and scroll into place first; doing that mid-animation drops frames.
            try? await Task.sleep(for: .milliseconds(8))
            guard !Task.isCancelled else { return }
            isExpanded = true
        }
    }

    private func close() {
        isExpanded = false
        guard isMounted else { return }
        stageTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(Motion.isReduced ? 260 : 480))
            guard !Task.isCancelled else { return }
            setMounted(false)
        }
    }

    private var page: some View {
        ZStack(alignment: .bottom) {
            backdrop
                .opacity(isExpanded ? 1 : 0)
                .animation(
                    isExpanded ? .easeOut(duration: 0.24) : .easeInOut(duration: 0.26).delay(0.05),
                    value: isExpanded
                )

            VStack(spacing: 0) {
                topBar
                    .nowPlayingContent(isExpanded: isExpanded, order: 0)
                    .padding(.horizontal, 24)
                    .padding(.top, 34)
                    .padding(.bottom, 4)

                GeometryReader { geo in
                    let hPad: CGFloat = geo.size.width < 960 ? 28 : 44
                    let colSpacing: CGFloat = geo.size.width < 960 ? 28 : 44
                    let bottomPad: CGFloat = geo.size.height < 540 ? 20 : 32
                    let innerWidth = max(400, geo.size.width - hPad * 2 - colSpacing)
                    let leftWidth = max(260, min(420, innerWidth * 0.43))
                    let contentHeight = max(240, geo.size.height - bottomPad)

                    let hasError = app.playback.errorMessage != nil
                    let compact = contentHeight < 520
                    let vSpacing: CGFloat = compact ? 14 : 18
                    let playBtnSize: CGFloat = compact ? 46 : 54
                    let titleBlockHeight: CGFloat = compact ? 48 : 54
                    let scrubberHeight: CGFloat = 42
                    let errorBannerHeight: CGFloat = 52
                    let gapCount = hasError ? 4 : 3
                    let nonCoverHeight = titleBlockHeight
                        + scrubberHeight
                        + playBtnSize
                        + (hasError ? errorBannerHeight : 0)
                        + CGFloat(gapCount) * vSpacing
                    let maxCoverByHeight = contentHeight - nonCoverHeight - 36
                    let maxCoverByWidth = leftWidth - 16
                    let coverSide = max(140, min(350, min(maxCoverByWidth, maxCoverByHeight)))
                    let leftBlockHeight = coverSide + nonCoverHeight

                    HStack(alignment: .center, spacing: colSpacing) {
                        leftColumn(
                            availableWidth: leftWidth,
                            coverSide: coverSide,
                            compact: compact,
                            vSpacing: vSpacing,
                            playBtnSize: playBtnSize
                        )
                        .frame(width: leftWidth, height: leftBlockHeight)
                        .zIndex(1)

                        if isMounted {
                            NowPlayingLyricColumnView()
                                .frame(maxWidth: .infinity)
                                .frame(height: leftBlockHeight)
                                .nowPlayingContent(isExpanded: isExpanded, order: 2)
                        } else {
                            Color.clear
                                .frame(maxWidth: .infinity)
                                .frame(height: leftBlockHeight)
                        }
                    }
                    .padding(.horizontal, hPad)
                    .padding(.bottom, bottomPad)
                    .frame(width: geo.size.width, height: geo.size.height, alignment: .center)
                    .clipped()
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .ignoresSafeArea()
        .preferredColorScheme(.dark)
    }

    @ViewBuilder
    private var backdrop: some View {
        let baseRGB = app.playback.fluidColors.base
        ZStack {
            // Instant full-bleed base fill guarantees zero flash even on very first frame
            Color(
                red: Double(baseRGB.x),
                green: Double(baseRGB.y),
                blue: Double(baseRGB.z)
            )
            .ignoresSafeArea()

            if app.settings.dynamicBg {
                FluidBgMetalView(
                    colors: app.playback.fluidColors,
                    isPlaying: isPresented && app.playback.isPlaying,
                    isVisible: isMounted
                )
                .ignoresSafeArea()

                // Light scrim preserving vivid fluid motion while ensuring lyric WCAG AA+ contrast
                Color.black.opacity(0.14)
                    .ignoresSafeArea()
            } else {
                staticBackdrop
                    .ignoresSafeArea()
            }
        }
    }

    /// Clean calm static backdrop when `dynamicBg` is disabled so ON vs OFF is unmistakable.
    private var staticBackdrop: some View {
        LinearGradient(
            colors: [
                Color(red: 0.08, green: 0.085, blue: 0.095),
                Color(red: 0.045, green: 0.048, blue: 0.055),
            ],
            startPoint: .top,
            endPoint: .bottom
        )
    }

    /// Ultra-clean top bar: only the subtle borderless left dismiss capsule (also bound to Esc).
    private var topBar: some View {
        HStack {
            Button(action: onDismiss) {
                HStack(spacing: 5) {
                    Image(systemName: "chevron.down")
                        .font(.system(size: 12, weight: .semibold))
                    Text("action.close")
                        .font(.system(size: 12, weight: .medium))
                }
                .foregroundStyle(.white.opacity(isDismissHovered ? 0.96 : 0.84))
                .padding(.horizontal, 13)
                .padding(.vertical, 6)
                .softGlass(.immersive, in: Capsule(style: .continuous), isHovered: isDismissHovered)
                .contentShape(Capsule())
            }
            .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
            .onHover { isDismissHovered = $0 }
            .animation(.easeOut(duration: 0.16), value: isDismissHovered)
            .keyboardShortcut(.cancelAction)
            .help("Esc")

            Spacer()
        }
    }

    private func leftColumn(
        availableWidth: CGFloat,
        coverSide: CGFloat,
        compact: Bool,
        vSpacing: CGFloat,
        playBtnSize: CGFloat
    ) -> some View {
        let contentWidth = max(240, min(availableWidth - 8, max(coverSide, 280)))
        let orb0 = app.playback.fluidColors.orbs.first ?? SIMD4<Float>(0.2, 0.3, 0.4, 0.4)
        let coverGlowColor = Color(red: Double(orb0.x), green: Double(orb0.y), blue: Double(orb0.z))
        let qualityBadge = QualityBadge.from(rawType: app.playback.actualQuality)
            ?? app.playback.currentTrack?.bestQualityBadge()

        let trackId = app.playback.currentTrack?.id
        let swapDirection = app.playback.trackSwapDirection

        return VStack(spacing: vSpacing) {
            NowPlayingCoverView(isExpanded: isExpanded, side: coverSide, cornerRadius: compact ? 16 : 22) { cornerRadius in
                ZStack {
                    CachedAsyncImage(urlString: app.playback.currentTrack?.img, maxPixelSize: 720) {
                        coverPlaceholder
                    }
                    .frame(width: coverSide, height: coverSide)
                    .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                    .id(trackId)
                    .transition(Motion.trackSwap(direction: swapDirection, distance: 90))
                }
                .frame(width: coverSide, height: coverSide)
                .animation(Motion.pop, value: trackId)
                .shadow(color: coverGlowColor.opacity(isExpanded ? 0.36 : 0), radius: compact ? 26 : 38, y: compact ? 8 : 14)
                .shadow(color: .black.opacity(isExpanded ? 0.42 : 0), radius: compact ? 16 : 24, y: compact ? 10 : 14)
                // Collapsed artwork must match the dock slot exactly, so the paused shrink applies only while expanded.
                .scaleEffect(app.playback.isPlaying || !isExpanded ? 1.0 : 0.94)
                .animation(Motion.breath, value: app.playback.isPlaying)
            }
            .zIndex(1)

            // Fused title + SD/HQ/SQ/HR badge on top row, clean artist name below
            ZStack {
                VStack(spacing: 6) {
                    HStack(spacing: 8) {
                        Text(app.playback.currentTrack?.name ?? String(localized: "dock.no_track"))
                            .font(.system(size: compact ? 19 : 22, weight: .bold))
                            .foregroundStyle(.white)
                            .lineLimit(1)
                            .truncationMode(.tail)

                        if let badge = qualityBadge {
                            Text(badge.text)
                                .font(.system(size: 10, weight: .bold))
                                .foregroundStyle(.white.opacity(0.92))
                                .padding(.horizontal, 6.5)
                                .padding(.vertical, 2)
                                .background(.white.opacity(0.16), in: Capsule())
                                .fixedSize()
                        }
                    }

                    Text(app.playback.currentTrack?.singer ?? String(localized: "dock.no_artist"))
                        .font(.system(size: compact ? 13 : 14, weight: .medium))
                        .foregroundStyle(.white.opacity(0.76))
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
                .id(trackId)
                .transition(Motion.trackSwap(direction: swapDirection, distance: 44))
            }
            .animation(Motion.pop, value: trackId)
            .frame(maxWidth: contentWidth)
            .nowPlayingContent(isExpanded: isExpanded, order: 0)

            if let errorMsg = app.playback.errorMessage {
                HStack(spacing: 8) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .font(.system(size: 12))
                        .foregroundStyle(Color.red.opacity(0.95))
                    Text(errorMsg)
                        .font(.system(size: 11.5, weight: .medium))
                        .foregroundStyle(.white.opacity(0.94))
                        .lineLimit(2)
                        .truncationMode(.tail)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Button("action.retry") {
                        app.togglePlayPause()
                    }
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 4.5)
                    .softGlass(.immersive, in: Capsule(style: .continuous))
                    .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .frame(maxWidth: contentWidth)
                .softGlass(.immersive, in: RoundedRectangle(cornerRadius: 12, style: .continuous), tint: Color.red.opacity(0.26))
                .nowPlayingContent(isExpanded: isExpanded, order: 1)
            }

            // Single unified elastic luminous progress bar
            LiquidProgressScrubber(
                style: .immersive,
                accentColor: app.effectiveAccentColor
            ) { target in
                app.seek(to: target)
            }
            .frame(maxWidth: contentWidth)
            .nowPlayingContent(isExpanded: isExpanded, order: 1)

            HStack(spacing: compact ? 14 : 18) {
                LiquidGlassCircleButton(
                    systemImage: app.playback.playMode.symbolName,
                    fontSize: compact ? 14 : 15,
                    size: 38,
                    tint: app.playback.playMode == .listLoop ? .white.opacity(0.84) : app.effectiveAccentColor,
                    useClearGlass: true
                ) {
                    app.cyclePlayMode()
                }

                LiquidGlassCircleButton(
                    systemImage: "backward.fill",
                    fontSize: compact ? 16 : 18,
                    size: 42,
                    tint: .white.opacity(0.94),
                    useClearGlass: true
                ) {
                    app.playPreviousTrack()
                }
                .help("⌘←")

                Button { app.togglePlayPause() } label: {
                    ZStack {
                        if app.playback.isLoading {
                            LiquidLoadingSpinner(
                                color: Color.black.opacity(0.86),
                                size: compact ? 19 : 22,
                                lineWidth: 2.5
                            )
                        } else {
                            Image(systemName: app.playback.isPlaying ? "pause.fill" : "play.fill")
                                .font(.system(size: compact ? 19 : 21, weight: .bold))
                                .foregroundStyle(.black)
                                .contentTransition(Motion.symbolSwap)
                                .offset(x: app.playback.isPlaying ? 0 : 1.5)
                        }
                    }
                    .animation(Motion.pop, value: app.playback.isPlaying)
                    .frame(width: playBtnSize, height: playBtnSize)
                    .background(Circle().fill(.white.opacity(0.95)))
                    .shadow(color: .white.opacity(0.24), radius: 14, y: 4)
                }
                .buttonStyle(BouncyButtonStyle(pressedScale: 0.84))

                LiquidGlassCircleButton(
                    systemImage: "forward.fill",
                    fontSize: compact ? 16 : 18,
                    size: 42,
                    tint: .white.opacity(0.94),
                    useClearGlass: true
                ) {
                    app.playNextTrack()
                }
                .help("⌘→")

                LiquidGlassCircleButton(
                    systemImage: app.playback.isCurrentLiked ? "heart.fill" : "heart",
                    fontSize: compact ? 15 : 16,
                    size: 38,
                    tint: app.playback.isCurrentLiked ? Color.red : .white.opacity(0.86),
                    useClearGlass: true,
                    likeState: LikeState(trackId: trackId, isLiked: app.playback.isCurrentLiked)
                ) {
                    if let cur = app.playback.currentTrack {
                        app.toggleFavorite(cur)
                    }
                }
                .help("⌘L")
            }
            .nowPlayingContent(isExpanded: isExpanded, order: 2)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var coverPlaceholder: some View {
        RoundedRectangle(cornerRadius: 18, style: .continuous)
            .fill(.white.opacity(0.08))
            .overlay(
                Image(systemName: "music.note")
                    .font(.system(size: 56))
                    .foregroundStyle(.white.opacity(0.4))
            )
    }
}

/// Isolated lyric column subscribing to `activeLyricIndex` & scroll state so Metal backdrop
/// and album art are never invalidated on every lyric line advance.
private struct NowPlayingLyricColumnView: View {
    @Environment(AppStateModel.self) private var app
    @State private var isUserScrollingLyrics = false
    @State private var isLyricAreaHovered = false
    @State private var resumeFollowDeadline: Date?
    @State private var resumeFollowTask: Task<Void, Never>?

    var body: some View {
        let lyrics = app.playback.lyrics
        let activeIdx = app.playback.activeLyricIndex

        ZStack(alignment: .bottom) {
            if app.playback.isLoadingLyrics {
                LiquidLoadingSpinner(color: .white.opacity(0.82), size: 22, lineWidth: 2.2)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if lyrics.lines.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "quote.bubble")
                        .font(.system(size: 28))
                        .foregroundStyle(.white.opacity(0.45))
                    Text("lyrics.empty")
                        .font(.system(size: 15, weight: .medium))
                        .foregroundStyle(.white.opacity(0.65))
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollViewReader { proxy in
                    ScrollView(.vertical, showsIndicators: false) {
                        LazyVStack(alignment: .center, spacing: 18) {
                            Spacer().frame(height: 110)

                            ForEach(lyrics.lines) { line in
                                let isActive = line.id == activeIdx
                                LyricLineRowView(
                                    line: line,
                                    offsetMs: lyrics.offsetMs,
                                    isActive: isActive,
                                    showTranslation: app.settings.showLyricTranslation,
                                    showRoma: app.settings.showLyricRoma,
                                    onSeek: {
                                        isUserScrollingLyrics = false
                                        resumeFollowDeadline = nil
                                        resumeFollowTask?.cancel()
                                        resumeFollowTask = nil
                                        app.seek(to: Double(line.timeMs) / 1000.0)
                                    }
                                )
                                .id(line.id)
                            }

                            Spacer().frame(height: 140)
                        }
                        .padding(.horizontal, 12)
                    }
                    .mask(
                        LinearGradient(
                            stops: [
                                .init(color: .clear, location: 0.0),
                                .init(color: .black, location: 0.12),
                                .init(color: .black, location: 0.86),
                                .init(color: .clear, location: 1.0),
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    .onScrollPhaseChange { _, newPhase in
                        if newPhase == .interacting || newPhase == .decelerating {
                            pauseAutoFollowTemporarily()
                        }
                    }
                    .onChange(of: activeIdx) { _, newIdx in
                        guard !isUserScrollingLyrics, newIdx >= 0 else { return }
                        withAnimation(.spring(response: 0.42, dampingFraction: 0.90)) {
                            proxy.scrollTo(newIdx, anchor: .center)
                        }
                    }
                    .onAppear {
                        if activeIdx >= 0 {
                            proxy.scrollTo(activeIdx, anchor: .center)
                        }
                    }
                    .overlay(alignment: .bottom) {
                        if isUserScrollingLyrics && activeIdx >= 0 {
                            Button {
                                isUserScrollingLyrics = false
                                resumeFollowDeadline = nil
                                resumeFollowTask?.cancel()
                                resumeFollowTask = nil
                                withAnimation(.spring(response: 0.42, dampingFraction: 0.90)) {
                                    proxy.scrollTo(activeIdx, anchor: .center)
                                }
                            } label: {
                                Label("lyrics.back_to_current", systemImage: "arrow.uturn.left")
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 15)
                                    .padding(.vertical, 8)
                                    .contentShape(Capsule())
                            }
                            .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
                            .softGlass(.immersive, in: Capsule(style: .continuous))
                            .padding(.bottom, 16)
                        }
                    }
                }
            }

            // Subtle hover-revealed borderless lyric toggles at bottom-right (keeps top bar 100% clean)
            HStack {
                Spacer()
                HStack(spacing: 6) {
                    Button {
                        app.settings.showLyricTranslation.toggle()
                        app.persistSettings()
                    } label: {
                        Text("lyrics.toggle.translation")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(app.settings.showLyricTranslation ? Color.white : Color.white.opacity(0.66))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .softGlass(
                                .immersive,
                                in: Capsule(style: .continuous),
                                tint: app.settings.showLyricTranslation ? app.effectiveAccentColor.opacity(0.36) : nil
                            )
                            .contentShape(Capsule())
                    }
                    .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))

                    Button {
                        app.settings.showLyricRoma.toggle()
                        app.persistSettings()
                    } label: {
                        Text("lyrics.toggle.roma")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(app.settings.showLyricRoma ? Color.white : Color.white.opacity(0.66))
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .softGlass(
                                .immersive,
                                in: Capsule(style: .continuous),
                                tint: app.settings.showLyricRoma ? app.effectiveAccentColor.opacity(0.36) : nil
                            )
                            .contentShape(Capsule())
                    }
                    .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))

                    Button {
                        app.toggleDesktopLyrics()
                    } label: {
                        Image(systemName: app.settings.desktopLyricEnabled ? "captions.bubble.fill" : "captions.bubble")
                            .font(.system(size: 12.5))
                            .foregroundStyle(app.settings.desktopLyricEnabled ? Color.white : Color.white.opacity(0.78))
                            .frame(width: 28, height: 26)
                            .softGlass(
                                .immersive,
                                in: Circle(),
                                tint: app.settings.desktopLyricEnabled ? app.effectiveAccentColor.opacity(0.36) : nil
                            )
                            .contentShape(Circle())
                    }
                    .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
                    .help("⌘⇧L")

                    if app.canShowCommentsForCurrentTrack {
                        Button {
                            app.toggleComments()
                        } label: {
                            Image(systemName: app.isCommentsPresented ? "text.bubble.fill" : "text.bubble")
                                .font(.system(size: 12.5))
                                .foregroundStyle(app.isCommentsPresented ? Color.white : Color.white.opacity(0.78))
                                .frame(width: 28, height: 26)
                                .softGlass(
                                    .immersive,
                                    in: Circle(),
                                    tint: app.isCommentsPresented ? app.effectiveAccentColor.opacity(0.36) : nil
                                )
                                .contentShape(Circle())
                        }
                        .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
                        .help(String(localized: "dock.comments"))
                    }
                }
                .opacity(isLyricAreaHovered ? 0.96 : 0.0)
                .animation(.easeInOut(duration: 0.22), value: isLyricAreaHovered)
            }
            .padding(.trailing, 8)
            .padding(.bottom, 8)
        }
        .onHover { isLyricAreaHovered = $0 }
        .onDisappear {
            resumeFollowTask?.cancel()
            resumeFollowTask = nil
            resumeFollowDeadline = nil
        }
    }

    private func pauseAutoFollowTemporarily() {
        isUserScrollingLyrics = true
        resumeFollowDeadline = Date().addingTimeInterval(4.0)
        guard resumeFollowTask == nil else { return }
        resumeFollowTask = Task { @MainActor in
            defer { resumeFollowTask = nil }
            while !Task.isCancelled {
                guard let deadline = resumeFollowDeadline else { break }
                let remaining = deadline.timeIntervalSinceNow
                if remaining <= 0 {
                    resumeFollowDeadline = nil
                    isUserScrollingLyrics = false
                    break
                }
                let sleepNs = UInt64(max(0.05, remaining) * 1_000_000_000.0)
                try? await Task.sleep(nanoseconds: sleepNs)
            }
        }
    }
}

private struct LyricLineRowView: View {
    let line: ParsedLyricLine
    let offsetMs: Int
    let isActive: Bool
    let showTranslation: Bool
    let showRoma: Bool
    let onSeek: () -> Void
    @State private var isHovered = false

    var body: some View {
        VStack(alignment: .center, spacing: 5) {
            if isActive {
                ActiveWordLyricText(line: line, offsetMs: offsetMs, fontSize: 24)
                    .multilineTextAlignment(.center)
            } else {
                Text(line.text)
                    .font(.system(size: 21, weight: .semibold))
                    .foregroundStyle(.white.opacity(isHovered ? 0.74 : 0.36))
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if showRoma, let roma = line.roma, !roma.isEmpty {
                Text(roma)
                    .font(.system(size: isActive ? 13 : 12, weight: .regular))
                    .foregroundStyle(.white.opacity(isActive ? 0.68 : 0.28))
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if showTranslation, let trans = line.translation, !trans.isEmpty {
                Text(trans)
                    .font(.system(size: isActive ? 15.5 : 13.5, weight: .medium))
                    .foregroundStyle(.white.opacity(isActive ? 0.80 : 0.32))
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .center)
        .padding(.vertical, 6)
        .padding(.horizontal, 12)
        .background(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(.white.opacity(isHovered ? 0.08 : 0.0))
        )
        .scaleEffect(isActive ? 1.0 : (Motion.isLively ? 0.90 : 0.95), anchor: .center)
        .animation(Motion.lyric, value: isActive)
        .contentShape(Rectangle())
        .onHover { isHovered = $0 }
        .onTapGesture(perform: onSeek)
    }
}

/// Isolated subview subscribing to high-frequency `app.progress.currentSeconds`
/// ONLY for the single currently active line, delivering smooth word-by-word luminance sweep.
struct ActiveWordLyricText: View {
    @Environment(AppStateModel.self) private var app
    let line: ParsedLyricLine
    let offsetMs: Int
    let fontSize: CGFloat

    var body: some View {
        let posMs = Int(app.progress.currentSeconds * 1000.0)
        if line.words.isEmpty {
            Text(line.text)
                .font(.system(size: fontSize, weight: .bold))
                .foregroundStyle(.white)
                .fixedSize(horizontal: false, vertical: true)
        } else {
            Text(attributedWordLyric(positionMs: posMs))
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func attributedWordLyric(positionMs: Int) -> AttributedString {
        var result = AttributedString()
        let baseFont = Font.system(size: fontSize, weight: .bold)
        for span in line.words {
            let p = LyricEngine.wordProgress(
                for: span,
                lineStartMs: line.timeMs,
                offsetMs: offsetMs,
                positionMs: positionMs
            )
            let opacity = 0.42 + 0.58 * p
            var chunk = AttributedString(span.text)
            chunk.font = baseFont
            chunk.foregroundColor = Color.white.opacity(opacity)
            result.append(chunk)
        }
        return result
    }
}
