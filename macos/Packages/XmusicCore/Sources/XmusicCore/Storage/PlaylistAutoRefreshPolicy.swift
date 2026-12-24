import Foundation

public enum PlaylistAutoRefreshOutcome: Equatable, Sendable {
    case noChange
    case applySilently
    case needsConfirm
}

/// Zero-config auto-refresh timing & Strategy B conflict-protection rules mirroring Android
/// `PlaylistAutoRefreshManager`.
public enum PlaylistAutoRefreshPolicy {
    public static let onlineRefreshTTLMs: Int64 = 12 * 60 * 60 * 1000
    public static let sweepCooldownMs: Int64 = 15 * 60 * 1000
    public static let startupDelaySec: TimeInterval = 5.0
    public static let failureBackoffMs: Int64 = 30 * 60 * 1000
    public static let localScanCooldownMs: Int64 = 30 * 60 * 1000
    public static let statsDebounceSec: TimeInterval = 5.0
    public static let interPlaylistDelaySec: TimeInterval = 1.5
    public static let maxPlaylistsPerSweep: Int = 5

    public static func evaluateRefreshDiff(
        existing: [MusicTrack],
        fresh: [MusicTrack]
    ) -> PlaylistAutoRefreshOutcome {
        let existingIds = existing.map(\.id)
        let freshIds = fresh.map(\.id)
        if existingIds == freshIds {
            return .noChange
        }
        let freshIdSet = Set(freshIds)
        if existingIds.contains(where: { !freshIdSet.contains($0) }) {
            return .needsConfirm
        }
        return .applySilently
    }

    public static func isOnlinePlaylistDue(
        _ playlist: UserPlaylistInfo,
        supportedOnlineSources: Set<String>,
        nowMs: Int64,
        lastFailedAtMs: [String: Int64],
        ttlMs: Int64 = onlineRefreshTTLMs,
        backoffMs: Int64 = failureBackoffMs
    ) -> Bool {
        let src = playlist.source?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let sid = playlist.sourceListId?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !src.isEmpty, !sid.isEmpty else { return false }
        guard src != ListeningStatsRepository.sourceStats else { return false }
        guard supportedOnlineSources.contains(src) else { return false }

        if let failAt = lastFailedAtMs[playlist.id] {
            let sinceFail = nowMs - failAt
            if sinceFail >= 0 && sinceFail < backoffMs {
                return false
            }
        }

        guard let updatedAt = playlist.locationUpdateTime else {
            return true
        }
        if updatedAt > nowMs {
            return false
        }
        return (nowMs - updatedAt) >= ttlMs
    }

    public static func selectDueOnlinePlaylists(
        from playlists: [UserPlaylistInfo],
        supportedOnlineSources: Set<String>,
        nowMs: Int64,
        lastFailedAtMs: [String: Int64],
        ttlMs: Int64 = onlineRefreshTTLMs,
        backoffMs: Int64 = failureBackoffMs,
        maxCount: Int = maxPlaylistsPerSweep
    ) -> [UserPlaylistInfo] {
        guard maxCount > 0 else { return [] }
        return Array(
            playlists
                .filter {
                    isOnlinePlaylistDue(
                        $0,
                        supportedOnlineSources: supportedOnlineSources,
                        nowMs: nowMs,
                        lastFailedAtMs: lastFailedAtMs,
                        ttlMs: ttlMs,
                        backoffMs: backoffMs
                    )
                }
                .sorted { ($0.locationUpdateTime ?? 0) < ($1.locationUpdateTime ?? 0) }
                .prefix(maxCount)
        )
    }
}
