import SwiftUI
import XmusicCore

struct MainWindowView: View {
    @Environment(AppStateModel.self) private var app
    @Environment(\.colorScheme) private var colorScheme
    @FocusState private var isCommandInputFocused: Bool

    private var palette: XmusicMacPalette {
        let seed = XmusicThemeSeeds.find(id: app.settings.themeSeedId).color
        return XmusicColorEngine.buildMacPalette(seed: seed, isDark: colorScheme == .dark)
    }

    private var canvasColor: Color {
        Color(
            red: palette.canvasBackground.r,
            green: palette.canvasBackground.g,
            blue: palette.canvasBackground.b
        )
    }

    private var primaryText: Color {
        Color(red: palette.textPrimary.r, green: palette.textPrimary.g, blue: palette.textPrimary.b)
    }

    private var secondaryText: Color {
        Color(red: palette.textSecondary.r, green: palette.textSecondary.g, blue: palette.textSecondary.b)
    }

    private var borderColor: Color {
        Color(
            red: palette.hairlineBorder.r,
            green: palette.hairlineBorder.g,
            blue: palette.hairlineBorder.b,
            opacity: palette.hairlineBorder.a
        )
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
                        .padding(.bottom, 86)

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
                        secondaryText: secondaryText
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

    private var contentArea: some View {
        VStack(alignment: .leading, spacing: 16) {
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
                    TextField("command.palette.placeholder", text: $app.searchQuery)
                        .textFieldStyle(.plain)
                        .font(.system(size: 15))
                        .focused($isCommandInputFocused)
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
                    commandRow("command.palette.sync_now", systemImage: "arrow.triangle.2.circlepath", shortcut: "⌘R") {
                        // Wired to XmusicSyncClient in M2
                    }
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

private struct FloatingPlayerDockView: View {
    @Environment(AppStateModel.self) private var app
    let accentColor: Color
    let primaryText: Color
    let secondaryText: Color
    let borderColor: Color

    var body: some View {
        HStack(spacing: 14) {
            RoundedRectangle(cornerRadius: 8, style: .continuous)
                .fill(accentColor.opacity(0.16))
                .frame(width: 44, height: 44)
                .overlay(
                    Image(systemName: "music.note")
                        .foregroundStyle(accentColor)
                )

            VStack(alignment: .leading, spacing: 2) {
                Text(app.playback.currentTrack?.name ?? String(localized: "dock.no_track"))
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(primaryText)
                    .lineLimit(1)
                    .truncationMode(.tail)
                Text(app.playback.currentTrack?.singer ?? String(localized: "dock.no_artist"))
                    .font(.system(size: 11))
                    .foregroundStyle(secondaryText)
                    .lineLimit(1)
                    .truncationMode(.tail)
            }
            .frame(minWidth: 140, maxWidth: 220, alignment: .leading)

            Spacer(minLength: 8)

            HStack(spacing: 12) {
                Button {} label: {
                    Image(systemName: "backward.fill")
                }
                .buttonStyle(.plain)
                .help(String(localized: "dock.previous"))

                Button {
                    app.playback.togglePlayPause()
                } label: {
                    Image(systemName: app.playback.isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 34, height: 34)
                        .background(accentColor, in: Circle())
                }
                .buttonStyle(.plain)
                .help(String(localized: "dock.play_pause"))

                Button {} label: {
                    Image(systemName: "forward.fill")
                }
                .buttonStyle(.plain)
                .help(String(localized: "dock.next"))
            }

            Spacer(minLength: 8)

            Text(formatPlayTime(app.progress.currentSeconds))
                .font(.system(size: 11))
                .monospacedDigit()
                .foregroundStyle(secondaryText)

            Button {
                app.playback.isLiked.toggle()
            } label: {
                Image(systemName: app.playback.isLiked ? "heart.fill" : "heart")
                    .foregroundStyle(app.playback.isLiked ? Color.red : secondaryText)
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
        .frame(maxWidth: 760)
        .frame(height: 62)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .strokeBorder(borderColor, lineWidth: 0.5)
        )
        .shadow(color: .black.opacity(0.14), radius: 18, y: 8)
    }
}

private struct QueueInspectorView: View {
    let tracks: [MusicTrack]
    let secondaryText: Color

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
                }
                .listStyle(.plain)
            }
        }
    }
}
