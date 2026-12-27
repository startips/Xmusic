import Foundation

/// Playback repeat/shuffle mode aligned with Xmusic Android (`PlaybackManager.PlayMode`).
public enum PlayMode: String, Codable, CaseIterable, Sendable {
    case listLoop = "list_loop"
    case random = "random"
    case list = "list"
    case singleLoop = "single_loop"

    public static func fromSetting(_ value: String?) -> PlayMode {
        guard let raw = value?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
              !raw.isEmpty else {
            return .listLoop
        }
        switch raw {
        case "list_loop", "listloop":
            return .listLoop
        case "random", "shuffle":
            return .random
        case "list", "sequence", "order":
            return .list
        case "single_loop", "singleloop", "single":
            return .singleLoop
        default:
            return .listLoop
        }
    }

    /// Exact cycle order matching Android `PlaybackManager.cyclePlayMode`:
    /// `listLoop -> random -> list -> singleLoop -> listLoop`.
    public var next: PlayMode {
        switch self {
        case .listLoop: return .random
        case .random: return .list
        case .list: return .singleLoop
        case .singleLoop: return .listLoop
        }
    }

    /// macOS 14+ compatible SF Symbol icon for the play mode.
    public var symbolName: String {
        switch self {
        case .listLoop: return "repeat"
        case .random: return "shuffle"
        case .list: return "arrow.right.to.line"
        case .singleLoop: return "repeat.1"
        }
    }

    /// Localization key in `Localizable.xcstrings`.
    public var labelKey: String {
        switch self {
        case .listLoop: return "play_mode.list_loop"
        case .random: return "play_mode.random"
        case .list: return "play_mode.list"
        case .singleLoop: return "play_mode.single_loop"
        }
    }
}

/// Deterministic queue & smart-shuffle planner so next-track pre-caching always knows
/// the exact track that will play next (even in `.random` mode and across round boundaries).
public final class PlaybackQueuePlanner {
    private var queueSignature: [String] = []
    private var shuffleOrder: [String] = []
    private var nextRoundOrder: [String] = []

    public init() {}

    /// Synchronizes internal shuffle deck with `queue`, keeping the current deck intact
    /// if the queue IDs have not changed.
    public func syncQueue(_ queue: [MusicTrack], anchorTrackId: String? = nil) {
        let ids = queue.map(\.id)
        if ids == queueSignature, !shuffleOrder.isEmpty {
            return
        }
        rebuildShuffleOrder(ids: ids, anchorTrackId: anchorTrackId)
    }

    /// Inserts or moves `trackId` right after `currentTrackId` in the shuffle order so
    /// "Play Next" works predictably in shuffle mode and triggers accurate prefetching.
    public func insertUpNext(_ trackId: String, after currentTrackId: String?, in queue: [MusicTrack]) {
        let ids = queue.map(\.id)
        if shuffleOrder.isEmpty {
            rebuildShuffleOrder(ids: ids, anchorTrackId: currentTrackId)
        } else {
            queueSignature = ids
            let idSet = Set(ids)
            shuffleOrder.removeAll { !idSet.contains($0) }
            let existing = Set(shuffleOrder)
            for id in ids where id != trackId && !existing.contains(id) {
                shuffleOrder.append(id)
            }
            nextRoundOrder.removeAll()
        }

        guard trackId != currentTrackId else { return }
        shuffleOrder.removeAll { $0 == trackId }

        if let curId = currentTrackId, let curPos = shuffleOrder.firstIndex(of: curId) {
            shuffleOrder.insert(trackId, at: min(curPos + 1, shuffleOrder.count))
        } else {
            shuffleOrder.insert(trackId, at: 0)
        }
    }

    /// Rebuilds the shuffle deck anchored on `anchorTrackId` (e.g., when switching into `.random`).
    public func resetShuffle(for queue: [MusicTrack], anchorTrackId: String?) {
        rebuildShuffleOrder(ids: queue.map(\.id), anchorTrackId: anchorTrackId)
    }

    /// Peeks the exact next track without advancing round state (safe to call for pre-caching).
    public func peekNextTrack(
        queue: [MusicTrack],
        currentTrackId: String?,
        mode: PlayMode,
        fromTrackEnd: Bool
    ) -> MusicTrack? {
        resolveNext(queue: queue, currentTrackId: currentTrackId, mode: mode, fromTrackEnd: fromTrackEnd, commitRound: false)
    }

    /// Advances to and returns the next track, committing shuffle round transitions if needed.
    public func advanceNextTrack(
        queue: [MusicTrack],
        currentTrackId: String?,
        mode: PlayMode,
        fromTrackEnd: Bool
    ) -> MusicTrack? {
        resolveNext(queue: queue, currentTrackId: currentTrackId, mode: mode, fromTrackEnd: fromTrackEnd, commitRound: true)
    }

    /// Computes the previous track, respecting shuffle history when in `.random` mode.
    public func previousTrack(
        queue: [MusicTrack],
        currentTrackId: String?,
        mode: PlayMode
    ) -> MusicTrack? {
        guard !queue.isEmpty else { return nil }
        guard let curId = currentTrackId else { return queue.first }

        if mode == .random {
            ensureShuffleDeck(queue: queue, anchorTrackId: curId)
            guard !shuffleOrder.isEmpty else { return queue.first }
            let byId = Dictionary(queue.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
            if let pos = shuffleOrder.firstIndex(of: curId) {
                let prevPos = (pos - 1 + shuffleOrder.count) % shuffleOrder.count
                return byId[shuffleOrder[prevPos]] ?? queue.first
            }
            return queue.first
        }

        guard let curIdx = queue.firstIndex(where: { $0.id == curId }) else {
            return queue.first
        }
        let prevIdx = (curIdx - 1 + queue.count) % queue.count
        return queue[prevIdx]
    }

    private func resolveNext(
        queue: [MusicTrack],
        currentTrackId: String?,
        mode: PlayMode,
        fromTrackEnd: Bool,
        commitRound: Bool
    ) -> MusicTrack? {
        guard !queue.isEmpty else { return nil }
        guard let curId = currentTrackId,
              let curIdx = queue.firstIndex(where: { $0.id == curId }) else {
            return queue.first
        }

        switch mode {
        case .singleLoop:
            return fromTrackEnd ? queue[curIdx] : queue[(curIdx + 1) % queue.count]
        case .listLoop:
            return queue[(curIdx + 1) % queue.count]
        case .list:
            if curIdx + 1 < queue.count {
                return queue[curIdx + 1]
            }
            return fromTrackEnd ? nil : queue[0]
        case .random:
            ensureShuffleDeck(queue: queue, anchorTrackId: curId)
            guard !shuffleOrder.isEmpty else { return queue.first }
            let byId = Dictionary(queue.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })

            guard let pos = shuffleOrder.firstIndex(of: curId) else {
                return byId[shuffleOrder[0]] ?? queue.first
            }
            if pos + 1 < shuffleOrder.count {
                return byId[shuffleOrder[pos + 1]] ?? queue[(curIdx + 1) % queue.count]
            }

            // End of current shuffle round — lazily prepare next round so peek & advance agree.
            if nextRoundOrder.count != queue.count || Set(nextRoundOrder) != Set(queue.map(\.id)) {
                nextRoundOrder = makeNextRoundOrder(ids: queue.map(\.id), avoidFirstId: curId)
            }
            let nextId = nextRoundOrder.first ?? curId
            if commitRound {
                shuffleOrder = nextRoundOrder
                nextRoundOrder = []
            }
            return byId[nextId] ?? queue.first
        }
    }

    private func ensureShuffleDeck(queue: [MusicTrack], anchorTrackId: String?) {
        let ids = queue.map(\.id)
        if ids != queueSignature || shuffleOrder.count != ids.count {
            rebuildShuffleOrder(ids: ids, anchorTrackId: anchorTrackId)
        }
    }

    private func rebuildShuffleOrder(ids: [String], anchorTrackId: String?) {
        queueSignature = ids
        nextRoundOrder = []
        guard !ids.isEmpty else {
            shuffleOrder = []
            return
        }
        var pool = ids
        if let anchor = anchorTrackId, let idx = pool.firstIndex(of: anchor) {
            pool.remove(at: idx)
            pool.shuffle()
            shuffleOrder = [anchor] + pool
        } else {
            pool.shuffle()
            shuffleOrder = pool
        }
    }

    private func makeNextRoundOrder(ids: [String], avoidFirstId: String) -> [String] {
        guard ids.count > 1 else { return ids }
        var next = ids.shuffled()
        if next.first == avoidFirstId, let swapIdx = next.indices.dropFirst().first(where: { next[$0] != avoidFirstId }) {
            next.swapAt(0, swapIdx)
        }
        return next
    }
}
