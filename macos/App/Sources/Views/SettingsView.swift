import AppKit
import SwiftUI
import UniformTypeIdentifiers
import XmusicCore

struct SettingsView: View {
    @Environment(AppStateModel.self) private var app

    var body: some View {
        TabView {
            generalTab
                .tabItem { Label("settings.tab.general", systemImage: "gearshape") }
            audioAndLyricsTab
                .tabItem { Label("settings.tab.audio", systemImage: "speaker.wave.2") }
            dspTab
                .tabItem { Label("settings.tab.dsp", systemImage: "slider.vertical.3") }
            sourcesTab
                .tabItem { Label("settings.tab.sources", systemImage: "shippingbox") }
            syncTab
                .tabItem { Label("settings.tab.sync", systemImage: "icloud") }
            storageTab
                .tabItem { Label("settings.tab.storage", systemImage: "internaldrive") }
            aboutTab
                .tabItem { Label("settings.tab.about", systemImage: "info.circle") }
        }
        .frame(width: 660)
        .frame(minHeight: 380, maxHeight: 620)
        .tint(app.effectiveAccentColor)
    }

    private var generalTab: some View {
        @Bindable var app = app
        return ScrollView {
            Form {
                Picker("settings.theme.mode", selection: $app.settings.themeMode) {
                    Text("settings.theme.mode.system").tag(ThemeMode.system)
                    Text("settings.theme.mode.light").tag(ThemeMode.light)
                    Text("settings.theme.mode.dark").tag(ThemeMode.dark)
                }
                .pickerStyle(.segmented)
                .onChange(of: app.settings.themeMode) { _, _ in app.persistSettings() }

                Toggle("settings.theme.use_system_accent", isOn: $app.settings.macUseSystemAccent)
                    .onChange(of: app.settings.macUseSystemAccent) { _, _ in app.persistSettings() }

                HStack(spacing: 10) {
                    ForEach(XmusicThemeSeeds.options) { option in
                        let selected = !app.settings.macUseSystemAccent && app.settings.themeSeedId == option.id
                        Button {
                            app.settings.macUseSystemAccent = false
                            app.settings.themeSeedId = option.id
                            app.persistSettings()
                        } label: {
                            Circle()
                                .fill(Color(red: option.color.r, green: option.color.g, blue: option.color.b))
                                .frame(width: 24, height: 24)
                                .overlay(
                                    Circle()
                                        .strokeBorder(Color.primary.opacity(selected ? 0.8 : 0.15), lineWidth: selected ? 2 : 0.5)
                                )
                        }
                        .buttonStyle(.plain)
                        .help(seedDisplayName(option.id))
                    }
                }
                .padding(.vertical, 4)

                Toggle("settings.theme.dynamic_cover_color", isOn: $app.settings.dynamicCoverColor)
                    .onChange(of: app.settings.dynamicCoverColor) { _, _ in app.persistSettings() }

                Toggle("settings.window.menubar_lyric", isOn: $app.settings.macMenuBarLyricEnabled)
                    .onChange(of: app.settings.macMenuBarLyricEnabled) { _, _ in app.persistSettings() }

                Toggle("settings.window.hide_on_close", isOn: $app.settings.macHideToMenuBarOnClose)
                    .onChange(of: app.settings.macHideToMenuBarOnClose) { _, _ in app.persistSettings() }
            }
            .formStyle(.grouped)
            .padding(16)
        }
    }

    private var audioAndLyricsTab: some View {
        @Bindable var app = app
        return ScrollView {
            Form {
                Section("settings.audio.section") {
                    Picker("settings.audio.quality", selection: $app.settings.playQuality) {
                        Text("128k").tag("128k")
                        Text("320k").tag("320k")
                        Text("FLAC").tag("flac")
                        Text("Hi-Res 24-bit").tag("flac24bit")
                    }
                    .onChange(of: app.settings.playQuality) { _, _ in app.persistSettings() }

                    HStack {
                        Picker("settings.audio.output_device", selection: Binding(
                            get: { app.settings.macOutputDeviceUID ?? "" },
                            set: {
                                app.settings.macOutputDeviceUID = $0.isEmpty ? nil : $0
                                app.persistSettings()
                            }
                        )) {
                            Text("settings.audio.output_default").tag("")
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

                    Picker("settings.audio.visualizer", selection: $app.settings.visualizerMode) {
                        Text("visualizer.off").tag("off")
                        Text("visualizer.bars").tag("bars")
                        Text("visualizer.ribbon").tag("ribbon")
                    }
                    .pickerStyle(.segmented)
                    .onChange(of: app.settings.visualizerMode) { _, _ in app.persistSettings() }

                    Toggle("settings.audio.soft_play_pause", isOn: $app.settings.softPlayPause)
                        .onChange(of: app.settings.softPlayPause) { _, _ in app.persistSettings() }
                }

                Section("settings.lyrics.section") {
                    Toggle("settings.lyrics.translation", isOn: $app.settings.showLyricTranslation)
                        .onChange(of: app.settings.showLyricTranslation) { _, _ in app.persistSettings() }

                    Toggle("settings.lyrics.roma", isOn: $app.settings.showLyricRoma)
                        .onChange(of: app.settings.showLyricRoma) { _, _ in app.persistSettings() }

                    Toggle("menu.toggle_lyrics", isOn: $app.settings.desktopLyricEnabled)
                        .onChange(of: app.settings.desktopLyricEnabled) { _, _ in app.persistSettings() }

                    Toggle("desktop_lyrics.lock", isOn: $app.settings.desktopLyricLocked)
                        .onChange(of: app.settings.desktopLyricLocked) { _, _ in app.persistSettings() }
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
        @Bindable var app = app
        return ScrollView {
            Form {
                Section("eq.section.engine") {
                    Toggle("eq.enable", isOn: $app.settings.eqEnabled)
                        .onChange(of: app.settings.eqEnabled) { _, _ in app.persistSettings() }

                    Toggle("eq.volume_norm", isOn: $app.settings.volumeNorm)
                        .onChange(of: app.settings.volumeNorm) { _, _ in app.persistSettings() }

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
                            in: 0...12,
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
                        .buttonStyle(.borderedProminent)
                    }
                }
            }
            .formStyle(.grouped)
            .padding(16)
        }
    }

    private var sourcesTab: some View {
        @Bindable var app = app
        return ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 8) {
                    TextField("settings.sources.url_placeholder", text: $app.sourceImportURL)
                        .textFieldStyle(.roundedBorder)
                    Button("settings.sources.import") {
                        app.importSourceFromURL()
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(app.isImportingSource || app.sourceImportURL.trimmingCharacters(in: .whitespaces).isEmpty)
                    if app.isImportingSource {
                        ProgressView().controlSize(.small)
                    }
                }

                if let err = app.sourceImportError {
                    Text(err)
                        .font(.system(size: 12))
                        .foregroundStyle(.red)
                }

                statusBanner

                Divider()

                if app.userApis.isEmpty {
                    Text("settings.sources.empty")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .center)
                        .padding(.vertical, 20)
                } else {
                    ForEach(app.userApis) { api in
                        let isActive = api.id == app.activeApiId
                        HStack(spacing: 10) {
                            VStack(alignment: .leading, spacing: 2) {
                                HStack(spacing: 6) {
                                    Text(api.name)
                                        .font(.system(size: 13, weight: .semibold))
                                    if !api.version.isEmpty {
                                        Text("v\(api.version)")
                                            .font(.system(size: 11))
                                            .monospacedDigit()
                                            .foregroundStyle(.secondary)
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
                            if isActive {
                                Text("settings.sources.active")
                                    .font(.system(size: 11, weight: .medium))
                                    .foregroundStyle(app.effectiveAccentColor)
                            } else {
                                Button("settings.sources.activate") {
                                    app.activateSource(api.id)
                                }
                                .controlSize(.small)
                            }
                            Button(role: .destructive) {
                                app.removeSource(api.id)
                            } label: {
                                Image(systemName: "trash")
                            }
                            .buttonStyle(.plain)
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
                            .buttonStyle(.borderedProminent)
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
                            .buttonStyle(.borderedProminent)
                            .disabled(app.syncState.isSyncing)

                            Button("sync.unpair", role: .destructive) {
                                app.unpairSyncServer()
                            }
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
        @Bindable var app = app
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
                        .buttonStyle(.borderedProminent)

                        Button("settings.backup.import") {
                            importBackupWithPanel()
                        }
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
            try? Data(json.utf8).write(to: url, options: .atomic)
            app.showToast(String(localized: "toast.backup_exported"))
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

    private func placeholderTab(title: LocalizedStringKey, systemImage: String) -> some View {
        VStack(spacing: 10) {
            Image(systemName: systemImage)
                .font(.system(size: 28))
                .foregroundStyle(.secondary)
            Text(title)
                .font(.system(size: 15, weight: .semibold))
            Text("settings.placeholder.coming_soon")
                .font(.system(size: 12))
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, minHeight: 240)
        .padding(24)
    }

    private var aboutTab: some View {
        let ver = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.0"
        let build = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1"
        return VStack(spacing: 8) {
            Image(systemName: "waveform.circle.fill")
                .font(.system(size: 48))
                .foregroundStyle(app.effectiveAccentColor)
            Text("app.name")
                .font(.system(size: 18, weight: .bold))
            Text("\(ver) (\(build))")
                .font(.system(size: 12))
                .monospacedDigit()
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, minHeight: 240)
        .padding(24)
    }
}
