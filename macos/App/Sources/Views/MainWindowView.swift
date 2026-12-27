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
    @State private var showNewPlaylistSheet = false
    @State private var showImportUrlSheet = false
    @State private var importUrlInput = ""
    @State private var importUrlSource: PlatformSource = .wy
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

            if isDropTargeted {
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .strokeBorder(app.effectiveAccentColor, style: StrokeStyle(lineWidth: 2, dash: [8, 5]))
                    .background(app.effectiveAccentColor.opacity(0.06), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                    .padding(12)
                    .allowsHitTesting(false)
            }

            // Full-bleed persistent Now Playing overlay (zero MTKView rebuild stall, zero edge gap)
            NowPlayingOverlayView(isPresented: app.isNowPlayingPresented) {
                withAnimation(.spring(response: 0.32, dampingFraction: 0.94)) {
                    app.isNowPlayingPresented = false
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .ignoresSafeArea()
            .opacity(app.isNowPlayingPresented ? 1.0 : 0.0)
            .offset(y: app.isNowPlayingPresented ? 0 : 42)
            .allowsHitTesting(app.isNowPlayingPresented)
            .animation(.spring(response: 0.32, dampingFraction: 0.94), value: app.isNowPlayingPresented)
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

            if app.isCommandPalettePresented {
                CommandPaletteOverlayView(
                    primaryText: primaryText,
                    secondaryText: secondaryText
                )
                .transition(.opacity)
                .zIndex(10)
            }
        }
        .animation(.spring(response: 0.28, dampingFraction: 0.90), value: app.isCommentsPresented)
        .environment(hoverOcclusion)
        .tint(app.effectiveAccentColor)
        .animation(.easeInOut(duration: 0.45), value: app.dynamicCoverAccent)
        .task {
            FluidBgMetalView.prewarm()
        }
        .onChange(of: app.isNowPlayingPresented) { _, presented in
            hoverOcclusion.isOverModal = presented || app.isCommandPalettePresented || app.isCommentsPresented
            if presented { hoverOcclusion.isOverDock = false }
        }
        .onChange(of: app.isCommandPalettePresented) { _, presented in
            hoverOcclusion.isOverModal = presented || app.isNowPlayingPresented || app.isCommentsPresented
            if presented { hoverOcclusion.isOverDock = false }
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
                withAnimation(.spring(response: 0.32, dampingFraction: 0.94)) {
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
    let onOpenNewPlaylist: () -> Void
    let onOpenImportUrl: () -> Void
    @Binding var renamingPlaylist: UserPlaylistInfo?
    @Binding var renameDraft: String

    @State private var hoveredSelection: SidebarSelection? = nil
    @State private var draggingPlaylistId: String? = nil
    @State private var dragOffsetY: CGFloat = 0
    @State private var workingPlaylists: [UserPlaylistInfo] = []
    @Namespace private var hoverNS
    @Namespace private var selectedNS

    private static let playlistRowPitch: CGFloat = 36

    var body: some View {
        let accent = app.effectiveAccentColor
        let currentSelection = app.selectedSidebar ?? .search
        let activeHover: SidebarSelection? = (hoverOcclusion.isOverModal || draggingPlaylistId != nil) ? nil : hoveredSelection
        let displayedPlaylists = draggingPlaylistId != nil ? workingPlaylists : app.userPlaylists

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

                // My Playlists (long-press drag-to-reorder + `+` menu for New Playlist / Import URL)
                VStack(alignment: .leading, spacing: 3) {
                    HStack {
                        sectionHeader("nav.section.playlists")
                        Spacer()
                        Menu {
                            Button {
                                onOpenNewPlaylist()
                            } label: {
                                Label("playlist.create.title", systemImage: "plus.rectangle.on.folder")
                            }
                            Button {
                                onOpenImportUrl()
                            } label: {
                                Label("playlist.import_url.action", systemImage: "link")
                            }
                        } label: {
                            Image(systemName: "plus")
                                .font(.system(size: 11, weight: .semibold))
                                .foregroundStyle(.secondary)
                                .frame(width: 22, height: 22)
                                .contentShape(Circle())
                        }
                        .menuStyle(.borderlessButton)
                        .menuIndicator(.hidden)
                        .fixedSize()
                        .help(String(localized: "playlist.create.title"))
                        .padding(.trailing, 4)
                    }

                    VStack(alignment: .leading, spacing: 3) {
                        ForEach(displayedPlaylists) { list in
                            let sel = SidebarSelection.userPlaylist(list.id)
                            let selected = currentSelection == sel
                            let isDragged = draggingPlaylistId == list.id
                            let cover = app.tracksForPlaylist(list.id).first?.img

                            sidebarRowButton(
                                selection: sel,
                                isSelected: selected,
                                isHovered: activeHover == sel,
                                accent: accent
                            ) {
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

                                    HoverMarqueeText(
                                        text: list.name,
                                        font: .system(size: 13, weight: selected ? .semibold : .medium),
                                        color: selected ? Color.primary : Color.primary.opacity(0.88),
                                        isHovered: activeHover == sel && !isDragged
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
                                if isDragged {
                                    Capsule(style: .continuous)
                                        .fill(accent.opacity(0.16))
                                        .shadow(color: .black.opacity(0.18), radius: 10, y: 4)
                                }
                            }
                            .scaleEffect(isDragged ? 1.03 : 1.0)
                            .offset(y: isDragged ? dragOffsetY : 0)
                            .zIndex(isDragged ? 20 : 0)
                            .animation(.spring(response: 0.24, dampingFraction: 0.84), value: displayedPlaylists.map(\.id))
                            .simultaneousGesture(
                                LongPressGesture(minimumDuration: 0.22)
                                    .sequenced(before: DragGesture(minimumDistance: 0, coordinateSpace: .named("myPlaylistsList")))
                                    .onChanged { value in
                                        switch value {
                                        case .first(true):
                                            break
                                        case .second(true, let drag):
                                            if draggingPlaylistId == nil {
                                                workingPlaylists = app.userPlaylists
                                                draggingPlaylistId = list.id
                                                dragOffsetY = 0
                                            }
                                            guard draggingPlaylistId == list.id, let drag else { return }
                                            handlePlaylistDragChanged(id: list.id, translationY: drag.translation.height)
                                        default:
                                            break
                                        }
                                    }
                                    .onEnded { _ in
                                        finishPlaylistDrag()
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
                    .coordinateSpace(name: "myPlaylistsList")
                }
            }
            .padding(.horizontal, 10)
            .padding(.top, 42)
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

    private func handlePlaylistDragChanged(id: String, translationY: CGFloat) {
        guard let fromIdx = workingPlaylists.firstIndex(where: { $0.id == id }) else { return }
        let step = Self.playlistRowPitch
        let deltaSlots = Int((translationY / step).rounded())
        let targetIdx = min(max(0, fromIdx + deltaSlots), workingPlaylists.count - 1)
        if targetIdx != fromIdx {
            withAnimation(.spring(response: 0.24, dampingFraction: 0.84)) {
                let moved = workingPlaylists.remove(at: fromIdx)
                workingPlaylists.insert(moved, at: targetIdx)
            }
        }
        dragOffsetY = translationY - CGFloat(targetIdx - fromIdx) * step
    }

    private func finishPlaylistDrag() {
        guard draggingPlaylistId != nil else { return }
        let orderedIds = workingPlaylists.map(\.id)
        withAnimation(.spring(response: 0.24, dampingFraction: 0.86)) {
            draggingPlaylistId = nil
            dragOffsetY = 0
        }
        if orderedIds.count > 1 {
            app.reorderUserPlaylists(orderedIds: orderedIds)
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
                            withAnimation(.spring(response: 0.32, dampingFraction: 0.94)) {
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
                            app.toggleQueueInspector()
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

/// Compact symmetric Plan-A Floating Player Island (`580 × 60`) with rounded-square cover
/// matching Now Playing, strictly centered controls (`10pt / 10pt` vertical symmetry),
/// inline quality pill, Comments button, and bottom-edge luminous progress rail.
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
        let isUltraCompact = sizeClass == .ultraCompact
        let coverSize: CGFloat = 40

        ZStack(alignment: .bottom) {
            HStack(spacing: isUltraCompact ? 8 : 10) {
                // Rounded-square artwork matching Now Playing + expand trigger
                Button {
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.94)) {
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
                                .font(.system(size: 11.5, weight: .semibold))
                                .foregroundStyle(.white)
                        }
                    }
                    .frame(width: coverSize, height: coverSize)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .shadow(color: .black.opacity(0.16), radius: 6, y: 2)
                    .scaleEffect(isCoverHovered ? 1.05 : 1.0)
                    .animation(.easeOut(duration: 0.16), value: isCoverHovered)
                }
                .buttonStyle(.plain)
                .onHover { isCoverHovered = $0 }
                .help(String(localized: "command.palette.now_playing"))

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
                .frame(minWidth: 72, maxWidth: isUltraCompact ? 130 : 205, alignment: .leading)
                .contentShape(Rectangle())
                .onTapGesture {
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.94)) {
                        app.isNowPlayingPresented = true
                    }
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
                                    .offset(x: app.playback.isPlaying ? 0 : 1)
                            }
                        }
                        .frame(width: 34, height: 34)
                    }
                    .buttonStyle(.plain)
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

                // Balanced 5-icon utility cluster: Like / Comments / Volume / Play Mode / Queue
                HStack(spacing: isUltraCompact ? 2 : 3) {
                    HoverCapsuleIconButton(
                        systemImage: app.playback.isCurrentLiked ? "heart.fill" : "heart",
                        fontSize: 13,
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
                        systemImage: app.playback.volume <= 0.01 ? "speaker.slash.fill" : "speaker.wave.2.fill",
                        fontSize: 12.5,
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
                        systemImage: app.playback.playMode.symbolName,
                        fontSize: 12.5,
                        size: 28,
                        foreground: app.playback.playMode == .listLoop ? secondaryText : accentColor,
                        hoverForeground: app.playback.playMode == .listLoop ? primaryText : accentColor
                    ) {
                        app.cyclePlayMode()
                    }
                    .help(app.playModeLabel(app.playback.playMode))

                    HoverCapsuleIconButton(
                        systemImage: "list.bullet",
                        fontSize: 13,
                        size: 28,
                        foreground: app.isInspectorPresented ? accentColor : secondaryText,
                        hoverForeground: app.isInspectorPresented ? accentColor : primaryText
                    ) {
                        app.toggleQueueInspector()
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

    @State private var hoveredTrackId: String? = nil
    @Namespace private var queueHoverNS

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
                                isHovered: hoveredTrackId == track.id,
                                hoverNamespace: queueHoverNS,
                                accentColor: accentColor,
                                secondaryText: secondaryText,
                                onPlay: { onPlay(track) },
                                onHoverChanged: { inside in
                                    withAnimation(.spring(response: 0.24, dampingFraction: 0.80)) {
                                        if inside {
                                            hoveredTrackId = track.id
                                        } else if hoveredTrackId == track.id {
                                            hoveredTrackId = nil
                                        }
                                    }
                                }
                            )
                        }
                    }
                    .padding(.horizontal, 10)
                    .padding(.bottom, 16)
                }
                .scrollEdgeEffectStyle(.soft, for: .all)
                .onHover { inside in
                    if !inside {
                        withAnimation(.spring(response: 0.22, dampingFraction: 0.84)) {
                            hoveredTrackId = nil
                        }
                    }
                }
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
