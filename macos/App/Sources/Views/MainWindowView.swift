import SwiftUI
import XmusicCore

struct MainWindowView: View {
    @Environment(AppStateModel.self) private var app
    @Environment(\.colorScheme) private var colorScheme
    @FocusState private var isCommandInputFocused: Bool
    @FocusState private var isSearchFieldFocused: Bool

    private var palette: XmusicMacPalette {
        let seed = XmusicThemeSeeds.find(id: app.settings.themeSeedId).color
        return XmusicColorEngine.buildMacPalette(seed: seed, isDark: colorScheme == .dark)
    }

    private var canvasColor: Color {
        Color(red: palette.canvasBackground.r, green: palette.canvasBackground.g, blue: palette.canvasBackground.b)
    }

    private var primaryText: Color {
        Color(red: palette.textPrimary.r, green: palette.textPrimary.g, blue: palette.textPrimary.b)
    }

    private var secondaryText: Color {
        Color(red: palette.textSecondary.r, green: palette.textSecondary.g, blue: palette.textSecondary.b)
    }

    private var borderColor: Color {
        Color(red: palette.hairlineBorder.r, green: palette.hairlineBorder.g, blue: palette.hairlineBorder.b, opacity: palette.hairlineBorder.a)
    }

    var body: some View {
        @Bindable var app = app
        ZStack {
            NavigationSplitView {
                sidebar
                    .navigationSplitViewColumnWidth(min: 190, ideal: 220, max: 280)
            } detail: {
                ZStack(alignment: .bottom) {
                    canvasColor.ignoresSafeArea()

                    contentArea
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                        .padding(.bottom, 88)

                    FloatingPlayerDockView(
                        accentColor: app.effectiveAccentColor,
                        primaryText: primaryText,
                        secondaryText: secondaryText,
                        borderColor: borderColor
                    )
                    .padding(.horizontal, 20)
                    .padding(.bottom, 14)
                }
                .inspector(isPresented: $app.isInspectorPresented) {
                    QueueInspectorView(
                        tracks: app.playback.queue,
                        currentTrackId: app.playback.currentTrack?.id,
                        accentColor: app.effectiveAccentColor,
                        secondaryText: secondaryText,
                        onPlay: { app.playTrack($0) }
                    )
                    .inspectorColumnWidth(min: 240, ideal: 280, max: 360)
                }
                .toolbar {
                    ToolbarItem(placement: .navigation) {
                        Button {
                            app.isCommandPalettePresented = true
                        } label: {
                            Label("command.palette.open", systemImage: "command")
                        }
                        .help("⌘K")
                    }
                    ToolbarItem(placement: .primaryAction) {
                        Button {
                            withAnimation(.spring(response: 0.30, dampingFraction: 0.88)) {
                                app.isInspectorPresented.toggle()
                            }
                        } label: {
                            Label("dock.queue", systemImage: "sidebar.right")
                        }
                        .help("⌥⌘U")
                    }
                }
            }

            if app.isCommandPalettePresented {
                commandPaletteOverlay
            }
        }
        .tint(app.effectiveAccentColor)
        .onExitCommand {
            if app.isCommandPalettePresented {
                app.isCommandPalettePresented = false
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: .xmusicFocusSearch)) { _ in
            app.selectedSection = .search
            isSearchFieldFocused = true
        }
    }

    private var sidebar: some View {
        @Bindable var app = app
        return List(selection: $app.selectedSection) {
            Section("nav.section.discover") {
                ForEach(NavigationSection.discover) { item in
                    Label(item.titleKey, systemImage: item.systemImage)
                        .lineLimit(1)
                        .truncationMode(.tail)
                        .tag(item)
                }
            }
            Section("nav.section.library") {
                ForEach(NavigationSection.library) { item in
                    Label(item.titleKey, systemImage: item.systemImage)
                        .lineLimit(1)
                        .truncationMode(.tail)
                        .tag(item)
                }
            }
            Section("nav.section.playlists") {
                EmptyView()
            }
        }
        .listStyle(.sidebar)
    }

    @ViewBuilder
    private var contentArea: some View {
        switch app.selectedSection {
        case .search:
            searchScreen
        case .favorites:
            favoritesScreen
        default:
            VStack(alignment: .leading, spacing: 12) {
                Text(app.selectedSection.titleKey)
                    .font(.system(size: 22, weight: .bold))
                    .foregroundStyle(primaryText)
                    .lineLimit(1)
                    .truncationMode(.tail)
                Text("placeholder.milestone")
                    .font(.system(size: 13))
                    .foregroundStyle(secondaryText)
                Spacer()
            }
            .padding(.horizontal, 24)
            .padding(.top, 20)
        }
    }

    private var searchScreen: some View {
        @Bindable var app = app
        return VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 12) {
                Text("nav.search")
                    .font(.system(size: 22, weight: .bold))
                    .foregroundStyle(primaryText)
                    .lineLimit(1)

                Spacer()

                Picker("", selection: $app.searchSource) {
                    ForEach(SearchSourceFilter.allCases) { filter in
                        Text(filter.labelKey).tag(filter)
                    }
                }
                .pickerStyle(.segmented)
                .labelsHidden()
                .frame(maxWidth: 260)
                .onChange(of: app.searchSource) { _, _ in
                    if !app.searchKeyword.trimmingCharacters(in: .whitespaces).isEmpty {
                        app.performSearch()
                    }
                }
            }
            .padding(.horizontal, 24)
            .padding(.top, 16)

            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(secondaryText)
                TextField("search.placeholder", text: $app.searchKeyword)
                    .textFieldStyle(.plain)
                    .font(.system(size: 13))
                    .focused($isSearchFieldFocused)
                    .onSubmit {
                        app.performSearch()
                    }
                if app.isSearching {
                    ProgressView()
                        .controlSize(.small)
                }
                Button("search.action") {
                    app.performSearch()
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.small)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(
                RoundedRectangle(cornerRadius: 8, style: .continuous)
                    .fill(Color.primary.opacity(0.04))
            )
            .overlay(
                RoundedRectangle(cornerRadius: 8, style: .continuous)
                    .strokeBorder(borderColor, lineWidth: 0.5)
            )
            .padding(.horizontal, 24)

            if let err = app.searchError, app.searchResults.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 26))
                        .foregroundStyle(secondaryText)
                    Text(err)
                        .font(.system(size: 13))
                        .foregroundStyle(secondaryText)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if app.searchResults.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "music.note")
                        .font(.system(size: 28))
                        .foregroundStyle(secondaryText.opacity(0.7))
                    Text("search.hint")
                        .font(.system(size: 13))
                        .foregroundStyle(secondaryText)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                TrackListTableView(
                    tracks: app.searchResults,
                    currentTrackId: app.playback.currentTrack?.id,
                    likedIds: app.playback.likedIds,
                    accentColor: app.effectiveAccentColor,
                    primaryText: primaryText,
                    secondaryText: secondaryText,
                    borderColor: borderColor,
                    onPlay: { track in app.playTrack(track, fromList: app.searchResults) },
                    onEnqueueNext: { app.enqueueNext($0) },
                    onToggleLike: { app.playback.toggleLike($0.id) }
                )
            }
        }
    }

    private var favoritesScreen: some View {
        let pool = Dictionary((app.searchResults + app.playback.queue).map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let likedTracks = app.playback.likedIds.compactMap { pool[$0] }
        return VStack(alignment: .leading, spacing: 14) {
            Text("nav.favorites")
                .font(.system(size: 22, weight: .bold))
                .foregroundStyle(primaryText)
                .padding(.horizontal, 24)
                .padding(.top, 16)

            if likedTracks.isEmpty {
                Text("inspector.empty")
                    .font(.system(size: 13))
                    .foregroundStyle(secondaryText)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                TrackListTableView(
                    tracks: likedTracks,
                    currentTrackId: app.playback.currentTrack?.id,
                    likedIds: app.playback.likedIds,
                    accentColor: app.effectiveAccentColor,
                    primaryText: primaryText,
                    secondaryText: secondaryText,
                    borderColor: borderColor,
                    onPlay: { track in app.playTrack(track, fromList: likedTracks) },
                    onEnqueueNext: { app.enqueueNext($0) },
                    onToggleLike: { app.playback.toggleLike($0.id) }
                )
            }
        }
    }

    private var commandPaletteOverlay: some View {
        @Bindable var app = app
        return ZStack {
            Color.black.opacity(0.28)
                .ignoresSafeArea()
                .onTapGesture {
                    app.isCommandPalettePresented = false
                }

            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 10) {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(secondaryText)
                    TextField("command.palette.placeholder", text: $app.commandQuery)
                        .textFieldStyle(.plain)
                        .font(.system(size: 15))
                        .focused($isCommandInputFocused)
                        .onSubmit {
                            let q = app.commandQuery.trimmingCharacters(in: .whitespacesAndNewlines)
                            if !q.isEmpty {
                                app.searchKeyword = q
                                app.selectedSection = .search
                                app.isCommandPalettePresented = false
                                app.commandQuery = ""
                                app.performSearch()
                            }
                        }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)

                Divider()

                VStack(alignment: .leading, spacing: 4) {
                    commandRow("command.palette.toggle_inspector", systemImage: "sidebar.right", shortcut: "⌥⌘U") {
                        app.isInspectorPresented.toggle()
                    }
                    commandRow("command.palette.toggle_theme", systemImage: "circle.lefthalf.filled", shortcut: "") {
                        app.cycleThemeMode()
                    }
                    commandRow("command.palette.sync_now", systemImage: "arrow.triangle.2.circlepath", shortcut: "⌘R") {}
                }
                .padding(.horizontal, 8)
                .padding(.bottom, 10)
            }
            .frame(width: 560)
            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .strokeBorder(borderColor, lineWidth: 0.5)
            )
            .shadow(color: .black.opacity(0.24), radius: 24, y: 12)
            .onAppear { isCommandInputFocused = true }
        }
    }

    private func commandRow(
        _ titleKey: LocalizedStringKey,
        systemImage: String,
        shortcut: String,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            action()
            app.isCommandPalettePresented = false
        } label: {
            HStack {
                Label(titleKey, systemImage: systemImage)
                    .font(.system(size: 13))
                    .foregroundStyle(primaryText)
                Spacer()
                if !shortcut.isEmpty {
                    Text(shortcut)
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(secondaryText)
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 7)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

private struct TrackListTableView: View {
    let tracks: [MusicTrack]
    let currentTrackId: String?
    let likedIds: Set<String>
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let borderColor: Color
    let onPlay: (MusicTrack) -> Void
    let onEnqueueNext: (MusicTrack) -> Void
    let onToggleLike: (MusicTrack) -> Void

    @State private var hoveredTrackId: String?

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Text("#")
                    .frame(width: 58, alignment: .leading)
                Text("table.col.title")
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text("table.col.artist")
                    .frame(width: 150, alignment: .leading)
                Text("table.col.album")
                    .frame(width: 150, alignment: .leading)
                Text("table.col.duration")
                    .frame(width: 56, alignment: .trailing)
            }
            .font(.system(size: 11, weight: .medium))
            .foregroundStyle(secondaryText)
            .padding(.horizontal, 28)
            .padding(.vertical, 6)

            Divider()
                .padding(.horizontal, 24)

            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(Array(tracks.enumerated()), id: \.element.id) { index, track in
                        TrackRowView(
                            index: index + 1,
                            track: track,
                            isCurrent: track.id == currentTrackId,
                            isHovered: hoveredTrackId == track.id,
                            isLiked: likedIds.contains(track.id),
                            accentColor: accentColor,
                            primaryText: primaryText,
                            secondaryText: secondaryText,
                            onPlay: { onPlay(track) },
                            onEnqueueNext: { onEnqueueNext(track) },
                            onToggleLike: { onToggleLike(track) }
                        )
                        .onHover { inside in
                            if inside {
                                hoveredTrackId = track.id
                            } else if hoveredTrackId == track.id {
                                hoveredTrackId = nil
                            }
                        }
                        .contextMenu {
                            Button("table.menu.play") { onPlay(track) }
                            Button("table.menu.play_next") { onEnqueueNext(track) }
                            Button(likedIds.contains(track.id) ? "table.menu.unlike" : "table.menu.like") {
                                onToggleLike(track)
                            }
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 4)
            }
        }
    }
}

private struct TrackRowView: View {
    let index: Int
    let track: MusicTrack
    let isCurrent: Bool
    let isHovered: Bool
    let isLiked: Bool
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onPlay: () -> Void
    let onEnqueueNext: () -> Void
    let onToggleLike: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            HStack(spacing: 8) {
                Text("\(index)")
                    .font(.system(size: 11))
                    .monospacedDigit()
                    .foregroundStyle(isCurrent ? accentColor : secondaryText)
                    .frame(width: 20, alignment: .trailing)

                ZStack {
                    if let img = track.img, let url = URL(string: img) {
                        AsyncImage(url: url) { phase in
                            switch phase {
                            case .success(let image):
                                image.resizable().scaledToFill()
                            default:
                                RoundedRectangle(cornerRadius: 6, style: .continuous).fill(accentColor.opacity(0.14))
                            }
                        }
                    } else {
                        RoundedRectangle(cornerRadius: 6, style: .continuous).fill(accentColor.opacity(0.14))
                    }
                    if isHovered || isCurrent {
                        RoundedRectangle(cornerRadius: 6, style: .continuous)
                            .fill(Color.black.opacity(0.38))
                        Image(systemName: "play.fill")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(.white)
                    }
                }
                .frame(width: 32, height: 32)
                .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
            }
            .frame(width: 58, alignment: .leading)

            HStack(spacing: 6) {
                Text(track.name)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(isCurrent ? accentColor : primaryText)
                    .lineLimit(1)
                    .truncationMode(.tail)

                if let badge = track.bestQualityBadge() {
                    microBadge(badge.text, tint: accentColor)
                }
                microBadge(track.source.uppercased(), tint: secondaryText)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            Text(track.singer)
                .font(.system(size: 12))
                .foregroundStyle(secondaryText)
                .lineLimit(1)
                .truncationMode(.tail)
                .frame(width: 150, alignment: .leading)

            Text(track.albumName)
                .font(.system(size: 12))
                .foregroundStyle(secondaryText)
                .lineLimit(1)
                .truncationMode(.tail)
                .frame(width: 150, alignment: .leading)

            HStack(spacing: 8) {
                if isHovered {
                    Button(action: onToggleLike) {
                        Image(systemName: isLiked ? "heart.fill" : "heart")
                            .font(.system(size: 11))
                            .foregroundStyle(isLiked ? Color.red : secondaryText)
                    }
                    .buttonStyle(.plain)

                    Button(action: onEnqueueNext) {
                        Image(systemName: "text.line.first.and.arrowtriangle.forward")
                            .font(.system(size: 11))
                            .foregroundStyle(secondaryText)
                    }
                    .buttonStyle(.plain)
                } else {
                    Text(track.interval)
                        .font(.system(size: 11))
                        .monospacedDigit()
                        .foregroundStyle(secondaryText)
                }
            }
            .frame(width: 56, alignment: .trailing)
        }
        .padding(.horizontal, 12)
        .frame(height: 42)
        .background(
            RoundedRectangle(cornerRadius: 8, style: .continuous)
                .fill(isCurrent ? accentColor.opacity(0.10) : (isHovered ? Color.primary.opacity(0.05) : Color.clear))
        )
        .contentShape(Rectangle())
        .onTapGesture(count: 2) {
            onPlay()
        }
    }

    private func microBadge(_ text: String, tint: Color) -> some View {
        Text(text)
            .font(.system(size: 9.5, weight: .semibold))
            .foregroundStyle(tint)
            .padding(.horizontal, 4)
            .frame(height: 16)
            .background(tint.opacity(0.14), in: RoundedRectangle(cornerRadius: 4, style: .continuous))
            .fixedSize()
    }
}

private struct FloatingPlayerDockView: View {
    @Environment(AppStateModel.self) private var app
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let borderColor: Color

    @State private var showVolumePopover = false

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 14) {
                Group {
                    if let img = app.playback.currentTrack?.img, let url = URL(string: img) {
                        AsyncImage(url: url) { phase in
                            switch phase {
                            case .success(let image):
                                image.resizable().scaledToFill()
                            default:
                                artworkPlaceholder
                            }
                        }
                    } else {
                        artworkPlaceholder
                    }
                }
                .frame(width: 44, height: 44)
                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))

                VStack(alignment: .leading, spacing: 2) {
                    Text(app.playback.currentTrack?.name ?? String(localized: "dock.no_track"))
                        .font(.system(size: 13, weight: .medium))
                        .foregroundStyle(primaryText)
                        .lineLimit(1)
                        .truncationMode(.tail)
                    Text(app.playback.errorMessage ?? app.playback.currentTrack?.singer ?? String(localized: "dock.no_artist"))
                        .font(.system(size: 11))
                        .foregroundStyle(app.playback.errorMessage == nil ? secondaryText : Color.red)
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
                .frame(minWidth: 140, maxWidth: 230, alignment: .leading)

                Spacer(minLength: 8)

                HStack(spacing: 12) {
                    Button { app.playPreviousTrack() } label: {
                        Image(systemName: "backward.fill")
                    }
                    .buttonStyle(.plain)
                    .help(String(localized: "dock.previous"))

                    Button { app.togglePlayPause() } label: {
                        ZStack {
                            Circle().fill(accentColor)
                            if app.playback.isLoading {
                                ProgressView()
                                    .controlSize(.small)
                                    .tint(.white)
                            } else {
                                Image(systemName: app.playback.isPlaying ? "pause.fill" : "play.fill")
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundStyle(.white)
                            }
                        }
                        .frame(width: 34, height: 34)
                    }
                    .buttonStyle(.plain)
                    .help(String(localized: "dock.play_pause"))

                    Button { app.playNextTrack() } label: {
                        Image(systemName: "forward.fill")
                    }
                    .buttonStyle(.plain)
                    .help(String(localized: "dock.next"))
                }

                Spacer(minLength: 8)

                DockTimeLabel(secondaryText: secondaryText)

                if !app.playback.actualQuality.isEmpty {
                    Text(app.playback.actualQuality.uppercased())
                        .font(.system(size: 9.5, weight: .semibold))
                        .foregroundStyle(accentColor)
                        .padding(.horizontal, 5)
                        .frame(height: 16)
                        .background(accentColor.opacity(0.14), in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                }

                Button { showVolumePopover.toggle() } label: {
                    Image(systemName: app.playback.volume <= 0.01 ? "speaker.slash.fill" : "speaker.wave.2.fill")
                        .foregroundStyle(secondaryText)
                }
                .buttonStyle(.plain)
                .popover(isPresented: $showVolumePopover, arrowEdge: .top) {
                    Slider(
                        value: Binding(
                            get: { app.playback.volume },
                            set: { app.setVolume($0) }
                        ),
                        in: 0...1
                    )
                    .frame(width: 120)
                    .padding(12)
                }

                Button {
                    if let cur = app.playback.currentTrack {
                        app.playback.toggleLike(cur.id)
                    }
                } label: {
                    Image(systemName: app.playback.isCurrentLiked ? "heart.fill" : "heart")
                        .foregroundStyle(app.playback.isCurrentLiked ? Color.red : secondaryText)
                }
                .buttonStyle(.plain)
                .help(String(localized: "dock.like"))

                Button {
                    withAnimation(.spring(response: 0.30, dampingFraction: 0.88)) {
                        app.isInspectorPresented.toggle()
                    }
                } label: {
                    Image(systemName: "list.bullet")
                        .foregroundStyle(app.isInspectorPresented ? accentColor : secondaryText)
                }
                .buttonStyle(.plain)
                .help(String(localized: "dock.queue"))
            }
            .padding(.horizontal, 14)
            .frame(height: 59)

            DockProgressBar(accentColor: accentColor, onSeek: { app.seek(to: $0) })
        }
        .frame(maxWidth: 760)
        .frame(height: 62)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .strokeBorder(borderColor, lineWidth: 0.5)
        )
        .shadow(color: .black.opacity(0.14), radius: 18, y: 8)
    }

    private var artworkPlaceholder: some View {
        RoundedRectangle(cornerRadius: 8, style: .continuous)
            .fill(accentColor.opacity(0.16))
            .overlay(Image(systemName: "music.note").foregroundStyle(accentColor))
    }
}

/// Isolated subview so high-frequency progress updates never invalidate the main list.
private struct DockTimeLabel: View {
    @Environment(AppStateModel.self) private var app
    let secondaryText: Color

    var body: some View {
        Text(formatPlayTime(app.progress.currentSeconds))
            .font(.system(size: 11))
            .monospacedDigit()
            .foregroundStyle(secondaryText)
    }
}

private struct DockProgressBar: View {
    @Environment(AppStateModel.self) private var app
    let accentColor: Color
    let onSeek: (Double) -> Void
    @State private var isHovered = false

    var body: some View {
        GeometryReader { geo in
            let dur = max(app.progress.durationSeconds, 0.0)
            let ratio = dur > 0 ? min(max(app.progress.currentSeconds / dur, 0.0), 1.0) : 0.0
            ZStack(alignment: .leading) {
                Rectangle().fill(Color.primary.opacity(0.08))
                Rectangle().fill(accentColor).frame(width: geo.size.width * ratio)
            }
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onEnded { value in
                        guard dur > 0, geo.size.width > 0 else { return }
                        let targetRatio = min(max(value.location.x / geo.size.width, 0.0), 1.0)
                        onSeek(dur * targetRatio)
                    }
            )
        }
        .frame(height: isHovered ? 5 : 3)
        .onHover { isHovered = $0 }
        .animation(.easeOut(duration: 0.12), value: isHovered)
    }
}

private struct QueueInspectorView: View {
    let tracks: [MusicTrack]
    let currentTrackId: String?
    let accentColor: Color
    let secondaryText: Color
    let onPlay: (MusicTrack) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("inspector.title")
                .font(.system(size: 15, weight: .semibold))
                .padding(.horizontal, 16)
                .padding(.top, 14)

            if tracks.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "music.note.list")
                        .font(.system(size: 24))
                        .foregroundStyle(secondaryText)
                    Text("inspector.empty")
                        .font(.system(size: 12))
                        .foregroundStyle(secondaryText)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                List(tracks) { track in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(track.name)
                                .font(.system(size: 13, weight: .medium))
                                .foregroundStyle(track.id == currentTrackId ? accentColor : .primary)
                                .lineLimit(1)
                            Text(track.singer)
                                .font(.system(size: 11))
                                .foregroundStyle(secondaryText)
                                .lineLimit(1)
                        }
                        Spacer()
                        Text(track.interval)
                            .font(.system(size: 11))
                            .monospacedDigit()
                            .foregroundStyle(secondaryText)
                    }
                    .contentShape(Rectangle())
                    .onTapGesture(count: 2) {
                        onPlay(track)
                    }
                }
                .listStyle(.plain)
            }
        }
    }
}
