import AppKit
import Foundation
import Observation
import XmusicCore

#if canImport(Sparkle)
import Sparkle
#endif

/// Manages Sparkle 2 app updates with gentle red-dot reminders (matching Android UX),
/// dual-channel selection (`stable` / `dev`), and non-intrusive install-on-quit deferral.
///
/// Uses a dedicated `NSObject` delegate bridge so this `@Observable` state model stays
/// pure Swift and free of `NSObject`/KVO observation conflicts.
@MainActor
@Observable
final class AppUpdaterController {
    var isConfigured: Bool = false
    var canCheckForUpdates: Bool = false
    var isChecking: Bool = false
    var hasAvailableUpdate: Bool = false
    var availableUpdateVersion: String?
    var availableUpdateBuild: String?
    var availableUpdateChannel: MacUpdateChannel?
    var lastCheckedDate: Date?
    var lastErrorMessage: String?

    var currentChannel: MacUpdateChannel
    var automaticallyChecksForUpdates: Bool = true
    var automaticallyDownloadsUpdates: Bool = false

    static let primaryFeedURL = "https://update.444888444.xyz/macos/appcast.xml"
    static let fallbackFeedURL = "https://github.com/startips/Xmusic/releases/download/macos-appcast/appcast.xml"

    /// Embedded release channel injected at build time (`dev` on dev previews, `stable` on releases).
    static var buildDefaultChannel: MacUpdateChannel {
        let raw = Bundle.main.infoDictionary?["XmusicReleaseChannel"] as? String
        return MacUpdateChannel.fromSetting(raw) ?? .stable
    }

    /// Embedded EdDSA public key (`SUPublicEDKey`), ignoring blank or unexpanded Xcode variables.
    static var configuredPublicEDKey: String? {
        guard let raw = Bundle.main.infoDictionary?["SUPublicEDKey"] as? String else { return nil }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !trimmed.hasPrefix("$(") else { return nil }
        return trimmed
    }

    #if canImport(Sparkle)
    @ObservationIgnored private var sparkleController: SPUStandardUpdaterController?
    @ObservationIgnored private var delegateBridge: SparkleDelegateBridge?
    @ObservationIgnored private var canCheckObservation: NSKeyValueObservation?
    #endif
    @ObservationIgnored private var usingFallbackFeed: Bool = false
    @ObservationIgnored private var retriedWithFallbackInCycle: Bool = false

    fileprivate var activeFeedURL: String {
        usingFallbackFeed ? Self.fallbackFeedURL : Self.primaryFeedURL
    }

    init(initialChannel: MacUpdateChannel) {
        self.currentChannel = initialChannel
    }

    func startIfNeeded() {
        #if canImport(Sparkle)
        guard sparkleController == nil else { return }
        guard Self.configuredPublicEDKey != nil else {
            isConfigured = false
            canCheckForUpdates = false
            return
        }

        let bridge = SparkleDelegateBridge(owner: self)
        let controller = SPUStandardUpdaterController(
            startingUpdater: true,
            updaterDelegate: bridge,
            userDriverDelegate: bridge
        )
        self.delegateBridge = bridge
        self.sparkleController = controller
        self.isConfigured = true

        let updater = controller.updater
        self.automaticallyChecksForUpdates = updater.automaticallyChecksForUpdates
        self.automaticallyDownloadsUpdates = updater.automaticallyDownloadsUpdates
        self.lastCheckedDate = updater.lastUpdateCheckDate
        self.canCheckForUpdates = updater.canCheckForUpdates

        self.canCheckObservation = updater.observe(\.canCheckForUpdates, options: [.initial, .new]) { [weak self] _, change in
            let canCheck = change.newValue
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.canCheckForUpdates = canCheck ?? self.sparkleController?.updater.canCheckForUpdates ?? false
            }
        }
        scheduleInitialBackgroundCheckIfNeeded()
        #else
        isConfigured = false
        canCheckForUpdates = false
        #endif
    }

    /// User-initiated check (or surfacing a pending gentle-reminder update dialog).
    func checkForUpdates() {
        #if canImport(Sparkle)
        guard let controller = sparkleController else { return }
        usingFallbackFeed = false
        retriedWithFallbackInCycle = false
        lastErrorMessage = nil
        isChecking = true
        NSApp.activate(ignoringOtherApps: true)
        controller.checkForUpdates(nil)
        #endif
    }

    /// Silent background check that never pops up a modal dialog; updates the red-dot badge if a newer build exists.
    func checkForUpdatesInBackground() {
        #if canImport(Sparkle)
        guard let updater = sparkleController?.updater, updater.canCheckForUpdates else { return }
        usingFallbackFeed = false
        retriedWithFallbackInCycle = false
        lastErrorMessage = nil
        isChecking = true
        updater.checkForUpdatesInBackground()
        #endif
    }

    func setChannel(_ channel: MacUpdateChannel, triggerBackgroundCheck: Bool = true) {
        guard currentChannel != channel else { return }
        currentChannel = channel
        clearAvailableUpdate()
        lastErrorMessage = nil
        if triggerBackgroundCheck {
            checkForUpdatesInBackground()
        }
    }

    func setAutomaticallyChecksForUpdates(_ enabled: Bool) {
        automaticallyChecksForUpdates = enabled
        #if canImport(Sparkle)
        sparkleController?.updater.automaticallyChecksForUpdates = enabled
        if !enabled {
            automaticallyDownloadsUpdates = false
            sparkleController?.updater.automaticallyDownloadsUpdates = false
        }
        #endif
    }

    func setAutomaticallyDownloadsUpdates(_ enabled: Bool) {
        let effective = enabled && automaticallyChecksForUpdates
        automaticallyDownloadsUpdates = effective
        #if canImport(Sparkle)
        sparkleController?.updater.automaticallyDownloadsUpdates = effective
        #endif
    }

    func clearAvailableUpdate() {
        hasAvailableUpdate = false
        availableUpdateVersion = nil
        availableUpdateBuild = nil
        availableUpdateChannel = nil
    }

    private func scheduleInitialBackgroundCheckIfNeeded() {
        #if canImport(Sparkle)
        guard automaticallyChecksForUpdates else { return }
        if let lastCheckedDate, Date().timeIntervalSince(lastCheckedDate) < 1800 {
            return
        }
        Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(4))
            guard let self, self.automaticallyChecksForUpdates, self.canCheckForUpdates, !self.hasAvailableUpdate else {
                return
            }
            self.checkForUpdatesInBackground()
        }
        #endif
    }

    #if canImport(Sparkle)
    fileprivate func recordAvailableUpdate(_ item: SUAppcastItem, lastChecked: Date?) {
        isChecking = false
        hasAvailableUpdate = true
        availableUpdateVersion = item.displayVersionString
        availableUpdateBuild = item.versionString
        availableUpdateChannel = (item.channel == MacUpdateChannel.dev.rawValue) ? .dev : .stable
        lastCheckedDate = lastChecked ?? Date()
        lastErrorMessage = nil
    }

    fileprivate func handleNoUpdateFound(error: any Error, lastChecked: Date?) {
        isChecking = false
        lastCheckedDate = lastChecked ?? Date()
        let nsErr = error as NSError
        if nsErr.domain == SUSparkleErrorDomain && nsErr.code == Int(SUError.noUpdateError.rawValue) {
            clearAvailableUpdate()
            lastErrorMessage = nil
        }
    }

    fileprivate func handleUserChoice(_ choice: SPUUserUpdateChoice) {
        if choice == .skip {
            clearAvailableUpdate()
        }
    }

    fileprivate func handleFinishUpdateCycle(
        updateCheck: SPUUpdateCheck,
        error: (any Error)?,
        lastChecked: Date?
    ) {
        if let lastChecked {
            lastCheckedDate = lastChecked
        }
        guard let error else {
            isChecking = false
            usingFallbackFeed = false
            retriedWithFallbackInCycle = false
            return
        }
        let nsErr = error as NSError
        if nsErr.domain == SUSparkleErrorDomain && nsErr.code == Int(SUError.noUpdateError.rawValue) {
            clearAvailableUpdate()
            lastErrorMessage = nil
            // On explicit user-initiated checks, verify the fallback GitHub appcast silently
            // once in case the primary CDN cached a stale appcast. Background checks stay on CDN
            // to avoid unnecessary GitHub traffic on routine no-update cycles.
            if updateCheck == .updates && !usingFallbackFeed && !retriedWithFallbackInCycle {
                usingFallbackFeed = true
                retriedWithFallbackInCycle = true
                isChecking = true
                Task { @MainActor [weak self] in
                    guard let self, let updater = self.sparkleController?.updater else { return }
                    updater.checkForUpdatesInBackground()
                }
                return
            }
            isChecking = false
            usingFallbackFeed = false
            retriedWithFallbackInCycle = false
            return
        }
        if nsErr.domain == NSCocoaErrorDomain && nsErr.code == NSUserCancelledError {
            isChecking = false
            usingFallbackFeed = false
            retriedWithFallbackInCycle = false
            return
        }
        if !usingFallbackFeed && !retriedWithFallbackInCycle {
            usingFallbackFeed = true
            retriedWithFallbackInCycle = true
            lastErrorMessage = nil
            isChecking = true
            Task { @MainActor [weak self] in
                guard let self, let controller = self.sparkleController else { return }
                switch updateCheck {
                case .updates:
                    controller.checkForUpdates(nil)
                case .updatesInBackground:
                    controller.updater.checkForUpdatesInBackground()
                default:
                    self.isChecking = false
                    self.usingFallbackFeed = false
                }
            }
            return
        }
        isChecking = false
        usingFallbackFeed = false
        retriedWithFallbackInCycle = false
        if updateCheck == .updates {
            lastErrorMessage = nsErr.localizedDescription
        }
    }
    #endif
}

#if canImport(Sparkle)
@MainActor
private final class SparkleDelegateBridge: NSObject, SPUUpdaterDelegate, SPUStandardUserDriverDelegate {
    weak var owner: AppUpdaterController?

    init(owner: AppUpdaterController) {
        self.owner = owner
        super.init()
    }

    // MARK: - SPUUpdaterDelegate (@MainActor via NS_SWIFT_UI_ACTOR)

    func feedURLString(for updater: SPUUpdater) -> String? {
        owner?.activeFeedURL ?? AppUpdaterController.primaryFeedURL
    }

    func allowedChannels(for updater: SPUUpdater) -> Set<String> {
        guard let owner else { return [] }
        return owner.currentChannel == .dev ? [MacUpdateChannel.dev.rawValue] : []
    }

    func updater(_ updater: SPUUpdater, didFindValidUpdate item: SUAppcastItem) {
        owner?.recordAvailableUpdate(item, lastChecked: updater.lastUpdateCheckDate)
    }

    func updaterDidNotFindUpdate(_ updater: SPUUpdater, error: any Error) {
        owner?.handleNoUpdateFound(error: error, lastChecked: updater.lastUpdateCheckDate)
    }

    func updater(
        _ updater: SPUUpdater,
        userDidMake choice: SPUUserUpdateChoice,
        forUpdate updateItem: SUAppcastItem,
        state: SPUUserUpdateState
    ) {
        owner?.handleUserChoice(choice)
    }

    func updater(
        _ updater: SPUUpdater,
        didFinishUpdateCycleFor updateCheck: SPUUpdateCheck,
        error: (any Error)?
    ) {
        owner?.handleFinishUpdateCycle(
            updateCheck: updateCheck,
            error: error,
            lastChecked: updater.lastUpdateCheckDate
        )
    }

    func updater(
        _ updater: SPUUpdater,
        willInstallUpdateOnQuit item: SUAppcastItem,
        immediateInstallationBlock immediateInstallHandler: @escaping () -> Void
    ) -> Bool {
        // Defer automatic installs until the user quits so audio playback is never interrupted.
        true
    }

    // MARK: - SPUStandardUserDriverDelegate (Gentle Scheduled Update Reminders)

    nonisolated var supportsGentleScheduledUpdateReminders: Bool {
        true
    }

    nonisolated func standardUserDriverShouldHandleShowingScheduledUpdate(
        _ update: SUAppcastItem,
        andInImmediateFocus immediateFocus: Bool
    ) -> Bool {
        // Never interrupt the user with a modal dialog for background checks;
        // surface a red-dot reminder in the UI instead (consistent with Android).
        false
    }

    nonisolated func standardUserDriverWillHandleShowingUpdate(
        _ handleShowingUpdate: Bool,
        forUpdate update: SUAppcastItem,
        state: SPUUserUpdateState
    ) {
        let displayVersion = update.displayVersionString
        let buildVersion = update.versionString
        let channelRaw = update.channel
        Task { @MainActor [weak self] in
            guard let owner = self?.owner else { return }
            owner.isChecking = false
            owner.hasAvailableUpdate = true
            owner.availableUpdateVersion = displayVersion
            owner.availableUpdateBuild = buildVersion
            owner.availableUpdateChannel = (channelRaw == MacUpdateChannel.dev.rawValue) ? .dev : .stable
            owner.lastErrorMessage = nil
        }
    }

    nonisolated func standardUserDriverWillFinishUpdateSession() {
        Task { @MainActor [weak self] in
            self?.owner?.isChecking = false
        }
    }
}
#endif
