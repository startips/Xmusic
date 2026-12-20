import SwiftUI
import XmusicCore

struct SettingsView: View {
    @Environment(AppStateModel.self) private var app

    var body: some View {
        TabView {
            generalTab
                .tabItem { Label("settings.tab.general", systemImage: "gearshape") }
            placeholderTab(title: "settings.tab.audio", systemImage: "speaker.wave.2")
                .tabItem { Label("settings.tab.audio", systemImage: "speaker.wave.2") }
            placeholderTab(title: "settings.tab.dsp", systemImage: "slider.vertical.3")
                .tabItem { Label("settings.tab.dsp", systemImage: "slider.vertical.3") }
            placeholderTab(title: "settings.tab.sources", systemImage: "shippingbox")
                .tabItem { Label("settings.tab.sources", systemImage: "shippingbox") }
            placeholderTab(title: "settings.tab.sync", systemImage: "icloud")
                .tabItem { Label("settings.tab.sync", systemImage: "icloud") }
            placeholderTab(title: "settings.tab.storage", systemImage: "internaldrive")
                .tabItem { Label("settings.tab.storage", systemImage: "internaldrive") }
            aboutTab
                .tabItem { Label("settings.tab.about", systemImage: "info.circle") }
        }
        .frame(width: 640)
        .frame(minHeight: 320, maxHeight: 600)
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

                Toggle("settings.theme.use_system_accent", isOn: $app.settings.macUseSystemAccent)

                HStack(spacing: 10) {
                    ForEach(XmusicThemeSeeds.options) { option in
                        let selected = !app.settings.macUseSystemAccent && app.settings.themeSeedId == option.id
                        Button {
                            app.settings.macUseSystemAccent = false
                            app.settings.themeSeedId = option.id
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

                Toggle("settings.window.hide_on_close", isOn: $app.settings.macHideToMenuBarOnClose)
            }
            .formStyle(.grouped)
            .padding(16)
        }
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
