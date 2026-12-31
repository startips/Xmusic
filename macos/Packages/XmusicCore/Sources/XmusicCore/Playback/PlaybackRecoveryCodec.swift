import Foundation

/// Local-only playback recovery snapshot persisted when the macOS app quits or periodically
/// while playing. Restores the last track, queue and position in a paused state so the user
/// can press Play to continue from where they left off.
public struct PlaybackRecoveryState: Codable, Equatable, Sendable {
    public var schemaVersion: Int
    public var currentTrack: MusicTrack?
    public var queue: [MusicTrack]
    public var positionSec: Double
    public var durationSec: Double
    public var updatedAt: TimeInterval

    public init(
        schemaVersion: Int = PlaybackRecoveryCodec.currentSchemaVersion,
        currentTrack: MusicTrack?,
        queue: [MusicTrack],
        positionSec: Double,
        durationSec: Double,
        updatedAt: TimeInterval
    ) {
        self.schemaVersion = schemaVersion
        self.currentTrack = currentTrack
        self.queue = queue
        self.positionSec = positionSec
        self.durationSec = durationSec
        self.updatedAt = updatedAt
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.schemaVersion = try c.decodeIfPresent(Int.self, forKey: .schemaVersion) ?? 1
        self.currentTrack = try c.decodeIfPresent(MusicTrack.self, forKey: .currentTrack)
        self.queue = try c.decodeIfPresent([MusicTrack].self, forKey: .queue) ?? []
        self.positionSec = try c.decodeIfPresent(Double.self, forKey: .positionSec) ?? 0
        self.durationSec = try c.decodeIfPresent(Double.self, forKey: .durationSec) ?? 0
        self.updatedAt = try c.decodeIfPresent(TimeInterval.self, forKey: .updatedAt) ?? 0
    }
}

public enum PlaybackRecoveryCodec {
    public static let storageKey = "@macos_playback_recovery_v1"
    public static let currentSchemaVersion = 1
    public static let maxPersistedQueueCount = 200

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

    /// Strips bulky re-loadable fields (such as embedded local lyrics) before persisting a track
    /// in the recovery snapshot so periodic saves stay fast and compact.
    public static func strippedForRecovery(_ track: MusicTrack) -> MusicTrack {
        var compact = track
        compact.localLyric = nil
        return compact
    }

    /// Keeps at most `maxCount` tracks centered around `currentTrack` so huge playlists never
    /// bloat periodic persistence or startup recovery decoding.
    public static func boundedQueue(
        _ queue: [MusicTrack],
        anchoredAt currentTrack: MusicTrack,
        maxCount: Int = maxPersistedQueueCount
    ) -> [MusicTrack] {
        let limit = max(1, maxCount)
        let compactCurrent = strippedForRecovery(currentTrack)
        guard !queue.isEmpty else { return [compactCurrent] }

        if let anchorIdx = queue.firstIndex(where: { $0.id == currentTrack.id }) {
            let slice: ArraySlice<MusicTrack>
            if queue.count <= limit {
                slice = queue[...]
            } else {
                let halfBefore = limit / 2
                let maxStart = queue.count - limit
                let start = min(max(0, anchorIdx - halfBefore), maxStart)
                slice = queue[start..<(start + limit)]
            }
            return slice.map(strippedForRecovery)
        }

        let tailBudget = max(0, limit - 1)
        var result: [MusicTrack] = [compactCurrent]
        if tailBudget > 0 {
            result.append(contentsOf: queue.prefix(tailBudget).map(strippedForRecovery))
        }
        return result
    }

    public static func makeState(
        currentTrack: MusicTrack?,
        queue: [MusicTrack],
        positionSec: Double,
        durationSec: Double,
        now: TimeInterval = Date().timeIntervalSince1970,
        maxQueueCount: Int = maxPersistedQueueCount
    ) -> PlaybackRecoveryState? {
        guard let currentTrack else { return nil }
        let compactCurrent = strippedForRecovery(currentTrack)
        let normalizedQueue = boundedQueue(queue, anchoredAt: compactCurrent, maxCount: maxQueueCount)
        let safePosition = sanitizedPosition(positionSec: positionSec, durationSec: durationSec)
        let safeDuration = (durationSec.isFinite && durationSec > 0) ? durationSec : max(0, compactCurrent.durationSec)
        return PlaybackRecoveryState(
            schemaVersion: currentSchemaVersion,
            currentTrack: compactCurrent,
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
