import AppKit
import SwiftUI
import UniformTypeIdentifiers
import XmusicCore

/// Redesigned macOS 26 Tahoe (Apple Music-style) main detail screens:
/// - Hero artwork headers with `.backgroundExtensionEffect()` extending beneath the floating sidebar
/// - Full-bleed scroll views flowing seamlessly underneath the floating Player Island
/// - Borderless soft-glass surfaces, magnetic sliding hover capsules, search hot words & live suggestions,
///   and categorized songlist tags.
struct MainDetailContentView: View {
    @Environment(AppStateModel.self) private var app
    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    let primaryText: Color
    let secondaryText: Color
    let borderColor: Color
    @Binding var playlistFilterQuery: String
    var isSearchFieldFocused: FocusState<Bool>.Binding
    @State private var selectedSearchTipIndex: Int? = nil
    @State private var showAllSongListTagsPopover: Bool = false
    @State private var hoveredRadioCandidateId: String? = nil
    @Namespace private var radioHoverNS
    @State private var songListEntrance = EntranceGate()
    @State private var searchSongListEntrance = EntranceGate()
    @State private var searchSourceDirection: Int = 1
    @State private var songListSourceDirection: Int = 1
    @State private var leaderboardSourceDirection: Int = 1
    @State private var leaderboardTabDirection: Int = 1

    private enum SidebarPageKind: Hashable {
        case search
        case songLists
        case leaderboards
        case privateRadio
        case stats
        case playlist
    }

    private func pageKind(for selection: SidebarSelection) -> SidebarPageKind {
        switch selection {
        case .search: return .search
        case .songLists: return .songLists
        case .leaderboards: return .leaderboards
        case .privateRadio: return .privateRadio
        case .stats: return .stats
        case .favorites, .local, .downloads, .userPlaylist: return .playlist
        }
    }

    var body: some View {
        let activeSidebar = app.selectedSidebar ?? .search
        let activeKind = pageKind(for: activeSidebar)
        let backdrop = heroBackdropConfig(for: activeSidebar)
        ZStack(alignment: .top) {
            // Single persistent hero backdrop shared across every detail screen so switching
            // sidebar items cross-dissolves ambient color smoothly without flashing grey.
            LiquidGlassHeroBackdrop(
                artworkURL: backdrop.artworkURL,
                accentColor: backdrop.accentColor,
                height: backdrop.height,
                useCoverArtwork: app.settings.dynamicCoverColor
            )

            ZStack {
                Group {
                    switch activeKind {
                    case .search:
                        searchScreen
                    case .songLists:
                        songListsScreen
                    case .leaderboards:
                        leaderboardsScreen
                    case .privateRadio:
                        privateRadioScreen
                    case .stats:
                        statsScreen
                    case .playlist:
                        activePlaylistScreen(for: activeSidebar)
                    }
                }
                .id(activeKind)
                .transition(Motion.crispPageFade)
            }
            .animation(Motion.pageFade, value: activeKind)
        }
    }

    private func heroBackdropConfig(for selection: SidebarSelection) -> (artworkURL: String?, accentColor: Color, height: CGFloat) {
        let accent = app.effectiveAccentColor
        switch selection {
        case .search:
            if let detail = app.searchActiveSongListDetail {
                return (detail.info.img, accent, 320)
            }
            let art = app.searchMode == .songlist
                ? app.searchSongListResults.first?.img
                : app.searchResults.first?.img
            return (art, accent, 220)
        case .songLists:
            if let detail = app.activeSongListDetail {
                return (detail.info.img, accent, 320)
            }
            return (app.songLists.first?.img, accent, 210)
        case .leaderboards:
            return (app.leaderboardTracks.first?.img, accent, 260)
        case .privateRadio:
            let art = app.radioCandidates.first?.track.img ?? app.playback.currentTrack?.img
            return (art, accent, 310)
        case .favorites:
            let art = app.favoriteTracks.first(where: { !($0.img?.isEmpty ?? true) })?.img
            return (art, Color.red, 290)
        case .local:
            let art = app.localTracks.first(where: { !($0.img?.isEmpty ?? true) })?.img
            return (art, accent, 290)
        case .downloads:
            let art = app.downloadTracks.first(where: { !($0.img?.isEmpty ?? true) })?.img
            return (art, accent, 290)
        case .userPlaylist(let listId):
            let art = app.tracksForPlaylist(listId).first(where: { !($0.img?.isEmpty ?? true) })?.img
            return (art, accent, 290)
        case .stats:
            return (app.statsSnapshot.topTracks.first?.img, accent, 220)
        }
    }

    @ViewBuilder
    private func activePlaylistScreen(for selection: SidebarSelection) -> some View {
        let resolved: (
            title: String,
            listId: String,
            tracks: [MusicTrack],
            showImportLocalButton: Bool,
            userPlaylist: UserPlaylistInfo?,
            fallbackSymbol: String,
            fallbackTint: Color
        )? = {
            switch selection {
            case .favorites:
                return (
                    String(localized: "nav.favorites"),
                    PlaylistRepository.listIdLove,
                    app.favoriteTracks,
                    false,
                    nil,
                    "heart.fill",
                    Color.red
                )
            case .local:
                return (
                    String(localized: "nav.local"),
                    PlaylistRepository.listIdLocal,
                    app.localTracks,
                    true,
                    nil,
                    "internaldrive.fill",
                    app.effectiveAccentColor
                )
            case .downloads:
                return (
                    String(localized: "nav.downloads"),
                    PlaylistRepository.listIdDownload,
                    app.downloadTracks,
                    false,
                    nil,
                    "arrow.down.circle.fill",
                    app.effectiveAccentColor
                )
            case .userPlaylist(let listId):
                let pl = app.userPlaylists.first(where: { $0.id == listId })
                return (
                    pl?.name ?? String(localized: "nav.section.playlists"),
                    listId,
                    app.tracksForPlaylist(listId),
                    false,
                    pl,
                    "music.note.list",
                    app.effectiveAccentColor
                )
            default:
                return nil
            }
        }()

        if let cfg = resolved {
            playlistScreen(
                title: cfg.title,
                listId: cfg.listId,
                tracks: cfg.tracks,
                showImportLocalButton: cfg.showImportLocalButton,
                userPlaylist: cfg.userPlaylist,
                fallbackSymbol: cfg.fallbackSymbol,
                fallbackTint: cfg.fallbackTint
            )
        }
    }

    private func directionalBinding<T: Equatable>(
        get: @escaping () -> T,
        set: @escaping (T) -> Void,
        allCases: [T],
        direction: Binding<Int>,
        onDirectionChanged: ((Int) -> Void)? = nil
    ) -> Binding<T> {
        Binding(
            get: get,
            set: { next in
                let current = get()
                if let oldIdx = allCases.firstIndex(of: current),
                   let newIdx = allCases.firstIndex(of: next),
                   oldIdx != newIdx {
                    let dir = newIdx > oldIdx ? 1 : -1
                    direction.wrappedValue = dir
                    onDirectionChanged?(dir)
                }
                set(next)
            }
        )
    }

    // MARK: - Search Screen (All + 5 Platforms, Hot Words, History & Live Suggestions)

    @ViewBuilder
    private var searchScreen: some View {
        @Bindable var app = app
        if let detail = app.searchActiveSongListDetail {
            songListDetailView(
                detail: detail,
                isLoading: app.isLoadingSearchSongListDetail,
                onBack: { app.closeSearchSongListDetail() },
                onCollect: { app.collectSearchSongList() },
                onRefresh: { app.refreshSearchSongListDetail() }
            )
        } else {
            let showTips = app.showSearchTips && !app.searchTips.isEmpty
            ZStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 0) {
                    VStack(alignment: .leading, spacing: 14) {
                        HStack(alignment: .center, spacing: 12) {
                            Text("nav.search")
                                .font(.system(size: 28, weight: .bold))
                                .tracking(-0.4)
                                .foregroundStyle(primaryText)
                                .lineLimit(1)

                            LiquidGlassSegmentPicker(
                                options: SearchMode.allCases,
                                selection: $app.searchMode,
                                title: { $0.labelKey },
                                accentColor: app.effectiveAccentColor
                            )
                            .onChange(of: app.searchMode) { _, nextMode in
                                if app.settings.searchMode != nextMode.rawValue {
                                    app.settings.searchMode = nextMode.rawValue
                                    app.persistSettings()
                                }
                                if !app.searchKeyword.trimmingCharacters(in: .whitespaces).isEmpty {
                                    app.performSearch()
                                }
                            }

                            if app.isLoadingSearchSongListDetail {
                                ProgressView().controlSize(.small)
                            }

                            Spacer(minLength: 12)

                            LiquidGlassSegmentPicker(
                                options: SearchSourceFilter.allCases,
                                selection: directionalBinding(
                                    get: { app.searchSource },
                                    set: { app.searchSource = $0 },
                                    allCases: SearchSourceFilter.allCases,
                                    direction: $searchSourceDirection
                                ),
                                title: { $0.labelKey },
                                accentColor: app.effectiveAccentColor
                            )
                            .onChange(of: app.searchSource) { _, _ in
                                app.loadHotSearch()
                                if !app.searchKeyword.trimmingCharacters(in: .whitespaces).isEmpty {
                                    app.performSearch()
                                }
                            }
                        }

                        HStack(spacing: 10) {
                            LiquidGlassSearchField(
                                placeholder: app.searchMode == .songlist ? "search.placeholder.songlist" : "search.placeholder",
                                text: $app.searchKeyword,
                                isLoading: app.isSearching,
                                focusBinding: isSearchFieldFocused,
                                onSubmit: {
                                    if let idx = selectedSearchTipIndex,
                                       showTips,
                                       idx >= 0,
                                       idx < app.searchTips.count {
                                        app.selectSearchKeyword(app.searchTips[idx])
                                    } else {
                                        app.performSearch()
                                    }
                                    selectedSearchTipIndex = nil
                                },
                                onClear: {
                                    selectedSearchTipIndex = nil
                                    app.onSearchKeywordChanged("")
                                }
                            )
                            .onChange(of: app.searchKeyword) { _, next in
                                selectedSearchTipIndex = nil
                                app.onSearchKeywordChanged(next)
                            }
                            .onChange(of: isSearchFieldFocused.wrappedValue) { _, focused in
                                if focused {
                                    app.onSearchFieldFocused()
                                } else {
                                    Task { @MainActor in
                                        try? await Task.sleep(for: .milliseconds(160))
                                        if !isSearchFieldFocused.wrappedValue {
                                            app.dismissSearchTips()
                                        }
                                    }
                                }
                            }
                            .onKeyPress(.downArrow) {
                                guard showTips else { return .ignored }
                                if let cur = selectedSearchTipIndex {
                                    selectedSearchTipIndex = (cur + 1) % app.searchTips.count
                                } else {
                                    selectedSearchTipIndex = 0
                                }
                                return .handled
                            }
                            .onKeyPress(.upArrow) {
                                guard showTips else { return .ignored }
                                if let cur = selectedSearchTipIndex {
                                    selectedSearchTipIndex = (cur - 1 + app.searchTips.count) % app.searchTips.count
                                } else {
                                    selectedSearchTipIndex = app.searchTips.count - 1
                                }
                                return .handled
                            }
                            .onKeyPress(.escape) {
                                guard showTips else { return .ignored }
                                selectedSearchTipIndex = nil
                                app.dismissSearchTips()
                                return .handled
                            }
                            .overlay(alignment: .topLeading) {
                                if showTips {
                                    SearchTipsDropdownView(
                                        query: app.searchKeyword,
                                        tips: app.searchTips,
                                        highlightedIndex: selectedSearchTipIndex,
                                        accentColor: app.effectiveAccentColor,
                                        primaryText: primaryText,
                                        secondaryText: secondaryText,
                                        onSelect: { tip in
                                            selectedSearchTipIndex = nil
                                            isSearchFieldFocused.wrappedValue = false
                                            app.selectSearchKeyword(tip)
                                        }
                                    )
                                    .padding(.top, 46)
                                    .transition(
                                        .asymmetric(
                                            insertion: .opacity.combined(with: .scale(scale: 0.97, anchor: .top)),
                                            removal: .opacity.combined(with: .scale(scale: 0.98, anchor: .top))
                                        )
                                    )
                                }
                            }
                            .animation(Motion.pop, value: showTips)

                            Button("search.action") {
                                selectedSearchTipIndex = nil
                                app.performSearch()
                            }
                            .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor))
                            .disabled(app.searchKeyword.trimmingCharacters(in: .whitespaces).isEmpty)
                        }
                    }
                    .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                    .padding(.top, 20)
                    .padding(.bottom, 12)
                    .zIndex(20)

                    let searchPaneKey = "\(app.searchSubmittedKeyword.isEmpty ? "discover" : app.searchMode.rawValue):\(app.searchSource.rawValue)"
                    ZStack(alignment: .top) {
                        if app.searchSubmittedKeyword.isEmpty {
                            ScrollView {
                                searchDiscoverySection
                                    .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                                    .padding(.top, 6)
                                    .padding(.bottom, LiquidGlassMetrics.floatingDockScrollClearance)
                            }
                            .scrollEdgeEffectStyle(.soft, for: .all)
                            .transition(.opacity)
                        } else if app.searchMode == .songlist {
                            if app.isSearching && app.searchSongListResults.isEmpty {
                                VStack(spacing: 12) {
                                    LiquidLoadingSpinner(color: app.effectiveAccentColor, size: 22, lineWidth: 2.4)
                                }
                                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                                .padding(.top, 56)
                                .transition(.opacity)
                            } else if let err = app.searchError, app.searchSongListResults.isEmpty {
                                emptyStateView(systemImage: "magnifyingglass", message: err)
                                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                                    .transition(.opacity)
                            } else if app.searchSongListResults.isEmpty {
                                emptyStateView(systemImage: "square.grid.2x2", message: String(localized: "search.songlist.empty"))
                                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                                    .transition(.opacity)
                            } else {
                                let popsIn = searchSongListEntrance.isOpen(for: app.searchSongListResults.first?.searchUniqueKey)
                                ScrollView {
                                    VStack(spacing: 18) {
                                        LazyVGrid(
                                            columns: [GridItem(.adaptive(minimum: 164, maximum: 204), spacing: 20)],
                                            alignment: .leading,
                                            spacing: 22
                                        ) {
                                            ForEach(Array(app.searchSongListResults.enumerated()), id: \.element.searchUniqueKey) { index, item in
                                                SongListCardView(
                                                    item: item,
                                                    accentColor: app.effectiveAccentColor,
                                                    primaryText: primaryText,
                                                    secondaryText: secondaryText,
                                                    showSourceBadge: app.searchSource == .all,
                                                    onOpen: { app.openSearchSongList(item) }
                                                )
                                                .popIn(isActive: popsIn, index: index)
                                            }
                                        }

                                        if app.isLoadingMoreSearchSongLists {
                                            LiquidLoadingSpinner(color: app.effectiveAccentColor, size: 18, lineWidth: 2.0)
                                                .padding(.vertical, 8)
                                        } else if app.searchSongListHasMore {
                                            Button("action.load_more") {
                                                app.loadMoreSearchSongLists()
                                            }
                                            .buttonStyle(SoftGlassPillButtonStyle(compact: true))
                                            .padding(.vertical, 4)
                                        }
                                    }
                                    .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                                    .padding(.top, 10)
                                    .padding(.bottom, LiquidGlassMetrics.floatingDockScrollClearance)
                                }
                                .scrollEdgeEffectStyle(.soft, for: .all)
                                .transition(.opacity)
                            }
                        } else if app.isSearching && app.searchResults.isEmpty {
                            VStack(spacing: 12) {
                                LiquidLoadingSpinner(color: app.effectiveAccentColor, size: 22, lineWidth: 2.4)
                            }
                            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                            .padding(.top, 56)
                            .transition(.opacity)
                        } else if let err = app.searchError, app.searchResults.isEmpty {
                            emptyStateView(systemImage: "magnifyingglass", message: err)
                                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                                .transition(.opacity)
                        } else if app.searchResults.isEmpty {
                            emptyStateView(systemImage: "music.note", message: String(localized: "search.empty"))
                                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                                .transition(.opacity)
                        } else {
                            makeTrackTable(tracks: app.searchResults, removableListId: nil)
                                .id("\(app.searchSource.rawValue):\(app.searchSubmittedKeyword)")
                                .transition(Motion.softRise(distance: 8))
                        }
                    }
                    .animation(Motion.swap, value: searchPaneKey)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                    .zIndex(1)
                }
            }
            .onAppear {
                if app.hotSearchWords.isEmpty {
                    app.loadHotSearch()
                }
            }
        }
    }

    @ViewBuilder
    private var searchDiscoverySection: some View {
        VStack(alignment: .leading, spacing: 20) {
            if !app.searchHistory.isEmpty {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text("search.history")
                            .font(.system(size: 13.5, weight: .semibold))
                            .foregroundStyle(secondaryText)
                        Spacer()
                        HoverCapsuleIconButton(
                            systemImage: "trash",
                            fontSize: 12,
                            size: 26,
                            foreground: secondaryText,
                            hoverForeground: primaryText
                        ) {
                            app.clearSearchHistory()
                        }
                        .help(String(localized: "search.history.clear"))
                    }

                    FlowChipLayout(horizontalSpacing: 8, verticalSpacing: 8) {
                        ForEach(app.searchHistory, id: \.self) { word in
                            SearchWordChipView(
                                text: word,
                                rank: nil,
                                accentColor: app.effectiveAccentColor,
                                primaryText: primaryText,
                                onTap: {
                                    isSearchFieldFocused.wrappedValue = false
                                    app.selectSearchKeyword(word)
                                }
                            )
                        }
                    }
                }
            }

            let hotWordsKey: String = {
                if !app.hotSearchWords.isEmpty {
                    return "words:\(app.hotSearchWords.prefix(8).joined(separator: "|"))"
                }
                return app.isLoadingHotSearch ? "__loading__" : "__empty__"
            }()

            ZStack(alignment: .topLeading) {
                if !app.hotSearchWords.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        HStack(spacing: 6) {
                            Image(systemName: "flame.fill")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundStyle(app.effectiveAccentColor)
                            Text("search.hot_search")
                                .font(.system(size: 13.5, weight: .semibold))
                                .foregroundStyle(secondaryText)
                        }

                        FlowChipLayout(horizontalSpacing: 8, verticalSpacing: 8) {
                            ForEach(Array(app.hotSearchWords.prefix(18).enumerated()), id: \.offset) { idx, word in
                                SearchWordChipView(
                                    text: word,
                                    rank: idx < 3 ? idx + 1 : nil,
                                    accentColor: app.effectiveAccentColor,
                                    primaryText: primaryText,
                                    onTap: {
                                        isSearchFieldFocused.wrappedValue = false
                                        app.selectSearchKeyword(word)
                                    }
                                )
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .id(hotWordsKey)
                    .transition(Motion.slideSwap(direction: searchSourceDirection, distance: 20))
                } else if app.isLoadingHotSearch {
                    HStack(spacing: 8) {
                        LiquidLoadingSpinner(color: secondaryText, size: 14, lineWidth: 1.8)
                        Text("search.hot_search")
                            .font(.system(size: 12.5))
                            .foregroundStyle(secondaryText)
                    }
                    .padding(.top, 8)
                    .id(hotWordsKey)
                    .transition(.opacity)
                } else {
                    emptyStateView(systemImage: "music.note", message: String(localized: "search.hint"))
                        .id(hotWordsKey)
                        .transition(.opacity)
                }
            }
            .clipped()
            .animation(Motion.swap, value: hotWordsKey)
        }
        .padding(.top, 4)
    }

    // MARK: - SongLists Square & Apple Music Hero Detail

    @ViewBuilder
    private func songListDetailView(
        detail: SongListDetailResult,
        isLoading: Bool,
        onBack: @escaping () -> Void,
        onCollect: @escaping () -> Void,
        onRefresh: @escaping () -> Void
    ) -> some View {
        ZStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 0) {
                VStack(alignment: .leading, spacing: 16) {
                    Button {
                        onBack()
                    } label: {
                        Label("action.back", systemImage: "chevron.left")
                            .font(.system(size: 12.5, weight: .medium))
                    }
                    .buttonStyle(SoftGlassPillButtonStyle(compact: true))

                    HStack(alignment: .bottom, spacing: 22) {
                        CachedAsyncImage(urlString: detail.info.img, maxPixelSize: 360) {
                            heroArtworkPlaceholder(symbol: "square.grid.2x2.fill", tint: app.effectiveAccentColor)
                        }
                        .frame(width: 148, height: 148)
                        .clipShape(RoundedRectangle(cornerRadius: LiquidGlassMetrics.heroCornerRadius, style: .continuous))
                        .shadow(color: .black.opacity(0.24), radius: 20, y: 10)

                        VStack(alignment: .leading, spacing: 7) {
                            Text(detail.source.uppercased())
                                .font(.system(size: 10.5, weight: .semibold))
                                .foregroundStyle(app.effectiveAccentColor)
                                .padding(.horizontal, 9)
                                .padding(.vertical, 3)
                                .background(app.effectiveAccentColor.opacity(0.14), in: Capsule())

                            Text(detail.info.name)
                                .font(.system(size: 25, weight: .bold))
                                .tracking(-0.3)
                                .foregroundStyle(primaryText)
                                .lineLimit(2)

                            if !detail.info.author.isEmpty || !(detail.info.playCount ?? "").isEmpty {
                                HStack(spacing: 8) {
                                    if !detail.info.author.isEmpty {
                                        Text(detail.info.author)
                                            .fontWeight(.medium)
                                    }
                                    if let playCount = detail.info.playCount, !playCount.isEmpty {
                                        Text(detail.info.author.isEmpty ? playCount : "· \(playCount)")
                                            .monospacedDigit()
                                    }
                                }
                                .font(.system(size: 13))
                                .foregroundStyle(secondaryText)
                            }

                            if let desc = detail.info.desc?.trimmingCharacters(in: .whitespacesAndNewlines),
                               !desc.isEmpty {
                                Text(desc)
                                    .font(.system(size: 12.5))
                                    .foregroundStyle(secondaryText.opacity(0.88))
                                    .lineLimit(2)
                            }

                            HStack(spacing: 10) {
                                Button {
                                    if let first = detail.list.first {
                                        app.playTrack(first, fromList: detail.list)
                                    }
                                } label: {
                                    Label("action.play_all", systemImage: "play.fill")
                                        .font(.system(size: 13, weight: .semibold))
                                }
                                .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor))
                                .disabled(detail.list.isEmpty)

                                Button {
                                    onCollect()
                                } label: {
                                    Label("songlists.collect", systemImage: "plus.square.on.square")
                                        .font(.system(size: 13, weight: .medium))
                                }
                                .buttonStyle(SoftGlassPillButtonStyle())
                                .disabled(detail.list.isEmpty)

                                LiquidGlassCircleButton(
                                    systemImage: "arrow.clockwise",
                                    fontSize: 13,
                                    size: 34
                                ) {
                                    onRefresh()
                                }
                                .help(String(localized: "action.refresh"))
                                .disabled(isLoading)
                            }
                            .padding(.top, 4)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                .padding(.top, 16)
                .padding(.bottom, 12)

                makeTrackTable(tracks: detail.list, removableListId: nil)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            }
        }
    }

    @ViewBuilder
    private var songListsScreen: some View {
        @Bindable var app = app
        if let detail = app.activeSongListDetail {
            songListDetailView(
                detail: detail,
                isLoading: app.isLoadingSongListDetail,
                onBack: { app.closeSongListDetail() },
                onCollect: { app.collectActiveSongList() },
                onRefresh: { app.refreshActiveSongListDetail() }
            )
        } else {
            ZStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 0) {
                    VStack(alignment: .leading, spacing: 14) {
                        HStack(spacing: 12) {
                            Text("nav.song_lists")
                                .font(.system(size: 28, weight: .bold))
                                .tracking(-0.4)
                                .foregroundStyle(primaryText)

                            if app.isLoadingSongLists || app.isLoadingSongListDetail {
                                ProgressView().controlSize(.small)
                            }

                            Spacer(minLength: 12)

                            LiquidGlassSegmentPicker(
                                options: PlatformSource.allCases,
                                selection: directionalBinding(
                                    get: { app.songListSource },
                                    set: { app.songListSource = $0 },
                                    allCases: PlatformSource.allCases,
                                    direction: $songListSourceDirection
                                ),
                                title: { $0.labelKey },
                                accentColor: app.effectiveAccentColor
                            )
                            .onChange(of: app.songListSource) { _, _ in
                                app.loadSongLists(force: false, closeDetail: true)
                            }

                            LiquidGlassCircleButton(systemImage: "arrow.clockwise", fontSize: 12.5, size: 32) {
                                app.loadSongLists(force: true)
                            }
                            .disabled(app.isLoadingSongLists)
                            .help(String(localized: "action.refresh"))
                        }

                        if !app.songListHotTags.isEmpty || !app.songListTagGroups.isEmpty || app.isLoadingSongListTags {
                            SongListTagBarView(
                                hotTags: app.songListHotTags,
                                tagGroups: app.songListTagGroups,
                                selectedTagId: app.selectedSongListTagId,
                                sourceKey: app.songListSource.rawValue,
                                slideDirection: songListSourceDirection,
                                isLoading: app.isLoadingSongListTags,
                                accentColor: app.effectiveAccentColor,
                                primaryText: primaryText,
                                secondaryText: secondaryText,
                                showAllPopover: $showAllSongListTagsPopover,
                                onSelectTag: { tagId in
                                    app.selectSongListTag(tagId)
                                }
                            )
                        }
                    }
                    .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                    .padding(.top, 20)
                    .padding(.bottom, 10)

                    if let err = app.songListError, app.songLists.isEmpty {
                        VStack(spacing: 12) {
                            emptyStateView(systemImage: "square.grid.2x2", message: err)
                            Button("action.retry") { app.loadSongLists(force: true) }
                                .buttonStyle(SoftGlassPillButtonStyle(compact: true))
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                    } else {
                        let entranceKey: String? = app.songLists.first.map {
                            "\(app.songListLoadedContext)|\($0.id)"
                        }
                        let popsIn = songListEntrance.isOpen(for: entranceKey)
                        ScrollView {
                            LazyVGrid(
                                columns: [GridItem(.adaptive(minimum: 164, maximum: 204), spacing: 20)],
                                alignment: .leading,
                                spacing: 22
                            ) {
                                ForEach(Array(app.songLists.enumerated()), id: \.element.id) { index, item in
                                    SongListCardView(
                                        item: item,
                                        accentColor: app.effectiveAccentColor,
                                        primaryText: primaryText,
                                        secondaryText: secondaryText,
                                        onOpen: { app.openSongList(item) }
                                    )
                                    .popIn(isActive: popsIn, index: index)
                                }
                            }
                            .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                            .padding(.top, 10)
                            .padding(.bottom, LiquidGlassMetrics.floatingDockScrollClearance)
                        }
                        .id(app.songListLoadedContext)
                        .scrollEdgeEffectStyle(.soft, for: .all)
                    }
                }
            }
        }
    }

    // MARK: - Leaderboards Screen

    private var leaderboardsScreen: some View {
        @Bindable var app = app
        let activeBoard = app.leaderboards.first(where: { $0.id == app.selectedLeaderboardId })
        return ZStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 0) {
                VStack(alignment: .leading, spacing: 14) {
                    HStack(spacing: 12) {
                        Text("nav.leaderboards")
                            .font(.system(size: 28, weight: .bold))
                            .tracking(-0.4)
                            .foregroundStyle(primaryText)

                        if app.isLoadingLeaderboards || app.isLoadingLeaderboardTracks {
                            ProgressView().controlSize(.small)
                        }

                        Spacer(minLength: 12)

                        LiquidGlassSegmentPicker(
                            options: PlatformSource.allCases,
                            selection: directionalBinding(
                                get: { app.leaderboardSource },
                                set: { app.leaderboardSource = $0 },
                                allCases: PlatformSource.allCases,
                                direction: $leaderboardSourceDirection,
                                onDirectionChanged: { dir in
                                    leaderboardTabDirection = dir
                                }
                            ),
                            title: { $0.labelKey },
                            accentColor: app.effectiveAccentColor
                        )
                        .onChange(of: app.leaderboardSource) { _, _ in
                            app.loadLeaderboards(force: false)
                        }

                        LiquidGlassCircleButton(systemImage: "arrow.clockwise", fontSize: 12.5, size: 32) {
                            app.refreshActiveLeaderboard()
                        }
                        .disabled(app.isLoadingLeaderboardTracks)
                        .help(String(localized: "action.refresh"))
                    }

                    if !app.leaderboards.isEmpty {
                        LeaderboardTabBarView(
                            leaderboards: app.leaderboards,
                            selectedId: app.selectedLeaderboardId,
                            sourceKey: app.leaderboardSource.rawValue,
                            slideDirection: leaderboardSourceDirection,
                            accentColor: app.effectiveAccentColor,
                            primaryText: primaryText,
                            onSelect: { board in
                                if let curId = app.selectedLeaderboardId,
                                   let oldIdx = app.leaderboards.firstIndex(where: { $0.id == curId }),
                                   let newIdx = app.leaderboards.firstIndex(where: { $0.id == board.id }),
                                   oldIdx != newIdx {
                                    leaderboardTabDirection = newIdx > oldIdx ? 1 : -1
                                }
                                app.selectLeaderboard(board)
                            }
                        )
                    }

                    if let board = activeBoard, !app.leaderboardTracks.isEmpty {
                        ZStack(alignment: .leading) {
                            HStack(alignment: .center, spacing: 16) {
                                CachedAsyncImage(urlString: app.leaderboardTracks.first?.img, maxPixelSize: 220) {
                                    heroArtworkPlaceholder(symbol: "chart.bar.fill", tint: app.effectiveAccentColor)
                                }
                                .frame(width: 84, height: 84)
                                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                                .shadow(color: .black.opacity(0.20), radius: 14, y: 6)

                                VStack(alignment: .leading, spacing: 5) {
                                    Text(board.name)
                                        .font(.system(size: 21, weight: .bold))
                                        .tracking(-0.3)
                                        .foregroundStyle(primaryText)
                                        .lineLimit(1)

                                    Text(board.source.uppercased())
                                        .font(.system(size: 12.5, weight: .medium))
                                        .foregroundStyle(secondaryText)

                                    Button {
                                        if let first = app.leaderboardTracks.first {
                                            app.playTrack(first, fromList: app.leaderboardTracks)
                                        }
                                    } label: {
                                        Label("action.play_all", systemImage: "play.fill")
                                            .font(.system(size: 12.5, weight: .semibold))
                                    }
                                    .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor, compact: true))
                                    .padding(.top, 2)
                                }
                                Spacer()
                            }
                            .id(board.id)
                            .transition(Motion.gentleSlideSwap(direction: leaderboardTabDirection, distance: 10))
                        }
                        .clipped()
                        .animation(Motion.gentleSwap, value: board.id)
                        .padding(.top, 2)
                    }
                }
                .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                .padding(.top, 20)
                .padding(.bottom, 12)

                let boardContentKey = app.selectedLeaderboardId ?? app.leaderboardSource.rawValue
                ZStack(alignment: .top) {
                    if let err = app.leaderboardError, app.leaderboardTracks.isEmpty {
                        VStack(spacing: 12) {
                            emptyStateView(systemImage: "chart.bar", message: err)
                            Button("action.retry") { app.loadLeaderboards(force: true) }
                                .buttonStyle(SoftGlassPillButtonStyle(compact: true))
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                        .transition(.opacity)
                    } else if app.leaderboardTracks.isEmpty && !app.isLoadingLeaderboardTracks && !app.isLoadingLeaderboards {
                        emptyStateView(systemImage: "chart.bar", message: String(localized: "leaderboards.empty"))
                            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                            .transition(.opacity)
                    } else {
                        makeTrackTable(tracks: app.leaderboardTracks, removableListId: nil)
                            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                            .id(boardContentKey)
                            .transition(Motion.softRise(distance: 5))
                    }
                }
                .animation(Motion.gentleSwap, value: boardContentKey)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            }
        }
    }

    // MARK: - Private Radio Screen (Apple Music Station Style)

    private var privateRadioScreen: some View {
        let heroCover = app.radioCandidates.first?.track.img ?? app.playback.currentTrack?.img
        return ZStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 0) {
                // Fixed Station Hero Header
                HStack(alignment: .bottom, spacing: 22) {
                    ZStack {
                        if let heroCover, !heroCover.isEmpty {
                            CachedAsyncImage(urlString: heroCover, maxPixelSize: 360) {
                                heroArtworkPlaceholder(symbol: "dot.radiowaves.left.and.right", tint: app.effectiveAccentColor)
                            }
                        } else {
                            heroArtworkPlaceholder(symbol: "dot.radiowaves.left.and.right", tint: app.effectiveAccentColor)
                        }
                    }
                    .frame(width: 144, height: 144)
                    .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                    .shadow(color: app.effectiveAccentColor.opacity(0.28), radius: 20, y: 10)

                    VStack(alignment: .leading, spacing: 8) {
                        Text("nav.private_radio")
                            .font(.system(size: 28, weight: .bold))
                            .tracking(-0.4)
                            .foregroundStyle(primaryText)

                        Text("radio.subtitle")
                            .font(.system(size: 13.5))
                            .foregroundStyle(secondaryText)
                            .lineLimit(2)

                        HStack(spacing: 10) {
                            Button {
                                app.startPrivateRadio(autoPlay: true)
                            } label: {
                                HStack(spacing: 6) {
                                    if app.isLoadingRadio {
                                        LiquidLoadingSpinner(color: .white, size: 13, lineWidth: 1.8)
                                    } else {
                                        Image(systemName: app.radioCandidates.isEmpty ? "play.fill" : "arrow.clockwise")
                                    }
                                    Text(app.radioCandidates.isEmpty ? "radio.start" : "radio.refresh")
                                        .font(.system(size: 13, weight: .semibold))
                                }
                            }
                            .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor))
                            .disabled(app.isLoadingRadio)
                        }
                        .padding(.top, 4)
                    }
                    Spacer()
                }
                .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                .padding(.top, 20)
                .padding(.bottom, 16)

                ScrollView {
                    VStack(alignment: .leading, spacing: 22) {
                        // Genre Seeds
                        VStack(alignment: .leading, spacing: 10) {
                            Text("radio.genres.title")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(primaryText)

                            LazyVGrid(columns: [GridItem(.adaptive(minimum: 88, maximum: 132), spacing: 8)], spacing: 8) {
                                ForEach(RadioGenreCatalog.all) { genre in
                                    let selected = app.tasteSummary.seedGenreIds.contains(genre.id)
                                    Button {
                                        app.toggleRadioSeedGenre(genre.id)
                                    } label: {
                                        Text(radioGenreLabel(genre.id))
                                            .font(.system(size: 12.5, weight: selected ? .semibold : .medium))
                                            .foregroundStyle(selected ? app.effectiveAccentColor : primaryText)
                                            .lineLimit(1)
                                            .frame(maxWidth: .infinity)
                                            .padding(.vertical, 7)
                                            .softGlass(
                                                .control,
                                                in: Capsule(style: .continuous),
                                                tint: selected ? app.effectiveAccentColor.opacity(0.20) : nil
                                            )
                                            .contentShape(Capsule())
                                            .animation(Motion.fade, value: selected)
                                    }
                                    .buttonStyle(BouncyButtonStyle(pressedScale: 0.90))
                                }
                            }
                        }

                        if !app.tasteSummary.topArtists.isEmpty {
                            VStack(alignment: .leading, spacing: 10) {
                                Text("radio.taste.artists")
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundStyle(primaryText)

                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 8) {
                                        ForEach(app.tasteSummary.topArtists.prefix(10)) { artist in
                                            Text(artist.displayName)
                                                .font(.system(size: 12, weight: .medium))
                                                .foregroundStyle(primaryText)
                                                .padding(.horizontal, 12)
                                                .padding(.vertical, 6)
                                                .softGlass(.control, in: Capsule(style: .continuous))
                                        }
                                    }
                                    .padding(.vertical, 2)
                                    .wheelHorizontalScroll(
                                        isEnabled: !hoverOcclusion.isBackgroundOccluded,
                                        passThroughAtEdges: true,
                                        discreteOnly: true
                                    )
                                }
                            }
                        }

                        if app.radioCandidates.isEmpty {
                            emptyStateView(
                                systemImage: "dot.radiowaves.left.and.right",
                                message: String(localized: "radio.empty_hint")
                            )
                        } else {
                            let activeRadioHoverId: String? = hoverOcclusion.isBackgroundOccluded ? nil : hoveredRadioCandidateId
                            VStack(spacing: 4) {
                                ForEach(app.radioCandidates) { candidate in
                                    RadioCandidateRowView(
                                        candidate: candidate,
                                        reasonText: radioReasonText(candidate.reason),
                                        isCurrent: app.playback.currentTrack?.id == candidate.track.id,
                                        isPlaying: app.playback.isPlaying && app.playback.currentTrack?.id == candidate.track.id,
                                        isLiked: app.playback.likedIds.contains(candidate.track.id),
                                        isHovered: activeRadioHoverId == candidate.id,
                                        hoverNamespace: radioHoverNS,
                                        accentColor: app.effectiveAccentColor,
                                        primaryText: primaryText,
                                        secondaryText: secondaryText,
                                        onPlay: { app.playTrack(candidate.track, fromList: app.radioCandidates.map(\.track)) },
                                        onToggleLike: { app.toggleFavorite(candidate.track) },
                                        onDislike: { app.dislikeRadioTrack(candidate) },
                                        onHoverChanged: { inside in
                                            withAnimation(Motion.row) {
                                                if inside {
                                                    hoveredRadioCandidateId = candidate.id
                                                } else if hoveredRadioCandidateId == candidate.id {
                                                    hoveredRadioCandidateId = nil
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                            .onHover { inside in
                                if !inside {
                                    withAnimation(Motion.row) {
                                        hoveredRadioCandidateId = nil
                                    }
                                }
                            }
                        }
                    }
                    .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                    .padding(.top, 6)
                    .padding(.bottom, LiquidGlassMetrics.floatingDockScrollClearance)
                }
                .scrollEdgeEffectStyle(.soft, for: .all)
            }
        }
        .onAppear {
            app.refreshRadioTasteSummary()
        }
    }

    // MARK: - Library Playlist Screen (Favorites / Local / Downloads / User Playlist)

    private func playlistScreen(
        title: String,
        listId: String,
        tracks: [MusicTrack],
        showImportLocalButton: Bool,
        userPlaylist: UserPlaylistInfo? = nil,
        fallbackSymbol: String,
        fallbackTint: Color
    ) -> some View {
        let q = playlistFilterQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let filtered = q.isEmpty ? tracks : tracks.filter {
            $0.name.lowercased().contains(q)
                || $0.singer.lowercased().contains(q)
                || $0.albumName.lowercased().contains(q)
        }
        let heroArtwork = tracks.first(where: { !($0.img?.isEmpty ?? true) })?.img
        let switchDir = app.sidebarSwitchDirection

        return ZStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 0) {
                VStack(alignment: .leading, spacing: 16) {
                    // Fixed Apple Music Playlist Hero Header (Plan A)
                    HStack(alignment: .bottom, spacing: 22) {
                        ZStack {
                            Group {
                                if let heroArtwork {
                                    CachedAsyncImage(urlString: heroArtwork, maxPixelSize: 340) {
                                        heroArtworkPlaceholder(symbol: fallbackSymbol, tint: fallbackTint)
                                    }
                                } else {
                                    heroArtworkPlaceholder(symbol: fallbackSymbol, tint: fallbackTint)
                                }
                            }
                            .id(listId)
                            .transition(Motion.gentleCoverSwap)
                        }
                        .frame(width: 148, height: 148)
                        .clipShape(RoundedRectangle(cornerRadius: LiquidGlassMetrics.heroCornerRadius, style: .continuous))
                        .shadow(color: .black.opacity(0.22), radius: 18, y: 8)
                        .animation(Motion.gentleSwap, value: listId)

                        ZStack(alignment: .leading) {
                            VStack(alignment: .leading, spacing: 7) {
                                if let src = userPlaylist?.source, !src.isEmpty {
                                    Text(src.uppercased())
                                        .font(.system(size: 10.5, weight: .semibold))
                                        .foregroundStyle(app.effectiveAccentColor)
                                        .padding(.horizontal, 9)
                                        .padding(.vertical, 3)
                                        .background(app.effectiveAccentColor.opacity(0.14), in: Capsule())
                                }

                                Text(title)
                                    .font(.system(size: 27, weight: .bold))
                                    .tracking(-0.4)
                                    .foregroundStyle(primaryText)
                                    .lineLimit(2)

                                HStack(spacing: 10) {
                                    if !filtered.isEmpty {
                                        Button {
                                            if let first = filtered.first {
                                                app.playTrack(first, fromList: filtered)
                                            }
                                        } label: {
                                            Label("action.play_all", systemImage: "play.fill")
                                                .font(.system(size: 13, weight: .semibold))
                                        }
                                        .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor))
                                    }

                                    if showImportLocalButton {
                                        Button {
                                            chooseLocalAudioFiles()
                                        } label: {
                                            Label("local.import_files", systemImage: "folder.badge.plus")
                                                .font(.system(size: 12.5, weight: .medium))
                                        }
                                        .buttonStyle(SoftGlassPillButtonStyle())

                                        Button {
                                            app.refreshLocalTracks()
                                        } label: {
                                            if app.isRefreshingLocalTracks {
                                                LiquidLoadingSpinner(color: .primary, size: 13, lineWidth: 1.8)
                                            } else {
                                                Label("local.refresh", systemImage: "arrow.clockwise")
                                                    .font(.system(size: 12.5, weight: .medium))
                                            }
                                        }
                                        .buttonStyle(SoftGlassPillButtonStyle())
                                        .disabled(app.isRefreshingLocalTracks)
                                    }

                                    if let pl = userPlaylist, app.canRefreshUserPlaylist(pl) {
                                        let isRefreshing = (app.refreshingPlaylistId == pl.id || app.autoRefreshingPlaylistId == pl.id)
                                        let hasPending = app.pendingAutoRefreshPlaylistIds.contains(pl.id)
                                        Button {
                                            app.refreshUserPlaylist(pl)
                                        } label: {
                                            HStack(spacing: 6) {
                                                if isRefreshing {
                                                    LiquidLoadingSpinner(color: .primary, size: 13, lineWidth: 1.8)
                                                } else {
                                                    Image(systemName: "arrow.clockwise")
                                                }
                                                Text("playlist.menu.refresh")
                                                    .font(.system(size: 12.5, weight: .medium))
                                                if hasPending && !isRefreshing {
                                                    Circle()
                                                        .fill(app.effectiveAccentColor)
                                                        .frame(width: 6, height: 6)
                                                }
                                            }
                                        }
                                        .buttonStyle(SoftGlassPillButtonStyle())
                                        .help(hasPending ? String(localized: "playlist.refresh.update_available") : "")
                                        .disabled(app.refreshingPlaylistId != nil || app.autoRefreshingPlaylistId != nil)
                                    }
                                }
                                .padding(.top, 4)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .id(listId)
                            .transition(Motion.gentleVerticalSwap(direction: switchDir, distance: 12))
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .clipped()
                        .animation(Motion.gentleSwap, value: listId)
                    }

                    if !tracks.isEmpty {
                        LiquidGlassSearchField(
                            placeholder: "playlist.filter.placeholder",
                            text: $playlistFilterQuery,
                            compact: true
                        )
                        .frame(maxWidth: 340)
                    }
                }
                .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                .padding(.top, 20)
                .padding(.bottom, 12)

                Group {
                    if filtered.isEmpty {
                        emptyStateView(
                            systemImage: showImportLocalButton ? "tray.and.arrow.down" : "music.note.list",
                            message: String(localized: showImportLocalButton ? "local.drop_hint" : "inspector.empty")
                        )
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                        .transition(.opacity)
                    } else {
                        makeTrackTable(tracks: filtered, removableListId: listId, scrollResetKey: listId)
                            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                            .transition(.opacity)
                    }
                }
                .animation(Motion.pageFade, value: filtered.isEmpty)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            }
        }
    }

    // MARK: - Listening Stats Screen (Android ListeningStatsSheet Parity)

    private var statsScreen: some View {
        ListeningStatsScreenView(
            primaryText: primaryText,
            secondaryText: secondaryText
        )
    }

    // MARK: - Helpers

    private func heroArtworkPlaceholder(symbol: String, tint: Color) -> some View {
        LinearGradient(
            colors: [tint.opacity(0.65), tint.opacity(0.28)],
            startPoint: .topLeading,
            endPoint: .bottomTrailing
        )
        .overlay(
            Image(systemName: symbol)
                .font(.system(size: 48, weight: .semibold))
                .foregroundStyle(.white.opacity(0.92))
        )
    }

    private func emptyStateView(systemImage: String, message: String) -> some View {
        VStack(spacing: 12) {
            Image(systemName: systemImage)
                .font(.system(size: 26, weight: .light))
                .foregroundStyle(secondaryText)
                .frame(width: 60, height: 60)
                .softGlass(.control, in: Circle())

            Text(message)
                .font(.system(size: 13.5))
                .foregroundStyle(secondaryText)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 56)
    }

    private func statMetricCard(title: LocalizedStringKey, value: String, symbol: String) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Image(systemName: symbol)
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(app.effectiveAccentColor)
                Text(title)
                    .font(.system(size: 11.5, weight: .medium))
                    .foregroundStyle(secondaryText)
            }
            Text(value)
                .font(.system(size: 24, weight: .bold))
                .monospacedDigit()
                .foregroundStyle(primaryText)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .softGlass(.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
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

    private func makeTrackTable(
        tracks: [MusicTrack],
        removableListId: String?,
        scrollResetKey: String? = nil
    ) -> some View {
        TrackListTableView(
            tracks: tracks,
            scrollResetKey: scrollResetKey,
            currentTrackId: app.playback.currentTrack?.id,
            isPlaying: app.playback.isPlaying,
            likedIds: app.playback.likedIds,
            userPlaylists: app.userPlaylists,
            accentColor: app.effectiveAccentColor,
            primaryText: primaryText,
            secondaryText: secondaryText,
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
}

// MARK: - Apple Music Style Grid Card

private extension SongListItem {
    var searchUniqueKey: String {
        "\(source)|\(id)"
    }
}

private struct SongListCardView: View {
    let item: SongListItem
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    var showSourceBadge: Bool = false
    let onOpen: () -> Void
    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @State private var isHovered = false

    var body: some View {
        let effectiveHovered = isHovered && !hoverOcclusion.isBackgroundOccluded
        Button(action: onOpen) {
            VStack(alignment: .leading, spacing: 9) {
                // Strictly locked 1:1 square container so covers across the row have identical pixel size
                Color.clear
                    .aspectRatio(1, contentMode: .fit)
                    .overlay {
                        CachedAsyncImage(urlString: item.img, maxPixelSize: 380) {
                            RoundedRectangle(cornerRadius: LiquidGlassMetrics.cardCornerRadius, style: .continuous)
                                .fill(accentColor.opacity(0.14))
                                .overlay(
                                    Image(systemName: "music.note.list")
                                        .font(.system(size: 28, weight: .light))
                                        .foregroundStyle(accentColor.opacity(0.75))
                                )
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                    .clipShape(RoundedRectangle(cornerRadius: LiquidGlassMetrics.cardCornerRadius, style: .continuous))
                    .overlay(alignment: .topLeading) {
                        if showSourceBadge, let filter = SearchSourceFilter(rawValue: item.source) {
                            Text(filter.labelKey)
                                .font(.system(size: 10, weight: .semibold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 7.5)
                                .padding(.vertical, 3)
                                .background(Color.black.opacity(0.46), in: Capsule())
                                .padding(8)
                        }
                    }
                    .overlay(alignment: .topTrailing) {
                        if let playCount = item.playCount, !playCount.isEmpty {
                            Text(playCount)
                                .font(.system(size: 10.5, weight: .semibold))
                                .monospacedDigit()
                                .foregroundStyle(.white)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3.5)
                                .background(Color.black.opacity(0.46), in: Capsule())
                                .padding(8)
                        }
                    }
                    .overlay(alignment: .bottomTrailing) {
                        Image(systemName: "play.fill")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(.white)
                            .offset(x: 1)
                            .frame(width: 34, height: 34)
                            .background(Color.black.opacity(0.48), in: Circle())
                            .padding(10)
                            .opacity(effectiveHovered ? 1 : 0)
                            .scaleEffect(effectiveHovered ? 1 : Motion.scale(0.6))
                    }
                    .shadow(
                        color: .black.opacity(effectiveHovered ? 0.24 : 0.12),
                        radius: effectiveHovered ? 18 : 10,
                        y: effectiveHovered ? 8 : 4
                    )
                    .scaleEffect(effectiveHovered ? Motion.scale(1.04) : 1.0)
                    .animation(Motion.hover, value: effectiveHovered)

                VStack(alignment: .leading, spacing: 3) {
                    HoverMarqueeText(
                        text: item.name,
                        font: .system(size: 13, weight: .semibold),
                        color: primaryText,
                        isHovered: effectiveHovered
                    )

                    Text(item.author.isEmpty ? " " : item.author)
                        .font(.system(size: 11.5))
                        .foregroundStyle(secondaryText)
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(BouncyButtonStyle(pressedScale: 0.94))
        .onHover { isHovered = $0 }
    }
}

// MARK: - Inline Responsive Track Table (Apple Music Tahoe Rhythm)

private enum TrackTableLayoutBucket: Equatable {
    case regular
    case narrow

    /// Keep regular columns stable across normal sidebar expand/collapse widths (680pt..1400pt+)
    /// so toggling the sidebar never triggers a mid-animation structural layout snap.
    init(width: CGFloat) {
        self = width < 540 ? .narrow : .regular
    }

    var showAlbum: Bool { self == .regular }
    var artistWidth: CGFloat { self == .regular ? 148 : 112 }
    var albumWidth: CGFloat { 148 }
}

private struct TrackListTableView: View {
    let tracks: [MusicTrack]
    var scrollResetKey: String? = nil
    let currentTrackId: String?
    let isPlaying: Bool
    let likedIds: Set<String>
    let userPlaylists: [UserPlaylistInfo]
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onPlay: (MusicTrack) -> Void
    let onEnqueueNext: (MusicTrack) -> Void
    let onToggleLike: (MusicTrack) -> Void
    let onAddToPlaylist: (MusicTrack, String) -> Void
    let onSwitchSource: (MusicTrack) -> Void
    let onRemoveFromList: ((MusicTrack) -> Void)?

    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @State private var layoutBucket: TrackTableLayoutBucket = .regular
    @State private var hoveredTrackId: String? = nil
    @Namespace private var trackHoverNS

    var body: some View {
        let showAlbum = layoutBucket.showAlbum
        let artistWidth = layoutBucket.artistWidth
        let albumWidth = layoutBucket.albumWidth
        let activeHoverId: String? = hoverOcclusion.isBackgroundOccluded ? nil : hoveredTrackId

        VStack(spacing: 0) {
            // Fixed pinned column header
            VStack(spacing: 0) {
                HStack(spacing: 12) {
                    Text("#")
                        .frame(width: 66, alignment: .leading)
                    Text("table.col.title")
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Text("table.col.artist")
                        .frame(width: artistWidth, alignment: .leading)
                    if showAlbum {
                        Text("table.col.album")
                            .frame(width: albumWidth, alignment: .leading)
                    }
                    Text("table.col.duration")
                        .frame(width: 58, alignment: .trailing)
                }
                .font(.system(size: 11, weight: .semibold))
                .lineLimit(1)
                .foregroundStyle(secondaryText.opacity(0.82))
                .padding(.horizontal, 12)
                .padding(.vertical, 8)

                Divider()
                    .opacity(0.6)
            }
            .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)

            let rows = ScrollView {
                LazyVStack(spacing: 2) {
                    ForEach(Array(tracks.enumerated()), id: \.element.id) { index, track in
                        let isCur = track.id == currentTrackId
                        TrackRowView(
                            index: index + 1,
                            track: track,
                            isCurrent: isCur,
                            isPlaying: isCur && isPlaying,
                            isLiked: likedIds.contains(track.id),
                            isHovered: activeHoverId == track.id,
                            hoverNamespace: trackHoverNS,
                            artistWidth: artistWidth,
                            albumWidth: albumWidth,
                            showAlbum: showAlbum,
                            accentColor: accentColor,
                            primaryText: primaryText,
                            secondaryText: secondaryText,
                            onPlay: { onPlay(track) },
                            onEnqueueNext: { onEnqueueNext(track) },
                            onToggleLike: { onToggleLike(track) },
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
                .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                .padding(.top, 6)
                .padding(.bottom, LiquidGlassMetrics.floatingDockScrollClearance)
            }
            .scrollEdgeEffectStyle(.soft, for: .all)
            .onHover { inside in
                if !inside {
                    withAnimation(Motion.row) {
                        hoveredTrackId = nil
                    }
                }
            }

            if let scrollResetKey {
                // Drop the old scroll view immediately so a quick return can't restore its offset.
                ZStack(alignment: .top) {
                    rows
                        .id(scrollResetKey)
                        .transition(.asymmetric(insertion: .opacity, removal: .identity))
                }
                .clipped()
                .animation(Motion.pageFade, value: scrollResetKey)
                .onChange(of: scrollResetKey) { hoveredTrackId = nil }
            } else {
                rows
            }
        }
        .onGeometryChange(for: TrackTableLayoutBucket.self) { proxy in
            TrackTableLayoutBucket(width: proxy.size.width - LiquidGlassMetrics.pageHorizontalPadding * 2)
        } action: { newBucket in
            if newBucket != layoutBucket {
                layoutBucket = newBucket
            }
        }
    }
}

private struct TrackRowView: View {
    let index: Int
    let track: MusicTrack
    let isCurrent: Bool
    let isPlaying: Bool
    let isLiked: Bool
    let isHovered: Bool
    let hoverNamespace: Namespace.ID
    let artistWidth: CGFloat
    let albumWidth: CGFloat
    let showAlbum: Bool
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onPlay: () -> Void
    let onEnqueueNext: () -> Void
    let onToggleLike: () -> Void
    let onHoverChanged: (Bool) -> Void

    var body: some View {
        HStack(spacing: 12) {
            HStack(spacing: 10) {
                Group {
                    if isCurrent {
                        LiquidGlassPlayingBars(isPlaying: isPlaying, tint: accentColor)
                    } else {
                        Text("\(index)")
                            .font(.system(size: 11.5))
                            .monospacedDigit()
                            .foregroundStyle(secondaryText)
                    }
                }
                .frame(width: 20, alignment: .trailing)

                Button(action: onPlay) {
                    ZStack {
                        CachedAsyncImage(urlString: track.img, maxPixelSize: 88) {
                            RoundedRectangle(cornerRadius: 8, style: .continuous)
                                .fill(accentColor.opacity(0.14))
                                .overlay(
                                    Image(systemName: "music.note")
                                        .font(.system(size: 12))
                                        .foregroundStyle(accentColor.opacity(0.8))
                                )
                        }
                        if isHovered || isCurrent {
                            RoundedRectangle(cornerRadius: 8, style: .continuous)
                                .fill(Color.black.opacity(0.36))
                            Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                                .font(.system(size: 11.5, weight: .semibold))
                                .foregroundStyle(.white)
                        }
                    }
                    .frame(width: 36, height: 36)
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                }
                .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
            }
            .frame(width: 66, alignment: .leading)

            HStack(spacing: 6) {
                Text(track.name)
                    .font(.system(size: 13.5, weight: isCurrent ? .semibold : .medium))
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
                .font(.system(size: 12.5))
                .foregroundStyle(secondaryText)
                .lineLimit(1)
                .truncationMode(.tail)
                .frame(width: artistWidth, alignment: .leading)

            if showAlbum {
                Text(track.albumName)
                    .font(.system(size: 12.5))
                    .foregroundStyle(secondaryText)
                    .lineLimit(1)
                    .truncationMode(.tail)
                    .frame(width: albumWidth, alignment: .leading)
            }

            HStack(spacing: 4) {
                if isHovered {
                    HoverCapsuleIconButton(
                        systemImage: isLiked ? "heart.fill" : "heart",
                        fontSize: 12,
                        size: 26,
                        foreground: isLiked ? Color.red : secondaryText,
                        hoverForeground: isLiked ? Color.red : primaryText,
                        likeState: LikeState(trackId: track.id, isLiked: isLiked),
                        action: onToggleLike
                    )

                    HoverCapsuleIconButton(
                        systemImage: "play.square.stack",
                        fontSize: 12,
                        size: 26,
                        foreground: secondaryText,
                        hoverForeground: primaryText,
                        action: onEnqueueNext
                    )
                    .help(String(localized: "table.menu.play_next"))
                } else {
                    Text(track.interval)
                        .font(.system(size: 11.5))
                        .monospacedDigit()
                        .foregroundStyle(secondaryText)
                }
            }
            .frame(width: 60, alignment: .trailing)
        }
        .padding(.horizontal, 12)
        .frame(height: 48)
        .background {
            ZStack {
                if isCurrent {
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(accentColor.opacity(0.13))
                }
                if isHovered {
                    SlidingRowHighlight(cornerRadius: 12, subtle: isCurrent)
                        .matchedGeometryEffect(id: "trackHoverPill", in: hoverNamespace)
                }
            }
        }
        .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .onHover(perform: onHoverChanged)
        .onTapGesture(count: 2) {
            onPlay()
        }
    }

    private func microBadge(_ text: String, tint: Color) -> some View {
        Text(text)
            .font(.system(size: 9.5, weight: .semibold))
            .foregroundStyle(tint)
            .padding(.horizontal, 5.5)
            .frame(height: 16)
            .background(tint.opacity(0.13), in: Capsule())
            .fixedSize()
    }
}

private struct RadioCandidateRowView: View {
    let candidate: RadioCandidate
    let reasonText: String
    let isCurrent: Bool
    let isPlaying: Bool
    let isLiked: Bool
    let isHovered: Bool
    let hoverNamespace: Namespace.ID
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onPlay: () -> Void
    let onToggleLike: () -> Void
    let onDislike: () -> Void
    let onHoverChanged: (Bool) -> Void

    var body: some View {
        let track = candidate.track
        HStack(spacing: 12) {
            Button(action: onPlay) {
                ZStack {
                    CachedAsyncImage(urlString: track.img, maxPixelSize: 96) {
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .fill(accentColor.opacity(0.14))
                            .overlay(Image(systemName: "music.note").foregroundStyle(accentColor))
                    }
                    if isCurrent {
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .fill(Color.black.opacity(0.38))
                        LiquidGlassPlayingBars(isPlaying: isPlaying, tint: .white)
                    } else if isHovered {
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .fill(Color.black.opacity(0.36))
                        Image(systemName: "play.fill")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(.white)
                    }
                }
                .frame(width: 40, height: 40)
                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
            }
            .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))

            VStack(alignment: .leading, spacing: 3) {
                Text(track.name)
                    .font(.system(size: 13.5, weight: isCurrent ? .semibold : .medium))
                    .foregroundStyle(isCurrent ? accentColor : primaryText)
                    .lineLimit(1)
                HStack(spacing: 8) {
                    Text(track.singer)
                        .font(.system(size: 12))
                        .foregroundStyle(secondaryText)
                        .lineLimit(1)
                    Text(reasonText)
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(accentColor)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2)
                        .background(accentColor.opacity(0.13), in: Capsule())
                }
            }
            Spacer()

            HStack(spacing: 12) {
                Button(action: onToggleLike) {
                    Image(systemName: isLiked ? "heart.fill" : "heart")
                        .font(.system(size: 13))
                        .foregroundStyle(isLiked ? Color.red : secondaryText)
                        .contentTransition(Motion.symbolSwap)
                        .animation(Motion.pop, value: isLiked)
                        .likeBurst(LikeState(trackId: track.id, isLiked: isLiked), radius: 16)
                }
                .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))

                Button(action: onDislike) {
                    Image(systemName: "hand.thumbsdown")
                        .font(.system(size: 13))
                        .foregroundStyle(secondaryText)
                }
                .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
                .help(String(localized: "radio.dislike"))

                Button(action: onPlay) {
                    Image(systemName: "play.fill")
                        .font(.system(size: 13))
                        .foregroundStyle(accentColor)
                }
                .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background {
            ZStack {
                if isCurrent {
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(accentColor.opacity(0.13))
                }
                if isHovered {
                    SlidingRowHighlight(cornerRadius: 12, subtle: isCurrent)
                        .matchedGeometryEffect(id: "radioHoverPill", in: hoverNamespace)
                }
            }
        }
        .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .onHover(perform: onHoverChanged)
        .onTapGesture(count: 2, perform: onPlay)
    }
}

private func formatStatsDuration(_ seconds: Int64) -> String {
    let mins = max(0, seconds / 60)
    if mins < 60 { return "\(mins)m" }
    let hrs = mins / 60
    let rem = mins % 60
    return "\(hrs)h \(rem)m"
}

private enum StatsTabOption: String, CaseIterable, Identifiable, Hashable {
    case overview
    case recent

    var id: String { rawValue }
    var labelKey: LocalizedStringKey {
        switch self {
        case .overview: return "stats.tab.overview"
        case .recent: return "stats.tab.recent"
        }
    }
}

private enum StatsTrendRange: Int, CaseIterable, Identifiable, Hashable {
    case days7 = 7
    case days30 = 30

    var id: Int { rawValue }
    var labelKey: LocalizedStringKey {
        switch self {
        case .days7: return "stats.trend.7d"
        case .days30: return "stats.trend.30d"
        }
    }
}

/// Full Android `ListeningStatsSheet` parity implemented in native macOS 26 Tahoe Liquid Glass:
/// - Header + Streak fire capsule + Overview / Recent Plays segmented switcher
/// - Hero Summary card (Total Listening Time + Today / This Week / Total Plays)
/// - 7D / 30D Listening Trend chart with peak label & hover date tooltip
/// - 4-Period Active Hours distribution (Morning / Afternoon / Evening / Late Night)
/// - Interactive Top Artists filter pills filtering Top Tracks live
/// - Top Tracks header with Play All & Sync to Smart Playlist actions
/// - Reverse-chronological Recent Plays timeline
private struct ListeningStatsScreenView: View {
    @Environment(AppStateModel.self) private var app
    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    let primaryText: Color
    let secondaryText: Color

    @State private var selectedTab: StatsTabOption = .overview
    @State private var statsTabDirection: Int = 1
    @State private var trendRange: StatsTrendRange = .days7
    @State private var selectedArtist: String? = nil
    @State private var hoveredTrendPointId: String? = nil
    @State private var hoveredTopTrackId: String? = nil
    @State private var hoveredRecentIndex: Int? = nil
    @Namespace private var statsTopHoverNS
    @Namespace private var statsRecentHoverNS

    var body: some View {
        let snap = app.statsSnapshot
        let filteredTracks = app.statsTopTracks(forArtist: selectedArtist)

        ZStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 0) {
                HStack(alignment: .center, spacing: 12) {
                    Text("nav.stats")
                        .font(.system(size: 28, weight: .bold))
                        .tracking(-0.4)
                        .foregroundStyle(primaryText)

                    if snap.streakDays > 0 {
                        HStack(spacing: 4) {
                            Image(systemName: "flame.fill")
                                .font(.system(size: 11.5, weight: .semibold))
                                .foregroundStyle(app.effectiveAccentColor)
                            Text(String(format: String(localized: "stats.streak_badge"), Int64(snap.streakDays)))
                                .font(.system(size: 11.5, weight: .semibold))
                                .monospacedDigit()
                                .foregroundStyle(app.effectiveAccentColor)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(app.effectiveAccentColor.opacity(0.16), in: Capsule())
                    }

                    Spacer(minLength: 12)

                    LiquidGlassSegmentPicker(
                        options: StatsTabOption.allCases,
                        selection: Binding(
                            get: { selectedTab },
                            set: { next in
                                if let oldIdx = StatsTabOption.allCases.firstIndex(of: selectedTab),
                                   let newIdx = StatsTabOption.allCases.firstIndex(of: next),
                                   oldIdx != newIdx {
                                    statsTabDirection = newIdx > oldIdx ? 1 : -1
                                }
                                selectedTab = next
                            }
                        ),
                        title: { $0.labelKey },
                        accentColor: app.effectiveAccentColor
                    )
                }
                .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                .padding(.top, 20)
                .padding(.bottom, 14)

                ScrollView {
                    ZStack(alignment: .top) {
                        if selectedTab == .overview {
                            VStack(alignment: .leading, spacing: 20) {
                                heroSummaryCard(snap: snap)

                                HStack(alignment: .top, spacing: 16) {
                                    trendChartCard(dailySeconds: snap.dailySeconds)
                                        .frame(maxWidth: .infinity)
                                    periodDistributionCard(periodSeconds: snap.periodSeconds)
                                        .frame(width: 286)
                                }

                                if !snap.topArtists.isEmpty {
                                    VStack(alignment: .leading, spacing: 10) {
                                        Text("stats.top_artists")
                                            .font(.system(size: 15, weight: .semibold))
                                            .foregroundStyle(primaryText)

                                        StatsArtistFilterBarView(
                                            artists: Array(snap.topArtists.prefix(16)),
                                            selectedArtist: $selectedArtist,
                                            accentColor: app.effectiveAccentColor,
                                            primaryText: primaryText,
                                            secondaryText: secondaryText
                                        )
                                    }
                                }

                                VStack(alignment: .leading, spacing: 12) {
                                    HStack(alignment: .center, spacing: 10) {
                                        let titleText: String = {
                                            if let artist = selectedArtist, !artist.isEmpty {
                                                return String(format: String(localized: "stats.artist_tracks_count"), artist, Int64(filteredTracks.count))
                                            }
                                            return String(format: String(localized: "stats.top_tracks_count"), Int64(filteredTracks.count))
                                        }()
                                        Text(titleText)
                                            .font(.system(size: 15, weight: .semibold))
                                            .foregroundStyle(primaryText)
                                            .lineLimit(1)

                                        Spacer()

                                        if !filteredTracks.isEmpty {
                                            HStack(spacing: 8) {
                                                Button {
                                                    let tracks = filteredTracks.compactMap { $0.toMusicTrack() }
                                                    if let first = tracks.first {
                                                        app.playTrack(first, fromList: tracks)
                                                    }
                                                } label: {
                                                    Label("stats.play_top", systemImage: "play.fill")
                                                        .font(.system(size: 12, weight: .semibold))
                                                }
                                                .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor, compact: true))

                                                Button {
                                                    app.syncStatsTopPlaylist(artist: selectedArtist)
                                                } label: {
                                                    let btnLabel: String = {
                                                        if let artist = selectedArtist, !artist.isEmpty {
                                                            return String(format: String(localized: "stats.sync_artist_playlist"), artist)
                                                        }
                                                        return String(localized: "stats.sync_playlist")
                                                    }()
                                                    Label(btnLabel, systemImage: "text.badge.plus")
                                                        .font(.system(size: 12, weight: .medium))
                                                }
                                                .buttonStyle(SoftGlassPillButtonStyle(compact: true))
                                            }
                                        }
                                    }

                                    ZStack(alignment: .top) {
                                        if filteredTracks.isEmpty {
                                            statsEmptyCard(symbol: "clock.arrow.circlepath", message: String(localized: "stats.empty"))
                                                .id(selectedArtist ?? "__all__")
                                                .transition(.opacity)
                                        } else {
                                            let activeTopHoverId: String? = hoverOcclusion.isBackgroundOccluded ? nil : hoveredTopTrackId
                                            VStack(spacing: 4) {
                                                ForEach(Array(filteredTracks.enumerated()), id: \.element.id) { idx, entry in
                                                    StatsTopTrackRowView(
                                                        rank: idx + 1,
                                                        entry: entry,
                                                        isHovered: activeTopHoverId == entry.id,
                                                        hoverNamespace: statsTopHoverNS,
                                                        accentColor: app.effectiveAccentColor,
                                                        primaryText: primaryText,
                                                        secondaryText: secondaryText,
                                                        onPlay: {
                                                            let all = filteredTracks.compactMap { $0.toMusicTrack() }
                                                            if let t = entry.toMusicTrack() {
                                                                app.playTrack(t, fromList: all.isEmpty ? [t] : all)
                                                            }
                                                        },
                                                        onHoverChanged: { inside in
                                                            withAnimation(Motion.row) {
                                                                if inside {
                                                                    hoveredTopTrackId = entry.id
                                                                } else if hoveredTopTrackId == entry.id {
                                                                    hoveredTopTrackId = nil
                                                                }
                                                            }
                                                        }
                                                    )
                                                }
                                            }
                                            .id(selectedArtist ?? "__all__")
                                            .transition(Motion.softRise(distance: 6))
                                            .onHover { inside in
                                                if !inside {
                                                    withAnimation(Motion.row) {
                                                        hoveredTopTrackId = nil
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    .animation(Motion.swap, value: selectedArtist ?? "__all__")
                                }
                            }
                            .id(StatsTabOption.overview)
                            .transition(Motion.slideSwap(direction: statsTabDirection, distance: 18))
                        } else {
                            VStack(alignment: .leading, spacing: 20) {
                                if snap.recentHistory.isEmpty {
                                    statsEmptyCard(symbol: "music.note.list", message: String(localized: "stats.recent.empty"))
                                } else {
                                    let activeRecentHoverIdx: Int? = hoverOcclusion.isBackgroundOccluded ? nil : hoveredRecentIndex
                                    LazyVStack(spacing: 4) {
                                        ForEach(Array(snap.recentHistory.enumerated()), id: \.offset) { idx, entry in
                                            StatsRecentPlayRowView(
                                                entry: entry,
                                                timeText: formatRecentTime(entry.playedAt),
                                                isHovered: activeRecentHoverIdx == idx,
                                                hoverNamespace: statsRecentHoverNS,
                                                accentColor: app.effectiveAccentColor,
                                                primaryText: primaryText,
                                                secondaryText: secondaryText,
                                                onPlay: {
                                                    if let track = app.resolveRecentTrack(entry) {
                                                        app.playTrack(track)
                                                    }
                                                },
                                                onHoverChanged: { inside in
                                                    withAnimation(Motion.row) {
                                                        if inside {
                                                            hoveredRecentIndex = idx
                                                        } else if hoveredRecentIndex == idx {
                                                            hoveredRecentIndex = nil
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                    }
                                    .onHover { inside in
                                        if !inside {
                                            withAnimation(Motion.row) {
                                                hoveredRecentIndex = nil
                                            }
                                        }
                                    }
                                }
                            }
                            .id(StatsTabOption.recent)
                            .transition(Motion.slideSwap(direction: statsTabDirection, distance: 18))
                        }
                    }
                    .animation(Motion.swap, value: selectedTab)
                    .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                    .padding(.top, 6)
                    .padding(.bottom, LiquidGlassMetrics.floatingDockScrollClearance)
                }
                .scrollEdgeEffectStyle(.soft, for: .all)
            }
        }
        .onChange(of: snap.topArtists) { _, newArtists in
            if let cur = selectedArtist,
               !newArtists.contains(where: { $0.singer.caseInsensitiveCompare(cur) == .orderedSame }) {
                selectedArtist = nil
            }
        }
    }

    private func heroSummaryCard(snap: ListeningStatsSnapshot) -> some View {
        HStack(spacing: 20) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 6) {
                    Image(systemName: "headphones")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(app.effectiveAccentColor)
                    Text("stats.total_time")
                        .font(.system(size: 12, weight: .medium))
                        .foregroundStyle(secondaryText)
                }
                RollingNumberText(value: snap.totalSeconds, format: formatStatsDuration)
                    .font(.system(size: 32, weight: .bold))
                    .monospacedDigit()
                    .foregroundStyle(primaryText)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            Divider().frame(height: 44).opacity(0.4)

            HStack(spacing: 24) {
                summarySubMetric(title: "stats.today", value: snap.todaySeconds, format: formatStatsDuration, symbol: "sun.max.fill")
                summarySubMetric(title: "stats.week", value: snap.weekSeconds, format: formatStatsDuration, symbol: "calendar")
                summarySubMetric(title: "stats.total_plays", value: Int64(snap.totalPlays), format: { "\($0)" }, symbol: "play.circle.fill")
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 18)
        .softGlass(.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func summarySubMetric(
        title: LocalizedStringKey,
        value: Int64,
        format: @escaping (Int64) -> String,
        symbol: String
    ) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack(spacing: 5) {
                Image(systemName: symbol)
                    .font(.system(size: 10.5, weight: .semibold))
                    .foregroundStyle(app.effectiveAccentColor)
                Text(title)
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(secondaryText)
            }
            RollingNumberText(value: value, format: format)
                .font(.system(size: 18, weight: .bold))
                .monospacedDigit()
                .foregroundStyle(primaryText)
        }
        .frame(minWidth: 88, alignment: .leading)
    }

    private func trendChartCard(dailySeconds: [String: Int64]) -> some View {
        let points = ListeningStatsRepository.buildTrendPoints(dailySeconds: dailySeconds, days: trendRange.rawValue)
        let maxSec = points.map(\.seconds).max() ?? 0
        let safeMax = max(1, maxSec)
        let hoveredPt = points.first(where: { $0.id == hoveredTrendPointId })

        return VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .center) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("stats.trend.title")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(primaryText)
                    if let hoveredPt {
                        Text("\(hoveredPt.label) · \(formatStatsDuration(hoveredPt.seconds))")
                            .font(.system(size: 11.5, weight: .semibold))
                            .monospacedDigit()
                            .foregroundStyle(app.effectiveAccentColor)
                    } else if maxSec > 0 {
                        Text(String(format: String(localized: "stats.trend.peak"), formatStatsDuration(maxSec)))
                            .font(.system(size: 11.5, weight: .medium))
                            .monospacedDigit()
                            .foregroundStyle(secondaryText)
                    } else {
                        Text(" ")
                            .font(.system(size: 11.5))
                    }
                }
                Spacer()
                LiquidGlassSegmentPicker(
                    options: StatsTrendRange.allCases,
                    selection: $trendRange,
                    title: { $0.labelKey },
                    accentColor: app.effectiveAccentColor
                )
            }

            ZStack {
                HStack(alignment: .bottom, spacing: trendRange == .days7 ? 12 : 4) {
                    ForEach(Array(points.enumerated()), id: \.element.id) { index, pt in
                        let ratio = CGFloat(pt.seconds) / CGFloat(safeMax)
                        let isPeak = maxSec > 0 && pt.seconds == maxSec
                        let isHovered = hoveredTrendPointId == pt.id
                        VStack(spacing: 6) {
                            Spacer(minLength: 0)
                            GrowIn(delay: Double(index) * (trendRange == .days7 ? 0.045 : 0.012)) { growth in
                                let height = pt.seconds > 0 ? max(7, ratio * 92 * growth) : 4
                                Capsule(style: .continuous)
                                    .fill(
                                        pt.seconds > 0
                                            ? (isPeak || isHovered ? app.effectiveAccentColor : app.effectiveAccentColor.opacity(0.62))
                                            : Color.primary.opacity(0.10)
                                    )
                                    .frame(
                                        maxWidth: trendRange == .days7 ? 24 : .infinity,
                                        minHeight: height,
                                        maxHeight: height
                                    )
                            }
                            if trendRange == .days7 {
                                Text(pt.label)
                                    .font(.system(size: 10, weight: isHovered ? .semibold : .medium))
                                    .monospacedDigit()
                                    .foregroundStyle(isHovered ? primaryText : secondaryText)
                                    .lineLimit(1)
                            }
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
                        .contentShape(Rectangle())
                        .onHover { inside in
                            if inside {
                                hoveredTrendPointId = pt.id
                            } else if hoveredTrendPointId == pt.id {
                                hoveredTrendPointId = nil
                            }
                        }
                    }
                }
                .id(trendRange)
                .transition(.opacity)
            }
            .frame(height: 116)
            .animation(Motion.pageFade, value: trendRange)

            if trendRange == .days30, let first = points.first, let last = points.last {
                let mid = points[points.count / 2]
                HStack {
                    Text(first.label)
                    Spacer()
                    Text(mid.label)
                    Spacer()
                    Text(last.label)
                }
                .font(.system(size: 10, weight: .medium))
                .monospacedDigit()
                .foregroundStyle(secondaryText)
            }
        }
        .padding(18)
        .softGlass(.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func periodDistributionCard(periodSeconds: [Int64]) -> some View {
        let periods: [(symbol: String, key: LocalizedStringKey)] = [
            ("sunrise.fill", "stats.period.morning"),
            ("sun.max.fill", "stats.period.afternoon"),
            ("sunset.fill", "stats.period.evening"),
            ("moon.stars.fill", "stats.period.night"),
        ]
        let total = max(1, periodSeconds.reduce(0, +))
        let maxP = periodSeconds.max() ?? 0

        return VStack(alignment: .leading, spacing: 12) {
            Text("stats.period.title")
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(primaryText)

            VStack(spacing: 11) {
                ForEach(0..<4, id: \.self) { idx in
                    let sec = idx < periodSeconds.count ? periodSeconds[idx] : 0
                    let frac = Double(sec) / Double(total)
                    let pct = Int((frac * 100.0).rounded())
                    let isTop = maxP > 0 && sec == maxP

                    VStack(alignment: .leading, spacing: 5) {
                        HStack(spacing: 6) {
                            Image(systemName: periods[idx].symbol)
                                .font(.system(size: 11, weight: .semibold))
                                .foregroundStyle(isTop ? app.effectiveAccentColor : secondaryText)
                                .frame(width: 15)
                            Text(periods[idx].key)
                                .font(.system(size: 12, weight: isTop ? .semibold : .medium))
                                .foregroundStyle(isTop ? primaryText : secondaryText)
                            Spacer()
                            Text("\(pct)%")
                                .font(.system(size: 11.5, weight: isTop ? .bold : .medium))
                                .monospacedDigit()
                                .foregroundStyle(isTop ? app.effectiveAccentColor : secondaryText)
                        }
                        GeometryReader { geo in
                            ZStack(alignment: .leading) {
                                Capsule()
                                    .fill(Color.primary.opacity(0.08))
                                GrowIn(delay: 0.10 + Double(idx) * 0.06) { growth in
                                    Capsule()
                                        .fill(isTop ? app.effectiveAccentColor : app.effectiveAccentColor.opacity(0.45))
                                        .frame(width: max(sec > 0 ? 6 : 0, geo.size.width * frac * growth))
                                }
                            }
                        }
                        .frame(height: 6)
                    }
                }
            }
        }
        .padding(18)
        .softGlass(.surface, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func statsEmptyCard(symbol: String, message: String) -> some View {
        VStack(spacing: 10) {
            Image(systemName: symbol)
                .font(.system(size: 24, weight: .light))
                .foregroundStyle(secondaryText)
            Text(message)
                .font(.system(size: 13))
                .foregroundStyle(secondaryText)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 44)
        .softGlass(.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private static let recentDayFormatter: DateFormatter = {
        let fmt = DateFormatter()
        fmt.dateFormat = "yyyyMMdd"
        return fmt
    }()

    private static let recentTodayFormatter: DateFormatter = {
        let fmt = DateFormatter()
        fmt.dateFormat = "HH:mm"
        return fmt
    }()

    private static let recentFullFormatter: DateFormatter = {
        let fmt = DateFormatter()
        fmt.dateFormat = "MM-dd HH:mm"
        return fmt
    }()

    private func formatRecentTime(_ playedAtMs: Int64) -> String {
        guard playedAtMs > 0 else { return "" }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        if nowMs >= playedAtMs && nowMs - playedAtMs <= 60_000 {
            return String(localized: "stats.recent.just_now")
        }
        let date = Date(timeIntervalSince1970: Double(playedAtMs) / 1000.0)
        if Self.recentDayFormatter.string(from: date) == Self.recentDayFormatter.string(from: Date()) {
            return Self.recentTodayFormatter.string(from: date)
        }
        return Self.recentFullFormatter.string(from: date)
    }
}

private struct StatsRecentPlayRowView: View {
    let entry: RecentPlayEntry
    let timeText: String
    let isHovered: Bool
    let hoverNamespace: Namespace.ID
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onPlay: () -> Void
    let onHoverChanged: (Bool) -> Void

    var body: some View {
        HStack(spacing: 12) {
            ZStack {
                CachedAsyncImage(urlString: entry.img, maxPixelSize: 80) {
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .fill(accentColor.opacity(0.12))
                        .overlay(Image(systemName: "music.note").font(.system(size: 12)).foregroundStyle(accentColor))
                }
                if isHovered {
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .fill(Color.black.opacity(0.36))
                    Image(systemName: "play.fill")
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundStyle(.white)
                }
            }
            .frame(width: 38, height: 38)
            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))

            VStack(alignment: .leading, spacing: 2) {
                Text(entry.name)
                    .font(.system(size: 13.5, weight: .medium))
                    .foregroundStyle(primaryText)
                    .lineLimit(1)
                Text(entry.singer)
                    .font(.system(size: 11.5))
                    .foregroundStyle(secondaryText)
                    .lineLimit(1)
            }
            Spacer()
            if !timeText.isEmpty {
                Text(timeText)
                    .font(.system(size: 11.5, weight: .medium))
                    .monospacedDigit()
                    .foregroundStyle(secondaryText)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 7)
        .background {
            if isHovered {
                SlidingRowHighlight(cornerRadius: 11)
                    .matchedGeometryEffect(id: "statsRecentHoverPill", in: hoverNamespace)
            }
        }
        .contentShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
        .onHover(perform: onHoverChanged)
        .onTapGesture(perform: onPlay)
    }
}

private struct StatsTopTrackRowView: View {
    let rank: Int
    let entry: StatTrackEntry
    let isHovered: Bool
    let hoverNamespace: Namespace.ID
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onPlay: () -> Void
    let onHoverChanged: (Bool) -> Void

    var body: some View {
        HStack(spacing: 12) {
            Text("\(rank)")
                .font(.system(size: 12, weight: rank <= 3 ? .bold : .medium))
                .monospacedDigit()
                .foregroundStyle(rank <= 3 ? accentColor : secondaryText)
                .frame(width: 24, alignment: .trailing)

            ZStack {
                CachedAsyncImage(urlString: entry.img, maxPixelSize: 80) {
                    RoundedRectangle(cornerRadius: 7, style: .continuous)
                        .fill(accentColor.opacity(0.12))
                        .overlay(Image(systemName: "music.note").font(.system(size: 11)).foregroundStyle(accentColor))
                }
                if isHovered {
                    RoundedRectangle(cornerRadius: 7, style: .continuous)
                        .fill(Color.black.opacity(0.36))
                    Image(systemName: "play.fill")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.white)
                }
            }
            .frame(width: 36, height: 36)
            .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))

            VStack(alignment: .leading, spacing: 2) {
                Text(entry.name)
                    .font(.system(size: 13.5, weight: .medium))
                    .foregroundStyle(primaryText)
                    .lineLimit(1)
                Text(entry.singer)
                    .font(.system(size: 11.5))
                    .foregroundStyle(secondaryText)
                    .lineLimit(1)
            }
            Spacer()
            Text("\(entry.playCount)×")
                .font(.system(size: 12, weight: .semibold))
                .monospacedDigit()
                .foregroundStyle(rank <= 3 ? accentColor : secondaryText)
                .padding(.horizontal, 8.5)
                .padding(.vertical, 3)
                .background((rank <= 3 ? accentColor : Color.primary).opacity(0.12), in: Capsule())
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 7)
        .background {
            if isHovered {
                SlidingRowHighlight(cornerRadius: 11)
                    .matchedGeometryEffect(id: "statsTopHoverPill", in: hoverNamespace)
            }
        }
        .contentShape(RoundedRectangle(cornerRadius: 11, style: .continuous))
        .onHover(perform: onHoverChanged)
        .onTapGesture(perform: onPlay)
    }
}

// MARK: - Search Discovery & Live Suggestions Components

private struct SearchWordChipView: View {
    let text: String
    let rank: Int?
    let accentColor: Color
    let primaryText: Color
    let onTap: () -> Void
    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @State private var isHovered = false

    var body: some View {
        let effectiveHovered = isHovered && !hoverOcclusion.isBackgroundOccluded
        Button(action: onTap) {
            HStack(spacing: 5) {
                if let rank {
                    Text("\(rank)")
                        .font(.system(size: 10.5, weight: .bold))
                        .monospacedDigit()
                        .foregroundStyle(accentColor)
                }
                Text(text)
                    .font(.system(size: 12.5, weight: rank != nil ? .semibold : .medium))
                    .foregroundStyle(effectiveHovered ? primaryText : primaryText.opacity(0.88))
                    .lineLimit(1)
            }
            .padding(.horizontal, 13)
            .padding(.vertical, 6.5)
            .softGlass(.control, in: Capsule(style: .continuous), isHovered: effectiveHovered)
            .scaleEffect(effectiveHovered ? Motion.scale(1.05) : 1.0)
            .contentShape(Capsule(style: .continuous))
        }
        .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
        .onHover { isHovered = $0 }
        .animation(Motion.hover, value: effectiveHovered)
    }
}

private struct SearchTipsDropdownView: View {
    let query: String
    let tips: [String]
    let highlightedIndex: Int?
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onSelect: (String) -> Void

    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @Environment(\.colorScheme) private var colorScheme
    @State private var hoveredIndex: Int? = nil
    @Namespace private var tipHoverNS

    var body: some View {
        let activeIdx = hoveredIndex ?? highlightedIndex
        VStack(alignment: .leading, spacing: 2) {
            ForEach(Array(tips.prefix(10).enumerated()), id: \.offset) { idx, tip in
                let isActive = activeIdx == idx
                Button {
                    onSelect(tip)
                } label: {
                    HStack(spacing: 10) {
                        Image(systemName: "magnifyingglass")
                            .font(.system(size: 11.5, weight: .medium))
                            .foregroundStyle(isActive ? accentColor : secondaryText)
                        highlightedTipText(tip: tip, query: query)
                            .font(.system(size: 13.5, weight: isActive ? .semibold : .regular))
                            .lineLimit(1)
                            .truncationMode(.tail)
                        Spacer()
                        Image(systemName: "arrow.up.left")
                            .font(.system(size: 10.5, weight: .medium))
                            .foregroundStyle(secondaryText.opacity(isActive ? 0.85 : 0.40))
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background {
                        if isActive {
                            SlidingCapsuleHighlight(kind: .hover)
                                .matchedGeometryEffect(id: "searchTipHoverPill", in: tipHoverNS)
                        }
                    }
                    .contentShape(Capsule(style: .continuous))
                }
                .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
                .onHover { inside in
                    withAnimation(Motion.row) {
                        if inside {
                            hoveredIndex = idx
                        } else if hoveredIndex == idx {
                            hoveredIndex = nil
                        }
                    }
                }
            }
        }
        .padding(8)
        .background {
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(.ultraThinMaterial)
                .overlay(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .fill(Color(nsColor: .windowBackgroundColor).opacity(colorScheme == .dark ? 0.94 : 0.97))
                )
        }
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .shadow(color: .black.opacity(colorScheme == .dark ? 0.36 : 0.16), radius: 22, y: 10)
        .onHover { inside in
            hoverOcclusion.isOverOverlay = inside
            if !inside {
                hoveredIndex = nil
            }
        }
        .onDisappear {
            hoverOcclusion.isOverOverlay = false
        }
    }

    private func highlightedTipText(tip: String, query: String) -> Text {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              let range = tip.range(of: trimmed, options: [.caseInsensitive, .diacriticInsensitive]) else {
            return Text(tip).foregroundColor(primaryText)
        }
        var attr = AttributedString(tip)
        attr.foregroundColor = primaryText
        if let lower = AttributedString.Index(range.lowerBound, within: attr),
           let upper = AttributedString.Index(range.upperBound, within: attr) {
            attr[lower..<upper].foregroundColor = accentColor
            attr[lower..<upper].font = .system(size: 13.5, weight: .semibold)
        }
        return Text(attr)
    }
}

// MARK: - SongList Category Tag Bar (with Sliding Hover Capsule + All Categories Popover)

private struct SongListTagBarView: View {
    let hotTags: [SongListTag]
    let tagGroups: [SongListTagGroup]
    let selectedTagId: String
    let sourceKey: String
    let slideDirection: Int
    var isLoading: Bool = false
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    @Binding var showAllPopover: Bool
    let onSelectTag: (String) -> Void

    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @State private var hoveredTagId: String? = nil
    @Namespace private var tagHoverNS
    @Namespace private var tagSelectedNS

    private var displayedTags: [SongListTag] {
        var tags = hotTags
        if !selectedTagId.isEmpty, !tags.contains(where: { $0.id == selectedTagId }) {
            if let match = tagGroups.flatMap(\.list).first(where: { $0.id == selectedTagId }) {
                tags.insert(match, at: 0)
            }
        }
        return tags
    }

    var body: some View {
        let activeHover: String? = hoverOcclusion.isBackgroundOccluded ? nil : hoveredTagId
        let isWaitingTags = isLoading && hotTags.isEmpty && tagGroups.isEmpty
        let barKey = isWaitingTags
            ? "\(sourceKey):__loading__"
            : "\(sourceKey):\(hotTags.prefix(5).map(\.id).joined(separator: ","))"
        HStack(spacing: 8) {
            ZStack(alignment: .leading) {
                if isWaitingTags {
                    Color.clear
                        .frame(height: 32)
                        .id(barKey)
                } else {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 4) {
                            tagPill(
                                id: "",
                                label: String(localized: "stats.filter.all"),
                                isSelected: selectedTagId.isEmpty,
                                isHovered: activeHover == ""
                            )

                            ForEach(displayedTags) { tag in
                                tagPill(
                                    id: tag.id,
                                    label: tag.name,
                                    isSelected: selectedTagId == tag.id,
                                    isHovered: activeHover == tag.id
                                )
                            }
                        }
                        .padding(.vertical, 2)
                        .animation(Motion.glide, value: selectedTagId)
                        .wheelHorizontalScroll(
                            isEnabled: !hoverOcclusion.isBackgroundOccluded && !showAllPopover,
                            passThroughAtEdges: false
                        )
                    }
                    .id(barKey)
                    .transition(Motion.slideSwap(direction: slideDirection, distance: 20))
                    .onHover { inside in
                        if !inside {
                            withAnimation(Motion.row) {
                                hoveredTagId = nil
                            }
                        }
                    }
                }
            }
            .frame(minHeight: 32)
            .clipped()
            .animation(Motion.swap, value: barKey)

            if !tagGroups.isEmpty {
                Button {
                    showAllPopover.toggle()
                } label: {
                    HStack(spacing: 4) {
                        Image(systemName: "line.3.horizontal.decrease.circle")
                            .font(.system(size: 12, weight: .medium))
                        Text("songlists.all_categories")
                            .font(.system(size: 12, weight: .medium))
                    }
                    .foregroundStyle(showAllPopover ? accentColor : primaryText.opacity(0.86))
                    .padding(.horizontal, 11)
                    .padding(.vertical, 6)
                    .softGlass(
                        .control,
                        in: Capsule(style: .continuous),
                        tint: showAllPopover ? accentColor.opacity(0.18) : nil
                    )
                    .contentShape(Capsule())
                }
                .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
                .popover(isPresented: $showAllPopover, arrowEdge: .bottom) {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 14) {
                            HStack {
                                Text("songlists.all_categories")
                                    .font(.system(size: 13.5, weight: .semibold))
                                Spacer()
                                Button("stats.filter.all") {
                                    onSelectTag("")
                                    showAllPopover = false
                                }
                                .buttonStyle(SoftGlassPillButtonStyle(compact: true))
                            }

                            ForEach(tagGroups, id: \.name) { group in
                                VStack(alignment: .leading, spacing: 8) {
                                    Text(group.name)
                                        .font(.system(size: 11.5, weight: .semibold))
                                        .foregroundStyle(secondaryText)

                                    FlowChipLayout(horizontalSpacing: 6, verticalSpacing: 6) {
                                        ForEach(group.list) { tag in
                                            let isSelected = selectedTagId == tag.id
                                            Button {
                                                onSelectTag(tag.id)
                                                showAllPopover = false
                                            } label: {
                                                Text(tag.name)
                                                    .font(.system(size: 12, weight: isSelected ? .semibold : .medium))
                                                    .foregroundStyle(isSelected ? accentColor : primaryText)
                                                    .padding(.horizontal, 11)
                                                    .padding(.vertical, 5)
                                                    .softGlass(
                                                        .control,
                                                        in: Capsule(style: .continuous),
                                                        tint: isSelected ? accentColor.opacity(0.22) : nil
                                                    )
                                                    .contentShape(Capsule())
                                            }
                                            .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
                                        }
                                    }
                                }
                            }
                        }
                        .padding(16)
                    }
                    .frame(width: 440, height: 340)
                }
            }
        }
    }

    private func tagPill(id: String, label: String, isSelected: Bool, isHovered: Bool) -> some View {
        Button {
            onSelectTag(id)
        } label: {
            Text(label)
                .font(.system(size: 12.5, weight: isSelected ? .semibold : .medium))
                .foregroundStyle(isSelected ? accentColor : (isHovered ? primaryText : primaryText.opacity(0.78)))
                .lineLimit(1)
                .padding(.horizontal, 13)
                .padding(.vertical, 6.5)
                .background {
                    if isSelected {
                        SlidingCapsuleHighlight(kind: .selected(accentColor))
                            .matchedGeometryEffect(id: "songListSelectedTag", in: tagSelectedNS)
                    } else if isHovered {
                        SlidingCapsuleHighlight(kind: .hover)
                            .matchedGeometryEffect(id: "songListHoverTag", in: tagHoverNS)
                    }
                }
                .contentShape(Capsule(style: .continuous))
        }
        .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
        .onHover { inside in
            withAnimation(Motion.hover) {
                if inside {
                    hoveredTagId = id
                } else if hoveredTagId == id {
                    hoveredTagId = nil
                }
            }
        }
    }
}

// MARK: - Leaderboard Horizontal Tab Bar (Borderless + Magnetic Hover Capsule)

private struct LeaderboardTabBarView: View {
    let leaderboards: [LeaderboardItem]
    let selectedId: String?
    let sourceKey: String
    let slideDirection: Int
    let accentColor: Color
    let primaryText: Color
    let onSelect: (LeaderboardItem) -> Void

    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @State private var hoveredId: String? = nil
    @Namespace private var hoverNS
    @Namespace private var selectedNS

    var body: some View {
        let activeHover: String? = hoverOcclusion.isBackgroundOccluded ? nil : hoveredId
        ZStack(alignment: .leading) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 4) {
                    ForEach(leaderboards) { board in
                        let isSelected = selectedId == board.id
                        let isHovered = activeHover == board.id && !isSelected
                        Button {
                            withAnimation(Motion.glide) {
                                onSelect(board)
                            }
                        } label: {
                            Text(board.name)
                                .font(.system(size: 12.5, weight: isSelected ? .semibold : .medium))
                                .foregroundStyle(isSelected ? accentColor : (isHovered ? primaryText : primaryText.opacity(0.80)))
                                .lineLimit(1)
                                .padding(.horizontal, 13)
                                .padding(.vertical, 6.5)
                                .background {
                                    if isSelected {
                                        SlidingCapsuleHighlight(kind: .selected(accentColor))
                                            .matchedGeometryEffect(id: "boardSelectedPill", in: selectedNS)
                                    } else if isHovered {
                                        SlidingCapsuleHighlight(kind: .hover)
                                            .matchedGeometryEffect(id: "boardHoverPill", in: hoverNS)
                                    }
                                }
                                .contentShape(Capsule(style: .continuous))
                        }
                        .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
                        .onHover { inside in
                            withAnimation(Motion.hover) {
                                if inside {
                                    hoveredId = board.id
                                } else if hoveredId == board.id {
                                    hoveredId = nil
                                }
                            }
                        }
                    }
                }
                .padding(.vertical, 2)
                .wheelHorizontalScroll(
                    isEnabled: !hoverOcclusion.isBackgroundOccluded,
                    passThroughAtEdges: false
                )
            }
            .id(sourceKey)
            .transition(Motion.gentleSlideSwap(direction: slideDirection, distance: 12))
            .onHover { inside in
                if !inside {
                    withAnimation(Motion.row) {
                        hoveredId = nil
                    }
                }
            }
        }
        .clipped()
        .animation(Motion.gentleSwap, value: sourceKey)
    }
}

// MARK: - Stats Artist Filter Bar (Borderless + Magnetic Hover Capsule)

private struct StatsArtistFilterBarView: View {
    let artists: [ArtistStat]
    @Binding var selectedArtist: String?
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color

    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @State private var hoveredKey: String? = nil
    @Namespace private var hoverNS
    @Namespace private var selectedNS

    var body: some View {
        let activeHover: String? = hoverOcclusion.isBackgroundOccluded ? nil : hoveredKey
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 4) {
                artistPill(
                    key: "__all__",
                    label: String(localized: "stats.filter.all"),
                    count: nil,
                    isSelected: selectedArtist == nil,
                    isHovered: activeHover == "__all__"
                ) {
                    selectedArtist = nil
                }

                ForEach(artists) { artist in
                    let isSelected = selectedArtist == artist.singer
                    artistPill(
                        key: artist.singer,
                        label: artist.singer,
                        count: artist.playCount,
                        isSelected: isSelected,
                        isHovered: activeHover == artist.singer
                    ) {
                        selectedArtist = isSelected ? nil : artist.singer
                    }
                }
            }
            .padding(.vertical, 2)
            .wheelHorizontalScroll(
                isEnabled: !hoverOcclusion.isBackgroundOccluded,
                passThroughAtEdges: true,
                discreteOnly: true
            )
        }
        .onHover { inside in
            if !inside {
                withAnimation(Motion.row) {
                    hoveredKey = nil
                }
            }
        }
    }

    private func artistPill(
        key: String,
        label: String,
        count: Int?,
        isSelected: Bool,
        isHovered: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            withAnimation(Motion.glide) {
                action()
            }
        } label: {
            HStack(spacing: 5) {
                Text(label)
                    .font(.system(size: 12.5, weight: isSelected ? .semibold : .medium))
                    .foregroundStyle(isSelected ? accentColor : (isHovered ? primaryText : primaryText.opacity(0.82)))
                if let count {
                    Text("\(count)")
                        .font(.system(size: 11, weight: .semibold))
                        .monospacedDigit()
                        .foregroundStyle(isSelected ? accentColor : secondaryText)
                }
            }
            .padding(.horizontal, 13)
            .padding(.vertical, 6.5)
            .background {
                if isSelected {
                    SlidingCapsuleHighlight(kind: .selected(accentColor))
                        .matchedGeometryEffect(id: "artistSelectedPill", in: selectedNS)
                } else if isHovered {
                    SlidingCapsuleHighlight(kind: .hover)
                        .matchedGeometryEffect(id: "artistHoverPill", in: hoverNS)
                }
            }
            .contentShape(Capsule(style: .continuous))
        }
        .buttonStyle(BouncyButtonStyle(pressedScale: 0.92))
        .onHover { inside in
            withAnimation(Motion.hover) {
                if inside {
                    hoveredKey = key
                } else if hoveredKey == key {
                    hoveredKey = nil
                }
            }
        }
    }
}
