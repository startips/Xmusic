import AppKit
import SwiftUI
import UniformTypeIdentifiers
import XmusicCore

struct MainWindowView: View {
    @Environment(AppStateModel.self) private var app
    @Environment(\.colorScheme) private var colorScheme
    @FocusState private var isSearchFieldFocused: Bool

    @State private var isDropTargeted = false
    @State private var showNewPlaylistPopover = false
    @State private var newPlaylistName = ""
    @State private var renamingPlaylist: UserPlaylistInfo?
    @State private var renameDraft = ""
    @State private var playlistFilterQuery = ""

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
                    .navigationSplitViewColumnWidth(min: 196, ideal: 224, max: 280)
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

                    if let toast = app.toastMessage {
                        ToastBannerOverlay(
                            message: toast,
                            primaryText: primaryText,
                            borderColor: borderColor
                        )
                    }
                }
                .inspector(isPresented: $app.isInspectorPresented) {
                    QueueInspectorContainerView(
                        accentColor: app.effectiveAccentColor,
                        secondaryText: secondaryText
                    )
                    .inspectorColumnWidth(min: 240, ideal: 280, max: 360)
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
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(app.effectiveAccentColor, style: StrokeStyle(lineWidth: 2, dash: [8, 5]))
                    .background(app.effectiveAccentColor.opacity(0.06), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .padding(10)
                    .allowsHitTesting(false)
            }

            if app.isNowPlayingPresented {
                NowPlayingOverlayView {
                    withAnimation(.spring(response: 0.30, dampingFraction: 0.88)) {
                        app.isNowPlayingPresented = false
                    }
                }
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .zIndex(5)
            }

            if app.isCommandPalettePresented {
                CommandPaletteOverlayView(
                    primaryText: primaryText,
                    secondaryText: secondaryText,
                    borderColor: borderColor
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
                    .buttonStyle(.borderedProminent)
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
    let primaryText: Color
    let borderColor: Color

    var body: some View {
        VStack {
            Text(message)
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(primaryText)
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(.ultraThinMaterial, in: Capsule())
                .overlay(Capsule().strokeBorder(borderColor, lineWidth: 0.5))
                .shadow(color: .black.opacity(0.16), radius: 10, y: 4)
                .padding(.top, 14)
            Spacer()
        }
        .transition(.opacity.combined(with: .move(edge: .top)))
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
                        .lineLimit(1)
                        .truncationMode(.tail)
                        .tag(item.selection)
                }
            }
            Section("nav.section.library") {
                ForEach(NavigationSection.library) { item in
                    HStack {
                        Label(item.titleKey, systemImage: item.systemImage)
                            .lineLimit(1)
                            .truncationMode(.tail)
                        Spacer()
                        let count = sidebarCount(for: item)
                        if count > 0 {
                            Text("\(count)")
                                .font(.system(size: 11))
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                    }
                    .tag(item.selection)
                }
            }
            Section {
                ForEach(app.userPlaylists) { list in
                    HStack {
                        Label(list.name, systemImage: "music.note.list")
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
                                        .font(.system(size: 11))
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
                                    .buttonStyle(.borderedProminent)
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

private struct MainDetailContentView: View {
    @Environment(AppStateModel.self) private var app
    let primaryText: Color
    let secondaryText: Color
    let borderColor: Color
    @Binding var playlistFilterQuery: String
    var isSearchFieldFocused: FocusState<Bool>.Binding

    @ViewBuilder
    var body: some View {
        switch app.selectedSidebar ?? .search {
        case .search:
            searchScreen
        case .songLists:
            songListsScreen
        case .leaderboards:
            leaderboardsScreen
        case .favorites:
            playlistScreen(
                title: String(localized: "nav.favorites"),
                listId: PlaylistRepository.listIdLove,
                tracks: app.favoriteTracks,
                showImportLocalButton: false
            )
        case .local:
            playlistScreen(
                title: String(localized: "nav.local"),
                listId: PlaylistRepository.listIdLocal,
                tracks: app.localTracks,
                showImportLocalButton: true
            )
        case .downloads:
            playlistScreen(
                title: String(localized: "nav.downloads"),
                listId: PlaylistRepository.listIdDownload,
                tracks: app.downloadTracks,
                showImportLocalButton: false
            )
        case .stats:
            statsScreen
        case .userPlaylist(let listId):
            let pl = app.userPlaylists.first(where: { $0.id == listId })
            let title = pl?.name ?? String(localized: "nav.section.playlists")
            playlistScreen(
                title: title,
                listId: listId,
                tracks: app.tracksForPlaylist(listId),
                showImportLocalButton: false,
                userPlaylist: pl
            )
        case .privateRadio:
            privateRadioScreen
        }
    }

    // MARK: - Private Radio Screen

    private var privateRadioScreen: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                HStack(spacing: 14) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("nav.private_radio")
                            .font(.system(size: 22, weight: .bold))
                            .foregroundStyle(primaryText)
                        Text("radio.subtitle")
                            .font(.system(size: 12.5))
                            .foregroundStyle(secondaryText)
                    }
                    Spacer()
                    if app.isLoadingRadio {
                        ProgressView().controlSize(.small)
                    }
                    Button {
                        app.startPrivateRadio(autoPlay: true)
                    } label: {
                        Label(
                            app.radioCandidates.isEmpty ? "radio.start" : "radio.refresh",
                            systemImage: app.radioCandidates.isEmpty ? "dot.radiowaves.left.and.right" : "arrow.clockwise"
                        )
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(app.isLoadingRadio)
                }

                VStack(alignment: .leading, spacing: 8) {
                    Text("radio.genres.title")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(primaryText)

                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 84, maximum: 120), spacing: 8)], spacing: 8) {
                        ForEach(RadioGenreCatalog.all) { genre in
                            let selected = app.tasteSummary.seedGenreIds.contains(genre.id)
                            Button {
                                app.toggleRadioSeedGenre(genre.id)
                            } label: {
                                Text(radioGenreLabel(genre.id))
                                    .font(.system(size: 12, weight: selected ? .semibold : .regular))
                                    .foregroundStyle(selected ? Color.white : primaryText)
                                    .lineLimit(1)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 6)
                                    .background(
                                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                                            .fill(selected ? app.effectiveAccentColor : Color.primary.opacity(0.05))
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                if !app.tasteSummary.topArtists.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("radio.taste.artists")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(primaryText)
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(app.tasteSummary.topArtists.prefix(8)) { artist in
                                    Text(artist.displayName)
                                        .font(.system(size: 11.5, weight: .medium))
                                        .foregroundStyle(primaryText)
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 5)
                                        .background(app.effectiveAccentColor.opacity(0.12), in: Capsule())
                                }
                            }
                        }
                    }
                }

                if app.radioCandidates.isEmpty {
                    VStack(spacing: 10) {
                        Image(systemName: "dot.radiowaves.left.and.right")
                            .font(.system(size: 28))
                            .foregroundStyle(secondaryText.opacity(0.7))
                        Text("radio.empty_hint")
                            .font(.system(size: 13))
                            .foregroundStyle(secondaryText)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 36)
                } else {
                    VStack(spacing: 4) {
                        ForEach(app.radioCandidates) { candidate in
                            let track = candidate.track
                            let isCur = app.playback.currentTrack?.id == track.id
                            HStack(spacing: 12) {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(track.name)
                                        .font(.system(size: 13, weight: .medium))
                                        .foregroundStyle(isCur ? app.effectiveAccentColor : primaryText)
                                        .lineLimit(1)
                                    HStack(spacing: 8) {
                                        Text(track.singer)
                                            .font(.system(size: 11.5))
                                            .foregroundStyle(secondaryText)
                                            .lineLimit(1)
                                        Text(radioReasonText(candidate.reason))
                                            .font(.system(size: 10, weight: .medium))
                                            .foregroundStyle(app.effectiveAccentColor)
                                            .padding(.horizontal, 6)
                                            .padding(.vertical, 2)
                                            .background(app.effectiveAccentColor.opacity(0.12), in: Capsule())
                                    }
                                }
                                Spacer()
                                Button {
                                    app.toggleFavorite(track)
                                } label: {
                                    Image(systemName: app.playback.likedIds.contains(track.id) ? "heart.fill" : "heart")
                                        .foregroundStyle(app.playback.likedIds.contains(track.id) ? Color.red : secondaryText)
                                }
                                .buttonStyle(.plain)

                                Button {
                                    app.dislikeRadioTrack(candidate)
                                } label: {
                                    Image(systemName: "hand.thumbsdown")
                                        .foregroundStyle(secondaryText)
                                }
                                .buttonStyle(.plain)
                                .help(String(localized: "radio.dislike"))

                                Button {
                                    app.playTrack(track, fromList: app.radioCandidates.map(\.track))
                                } label: {
                                    Image(systemName: "play.fill")
                                        .foregroundStyle(app.effectiveAccentColor)
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(
                                RoundedRectangle(cornerRadius: 8, style: .continuous)
                                    .fill(isCur ? app.effectiveAccentColor.opacity(0.10) : Color.primary.opacity(0.03))
                            )
                            .contentShape(Rectangle())
                            .onTapGesture(count: 2) {
                                app.playTrack(track, fromList: app.radioCandidates.map(\.track))
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 24)
            .padding(.top, 16)
            .padding(.bottom, 24)
        }
        .onAppear {
            app.refreshRadioTasteSummary()
        }
    }

    private func radioGenreLabel(_ id: String) -> LocalizedStringKey {
        switch id {
        case "mandopop": return "radio.genre.mandopop"
        case "cantopop": return "radio.genre.cantopop"
        case "western": return "radio.genre.western"
        case "folk": return "radio.genre.folk"
        case "rock": return "radio.genre.rock"
        case "rap": return "radio.genre.rap"
        case "acg": return "radio.genre.acg"
        case "jkpop": return "radio.genre.jkpop"
        case "guofeng": return "radio.genre.guofeng"
        case "light": return "radio.genre.light"
        default: return "radio.genre.mandopop"
        }
    }

    private func radioReasonText(_ reason: RadioTrackReason) -> String {
        switch reason.type {
        case .favoriteArtist:
            return reason.detail.isEmpty ? String(localized: "radio.reason.artist") : "\(String(localized: "radio.reason.artist")) · \(reason.detail)"
        case .nostalgicFavorite:
            return String(localized: "radio.reason.nostalgic")
        case .styleExplore:
            return reason.detail.isEmpty ? String(localized: "radio.reason.explore") : "\(String(localized: "radio.reason.explore")) · \(reason.detail)"
        case .similarTrack, .playlistCooccurrence:
            return String(localized: "radio.reason.similar")
        }
    }

    // MARK: - Search Screen (All + 5 Platforms)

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
                .frame(maxWidth: 440)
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
                    .focused(isSearchFieldFocused)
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
                makeTrackTable(tracks: app.searchResults, removableListId: nil)
            }
        }
    }

    // MARK: - SongLists Square

    @ViewBuilder
    private var songListsScreen: some View {
        @Bindable var app = app
        if let detail = app.activeSongListDetail {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 14) {
                    Button {
                        app.closeSongListDetail()
                    } label: {
                        Label("action.back", systemImage: "chevron.left")
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)

                    CachedAsyncImage(urlString: detail.info.img, maxPixelSize: 160) {
                        RoundedRectangle(cornerRadius: 10, style: .continuous).fill(app.effectiveAccentColor.opacity(0.14))
                    }
                    .frame(width: 64, height: 64)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))

                    VStack(alignment: .leading, spacing: 4) {
                        Text(detail.info.name)
                            .font(.system(size: 18, weight: .bold))
                            .foregroundStyle(primaryText)
                            .lineLimit(1)
                        HStack(spacing: 8) {
                            if !detail.info.author.isEmpty {
                                Text(detail.info.author)
                            }
                            Text("\(detail.list.count)")
                                .monospacedDigit()
                        }
                        .font(.system(size: 12))
                        .foregroundStyle(secondaryText)
                    }

                    Spacer()

                    Button {
                        app.refreshActiveSongListDetail()
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                    .help(String(localized: "action.refresh"))
                    .disabled(app.isLoadingSongListDetail)

                    Button {
                        if let first = detail.list.first {
                            app.playTrack(first, fromList: detail.list)
                        }
                    } label: {
                        Label("action.play_all", systemImage: "play.fill")
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.small)
                    .disabled(detail.list.isEmpty)

                    Button {
                        app.collectActiveSongList()
                    } label: {
                        Label("songlists.collect", systemImage: "plus.square.on.square")
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                    .disabled(detail.list.isEmpty)
                }
                .padding(.horizontal, 24)
                .padding(.top, 16)

                makeTrackTable(tracks: detail.list, removableListId: nil)
            }
        } else {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 12) {
                    Text("nav.song_lists")
                        .font(.system(size: 22, weight: .bold))
                        .foregroundStyle(primaryText)
                    if app.isLoadingSongLists || app.isLoadingSongListDetail {
                        ProgressView().controlSize(.small)
                    }
                    Spacer()
                    Picker("", selection: $app.songListSource) {
                        ForEach(PlatformSource.allCases) { src in
                            Text(src.labelKey).tag(src)
                        }
                    }
                    .pickerStyle(.segmented)
                    .labelsHidden()
                    .frame(maxWidth: 380)
                    .onChange(of: app.songListSource) { _, _ in
                        app.loadSongLists(force: false, closeDetail: true)
                    }

                    Button {
                        app.loadSongLists(force: true)
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                    .help(String(localized: "action.refresh"))
                    .disabled(app.isLoadingSongLists)
                }
                .padding(.horizontal, 24)
                .padding(.top, 16)

                if let err = app.songListError, app.songLists.isEmpty {
                    VStack(spacing: 10) {
                        Text(err).font(.system(size: 13)).foregroundStyle(secondaryText)
                        Button("action.retry") { app.loadSongLists(force: true) }
                            .controlSize(.small)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ScrollView {
                        LazyVGrid(
                            columns: [GridItem(.adaptive(minimum: 156, maximum: 188), spacing: 16)],
                            spacing: 18
                        ) {
                            ForEach(app.songLists) { item in
                                SongListCardView(
                                    item: item,
                                    accentColor: app.effectiveAccentColor,
                                    primaryText: primaryText,
                                    secondaryText: secondaryText,
                                    borderColor: borderColor
                                )
                                .onTapGesture {
                                    app.openSongList(item)
                                }
                            }
                        }
                        .padding(.horizontal, 24)
                        .padding(.bottom, 16)
                    }
                }
            }
        }
    }

    // MARK: - Leaderboards

    private var leaderboardsScreen: some View {
        @Bindable var app = app
        return VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 12) {
                Text("nav.leaderboards")
                    .font(.system(size: 22, weight: .bold))
                    .foregroundStyle(primaryText)
                if app.isLoadingLeaderboards || app.isLoadingLeaderboardTracks {
                    ProgressView().controlSize(.small)
                }
                Spacer()
                if !app.leaderboardTracks.isEmpty {
                    Button {
                        if let first = app.leaderboardTracks.first {
                            app.playTrack(first, fromList: app.leaderboardTracks)
                        }
                    } label: {
                        Label("action.play_all", systemImage: "play.fill")
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.small)
                }
                Picker("", selection: $app.leaderboardSource) {
                    ForEach(PlatformSource.allCases) { src in
                        Text(src.labelKey).tag(src)
                    }
                }
                .pickerStyle(.segmented)
                .labelsHidden()
                .frame(maxWidth: 380)
                .onChange(of: app.leaderboardSource) { _, _ in
                    app.loadLeaderboards(force: false)
                }

                Button {
                    app.refreshActiveLeaderboard()
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .buttonStyle(.bordered)
                .controlSize(.small)
                .help(String(localized: "action.refresh"))
                .disabled(app.isLoadingLeaderboardTracks)
            }
            .padding(.horizontal, 24)
            .padding(.top, 16)

            if !app.leaderboards.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(app.leaderboards) { board in
                            let selected = app.selectedLeaderboardId == board.id
                            Button {
                                app.selectLeaderboard(board)
                            } label: {
                                Text(board.name)
                                    .font(.system(size: 12, weight: selected ? .semibold : .regular))
                                    .foregroundStyle(selected ? Color.white : primaryText)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .background(
                                        Capsule().fill(selected ? app.effectiveAccentColor : Color.primary.opacity(0.06))
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 24)
                }
            }

            if let err = app.leaderboardError, app.leaderboardTracks.isEmpty {
                VStack(spacing: 10) {
                    Text(err).font(.system(size: 13)).foregroundStyle(secondaryText)
                    Button("action.retry") { app.loadLeaderboards(force: true) }
                        .controlSize(.small)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if app.leaderboardTracks.isEmpty && !app.isLoadingLeaderboardTracks && !app.isLoadingLeaderboards {
                Text("leaderboards.empty")
                    .font(.system(size: 13))
                    .foregroundStyle(secondaryText)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                makeTrackTable(tracks: app.leaderboardTracks, removableListId: nil)
            }
        }
    }

    // MARK: - Persistent Playlist Screen (Favorites / Local / Downloads / User Playlist)

    private func playlistScreen(
        title: String,
        listId: String,
        tracks: [MusicTrack],
        showImportLocalButton: Bool,
        userPlaylist: UserPlaylistInfo? = nil
    ) -> some View {
        let q = playlistFilterQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let filtered = q.isEmpty ? tracks : tracks.filter {
            $0.name.lowercased().contains(q)
                || $0.singer.lowercased().contains(q)
                || $0.albumName.lowercased().contains(q)
        }
        return VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 12) {
                Text(title)
                    .font(.system(size: 22, weight: .bold))
                    .foregroundStyle(primaryText)
                    .lineLimit(1)

                Text("\(tracks.count)")
                    .font(.system(size: 12, weight: .medium))
                    .monospacedDigit()
                    .foregroundStyle(secondaryText)

                Spacer()

                if showImportLocalButton {
                    Button {
                        app.refreshLocalTracks()
                    } label: {
                        if app.isRefreshingLocalTracks {
                            HStack(spacing: 6) {
                                ProgressView().controlSize(.mini)
                                Text("local.refresh")
                            }
                        } else {
                            Label("local.refresh", systemImage: "arrow.clockwise")
                        }
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                    .disabled(app.isRefreshingLocalTracks)

                    Button {
                        chooseLocalAudioFiles()
                    } label: {
                        Label("local.import_files", systemImage: "folder.badge.plus")
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                }

                if let pl = userPlaylist, app.canRefreshUserPlaylist(pl) {
                    let isRefreshing = (app.refreshingPlaylistId == pl.id || app.autoRefreshingPlaylistId == pl.id)
                    let hasPending = app.pendingAutoRefreshPlaylistIds.contains(pl.id)
                    Button {
                        app.refreshUserPlaylist(pl)
                    } label: {
                        if isRefreshing {
                            HStack(spacing: 6) {
                                ProgressView().controlSize(.mini)
                                Text("playlist.menu.refresh")
                            }
                        } else {
                            HStack(spacing: 6) {
                                Label("playlist.menu.refresh", systemImage: "arrow.clockwise")
                                if hasPending {
                                    Circle()
                                        .fill(app.effectiveAccentColor)
                                        .frame(width: 6, height: 6)
                                }
                            }
                        }
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                    .help(hasPending ? String(localized: "playlist.refresh.update_available") : "")
                    .disabled(app.refreshingPlaylistId != nil || app.autoRefreshingPlaylistId != nil)
                }

                if !filtered.isEmpty {
                    Button {
                        if let first = filtered.first {
                            app.playTrack(first, fromList: filtered)
                        }
                    } label: {
                        Label("action.play_all", systemImage: "play.fill")
                    }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.small)
                }
            }
            .padding(.horizontal, 24)
            .padding(.top, 16)

            if !tracks.isEmpty {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(secondaryText)
                    TextField("playlist.filter.placeholder", text: $playlistFilterQuery)
                        .textFieldStyle(.plain)
                        .font(.system(size: 12))
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(RoundedRectangle(cornerRadius: 7, style: .continuous).fill(Color.primary.opacity(0.04)))
                .overlay(RoundedRectangle(cornerRadius: 7, style: .continuous).strokeBorder(borderColor, lineWidth: 0.5))
                .padding(.horizontal, 24)
            }

            if filtered.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: showImportLocalButton ? "tray.and.arrow.down" : "music.note.list")
                        .font(.system(size: 26))
                        .foregroundStyle(secondaryText.opacity(0.75))
                    Text(showImportLocalButton ? "local.drop_hint" : "inspector.empty")
                        .font(.system(size: 13))
                        .foregroundStyle(secondaryText)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                makeTrackTable(tracks: filtered, removableListId: listId)
            }
        }
    }

    private func chooseLocalAudioFiles() {
        let panel = NSOpenPanel()
        panel.allowsMultipleSelection = true
        panel.canChooseDirectories = true
        panel.canChooseFiles = true
        if panel.runModal() == .OK {
            app.handleDroppedURLs(panel.urls)
        }
    }

    // MARK: - Listening Stats Screen

    private var statsScreen: some View {
        let snap = app.statsSnapshot
        return ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Text("nav.stats")
                    .font(.system(size: 22, weight: .bold))
                    .foregroundStyle(primaryText)

                LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 12)], spacing: 12) {
                    statMetricCard(title: "stats.total_time", value: formatStatsDuration(snap.totalSeconds))
                    statMetricCard(title: "stats.total_plays", value: "\(snap.totalPlays)")
                    statMetricCard(title: "stats.today", value: formatStatsDuration(snap.todaySeconds))
                    statMetricCard(title: "stats.streak", value: "\(snap.streakDays)")
                }

                // 24-Hour Listening Activity Distribution Chart
                VStack(alignment: .leading, spacing: 8) {
                    Text("stats.hourly_chart")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(primaryText)

                    let maxHour = max(1, snap.hourlySeconds.max() ?? 1)
                    HStack(alignment: .bottom, spacing: 4) {
                        ForEach(0..<24, id: \.self) { hour in
                            let val = hour < snap.hourlySeconds.count ? snap.hourlySeconds[hour] : 0
                            let ratio = CGFloat(val) / CGFloat(maxHour)
                            VStack(spacing: 4) {
                                RoundedRectangle(cornerRadius: 3, style: .continuous)
                                    .fill(val > 0 ? app.effectiveAccentColor.opacity(0.35 + 0.65 * Double(ratio)) : Color.primary.opacity(0.07))
                                    .frame(height: max(4, ratio * 64))
                                if hour % 6 == 0 {
                                    Text(String(format: "%02d", hour))
                                        .font(.system(size: 9))
                                        .monospacedDigit()
                                        .foregroundStyle(secondaryText)
                                } else {
                                    Text(" ")
                                        .font(.system(size: 9))
                                }
                            }
                            .frame(maxWidth: .infinity)
                        }
                    }
                    .frame(height: 82)
                    .padding(12)
                    .background(Color.primary.opacity(0.03), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(borderColor, lineWidth: 0.5))
                }

                if !snap.topArtists.isEmpty {
                    Text("stats.top_artists")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(primaryText)

                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(snap.topArtists.prefix(10)) { artist in
                                HStack(spacing: 6) {
                                    Text(artist.singer)
                                        .font(.system(size: 12, weight: .medium))
                                        .foregroundStyle(primaryText)
                                    Text("\(artist.playCount)")
                                        .font(.system(size: 11))
                                        .monospacedDigit()
                                        .foregroundStyle(app.effectiveAccentColor)
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(Color.primary.opacity(0.05), in: Capsule())
                            }
                        }
                    }
                }

                if !snap.topTracks.isEmpty {
                    Text("stats.top_tracks")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(primaryText)

                    VStack(spacing: 4) {
                        ForEach(Array(snap.topTracks.prefix(15).enumerated()), id: \.element.id) { idx, entry in
                            HStack(spacing: 12) {
                                Text("\(idx + 1)")
                                    .font(.system(size: 11))
                                    .monospacedDigit()
                                    .foregroundStyle(secondaryText)
                                    .frame(width: 22, alignment: .trailing)
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(entry.name)
                                        .font(.system(size: 13, weight: .medium))
                                        .foregroundStyle(primaryText)
                                        .lineLimit(1)
                                    Text(entry.singer)
                                        .font(.system(size: 11))
                                        .foregroundStyle(secondaryText)
                                        .lineLimit(1)
                                }
                                Spacer()
                                Text("\(entry.playCount)")
                                    .font(.system(size: 12, weight: .medium))
                                    .monospacedDigit()
                                    .foregroundStyle(app.effectiveAccentColor)
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(Color.primary.opacity(0.03), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                            .contentShape(Rectangle())
                            .onTapGesture(count: 2) {
                                if let t = entry.toMusicTrack() {
                                    app.playTrack(t)
                                }
                            }
                        }
                    }
                } else {
                    Text("stats.empty")
                        .font(.system(size: 13))
                        .foregroundStyle(secondaryText)
                        .padding(.top, 12)
                }
            }
            .padding(.horizontal, 24)
            .padding(.top, 16)
            .padding(.bottom, 20)
        }
    }

    private func statMetricCard(title: LocalizedStringKey, value: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title)
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(secondaryText)
            Text(value)
                .font(.system(size: 20, weight: .bold))
                .monospacedDigit()
                .foregroundStyle(primaryText)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(Color.primary.opacity(0.04), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(borderColor, lineWidth: 0.5))
    }

    private func formatStatsDuration(_ seconds: Int64) -> String {
        let mins = seconds / 60
        if mins < 60 { return "\(mins)m" }
        let hrs = mins / 60
        let rem = mins % 60
        return "\(hrs)h \(rem)m"
    }

    // MARK: - Shared Track Table Builder

    private func makeTrackTable(tracks: [MusicTrack], removableListId: String?) -> some View {
        TrackListTableView(
            tracks: tracks,
            currentTrackId: app.playback.currentTrack?.id,
            likedIds: app.playback.likedIds,
            userPlaylists: app.userPlaylists,
            accentColor: app.effectiveAccentColor,
            primaryText: primaryText,
            secondaryText: secondaryText,
            borderColor: borderColor,
            onPlay: { track in app.playTrack(track, fromList: tracks) },
            onEnqueueNext: { app.enqueueNext($0) },
            onToggleLike: { app.toggleFavorite($0) },
            onAddToPlaylist: { track, listId in app.addTracks([track], toPlaylist: listId) },
            onSwitchSource: { app.switchTrackSource($0) },
            onRemoveFromList: removableListId.map { listId in
                { track in app.removeTrack(track, fromPlaylist: listId) }
            }
        )
    }

    // MARK: - Command Palette
}

private struct CommandPaletteOverlayView: View {
    @Environment(AppStateModel.self) private var app
    @FocusState private var isCommandInputFocused: Bool
    let primaryText: Color
    let secondaryText: Color
    let borderColor: Color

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

private struct SongListCardView: View {
    let item: SongListItem
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let borderColor: Color
    @State private var isHovered = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ZStack(alignment: .bottomTrailing) {
                CachedAsyncImage(urlString: item.img, maxPixelSize: 360) {
                    RoundedRectangle(cornerRadius: 12, style: .continuous).fill(accentColor.opacity(0.14))
                }
                .aspectRatio(1, contentMode: .fill)
                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .strokeBorder(borderColor, lineWidth: 0.5)
                )

                if let playCount = item.playCount, !playCount.isEmpty {
                    Text(playCount)
                        .font(.system(size: 10, weight: .semibold))
                        .monospacedDigit()
                        .foregroundStyle(.white)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 3)
                        .background(Color.black.opacity(0.55), in: Capsule())
                        .padding(7)
                }
            }
            .scaleEffect(isHovered ? 1.02 : 1.0)
            .animation(.easeOut(duration: 0.14), value: isHovered)

            Text(item.name)
                .font(.system(size: 12.5, weight: .medium))
                .foregroundStyle(primaryText)
                .lineLimit(2)
                .truncationMode(.tail)
                .frame(height: 32, alignment: .topLeading)
        }
        .contentShape(Rectangle())
        .onHover { isHovered = $0 }
    }
}

private struct TrackListTableView: View {
    let tracks: [MusicTrack]
    let currentTrackId: String?
    let likedIds: Set<String>
    let userPlaylists: [UserPlaylistInfo]
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let borderColor: Color
    let onPlay: (MusicTrack) -> Void
    let onEnqueueNext: (MusicTrack) -> Void
    let onToggleLike: (MusicTrack) -> Void
    let onAddToPlaylist: (MusicTrack, String) -> Void
    let onSwitchSource: (MusicTrack) -> Void
    let onRemoveFromList: ((MusicTrack) -> Void)?

    var body: some View {
        GeometryReader { geo in
            let showAlbum = geo.size.width >= 640
            let artistWidth: CGFloat = geo.size.width >= 760 ? 150 : (geo.size.width >= 520 ? 120 : 92)
            let albumWidth: CGFloat = geo.size.width >= 820 ? 150 : 120

            VStack(spacing: 0) {
                HStack(spacing: 12) {
                    Text("#")
                        .frame(width: 58, alignment: .leading)
                    Text("table.col.title")
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Text("table.col.artist")
                        .frame(width: artistWidth, alignment: .leading)
                    if showAlbum {
                        Text("table.col.album")
                            .frame(width: albumWidth, alignment: .leading)
                    }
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
                                isLiked: likedIds.contains(track.id),
                                artistWidth: artistWidth,
                                albumWidth: albumWidth,
                                showAlbum: showAlbum,
                                accentColor: accentColor,
                                primaryText: primaryText,
                                secondaryText: secondaryText,
                                onPlay: { onPlay(track) },
                                onEnqueueNext: { onEnqueueNext(track) },
                                onToggleLike: { onToggleLike(track) }
                            )
                            .contextMenu {
                                Button("table.menu.play") { onPlay(track) }
                                Button("table.menu.play_next") { onEnqueueNext(track) }
                                Button(likedIds.contains(track.id) ? "table.menu.unlike" : "table.menu.like") {
                                    onToggleLike(track)
                                }
                                if !userPlaylists.isEmpty {
                                    Menu("table.menu.add_to_playlist") {
                                        ForEach(userPlaylists) { pl in
                                            Button(pl.name) {
                                                onAddToPlaylist(track, pl.id)
                                            }
                                        }
                                    }
                                }
                                if !track.isLocal {
                                    Divider()
                                    Button("table.menu.switch_source") {
                                        onSwitchSource(track)
                                    }
                                }
                                if let onRemoveFromList {
                                    Divider()
                                    Button("table.menu.remove", role: .destructive) {
                                        onRemoveFromList(track)
                                    }
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 4)
                }
            }
            .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
        }
    }
}

private struct TrackRowView: View {
    let index: Int
    let track: MusicTrack
    let isCurrent: Bool
    let isLiked: Bool
    let artistWidth: CGFloat
    let albumWidth: CGFloat
    let showAlbum: Bool
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onPlay: () -> Void
    let onEnqueueNext: () -> Void
    let onToggleLike: () -> Void

    @State private var isHovered = false

    var body: some View {
        HStack(spacing: 12) {
            HStack(spacing: 8) {
                Text("\(index)")
                    .font(.system(size: 11))
                    .monospacedDigit()
                    .foregroundStyle(isCurrent ? accentColor : secondaryText)
                    .frame(width: 20, alignment: .trailing)

                Button(action: onPlay) {
                    ZStack {
                        CachedAsyncImage(urlString: track.img, maxPixelSize: 80) {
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
                .buttonStyle(.plain)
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
                .frame(width: artistWidth, alignment: .leading)

            if showAlbum {
                Text(track.albumName)
                    .font(.system(size: 12))
                    .foregroundStyle(secondaryText)
                    .lineLimit(1)
                    .truncationMode(.tail)
                    .frame(width: albumWidth, alignment: .leading)
            }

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
        .onHover { isHovered = $0 }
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
            GeometryReader { geo in
                let w = geo.size.width
                let isCompact = w < 560
                let isUltraCompact = w < 440
                let coverSize: CGFloat = isUltraCompact ? 38 : 44

                HStack(spacing: isUltraCompact ? 8 : (isCompact ? 10 : 14)) {
                    Button {
                        withAnimation(.spring(response: 0.30, dampingFraction: 0.88)) {
                            app.isNowPlayingPresented = true
                        }
                    } label: {
                        CachedAsyncImage(urlString: app.playback.currentTrack?.img, maxPixelSize: 120) {
                            artworkPlaceholder
                        }
                        .frame(width: coverSize, height: coverSize)
                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                    }
                    .buttonStyle(.plain)
                    .help(String(localized: "command.palette.now_playing"))

                    VStack(alignment: .leading, spacing: 2) {
                        Text(app.playback.currentTrack?.name ?? String(localized: "dock.no_track"))
                            .font(.system(size: 13, weight: .medium))
                            .foregroundStyle(primaryText)
                            .lineLimit(1)
                            .truncationMode(.tail)
                        DockSubtitleText(secondaryText: secondaryText)
                    }
                    .frame(minWidth: 60, maxWidth: isCompact ? 160 : 230, alignment: .leading)
                    .contentShape(Rectangle())
                    .onTapGesture {
                        withAnimation(.spring(response: 0.30, dampingFraction: 0.88)) {
                            app.isNowPlayingPresented = true
                        }
                    }

                    Spacer(minLength: 4)

                    HStack(spacing: isUltraCompact ? 9 : (isCompact ? 10 : 12)) {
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
                            .frame(width: isUltraCompact ? 32 : 34, height: isUltraCompact ? 32 : 34)
                        }
                        .buttonStyle(.plain)
                        .help(String(localized: "dock.play_pause"))

                        Button { app.playNextTrack() } label: {
                            Image(systemName: "forward.fill")
                        }
                        .buttonStyle(.plain)
                        .help(String(localized: "dock.next"))
                    }
                    .fixedSize()

                    Spacer(minLength: 4)

                    HStack(spacing: isUltraCompact ? 9 : (isCompact ? 10 : 12)) {
                        if !isCompact {
                            DockTimeLabel(secondaryText: secondaryText)

                            if !app.playback.actualQuality.isEmpty {
                                Text(app.playback.actualQuality.uppercased())
                                    .font(.system(size: 9.5, weight: .semibold))
                                    .foregroundStyle(accentColor)
                                    .padding(.horizontal, 5)
                                    .frame(height: 16)
                                    .background(accentColor.opacity(0.14), in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                                    .fixedSize()
                            }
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
                                app.toggleFavorite(cur)
                            }
                        } label: {
                            Image(systemName: app.playback.isCurrentLiked ? "heart.fill" : "heart")
                                .foregroundStyle(app.playback.isCurrentLiked ? Color.red : secondaryText)
                        }
                        .buttonStyle(.plain)
                        .help(String(localized: "dock.like"))

                        if !isUltraCompact {
                            Button {
                                app.toggleDesktopLyrics()
                            } label: {
                                Image(systemName: app.settings.desktopLyricEnabled ? "captions.bubble.fill" : "captions.bubble")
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
                                .foregroundStyle(app.isInspectorPresented ? accentColor : secondaryText)
                        }
                        .buttonStyle(.plain)
                        .help(String(localized: "dock.queue"))
                    }
                    .fixedSize()
                }
                .padding(.horizontal, isUltraCompact ? 10 : 14)
                .frame(width: w, height: 59)
            }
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
                Rectangle().fill(Color.primary.opacity(0.08))
                Rectangle().fill(accentColor).frame(width: geo.size.width * ratio)
            }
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
        .frame(height: activeBar ? 5 : 3)
        .onHover { isHovered = $0 }
        .animation(.easeOut(duration: 0.12), value: activeBar)
    }
}

private struct QueueInspectorView: View {
    let tracks: [MusicTrack]
    let currentTrackId: String?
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
                    .font(.system(size: 15, weight: .semibold))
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
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(Color.primary.opacity(0.06), in: Capsule())
                }
                .buttonStyle(.plain)
                .help(playModeLabel)
            }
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
                    HStack(spacing: 8) {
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
                        if track.id == prefetchedTrackId {
                            Image(systemName: "bolt.fill")
                                .font(.system(size: 10))
                                .foregroundStyle(accentColor)
                                .help(String(localized: "queue.prefetched_hint"))
                        }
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
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }
}
