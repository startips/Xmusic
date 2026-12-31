import Foundation

/// Tracks the output device currently used for playback and detects when that device
/// disappears from CoreAudio's device list (headphones unplugged, AirPods disconnected,
/// USB DAC removed, etc.).
///
/// Active switches between devices that are still present do not count as removal, so
/// user-initiated output changes or system re-routing never trigger a false positive.
public struct AudioOutputRouteTracker: Equatable, Sendable {
    public private(set) var activeUID: String?

    public init(activeUID: String? = nil) {
        self.activeUID = activeUID
    }

    /// Updates the tracked active device and returns `true` when the previously active
    /// device is no longer in `availableUIDs`.
    @discardableResult
    public mutating func update(activeUID newActiveUID: String?, availableUIDs: Set<String>) -> Bool {
        let previous = activeUID
        activeUID = newActiveUID
        guard let previous, !previous.isEmpty else { return false }
        return !availableUIDs.contains(previous)
    }
}
