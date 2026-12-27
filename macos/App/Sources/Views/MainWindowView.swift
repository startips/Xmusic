import AppKit
import SwiftUI
import UniformTypeIdentifiers
import XmusicCore

struct MainWindowView: View {
    @Environment(AppStateModel.self) private var app
    @Environment(\.colorScheme) private var colorScheme
    @FocusState private var isSearchFieldFocused: Bool

    @State private var hoverOcclusion = HoverOcclusionModel()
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
        ZStack(alignment: .topLeading) {
            HStack(spacing: 0) {
                if app.isSidebarVisible {
                    sidebar
                        .frame(width: 228)
                        .background(
                            Color.primary.opacity(colorScheme == .dark ? 0.032 : 0.026)
                                .ignoresSafeArea(edges: .vertical)
                        )
                        .overlay(alignment: .trailing) {
                            Rectangle()
                                .fill(Color.primary.opacity(colorScheme == .dark ? 0.065 : 0.055))
                                .frame(width: 0.5)
                                .ignoresSafeArea(edges: .vertical)
                        }
                        .transition(.move(edge: .leading).combined(with: .opacity))
                }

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
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .inspector(isPresented: $app.isInspectorPresented) {
                    QueueInspectorContainerView(
                        accentColor: app.effectiveAccentColor,
                        secondaryText: secondaryText
                    )
                    .inspectorColumnWidth(min: 256, ideal: 292, max: 360)
                }
            }
            .animation(.spring(response: 0.28, dampingFraction: 0.90), value: app.isSidebarVisible)

            // Borderless sidebar toggle anchored cleanly beside the traffic lights (no NSToolbar overlap)
            if !app.isNowPlayingPresented {
                HoverCapsuleIconButton(
                    systemImage: "sidebar.left",
                    fontSize: 13.5,
                    fontWeight: .medium,
                    size: 28,
                    foreground: .secondary,
                    hoverForeground: .primary
                ) {
                    withAnimation(.spring(response: 0.28, dampingFraction: 0.90)) {
                        app.isSidebarVisible.toggle()
                    }
                }
                .help("⌥⌘S")
                .padding(.leading, 82)
                .padding(.top, 9)
                .ignoresSafeArea(edges: .top)
                .zIndex(4)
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
                    withAnimation(.spring(response: 0.28, dampingFraction: 0.92)) {
                        app.isNowPlayingPresented = false
                    }
                }
                .transition(.opacity.combined(with: .scale(scale: 0.97)))
                .zIndex(5)
            }

            if app.isCommandPalettePresented {
                CommandPaletteOverlayView(
                    primaryText: primaryText,
                    secondaryText: secondaryText
                )
                .transition(.opacity)
                .zIndex(10)
            }
        }
        .environment(hoverOcclusion)
        .tint(app.effectiveAccentColor)
        .animation(.easeInOut(duration: 0.45), value: app.dynamicCoverAccent)
        .task {
            FluidBgMetalView.prewarm()
        }
        .onChange(of: app.isNowPlayingPresented) { _, presented in
            hoverOcclusion.isOverModal = presented || app.isCommandPalettePresented
            if presented { hoverOcclusion.isOverDock = false }
        }
        .onChange(of: app.isCommandPalettePresented) { _, presented in
            hoverOcclusion.isOverModal = presented || app.isNowPlayingPresented
            if presented { hoverOcclusion.isOverDock = false }
        }
        .onDrop(of: [.fileURL], isTargeted: $isDropTargeted) { providers in
            handleFileDrop(providers)
        }
        .onExitCommand {
            if app.isCommandPalettePresented {
                app.isCommandPalettePresented = false
            } else if app.isNowPlayingPresented {
                withAnimation(.spring(response: 0.28, dampingFraction: 0.92)) {
                    app.isNowPlayingPresented = false
                }
            } else if app.showSearchTips {
                app.dismissSearchTips()
            } else if app.activeSongListDetail != nil {
                app.closeSongListDetail()
            }
        }
        .onAppear {
            if (app.selectedSidebar ?? .search) == .search {
                app.loadHotSearch()
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: .xmusicFocusSearch)) { _ in
            app.selectedSidebar = .search
            isSearchFieldFocused = true
        }
        .onChange(of: app.selectedSidebar) { _, newValue in
            playlistFilterQuery = ""
            app.dismissSearchTips()
            if newValue == .search {
                app.loadHotSearch()
            } else if newValue == .songLists {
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
                    .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor, compact: true))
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
                .softGlass(.floatingIsland, in: Capsule(style: .continuous))
                .shadow(color: .black.opacity(0.18), radius: 16, y: 6)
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

/// Custom macOS 26 Tahoe sidebar with:
/// - Magnetic sliding hover capsule (`@Namespace` + `.matchedGeometryEffect`) that glides smoothly
///   between menu items as the cursor moves across Discover, Library, and User Playlists
/// - Smooth sliding selection capsule
/// - Rigid inner minimum width (`minWidth: 212`) clipped inside the split pane so sidebar expand/collapse
///   glides smoothly like a solid drawer instead of squishing and snapping halfway.
private struct MainSidebarView: View {
    @Environment(AppStateModel.self) private var app
    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @Binding var showNewPlaylistPopover: Bool
    @Binding var newPlaylistName: String
    @Binding var renamingPlaylist: UserPlaylistInfo?
    @Binding var renameDraft: String
    let onCommitNewPlaylist: () -> Void

    @State private var hoveredSelection: SidebarSelection? = nil
    @Namespace private var hoverNS
    @Namespace private var selectedNS

    var body: some View {
        let accent = app.effectiveAccentColor
        let currentSelection = app.selectedSidebar ?? .search
        let activeHover: SidebarSelection? = hoverOcclusion.isOverModal ? nil : hoveredSelection

        ScrollView(.vertical, showsIndicators: false) {
            VStack(alignment: .leading, spacing: 18) {
                // Discover
                VStack(alignment: .leading, spacing: 3) {
                    sectionHeader("nav.section.discover")
                    ForEach(NavigationSection.discover) { item in
                        let sel = item.selection
                        let selected = currentSelection == sel
                        sidebarRowButton(selection: sel, isSelected: selected, isHovered: activeHover == sel, accent: accent) {
                            HStack(spacing: 9) {
                                Image(systemName: item.systemImage)
                                    .font(.system(size: 13.5, weight: selected ? .semibold : .medium))
                                    .foregroundStyle(accent)
                                    .frame(width: 18, alignment: .center)
                                Text(item.titleKey)
                                    .font(.system(size: 13, weight: selected ? .semibold : .medium))
                                    .foregroundStyle(selected ? Color.primary : Color.primary.opacity(0.88))
                                    .lineLimit(1)
                                    .truncationMode(.tail)
                                Spacer(minLength: 0)
                            }
                            .padding(.horizontal, 11)
                            .padding(.vertical, 7)
                        }
                    }
                }

                // My Library
                VStack(alignment: .leading, spacing: 3) {
                    sectionHeader("nav.section.library")
                    ForEach(NavigationSection.library) { item in
                        let sel = item.selection
                        let selected = currentSelection == sel
                        let count = sidebarCount(for: item)
                        sidebarRowButton(selection: sel, isSelected: selected, isHovered: activeHover == sel, accent: accent) {
                            HStack(spacing: 9) {
                                Image(systemName: item.systemImage)
                                    .font(.system(size: 13.5, weight: selected ? .semibold : .medium))
                                    .foregroundStyle(accent)
                                    .frame(width: 18, alignment: .center)
                                Text(item.titleKey)
                                    .font(.system(size: 13, weight: selected ? .semibold : .medium))
                                    .foregroundStyle(selected ? Color.primary : Color.primary.opacity(0.88))
                                    .lineLimit(1)
                                    .truncationMode(.tail)
                                Spacer(minLength: 4)
                                if count > 0 {
                                    Text("\(count)")
                                        .font(.system(size: 11, weight: .medium))
                                        .monospacedDigit()
                                        .foregroundStyle(.secondary)
                                }
                            }
                            .padding(.horizontal, 11)
                            .padding(.vertical, 7)
                        }
                    }
                }

                // User Playlists
                VStack(alignment: .leading, spacing: 3) {
                    HStack {
                        sectionHeader("nav.section.playlists")
                        Spacer()
                        HoverCapsuleIconButton(
                            systemImage: "plus",
                            fontSize: 11,
                            fontWeight: .semibold,
                            size: 22,
                            foreground: .secondary,
                            hoverForeground: .primary
                        ) {
                            newPlaylistName = ""
                            showNewPlaylistPopover = true
                        }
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
                                        .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor, compact: true))
                                        .disabled(newPlaylistName.trimmingCharacters(in: .whitespaces).isEmpty)
                                }
                            }
                            .padding(14)
                            .frame(width: 240)
                        }
                        .padding(.trailing, 4)
                    }

                    ForEach(app.userPlaylists) { list in
                        let sel = SidebarSelection.userPlaylist(list.id)
                        let selected = currentSelection == sel
                        let cover = app.tracksForPlaylist(list.id).first?.img
                        sidebarRowButton(selection: sel, isSelected: selected, isHovered: activeHover == sel, accent: accent) {
                            HStack(spacing: 8) {
                                CachedAsyncImage(urlString: cover, maxPixelSize: 48) {
                                    RoundedRectangle(cornerRadius: 5, style: .continuous)
                                        .fill(accent.opacity(0.14))
                                        .overlay(
                                            Image(systemName: "music.note.list")
                                                .font(.system(size: 10, weight: .medium))
                                                .foregroundStyle(accent)
                                        )
                                }
                                .frame(width: 20, height: 20)
                                .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))

                                Text(list.name)
                                    .font(.system(size: 13, weight: selected ? .semibold : .medium))
                                    .foregroundStyle(selected ? Color.primary : Color.primary.opacity(0.88))
                                    .lineLimit(1)
                                    .truncationMode(.tail)

                                Spacer(minLength: 4)

                                if app.refreshingPlaylistId == list.id || app.autoRefreshingPlaylistId == list.id {
                                    LiquidLoadingSpinner(color: accent, size: 12, lineWidth: 1.8)
                                } else {
                                    HStack(spacing: 5) {
                                        if app.pendingAutoRefreshPlaylistIds.contains(list.id) {
                                            Circle()
                                                .fill(accent)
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
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6.5)
                        }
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
                }
            }
            .padding(.horizontal, 10)
            .padding(.top, 46)
            .padding(.bottom, 20)
            .frame(minWidth: 212, alignment: .leading)
        }
        .ignoresSafeArea(edges: .top)
        .clipped()
        .scrollEdgeEffectStyle(.soft, for: .all)
        .onHover { inside in
            if !inside {
                withAnimation(.spring(response: 0.24, dampingFraction: 0.84)) {
                    hoveredSelection = nil
                }
            }
        }
    }

    @ViewBuilder
    private func sidebarRowButton<Content: View>(
        selection: SidebarSelection,
        isSelected: Bool,
        isHovered: Bool,
        accent: Color,
        @ViewBuilder label: () -> Content
    ) -> some View {
        Button {
            withAnimation(.spring(response: 0.28, dampingFraction: 0.84)) {
                app.selectedSidebar = selection
            }
        } label: {
            label()
                .background {
                    ZStack {
                        if isHovered && !isSelected {
                            SlidingCapsuleHighlight(kind: .hover)
                                .matchedGeometryEffect(id: "sidebarHoverPill", in: hoverNS)
                        }
                        if isSelected {
                            SlidingCapsuleHighlight(kind: .selected(accent))
                                .matchedGeometryEffect(id: "sidebarSelectedPill", in: selectedNS)
                        }
                    }
                }
                .contentShape(Capsule(style: .continuous))
        }
        .buttonStyle(.plain)
        .onHover { inside in
            withAnimation(.spring(response: 0.26, dampingFraction: 0.80)) {
                if inside {
                    hoveredSelection = selection
                } else if hoveredSelection == selection {
                    hoveredSelection = nil
                }
            }
        }
    }

    private func sectionHeader(_ key: LocalizedStringKey) -> some View {
        Text(key)
            .font(.system(size: 11, weight: .semibold))
            .foregroundStyle(.secondary.opacity(0.85))
            .padding(.horizontal, 11)
            .padding(.bottom, 2)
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

    @State private var hoveredRowId: String? = nil
    @Namespace private var cmdHoverNS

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
                    VStack(alignment: .leading, spacing: 3) {
                        if !matches.playlists.isEmpty {
                            Text("nav.section.playlists")
                                .font(.system(size: 10.5, weight: .semibold))
                                .foregroundStyle(secondaryText)
                                .padding(.horizontal, 12)
                                .padding(.top, 4)
                            ForEach(matches.playlists) { pl in
                                let rowId = "pl:\(pl.id)"
                                paletteRowButton(id: rowId) {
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
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 7)
                                }
                            }
                        }

                        if !matches.tracks.isEmpty {
                            Text("nav.section.library")
                                .font(.system(size: 10.5, weight: .semibold))
                                .foregroundStyle(secondaryText)
                                .padding(.horizontal, 12)
                                .padding(.top, 4)
                            ForEach(matches.tracks) { track in
                                let rowId = "tr:\(track.id)"
                                paletteRowButton(id: rowId) {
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
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 7)
                                }
                            }
                        }

                        commandRow(id: "cmd:np", "command.palette.now_playing", systemImage: "sparkles.tv", shortcut: "") {
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.92)) {
                                app.isNowPlayingPresented.toggle()
                            }
                        }
                        commandRow(id: "cmd:mode", "play_mode.cycle", systemImage: app.playback.playMode.symbolName, shortcut: "⌘⇧P") {
                            app.cyclePlayMode()
                        }
                        commandRow(id: "cmd:lrc", "menu.toggle_lyrics", systemImage: "captions.bubble", shortcut: "⌘⇧L") {
                            app.toggleDesktopLyrics()
                        }
                        commandRow(id: "cmd:mini", "menu.toggle_mini_player", systemImage: "rectangle.inset.bottomright.filled", shortcut: "⌘⇧M") {
                            app.toggleMiniPlayer()
                        }
                        commandRow(id: "cmd:queue", "command.palette.toggle_inspector", systemImage: "sidebar.right", shortcut: "⌥⌘U") {
                            app.isInspectorPresented.toggle()
                        }
                        commandRow(id: "cmd:theme", "command.palette.toggle_theme", systemImage: "circle.lefthalf.filled", shortcut: "") {
                            app.cycleThemeMode()
                        }
                        commandRow(id: "cmd:sync", "command.palette.sync_now", systemImage: "arrow.triangle.2.circlepath", shortcut: "⌘R") {
                            app.syncNow()
                        }
                    }
                    .padding(.horizontal, 8)
                    .padding(.bottom, 10)
                }
                .frame(maxHeight: 360)
                .onHover { inside in
                    if !inside {
                        withAnimation(.spring(response: 0.22, dampingFraction: 0.84)) {
                            hoveredRowId = nil
                        }
                    }
                }
            }
            .frame(width: 560)
            .softGlass(.floatingIsland, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .shadow(color: .black.opacity(0.28), radius: 32, y: 14)
            .onAppear { isCommandInputFocused = true }
        }
    }

    @ViewBuilder
    private func paletteRowButton<Content: View>(
        id: String,
        action: @escaping () -> Void,
        @ViewBuilder label: () -> Content
    ) -> some View {
        Button(action: action) {
            label()
                .background {
                    if hoveredRowId == id {
                        SlidingCapsuleHighlight(kind: .hover)
                            .matchedGeometryEffect(id: "cmdHoverPill", in: cmdHoverNS)
                    }
                }
                .contentShape(Capsule(style: .continuous))
        }
        .buttonStyle(.plain)
        .onHover { inside in
            withAnimation(.spring(response: 0.24, dampingFraction: 0.80)) {
                if inside {
                    hoveredRowId = id
                } else if hoveredRowId == id {
                    hoveredRowId = nil
                }
            }
        }
    }

    private func commandRow(
        id: String,
        _ titleKey: LocalizedStringKey,
        systemImage: String,
        shortcut: String,
        action: @escaping () -> Void
    ) -> some View {
        paletteRowButton(id: id) {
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
            .padding(.horizontal, 12)
            .padding(.vertical, 7.5)
        }
    }
}

private enum DockSizeClass: Equatable {
    case regular
    case compact
    case ultraCompact

    init(width: CGFloat) {
        if width < 440 {
            self = .ultraCompact
        } else if width < 560 {
            self = .compact
        } else {
            self = .regular
        }
    }
}

/// Apple Music Tahoe-inspired Floating Liquid Glass Player Island.
/// - Sets `hoverOcclusion.isOverDock` while hovered so underlying rows/cards never bleed hover highlights
/// - Removed redundant desktop-lyrics icon (managed in Settings & ⌘⇧L)
/// - Crisp vector loading arc on Play button (never blank)
private struct FloatingPlayerDockView: View {
    @Environment(AppStateModel.self) private var app
    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color

    @State private var showVolumePopover = false
    @State private var isCoverHovered = false
    @State private var sizeClass: DockSizeClass = .regular

    var body: some View {
        let isCompact = sizeClass != .regular
        let isUltraCompact = sizeClass == .ultraCompact
        let coverSize: CGFloat = isUltraCompact ? 40 : 44

        VStack(spacing: 0) {
            HStack(spacing: isUltraCompact ? 8 : (isCompact ? 10 : 12)) {
                    // Concentric artwork + expand to immersive Now Playing
                    Button {
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.92)) {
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
                    .frame(minWidth: 64, maxWidth: isCompact ? 170 : 250, alignment: .leading)
                    .contentShape(Rectangle())
                    .onTapGesture {
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.92)) {
                            app.isNowPlayingPresented = true
                        }
                    }

                    Spacer(minLength: 4)

                    // Centered playback controls with tactile hover capsules
                    HStack(spacing: isUltraCompact ? 4 : (isCompact ? 6 : 8)) {
                        if !isUltraCompact {
                            HoverCapsuleIconButton(
                                systemImage: app.playback.playMode.symbolName,
                                fontSize: 12.5,
                                size: 28,
                                foreground: app.playback.playMode == .listLoop ? secondaryText : accentColor,
                                hoverForeground: app.playback.playMode == .listLoop ? primaryText : accentColor
                            ) {
                                app.cyclePlayMode()
                            }
                            .help(app.playModeLabel(app.playback.playMode))
                        }

                        HoverCapsuleIconButton(
                            systemImage: "backward.fill",
                            fontSize: 13.5,
                            size: 30,
                            foreground: primaryText.opacity(0.88),
                            hoverForeground: primaryText
                        ) {
                            app.playPreviousTrack()
                        }
                        .help(String(localized: "dock.previous"))

                        Button { app.togglePlayPause() } label: {
                            ZStack {
                                Circle()
                                    .fill(accentColor)
                                    .shadow(color: accentColor.opacity(0.32), radius: 8, y: 2)
                                if app.playback.isLoading {
                                    LiquidLoadingSpinner(color: .white, size: 15, lineWidth: 2.2)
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

                        HoverCapsuleIconButton(
                            systemImage: "forward.fill",
                            fontSize: 13.5,
                            size: 30,
                            foreground: primaryText.opacity(0.88),
                            hoverForeground: primaryText
                        ) {
                            app.playNextTrack()
                        }
                        .help(String(localized: "dock.next"))
                    }
                    .fixedSize()

                    Spacer(minLength: 4)

                    // Right utility cluster (streamlined — desktop lyrics managed in Settings & ⌘⇧L)
                    HStack(spacing: isUltraCompact ? 4 : (isCompact ? 5 : 6)) {
                        if !isCompact {
                            DockTimeLabel(secondaryText: secondaryText)
                                .padding(.trailing, 2)

                            if let badge = resolvedQualityBadge {
                                Text(badge.text)
                                    .font(.system(size: 9.5, weight: .semibold))
                                    .foregroundStyle(accentColor)
                                    .padding(.horizontal, 6.5)
                                    .frame(height: 17)
                                    .background(accentColor.opacity(0.14), in: Capsule())
                                    .fixedSize()
                                    .padding(.trailing, 2)
                            }
                        }

                        HoverCapsuleIconButton(
                            systemImage: app.playback.volume <= 0.01 ? "speaker.slash.fill" : "speaker.wave.2.fill",
                            fontSize: 13,
                            size: 28,
                            foreground: secondaryText,
                            hoverForeground: primaryText
                        ) {
                            showVolumePopover.toggle()
                        }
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

                        HoverCapsuleIconButton(
                            systemImage: app.playback.isCurrentLiked ? "heart.fill" : "heart",
                            fontSize: 13.5,
                            size: 28,
                            foreground: app.playback.isCurrentLiked ? Color.red : secondaryText,
                            hoverForeground: app.playback.isCurrentLiked ? Color.red : primaryText
                        ) {
                            if let cur = app.playback.currentTrack {
                                app.toggleFavorite(cur)
                            }
                        }
                        .help(String(localized: "dock.like"))

                        HoverCapsuleIconButton(
                            systemImage: "list.bullet",
                            fontSize: 13.5,
                            size: 28,
                            foreground: app.isInspectorPresented ? accentColor : secondaryText,
                            hoverForeground: app.isInspectorPresented ? accentColor : primaryText
                        ) {
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.90)) {
                                app.isInspectorPresented.toggle()
                            }
                        }
                        .help(String(localized: "dock.queue"))
                    }
                    .fixedSize()
                }
                .padding(.leading, 11)
                .padding(.trailing, isUltraCompact ? 12 : 16)
                .frame(height: 56)

                LiquidProgressScrubber(
                    style: .dock,
                    accentColor: accentColor,
                    onSeek: { app.seek(to: $0) }
                )
                .padding(.horizontal, 34)
                .padding(.bottom, 1)
        }
        .frame(maxWidth: LiquidGlassMetrics.dockMaxWidth)
        .frame(height: LiquidGlassMetrics.dockHeight)
        .softGlass(.floatingIsland, in: Capsule(style: .continuous))
        .shadow(color: .black.opacity(0.24), radius: 24, y: 10)
        .contentShape(Capsule(style: .continuous))
        .onHover { inside in
            hoverOcclusion.isOverDock = inside
        }
        .onGeometryChange(for: DockSizeClass.self) { proxy in
            DockSizeClass(width: proxy.size.width)
        } action: { newClass in
            if newClass != sizeClass {
                sizeClass = newClass
            }
        }
    }

    private var resolvedQualityBadge: QualityBadge? {
        if let actual = QualityBadge.from(rawType: app.playback.actualQuality) {
            return actual
        }
        return app.playback.currentTrack?.bestQualityBadge()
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
        let idleFallback = app.userApis.isEmpty
            ? String(localized: "dock.no_artist")
            : String(localized: "dock.ready_hint")
        Text(app.playback.errorMessage ?? app.playback.activeLyricText ?? app.playback.currentTrack?.singer ?? idleFallback)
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
                    .softGlass(.control, in: Capsule(style: .continuous))
                }
                .buttonStyle(.plain)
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
