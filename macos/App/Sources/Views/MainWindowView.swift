import AppKit
import SwiftUI
import UniformTypeIdentifiers
import XmusicCore

struct MainWindowView: View {
    @Environment(AppStateModel.self) private var app
    @FocusState private var isSearchFieldFocused: Bool

    @State private var isDropTargeted = false
    @State private var showNewPlaylistPopover = false
    @State private var newPlaylistName = ""
    @State private var renamingPlaylist: UserPlaylistInfo?
    @State private var renameDraft = ""
    @State private var playlistFilterQuery = ""

    private var primaryText: Color { .primary }
    private var secondaryText: Color { .secondary }
    private var borderColor: Color { Color.primary.opacity(0.08) }

    var body: some View {
        @Bindable var app = app
        ZStack {
            NavigationSplitView {
                sidebar
                    .navigationSplitViewColumnWidth(min: 204, ideal: 232, max: 280)
            } detail: {
                ZStack(alignment: .bottom) {
                    Color(nsColor: .windowBackgroundColor)
                        .ignoresSafeArea()

                    contentArea
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)

                    FloatingPlayerDockView(
                        accentColor: app.effectiveAccentColor,
                        primaryText: primaryText,
                        secondaryText: secondaryText
                    )
                    .padding(.horizontal, 24)
                    .padding(.bottom, 16)

                    if let toast = app.toastMessage {
                        ToastBannerOverlay(message: toast)
                    }
                }
                .inspector(isPresented: $app.isInspectorPresented) {
                    QueueInspectorContainerView(
                        accentColor: app.effectiveAccentColor,
                        secondaryText: secondaryText
                    )
                    .inspectorColumnWidth(min: 256, ideal: 292, max: 360)
                }
                .toolbar {
                    if !app.isNowPlayingPresented {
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
                                withAnimation(.spring(response: 0.34, dampingFraction: 0.86)) {
                                    app.isNowPlayingPresented = true
                                }
                            } label: {
                                Label("command.palette.now_playing", systemImage: "sparkles.tv")
                            }
                            .help(String(localized: "command.palette.now_playing"))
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
            }

            if isDropTargeted {
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .strokeBorder(app.effectiveAccentColor, style: StrokeStyle(lineWidth: 2, dash: [8, 5]))
                    .background(app.effectiveAccentColor.opacity(0.06), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                    .padding(12)
                    .allowsHitTesting(false)
            }

            if app.isNowPlayingPresented {
                NowPlayingOverlayView {
                    withAnimation(.spring(response: 0.34, dampingFraction: 0.86)) {
                        app.isNowPlayingPresented = false
                    }
                }
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .zIndex(5)
            }

            if app.isCommandPalettePresented {
                CommandPaletteOverlayView(
                    primaryText: primaryText,
                    secondaryText: secondaryText
                )
                .zIndex(10)
            }
        }
        .tint(app.effectiveAccentColor)
        .onDrop(of: [.fileURL], isTargeted: $isDropTargeted) { providers in
            handleFileDrop(providers)
        }
        .onExitCommand {
            if app.isCommandPalettePresented {
                app.isCommandPalettePresented = false
            } else if app.isNowPlayingPresented {
                withAnimation(.spring(response: 0.30, dampingFraction: 0.88)) {
                    app.isNowPlayingPresented = false
                }
            } else if app.activeSongListDetail != nil {
                app.closeSongListDetail()
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: .xmusicFocusSearch)) { _ in
            app.selectedSidebar = .search
            isSearchFieldFocused = true
        }
        .onChange(of: app.selectedSidebar) { _, newValue in
            playlistFilterQuery = ""
            if newValue == .songLists {
                if app.activeSongListDetail == nil {
                    app.loadSongLists()
                }
            } else if newValue == .leaderboards {
                app.loadLeaderboards()
            } else {
                app.onSidebarSelectionChanged(newValue)
            }
        }
        .sheet(item: $renamingPlaylist) { target in
            VStack(alignment: .leading, spacing: 14) {
                Text("playlist.rename.title")
                    .font(.system(size: 15, weight: .semibold))
                TextField("playlist.name.placeholder", text: $renameDraft)
                    .textFieldStyle(.roundedBorder)
                    .onSubmit {
                        app.renameUserPlaylist(id: target.id, newName: renameDraft)
                        renamingPlaylist = nil
                    }
                HStack {
                    Spacer()
                    Button("action.cancel") { renamingPlaylist = nil }
                    Button("action.save") {
                        app.renameUserPlaylist(id: target.id, newName: renameDraft)
                        renamingPlaylist = nil
                    }
                    .buttonStyle(.glassProminent)
                    .disabled(renameDraft.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
            .padding(20)
            .frame(width: 320)
        }
        .alert(
            "playlist.refresh.confirm_title",
            isPresented: Binding(
                get: { app.pendingPlaylistRefreshConfirm != nil },
                set: { if !$0 { app.cancelPendingPlaylistRefresh() } }
            ),
            presenting: app.pendingPlaylistRefreshConfirm
        ) { _ in
            Button("action.cancel", role: .cancel) {
                app.cancelPendingPlaylistRefresh()
            }
            Button("action.refresh") {
                app.confirmPendingPlaylistRefresh()
            }
        } message: { pending in
            Text(String(format: String(localized: "playlist.refresh.confirm_message"), pending.playlist.name))
        }
    }

    private func handleFileDrop(_ providers: [NSItemProvider]) -> Bool {
        let matching = providers.filter { $0.hasItemConformingToTypeIdentifier(UTType.fileURL.identifier) }
        guard !matching.isEmpty else { return false }
        let group = DispatchGroup()
        let lock = NSLock()
        var urls: [URL] = []
        for provider in matching {
            group.enter()
            provider.loadItem(forTypeIdentifier: UTType.fileURL.identifier, options: nil) { item, _ in
                defer { group.leave() }
                if let data = item as? Data, let url = URL(dataRepresentation: data, relativeTo: nil) {
                    lock.withLock { urls.append(url) }
                } else if let url = item as? URL {
                    lock.withLock { urls.append(url) }
                }
            }
        }
        group.notify(queue: .main) {
            app.handleDroppedURLs(urls)
        }
        return true
    }

    // MARK: - Sidebar

    private var sidebar: some View {
        MainSidebarView(
            showNewPlaylistPopover: $showNewPlaylistPopover,
            newPlaylistName: $newPlaylistName,
            renamingPlaylist: $renamingPlaylist,
            renameDraft: $renameDraft,
            onCommitNewPlaylist: commitNewPlaylist
        )
    }

    private func commitNewPlaylist() {
        let trimmed = newPlaylistName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        app.createUserPlaylist(name: trimmed)
        newPlaylistName = ""
        showNewPlaylistPopover = false
    }

    // MARK: - Main Detail Content Router

    private var contentArea: some View {
        MainDetailContentView(
            primaryText: primaryText,
            secondaryText: secondaryText,
            borderColor: borderColor,
            playlistFilterQuery: $playlistFilterQuery,
            isSearchFieldFocused: $isSearchFieldFocused
        )
    }
}

private struct ToastBannerOverlay: View {
    let message: String

    var body: some View {
        VStack {
            Text(message)
                .font(.system(size: 12.5, weight: .medium))
                .foregroundStyle(.primary)
                .padding(.horizontal, 16)
                .padding(.vertical, 9)
                .glassEffect(.regular, in: .capsule)
                .shadow(color: .black.opacity(0.12), radius: 14, y: 6)
                .padding(.top, 14)
            Spacer()
        }
        .transition(.opacity.combined(with: .move(edge: .top)))
        .allowsHitTesting(false)
    }
}

private struct QueueInspectorContainerView: View {
    @Environment(AppStateModel.self) private var app
    let accentColor: Color
    let secondaryText: Color

    var body: some View {
        QueueInspectorView(
            tracks: app.playback.queue,
            currentTrackId: app.playback.currentTrack?.id,
            isPlaying: app.playback.isPlaying,
            prefetchedTrackId: app.playback.prefetchedTrackId,
            playMode: app.playback.playMode,
            playModeLabel: app.playModeLabel(app.playback.playMode),
            accentColor: accentColor,
            secondaryText: secondaryText,
            onPlay: { app.playTrack($0) },
            onCyclePlayMode: { app.cyclePlayMode() }
        )
    }
}

private struct MainSidebarView: View {
    @Environment(AppStateModel.self) private var app
    @Binding var showNewPlaylistPopover: Bool
    @Binding var newPlaylistName: String
    @Binding var renamingPlaylist: UserPlaylistInfo?
    @Binding var renameDraft: String
    let onCommitNewPlaylist: () -> Void

    var body: some View {
        @Bindable var app = app
        List(selection: $app.selectedSidebar) {
            Section("nav.section.discover") {
                ForEach(NavigationSection.discover) { item in
                    Label(item.titleKey, systemImage: item.systemImage)
                        .font(.system(size: 13, weight: .medium))
                        .lineLimit(1)
                        .truncationMode(.tail)
                        .tag(item.selection)
                }
            }
            Section("nav.section.library") {
                ForEach(NavigationSection.library) { item in
                    HStack(spacing: 8) {
                        Label(item.titleKey, systemImage: item.systemImage)
                            .font(.system(size: 13, weight: .medium))
                            .lineLimit(1)
                            .truncationMode(.tail)
                        Spacer()
                        let count = sidebarCount(for: item)
                        if count > 0 {
                            Text("\(count)")
                                .font(.system(size: 11, weight: .medium))
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                    }
                    .tag(item.selection)
                }
            }
            Section {
                ForEach(app.userPlaylists) { list in
                    let cover = app.tracksForPlaylist(list.id).first?.img
                    HStack(spacing: 8) {
                        CachedAsyncImage(urlString: cover, maxPixelSize: 48) {
                            RoundedRectangle(cornerRadius: 5, style: .continuous)
                                .fill(app.effectiveAccentColor.opacity(0.14))
                                .overlay(
                                    Image(systemName: "music.note.list")
                                        .font(.system(size: 10, weight: .medium))
                                        .foregroundStyle(app.effectiveAccentColor)
                                )
                        }
                        .frame(width: 20, height: 20)
                        .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))

                        Text(list.name)
                            .font(.system(size: 13, weight: .medium))
                            .lineLimit(1)
                            .truncationMode(.tail)

                        Spacer()
                        if app.refreshingPlaylistId == list.id || app.autoRefreshingPlaylistId == list.id {
                            ProgressView()
                                .controlSize(.mini)
                        } else {
                            HStack(spacing: 5) {
                                if app.pendingAutoRefreshPlaylistIds.contains(list.id) {
                                    Circle()
                                        .fill(app.effectiveAccentColor)
                                        .frame(width: 6, height: 6)
                                        .help(String(localized: "playlist.refresh.update_available"))
                                }
                                let count = app.playlistTrackCount(list.id)
                                if count > 0 {
                                    Text("\(count)")
                                        .font(.system(size: 11, weight: .medium))
                                        .monospacedDigit()
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                    .tag(SidebarSelection.userPlaylist(list.id))
                    .contextMenu {
                        if app.canRefreshUserPlaylist(list) {
                            Button("playlist.menu.refresh") {
                                app.refreshUserPlaylist(list)
                            }
                            .disabled(app.refreshingPlaylistId != nil || app.autoRefreshingPlaylistId != nil)
                        }
                        Button("playlist.menu.rename") {
                            renameDraft = list.name
                            renamingPlaylist = list
                        }
                        Button("playlist.menu.delete", role: .destructive) {
                            app.deleteUserPlaylist(id: list.id)
                        }
                    }
                }
            } header: {
                HStack {
                    Text("nav.section.playlists")
                    Spacer()
                    Button {
                        newPlaylistName = ""
                        showNewPlaylistPopover = true
                    } label: {
                        Image(systemName: "plus")
                            .font(.system(size: 11, weight: .semibold))
                    }
                    .buttonStyle(.plain)
                    .help(String(localized: "playlist.create.title"))
                    .popover(isPresented: $showNewPlaylistPopover, arrowEdge: .trailing) {
                        VStack(alignment: .leading, spacing: 10) {
                            Text("playlist.create.title")
                                .font(.system(size: 13, weight: .semibold))
                            TextField("playlist.name.placeholder", text: $newPlaylistName)
                                .textFieldStyle(.roundedBorder)
                                .onSubmit(onCommitNewPlaylist)
                            HStack {
                                Spacer()
                                Button("action.create", action: onCommitNewPlaylist)
                                    .buttonStyle(.glassProminent)
                                    .controlSize(.small)
                                    .disabled(newPlaylistName.trimmingCharacters(in: .whitespaces).isEmpty)
                            }
                        }
                        .padding(14)
                        .frame(width: 240)
                    }
                }
            }
        }
        .listStyle(.sidebar)
    }

    private func sidebarCount(for section: NavigationSection) -> Int {
        switch section {
        case .favorites: return app.favoriteTracks.count
        case .local: return app.localTracks.count
        case .downloads: return app.downloadTracks.count
        default: return 0
        }
    }
}

private struct CommandPaletteOverlayView: View {
    @Environment(AppStateModel.self) private var app
    @FocusState private var isCommandInputFocused: Bool
    let primaryText: Color
    let secondaryText: Color

    var body: some View {
        @Bindable var app = app
        ZStack {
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
                                app.selectedSidebar = .search
                                app.isCommandPalettePresented = false
                                app.commandQuery = ""
                                app.performSearch()
                            }
                        }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 12)

                Divider()

                let matches = app.commandPaletteMatches(for: app.commandQuery)
                ScrollView {
                    VStack(alignment: .leading, spacing: 4) {
                        if !matches.playlists.isEmpty {
                            Text("nav.section.playlists")
                                .font(.system(size: 10.5, weight: .semibold))
                                .foregroundStyle(secondaryText)
                                .padding(.horizontal, 10)
                                .padding(.top, 4)
                            ForEach(matches.playlists) { pl in
                                Button {
                                    app.selectedSidebar = .userPlaylist(pl.id)
                                    app.isNowPlayingPresented = false
                                    app.isCommandPalettePresented = false
                                    app.commandQuery = ""
                                } label: {
                                    HStack {
                                        Label(pl.name, systemImage: "music.note.list")
                                            .font(.system(size: 13))
                                            .foregroundStyle(primaryText)
                                        Spacer()
                                    }
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 6)
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        if !matches.tracks.isEmpty {
                            Text("nav.section.library")
                                .font(.system(size: 10.5, weight: .semibold))
                                .foregroundStyle(secondaryText)
                                .padding(.horizontal, 10)
                                .padding(.top, 4)
                            ForEach(matches.tracks) { track in
                                Button {
                                    app.playTrack(track)
                                    app.isCommandPalettePresented = false
                                    app.commandQuery = ""
                                } label: {
                                    HStack {
                                        Label(track.name, systemImage: "play.circle")
                                            .font(.system(size: 13))
                                            .foregroundStyle(primaryText)
                                            .lineLimit(1)
                                        Spacer()
                                        Text(track.singer)
                                            .font(.system(size: 11))
                                            .foregroundStyle(secondaryText)
                                            .lineLimit(1)
                                    }
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 6)
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        commandRow("command.palette.now_playing", systemImage: "sparkles.tv", shortcut: "") {
                            withAnimation(.spring(response: 0.30, dampingFraction: 0.88)) {
                                app.isNowPlayingPresented.toggle()
                            }
                        }
                        commandRow("play_mode.cycle", systemImage: app.playback.playMode.symbolName, shortcut: "⌘⇧P") {
                            app.cyclePlayMode()
                        }
                        commandRow("menu.toggle_lyrics", systemImage: "captions.bubble", shortcut: "⌘⇧L") {
                            app.toggleDesktopLyrics()
                        }
                        commandRow("menu.toggle_mini_player", systemImage: "rectangle.inset.bottomright.filled", shortcut: "⌘⇧M") {
                            app.toggleMiniPlayer()
                        }
                        commandRow("command.palette.toggle_inspector", systemImage: "sidebar.right", shortcut: "⌥⌘U") {
                            app.isInspectorPresented.toggle()
                        }
                        commandRow("command.palette.toggle_theme", systemImage: "circle.lefthalf.filled", shortcut: "") {
                            app.cycleThemeMode()
                        }
                        commandRow("command.palette.sync_now", systemImage: "arrow.triangle.2.circlepath", shortcut: "⌘R") {
                            app.syncNow()
                        }
                    }
                    .padding(.horizontal, 8)
                    .padding(.bottom, 10)
                }
                .frame(maxHeight: 360)
            }
            .frame(width: 560)
            .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .shadow(color: .black.opacity(0.22), radius: 32, y: 14)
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

/// Apple Music Tahoe-inspired Floating Liquid Glass Player Island.
/// Scrollable content glides directly underneath the translucent glass capsule for live refraction.
private struct FloatingPlayerDockView: View {
    @Environment(AppStateModel.self) private var app
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color

    @State private var showVolumePopover = false
    @State private var isCoverHovered = false

    var body: some View {
        GlassEffectContainer(spacing: 10) {
            VStack(spacing: 0) {
                GeometryReader { geo in
                    let w = geo.size.width
                    let isCompact = w < 580
                    let isUltraCompact = w < 450
                    let coverSize: CGFloat = isUltraCompact ? 40 : 44

                    HStack(spacing: isUltraCompact ? 8 : (isCompact ? 11 : 14)) {
                        // Concentric artwork + expand to immersive Now Playing
                        Button {
                            withAnimation(.spring(response: 0.34, dampingFraction: 0.86)) {
                                app.isNowPlayingPresented = true
                            }
                        } label: {
                            ZStack {
                                CachedAsyncImage(urlString: app.playback.currentTrack?.img, maxPixelSize: 128) {
                                    artworkPlaceholder
                                }
                                if isCoverHovered {
                                    Color.black.opacity(0.32)
                                    Image(systemName: "arrow.up.left.and.arrow.down.right")
                                        .font(.system(size: 12, weight: .semibold))
                                        .foregroundStyle(.white)
                                }
                            }
                            .frame(width: coverSize, height: coverSize)
                            .clipShape(Circle())
                            .shadow(color: .black.opacity(0.16), radius: 6, y: 2)
                            .scaleEffect(isCoverHovered ? 1.05 : 1.0)
                            .animation(.easeOut(duration: 0.16), value: isCoverHovered)
                        }
                        .buttonStyle(.plain)
                        .onHover { isCoverHovered = $0 }
                        .help(String(localized: "command.palette.now_playing"))

                        VStack(alignment: .leading, spacing: 2) {
                            Text(app.playback.currentTrack?.name ?? String(localized: "dock.no_track"))
                                .font(.system(size: 13.5, weight: .semibold))
                                .foregroundStyle(primaryText)
                                .lineLimit(1)
                                .truncationMode(.tail)
                            DockSubtitleText(secondaryText: secondaryText)
                        }
                        .frame(minWidth: 64, maxWidth: isCompact ? 164 : 236, alignment: .leading)
                        .contentShape(Rectangle())
                        .onTapGesture {
                            withAnimation(.spring(response: 0.34, dampingFraction: 0.86)) {
                                app.isNowPlayingPresented = true
                            }
                        }

                        Spacer(minLength: 4)

                        // Centered playback controls
                        HStack(spacing: isUltraCompact ? 9 : (isCompact ? 11 : 14)) {
                            if !isUltraCompact {
                                Button { app.cyclePlayMode() } label: {
                                    Image(systemName: app.playback.playMode.symbolName)
                                        .font(.system(size: 12.5, weight: .medium))
                                        .foregroundStyle(app.playback.playMode == .listLoop ? secondaryText : accentColor)
                                }
                                .buttonStyle(.plain)
                                .help(app.playModeLabel(app.playback.playMode))
                            }

                            Button { app.playPreviousTrack() } label: {
                                Image(systemName: "backward.fill")
                                    .font(.system(size: 14, weight: .medium))
                                    .foregroundStyle(primaryText.opacity(0.88))
                            }
                            .buttonStyle(.plain)
                            .help(String(localized: "dock.previous"))

                            Button { app.togglePlayPause() } label: {
                                ZStack {
                                    Circle()
                                        .fill(accentColor)
                                        .shadow(color: accentColor.opacity(0.32), radius: 8, y: 2)
                                    if app.playback.isLoading {
                                        ProgressView()
                                            .controlSize(.small)
                                            .tint(.white)
                                    } else {
                                        Image(systemName: app.playback.isPlaying ? "pause.fill" : "play.fill")
                                            .font(.system(size: 14, weight: .bold))
                                            .foregroundStyle(.white)
                                            .offset(x: app.playback.isPlaying ? 0 : 1)
                                    }
                                }
                                .frame(width: isUltraCompact ? 34 : 36, height: isUltraCompact ? 34 : 36)
                            }
                            .buttonStyle(.plain)
                            .help(String(localized: "dock.play_pause"))

                            Button { app.playNextTrack() } label: {
                                Image(systemName: "forward.fill")
                                    .font(.system(size: 14, weight: .medium))
                                    .foregroundStyle(primaryText.opacity(0.88))
                            }
                            .buttonStyle(.plain)
                            .help(String(localized: "dock.next"))
                        }
                        .fixedSize()

                        Spacer(minLength: 4)

                        // Right utility cluster
                        HStack(spacing: isUltraCompact ? 9 : (isCompact ? 10 : 12)) {
                            if !isCompact {
                                DockTimeLabel(secondaryText: secondaryText)

                                if !app.playback.actualQuality.isEmpty {
                                    Text(app.playback.actualQuality.uppercased())
                                        .font(.system(size: 9.5, weight: .semibold))
                                        .foregroundStyle(accentColor)
                                        .padding(.horizontal, 6)
                                        .frame(height: 17)
                                        .background(accentColor.opacity(0.14), in: Capsule())
                                        .fixedSize()
                                }
                            }

                            Button { showVolumePopover.toggle() } label: {
                                Image(systemName: app.playback.volume <= 0.01 ? "speaker.slash.fill" : "speaker.wave.2.fill")
                                    .font(.system(size: 13))
                                    .foregroundStyle(secondaryText)
                            }
                            .buttonStyle(.plain)
                            .popover(isPresented: $showVolumePopover, arrowEdge: .top) {
                                HStack(spacing: 8) {
                                    Image(systemName: "speaker.fill")
                                        .font(.system(size: 10))
                                        .foregroundStyle(.secondary)
                                    Slider(
                                        value: Binding(
                                            get: { app.playback.volume },
                                            set: { app.setVolume($0) }
                                        ),
                                        in: 0...1
                                    )
                                    .frame(width: 120)
                                    Image(systemName: "speaker.wave.3.fill")
                                        .font(.system(size: 10))
                                        .foregroundStyle(.secondary)
                                }
                                .padding(.horizontal, 14)
                                .padding(.vertical, 10)
                            }

                            Button {
                                if let cur = app.playback.currentTrack {
                                    app.toggleFavorite(cur)
                                }
                            } label: {
                                Image(systemName: app.playback.isCurrentLiked ? "heart.fill" : "heart")
                                    .font(.system(size: 13.5))
                                    .foregroundStyle(app.playback.isCurrentLiked ? Color.red : secondaryText)
                            }
                            .buttonStyle(.plain)
                            .help(String(localized: "dock.like"))

                            if !isUltraCompact {
                                Button {
                                    app.toggleDesktopLyrics()
                                } label: {
                                    Image(systemName: app.settings.desktopLyricEnabled ? "captions.bubble.fill" : "captions.bubble")
                                        .font(.system(size: 13.5))
                                        .foregroundStyle(app.settings.desktopLyricEnabled ? accentColor : secondaryText)
                                }
                                .buttonStyle(.plain)
                                .help("⌘⇧L")
                            }

                            Button {
                                withAnimation(.spring(response: 0.30, dampingFraction: 0.88)) {
                                    app.isInspectorPresented.toggle()
                                }
                            } label: {
                                Image(systemName: "list.bullet")
                                    .font(.system(size: 13.5, weight: .medium))
                                    .foregroundStyle(app.isInspectorPresented ? accentColor : secondaryText)
                            }
                            .buttonStyle(.plain)
                            .help(String(localized: "dock.queue"))
                        }
                        .fixedSize()
                    }
                    .padding(.leading, 11)
                    .padding(.trailing, isUltraCompact ? 14 : 18)
                    .frame(width: w, height: 59)
                }
                .frame(height: 59)

                DockProgressBar(accentColor: accentColor, onSeek: { app.seek(to: $0) })
                    .padding(.horizontal, 30)
                    .padding(.bottom, 3)
            }
            .frame(maxWidth: LiquidGlassMetrics.dockMaxWidth)
            .frame(height: LiquidGlassMetrics.dockHeight)
            .glassEffect(.regular.interactive(), in: .capsule)
            .shadow(color: .black.opacity(0.14), radius: 22, y: 10)
        }
    }

    private var artworkPlaceholder: some View {
        Circle()
            .fill(accentColor.opacity(0.16))
            .overlay(Image(systemName: "music.note").foregroundStyle(accentColor))
    }
}

/// Isolated subview so lyric line changes only repaint the dock subtitle.
private struct DockSubtitleText: View {
    @Environment(AppStateModel.self) private var app
    let secondaryText: Color

    var body: some View {
        Text(app.playback.errorMessage ?? app.playback.activeLyricText ?? app.playback.currentTrack?.singer ?? String(localized: "dock.no_artist"))
            .font(.system(size: 11))
            .foregroundStyle(app.playback.errorMessage == nil ? secondaryText : Color.red)
            .lineLimit(1)
            .truncationMode(.tail)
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
    @State private var draggingRatio: Double? = nil

    var body: some View {
        let activeBar = isHovered || draggingRatio != nil
        GeometryReader { geo in
            let dur = max(app.progress.durationSeconds, 0.0)
            let playbackRatio = dur > 0 ? min(max(app.progress.currentSeconds / dur, 0.0), 1.0) : 0.0
            let ratio = draggingRatio ?? playbackRatio
            ZStack(alignment: .leading) {
                Capsule(style: .continuous)
                    .fill(Color.primary.opacity(0.10))
                Capsule(style: .continuous)
                    .fill(accentColor)
                    .frame(width: max(0, geo.size.width * ratio))
            }
            .frame(height: activeBar ? 4.5 : 2.5)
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
                        let targetRatio = min(max(value.location.x / geo.size.width, 0.0), 1.0)
                        onSeek(dur * targetRatio)
                    }
            )
        }
        .frame(height: 6)
        .onHover { isHovered = $0 }
        .animation(.easeOut(duration: 0.14), value: activeBar)
    }
}

private struct QueueInspectorView: View {
    let tracks: [MusicTrack]
    let currentTrackId: String?
    let isPlaying: Bool
    let prefetchedTrackId: String?
    let playMode: PlayMode
    let playModeLabel: String
    let accentColor: Color
    let secondaryText: Color
    let onPlay: (MusicTrack) -> Void
    let onCyclePlayMode: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Text("inspector.title")
                    .font(.system(size: 16, weight: .bold))
                Spacer()
                Button(action: onCyclePlayMode) {
                    HStack(spacing: 4) {
                        Image(systemName: playMode.symbolName)
                            .font(.system(size: 11, weight: .medium))
                        Text(playModeLabel)
                            .font(.system(size: 11, weight: .medium))
                            .lineLimit(1)
                    }
                    .foregroundStyle(playMode == .listLoop ? secondaryText : accentColor)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                }
                .buttonStyle(.plain)
                .glassEffect(.regular.interactive(), in: .capsule)
                .help(playModeLabel)
            }
            .padding(.horizontal, 16)
            .padding(.top, 16)

            if tracks.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "music.note.list")
                        .font(.system(size: 28, weight: .light))
                        .foregroundStyle(secondaryText.opacity(0.65))
                    Text("inspector.empty")
                        .font(.system(size: 12.5))
                        .foregroundStyle(secondaryText)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVStack(spacing: 2) {
                        ForEach(tracks) { track in
                            let isCur = track.id == currentTrackId
                            QueueInspectorRowView(
                                track: track,
                                isCurrent: isCur,
                                isPlaying: isCur && isPlaying,
                                isPrefetched: track.id == prefetchedTrackId,
                                accentColor: accentColor,
                                secondaryText: secondaryText,
                                onPlay: { onPlay(track) }
                            )
                        }
                    }
                    .padding(.horizontal, 10)
                    .padding(.bottom, 16)
                }
                .scrollEdgeEffectStyle(.soft, for: .all)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }
}

private struct QueueInspectorRowView: View {
    let track: MusicTrack
    let isCurrent: Bool
    let isPlaying: Bool
    let isPrefetched: Bool
    let accentColor: Color
    let secondaryText: Color
    let onPlay: () -> Void
    @State private var isHovered = false

    var body: some View {
        HStack(spacing: 10) {
            ZStack {
                CachedAsyncImage(urlString: track.img, maxPixelSize: 80) {
                    RoundedRectangle(cornerRadius: 7, style: .continuous)
                        .fill(accentColor.opacity(0.14))
                        .overlay(
                            Image(systemName: "music.note")
                                .font(.system(size: 12))
                                .foregroundStyle(accentColor)
                        )
                }
                if isCurrent {
                    RoundedRectangle(cornerRadius: 7, style: .continuous)
                        .fill(Color.black.opacity(0.42))
                    LiquidGlassPlayingBars(isPlaying: isPlaying, tint: .white)
                } else if isHovered {
                    RoundedRectangle(cornerRadius: 7, style: .continuous)
                        .fill(Color.black.opacity(0.38))
                    Image(systemName: "play.fill")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.white)
                }
            }
            .frame(width: 34, height: 34)
            .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))

            VStack(alignment: .leading, spacing: 2) {
                Text(track.name)
                    .font(.system(size: 12.5, weight: isCurrent ? .semibold : .medium))
                    .foregroundStyle(isCurrent ? accentColor : .primary)
                    .lineLimit(1)
                Text(track.singer)
                    .font(.system(size: 11))
                    .foregroundStyle(secondaryText)
                    .lineLimit(1)
            }
            Spacer(minLength: 4)
            if isPrefetched {
                Image(systemName: "bolt.fill")
                    .font(.system(size: 9.5))
                    .foregroundStyle(accentColor)
                    .help(String(localized: "queue.prefetched_hint"))
            }
            Text(track.interval)
                .font(.system(size: 11))
                .monospacedDigit()
                .foregroundStyle(secondaryText)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .background(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(isCurrent ? accentColor.opacity(0.12) : (isHovered ? Color.primary.opacity(0.05) : Color.clear))
        )
        .contentShape(Rectangle())
        .onHover { isHovered = $0 }
        .onTapGesture(count: 2) { onPlay() }
    }
}
