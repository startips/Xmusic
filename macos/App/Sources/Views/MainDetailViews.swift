import AppKit
import SwiftUI
import UniformTypeIdentifiers
import XmusicCore

/// Redesigned macOS 26 Tahoe (Apple Music-style) main detail screens:
/// - Hero artwork headers with `.backgroundExtensionEffect()` extending beneath the floating Liquid Glass sidebar
/// - Full-bleed scroll views flowing seamlessly underneath the floating Liquid Glass Player Island
/// - Native `GlassEffectContainer`, `.glassEffect(...)`, `.buttonStyle(.glass)` / `.glassProminent`,
///   and `.scrollEdgeEffectStyle(.soft, for: .all)` throughout.
struct MainDetailContentView: View {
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
                showImportLocalButton: false,
                fallbackSymbol: "heart.fill",
                fallbackTint: Color.red
            )
        case .local:
            playlistScreen(
                title: String(localized: "nav.local"),
                listId: PlaylistRepository.listIdLocal,
                tracks: app.localTracks,
                showImportLocalButton: true,
                fallbackSymbol: "internaldrive.fill",
                fallbackTint: app.effectiveAccentColor
            )
        case .downloads:
            playlistScreen(
                title: String(localized: "nav.downloads"),
                listId: PlaylistRepository.listIdDownload,
                tracks: app.downloadTracks,
                showImportLocalButton: false,
                fallbackSymbol: "arrow.down.circle.fill",
                fallbackTint: app.effectiveAccentColor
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
                userPlaylist: pl,
                fallbackSymbol: "music.note.list",
                fallbackTint: app.effectiveAccentColor
            )
        case .privateRadio:
            privateRadioScreen
        }
    }

    // MARK: - Search Screen (All + 5 Platforms)

    private var searchScreen: some View {
        @Bindable var app = app
        return ZStack(alignment: .top) {
            LiquidGlassHeroBackdrop(
                artworkURL: app.searchResults.first?.img,
                accentColor: app.effectiveAccentColor,
                height: 220,
                useCoverArtwork: app.settings.dynamicCoverColor
            )

            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    HStack(alignment: .center, spacing: 14) {
                        Text("nav.search")
                            .font(.system(size: 28, weight: .bold))
                            .tracking(-0.4)
                            .foregroundStyle(primaryText)
                            .lineLimit(1)

                        Spacer(minLength: 12)

                        LiquidGlassSegmentPicker(
                            options: SearchSourceFilter.allCases,
                            selection: $app.searchSource,
                            title: { $0.labelKey },
                            accentColor: app.effectiveAccentColor
                        )
                        .onChange(of: app.searchSource) { _, _ in
                            if !app.searchKeyword.trimmingCharacters(in: .whitespaces).isEmpty {
                                app.performSearch()
                            }
                        }
                    }

                    GlassEffectContainer(spacing: 10) {
                        HStack(spacing: 10) {
                            LiquidGlassSearchField(
                                placeholder: "search.placeholder",
                                text: $app.searchKeyword,
                                isLoading: app.isSearching,
                                focusBinding: isSearchFieldFocused,
                                onSubmit: { app.performSearch() }
                            )

                            Button("search.action") {
                                app.performSearch()
                            }
                            .buttonStyle(.glassProminent)
                            .controlSize(.large)
                            .disabled(app.searchKeyword.trimmingCharacters(in: .whitespaces).isEmpty)
                        }
                    }

                    if let err = app.searchError, app.searchResults.isEmpty {
                        emptyStateView(systemImage: "magnifyingglass", message: err)
                    } else if app.searchResults.isEmpty {
                        emptyStateView(systemImage: "music.note", message: String(localized: "search.hint"))
                    } else {
                        makeTrackTable(tracks: app.searchResults, removableListId: nil)
                    }
                }
                .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                .padding(.top, 20)
                .padding(.bottom, LiquidGlassMetrics.floatingDockScrollClearance)
            }
            .scrollEdgeEffectStyle(.soft, for: .all)
        }
    }

    // MARK: - SongLists Square & Apple Music Hero Detail

    @ViewBuilder
    private var songListsScreen: some View {
        @Bindable var app = app
        if let detail = app.activeSongListDetail {
            ZStack(alignment: .top) {
                LiquidGlassHeroBackdrop(
                    artworkURL: detail.info.img,
                    accentColor: app.effectiveAccentColor,
                    height: 320,
                    useCoverArtwork: app.settings.dynamicCoverColor
                )

                ScrollView {
                    VStack(alignment: .leading, spacing: 22) {
                        Button {
                            app.closeSongListDetail()
                        } label: {
                            Label("action.back", systemImage: "chevron.left")
                                .font(.system(size: 12.5, weight: .medium))
                        }
                        .buttonStyle(.glass)
                        .controlSize(.regular)

                        HStack(alignment: .bottom, spacing: 24) {
                            CachedAsyncImage(urlString: detail.info.img, maxPixelSize: 360) {
                                heroArtworkPlaceholder(symbol: "square.grid.2x2.fill", tint: app.effectiveAccentColor)
                            }
                            .frame(width: LiquidGlassMetrics.heroCoverSize, height: LiquidGlassMetrics.heroCoverSize)
                            .clipShape(RoundedRectangle(cornerRadius: LiquidGlassMetrics.heroCornerRadius, style: .continuous))
                            .shadow(color: .black.opacity(0.24), radius: 22, y: 12)

                            VStack(alignment: .leading, spacing: 8) {
                                Text(detail.source.uppercased())
                                    .font(.system(size: 10.5, weight: .semibold))
                                    .foregroundStyle(app.effectiveAccentColor)
                                    .padding(.horizontal, 9)
                                    .padding(.vertical, 3)
                                    .background(app.effectiveAccentColor.opacity(0.14), in: Capsule())

                                Text(detail.info.name)
                                    .font(.system(size: 26, weight: .bold))
                                    .tracking(-0.3)
                                    .foregroundStyle(primaryText)
                                    .lineLimit(2)

                                HStack(spacing: 8) {
                                    if !detail.info.author.isEmpty {
                                        Text(detail.info.author)
                                            .fontWeight(.medium)
                                    }
                                    if let playCount = detail.info.playCount, !playCount.isEmpty {
                                        Text("· \(playCount)")
                                            .monospacedDigit()
                                    }
                                    Text("· \(detail.list.count)")
                                        .monospacedDigit()
                                }
                                .font(.system(size: 13))
                                .foregroundStyle(secondaryText)

                                if let desc = detail.info.desc?.trimmingCharacters(in: .whitespacesAndNewlines),
                                   !desc.isEmpty {
                                    Text(desc)
                                        .font(.system(size: 12.5))
                                        .foregroundStyle(secondaryText.opacity(0.88))
                                        .lineLimit(2)
                                }

                                GlassEffectContainer(spacing: 10) {
                                    HStack(spacing: 10) {
                                        Button {
                                            if let first = detail.list.first {
                                                app.playTrack(first, fromList: detail.list)
                                            }
                                        } label: {
                                            Label("action.play_all", systemImage: "play.fill")
                                                .font(.system(size: 13, weight: .semibold))
                                        }
                                        .buttonStyle(.glassProminent)
                                        .controlSize(.large)
                                        .disabled(detail.list.isEmpty)

                                        Button {
                                            app.collectActiveSongList()
                                        } label: {
                                            Label("songlists.collect", systemImage: "plus.square.on.square")
                                                .font(.system(size: 13, weight: .medium))
                                        }
                                        .buttonStyle(.glass)
                                        .controlSize(.large)
                                        .disabled(detail.list.isEmpty)

                                        Button {
                                            app.refreshActiveSongListDetail()
                                        } label: {
                                            if app.isLoadingSongListDetail {
                                                ProgressView().controlSize(.small)
                                            } else {
                                                Image(systemName: "arrow.clockwise")
                                            }
                                        }
                                        .buttonStyle(.glass)
                                        .controlSize(.large)
                                        .help(String(localized: "action.refresh"))
                                        .disabled(app.isLoadingSongListDetail)
                                    }
                                }
                                .padding(.top, 4)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }

                        makeTrackTable(tracks: detail.list, removableListId: nil)
                    }
                    .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                    .padding(.top, 16)
                    .padding(.bottom, LiquidGlassMetrics.floatingDockScrollClearance)
                }
                .scrollEdgeEffectStyle(.soft, for: .all)
            }
        } else {
            ZStack(alignment: .top) {
                LiquidGlassHeroBackdrop(
                    artworkURL: app.songLists.first?.img,
                    accentColor: app.effectiveAccentColor,
                    height: 210,
                    useCoverArtwork: app.settings.dynamicCoverColor
                )

                ScrollView {
                    VStack(alignment: .leading, spacing: 20) {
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
                                selection: $app.songListSource,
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

                        if let err = app.songListError, app.songLists.isEmpty {
                            VStack(spacing: 12) {
                                emptyStateView(systemImage: "square.grid.2x2", message: err)
                                Button("action.retry") { app.loadSongLists(force: true) }
                                    .buttonStyle(.glass)
                            }
                            .frame(maxWidth: .infinity)
                        } else {
                            LazyVGrid(
                                columns: [GridItem(.adaptive(minimum: 164, maximum: 204), spacing: 20)],
                                spacing: 24
                            ) {
                                ForEach(app.songLists) { item in
                                    SongListCardView(
                                        item: item,
                                        accentColor: app.effectiveAccentColor,
                                        primaryText: primaryText,
                                        secondaryText: secondaryText,
                                        onOpen: { app.openSongList(item) }
                                    )
                                }
                            }
                        }
                    }
                    .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                    .padding(.top, 20)
                    .padding(.bottom, LiquidGlassMetrics.floatingDockScrollClearance)
                }
                .scrollEdgeEffectStyle(.soft, for: .all)
            }
        }
    }

    // MARK: - Leaderboards Screen

    private var leaderboardsScreen: some View {
        @Bindable var app = app
        let activeBoard = app.leaderboards.first(where: { $0.id == app.selectedLeaderboardId })
        return ZStack(alignment: .top) {
            LiquidGlassHeroBackdrop(
                artworkURL: app.leaderboardTracks.first?.img,
                accentColor: app.effectiveAccentColor,
                height: 260,
                useCoverArtwork: app.settings.dynamicCoverColor
            )

            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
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
                            selection: $app.leaderboardSource,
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
                        ScrollView(.horizontal, showsIndicators: false) {
                            GlassEffectContainer(spacing: 8) {
                                HStack(spacing: 8) {
                                    ForEach(app.leaderboards) { board in
                                        let selected = app.selectedLeaderboardId == board.id
                                        Button {
                                            app.selectLeaderboard(board)
                                        } label: {
                                            Text(board.name)
                                                .font(.system(size: 12.5, weight: selected ? .semibold : .medium))
                                                .foregroundStyle(selected ? app.effectiveAccentColor : primaryText)
                                                .padding(.horizontal, 14)
                                                .padding(.vertical, 7)
                                                .contentShape(Capsule())
                                        }
                                        .buttonStyle(.plain)
                                        .glassEffect(
                                            selected
                                                ? .regular.tint(app.effectiveAccentColor.opacity(0.22)).interactive()
                                                : .regular.interactive(),
                                            in: .capsule
                                        )
                                    }
                                }
                                .padding(.vertical, 4)
                            }
                        }
                    }

                    if let board = activeBoard, !app.leaderboardTracks.isEmpty {
                        HStack(alignment: .center, spacing: 18) {
                            CachedAsyncImage(urlString: app.leaderboardTracks.first?.img, maxPixelSize: 220) {
                                heroArtworkPlaceholder(symbol: "chart.bar.fill", tint: app.effectiveAccentColor)
                            }
                            .frame(width: 96, height: 96)
                            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                            .shadow(color: .black.opacity(0.20), radius: 14, y: 6)

                            VStack(alignment: .leading, spacing: 6) {
                                Text(board.name)
                                    .font(.system(size: 22, weight: .bold))
                                    .tracking(-0.3)
                                    .foregroundStyle(primaryText)
                                    .lineLimit(1)

                                Text("\(board.source.uppercased()) · \(app.leaderboardTracks.count)")
                                    .font(.system(size: 12.5, weight: .medium))
                                    .monospacedDigit()
                                    .foregroundStyle(secondaryText)

                                Button {
                                    if let first = app.leaderboardTracks.first {
                                        app.playTrack(first, fromList: app.leaderboardTracks)
                                    }
                                } label: {
                                    Label("action.play_all", systemImage: "play.fill")
                                        .font(.system(size: 12.5, weight: .semibold))
                                }
                                .buttonStyle(.glassProminent)
                                .controlSize(.regular)
                                .padding(.top, 2)
                            }
                            Spacer()
                        }
                        .padding(.top, 2)
                    }

                    if let err = app.leaderboardError, app.leaderboardTracks.isEmpty {
                        VStack(spacing: 12) {
                            emptyStateView(systemImage: "chart.bar", message: err)
                            Button("action.retry") { app.loadLeaderboards(force: true) }
                                .buttonStyle(.glass)
                        }
                        .frame(maxWidth: .infinity)
                    } else if app.leaderboardTracks.isEmpty && !app.isLoadingLeaderboardTracks && !app.isLoadingLeaderboards {
                        emptyStateView(systemImage: "chart.bar", message: String(localized: "leaderboards.empty"))
                    } else {
                        makeTrackTable(tracks: app.leaderboardTracks, removableListId: nil)
                    }
                }
                .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                .padding(.top, 20)
                .padding(.bottom, LiquidGlassMetrics.floatingDockScrollClearance)
            }
            .scrollEdgeEffectStyle(.soft, for: .all)
        }
    }

    // MARK: - Private Radio Screen (Apple Music Station Style)

    private var privateRadioScreen: some View {
        let heroCover = app.radioCandidates.first?.track.img ?? app.playback.currentTrack?.img
        return ZStack(alignment: .top) {
            LiquidGlassHeroBackdrop(
                artworkURL: heroCover,
                accentColor: app.effectiveAccentColor,
                height: 310,
                useCoverArtwork: app.settings.dynamicCoverColor
            )

            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    // Station Hero Header
                    HStack(alignment: .bottom, spacing: 24) {
                        ZStack {
                            if let heroCover, !heroCover.isEmpty {
                                CachedAsyncImage(urlString: heroCover, maxPixelSize: 360) {
                                    heroArtworkPlaceholder(symbol: "dot.radiowaves.left.and.right", tint: app.effectiveAccentColor)
                                }
                            } else {
                                heroArtworkPlaceholder(symbol: "dot.radiowaves.left.and.right", tint: app.effectiveAccentColor)
                            }
                        }
                        .frame(width: 152, height: 152)
                        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                        .shadow(color: app.effectiveAccentColor.opacity(0.28), radius: 22, y: 10)

                        VStack(alignment: .leading, spacing: 8) {
                            Text("nav.private_radio")
                                .font(.system(size: 28, weight: .bold))
                                .tracking(-0.4)
                                .foregroundStyle(primaryText)

                            Text("radio.subtitle")
                                .font(.system(size: 13.5))
                                .foregroundStyle(secondaryText)
                                .lineLimit(2)

                            GlassEffectContainer(spacing: 10) {
                                HStack(spacing: 10) {
                                    Button {
                                        app.startPrivateRadio(autoPlay: true)
                                    } label: {
                                        HStack(spacing: 6) {
                                            if app.isLoadingRadio {
                                                ProgressView().controlSize(.small)
                                            } else {
                                                Image(systemName: app.radioCandidates.isEmpty ? "play.fill" : "arrow.clockwise")
                                            }
                                            Text(app.radioCandidates.isEmpty ? "radio.start" : "radio.refresh")
                                                .font(.system(size: 13, weight: .semibold))
                                        }
                                    }
                                    .buttonStyle(.glassProminent)
                                    .controlSize(.large)
                                    .disabled(app.isLoadingRadio)
                                }
                            }
                            .padding(.top, 4)
                        }
                        Spacer()
                    }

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
                                        .contentShape(Capsule())
                                }
                                .buttonStyle(.plain)
                                .glassEffect(
                                    selected
                                        ? .regular.tint(app.effectiveAccentColor.opacity(0.22)).interactive()
                                        : .regular.interactive(),
                                    in: .capsule
                                )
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
                                            .glassEffect(.regular, in: .capsule)
                                    }
                                }
                                .padding(.vertical, 2)
                            }
                        }
                    }

                    if app.radioCandidates.isEmpty {
                        emptyStateView(
                            systemImage: "dot.radiowaves.left.and.right",
                            message: String(localized: "radio.empty_hint")
                        )
                    } else {
                        VStack(spacing: 4) {
                            ForEach(app.radioCandidates) { candidate in
                                RadioCandidateRowView(
                                    candidate: candidate,
                                    reasonText: radioReasonText(candidate.reason),
                                    isCurrent: app.playback.currentTrack?.id == candidate.track.id,
                                    isPlaying: app.playback.isPlaying && app.playback.currentTrack?.id == candidate.track.id,
                                    isLiked: app.playback.likedIds.contains(candidate.track.id),
                                    accentColor: app.effectiveAccentColor,
                                    primaryText: primaryText,
                                    secondaryText: secondaryText,
                                    onPlay: { app.playTrack(candidate.track, fromList: app.radioCandidates.map(\.track)) },
                                    onToggleLike: { app.toggleFavorite(candidate.track) },
                                    onDislike: { app.dislikeRadioTrack(candidate) }
                                )
                            }
                        }
                    }
                }
                .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                .padding(.top, 20)
                .padding(.bottom, LiquidGlassMetrics.floatingDockScrollClearance)
            }
            .scrollEdgeEffectStyle(.soft, for: .all)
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

        return ZStack(alignment: .top) {
            LiquidGlassHeroBackdrop(
                artworkURL: heroArtwork,
                accentColor: fallbackTint,
                height: 290,
                useCoverArtwork: app.settings.dynamicCoverColor
            )

            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    // Apple Music Playlist Hero Header
                    HStack(alignment: .bottom, spacing: 22) {
                        ZStack {
                            if let heroArtwork {
                                CachedAsyncImage(urlString: heroArtwork, maxPixelSize: 340) {
                                    heroArtworkPlaceholder(symbol: fallbackSymbol, tint: fallbackTint)
                                }
                            } else {
                                heroArtworkPlaceholder(symbol: fallbackSymbol, tint: fallbackTint)
                            }
                        }
                        .frame(width: 156, height: 156)
                        .clipShape(RoundedRectangle(cornerRadius: LiquidGlassMetrics.heroCornerRadius, style: .continuous))
                        .shadow(color: .black.opacity(0.22), radius: 20, y: 10)

                        VStack(alignment: .leading, spacing: 8) {
                            if let src = userPlaylist?.source, !src.isEmpty {
                                Text(src.uppercased())
                                    .font(.system(size: 10.5, weight: .semibold))
                                    .foregroundStyle(app.effectiveAccentColor)
                                    .padding(.horizontal, 9)
                                    .padding(.vertical, 3)
                                    .background(app.effectiveAccentColor.opacity(0.14), in: Capsule())
                            }

                            Text(title)
                                .font(.system(size: 28, weight: .bold))
                                .tracking(-0.4)
                                .foregroundStyle(primaryText)
                                .lineLimit(2)

                            Text("\(tracks.count)")
                                .font(.system(size: 13, weight: .medium))
                                .monospacedDigit()
                                .foregroundStyle(secondaryText)

                            GlassEffectContainer(spacing: 10) {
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
                                        .buttonStyle(.glassProminent)
                                        .controlSize(.large)
                                    }

                                    if showImportLocalButton {
                                        Button {
                                            chooseLocalAudioFiles()
                                        } label: {
                                            Label("local.import_files", systemImage: "folder.badge.plus")
                                                .font(.system(size: 12.5, weight: .medium))
                                        }
                                        .buttonStyle(.glass)
                                        .controlSize(.large)

                                        Button {
                                            app.refreshLocalTracks()
                                        } label: {
                                            if app.isRefreshingLocalTracks {
                                                ProgressView().controlSize(.small)
                                            } else {
                                                Label("local.refresh", systemImage: "arrow.clockwise")
                                                    .font(.system(size: 12.5, weight: .medium))
                                            }
                                        }
                                        .buttonStyle(.glass)
                                        .controlSize(.large)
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
                                                    ProgressView().controlSize(.small)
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
                                        .buttonStyle(.glass)
                                        .controlSize(.large)
                                        .help(hasPending ? String(localized: "playlist.refresh.update_available") : "")
                                        .disabled(app.refreshingPlaylistId != nil || app.autoRefreshingPlaylistId != nil)
                                    }
                                }
                            }
                            .padding(.top, 4)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }

                    if !tracks.isEmpty {
                        LiquidGlassSearchField(
                            placeholder: "playlist.filter.placeholder",
                            text: $playlistFilterQuery,
                            compact: true
                        )
                        .frame(maxWidth: 340)
                    }

                    if filtered.isEmpty {
                        emptyStateView(
                            systemImage: showImportLocalButton ? "tray.and.arrow.down" : "music.note.list",
                            message: String(localized: showImportLocalButton ? "local.drop_hint" : "inspector.empty")
                        )
                    } else {
                        makeTrackTable(tracks: filtered, removableListId: listId)
                    }
                }
                .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                .padding(.top, 20)
                .padding(.bottom, LiquidGlassMetrics.floatingDockScrollClearance)
            }
            .scrollEdgeEffectStyle(.soft, for: .all)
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
                .glassEffect(.regular, in: .circle)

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
        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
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

    private func makeTrackTable(tracks: [MusicTrack], removableListId: String?) -> some View {
        TrackListTableView(
            tracks: tracks,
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

private struct SongListCardView: View {
    let item: SongListItem
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onOpen: () -> Void
    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @State private var isHovered = false

    var body: some View {
        let effectiveHovered = isHovered && !hoverOcclusion.isBackgroundOccluded
        VStack(alignment: .leading, spacing: 9) {
            ZStack {
                CachedAsyncImage(urlString: item.img, maxPixelSize: 380) {
                    RoundedRectangle(cornerRadius: LiquidGlassMetrics.cardCornerRadius, style: .continuous)
                        .fill(accentColor.opacity(0.14))
                        .overlay(
                            Image(systemName: "music.note.list")
                                .font(.system(size: 28, weight: .light))
                                .foregroundStyle(accentColor.opacity(0.75))
                        )
                }
                .aspectRatio(1, contentMode: .fill)
                .clipShape(RoundedRectangle(cornerRadius: LiquidGlassMetrics.cardCornerRadius, style: .continuous))

                // Top-right play count capsule with subtle scrim for bright cover readability
                if let playCount = item.playCount, !playCount.isEmpty {
                    VStack {
                        HStack {
                            Spacer()
                            Text(playCount)
                                .font(.system(size: 10.5, weight: .semibold))
                                .monospacedDigit()
                                .foregroundStyle(.white)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3.5)
                                .background(Color.black.opacity(0.28), in: Capsule())
                                .glassEffect(.clear, in: .capsule)
                                .padding(8)
                        }
                        Spacer()
                    }
                }

                // Bottom-right hover play indicator in Liquid Glass
                VStack {
                    Spacer()
                    HStack {
                        Spacer()
                        Image(systemName: "play.fill")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(.white)
                            .offset(x: 1)
                            .frame(width: 34, height: 34)
                            .glassEffect(.clear.interactive(), in: .circle)
                            .padding(10)
                            .opacity(effectiveHovered ? 1 : 0)
                            .scaleEffect(effectiveHovered ? 1 : 0.85)
                    }
                }
            }
            .shadow(
                color: .black.opacity(effectiveHovered ? 0.24 : 0.12),
                radius: effectiveHovered ? 18 : 10,
                y: effectiveHovered ? 8 : 4
            )
            .scaleEffect(effectiveHovered ? 1.025 : 1.0)
            .animation(.spring(response: 0.28, dampingFraction: 0.82), value: effectiveHovered)

            VStack(alignment: .leading, spacing: 2) {
                Text(item.name)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(primaryText)
                    .lineLimit(2)
                    .truncationMode(.tail)

                if !item.author.isEmpty {
                    Text(item.author)
                        .font(.system(size: 11.5))
                        .foregroundStyle(secondaryText)
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
            }
        }
        .contentShape(Rectangle())
        .onHover { isHovered = $0 }
        .onTapGesture(perform: onOpen)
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

    @State private var layoutBucket: TrackTableLayoutBucket = .regular

    var body: some View {
        let showAlbum = layoutBucket.showAlbum
        let artistWidth = layoutBucket.artistWidth
        let albumWidth = layoutBucket.albumWidth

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
            .foregroundStyle(secondaryText.opacity(0.82))
            .padding(.horizontal, 12)
            .padding(.vertical, 8)

            Divider()
                .opacity(0.6)
                .padding(.bottom, 4)

            LazyVStack(spacing: 2) {
                ForEach(Array(tracks.enumerated()), id: \.element.id) { index, track in
                    let isCur = track.id == currentTrackId
                    TrackRowView(
                        index: index + 1,
                        track: track,
                        isCurrent: isCur,
                        isPlaying: isCur && isPlaying,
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
        }
        .onGeometryChange(for: TrackTableLayoutBucket.self) { proxy in
            TrackTableLayoutBucket(width: proxy.size.width)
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
    let artistWidth: CGFloat
    let albumWidth: CGFloat
    let showAlbum: Bool
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onPlay: () -> Void
    let onEnqueueNext: () -> Void
    let onToggleLike: () -> Void

    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @State private var isHovered = false

    var body: some View {
        let effectiveHovered = isHovered && !hoverOcclusion.isBackgroundOccluded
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
                        if effectiveHovered || isCurrent {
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
                .buttonStyle(.plain)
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
                if effectiveHovered {
                    HoverCapsuleIconButton(
                        systemImage: isLiked ? "heart.fill" : "heart",
                        fontSize: 12,
                        size: 26,
                        foreground: isLiked ? Color.red : secondaryText,
                        hoverForeground: isLiked ? Color.red : primaryText,
                        action: onToggleLike
                    )

                    HoverCapsuleIconButton(
                        systemImage: "text.line.first.and.arrowtriangle.forward",
                        fontSize: 12,
                        size: 26,
                        foreground: secondaryText,
                        hoverForeground: primaryText,
                        action: onEnqueueNext
                    )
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
        .background(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .fill(
                    isCurrent
                        ? accentColor.opacity(0.11)
                        : (effectiveHovered ? Color.primary.opacity(0.055) : Color.clear)
                )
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
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onPlay: () -> Void
    let onToggleLike: () -> Void
    let onDislike: () -> Void

    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @State private var isHovered = false

    var body: some View {
        let effectiveHovered = isHovered && !hoverOcclusion.isBackgroundOccluded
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
                    } else if effectiveHovered {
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
            .buttonStyle(.plain)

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
                }
                .buttonStyle(.plain)

                Button(action: onDislike) {
                    Image(systemName: "hand.thumbsdown")
                        .font(.system(size: 13))
                        .foregroundStyle(secondaryText)
                }
                .buttonStyle(.plain)
                .help(String(localized: "radio.dislike"))

                Button(action: onPlay) {
                    Image(systemName: "play.fill")
                        .font(.system(size: 13))
                        .foregroundStyle(accentColor)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(isCurrent ? accentColor.opacity(0.11) : (effectiveHovered ? Color.primary.opacity(0.05) : Color.clear))
        )
        .contentShape(Rectangle())
        .onHover { isHovered = $0 }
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
    let primaryText: Color
    let secondaryText: Color

    @State private var selectedTab: StatsTabOption = .overview
    @State private var trendRange: StatsTrendRange = .days7
    @State private var selectedArtist: String? = nil
    @State private var hoveredTrendPointId: String? = nil

    var body: some View {
        let snap = app.statsSnapshot
        let filteredTracks = app.statsTopTracks(forArtist: selectedArtist)

        ZStack(alignment: .top) {
            LiquidGlassHeroBackdrop(
                artworkURL: snap.topTracks.first?.img,
                accentColor: app.effectiveAccentColor,
                height: 220,
                useCoverArtwork: app.settings.dynamicCoverColor
            )

            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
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
                            .background(app.effectiveAccentColor.opacity(0.14), in: Capsule())
                            .overlay(
                                Capsule().strokeBorder(app.effectiveAccentColor.opacity(0.24), lineWidth: 0.6)
                            )
                        }

                        Spacer(minLength: 12)

                        LiquidGlassSegmentPicker(
                            options: StatsTabOption.allCases,
                            selection: $selectedTab,
                            title: { $0.labelKey },
                            accentColor: app.effectiveAccentColor
                        )
                    }

                    if selectedTab == .overview {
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

                                ScrollView(.horizontal, showsIndicators: false) {
                                    GlassEffectContainer(spacing: 8) {
                                        HStack(spacing: 8) {
                                            artistFilterPill(label: String(localized: "stats.filter.all"), count: nil, isSelected: selectedArtist == nil) {
                                                selectedArtist = nil
                                            }
                                            ForEach(snap.topArtists.prefix(16)) { artist in
                                                let active = selectedArtist == artist.singer
                                                artistFilterPill(label: artist.singer, count: artist.playCount, isSelected: active) {
                                                    selectedArtist = active ? nil : artist.singer
                                                }
                                            }
                                        }
                                        .padding(.vertical, 3)
                                    }
                                }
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
                                    GlassEffectContainer(spacing: 8) {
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
                                            .buttonStyle(.glassProminent)
                                            .controlSize(.regular)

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
                                                    .foregroundStyle(primaryText)
                                                    .padding(.horizontal, 12)
                                                    .padding(.vertical, 6)
                                                    .contentShape(Capsule())
                                            }
                                            .buttonStyle(.plain)
                                            .glassEffect(.regular.interactive(), in: .capsule)
                                        }
                                    }
                                }
                            }

                            if filteredTracks.isEmpty {
                                statsEmptyCard(symbol: "clock.arrow.circlepath", message: String(localized: "stats.empty"))
                            } else {
                                VStack(spacing: 4) {
                                    ForEach(Array(filteredTracks.enumerated()), id: \.element.id) { idx, entry in
                                        StatsTopTrackRowView(
                                            rank: idx + 1,
                                            entry: entry,
                                            accentColor: app.effectiveAccentColor,
                                            primaryText: primaryText,
                                            secondaryText: secondaryText,
                                            onPlay: {
                                                let all = filteredTracks.compactMap { $0.toMusicTrack() }
                                                if let t = entry.toMusicTrack() {
                                                    app.playTrack(t, fromList: all.isEmpty ? [t] : all)
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        if snap.recentHistory.isEmpty {
                            statsEmptyCard(symbol: "music.note.list", message: String(localized: "stats.recent.empty"))
                        } else {
                            LazyVStack(spacing: 4) {
                                ForEach(Array(snap.recentHistory.enumerated()), id: \.offset) { _, entry in
                                    StatsRecentPlayRowView(
                                        entry: entry,
                                        timeText: formatRecentTime(entry.playedAt),
                                        accentColor: app.effectiveAccentColor,
                                        primaryText: primaryText,
                                        secondaryText: secondaryText,
                                        onPlay: {
                                            if let track = app.resolveRecentTrack(entry) {
                                                app.playTrack(track)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                .padding(.horizontal, LiquidGlassMetrics.pageHorizontalPadding)
                .padding(.top, 20)
                .padding(.bottom, LiquidGlassMetrics.floatingDockScrollClearance)
            }
            .scrollEdgeEffectStyle(.soft, for: .all)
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
                Text(formatStatsDuration(snap.totalSeconds))
                    .font(.system(size: 32, weight: .bold))
                    .monospacedDigit()
                    .foregroundStyle(primaryText)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            Divider().frame(height: 44).opacity(0.4)

            HStack(spacing: 24) {
                summarySubMetric(title: "stats.today", value: formatStatsDuration(snap.todaySeconds), symbol: "sun.max.fill")
                summarySubMetric(title: "stats.week", value: formatStatsDuration(snap.weekSeconds), symbol: "calendar")
                summarySubMetric(title: "stats.total_plays", value: "\(snap.totalPlays)", symbol: "play.circle.fill")
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 18)
        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func summarySubMetric(title: LocalizedStringKey, value: String, symbol: String) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack(spacing: 5) {
                Image(systemName: symbol)
                    .font(.system(size: 10.5, weight: .semibold))
                    .foregroundStyle(app.effectiveAccentColor)
                Text(title)
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(secondaryText)
            }
            Text(value)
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

            HStack(alignment: .bottom, spacing: trendRange == .days7 ? 12 : 4) {
                ForEach(points) { pt in
                    let ratio = CGFloat(pt.seconds) / CGFloat(safeMax)
                    let isPeak = maxSec > 0 && pt.seconds == maxSec
                    let isHovered = hoveredTrendPointId == pt.id
                    VStack(spacing: 6) {
                        Spacer(minLength: 0)
                        Capsule(style: .continuous)
                            .fill(
                                pt.seconds > 0
                                    ? (isPeak || isHovered ? app.effectiveAccentColor : app.effectiveAccentColor.opacity(0.62))
                                    : Color.primary.opacity(0.10)
                            )
                            .frame(
                                maxWidth: trendRange == .days7 ? 24 : .infinity,
                                minHeight: pt.seconds > 0 ? max(7, ratio * 92) : 4,
                                maxHeight: pt.seconds > 0 ? max(7, ratio * 92) : 4
                            )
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
            .frame(height: 116)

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
        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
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
                                Capsule()
                                    .fill(isTop ? app.effectiveAccentColor : app.effectiveAccentColor.opacity(0.45))
                                    .frame(width: max(sec > 0 ? 6 : 0, geo.size.width * frac))
                            }
                        }
                        .frame(height: 6)
                    }
                }
            }
        }
        .padding(18)
        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }

    private func artistFilterPill(
        label: String,
        count: Int?,
        isSelected: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 5) {
                Text(label)
                    .font(.system(size: 12.5, weight: isSelected ? .semibold : .medium))
                    .foregroundStyle(isSelected ? app.effectiveAccentColor : primaryText)
                if let count {
                    Text("\(count)")
                        .font(.system(size: 11, weight: .semibold))
                        .monospacedDigit()
                        .foregroundStyle(isSelected ? app.effectiveAccentColor : secondaryText)
                }
            }
            .padding(.horizontal, 13)
            .padding(.vertical, 7)
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .glassEffect(
            isSelected
                ? .regular.tint(app.effectiveAccentColor.opacity(0.22)).interactive()
                : .regular.interactive(),
            in: .capsule
        )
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
        .glassEffect(.regular, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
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
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onPlay: () -> Void
    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @State private var isHovered = false

    var body: some View {
        let effectiveHovered = isHovered && !hoverOcclusion.isBackgroundOccluded
        HStack(spacing: 12) {
            ZStack {
                CachedAsyncImage(urlString: entry.img, maxPixelSize: 80) {
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .fill(accentColor.opacity(0.12))
                        .overlay(Image(systemName: "music.note").font(.system(size: 12)).foregroundStyle(accentColor))
                }
                if effectiveHovered {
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
        .background(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .fill(effectiveHovered ? Color.primary.opacity(0.055) : Color.clear)
        )
        .contentShape(Rectangle())
        .onHover { isHovered = $0 }
        .onTapGesture(perform: onPlay)
    }
}

private struct StatsTopTrackRowView: View {
    let rank: Int
    let entry: StatTrackEntry
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let onPlay: () -> Void
    @Environment(HoverOcclusionModel.self) private var hoverOcclusion
    @State private var isHovered = false

    var body: some View {
        let effectiveHovered = isHovered && !hoverOcclusion.isBackgroundOccluded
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
                if effectiveHovered {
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
        .background(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .fill(effectiveHovered ? Color.primary.opacity(0.055) : Color.clear)
        )
        .contentShape(Rectangle())
        .onHover { isHovered = $0 }
        .onTapGesture(perform: onPlay)
    }
}
