import Foundation

/// Tracks the output device currently used for playback and detects when that device
/// disappears from CoreAudio's device list (headphones unplugged, AirPods disconnected,
/// USB DAC removed, etc.).
///
/// Active switches between devices that are still present do not count as removal, so
/// user-initiated output changes or system re-routing never trigger a false positive.
///
/// When CoreAudio delivers a default-output-device change slightly before removing the
/// unplugged device from `kAudioHardwarePropertyDevices`, the recently replaced device is
/// remembered for a short grace window (`removalGraceWindow`) so the subsequent device-list
/// notification still triggers removal detection.
public struct AudioOutputRouteTracker: Equatable, Sendable {
    public struct RecentlyReplacedDevice: Equatable, Sendable {
        public let uid: String
        public let replacedAt: TimeInterval

        public init(uid: String, replacedAt: TimeInterval) {
            self.uid = uid
            self.replacedAt = replacedAt
        }
    }

    public static let defaultRemovalGraceWindow: TimeInterval = 3.0

    public private(set) var activeUID: String?
    public let removalGraceWindow: TimeInterval
    private var recentlyReplaced: [RecentlyReplacedDevice] = []

    public init(
        activeUID: String? = nil,
        removalGraceWindow: TimeInterval = AudioOutputRouteTracker.defaultRemovalGraceWindow
    ) {
        self.activeUID = activeUID
        self.removalGraceWindow = max(0, removalGraceWindow)
    }

    /// Updates the tracked active device and returns `true` when the previously active
    /// device (or a device that was very recently switched away from by the system) is no
    /// longer in `availableUIDs`.
    @discardableResult
    public mutating func update(
        activeUID newActiveUID: String?,
        availableUIDs: Set<String>,
        now: TimeInterval = Date().timeIntervalSinceReferenceDate,
        userInitiated: Bool = false
    ) -> Bool {
        // Prune expired pending departures.
        recentlyReplaced.removeAll { entry in
            let elapsed = now - entry.replacedAt
            return elapsed < 0 || elapsed > removalGraceWindow
        }

        let previous = activeUID
        activeUID = newActiveUID

        if userInitiated {
            recentlyReplaced.removeAll()
        }

        // Case 1: The previously active device is already gone from the device list.
        if let previous, !previous.isEmpty {
            if !availableUIDs.contains(previous) {
                recentlyReplaced.removeAll()
                return true
            }
            // System switched default route while the old device is still briefly listed:
            // keep it in the short grace buffer in case its removal event arrives next.
            if !userInitiated, newActiveUID != previous {
                recentlyReplaced.removeAll { $0.uid == previous }
                recentlyReplaced.append(RecentlyReplacedDevice(uid: previous, replacedAt: now))
                if recentlyReplaced.count > 4 {
                    recentlyReplaced.removeFirst(recentlyReplaced.count - 4)
                }
            }
        }

        // If playback returned to a previously replaced device, it was clearly not removed.
        if let newActiveUID, !newActiveUID.isEmpty {
            recentlyReplaced.removeAll { $0.uid == newActiveUID }
        }

        // Case 2: A recently replaced active device disappeared within the grace window.
        if !userInitiated {
            let disappeared = recentlyReplaced.contains { !availableUIDs.contains($0.uid) }
            if disappeared {
                recentlyReplaced.removeAll { !availableUIDs.contains($0.uid) }
                return true
            }
        }

        return false
    }

    /// Pure decision helper used when `AVAudioEngineConfigurationChange` fires.
    /// Prevents soft-fade pauses or route-removal pauses from restarting the engine on a new route.
    public static func shouldResumeAfterConfigurationChange(
        isPlayingState: Bool,
        isEnginePlaying: Bool,
        isPausedByFade: Bool,
        deviceRemoved: Bool
    ) -> Bool {
        guard !deviceRemoved, !isPausedByFade else { return false }
        return isPlayingState && isEnginePlaying
    }
}
