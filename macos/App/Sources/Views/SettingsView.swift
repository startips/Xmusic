import AppKit
import SwiftUI
import UniformTypeIdentifiers
import XmusicCore

struct SettingsView: View {
    private enum LogFilterGroup: String, CaseIterable, Identifiable {
        case all
        case error
        case playbackSource
        case other

        var id: String { rawValue }
    }

    private struct SettingsTabDescriptor: Identifiable {
        let tab: SettingsTab
        let titleKey: LocalizedStringKey
        let systemImage: String

        var id: SettingsTab { tab }
    }

    private static let tabDescriptors: [SettingsTabDescriptor] = [
        .init(tab: .general, titleKey: "settings.tab.general", systemImage: "gearshape"),
        .init(tab: .audio, titleKey: "settings.tab.audio", systemImage: "speaker.wave.2"),
        .init(tab: .dsp, titleKey: "settings.tab.dsp", systemImage: "slider.vertical.3"),
        .init(tab: .sources, titleKey: "settings.tab.sources", systemImage: "shippingbox"),
        .init(tab: .sync, titleKey: "settings.tab.sync", systemImage: "icloud"),
        .init(tab: .storage, titleKey: "settings.tab.storage", systemImage: "internaldrive"),
        .init(tab: .shortcuts, titleKey: "settings.tab.shortcuts", systemImage: "keyboard"),
        .init(tab: .logs, titleKey: "settings.tab.logs", systemImage: "doc.text.magnifyingglass"),
        .init(tab: .about, titleKey: "settings.tab.about", systemImage: "info.circle"),
    ]

    @Environment(AppStateModel.self) private var app
    @Environment(\.colorScheme) private var colorScheme
    @State private var logFilter: LogFilterGroup = .all
    @State private var logSearchQuery: String = ""
    @State private var hoveredTab: SettingsTab? = nil
    @Namespace private var selectedTabNS
    @Namespace private var hoverTabNS

    var body: some View {
        VStack(spacing: 0) {
            settingsTabBar

            Rectangle()
                .fill(Color.primary.opacity(colorScheme == .dark ? 0.09 : 0.07))
                .frame(height: 0.5)

            ZStack {
                Group {
                    switch app.selectedSettingsTab {
                    case .general:
                        generalTab
                    case .audio:
                        audioAndLyricsTab
                    case .dsp:
                        dspTab
                    case .sources:
                        sourcesTab
                    case .sync:
                        syncTab
                    case .storage:
                        storageTab
                    case .shortcuts:
                        shortcutsTab
                    case .logs:
                        logsTab
                    case .about:
                        aboutTab
                    }
                }
                .id(app.selectedSettingsTab)
                .transition(Motion.crispPageFade)
            }
            .animation(Motion.pageFade, value: app.selectedSettingsTab)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .frame(width: 760)
        .frame(minHeight: 480, maxHeight: 660)
        .tint(app.effectiveAccentColor)
    }

    /// Top magnetic rounded-pill tab strip matching the main window's hover highlight language,
    /// deliberately calm without icon bounce or jelly squash.
    private var settingsTabBar: some View {
        let accent = app.effectiveAccentColor
        let selectedTab = app.selectedSettingsTab
        let hasUpdate = app.updater.hasAvailableUpdate
        let selectedFill = accent.opacity(colorScheme == .dark ? 0.24 : 0.15)
        let hoverFill = colorScheme == .dark ? Color.white.opacity(0.095) : Color.black.opacity(0.055)

        return HStack(spacing: 4) {
            ForEach(Self.tabDescriptors) { item in
                let isSelected = selectedTab == item.tab
                let isHovered = hoveredTab == item.tab && !isSelected

                Button {
                    withAnimation(Motion.glide) {
                        app.selectedSettingsTab = item.tab
                    }
                } label: {
                    VStack(spacing: 4) {
                        ZStack(alignment: .topTrailing) {
                            Image(systemName: item.systemImage)
                                .font(.system(size: 16, weight: isSelected ? .semibold : .medium))
                                .foregroundStyle(
                                    isSelected ? accent : (isHovered ? Color.primary : Color.secondary)
                                )
                                .frame(width: 22, height: 20, alignment: .center)

                            if item.tab == .about && hasUpdate {
                                Circle()
                                    .fill(Color.red)
                                    .frame(width: 7, height: 7)
                                    .overlay(
                                        Circle()
                                            .stroke(Color(nsColor: .windowBackgroundColor), lineWidth: 1.2)
                                    )
                                    .offset(x: 3, y: -2)
                            }
                        }

                        Text(item.titleKey)
                            .font(.system(size: 11, weight: isSelected ? .semibold : .medium))
                            .foregroundStyle(
                                isSelected ? Color.primary : (isHovered ? Color.primary : Color.primary.opacity(0.75))
                            )
                            .lineLimit(1)
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 7)
                    .frame(minWidth: 62)
                    .background {
                        ZStack {
                            if isHovered {
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .fill(hoverFill)
                                    .matchedGeometryEffect(id: "settingsHoverTabPill", in: hoverTabNS)
                            }
                            if isSelected {
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .fill(selectedFill)
                                    .matchedGeometryEffect(id: "settingsSelectedTabPill", in: selectedTabNS)
                            }
                        }
                    }
                    .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                .buttonStyle(.plain)
                .onHover { inside in
                    withAnimation(Motion.hover) {
                        if inside {
                            hoveredTab = item.tab
                        } else if hoveredTab == item.tab {
                            hoveredTab = nil
                        }
                    }
                }
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity)
        .background(Color.primary.opacity(colorScheme == .dark ? 0.032 : 0.024))
        .onHover { inside in
            if !inside {
                withAnimation(Motion.hover) {
                    hoveredTab = nil
                }
            }
        }
    }

    private func settingBinding<T: Equatable>(
        _ keyPath: WritableKeyPath<AppSettings, T>,
        markSync: Bool? = nil
    ) -> Binding<T> {
        Binding(
            get: { app.settings[keyPath: keyPath] },
            set: { newValue in
                guard app.settings[keyPath: keyPath] != newValue else { return }
                app.settings[keyPath: keyPath] = newValue
                app.persistSettings(markSync: markSync)
            }
        )
    }

    private var generalTab: some View {
        ScrollView {
            Form {
                Picker("settings.theme.mode", selection: settingBinding(\.themeMode)) {
                    Text("settings.theme.mode.system").tag(ThemeMode.system)
                    Text("settings.theme.mode.light").tag(ThemeMode.light)
                    Text("settings.theme.mode.dark").tag(ThemeMode.dark)
                }
                .pickerStyle(.segmented)

                Toggle("settings.theme.use_system_accent", isOn: Binding(
                    get: { !app.settings.dynamicCoverColor && app.settings.macUseSystemAccent },
                    set: { enabled in
                        app.settings.macUseSystemAccent = enabled
                        if enabled {
                            app.settings.dynamicCoverColor = false
                        }
                        app.persistSettings()
                    }
                ))

                Toggle("settings.theme.dynamic_cover_color", isOn: Binding(
                    get: { app.settings.dynamicCoverColor },
                    set: { enabled in
                        app.settings.dynamicCoverColor = enabled
                        if enabled {
                            app.settings.macUseSystemAccent = false
                        }
                        app.persistSettings()
                    }
                ))

                let usingCustomSeed = !app.settings.macUseSystemAccent && !app.settings.dynamicCoverColor
                HStack(spacing: 10) {
                    ForEach(XmusicThemeSeeds.options) { option in
                        let selected = usingCustomSeed && app.settings.themeSeedId == option.id
                        Button {
                            app.settings.macUseSystemAccent = false
                            app.settings.dynamicCoverColor = false
                            app.settings.themeSeedId = option.id
                            app.persistSettings()
                        } label: {
                            Circle()
                                .fill(Color(red: option.color.r, green: option.color.g, blue: option.color.b))
                                .frame(width: 24, height: 24)
                                .overlay(
                                    Circle()
                                        .strokeBorder(Color.primary.opacity(selected ? 0.85 : 0.14), lineWidth: selected ? 2.2 : 0.5)
                                )
                                .opacity(usingCustomSeed ? 1.0 : 0.48)
                        }
                        .buttonStyle(.plain)
                        .help(seedDisplayName(option.id))
                    }
                }
                .padding(.vertical, 4)

                Toggle("settings.theme.dynamic_bg", isOn: settingBinding(\.dynamicBg))

                Picker(selection: settingBinding(\.macInterfaceMotion)) {
                    Text("settings.theme.motion.lively").tag(InterfaceMotion.lively)
                    Text("settings.theme.motion.calm").tag(InterfaceMotion.calm)
                } label: {
                    Text("settings.theme.motion")
                    Text("settings.theme.motion.hint")
                }

                Picker("settings.theme.progress_effect", selection: settingBinding(\.macProgressEffect)) {
                    Text("settings.theme.progress_effect.wave").tag(ProgressEffect.wave)
                    Text("settings.theme.progress_effect.bars").tag(ProgressEffect.bars)
                    Text("settings.theme.progress_effect.off").tag(ProgressEffect.off)
                }

                Toggle("settings.window.menubar_icon", isOn: settingBinding(\.macMenuBarIconEnabled, markSync: false))

                Toggle("settings.window.menubar_lyric", isOn: settingBinding(\.macMenuBarLyricEnabled))
                    .disabled(!app.settings.macMenuBarIconEnabled)

                Toggle("settings.window.hide_on_close", isOn: settingBinding(\.macHideToMenuBarOnClose))
            }
            .formStyle(.grouped)
            .padding(16)
        }
    }

    private var audioAndLyricsTab: some View {
        ScrollView {
            Form {
                Section("settings.audio.section") {
                    Picker("settings.audio.quality", selection: settingBinding(\.playQuality)) {
                        Text("SD (128k)").tag("128k")
                        Text("HQ (320k)").tag("320k")
                        Text("SQ (FLAC)").tag("flac")
                        Text("HR (Hi-Res 24-bit)").tag("flac24bit")
                    }

                    HStack {
                        Picker("settings.audio.output_device", selection: Binding(
                            get: { app.settings.macOutputDeviceUID ?? "" },
                            set: {
                                app.settings.macOutputDeviceUID = $0.isEmpty ? nil : $0
                                app.persistSettings()
                            }
                        )) {
                            Text("settings.audio.output_default").tag("")
                            if let uid = app.settings.macOutputDeviceUID,
                               !uid.isEmpty,
                               !app.outputDevices.contains(where: { $0.uid == uid }) {
                                Text("settings.audio.output_unavailable").tag(uid)
                            }
                            ForEach(app.outputDevices) { dev in
                                Text("\(dev.name) (\(Int(dev.nominalSampleRate / 1000))kHz)").tag(dev.uid)
                            }
                        }
                        Button {
                            app.refreshOutputDevices()
                        } label: {
                            Image(systemName: "arrow.clockwise")
                        }
                        .buttonStyle(.borderless)
                    }

                    Toggle("settings.audio.soft_play_pause", isOn: settingBinding(\.softPlayPause))
                }

                Section("settings.lyrics.section") {
                    Toggle("settings.lyrics.translation", isOn: settingBinding(\.showLyricTranslation))

                    Toggle("settings.lyrics.roma", isOn: settingBinding(\.showLyricRoma))

                    Toggle("menu.toggle_lyrics", isOn: settingBinding(\.desktopLyricEnabled))

                    Toggle("desktop_lyrics.lock", isOn: settingBinding(\.desktopLyricLocked))
                        .disabled(!app.settings.desktopLyricEnabled)

                    HStack {
                        Text("settings.lyrics.font_size")
                        Slider(
                            value: Binding(
                                get: { Double(app.settings.desktopLyricFontSize) },
                                set: {
                                    app.settings.desktopLyricFontSize = Int($0.rounded())
                                    app.persistSettings()
                                }
                            ),
                            in: 12...32,
                            step: 1
                        )
                        Text("\(app.settings.desktopLyricFontSize) pt")
                            .monospacedDigit()
                            .frame(width: 44, alignment: .trailing)
                    }
                }
            }
            .formStyle(.grouped)
            .padding(16)
        }
    }

    private var dspTab: some View {
        ScrollView {
            Form {
                Section("eq.section.engine") {
                    Toggle("eq.enable", isOn: settingBinding(\.eqEnabled))

                    Toggle("eq.volume_norm", isOn: settingBinding(\.volumeNorm))

                    Picker("eq.preset", selection: Binding(
                        get: { app.settings.eqPreset },
                        set: { app.applyEqPreset($0) }
                    )) {
                        Text("eq.preset.flat").tag("flat")
                        Text("eq.preset.pop").tag("pop")
                        Text("eq.preset.rock").tag("rock")
                        Text("eq.preset.classical").tag("classical")
                        Text("eq.preset.jazz").tag("jazz")
                        Text("eq.preset.vocal").tag("vocal")
                        Text("eq.preset.bass").tag("bass")
                        if app.settings.eqPreset == "custom" {
                            Text("eq.preset.custom").tag("custom")
                        }
                        if !app.customEqProfiles.isEmpty {
                            Divider()
                            ForEach(app.customEqProfiles) { profile in
                                Text(profile.name).tag(profile.id)
                            }
                        }
                    }
                }

                Section("eq.section.bands") {
                    ForEach(0..<5, id: \.self) { idx in
                        let freq = DspConfig.centerFreqsHz[idx]
                        let freqLabel = freq >= 1000 ? String(format: "%.1f kHz", Double(freq) / 1000.0) : "\(freq) Hz"
                        let mb = idx < app.settings.eqBands.count ? app.settings.eqBands[idx] : 0
                        HStack(spacing: 12) {
                            Text(freqLabel)
                                .font(.system(size: 12, weight: .medium))
                                .monospacedDigit()
                                .frame(width: 62, alignment: .leading)
                            Slider(
                                value: Binding(
                                    get: { Double(mb) / 100.0 },
                                    set: { newDb in
                                        var next = DspConfig.clampBands(app.settings.eqBands)
                                        next[idx] = Int((newDb * 100.0).rounded())
                                        app.settings.eqBands = next
                                        app.settings.eqPreset = "custom"
                                        app.persistSettings()
                                    }
                                ),
                                in: -15.0...15.0,
                                step: 0.5
                            )
                            .disabled(!app.settings.eqEnabled)
                            Text(String(format: "%+.1f dB", Double(mb) / 100.0))
                                .font(.system(size: 11))
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                                .frame(width: 58, alignment: .trailing)
                        }
                    }
                }

                Section("eq.section.enhancers") {
                    HStack(spacing: 12) {
                        Text("eq.bass_boost")
                            .frame(width: 110, alignment: .leading)
                        Slider(
                            value: Binding(
                                get: { Double(app.settings.bassBoost) },
                                set: {
                                    app.settings.bassBoost = Int($0.rounded())
                                    app.persistSettings()
                                }
                            ),
                            in: 0...1000,
                            step: 25
                        )
                        .disabled(!app.settings.eqEnabled)
                        Text("\(app.settings.bassBoost / 10)%")
                            .font(.system(size: 11))
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .frame(width: 48, alignment: .trailing)
                    }

                    HStack(spacing: 12) {
                        Text("eq.loudness")
                            .frame(width: 110, alignment: .leading)
                        Slider(
                            value: Binding(
                                get: { Double(app.settings.loudnessGain) / 100.0 },
                                set: {
                                    app.settings.loudnessGain = Int(($0 * 100.0).rounded())
                                    app.persistSettings()
                                }
                            ),
                            in: 0...15,
                            step: 0.5
                        )
                        .disabled(!app.settings.eqEnabled)
                        Text(String(format: "+%.1f dB", Double(app.settings.loudnessGain) / 100.0))
                            .font(.system(size: 11))
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                            .frame(width: 56, alignment: .trailing)
                    }

                    HStack {
                        Button("eq.reset_flat") {
                            app.settings.eqBands = [0, 0, 0, 0, 0]
                            app.settings.bassBoost = 0
                            app.settings.loudnessGain = 0
                            app.settings.eqPreset = "flat"
                            app.persistSettings()
                        }
                        Spacer()
                        Button("eq.save_profile") {
                            let label = "EQ \(app.customEqProfiles.count + 1)"
                            app.saveCustomEqProfile(name: label)
                        }
                        .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor, compact: true))
                    }
                }

                if !app.customEqProfiles.isEmpty {
                    Section("eq.section.saved_profiles") {
                        ForEach(app.customEqProfiles) { profile in
                            HStack(spacing: 10) {
                                Text(profile.name)
                                    .font(.system(size: 13, weight: app.settings.eqPreset == profile.id ? .semibold : .regular))
                                Spacer()
                                if app.settings.eqPreset == profile.id {
                                    Image(systemName: "checkmark.circle.fill")
                                        .foregroundStyle(app.effectiveAccentColor)
                                } else {
                                    Button("settings.sources.activate") {
                                        app.applyEqPreset(profile.id)
                                    }
                                    .controlSize(.small)
                                }
                                HoverCapsuleIconButton(
                                    systemImage: "trash",
                                    fontSize: 12,
                                    size: 24,
                                    foreground: .secondary,
                                    hoverForeground: .red
                                ) {
                                    app.deleteCustomEqProfile(id: profile.id)
                                }
                                .help(Text("eq.delete_profile"))
                            }
                        }
                    }
                }
            }
            .formStyle(.grouped)
            .padding(16)
        }
    }

    private var sourcesTab: some View {
        @Bindable var app = app
        let orderedApis = app.orderedUserApis
        let hasSubscribedSources = orderedApis.contains { !$0.sourceUrl.isEmpty }
        return ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 8) {
                    TextField("settings.sources.url_placeholder", text: $app.sourceImportURL)
                        .textFieldStyle(.roundedBorder)
                    Button("settings.sources.import") {
                        app.importSourceFromURL()
                    }
                    .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor, compact: true))
                    .disabled(app.isImportingSource || app.isRefreshingSources || app.sourceImportURL.trimmingCharacters(in: .whitespaces).isEmpty)
                    Button("settings.sources.import_file") {
                        importSourceFileWithPanel()
                    }
                    .buttonStyle(SoftGlassPillButtonStyle(compact: true))
                    .disabled(app.isImportingSource || app.isRefreshingSources)
                    if hasSubscribedSources {
                        Button {
                            app.refreshSubscribedSources()
                        } label: {
                            Label("settings.sources.refresh", systemImage: "arrow.clockwise")
                        }
                        .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor, compact: true))
                        .disabled(app.isRefreshingSources || app.isImportingSource)
                        .help(Text("settings.sources.refresh_help"))
                    }
                    if app.isImportingSource || app.isRefreshingSources {
                        ProgressView().controlSize(.small)
                    }
                }

                if let err = app.sourceImportError {
                    Text(err)
                        .font(.system(size: 12))
                        .foregroundStyle(.red)
                }

                if let refreshMsg = app.sourceRefreshMessage {
                    Text(refreshMsg)
                        .font(.system(size: 12, weight: .medium))
                        .foregroundStyle(app.sourceRefreshIsError ? Color.red : app.effectiveAccentColor)
                }

                statusBanner

                Text("settings.sources.multi_switch_desc")
                    .font(.system(size: 11.5))
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)

                Divider()

                let disabledFallback = Set(app.settings.apiSourceDisabledFallbackIds)

                if orderedApis.isEmpty {
                    Text("settings.sources.empty")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .center)
                        .padding(.vertical, 20)
                } else {
                    ForEach(Array(orderedApis.enumerated()), id: \.element.id) { idx, api in
                        let isActive = api.id == app.activeApiId
                        let isFallbackOff = !isActive && disabledFallback.contains(api.id)
                        let isCooled = app.userApiHealthSnapshots[api.id]?.isGloballyCooledDown() == true
                        let isFailed: Bool = {
                            if case .failed = app.userApiStatusesById[api.id] { return true }
                            return false
                        }()

                        HStack(spacing: 10) {
                            if orderedApis.count > 1 {
                                Text("#\(idx + 1)")
                                    .font(.system(size: 11, weight: .semibold))
                                    .monospacedDigit()
                                    .foregroundStyle(.secondary)
                                    .frame(width: 22, alignment: .leading)
                            }
                            VStack(alignment: .leading, spacing: 2) {
                                HStack(spacing: 6) {
                                    Text(api.name)
                                        .font(.system(size: 13, weight: .semibold))
                                        .foregroundStyle(isFallbackOff ? .secondary : .primary)
                                    if !api.version.isEmpty {
                                        Text("v\(api.version)")
                                            .font(.system(size: 11))
                                            .monospacedDigit()
                                            .foregroundStyle(.secondary)
                                    }
                                    if isCooled {
                                        Text("settings.sources.badge_cooldown")
                                            .font(.system(size: 10, weight: .semibold))
                                            .foregroundStyle(.orange)
                                            .padding(.horizontal, 6)
                                            .padding(.vertical, 1)
                                            .background(Color.orange.opacity(0.14), in: Capsule())
                                    } else if isFailed {
                                        Text("settings.sources.badge_failed")
                                            .font(.system(size: 10, weight: .semibold))
                                            .foregroundStyle(.red)
                                            .padding(.horizontal, 6)
                                            .padding(.vertical, 1)
                                            .background(Color.red.opacity(0.14), in: Capsule())
                                    } else if isFallbackOff {
                                        Text("settings.sources.badge_fallback_off")
                                            .font(.system(size: 10, weight: .semibold))
                                            .foregroundStyle(.secondary)
                                            .padding(.horizontal, 6)
                                            .padding(.vertical, 1)
                                            .background(Color.secondary.opacity(0.14), in: Capsule())
                                    }
                                }
                                if !api.description.isEmpty {
                                    Text(api.description)
                                        .font(.system(size: 11))
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                            }
                            Spacer()
                            if orderedApis.count > 1 {
                                HStack(spacing: 2) {
                                    HoverCapsuleIconButton(
                                        systemImage: "chevron.up",
                                        fontSize: 11,
                                        size: 24,
                                        foreground: .secondary,
                                        hoverForeground: .primary
                                    ) {
                                        var ids = orderedApis.map(\.id)
                                        let moved = ids.remove(at: idx)
                                        ids.insert(moved, at: max(0, idx - 1))
                                        app.reorderSources(ids)
                                    }
                                    .disabled(idx == 0)

                                    HoverCapsuleIconButton(
                                        systemImage: "chevron.down",
                                        fontSize: 11,
                                        size: 24,
                                        foreground: .secondary,
                                        hoverForeground: .primary
                                    ) {
                                        var ids = orderedApis.map(\.id)
                                        let moved = ids.remove(at: idx)
                                        ids.insert(moved, at: min(ids.count, idx + 1))
                                        app.reorderSources(ids)
                                    }
                                    .disabled(idx == orderedApis.count - 1)
                                }
                            }
                            if isActive {
                                Text("settings.sources.active")
                                    .font(.system(size: 11, weight: .medium))
                                    .foregroundStyle(app.effectiveAccentColor)
                            } else {
                                HoverCapsuleIconButton(
                                    systemImage: isFallbackOff ? "slash.circle" : "arrow.left.arrow.right.circle.fill",
                                    fontSize: 13,
                                    size: 24,
                                    foreground: isFallbackOff ? Color.secondary : app.effectiveAccentColor,
                                    hoverForeground: isFallbackOff ? Color.primary : app.effectiveAccentColor
                                ) {
                                    app.setSourceFallbackEnabled(api.id, enabled: isFallbackOff)
                                }
                                .help(Text("settings.sources.toggle_fallback_help"))

                                Button("settings.sources.activate") {
                                    app.activateSource(api.id)
                                }
                                .controlSize(.small)
                            }
                            HoverCapsuleIconButton(
                                systemImage: "trash",
                                fontSize: 12,
                                size: 24,
                                foreground: .secondary,
                                hoverForeground: .red
                            ) {
                                app.removeSource(api.id)
                            }
                        }
                        .padding(.vertical, 6)
                    }
                }
            }
            .padding(20)
        }
    }

    private var syncTab: some View {
        @Bindable var app = app
        return ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if !app.syncState.isPaired {
                    Form {
                        TextField("sync.server_url", text: $app.syncServerUrlInput)
                            .textFieldStyle(.roundedBorder)
                        SecureField("sync.secret", text: $app.syncSecretInput)
                            .textFieldStyle(.roundedBorder)
                        TextField("sync.device_name", text: $app.syncDeviceNameInput)
                            .textFieldStyle(.roundedBorder)

                        HStack {
                            Spacer()
                            if app.syncState.isConnecting {
                                ProgressView().controlSize(.small)
                            }
                            Button("sync.pair") {
                                app.pairSyncServer()
                            }
                            .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor, compact: true))
                            .disabled(
                                app.syncState.isConnecting
                                    || app.syncServerUrlInput.trimmingCharacters(in: .whitespaces).isEmpty
                                    || app.syncSecretInput.trimmingCharacters(in: .whitespaces).isEmpty
                            )
                        }
                    }
                    .formStyle(.grouped)

                    if let err = app.syncState.lastError {
                        Text(err)
                            .font(.system(size: 12))
                            .foregroundStyle(.red)
                            .padding(.horizontal, 16)
                    }
                } else {
                    VStack(alignment: .leading, spacing: 12) {
                        HStack(spacing: 10) {
                            Circle()
                                .fill(app.syncState.isConnected ? Color.green : (app.syncState.isConnecting ? Color.orange : Color.secondary))
                                .frame(width: 9, height: 9)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(app.syncState.serverName.isEmpty ? app.syncState.serverUrl : app.syncState.serverName)
                                    .font(.system(size: 14, weight: .semibold))
                                HStack(spacing: 8) {
                                    Text(app.syncState.isConnected ? "sync.status.connected" : "sync.status.offline")
                                    if app.syncState.deviceCount > 0 {
                                        Text("· \(app.syncState.deviceCount)")
                                            .monospacedDigit()
                                    }
                                    if app.syncState.lastSyncAt > 0 {
                                        Text("· \(formatSyncTimestamp(app.syncState.lastSyncAt))")
                                            .monospacedDigit()
                                    }
                                }
                                .font(.system(size: 11))
                                .foregroundStyle(.secondary)
                            }
                            Spacer()
                            if app.syncState.isSyncing {
                                ProgressView().controlSize(.small)
                            }
                            Button("sync.now") {
                                app.syncNow()
                            }
                            .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor, compact: true))
                            .disabled(app.syncState.isSyncing)

                            Button("sync.unpair", role: .destructive) {
                                app.unpairSyncServer()
                            }
                            .buttonStyle(SoftGlassPillButtonStyle(compact: true))
                        }

                        if let err = app.syncState.lastError {
                            Text(err)
                                .font(.system(size: 12))
                                .foregroundStyle(.red)
                        }

                        Divider()

                        Text("sync.modules.title")
                            .font(.system(size: 13, weight: .semibold))

                        ForEach(SyncModule.allCases, id: \.rawValue) { mod in
                            Toggle(
                                isOn: Binding(
                                    get: { app.syncState.enabledModules.contains(mod.rawValue) },
                                    set: { app.setSyncModule(mod, enabled: $0) }
                                )
                            ) {
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(syncModuleLabel(mod))
                                        .font(.system(size: 13))
                                    if mod == .userApis {
                                        Text("sync.module.user_apis_note")
                                            .font(.system(size: 11))
                                            .foregroundStyle(.secondary)
                                    }
                                }
                            }
                        }

                        Divider()

                        HStack {
                            Text("sync.devices.title")
                                .font(.system(size: 13, weight: .semibold))
                            Spacer()
                            Button("sync.devices.refresh") {
                                app.refreshSyncDevices()
                            }
                            .controlSize(.small)
                            .disabled(app.isLoadingSyncDevices)
                        }

                        if app.syncDevices.isEmpty {
                            Text("sync.devices.empty")
                                .font(.system(size: 12))
                                .foregroundStyle(.secondary)
                        } else {
                            ForEach(app.syncDevices) { device in
                                HStack(spacing: 8) {
                                    Circle()
                                        .fill(device.online ? Color.green : Color.secondary.opacity(0.4))
                                        .frame(width: 7, height: 7)
                                    VStack(alignment: .leading, spacing: 1) {
                                        Text(device.name)
                                            .font(.system(size: 12, weight: .medium))
                                        Text(device.platform.uppercased())
                                            .font(.system(size: 10))
                                            .foregroundStyle(.secondary)
                                    }
                                    Spacer()
                                    if device.id == app.syncState.deviceId {
                                        Text("sync.devices.current")
                                            .font(.system(size: 11))
                                            .foregroundStyle(app.effectiveAccentColor)
                                    } else {
                                        Button("sync.devices.revoke", role: .destructive) {
                                            app.revokeSyncDevice(device.id)
                                        }
                                        .controlSize(.small)
                                    }
                                }
                            }
                        }
                    }
                    .padding(20)
                    .onAppear {
                        app.refreshSyncDevices()
                    }
                }
            }
        }
    }

    private var storageTab: some View {
        let mbUsed = Double(app.audioCacheSizeBytes) / (1024.0 * 1024.0)
        return ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                VStack(alignment: .leading, spacing: 10) {
                    Text("storage.cache.title")
                        .font(.system(size: 14, weight: .semibold))
                    HStack {
                        Text("storage.cache.used")
                            .font(.system(size: 12))
                            .foregroundStyle(.secondary)
                        Spacer()
                        Text(String(format: "%.1f MB", mbUsed))
                            .font(.system(size: 12, weight: .semibold))
                            .monospacedDigit()
                    }
                    HStack(spacing: 12) {
                        Text("storage.cache.limit")
                            .font(.system(size: 12))
                        Slider(
                            value: Binding(
                                get: { Double(app.settings.cacheMaxSizeMb) },
                                set: {
                                    app.settings.cacheMaxSizeMb = Int($0.rounded())
                                    app.persistSettings()
                                }
                            ),
                            in: 256...4096,
                            step: 256
                        )
                        Text("\(app.settings.cacheMaxSizeMb) MB")
                            .font(.system(size: 11))
                            .monospacedDigit()
                            .frame(width: 60, alignment: .trailing)
                    }
                    HStack(spacing: 10) {
                        Button("storage.cache.clear") {
                            app.clearAudioCache()
                        }
                        .controlSize(.small)

                        Button("storage.browse_cache.clear") {
                            app.clearBrowseCache()
                        }
                        .controlSize(.small)
                    }
                }

                Divider()

                VStack(alignment: .leading, spacing: 10) {
                    Text("settings.backup.title")
                        .font(.system(size: 14, weight: .semibold))
                    Text("settings.backup.subtitle")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)

                    HStack(spacing: 12) {
                        Button("settings.backup.export") {
                            exportBackupWithPanel()
                        }
                        .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor, compact: true))

                        Button("settings.backup.import") {
                            importBackupWithPanel()
                        }
                        .buttonStyle(SoftGlassPillButtonStyle(compact: true))
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(20)
            .onAppear {
                app.refreshAudioCacheStats()
            }
        }
    }

    private func exportBackupWithPanel() {
        guard let json = app.exportAllBackupJSON() else { return }
        let panel = NSSavePanel()
        panel.allowedContentTypes = [.json]
        panel.nameFieldStringValue = "xmusic-backup.json"
        if panel.runModal() == .OK, let url = panel.url {
            do {
                try Data(json.utf8).write(to: url, options: .atomic)
                app.showToast(String(localized: "toast.backup_exported"))
            } catch {
                app.showToast(String(format: String(localized: "toast.backup_export_failed"), error.localizedDescription))
            }
        }
    }

    private func importBackupWithPanel() {
        let panel = NSOpenPanel()
        panel.allowsMultipleSelection = false
        panel.canChooseDirectories = false
        var types: [UTType] = [.json]
        if let lxmc = UTType(filenameExtension: "lxmc") {
            types.append(lxmc)
        }
        panel.allowedContentTypes = types
        if panel.runModal() == .OK, let url = panel.url {
            app.importBackupOrPlaylist(from: url)
        }
    }

    private var statusBanner: some View {
        HStack(spacing: 8) {
            switch app.userApiStatus {
            case .idle:
                Circle().fill(Color.secondary.opacity(0.5)).frame(width: 8, height: 8)
                Text("settings.sources.status.idle")
            case .initializing(_, let name):
                ProgressView().controlSize(.mini)
                Text("\(name) — \(String(localized: "settings.sources.status.initializing"))")
            case .ready(_, let name, let sources):
                Circle().fill(Color.green).frame(width: 8, height: 8)
                Text("\(name): \(sources.keys.sorted().joined(separator: ", ").uppercased())")
            case .failed(_, let name, let err):
                Circle().fill(Color.red).frame(width: 8, height: 8)
                Text("\(name): \(err)").foregroundStyle(.red)
            }
        }
        .font(.system(size: 12))
    }

    private func syncModuleLabel(_ mod: SyncModule) -> LocalizedStringKey {
        switch mod {
        case .playlists: return "sync.module.playlists"
        case .listeningStats: return "sync.module.listening_stats"
        case .settings: return "sync.module.settings"
        case .eqProfiles: return "sync.module.eq_profiles"
        case .dislikeRules: return "sync.module.dislike_rules"
        case .userApis: return "sync.module.user_apis"
        }
    }

    private func formatSyncTimestamp(_ ms: Int64) -> String {
        let date = Date(timeIntervalSince1970: Double(ms) / 1000.0)
        let fmt = DateFormatter()
        fmt.timeStyle = .short
        fmt.dateStyle = .none
        return fmt.string(from: date)
    }

    private func seedDisplayName(_ seedId: String) -> String {
        switch seedId {
        case "xmusic": return String(localized: "theme.seed.xmusic")
        case "ocean": return String(localized: "theme.seed.ocean")
        case "iris": return String(localized: "theme.seed.iris")
        case "coral": return String(localized: "theme.seed.coral")
        case "amber": return String(localized: "theme.seed.amber")
        case "slate": return String(localized: "theme.seed.slate")
        default: return seedId
        }
    }

    private func importSourceFileWithPanel() {
        let panel = NSOpenPanel()
        panel.allowsMultipleSelection = false
        panel.canChooseDirectories = false
        var types: [UTType] = [.javaScript]
        if let jsType = UTType(filenameExtension: "js"), !types.contains(jsType) {
            types.append(jsType)
        }
        panel.allowedContentTypes = types
        if panel.runModal() == .OK, let url = panel.url {
            app.importSourceFromFile(url)
        }
    }

    private func exportLogsWithPanel() {
        let content = app.exportFullLogsText()
        let panel = NSSavePanel()
        panel.allowedContentTypes = [.plainText]
        panel.nameFieldStringValue = "xmusic-macos-runtime-log.txt"
        if panel.runModal() == .OK, let url = panel.url {
            do {
                try Data(content.utf8).write(to: url, options: .atomic)
                app.showToast(String(localized: "toast.logs_exported"))
            } catch {
                app.showToast(String(format: String(localized: "toast.logs_export_failed"), error.localizedDescription))
            }
        }
    }

    private var filteredLogEntries: [LogEntry] {
        let query = logSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return app.logEntries.filter { entry in
            switch logFilter {
            case .all:
                break
            case .error:
                if entry.level == .info && entry.category != .crash {
                    return false
                }
            case .playbackSource:
                if entry.category != .playback && entry.category != .userApi && entry.category != .sdk {
                    return false
                }
            case .other:
                if entry.category != .sync && entry.category != .data && entry.category != .radio && entry.category != .app {
                    return false
                }
            }
            if !query.isEmpty {
                let haystack = "\(entry.tag) \(entry.category.rawValue) \(entry.message)".lowercased()
                if !haystack.contains(query) {
                    return false
                }
            }
            return true
        }
    }

    private var shortcutsTab: some View {
        ScrollView {
            Form {
                Section("settings.shortcuts.section.playback") {
                    shortcutRow(
                        title: "dock.play_pause",
                        subtitle: "settings.shortcuts.note.non_text",
                        keys: [String(localized: "settings.shortcuts.key.space")]
                    )
                    shortcutRow(title: "dock.previous", keys: ["⌘", "←"])
                    shortcutRow(title: "dock.next", keys: ["⌘", "→"])
                    shortcutRow(
                        title: "settings.shortcuts.seek_backward",
                        subtitle: "settings.shortcuts.note.non_text",
                        keys: ["⌥", "←"]
                    )
                    shortcutRow(
                        title: "settings.shortcuts.seek_forward",
                        subtitle: "settings.shortcuts.note.non_text",
                        keys: ["⌥", "→"]
                    )
                    shortcutRow(title: "menu.volume_up", keys: ["⌘", "↑"])
                    shortcutRow(title: "menu.volume_down", keys: ["⌘", "↓"])
                    shortcutRow(title: "dock.like", keys: ["⌘", "L"])
                    shortcutRow(title: "play_mode.cycle", keys: ["⌘", "⇧", "P"])
                }

                Section("settings.shortcuts.section.search") {
                    shortcutRow(
                        title: "command.palette.open",
                        subtitle: "settings.shortcuts.command_palette_hint",
                        keys: ["⌘", "K"]
                    )
                    shortcutRow(title: "settings.shortcuts.focus_search", keys: ["⌘", "F"])
                    shortcutRow(title: "menu.sync_refresh", keys: ["⌘", "R"])
                    shortcutRow(title: "settings.shortcuts.open_settings", keys: ["⌘", ","])
                    shortcutRow(title: "settings.shortcuts.dismiss_or_back", keys: ["Esc"])
                }

                Section("settings.shortcuts.section.views") {
                    shortcutRow(title: "menu.toggle_lyrics", keys: ["⌘", "⇧", "L"])
                    shortcutRow(title: "menu.toggle_mini_player", keys: ["⌘", "⇧", "M"])
                    shortcutRow(title: "command.palette.toggle_inspector", keys: ["⌥", "⌘", "U"])
                }

                Section("settings.shortcuts.section.navigation") {
                    shortcutRow(title: "nav.search", keys: ["⌘", "1"])
                    shortcutRow(title: "nav.song_lists", keys: ["⌘", "2"])
                    shortcutRow(title: "nav.leaderboards", keys: ["⌘", "3"])
                    shortcutRow(title: "nav.private_radio", keys: ["⌘", "4"])
                    shortcutRow(title: "nav.favorites", keys: ["⌘", "5"])
                }

                Section("settings.shortcuts.section.tips") {
                    Text("settings.shortcuts.tips.wheel_horizontal")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                    Text("settings.shortcuts.tips.search_suggestions")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                }
            }
            .formStyle(.grouped)
            .padding(16)
        }
    }

    private func shortcutRow(
        title: LocalizedStringKey,
        subtitle: LocalizedStringKey? = nil,
        keys: [String]
    ) -> some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 13))
                if let subtitle {
                    Text(subtitle)
                        .font(.system(size: 11))
                        .foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 8)
            HStack(spacing: 4) {
                ForEach(Array(keys.enumerated()), id: \.offset) { _, key in
                    Text(key)
                        .font(.system(size: 11.5, weight: .medium, design: .rounded))
                        .foregroundStyle(.primary.opacity(0.88))
                        .padding(.horizontal, key.count > 1 ? 7 : 6)
                        .frame(minWidth: 24, minHeight: 22)
                        .background(
                            RoundedRectangle(cornerRadius: 6, style: .continuous)
                                .fill(Color.primary.opacity(colorScheme == .dark ? 0.11 : 0.06))
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 6, style: .continuous)
                                .strokeBorder(Color.primary.opacity(colorScheme == .dark ? 0.16 : 0.12), lineWidth: 0.6)
                        )
                }
            }
        }
    }

    private var logsTab: some View {
        let displayed = Array(filteredLogEntries.reversed())
        return VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                Text(String(
                    format: String(localized: "settings.logs.summary"),
                    Int64(displayed.count),
                    AppLogRepository.formatByteSize(app.logFileSizeBytes)
                ))
                .font(.system(size: 12, weight: .semibold))
                .monospacedDigit()
                Spacer()
                HStack(spacing: 6) {
                    LiquidGlassCircleButton(systemImage: "arrow.clockwise", fontSize: 11.5, size: 26) {
                        app.refreshLogsFromDisk()
                    }
                    .help(Text("action.refresh"))

                    logToolbarGlassButton("settings.logs.copy") {
                        app.copyLogsToClipboard(entries: Array(displayed.reversed()))
                    }

                    logToolbarGlassButton("settings.logs.export") {
                        exportLogsWithPanel()
                    }

                    logToolbarGlassButton("settings.logs.clear", destructive: true) {
                        app.clearLogs()
                    }
                }
            }

            HStack(spacing: 8) {
                HStack(spacing: 6) {
                    logFilterPill(title: String(localized: "settings.logs.category.all"), group: .all)
                    logFilterPill(title: String(localized: "settings.logs.filter.error"), group: .error)
                    logFilterPill(title: String(localized: "settings.logs.filter.playback_source"), group: .playbackSource)
                    logFilterPill(title: String(localized: "settings.logs.filter.other"), group: .other)
                }
                Spacer(minLength: 4)
                LiquidGlassSearchField(
                    placeholder: "settings.logs.search_placeholder",
                    text: $logSearchQuery,
                    compact: true
                )
                .frame(maxWidth: 210)
            }

            Divider()

            if displayed.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "doc.text")
                        .font(.system(size: 24))
                        .foregroundStyle(.secondary.opacity(0.7))
                    Text("settings.logs.empty")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 6) {
                        ForEach(displayed) { entry in
                            logRowView(entry)
                        }
                    }
                    .padding(.vertical, 4)
                }
                .scrollEdgeEffectStyle(.soft, for: .all)
                .textSelection(.enabled)
            }
        }
        .padding(16)
        .onAppear {
            app.refreshLogsFromDisk()
        }
    }

    private func logToolbarGlassButton(
        _ titleKey: LocalizedStringKey,
        destructive: Bool = false,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Text(titleKey)
                .font(.system(size: 11.5, weight: .medium))
                .foregroundStyle(destructive ? Color.red.opacity(0.92) : Color.primary)
                .padding(.horizontal, 10)
                .frame(height: 24)
                .softGlass(.control, in: Capsule(style: .continuous))
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }

    private func logFilterPill(title: String, group: LogFilterGroup) -> some View {
        let selected = logFilter == group
        return Button {
            logFilter = group
        } label: {
            Text(title)
                .font(.system(size: 11, weight: selected ? .semibold : .medium))
                .foregroundStyle(selected ? app.effectiveAccentColor : Color.primary.opacity(0.82))
                .padding(.horizontal, 10)
                .padding(.vertical, 4.5)
                .softGlass(
                    .control,
                    in: Capsule(style: .continuous),
                    tint: selected ? app.effectiveAccentColor.opacity(0.20) : nil
                )
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }

    private func logRowView(_ entry: LogEntry) -> some View {
        let levelColor: Color = switch entry.level {
        case .error: .red
        case .warn: .orange
        case .info: .secondary
        }
        return VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 6) {
                Text(entry.level.rawValue)
                    .font(.system(size: 10, weight: .bold, design: .monospaced))
                    .foregroundStyle(levelColor)
                    .padding(.horizontal, 5)
                    .padding(.vertical, 1)
                    .background(levelColor.opacity(0.14), in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                Text("\(entry.category.rawValue)/\(entry.tag)")
                    .font(.system(size: 10, weight: .semibold, design: .monospaced))
                    .foregroundStyle(.secondary)
                Spacer()
                Text(formatLogTimestamp(entry.timestampMs))
                    .font(.system(size: 10, design: .monospaced))
                    .foregroundStyle(.tertiary)
            }
            Text(entry.message)
                .font(.system(size: 11, design: .monospaced))
                .foregroundStyle(entry.level == .error ? .red : .primary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background(
            RoundedRectangle(cornerRadius: 7, style: .continuous)
                .fill(entry.level == .error ? Color.red.opacity(0.06) : Color.primary.opacity(0.035))
        )
    }

    private static let logTimeFormatter: DateFormatter = {
        let fmt = DateFormatter()
        fmt.locale = Locale(identifier: "en_US_POSIX")
        fmt.dateFormat = "HH:mm:ss.SSS"
        return fmt
    }()

    private func formatLogTimestamp(_ ms: Int64) -> String {
        Self.logTimeFormatter.string(from: Date(timeIntervalSince1970: Double(ms) / 1000.0))
    }

    private var aboutTab: some View {
        let ver = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.0"
        let build = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1"
        return ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                VStack(spacing: 6) {
                    Image(nsImage: NSApplication.shared.applicationIconImage)
                        .resizable()
                        .interpolation(.high)
                        .aspectRatio(contentMode: .fit)
                        .frame(width: 72, height: 72)
                    Text("app.name")
                        .font(.system(size: 19, weight: .bold))
                    Text("v\(ver) (\(build)) · SDK v\(app.sdkCoreVersion)")
                        .font(.system(size: 12, weight: .medium))
                        .monospacedDigit()
                        .foregroundStyle(app.effectiveAccentColor)
                    Text("about.tagline")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)

                aboutUpdateCard

                Divider()

                VStack(alignment: .leading, spacing: 8) {
                    Text("about.section.repos")
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundStyle(.secondary)

                    aboutLinkRow(
                        icon: "chevron.left.forwardslash.chevron.right",
                        titleKey: "about.repo.main.title",
                        subtitleKey: "about.repo.main.desc",
                        urlString: "https://github.com/startips/Xmusic"
                    )
                    aboutLinkRow(
                        icon: "cpu",
                        titleKey: "about.repo.sdk.title",
                        subtitleKey: "about.repo.sdk.desc",
                        badge: sdkSourcesBadge,
                        urlString: "https://github.com/startips/xmusic-sdk"
                    )
                    aboutLinkRow(
                        icon: "ladybug",
                        titleKey: "about.repo.issues.title",
                        subtitleKey: "about.repo.issues.desc",
                        urlString: "https://github.com/startips/Xmusic/issues"
                    )
                }

                Divider()

                VStack(alignment: .leading, spacing: 8) {
                    Text("about.section.license")
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundStyle(.secondary)

                    aboutLinkRow(
                        icon: "doc.plaintext",
                        titleKey: "about.license.title",
                        subtitleKey: "about.license.desc",
                        urlString: "https://github.com/startips/Xmusic/blob/dev/LICENSE"
                    )

                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: "heart")
                            .font(.system(size: 13))
                            .foregroundStyle(app.effectiveAccentColor)
                            .frame(width: 20, alignment: .center)
                            .padding(.top, 2)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("about.credits.title")
                                .font(.system(size: 13, weight: .medium))
                            Text("about.credits.desc")
                                .font(.system(size: 11.5))
                                .foregroundStyle(.secondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .padding(.vertical, 4)
                }

                Divider()

                VStack(alignment: .leading, spacing: 8) {
                    Text("about.section.disclaimer")
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundStyle(.secondary)

                    VStack(alignment: .leading, spacing: 6) {
                        Text("about.disclaimer.1")
                        Text("about.disclaimer.2")
                        Text("about.disclaimer.3")
                        Text("about.disclaimer.4")
                    }
                    .font(.system(size: 11.5))
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(Color.primary.opacity(0.04))
                    )
                }
            }
            .padding(20)
        }
    }

    private var aboutUpdateCard: some View {
        let updater = app.updater
        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                if updater.isChecking {
                    ProgressView()
                        .controlSize(.small)
                    Text("update.status.checking")
                        .font(.system(size: 13, weight: .semibold))
                } else if !updater.isConfigured {
                    Image(systemName: "info.circle")
                        .foregroundStyle(.secondary)
                    Text("update.status.unconfigured")
                        .font(.system(size: 13, weight: .medium))
                        .foregroundStyle(.secondary)
                } else if updater.hasAvailableUpdate {
                    Circle()
                        .fill(Color.red)
                        .frame(width: 8, height: 8)
                    Text(
                        updater.availableUpdateVersion.map {
                            String(format: String(localized: "update.status.available_fmt"), $0)
                        } ?? String(localized: "update.status.available")
                    )
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(app.effectiveAccentColor)
                } else if let err = updater.lastErrorMessage, !err.isEmpty {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .foregroundStyle(.orange)
                    Text("update.status.failed")
                        .font(.system(size: 13, weight: .semibold))
                } else {
                    Image(systemName: "checkmark.circle.fill")
                        .foregroundStyle(app.effectiveAccentColor)
                    Text("update.status.up_to_date")
                        .font(.system(size: 13, weight: .semibold))
                }

                Spacer()

                if updater.hasAvailableUpdate {
                    Button("update.install_action") {
                        app.checkForUpdates()
                    }
                    .buttonStyle(SoftGlassPillButtonStyle(prominentTint: app.effectiveAccentColor, compact: true))
                    .disabled(!updater.canCheckForUpdates)
                } else {
                    Button("update.check_for_updates") {
                        app.checkForUpdates()
                    }
                    .buttonStyle(SoftGlassPillButtonStyle(compact: true))
                    .disabled(!updater.canCheckForUpdates || updater.isChecking)
                }
            }

            if let err = updater.lastErrorMessage, !err.isEmpty {
                Text(err)
                    .font(.system(size: 11.5))
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }

            HStack {
                Text("update.channel.label")
                    .font(.system(size: 12.5))
                    .foregroundStyle(.secondary)
                Spacer()
                Picker("", selection: Binding(
                    get: { app.effectiveUpdateChannel },
                    set: { app.setUpdateChannel($0) }
                )) {
                    Text("update.channel.stable").tag(MacUpdateChannel.stable)
                    Text("update.channel.dev").tag(MacUpdateChannel.dev)
                }
                .labelsHidden()
                .pickerStyle(.segmented)
                .frame(width: 210)
            }

            if updater.isConfigured {
                Divider()
                    .opacity(0.6)

                Toggle("update.auto_check", isOn: Binding(
                    get: { updater.automaticallyChecksForUpdates },
                    set: { updater.setAutomaticallyChecksForUpdates($0) }
                ))
                .font(.system(size: 12.5))

                Toggle("update.auto_download", isOn: Binding(
                    get: { updater.automaticallyDownloadsUpdates },
                    set: { updater.setAutomaticallyDownloadsUpdates($0) }
                ))
                .font(.system(size: 12.5))
                .disabled(!updater.automaticallyChecksForUpdates)

                if let checked = updater.lastCheckedDate {
                    Text(
                        String(
                            format: String(localized: "update.last_checked_fmt"),
                            checked.formatted(date: .abbreviated, time: .shortened)
                        )
                    )
                    .font(.system(size: 11))
                    .foregroundStyle(.secondary)
                }
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(Color.primary.opacity(0.04))
        )
    }

    private var sdkSourcesBadge: String? {
        guard let info = app.sourcesBundleInfo else { return nil }
        let ver = info.version.lowercased().hasPrefix("v") ? info.version : "v\(info.version)"
        let origin = info.isBuiltin
            ? String(localized: "about.sdk.sources.builtin")
            : String(localized: "about.sdk.sources.hot_updated")
        return String(format: String(localized: "about.sdk.sources.line"), ver, origin)
    }

    private func aboutLinkRow(
        icon: String,
        titleKey: LocalizedStringKey,
        subtitleKey: LocalizedStringKey,
        badge: String? = nil,
        urlString: String
    ) -> some View {
        Button {
            if let url = URL(string: urlString) {
                NSWorkspace.shared.open(url)
            }
        } label: {
            HStack(spacing: 10) {
                Image(systemName: icon)
                    .font(.system(size: 13))
                    .foregroundStyle(app.effectiveAccentColor)
                    .frame(width: 20, alignment: .center)
                VStack(alignment: .leading, spacing: 2) {
                    Text(titleKey)
                        .font(.system(size: 13, weight: .medium))
                        .foregroundStyle(.primary)
                    Text(subtitleKey)
                        .font(.system(size: 11.5))
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                    if let badge, !badge.isEmpty {
                        Text(badge)
                            .font(.system(size: 11, weight: .medium))
                            .monospacedDigit()
                            .foregroundStyle(app.effectiveAccentColor)
                            .lineLimit(1)
                            .padding(.top, 1)
                    }
                }
                Spacer()
                Image(systemName: "arrow.up.right.square")
                    .font(.system(size: 12))
                    .foregroundStyle(.secondary)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 7)
            .background(
                RoundedRectangle(cornerRadius: 8, style: .continuous)
                    .fill(Color.primary.opacity(0.035))
            )
            .contentShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
        }
        .buttonStyle(.plain)
    }
}
