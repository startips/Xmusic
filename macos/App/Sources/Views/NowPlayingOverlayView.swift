import AppKit
import SwiftUI
import XmusicCore

/// Immersive full-window Now Playing overlay with Metal 4-Orb fluid background
/// and 42% / 58% two-column cover + Apple Music-grade word-by-word lyric stream.
struct NowPlayingOverlayView: View {
    @Environment(AppStateModel.self) private var app
    let onDismiss: () -> Void

    var body: some View {
        ZStack {
            if app.settings.dynamicBg {
                FluidBgMetalView(
                    colors: app.playback.fluidColors,
                    isPlaying: app.playback.isPlaying
                )
                .ignoresSafeArea()
            } else {
                staticBackdrop
                    .ignoresSafeArea()
            }

            // Subtle dark scrim for WCAG AA+ contrast on lyrics
            Color.black.opacity(0.24)
                .ignoresSafeArea()

            VStack(spacing: 0) {
                topBar
                    .padding(.horizontal, 24)
                    .padding(.top, 12)
                    .padding(.bottom, 6)

                GeometryReader { geo in
                    let hPad: CGFloat = geo.size.width < 960 ? 24 : 32
                    let colSpacing: CGFloat = geo.size.width < 960 ? 24 : 32
                    let bottomPad: CGFloat = geo.size.height < 540 ? 16 : 24
                    let innerWidth = max(400, geo.size.width - hPad * 2 - colSpacing)
                    let leftWidth = max(250, min(440, innerWidth * 0.42))
                    let contentHeight = max(240, geo.size.height - bottomPad)

                    HStack(spacing: colSpacing) {
                        leftColumn(availableWidth: leftWidth, availableHeight: contentHeight)
                            .frame(width: leftWidth, height: contentHeight)
                        NowPlayingLyricColumnView()
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                    .padding(.horizontal, hPad)
                    .padding(.bottom, bottomPad)
                    .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
                    .clipped()
                }
            }
        }
        .preferredColorScheme(.dark)
    }

    private var staticBackdrop: some View {
        let base = app.playback.fluidColors.base
        let orb0 = app.playback.fluidColors.orbs.first ?? SIMD4<Float>(0.2, 0.25, 0.35, 0.4)
        let baseColor = Color(red: Double(base.x), green: Double(base.y), blue: Double(base.z))
        let glowColor = Color(red: Double(orb0.x), green: Double(orb0.y), blue: Double(orb0.z)).opacity(0.45)
        return ZStack {
            baseColor
            RadialGradient(
                colors: [glowColor, Color.clear],
                center: .topLeading,
                startRadius: 40,
                endRadius: 640
            )
        }
    }

    private var topBar: some View {
        GlassEffectContainer(spacing: 10) {
            HStack(spacing: 10) {
                Button(action: onDismiss) {
                    HStack(spacing: 6) {
                        Image(systemName: "chevron.down")
                            .font(.system(size: 12.5, weight: .semibold))
                        Text("action.close")
                            .font(.system(size: 12, weight: .medium))
                    }
                    .foregroundStyle(.white.opacity(0.92))
                    .padding(.horizontal, 13)
                    .padding(.vertical, 6.5)
                    .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .glassEffect(.clear.interactive(), in: .capsule)
                .help("Esc")

                Spacer()

                if let track = app.playback.currentTrack {
                    HStack(spacing: 6) {
                        if !app.playback.actualQuality.isEmpty {
                            Text(app.playback.actualQuality.uppercased())
                        }
                        Text(track.source.uppercased())
                    }
                    .font(.system(size: 10.5, weight: .semibold))
                    .foregroundStyle(.white.opacity(0.84))
                    .padding(.horizontal, 11)
                    .padding(.vertical, 5)
                    .glassEffect(.clear, in: .capsule)

                    if !track.isLocal {
                        Button {
                            app.switchTrackSource(track)
                        } label: {
                            Image(systemName: "arrow.triangle.2.circlepath")
                                .font(.system(size: 12.5, weight: .medium))
                                .foregroundStyle(.white.opacity(0.88))
                                .frame(width: 30, height: 30)
                                .contentShape(Circle())
                        }
                        .buttonStyle(.plain)
                        .glassEffect(.clear.interactive(), in: .circle)
                        .help(String(localized: "table.menu.switch_source"))
                    }
                }

                Button {
                    app.settings.showLyricTranslation.toggle()
                    app.persistSettings()
                } label: {
                    Text("lyrics.toggle.translation")
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundStyle(app.settings.showLyricTranslation ? Color.white : Color.white.opacity(0.62))
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5.5)
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .glassEffect(
                    app.settings.showLyricTranslation
                        ? .clear.tint(app.effectiveAccentColor.opacity(0.45)).interactive()
                        : .clear.interactive(),
                    in: .capsule
                )

                Button {
                    app.settings.showLyricRoma.toggle()
                    app.persistSettings()
                } label: {
                    Text("lyrics.toggle.roma")
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundStyle(app.settings.showLyricRoma ? Color.white : Color.white.opacity(0.62))
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5.5)
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
                .glassEffect(
                    app.settings.showLyricRoma
                        ? .clear.tint(app.effectiveAccentColor.opacity(0.45)).interactive()
                        : .clear.interactive(),
                    in: .capsule
                )

                Button {
                    app.toggleDesktopLyrics()
                } label: {
                    Image(systemName: app.settings.desktopLyricEnabled ? "captions.bubble.fill" : "captions.bubble")
                        .font(.system(size: 13.5))
                        .foregroundStyle(app.settings.desktopLyricEnabled ? Color.white : Color.white.opacity(0.84))
                        .frame(width: 30, height: 30)
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .glassEffect(
                    app.settings.desktopLyricEnabled
                        ? .clear.tint(app.effectiveAccentColor.opacity(0.45)).interactive()
                        : .clear.interactive(),
                    in: .circle
                )
                .help("⌘⇧L")
            }
        }
    }

    private func leftColumn(availableWidth: CGFloat, availableHeight: CGFloat) -> some View {
        let hasVisualizer = app.settings.visualizerMode != "off"
        let hasError = app.playback.errorMessage != nil
        let compact = availableHeight < 540
        let vSpacing: CGFloat = compact ? 12 : 16
        let playBtnSize: CGFloat = compact ? 44 : 52
        let vizHeight: CGFloat = compact ? 24 : 32
        let titleBlockHeight: CGFloat = compact ? 42 : 48
        let scrubberHeight: CGFloat = 38
        let errorBannerHeight: CGFloat = 52
        let itemCount = 4 + (hasVisualizer ? 1 : 0) + (hasError ? 1 : 0)
        let nonCoverBudget = titleBlockHeight
            + scrubberHeight
            + playBtnSize
            + (hasVisualizer ? vizHeight : 0)
            + (hasError ? errorBannerHeight : 0)
            + CGFloat(itemCount + 1) * vSpacing
            + 12
        let maxCoverByHeight = availableHeight - nonCoverBudget
        let maxCoverByWidth = availableWidth - 24
        let coverSide = max(120, min(340, min(maxCoverByWidth, maxCoverByHeight)))
        let contentWidth = max(230, min(availableWidth - 12, max(coverSide, 260)))

        let orb0 = app.playback.fluidColors.orbs.first ?? SIMD4<Float>(0.2, 0.3, 0.4, 0.4)
        let coverGlowColor = Color(red: Double(orb0.x), green: Double(orb0.y), blue: Double(orb0.z))

        return VStack(spacing: vSpacing) {
            Spacer(minLength: 4)

            CachedAsyncImage(urlString: app.playback.currentTrack?.img, maxPixelSize: 720) {
                coverPlaceholder
            }
            .frame(width: coverSide, height: coverSide)
            .clipShape(RoundedRectangle(cornerRadius: compact ? 15 : 20, style: .continuous))
            .shadow(color: coverGlowColor.opacity(0.32), radius: compact ? 24 : 34, y: compact ? 8 : 12)
            .shadow(color: .black.opacity(0.42), radius: compact ? 16 : 24, y: compact ? 10 : 14)
            .scaleEffect(app.playback.isPlaying ? 1.0 : 0.94)
            .animation(.spring(response: 0.45, dampingFraction: 0.82), value: app.playback.isPlaying)

            VStack(spacing: 3) {
                Text(app.playback.currentTrack?.name ?? String(localized: "dock.no_track"))
                    .font(.system(size: compact ? 18 : 21, weight: .bold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                    .truncationMode(.tail)

                Text(app.playback.currentTrack?.singer ?? String(localized: "dock.no_artist"))
                    .font(.system(size: compact ? 13 : 14, weight: .medium))
                    .foregroundStyle(.white.opacity(0.72))
                    .lineLimit(1)
                    .truncationMode(.tail)
            }
            .frame(maxWidth: contentWidth)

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
                    .glassEffect(.clear.interactive(), in: .capsule)
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .frame(maxWidth: contentWidth)
                .glassEffect(.clear.tint(Color.red.opacity(0.30)), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            }

            if hasVisualizer {
                SpectrumVisualizerView(
                    analyzer: app.spectrumAnalyzer,
                    mode: app.settings.visualizerMode,
                    isPlaying: app.playback.isPlaying,
                    tint: .white
                )
                .frame(maxWidth: contentWidth)
                .frame(height: vizHeight)
            }

            NowPlayingScrubberView(accentColor: app.effectiveAccentColor) { target in
                app.seek(to: target)
            }
            .frame(maxWidth: contentWidth)

            GlassEffectContainer(spacing: compact ? 14 : 18) {
                HStack(spacing: compact ? 14 : 18) {
                    Button {
                        app.cyclePlayMode()
                    } label: {
                        Image(systemName: app.playback.playMode.symbolName)
                            .font(.system(size: compact ? 14 : 15, weight: .medium))
                            .foregroundStyle(app.playback.playMode == .listLoop ? .white.opacity(0.82) : app.effectiveAccentColor)
                            .frame(width: 36, height: 36)
                            .contentShape(Circle())
                    }
                    .buttonStyle(.plain)
                    .glassEffect(.clear.interactive(), in: .circle)
                    .help(app.playModeLabel(app.playback.playMode))

                    Button { app.playPreviousTrack() } label: {
                        Image(systemName: "backward.fill")
                            .font(.system(size: compact ? 16 : 18))
                            .foregroundStyle(.white.opacity(0.94))
                            .frame(width: 40, height: 40)
                            .contentShape(Circle())
                    }
                    .buttonStyle(.plain)
                    .glassEffect(.clear.interactive(), in: .circle)
                    .help("⌘←")

                    Button { app.togglePlayPause() } label: {
                        ZStack {
                            if app.playback.isLoading {
                                ProgressView()
                                    .controlSize(.small)
                                    .tint(.black)
                            } else {
                                Image(systemName: app.playback.isPlaying ? "pause.fill" : "play.fill")
                                    .font(.system(size: compact ? 18 : 20, weight: .bold))
                                    .foregroundStyle(.black)
                                    .offset(x: app.playback.isPlaying ? 0 : 1.5)
                            }
                        }
                        .frame(width: playBtnSize, height: playBtnSize)
                        .background(Circle().fill(.white.opacity(0.94)))
                        .shadow(color: .white.opacity(0.22), radius: 14, y: 4)
                    }
                    .buttonStyle(.plain)

                    Button { app.playNextTrack() } label: {
                        Image(systemName: "forward.fill")
                            .font(.system(size: compact ? 16 : 18))
                            .foregroundStyle(.white.opacity(0.94))
                            .frame(width: 40, height: 40)
                            .contentShape(Circle())
                    }
                    .buttonStyle(.plain)
                    .glassEffect(.clear.interactive(), in: .circle)
                    .help("⌘→")

                    Button {
                        if let cur = app.playback.currentTrack {
                            app.toggleFavorite(cur)
                        }
                    } label: {
                        Image(systemName: app.playback.isCurrentLiked ? "heart.fill" : "heart")
                            .font(.system(size: compact ? 15 : 16))
                            .foregroundStyle(app.playback.isCurrentLiked ? Color.red : .white.opacity(0.84))
                            .frame(width: 36, height: 36)
                            .contentShape(Circle())
                    }
                    .buttonStyle(.plain)
                    .glassEffect(.clear.interactive(), in: .circle)
                    .help("⌘L")
                }
            }

            Spacer(minLength: 4)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private var coverPlaceholder: some View {
        RoundedRectangle(cornerRadius: 16, style: .continuous)
            .fill(.white.opacity(0.08))
            .overlay(
                Image(systemName: "music.note")
                    .font(.system(size: 56))
                    .foregroundStyle(.white.opacity(0.4))
            )
    }
}

/// Isolated lyric column subscribing to `activeLyricIndex` & scroll state so Metal backdrop,
/// album art, and spectrum visualizer are never invalidated on every lyric line advance.
private struct NowPlayingLyricColumnView: View {
    @Environment(AppStateModel.self) private var app
    @State private var isUserScrollingLyrics = false
    @State private var resumeFollowDeadline: Date?
    @State private var resumeFollowTask: Task<Void, Never>?

    var body: some View {
        let lyrics = app.playback.lyrics
        let activeIdx = app.playback.activeLyricIndex

        ZStack(alignment: .bottom) {
            if app.playback.isLoadingLyrics {
                ProgressView()
                    .tint(.white)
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
                        LazyVStack(alignment: .leading, spacing: 20) {
                            Spacer().frame(height: 80)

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

                            Spacer().frame(height: 180)
                        }
                        .padding(.horizontal, 12)
                    }
                    .scrollEdgeEffectStyle(.soft, for: .vertical)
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
                            .buttonStyle(.plain)
                            .glassEffect(.clear.interactive(), in: .capsule)
                            .padding(.bottom, 16)
                        }
                    }
                }
            }
        }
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
        VStack(alignment: .leading, spacing: 5) {
            if isActive {
                ActiveWordLyricText(line: line, offsetMs: offsetMs, fontSize: 25)
            } else {
                Text(line.text)
                    .font(.system(size: 22, weight: .semibold))
                    .foregroundStyle(.white.opacity(isHovered ? 0.72 : 0.36))
                    .fixedSize(horizontal: false, vertical: true)
            }

            if showRoma, let roma = line.roma, !roma.isEmpty {
                Text(roma)
                    .font(.system(size: isActive ? 13 : 12, weight: .regular))
                    .foregroundStyle(.white.opacity(isActive ? 0.68 : 0.28))
                    .fixedSize(horizontal: false, vertical: true)
            }

            if showTranslation, let trans = line.translation, !trans.isEmpty {
                Text(trans)
                    .font(.system(size: isActive ? 16 : 14, weight: .medium))
                    .foregroundStyle(.white.opacity(isActive ? 0.80 : 0.32))
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.vertical, 6)
        .padding(.horizontal, 10)
        .background(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(.white.opacity(isHovered ? 0.08 : 0.0))
        )
        .scaleEffect(isActive ? 1.0 : 0.96, anchor: .leading)
        .animation(.spring(response: 0.42, dampingFraction: 0.90), value: isActive)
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

private struct NowPlayingScrubberView: View {
    @Environment(AppStateModel.self) private var app
    let accentColor: Color
    let onSeek: (Double) -> Void
    @State private var isHovered = false
    @State private var draggingRatio: Double? = nil

    var body: some View {
        let dur = max(app.progress.durationSeconds, 0.0)
        let playbackRatio = dur > 0 ? min(max(app.progress.currentSeconds / dur, 0.0), 1.0) : 0.0
        let ratio = draggingRatio ?? playbackRatio
        let displayedSec = dur > 0 ? dur * ratio : 0.0
        let activeBar = isHovered || draggingRatio != nil

        VStack(spacing: 6) {
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(.white.opacity(0.18))
                    Capsule()
                        .fill(.white.opacity(0.92))
                        .frame(width: max(0, geo.size.width * ratio))
                }
                .frame(height: activeBar ? 6 : 4)
                .frame(maxHeight: .infinity)
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { value in
                            guard dur > 0, geo.size.width > 0 else { return }
                            draggingRatio = min(max(value.location.x / geo.size.width, 0.0), 1.0)
                        }
                        .onEnded { value in
                            defer { draggingRatio = nil }
                            guard dur > 0, geo.size.width > 0 else { return }
                            let target = min(max(value.location.x / geo.size.width, 0.0), 1.0)
                            onSeek(dur * target)
                        }
                )
            }
            .frame(height: 16)
            .onHover { isHovered = $0 }
            .animation(.easeOut(duration: 0.12), value: activeBar)

            HStack {
                Text(formatPlayTime(displayedSec))
                    .font(.system(size: 11, weight: .medium))
                    .monospacedDigit()
                    .foregroundStyle(.white.opacity(0.68))
                Spacer()
                Text(formatPlayTime(dur))
                    .font(.system(size: 11, weight: .medium))
                    .monospacedDigit()
                    .foregroundStyle(.white.opacity(0.68))
            }
        }
    }
}
