import Foundation

/// Local-only playback recovery snapshot persisted when the macOS app quits or periodically
/// while playing. Restores the last track, queue and position in a paused state so the user
/// can press Play to continue from where they left off.
public struct PlaybackRecoveryState: Codable, Equatable, Sendable {
    public var currentTrack: MusicTrack?
    public var queue: [MusicTrack]
    public var positionSec: Double
    public var durationSec: Double
    public var updatedAt: TimeInterval

    public init(
        currentTrack: MusicTrack?,
        queue: [MusicTrack],
        positionSec: Double,
        durationSec: Double,
        updatedAt: TimeInterval
    ) {
        self.currentTrack = currentTrack
        self.queue = queue
        self.positionSec = positionSec
        self.durationSec = durationSec
        self.updatedAt = updatedAt
    }
}

public enum PlaybackRecoveryCodec {
    public static let storageKey = "@macos_playback_recovery_v1"

    /// Clamps invalid positions to 0 and resets positions within the final 2 seconds
    /// (or beyond duration) so the restored track restarts cleanly instead of ending immediately.
    public static func sanitizedPosition(positionSec: Double, durationSec: Double) -> Double {
        guard positionSec.isFinite, positionSec > 0 else { return 0 }
        if durationSec.isFinite, durationSec > 0 {
            if positionSec >= durationSec - 2.0 { return 0 }
            return min(positionSec, durationSec)
        }
        return positionSec
    }

    public static func makeState(
        currentTrack: MusicTrack?,
        queue: [MusicTrack],
        positionSec: Double,
        durationSec: Double,
        now: TimeInterval = Date().timeIntervalSince1970
    ) -> PlaybackRecoveryState? {
        guard let currentTrack else { return nil }
        var normalizedQueue = queue
        if !normalizedQueue.contains(where: { $0.id == currentTrack.id }) {
            normalizedQueue.insert(currentTrack, at: 0)
        }
        let safePosition = sanitizedPosition(positionSec: positionSec, durationSec: durationSec)
        let safeDuration = (durationSec.isFinite && durationSec > 0) ? durationSec : max(0, currentTrack.durationSec)
        return PlaybackRecoveryState(
            currentTrack: currentTrack,
            queue: normalizedQueue,
            positionSec: safePosition,
            durationSec: safeDuration,
            updatedAt: now
        )
    }

    public static func encode(_ state: PlaybackRecoveryState) -> String? {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.withoutEscapingSlashes]
        guard let data = try? encoder.encode(state) else { return nil }
        return String(data: data, encoding: .utf8)
    }

    public static func decode(_ raw: String?) -> PlaybackRecoveryState? {
        guard let raw, !raw.isEmpty,
              let data = raw.data(using: .utf8),
              let state = try? JSONDecoder().decode(PlaybackRecoveryState.self, from: data),
              let track = state.currentTrack else {
            return nil
        }
        var normalized = state
        normalized.positionSec = sanitizedPosition(
            positionSec: state.positionSec,
            durationSec: state.durationSec > 0 ? state.durationSec : track.durationSec
        )
        if normalized.queue.isEmpty {
            normalized.queue = [track]
        } else if !normalized.queue.contains(where: { $0.id == track.id }) {
            normalized.queue.insert(track, at: 0)
        }
        return normalized
    }
}
