import AppKit
import SwiftUI
import UniformTypeIdentifiers
import XmusicCore

struct MainWindowView: View {
    @Environment(AppStateModel.self) private var app
    @Environment(\.colorScheme) private var colorScheme
    @FocusState private var isSearchFieldFocused: Bool

    @State private var hoverOcclusion = HoverOcclusionModel()
    @State private var nowPlayingTransition = NowPlayingTransitionModel()
    @State private var isDropTargeted = false
    @State private var showNewPlaylistSheet = false
    @State private var showImportUrlSheet = false
    @State private var importUrlInput = ""
    @State private var importUrlSource: PlatformSource = .wy
    @State private var newPlaylistName = ""
    @State private var renamingPlaylist: UserPlaylistInfo?
    @State private var renameDraft = ""
    @State private var playlistFilterQuery = ""

    private static let sidebarWidth: CGFloat = 228
    private var primaryText: Color { .primary }
    private var secondaryText: Color { .secondary }
    private var borderColor: Color { Color.primary.opacity(0.08) }

    var body: some View {
        ZStack(alignment: .topLeading) {
            HStack(spacing: 0) {
                sidebar
                    .frame(width: Self.sidebarWidth)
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

                ZStack(alignment: .bottom) {
                    Color(nsColor: .windowBackgroundColor)
                        .ignoresSafeArea()

                    contentArea
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)

                    // Below the dock, so playback controls keep working while the queue is open.
                    QueueCardHost(
                        accentColor: app.effectiveAccentColor,
                        secondaryText: secondaryText,
                        sidebarWidth: Self.sidebarWidth
                    )

                    FloatingPlayerDockView(
                        accentColor: app.effectiveAccentColor,
                        primaryText: primaryText,
                        secondaryText: secondaryText
                    )
                    .padding(.horizontal, 24)
                    .padding(.bottom, 16)

                    ToastHost()
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }

            if isDropTargeted {
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .strokeBorder(app.effectiveAccentColor, style: StrokeStyle(lineWidth: 2, dash: [8, 5]))
                    .background(app.effectiveAccentColor.opacity(0.06), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                    .padding(12)
                    .allowsHitTesting(false)
            }

            // Full-bleed persistent Now Playing overlay (zero MTKView rebuild stall, zero edge gap).
            // It animates its own parts; moving the whole page would resize the Metal backdrop every frame.
            NowPlayingOverlayView(isPresented: app.isNowPlayingPresented) {
                app.isNowPlayingPresented = false
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .ignoresSafeArea()
            .allowsHitTesting(app.isNowPlayingPresented)
            .zIndex(5)

            if app.isCommentsPresented {
                CommentsDrawerOverlayView(
                    accentColor: app.effectiveAccentColor,
                    primaryText: primaryText,
                    secondaryText: secondaryText,
                    onClose: {
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.90)) {
                            app.isCommentsPresented = false
                        }
                    }
                )
                .transition(.move(edge: .trailing).combined(with: .opacity))
                .zIndex(8)
            }

            ZStack {
                if app.isCommandPalettePresented {
                    CommandPaletteOverlayView(
                        primaryText: primaryText,
                        secondaryText: secondaryText
                    )
                    .transition(.opacity)
                }
            }
            .animation(.easeOut(duration: 0.16), value: app.isCommandPalettePresented)
            .zIndex(10)
        }
        .animation(.spring(response: 0.28, dampingFraction: 0.90), value: app.isCommentsPresented)
        .environment(hoverOcclusion)
        .environment(nowPlayingTransition)
        .tint(app.effectiveAccentColor)
        .animation(.easeInOut(duration: 0.45), value: app.dynamicCoverAccent)
        .task {
            FluidBgMetalView.prewarm()
        }
        .onChange(of: app.isNowPlayingPresented) { _, presented in
            hoverOcclusion.isOverModal = presented || app.isCommandPalettePresented || app.isCommentsPresented
            if presented {
                hoverOcclusion.isOverDock = false
                app.isQueuePresented = false
            }
        }
        .onChange(of: app.isCommandPalettePresented) { _, presented in
            hoverOcclusion.isOverModal = presented || app.isNowPlayingPresented || app.isCommentsPresented
            if presented {
                hoverOcclusion.isOverDock = false
                app.isQueuePresented = false
            }
        }
        .onChange(of: app.isCommentsPresented) { _, presented in
            hoverOcclusion.isOverModal = presented || app.isNowPlayingPresented || app.isCommandPalettePresented
            if presented { hoverOcclusion.isOverDock = false }
        }
        .onDrop(of: [.fileURL], isTargeted: $isDropTargeted) { providers in
            handleFileDrop(providers)
        }
        .onExitCommand {
            if app.isCommandPalettePresented {
                app.isCommandPalettePresented = false
            } else if app.isCommentsPresented {
                withAnimation(.spring(response: 0.28, dampingFraction: 0.90)) {
                    app.isCommentsPresented = false
                }
            } else if app.isNowPlayingPresented {
                app.isNowPlayingPresented = false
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
        .sheet(isPresented: $showNewPlaylistSheet) {
            VStack(alignment: .leading, spacing: 14) {
                Text("playlist.create.title")
                    .font(.system(size: 15, weight: .semibold))
                TextField("playlist.name.placeholder", text: $newPlaylistName)
                    .textFieldStyle(.roundedBorder)
                    .onSubmit(commitNewPlaylist)
                HStack {
                    Spacer()
                    Button("action.cancel") { showNewPlaylistSheet = false }
                    Button("action.create", action: commitNewPlaylist)
                        .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor, compact: true))
                        .disabled(newPlaylistName.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
            .padding(20)
            .frame(width: 320)
        }
        .sheet(isPresented: $showImportUrlSheet) {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 8) {
                    Image(systemName: "link")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(app.effectiveAccentColor)
                    Text("playlist.import_url.title")
                        .font(.system(size: 15, weight: .semibold))
                }

                LiquidGlassSegmentPicker(
                    options: PlatformSource.allCases,
                    selection: $importUrlSource,
                    title: { $0.labelKey },
                    accentColor: app.effectiveAccentColor
                )

                TextField("playlist.import_url.placeholder", text: $importUrlInput)
                    .textFieldStyle(.roundedBorder)
                    .onChange(of: importUrlInput) { _, newValue in
                        let detected = BackupCodec.detectSourceFromPlaylistInput(newValue, fallbackSource: importUrlSource.rawValue)
                        if let src = PlatformSource(rawValue: detected), src != importUrlSource {
                            importUrlSource = src
                        }
                    }
                    .onSubmit(commitImportOnlinePlaylist)

                Text("playlist.import_url.tip")
                    .font(.system(size: 11.5))
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)

                if let err = app.onlinePlaylistImportError {
                    Text(err)
                        .font(.system(size: 12))
                        .foregroundStyle(.red)
                }

                HStack {
                    Spacer()
                    Button("action.cancel") {
                        showImportUrlSheet = false
                    }
                    .disabled(app.isImportingOnlinePlaylist)

                    Button {
                        commitImportOnlinePlaylist()
                    } label: {
                        HStack(spacing: 6) {
                            if app.isImportingOnlinePlaylist {
                                LiquidLoadingSpinner(color: .white, size: 12, lineWidth: 1.8)
                            }
                            Text("playlist.import_url.confirm")
                        }
                    }
                    .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor, compact: true))
                    .disabled(
                        app.isImportingOnlinePlaylist
                            || importUrlInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    )
                }
            }
            .padding(20)
            .frame(width: 420)
            .environment(hoverOcclusion)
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
            onOpenNewPlaylist: {
                newPlaylistName = ""
                showNewPlaylistSheet = true
            },
            onOpenImportUrl: openImportOnlinePlaylistSheet,
            renamingPlaylist: $renamingPlaylist,
            renameDraft: $renameDraft
        )
    }

    private func commitNewPlaylist() {
        let trimmed = newPlaylistName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        app.createUserPlaylist(name: trimmed)
        newPlaylistName = ""
        showNewPlaylistSheet = false
    }

    private func openImportOnlinePlaylistSheet() {
        app.onlinePlaylistImportError = nil
        let clip = NSPasteboard.general.string(forType: .string)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if clip.contains("http://") || clip.contains("https://") {
            importUrlInput = clip
            let detected = BackupCodec.detectSourceFromPlaylistInput(clip, fallbackSource: importUrlSource.rawValue)
            if let src = PlatformSource(rawValue: detected) {
                importUrlSource = src
            }
        } else {
            importUrlInput = ""
        }
        showImportUrlSheet = true
    }

    private func commitImportOnlinePlaylist() {
        app.importOnlinePlaylist(rawInput: importUrlInput, source: importUrlSource.rawValue) {
            showImportUrlSheet = false
            importUrlInput = ""
        }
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

/// Isolated host so toast changes animate without touching the rest of the window.
private struct ToastHost: View {
    @Environment(AppStateModel.self) private var app

    var body: some View {
        ZStack(alignment: .top) {
            Color.clear
            if let message = app.toastMessage {
                Text(message)
                    .font(.system(size: 12.5, weight: .medium))
                    .foregroundStyle(.primary)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 9)
                    .softGlass(.floatingIsland, in: Capsule(style: .continuous))
                    .shadow(color: .black.opacity(0.18), radius: 16, y: 6)
                    .padding(.top, 14)
                    .transition(Motion.toast)
            }
        }
        .animation(Motion.pop, value: app.toastMessage)
        .allowsHitTesting(false)
    }
}

/// Up Next card floating above the dock's queue button. The page underneath never changes size, so opening
/// the card costs no layout. It stays mounted while closed; building the list on click would stall the opening.
private struct QueueCardHost: View {
    private static let cardWidth: CGFloat = 340
    private static let edgeMargin: CGFloat = 24
    private static let bottomClearance: CGFloat = 88
    /// From the dock's trailing edge to the center of its queue button.
    private static let queueButtonInset: CGFloat = 27

    @Environment(AppStateModel.self) private var app
    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    let accentColor: Color
    let secondaryText: Color
    let sidebarWidth: CGFloat

    @State private var hostSize: CGSize = .zero
    @State private var isMounted = false

    var body: some View {
        let isOpen = app.isQueuePresented
        let dockMargin = max(Self.edgeMargin, (hostSize.width - LiquidGlassMetrics.dockMaxWidth) / 2)
        let buttonTrailing = dockMargin + Self.queueButtonInset
        // Centered over the button when there is room, otherwise pushed in from the window edge.
        let trailing = max(Self.edgeMargin, buttonTrailing - Self.cardWidth / 2)
        let anchor = UnitPoint(x: 1 - (buttonTrailing - trailing) / Self.cardWidth, y: 1)

        ZStack(alignment: .bottomTrailing) {
            Color.clear
                .onGeometryChange(for: CGSize.self) { $0.size } action: { hostSize = $0 }

            if isOpen {
                Button { app.isQueuePresented = false } label: {
                    Color.clear.contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .focusable(false)
                // `onExitCommand` only fires while something in the window has focus.
                .keyboardShortcut(.cancelAction)
                .padding(.leading, -sidebarWidth)
                .ignoresSafeArea()
                .accessibilityHidden(true)
            }

            if isMounted || isOpen {
                QueueCardView(
                    tracks: app.playback.queue,
                    currentTrackId: app.playback.currentTrack?.id,
                    isPlaying: app.playback.isPlaying && isOpen,
                    prefetchedTrackId: app.playback.prefetchedTrackId,
                    playMode: app.playback.playMode,
                    isOpen: isOpen,
                    maxHeight: hostSize.height * 0.7,
                    accentColor: accentColor,
                    secondaryText: secondaryText,
                    onPlay: { app.playTrack($0) },
                    onCyclePlayMode: { app.cyclePlayMode() }
                )
                .frame(width: Self.cardWidth)
                .scaleEffect(isOpen ? 1 : Motion.scale(0.90), anchor: anchor)
                .animation(isOpen ? Motion.pop : .easeOut(duration: 0.16), value: isOpen)
                .opacity(isOpen ? 1 : 0)
                .animation(.easeOut(duration: isOpen ? 0.12 : 0.16), value: isOpen)
                .allowsHitTesting(isOpen)
                .accessibilityHidden(!isOpen)
                .padding(.trailing, trailing)
                .padding(.bottom, Self.bottomClearance)
            }
        }
        .onChange(of: isOpen) { _, open in hoverOcclusion.isUnderQueue = open }
        .task {
            try? await Task.sleep(for: .seconds(1))
            isMounted = true
        }
    }
}

/// Custom macOS 26 Tahoe sidebar with:
/// - Magnetic sliding hover capsule (`@Namespace` + `.matchedGeometryEffect`) that glides smoothly
///   between menu items as the cursor moves across Discover, Library, and User Playlists
/// - Smooth sliding selection capsule
/// - Rigid inner minimum width (`minWidth: 212`) clipped inside the split pane so sidebar expand/collapse
///   glides smoothly like a solid drawer instead of squishing and snapping halfway.
private struct MainSidebarView: View {
    /// Rows keep their original order for the whole drag and only shift by offset, so the dragged row
    /// tracks the pointer exactly; the new order is applied once the drop has settled.
    private struct PlaylistDrag {
        let id: String
        let startIndex: Int
        let playlists: [UserPlaylistInfo]
        var targetIndex: Int
        var offsetY: CGFloat = 0
        var hasMoved = false
        var isSettling = false
    }

    @Environment(AppStateModel.self) private var app
    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @Environment(\.openSettings) private var openSettings
    @Environment(\.colorScheme) private var colorScheme
    let onOpenNewPlaylist: () -> Void
    let onOpenImportUrl: () -> Void
    @Binding var renamingPlaylist: UserPlaylistInfo?
    @Binding var renameDraft: String

    @State private var hoveredSelection: SidebarSelection? = nil
    @State private var isSearchPlaylistsHovered = false
    @State private var isAddPlaylistHovered = false
    @State private var isSettingsHovered = false
    @State private var isUpdateBadgeHovered = false
    @State private var isPlaylistSearchExpanded = false
    @State private var playlistSearchQuery = ""
    @State private var sidebarScrollHeight: CGFloat = 0
    @FocusState private var isPlaylistSearchFocused: Bool
    @State private var playlistDrag: PlaylistDrag? = nil
    @Namespace private var hoverNS
    @Namespace private var selectedNS

    private static let playlistRowPitch: CGFloat = 36

    var body: some View {
        let accent = app.effectiveAccentColor
        let currentSelection = app.selectedSidebar ?? .search
        let activeHover: SidebarSelection? = (hoverOcclusion.isOverModal || playlistDrag != nil) ? nil : hoveredSelection
        let searchPlaylistsHovered = isSearchPlaylistsHovered && !hoverOcclusion.isOverModal && playlistDrag == nil
        let isPlaylistFiltering = !playlistSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        let filteredPlaylists: [UserPlaylistInfo] = isPlaylistFiltering
            ? app.userPlaylists.filter { app.matchesUserPlaylist($0, query: playlistSearchQuery) }
            : app.userPlaylists
        let displayedPlaylists = playlistDrag?.playlists ?? filteredPlaylists
        let unfilteredPlaylistsHeight = CGFloat(app.userPlaylists.count) * (Self.playlistRowPitch + 3)
        let playlistListMinHeight: CGFloat = isPlaylistSearchExpanded
            ? min(unfilteredPlaylistsHeight, max(0, sidebarScrollHeight - 70))
            : 0

        VStack(spacing: 0) {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(alignment: .leading, spacing: 18) {
                // Discover
                VStack(alignment: .leading, spacing: 3) {
                    sectionHeader("nav.section.discover")
                    ForEach(NavigationSection.discover) { item in
                        let sel = item.selection
                        let selected = currentSelection == sel
                        let hovered = activeHover == sel
                        sidebarRowButton(selection: sel, isSelected: selected, isHovered: hovered, accent: accent) {
                            HStack(spacing: 9) {
                                SidebarNavIconView(
                                    section: item,
                                    isSelected: selected,
                                    isHovered: hovered,
                                    accent: accent
                                )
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
                        let hovered = activeHover == sel
                        let count = sidebarCount(for: item)
                        sidebarRowButton(selection: sel, isSelected: selected, isHovered: hovered, accent: accent) {
                            HStack(spacing: 9) {
                                SidebarNavIconView(
                                    section: item,
                                    isSelected: selected,
                                    isHovered: hovered,
                                    accent: accent
                                )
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

                // My Playlists (long-press drag-to-reorder + inline search + `+` menu for New Playlist / Import URL)
                VStack(alignment: .leading, spacing: 3) {
                    HStack(spacing: 2) {
                        sectionHeader("nav.section.playlists")
                        Spacer()
                        if !app.userPlaylists.isEmpty {
                            Button {
                                withAnimation(Motion.pop) {
                                    isPlaylistSearchExpanded.toggle()
                                    if !isPlaylistSearchExpanded {
                                        playlistSearchQuery = ""
                                        isPlaylistSearchFocused = false
                                    }
                                }
                                if isPlaylistSearchExpanded {
                                    Task { @MainActor in
                                        isPlaylistSearchFocused = true
                                    }
                                }
                            } label: {
                                Image(systemName: "magnifyingglass")
                                    .font(.system(size: 10.5, weight: .semibold))
                                    .foregroundStyle(
                                        (isPlaylistSearchExpanded || searchPlaylistsHovered) ? accent : .secondary
                                    )
                                    .scaleEffect(searchPlaylistsHovered ? Motion.scale(1.10) : 1.0)
                                    .frame(width: 22, height: 22)
                                    .background(
                                        Circle()
                                            .fill(
                                                isPlaylistSearchExpanded
                                                    ? accent.opacity(colorScheme == .dark ? 0.22 : 0.14)
                                                    : Color.primary.opacity(
                                                        searchPlaylistsHovered ? (colorScheme == .dark ? 0.11 : 0.07) : 0.0
                                                    )
                                            )
                                    )
                                    .contentShape(Circle())
                                    .animation(Motion.hover, value: searchPlaylistsHovered)
                                    .animation(Motion.fade, value: isPlaylistSearchExpanded)
                            }
                            .buttonStyle(.plain)
                            .onHover { isSearchPlaylistsHovered = $0 }
                            .help(String(localized: "playlist.search.tooltip"))
                        }

                        NativeIconMenuButton(
                            systemImage: "plus",
                            fontSize: 11,
                            isHovered: $isAddPlaylistHovered,
                            isHoverSuppressed: hoverOcclusion.isOverModal || playlistDrag != nil,
                            accentColor: accent,
                            rotateOnHoverDegrees: 90,
                            helpText: String(localized: "playlist.create.title"),
                            items: [
                                .init(
                                    title: String(localized: "playlist.create.title"),
                                    systemImage: "plus.rectangle.on.folder",
                                    action: onOpenNewPlaylist
                                ),
                                .init(
                                    title: String(localized: "playlist.import_url.action"),
                                    systemImage: "link",
                                    action: onOpenImportUrl
                                ),
                            ]
                        )
                        .padding(.trailing, 4)
                    }

                    if isPlaylistSearchExpanded {
                        HStack(spacing: 6) {
                            Image(systemName: "magnifyingglass")
                                .font(.system(size: 11, weight: .medium))
                                .foregroundStyle(.secondary)
                            TextField("playlist.search.placeholder", text: $playlistSearchQuery)
                                .textFieldStyle(.plain)
                                .font(.system(size: 12))
                                .focused($isPlaylistSearchFocused)
                                .onSubmit {
                                    if let first = displayedPlaylists.first {
                                        app.selectedSidebar = .userPlaylist(first.id)
                                    }
                                }
                                .onKeyPress(.escape) {
                                    withAnimation(Motion.pop) {
                                        playlistSearchQuery = ""
                                        isPlaylistSearchExpanded = false
                                        isPlaylistSearchFocused = false
                                    }
                                    return .handled
                                }
                            if !playlistSearchQuery.isEmpty {
                                Button {
                                    playlistSearchQuery = ""
                                } label: {
                                    Image(systemName: "xmark.circle.fill")
                                        .font(.system(size: 11))
                                        .foregroundStyle(.secondary)
                                }
                                .buttonStyle(.plain)
                                .help(String(localized: "action.clear"))
                            }
                        }
                        .padding(.horizontal, 9)
                        .padding(.vertical, 5.5)
                        .softGlass(.control, in: Capsule(style: .continuous))
                        .padding(.horizontal, 4)
                        .padding(.top, 2)
                        .padding(.bottom, 4)
                        .transition(.opacity.combined(with: .move(edge: .top)))
                    }

                    VStack(alignment: .leading, spacing: 3) {
                        if isPlaylistFiltering && displayedPlaylists.isEmpty {
                            Text("playlist.search.empty")
                                .font(.system(size: 11.5))
                                .foregroundStyle(.secondary)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                        }

                        ForEach(Array(displayedPlaylists.enumerated()), id: \.element.id) { index, list in
                            let sel = SidebarSelection.userPlaylist(list.id)
                            let selected = currentSelection == sel
                            let hovered = activeHover == sel
                            let isDragged = playlistDrag?.id == list.id
                            let isLifted = isDragged && playlistDrag?.isSettling == false
                            let cover = app.tracksForPlaylist(list.id).first?.img

                            sidebarRowButton(
                                selection: sel,
                                isSelected: selected,
                                isHovered: hovered,
                                accent: accent
                            ) {
                                HStack(spacing: 8) {
                                    SidebarPlaylistCoverView(
                                        coverURL: cover,
                                        accent: accent,
                                        isHovered: hovered,
                                        isDragged: isDragged
                                    )

                                    HoverMarqueeText(
                                        text: list.name,
                                        font: .system(size: 13, weight: selected ? .semibold : .medium),
                                        color: selected ? Color.primary : Color.primary.opacity(0.88),
                                        isHovered: hovered && !isDragged
                                    )

                                    if app.refreshingPlaylistId == list.id || app.autoRefreshingPlaylistId == list.id {
                                        LiquidLoadingSpinner(color: accent, size: 12, lineWidth: 1.8)
                                            .fixedSize()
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
                                        .fixedSize()
                                    }
                                }
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6.5)
                            }
                            .background {
                                if isLifted {
                                    // Opaque base keeps the rows underneath from showing through.
                                    Capsule(style: .continuous)
                                        .fill(Color(nsColor: .windowBackgroundColor))
                                        .overlay(Capsule(style: .continuous).fill(accent.opacity(0.20)))
                                        .shadow(color: .black.opacity(0.22), radius: 10, y: 4)
                                }
                            }
                            .scaleEffect(isLifted ? Motion.scale(1.04) : 1.0)
                            .animation(Motion.pop, value: isLifted)
                            .offset(y: playlistRowOffset(index: index, isDragged: isDragged))
                            .animation(isDragged ? nil : Motion.glide, value: playlistDrag?.targetIndex)
                            .zIndex(isDragged ? 20 : 0)
                            .simultaneousGesture(
                                LongPressGesture(minimumDuration: 0.22)
                                    .sequenced(before: DragGesture(minimumDistance: 0, coordinateSpace: .named("myPlaylistsList")))
                                    .onChanged { value in
                                        guard !isPlaylistFiltering else { return }
                                        switch value {
                                        case .first(true):
                                            break
                                        case .second(true, let drag):
                                            beginPlaylistDragIfNeeded(id: list.id)
                                            guard let drag else { return }
                                            handlePlaylistDragChanged(id: list.id, translationY: drag.translation.height)
                                        default:
                                            break
                                        }
                                    }
                                    .onEnded { _ in
                                        guard !isPlaylistFiltering else { return }
                                        finishPlaylistDrag(id: list.id)
                                    }
                            )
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
                    .frame(minHeight: playlistListMinHeight, alignment: .top)
                    .coordinateSpace(name: "myPlaylistsList")
                }
            }
            .padding(.horizontal, 10)
            .padding(.top, 42)
            .padding(.bottom, 20)
            .frame(minWidth: 212, alignment: .leading)
            // Keep the selection spring inside the sidebar when the detail content changes.
            .animation(Motion.glide, value: currentSelection)
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { h in
            if abs(h - sidebarScrollHeight) > 1 {
                sidebarScrollHeight = h
            }
        }
        .ignoresSafeArea(edges: .top)
        .clipped()
        .scrollEdgeEffectStyle(.soft, for: .all)
        .onHover { inside in
            if !inside {
                withAnimation(Motion.glide) {
                    hoveredSelection = nil
                }
            }
        }

        sidebarFooter(accent: accent)
        }
        .onChange(of: app.userPlaylists.isEmpty) { _, empty in
            if empty && (isPlaylistSearchExpanded || !playlistSearchQuery.isEmpty) {
                isPlaylistSearchExpanded = false
                playlistSearchQuery = ""
                isPlaylistSearchFocused = false
            }
        }
    }

    private func sidebarFooter(accent: Color) -> some View {
        let hasUpdate = app.updater.hasAvailableUpdate
        let settingsHovered = isSettingsHovered && !hoverOcclusion.isOverModal
        let updateHovered = isUpdateBadgeHovered && !hoverOcclusion.isOverModal
        let hoverFill = colorScheme == .dark ? Color.white.opacity(0.095) : Color.black.opacity(0.055)

        return VStack(spacing: 0) {
            Rectangle()
                .fill(Color.primary.opacity(0.065))
                .frame(height: 0.5)
                .padding(.horizontal, 12)

            HStack(spacing: 6) {
                Button {
                    if hasUpdate {
                        app.selectedSettingsTab = .about
                    }
                    openSettings()
                } label: {
                    HStack(spacing: 8) {
                        ZStack(alignment: .topTrailing) {
                            Image(systemName: "gearshape")
                                .font(.system(size: 13.5, weight: .medium))
                                .foregroundStyle(hasUpdate ? accent : (settingsHovered ? Color.primary : .secondary))
                                .rotationEffect(.degrees(settingsHovered ? Motion.degrees(60) : 0))
                                .scaleEffect(settingsHovered ? Motion.scale(1.08) : 1.0)
                                .frame(width: 18, height: 18, alignment: .center)

                            if hasUpdate {
                                Circle()
                                    .fill(Color.red)
                                    .frame(width: 7, height: 7)
                                    .overlay(
                                        Circle()
                                            .stroke(Color(nsColor: .windowBackgroundColor), lineWidth: 1.2)
                                    )
                                    .scaleEffect(settingsHovered ? Motion.scale(1.22) : 1.0)
                                    .shadow(color: Color.red.opacity(settingsHovered ? 0.45 : 0.0), radius: 3)
                                    .offset(x: 2, y: -1.5)
                            }
                        }

                        Text("nav.settings")
                            .font(.system(size: 12.5, weight: .medium))
                            .foregroundStyle(settingsHovered ? Color.primary : Color.primary.opacity(0.84))
                            .lineLimit(1)

                        Spacer(minLength: 0)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 7)
                    .background(
                        Capsule(style: .continuous)
                            .fill(settingsHovered ? hoverFill : .clear)
                    )
                    .contentShape(Capsule(style: .continuous))
                    .animation(Motion.hover, value: settingsHovered)
                }
                .buttonStyle(BouncyButtonStyle(pressedScale: 0.96))
                .onHover { isSettingsHovered = $0 }

                if hasUpdate {
                    Button {
                        app.checkForUpdates()
                    } label: {
                        HStack(spacing: 4) {
                            Circle()
                                .fill(Color.red)
                                .frame(width: 5.5, height: 5.5)
                            Text(app.updater.availableUpdateVersion.map { "v\($0)" } ?? String(localized: "update.badge.new"))
                                .font(.system(size: 10.5, weight: .semibold))
                                .monospacedDigit()
                                .lineLimit(1)
                        }
                        .foregroundStyle(Color.red)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 4)
                        .background(
                            Capsule(style: .continuous)
                                .fill(Color.red.opacity(updateHovered ? 0.20 : 0.12))
                        )
                        .scaleEffect(updateHovered ? Motion.scale(1.05) : 1.0)
                        .animation(Motion.hover, value: updateHovered)
                    }
                    .buttonStyle(BouncyButtonStyle(pressedScale: 0.94))
                    .onHover { isUpdateBadgeHovered = $0 }
                    .help(String(localized: "update.install_tooltip"))
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
        }
    }

    private func playlistRowOffset(index: Int, isDragged: Bool) -> CGFloat {
        guard let drag = playlistDrag else { return 0 }
        if isDragged { return drag.offsetY }
        if index > drag.startIndex && index <= drag.targetIndex { return -Self.playlistRowPitch }
        if index < drag.startIndex && index >= drag.targetIndex { return Self.playlistRowPitch }
        return 0
    }

    private func beginPlaylistDragIfNeeded(id: String) {
        if let current = playlistDrag {
            guard current.isSettling else { return }
            // Grabbed another row before the previous drop finished settling.
            endPlaylistDrag()
        }
        let playlists = app.userPlaylists
        guard let index = playlists.firstIndex(where: { $0.id == id }) else { return }
        playlistDrag = PlaylistDrag(id: id, startIndex: index, playlists: playlists, targetIndex: index)
    }

    private func handlePlaylistDragChanged(id: String, translationY: CGFloat) {
        guard var drag = playlistDrag, drag.id == id, !drag.isSettling else { return }
        let pitch = Self.playlistRowPitch
        let slack: CGFloat = 12
        let lowest = -CGFloat(drag.startIndex) * pitch - slack
        let highest = CGFloat(drag.playlists.count - 1 - drag.startIndex) * pitch + slack
        drag.offsetY = min(max(translationY, lowest), highest)
        if abs(translationY) > 4 { drag.hasMoved = true }

        // Needs slightly more than half a row, so a hand resting on the boundary does not flip neighbours back and forth.
        let slots = drag.offsetY / pitch
        if abs(slots - CGFloat(drag.targetIndex - drag.startIndex)) > 0.58 {
            let target = drag.startIndex + Int(slots.rounded())
            drag.targetIndex = min(max(0, target), drag.playlists.count - 1)
        }
        playlistDrag = drag
    }

    private func finishPlaylistDrag(id: String) {
        guard let drag = playlistDrag, drag.id == id, !drag.isSettling else { return }
        guard drag.hasMoved else {
            endPlaylistDrag()
            return
        }
        if drag.targetIndex != drag.startIndex {
            var orderedIds = drag.playlists.map(\.id)
            orderedIds.remove(at: drag.startIndex)
            orderedIds.insert(id, at: drag.targetIndex)
            app.reorderUserPlaylists(orderedIds: orderedIds)
        }
        withAnimation(Motion.glide) {
            playlistDrag?.isSettling = true
            playlistDrag?.offsetY = CGFloat(drag.targetIndex - drag.startIndex) * Self.playlistRowPitch
        } completion: {
            guard playlistDrag?.id == id, playlistDrag?.isSettling == true else { return }
            endPlaylistDrag()
        }
    }

    /// Swaps offsets for the real order in one unanimated step; both place every row at the same spot.
    private func endPlaylistDrag() {
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction) { playlistDrag = nil }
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
            // Releasing a dragged row also ends its button press; that is a drop, not a click.
            if let drag = playlistDrag, drag.hasMoved, selection == .userPlaylist(drag.id) { return }
            app.selectedSidebar = selection
        } label: {
            label()
                .background {
                    ZStack {
                        if isHovered && !isSelected {
                            SlidingCapsuleHighlight(kind: .hover)
                                .matchedGeometryEffect(id: "sidebarHoverPill", in: hoverNS)
                        }
                        if isSelected {
                            SlidingCapsuleHighlight(kind: .selected(accent), axis: .vertical)
                                .matchedGeometryEffect(id: "sidebarSelectedPill", in: selectedNS)
                        }
                    }
                }
                .contentShape(Capsule(style: .continuous))
        }
        .buttonStyle(BouncyButtonStyle(pressedScale: 0.96))
        .onHover { inside in
            withAnimation(Motion.hover) {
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

/// Semantic hover & selection micro-motion for sidebar navigation icons.
/// Triggers a single native SF Symbol animation on pointer entry (in `lively` mode)
/// paired with a subtle spring hover pose, softening gracefully in `calm` / Reduce Motion.
private struct SidebarNavIconView: View {
    let section: NavigationSection
    let isSelected: Bool
    let isHovered: Bool
    let accent: Color

    @State private var livelyTrigger = 0
    @State private var selectTrigger = 0

    var body: some View {
        baseSymbol
            .font(.system(size: 13.5, weight: isSelected ? .semibold : .medium))
            .foregroundStyle(accent)
            .frame(width: 18, height: 18, alignment: .center)
            .scaleEffect(isHovered ? Motion.scale(hoverScale) : 1.0)
            .rotationEffect(.degrees(isHovered ? hoverAngle : 0))
            .offset(x: isHovered ? hoverOffset.width : 0, y: isHovered ? hoverOffset.height : 0)
            .animation(Motion.hover, value: isHovered)
            .onChange(of: isHovered) { _, hovered in
                if hovered && Motion.isLively {
                    livelyTrigger += 1
                }
            }
            .onChange(of: isSelected) { _, selected in
                if selected && Motion.isLively {
                    selectTrigger += 1
                    livelyTrigger += 1
                }
            }
    }

    @ViewBuilder
    private var baseSymbol: some View {
        let icon = Image(systemName: section.systemImage)
        switch section {
        case .search:
            icon.symbolEffect(.bounce.up, options: .speed(1.25), value: selectTrigger)
        case .songLists:
            icon.symbolEffect(.bounce.up.byLayer, options: .speed(1.2), value: livelyTrigger)
        case .leaderboards:
            icon.symbolEffect(.variableColor.iterative, options: .speed(1.35), value: livelyTrigger)
        case .privateRadio:
            icon.symbolEffect(.variableColor.cumulative, options: .speed(1.3), value: livelyTrigger)
        case .favorites:
            icon.symbolEffect(.bounce.up, options: .speed(1.2), value: livelyTrigger)
        case .local:
            icon.symbolEffect(.wiggle.byLayer, options: .speed(1.2), value: livelyTrigger)
        case .downloads:
            icon.symbolEffect(.bounce.down.byLayer, options: .speed(1.2), value: livelyTrigger)
        case .stats:
            icon.symbolEffect(.rotate.counterClockwise, options: .speed(1.25), value: livelyTrigger)
        }
    }

    private var hoverScale: CGFloat {
        switch section {
        case .search, .favorites:
            return 1.10
        default:
            return 1.08
        }
    }

    private var hoverAngle: Double {
        switch section {
        case .search:
            return Motion.degrees(-10)
        case .stats:
            return Motion.isLively ? 0 : Motion.degrees(-28)
        default:
            return 0
        }
    }

    private var hoverOffset: CGSize {
        guard !Motion.isReduced else { return .zero }
        switch section {
        case .search:
            let step: CGFloat = Motion.isLively ? 0.8 : 0.35
            return CGSize(width: step, height: -step)
        default:
            return .zero
        }
    }
}

/// Subtle lifted-vinyl hover effect for 20×20 playlist mini-covers in the sidebar.
/// Gently elevates, tilts, and sweeps a brief glass sheen across artwork on hover;
/// yields cleanly while a row is being drag-reordered.
private struct SidebarPlaylistCoverView: View {
    let coverURL: String?
    let accent: Color
    let isHovered: Bool
    let isDragged: Bool

    @State private var sheenProgress: CGFloat = -1.2
    @State private var noteBounce = 0

    var body: some View {
        let active = isHovered && !isDragged
        let hasCover = coverURL.map { !$0.isEmpty } ?? false

        CachedAsyncImage(urlString: coverURL, maxPixelSize: 48) {
            RoundedRectangle(cornerRadius: 5, style: .continuous)
                .fill(accent.opacity(active ? 0.22 : 0.14))
                .overlay(
                    Image(systemName: "music.note.list")
                        .font(.system(size: 10, weight: .medium))
                        .foregroundStyle(accent)
                        .symbolEffect(.bounce.up, options: .speed(1.2), value: noteBounce)
                )
        }
        .frame(width: 20, height: 20)
        .overlay {
            if hasCover && Motion.isLively {
                LinearGradient(
                    colors: [.clear, .white.opacity(0.48), .clear],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
                .frame(width: 14, height: 34)
                .rotationEffect(.degrees(22))
                .offset(x: sheenProgress * 24)
                .opacity(active ? 1 : 0)
                .allowsHitTesting(false)
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 5, style: .continuous)
                .strokeBorder(Color.white.opacity(active && !Motion.isReduced ? 0.28 : 0.0), lineWidth: 0.5)
        }
        .shadow(
            color: .black.opacity(active && !Motion.isReduced ? 0.24 : 0.0),
            radius: active ? 4 : 0,
            x: 0,
            y: active ? 2 : 0
        )
        .scaleEffect(active ? Motion.scale(1.14) : 1.0)
        .rotationEffect(.degrees(active ? Motion.degrees(-5) : 0))
        .rotation3DEffect(
            .degrees(active ? Motion.degrees(8) : 0),
            axis: (x: -0.4, y: 1.0, z: 0.0),
            perspective: 0.6
        )
        .animation(Motion.hover, value: active)
        .onChange(of: active) { _, nowActive in
            if nowActive {
                guard Motion.isLively else { return }
                if hasCover {
                    sheenProgress = -1.2
                    withAnimation(.easeOut(duration: 0.36)) {
                        sheenProgress = 1.4
                    }
                } else {
                    noteBounce += 1
                }
            } else {
                sheenProgress = -1.2
            }
        }
    }
}

private struct CommandPaletteOverlayView: View {
    @Environment(AppStateModel.self) private var app
    @FocusState private var isCommandInputFocused: Bool
    let primaryText: Color
    let secondaryText: Color

    @State private var hoveredRowId: String? = nil
    @State private var isCardShown = false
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
                                let count = app.playlistTrackCount(pl.id)
                                paletteRowButton(id: rowId) {
                                    app.selectedSidebar = .userPlaylist(pl.id)
                                    app.isNowPlayingPresented = false
                                    app.isCommandPalettePresented = false
                                    app.commandQuery = ""
                                } label: {
                                    HStack(spacing: 8) {
                                        Label(pl.name, systemImage: "music.note.list")
                                            .font(.system(size: 13))
                                            .foregroundStyle(primaryText)
                                            .lineLimit(1)
                                        Spacer()
                                        if count > 0 {
                                            Text("\(count)")
                                                .font(.system(size: 11, weight: .medium))
                                                .monospacedDigit()
                                                .foregroundStyle(secondaryText)
                                        }
                                    }
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 7)
                                }
                            }
                        }

                        if !matches.tracks.isEmpty {
                            Text("command.palette.playlist_tracks")
                                .font(.system(size: 10.5, weight: .semibold))
                                .foregroundStyle(secondaryText)
                                .padding(.horizontal, 12)
                                .padding(.top, 4)
                            ForEach(matches.tracks) { match in
                                let rowId = "tr:\(match.id)"
                                paletteRowButton(id: rowId) {
                                    let contextList = app.tracksForPlaylist(match.listId)
                                    app.playTrack(match.track, fromList: contextList.isEmpty ? nil : contextList)
                                    app.isCommandPalettePresented = false
                                    app.commandQuery = ""
                                } label: {
                                    HStack(spacing: 8) {
                                        Label(match.track.name, systemImage: "play.circle")
                                            .font(.system(size: 13))
                                            .foregroundStyle(primaryText)
                                            .lineLimit(1)
                                        Spacer(minLength: 8)
                                        Text(match.track.singer)
                                            .font(.system(size: 11))
                                            .foregroundStyle(secondaryText)
                                            .lineLimit(1)
                                        Text(match.playlistName)
                                            .font(.system(size: 10, weight: .medium))
                                            .foregroundStyle(secondaryText)
                                            .lineLimit(1)
                                            .padding(.horizontal, 6)
                                            .padding(.vertical, 2)
                                            .background(Color.primary.opacity(0.07), in: Capsule(style: .continuous))
                                    }
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 7)
                                }
                            }
                        }

                        commandRow(id: "cmd:np", "command.palette.now_playing", systemImage: "sparkles.tv", shortcut: "") {
                            app.isNowPlayingPresented.toggle()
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
                            app.toggleQueue()
                        }
                        commandRow(id: "cmd:theme", "command.palette.toggle_theme", systemImage: "circle.lefthalf.filled", shortcut: "") {
                            app.cycleThemeMode()
                        }
                        commandRow(id: "cmd:sync", "command.palette.sync_now", systemImage: "arrow.triangle.2.circlepath", shortcut: "⌘R") {
                            app.syncNow()
                        }
                        if app.updater.canCheckForUpdates {
                            commandRow(id: "cmd:update", "update.check_for_updates", systemImage: "arrow.down.circle", shortcut: "") {
                                app.checkForUpdates()
                            }
                        }
                    }
                    .padding(.horizontal, 8)
                    .padding(.bottom, 10)
                }
                .frame(maxHeight: 360)
                .onHover { inside in
                    if !inside {
                        withAnimation(Motion.row) {
                            hoveredRowId = nil
                        }
                    }
                }
            }
            .frame(width: 560)
            .softGlass(.floatingIsland, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .shadow(color: .black.opacity(0.28), radius: 32, y: 14)
            .scaleEffect(isCardShown ? 1 : Motion.scale(0.88))
            .onAppear {
                isCommandInputFocused = true
                withAnimation(Motion.pop) { isCardShown = true }
            }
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
            withAnimation(Motion.row) {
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

/// Compact symmetric Plan-A Floating Player Island (`580 × 60`) with rounded-square cover
/// matching Now Playing, strictly centered controls (`10pt / 10pt` vertical symmetry),
/// inline quality pill, Comments button, and bottom-edge luminous progress rail.
private struct FloatingPlayerDockView: View {
    @Environment(AppStateModel.self) private var app
    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @Environment(NowPlayingTransitionModel.self) private var nowPlayingTransition
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color

    @State private var isCoverHovered = false
    @State private var sizeClass: DockSizeClass = .regular

    var body: some View {
        let isUltraCompact = sizeClass == .ultraCompact
        let coverSize: CGFloat = 40
        let trackId = app.playback.currentTrack?.id

        ZStack(alignment: .bottom) {
            HStack(spacing: isUltraCompact ? 8 : 10) {
                // Rounded-square artwork matching Now Playing + expand trigger
                Button {
                    app.isNowPlayingPresented = true
                } label: {
                    ZStack {
                        CachedAsyncImage(urlString: app.playback.currentTrack?.img, maxPixelSize: 128) {
                            artworkPlaceholder
                        }
                        .frame(width: coverSize, height: coverSize)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .id(trackId)
                        .transition(Motion.trackSwap(direction: app.playback.trackSwapDirection, distance: 26))
                        if isCoverHovered {
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .fill(Color.black.opacity(0.32))
                            Image(systemName: "arrow.up.left.and.arrow.down.right")
                                .font(.system(size: 11.5, weight: .semibold))
                                .foregroundStyle(.white)
                        }
                    }
                    .frame(width: coverSize, height: coverSize)
                    .animation(Motion.pop, value: trackId)
                    .shadow(color: .black.opacity(0.16), radius: 6, y: 2)
                    .scaleEffect(isCoverHovered ? Motion.scale(1.08) : 1.0)
                    .animation(Motion.hover, value: isCoverHovered)
                    .opacity(nowPlayingTransition.isCoverAway ? 0 : 1)
                }
                .buttonStyle(BouncyButtonStyle(pressedScale: 0.90))
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: {
                    nowPlayingTransition.dockCoverFrame = $0
                }
                .onHover { isCoverHovered = $0 }
                .help(String(localized: "command.palette.now_playing"))

                ZStack(alignment: .leading) {
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 5) {
                            Text(app.playback.currentTrack?.name ?? String(localized: "dock.no_track"))
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(primaryText)
                                .lineLimit(1)
                                .truncationMode(.tail)

                            if let badge = resolvedQualityBadge {
                                Text(badge.text)
                                    .font(.system(size: 9, weight: .bold))
                                    .foregroundStyle(accentColor)
                                    .padding(.horizontal, 5)
                                    .frame(height: 15)
                                    .background(accentColor.opacity(0.14), in: Capsule())
                                    .fixedSize()
                            }
                        }

                        DockSubtitleText(secondaryText: secondaryText)
                    }
                    .id(trackId)
                    .transition(Motion.trackSwap(direction: app.playback.trackSwapDirection, distance: 18))
                }
                .animation(Motion.pop, value: trackId)
                .frame(minWidth: 72, maxWidth: isUltraCompact ? 130 : 205, alignment: .leading)
                .contentShape(Rectangle())
                .onTapGesture {
                    app.isNowPlayingPresented = true
                }

                Spacer(minLength: 4)

                // Symmetrically centered transport controls
                HStack(spacing: isUltraCompact ? 4 : 6) {
                    HoverCapsuleIconButton(
                        systemImage: "backward.fill",
                        fontSize: 13,
                        size: 28,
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
                                LiquidLoadingSpinner(color: .white, size: 14, lineWidth: 2.2)
                            } else {
                                Image(systemName: app.playback.isPlaying ? "pause.fill" : "play.fill")
                                    .font(.system(size: 13.5, weight: .bold))
                                    .foregroundStyle(.white)
                                    .contentTransition(Motion.symbolSwap)
                                    .offset(x: app.playback.isPlaying ? 0 : 1)
                            }
                        }
                        .animation(Motion.pop, value: app.playback.isPlaying)
                        .frame(width: 34, height: 34)
                    }
                    .buttonStyle(BouncyButtonStyle(pressedScale: 0.82))
                    .help(String(localized: "dock.play_pause"))

                    HoverCapsuleIconButton(
                        systemImage: "forward.fill",
                        fontSize: 13,
                        size: 28,
                        foreground: primaryText.opacity(0.88),
                        hoverForeground: primaryText
                    ) {
                        app.playNextTrack()
                    }
                    .help(String(localized: "dock.next"))
                }
                .fixedSize()

                Spacer(minLength: 4)

                // Balanced 4-icon utility cluster: Like / Comments / Play Mode / Queue
                HStack(spacing: isUltraCompact ? 2 : 4) {
                    HoverCapsuleIconButton(
                        systemImage: app.playback.isCurrentLiked ? "heart.fill" : "heart",
                        fontSize: 13,
                        size: 28,
                        foreground: app.playback.isCurrentLiked ? Color.red : secondaryText,
                        hoverForeground: app.playback.isCurrentLiked ? Color.red : primaryText,
                        likeState: LikeState(trackId: trackId, isLiked: app.playback.isCurrentLiked)
                    ) {
                        if let cur = app.playback.currentTrack {
                            app.toggleFavorite(cur)
                        }
                    }
                    .help(String(localized: "dock.like"))

                    HoverCapsuleIconButton(
                        systemImage: app.isCommentsPresented ? "text.bubble.fill" : "text.bubble",
                        fontSize: 12.5,
                        size: 28,
                        foreground: app.isCommentsPresented
                            ? accentColor
                            : (app.canShowCommentsForCurrentTrack ? secondaryText : secondaryText.opacity(0.40)),
                        hoverForeground: app.isCommentsPresented ? accentColor : primaryText
                    ) {
                        app.toggleComments()
                    }
                    .disabled(!app.canShowCommentsForCurrentTrack)
                    .help(String(localized: "dock.comments"))

                    HoverCapsuleIconButton(
                        systemImage: app.playback.playMode.symbolName,
                        fontSize: 12.5,
                        size: 28,
                        foreground: app.playback.playMode == .listLoop ? secondaryText : accentColor,
                        hoverForeground: app.playback.playMode == .listLoop ? primaryText : accentColor
                    ) {
                        app.cyclePlayMode()
                    }

                    HoverCapsuleIconButton(
                        systemImage: "music.note.list",
                        fontSize: 13,
                        size: 28,
                        foreground: app.isQueuePresented ? accentColor : secondaryText,
                        hoverForeground: app.isQueuePresented ? accentColor : primaryText,
                        bounceTrigger: app.playback.queueInsertCount
                    ) {
                        app.toggleQueue()
                    }
                    .help(String(localized: "dock.queue"))
                }
                .fixedSize()
            }
            .padding(.leading, 11)
            .padding(.trailing, 13)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)

            // Bottom-edge luminous scrubber overlaid without displacing the main row
            LiquidProgressScrubber(
                style: .dock,
                accentColor: accentColor,
                onSeek: { app.seek(to: $0) }
            )
            .padding(.horizontal, 34)
        }
        .frame(maxWidth: LiquidGlassMetrics.dockMaxWidth)
        .frame(height: LiquidGlassMetrics.dockHeight)
        .softGlass(.floatingIsland, in: Capsule(style: .continuous))
        .shadow(color: .black.opacity(0.22), radius: 22, y: 10)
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
        RoundedRectangle(cornerRadius: 10, style: .continuous)
            .fill(accentColor.opacity(0.16))
            .overlay(Image(systemName: "music.note").foregroundStyle(accentColor))
    }
}

// MARK: - Track Comments Sliding Drawer (Two-Tier Cached, Hot / Latest Tabs & Replies)

private struct CommentsDrawerOverlayView: View {
    @Environment(AppStateModel.self) private var app
    @Environment(\.colorScheme) private var colorScheme
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onClose: () -> Void

    var body: some View {
        @Bindable var app = app
        ZStack(alignment: .trailing) {
            Color.black.opacity(colorScheme == .dark ? 0.24 : 0.12)
                .ignoresSafeArea()
                .onTapGesture(perform: onClose)

            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .center, spacing: 10) {
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 6) {
                            Text("comments.title")
                                .font(.system(size: 16, weight: .bold))
                                .foregroundStyle(primaryText)
                            if app.commentsTotal > 0 {
                                Text("\(app.commentsTotal)")
                                    .font(.system(size: 11, weight: .semibold))
                                    .monospacedDigit()
                                    .foregroundStyle(accentColor)
                                    .padding(.horizontal, 7)
                                    .padding(.vertical, 2)
                                    .background(accentColor.opacity(0.14), in: Capsule())
                            }
                        }

                        if let track = app.playback.currentTrack {
                            HStack(spacing: 6) {
                                Text(track.source.uppercased())
                                    .font(.system(size: 9.5, weight: .bold))
                                    .foregroundStyle(accentColor)
                                    .padding(.horizontal, 5.5)
                                    .padding(.vertical, 1.5)
                                    .background(accentColor.opacity(0.14), in: Capsule())
                                Text("\(track.name) · \(track.singer)")
                                    .font(.system(size: 11.5))
                                    .foregroundStyle(secondaryText)
                                    .lineLimit(1)
                                    .truncationMode(.tail)
                            }
                        }
                    }

                    Spacer()

                    HoverCapsuleIconButton(
                        systemImage: "arrow.clockwise",
                        fontSize: 12,
                        size: 26,
                        foreground: secondaryText,
                        hoverForeground: primaryText
                    ) {
                        app.refreshComments()
                    }
                    .disabled(app.isLoadingComments)
                    .help(String(localized: "action.refresh"))

                    HoverCapsuleIconButton(
                        systemImage: "xmark",
                        fontSize: 11.5,
                        fontWeight: .semibold,
                        size: 26,
                        foreground: secondaryText,
                        hoverForeground: primaryText,
                        action: onClose
                    )
                }

                LiquidGlassSegmentPicker(
                    options: CommentTabOption.allCases,
                    selection: Binding(
                        get: { app.commentsTab },
                        set: { app.selectCommentsTab($0) }
                    ),
                    title: { $0.labelKey },
                    accentColor: accentColor
                )

                if app.isLoadingComments && app.comments.isEmpty {
                    VStack(spacing: 10) {
                        LiquidLoadingSpinner(color: accentColor, size: 22, lineWidth: 2.3)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if let err = app.commentsError, app.comments.isEmpty {
                    VStack(spacing: 12) {
                        Image(systemName: "text.bubble")
                            .font(.system(size: 26, weight: .light))
                            .foregroundStyle(secondaryText.opacity(0.75))
                        Text(err)
                            .font(.system(size: 12.5))
                            .foregroundStyle(secondaryText)
                            .multilineTextAlignment(.center)
                        Button("action.retry") { app.refreshComments() }
                            .buttonStyle(SoftGlassPillButtonStyle(compact: true))
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .padding(.horizontal, 16)
                } else if app.comments.isEmpty {
                    VStack(spacing: 10) {
                        Image(systemName: "text.bubble")
                            .font(.system(size: 26, weight: .light))
                            .foregroundStyle(secondaryText.opacity(0.7))
                        Text("comments.empty")
                            .font(.system(size: 13))
                            .foregroundStyle(secondaryText)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ScrollView(.vertical, showsIndicators: false) {
                        LazyVStack(alignment: .leading, spacing: 10) {
                            ForEach(app.comments) { item in
                                CommentCardRowView(
                                    item: item,
                                    accentColor: accentColor,
                                    primaryText: primaryText,
                                    secondaryText: secondaryText
                                )
                            }

                            if app.commentsHasMore {
                                HStack {
                                    Spacer()
                                    Button {
                                        app.loadMoreComments()
                                    } label: {
                                        HStack(spacing: 6) {
                                            if app.isLoadingMoreComments {
                                                LiquidLoadingSpinner(color: accentColor, size: 12, lineWidth: 1.8)
                                            }
                                            Text("comments.load_more")
                                                .font(.system(size: 12, weight: .medium))
                                        }
                                    }
                                    .buttonStyle(SoftGlassPillButtonStyle(compact: true))
                                    .disabled(app.isLoadingMoreComments)
                                    Spacer()
                                }
                                .padding(.vertical, 6)
                            }
                        }
                        .padding(.bottom, 12)
                    }
                    .scrollEdgeEffectStyle(.soft, for: .vertical)
                }
            }
            .padding(18)
            .frame(width: 364)
            .frame(maxHeight: .infinity)
            .background {
                RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .fill(.ultraThinMaterial)
                    .overlay(
                        RoundedRectangle(cornerRadius: 20, style: .continuous)
                            .fill(Color(nsColor: .windowBackgroundColor).opacity(colorScheme == .dark ? 0.88 : 0.94))
                    )
            }
            .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
            .shadow(color: .black.opacity(colorScheme == .dark ? 0.40 : 0.18), radius: 28, x: -6, y: 8)
            .padding(.top, 14)
            .padding(.bottom, 14)
            .padding(.trailing, 14)
        }
    }
}

private struct CommentCardRowView: View {
    let item: CommentItem
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 7) {
            HStack(alignment: .center, spacing: 9) {
                CachedAsyncImage(urlString: item.avatar, maxPixelSize: 64) {
                    Circle()
                        .fill(accentColor.opacity(0.14))
                        .overlay(
                            Image(systemName: "person.fill")
                                .font(.system(size: 11))
                                .foregroundStyle(accentColor.opacity(0.8))
                        )
                }
                .frame(width: 28, height: 28)
                .clipShape(Circle())

                VStack(alignment: .leading, spacing: 1) {
                    Text(item.userName.isEmpty ? "—" : item.userName)
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(primaryText)
                        .lineLimit(1)
                    HStack(spacing: 5) {
                        if !item.timeStr.isEmpty {
                            Text(item.timeStr)
                        }
                        if let loc = item.location, !loc.isEmpty {
                            Text("· \(loc)")
                        }
                    }
                    .font(.system(size: 10.5))
                    .foregroundStyle(secondaryText)
                    .lineLimit(1)
                }

                Spacer(minLength: 4)

                if let likes = item.likedCount, likes > 0 {
                    HStack(spacing: 3) {
                        Image(systemName: "hand.thumbsup")
                            .font(.system(size: 10))
                        Text(Self.formatLikeCount(likes))
                            .font(.system(size: 10.5, weight: .medium))
                            .monospacedDigit()
                    }
                    .foregroundStyle(secondaryText)
                }
            }

            Text(item.text)
                .font(.system(size: 12.5))
                .foregroundStyle(primaryText.opacity(0.92))
                .lineSpacing(3)
                .fixedSize(horizontal: false, vertical: true)
                .textSelection(.enabled)

            if !item.reply.isEmpty {
                VStack(alignment: .leading, spacing: 5) {
                    ForEach(item.reply.prefix(3)) { rep in
                        HStack(alignment: .top, spacing: 4) {
                            Text("\(rep.userName):")
                                .font(.system(size: 11.5, weight: .semibold))
                                .foregroundStyle(accentColor)
                            Text(rep.text)
                                .font(.system(size: 11.5))
                                .foregroundStyle(secondaryText)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 7)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.primary.opacity(0.045), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            }
        }
        .padding(12)
        .softGlass(.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }

    private static func formatLikeCount(_ count: Int) -> String {
        if count >= 10_000 {
            return String(format: "%.1fw", Double(count) / 10_000.0)
        }
        return "\(count)"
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

private struct QueueCardView: View {
    private static let rowHeight: CGFloat = 46
    private static let rowSpacing: CGFloat = 2
    private static let listBottomPadding: CGFloat = 10
    private static let cornerRadius: CGFloat = 20

    let tracks: [MusicTrack]
    let currentTrackId: String?
    let isPlaying: Bool
    let prefetchedTrackId: String?
    let playMode: PlayMode
    let isOpen: Bool
    let maxHeight: CGFloat
    let accentColor: Color
    let secondaryText: Color
    let onPlay: (MusicTrack) -> Void
    let onCyclePlayMode: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @State private var hoveredTrackId: String? = nil
    @Namespace private var queueHoverNS

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: Self.cornerRadius, style: .continuous)
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Text("inspector.title")
                    .font(.system(size: 16, weight: .bold))
                Spacer()
                HoverCapsuleIconButton(
                    systemImage: playMode.symbolName,
                    fontSize: 12.5,
                    size: 28,
                    foreground: playMode == .listLoop ? secondaryText : accentColor,
                    hoverForeground: playMode == .listLoop ? .primary : accentColor,
                    action: onCyclePlayMode
                )
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)

            if tracks.isEmpty {
                VStack(spacing: 10) {
                    Image(systemName: "music.note.list")
                        .font(.system(size: 28, weight: .light))
                        .foregroundStyle(secondaryText.opacity(0.65))
                    Text("inspector.empty")
                        .font(.system(size: 12.5))
                        .foregroundStyle(secondaryText)
                }
                .frame(maxWidth: .infinity)
                .frame(height: 150)
            } else {
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: Self.rowSpacing) {
                            ForEach(tracks) { track in
                                let isCur = track.id == currentTrackId
                                QueueCardRowView(
                                    track: track,
                                    isCurrent: isCur,
                                    isPlaying: isCur && isPlaying,
                                    isPrefetched: track.id == prefetchedTrackId,
                                    isHovered: hoveredTrackId == track.id,
                                    hoverNamespace: queueHoverNS,
                                    accentColor: accentColor,
                                    secondaryText: secondaryText,
                                    onPlay: { onPlay(track) },
                                    onHoverChanged: { inside in
                                        withAnimation(Motion.row) {
                                            if inside {
                                                hoveredTrackId = track.id
                                            } else if hoveredTrackId == track.id {
                                                hoveredTrackId = nil
                                            }
                                        }
                                    }
                                )
                                .frame(height: Self.rowHeight)
                            }
                        }
                        .padding(.horizontal, 10)
                        .padding(.bottom, Self.listBottomPadding)
                    }
                    .scrollEdgeEffectStyle(.soft, for: .all)
                    .onHover { inside in
                        if !inside {
                            withAnimation(Motion.row) {
                                hoveredTrackId = nil
                            }
                        }
                    }
                    .frame(height: listHeight)
                    .onAppear { revealCurrent(proxy) }
                    // Follows playback only while closed, so the list never moves under the pointer.
                    .onChange(of: currentTrackId) { if !isOpen { revealCurrent(proxy) } }
                    .onChange(of: isOpen) { if isOpen { revealCurrent(proxy) } }
                }
            }
        }
        .background {
            shape
                .fill(.ultraThinMaterial)
                .overlay(shape.fill(Color(nsColor: .windowBackgroundColor).opacity(colorScheme == .dark ? 0.80 : 0.86)))
                .overlay(shape.fill(Color.white.opacity(colorScheme == .dark ? 0.055 : 0)))
        }
        .clipShape(shape)
        .shadow(color: .black.opacity(colorScheme == .dark ? 0.40 : 0.18), radius: 24, y: 8)
    }

    private var listHeight: CGFloat {
        let headerHeight: CGFloat = 52
        let rows = CGFloat(tracks.count) * (Self.rowHeight + Self.rowSpacing) - Self.rowSpacing + Self.listBottomPadding
        return min(rows, max(Self.rowHeight, maxHeight - headerHeight))
    }

    private func revealCurrent(_ proxy: ScrollViewProxy) {
        guard let currentTrackId else { return }
        proxy.scrollTo(currentTrackId, anchor: .center)
    }
}

private struct QueueCardRowView: View {
    let track: MusicTrack
    let isCurrent: Bool
    let isPlaying: Bool
    let isPrefetched: Bool
    let isHovered: Bool
    let hoverNamespace: Namespace.ID
    let accentColor: Color
    let secondaryText: Color
    let onPlay: () -> Void
    let onHoverChanged: (Bool) -> Void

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
        .background {
            ZStack {
                if isCurrent {
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .fill(accentColor.opacity(0.13))
                }
                if isHovered {
                    SlidingRowHighlight(cornerRadius: 10, subtle: isCurrent)
                        .matchedGeometryEffect(id: "queueHoverPill", in: hoverNamespace)
                }
            }
        }
        .contentShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        .onHover(perform: onHoverChanged)
        .onTapGesture(count: 2) { onPlay() }
    }
}

/// Pure SwiftUI icon button that preserves full hover capsule / rotation / scale animations
/// while presenting a native macOS `NSMenu` anchored directly below the button.
/// (SwiftUI `.menuStyle(.borderlessButton)` delegates rendering to `NSPopUpButton`, which strips
/// custom label backgrounds and hover transforms.)
private struct NativeIconMenuButton: View {
    struct ActionItem {
        let title: String
        let systemImage: String
        let action: () -> Void
    }

    let systemImage: String
    var fontSize: CGFloat = 11
    var size: CGFloat = 22
    @Binding var isHovered: Bool
    var isHoverSuppressed: Bool = false
    let accentColor: Color
    var rotateOnHoverDegrees: Double = 0
    var helpText: String = ""
    let items: [ActionItem]

    @Environment(\.colorScheme) private var colorScheme
    @State private var isMenuOpen = false
    @State private var anchorBox = AnchorBox()

    private final class AnchorBox {
        weak var view: NSView?
        var activeProxy: MenuActionProxy?
    }

    private final class MenuActionProxy: NSObject {
        private let handlers: [() -> Void]

        init(handlers: [() -> Void]) {
            self.handlers = handlers
        }

        @objc func invoke(_ sender: NSMenuItem) {
            let idx = sender.tag
            guard idx >= 0, idx < handlers.count else { return }
            handlers[idx]()
        }
    }

    var body: some View {
        let effectiveHover = (isHovered && !isHoverSuppressed) || isMenuOpen
        Button {
            presentMenu()
        } label: {
            Image(systemName: systemImage)
                .font(.system(size: fontSize, weight: .semibold))
                .foregroundStyle(effectiveHover ? accentColor : .secondary)
                .rotationEffect(.degrees(effectiveHover ? Motion.degrees(rotateOnHoverDegrees) : 0))
                .scaleEffect(effectiveHover ? Motion.scale(1.10) : 1.0)
                .frame(width: size, height: size)
                .background(
                    Circle()
                        .fill(
                            isMenuOpen
                                ? accentColor.opacity(colorScheme == .dark ? 0.22 : 0.14)
                                : Color.primary.opacity(
                                    effectiveHover ? (colorScheme == .dark ? 0.11 : 0.07) : 0.0
                                )
                        )
                )
                .contentShape(Circle())
                .animation(Motion.hover, value: effectiveHover)
                .animation(Motion.fade, value: isMenuOpen)
        }
        .buttonStyle(.plain)
        .background(
            MenuAnchorRepresentable(box: anchorBox)
                .allowsHitTesting(false)
        )
        .onHover { isHovered = $0 }
        .help(helpText)
    }

    private func presentMenu() {
        guard let anchorView = anchorBox.view else { return }
        let menu = NSMenu()
        let proxy = MenuActionProxy(handlers: items.map(\.action))
        for (idx, item) in items.enumerated() {
            let menuItem = NSMenuItem(
                title: item.title,
                action: #selector(MenuActionProxy.invoke(_:)),
                keyEquivalent: ""
            )
            menuItem.tag = idx
            menuItem.target = proxy
            menuItem.image = NSImage(systemSymbolName: item.systemImage, accessibilityDescription: nil)
            menu.addItem(menuItem)
        }

        anchorBox.activeProxy = proxy
        isMenuOpen = true
        menu.popUp(positioning: nil, at: NSPoint(x: 0, y: anchorView.bounds.height + 4), in: anchorView)
        isMenuOpen = false
        isHovered = false
    }

    private struct MenuAnchorRepresentable: NSViewRepresentable {
        let box: AnchorBox

        final class FlippedAnchorView: NSView {
            override var isFlipped: Bool { true }
            override func hitTest(_ point: NSPoint) -> NSView? { nil }
        }

        func makeNSView(context: Context) -> FlippedAnchorView {
            let v = FlippedAnchorView()
            box.view = v
            return v
        }

        func updateNSView(_ nsView: FlippedAnchorView, context: Context) {
            box.view = nsView
        }
    }
}
