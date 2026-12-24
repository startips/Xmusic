import Foundation

public struct UserPlaylistInfo: Codable, Equatable, Identifiable, Sendable {
    public let id: String
    public var name: String
    public var source: String?
    public var sourceListId: String?
    public var locationUpdateTime: Int64?

    public init(
        id: String,
        name: String,
        source: String? = nil,
        sourceListId: String? = nil,
        locationUpdateTime: Int64? = nil
    ) {
        self.id = id
        self.name = name
        self.source = source
        self.sourceListId = sourceListId
        self.locationUpdateTime = locationUpdateTime
    }

    public func isRefreshable(supportedOnlineSources: Set<String>) -> Bool {
        let src = source?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let sid = sourceListId?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !src.isEmpty, !sid.isEmpty else { return false }
        if src == ListeningStatsRepository.sourceStats {
            return ListeningStatsRepository.isValidStatsSourceListId(sid)
        }
        return supportedOnlineSources.contains(src)
    }

    public func toJSONObject() -> [String: Any] {
        var obj: [String: Any] = [
            "id": id,
            "name": name,
        ]
        if let source, !source.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            obj["source"] = source
        }
        if let sourceListId, !sourceListId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            obj["sourceListId"] = sourceListId
        }
        obj["locationUpdateTime"] = locationUpdateTime ?? NSNull()
        return obj
    }

    public static func fromJSONObject(_ obj: [String: Any]) -> UserPlaylistInfo? {
        guard let id = (obj["id"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !id.isEmpty,
              let name = (obj["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
              !name.isEmpty else {
            return nil
        }
        let src = (obj["source"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
        let srcListId = (obj["sourceListId"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
        let updateTime: Int64?
        if let n = obj["locationUpdateTime"] as? NSNumber, !(obj["locationUpdateTime"] is NSNull) {
            let v = n.int64Value
            updateTime = v > 0 ? v : nil
        } else {
            updateTime = nil
        }
        return UserPlaylistInfo(
            id: id,
            name: name,
            source: (src?.isEmpty == false) ? src : nil,
            sourceListId: (srcListId?.isEmpty == false) ? srcListId : nil,
            locationUpdateTime: updateTime
        )
    }
}

public struct OnlinePlaylistFetchResult: Sendable {
    public let info: SongListDetailInfo?
    public let tracks: [MusicTrack]

    public init(info: SongListDetailInfo?, tracks: [MusicTrack]) {
        self.info = info
        self.tracks = tracks
    }
}

public enum PlaylistSortField: String, Sendable {
    case name
    case singer
    case album
    case duration
    case source
}

public enum PlaylistSortOrder: String, Sendable {
    case asc
    case desc
    case random
}

/// Persistent playlist repository mirroring Android `PlaylistRepository.kt`.
/// Built-in playlists: `love` (favorites), `default` (recent history, capped at 200),
/// `local` (local imported files — local only, NOT synced), `download` (local only, NOT synced).
/// Custom playlists are stored in `@user_list` metadata + `playlist_tracks` table.
public final class PlaylistRepository: @unchecked Sendable {
    public static let keyUserList = "@user_list"
    public static let listIdLove = "love"
    public static let listIdDefault = "default"
    public static let listIdLocal = "local"
    public static let listIdDownload = "download"
    public static let maxDefaultHistory = 200
    public static let builtinIds: Set<String> = [listIdLove, listIdDefault, listIdLocal, listIdDownload]

    public var onPlaylistsChanged: (@Sendable () -> Void)?
    /// Fired only for syncable playlist mutations (`love`, `default`, user playlists), NOT `local`/`download` or remote restore.
    public var onLocalPlaylistMutated: (@Sendable () -> Void)?

    private let storage: XmusicStorageEngine
    private let lock = NSLock()
    private var userPlaylistsCache: [UserPlaylistInfo] = []
    private var tracksCache: [String: [MusicTrack]] = [:]

    public init(storage: XmusicStorageEngine) {
        self.storage = storage
        reloadFromStorage()
    }

    public func reloadFromStorage() {
        let parsedUserLists = Self.parseUserListJSON(try? storage.getItem(Self.keyUserList))
        var loaded: [String: [MusicTrack]] = [:]
        for bid in [Self.listIdLove, Self.listIdDefault, Self.listIdLocal, Self.listIdDownload] {
            loaded[bid] = (try? storage.loadPlaylistTracks(listId: bid)) ?? []
        }
        for info in parsedUserLists {
            loaded[info.id] = (try? storage.loadPlaylistTracks(listId: info.id)) ?? []
        }
        lock.withLock {
            userPlaylistsCache = parsedUserLists
            tracksCache = loaded
        }
        onPlaylistsChanged?()
    }

    public func userPlaylists() -> [UserPlaylistInfo] {
        lock.withLock { userPlaylistsCache }
    }

    public func tracks(for listId: String) -> [MusicTrack] {
        lock.withLock { tracksCache[listId] ?? [] }
    }

    public func favoriteTrackIds() -> Set<String> {
        lock.withLock { Set((tracksCache[Self.listIdLove] ?? []).map(\.id)) }
    }

    public func isFavorite(_ trackId: String) -> Bool {
        lock.withLock { (tracksCache[Self.listIdLove] ?? []).contains(where: { $0.id == trackId }) }
    }

    @discardableResult
    public func toggleFavorite(_ track: MusicTrack) -> Bool {
        let isNowFavorite: Bool = lock.withLock {
            var current = tracksCache[Self.listIdLove] ?? []
            if let idx = current.firstIndex(where: { $0.id == track.id }) {
                current.remove(at: idx)
                tracksCache[Self.listIdLove] = current
                return false
            } else {
                current.insert(track, at: 0)
                tracksCache[Self.listIdLove] = current
                return true
            }
        }
        persistTracks(listId: Self.listIdLove, notifySync: true)
        return isNowFavorite
    }

    public func recordRecentPlay(_ track: MusicTrack) {
        lock.withLock {
            var current = tracksCache[Self.listIdDefault] ?? []
            current.removeAll { $0.id == track.id }
            current.insert(track, at: 0)
            if current.count > Self.maxDefaultHistory {
                current.removeLast(current.count - Self.maxDefaultHistory)
            }
            tracksCache[Self.listIdDefault] = current
        }
        persistTracks(listId: Self.listIdDefault, notifySync: true)
    }

    @discardableResult
    public func createUserPlaylist(
        name: String,
        source: String? = nil,
        sourceListId: String? = nil,
        initialTracks: [MusicTrack] = []
    ) -> UserPlaylistInfo {
        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let finalName = cleanName.isEmpty ? "Playlist" : cleanName
        if let sourceListId, !sourceListId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            let existing: UserPlaylistInfo? = lock.withLock {
                userPlaylistsCache.first { $0.source == source && $0.sourceListId == sourceListId }
            }
            if let existing {
                if !initialTracks.isEmpty {
                    addTracks(initialTracks, to: existing.id, prepend: false)
                }
                return existing
            }
        }
        let info = UserPlaylistInfo(
            id: "userlist_\(UUID().uuidString.replacingOccurrences(of: "-", with: "").prefix(12).lowercased())",
            name: finalName,
            source: source,
            sourceListId: sourceListId,
            locationUpdateTime: Int64(Date().timeIntervalSince1970 * 1000)
        )
        let deduped = Self.deduplicate(initialTracks)
        let listsSnapshot: [UserPlaylistInfo] = lock.withLock {
            userPlaylistsCache.append(info)
            tracksCache[info.id] = deduped
            return userPlaylistsCache
        }
        try? storage.setItem(Self.keyUserList, value: Self.serializeUserListJSON(listsSnapshot))
        try? storage.replacePlaylistTracks(listId: info.id, tracks: deduped)
        onPlaylistsChanged?()
        onLocalPlaylistMutated?()
        return info
    }

    public func renameUserPlaylist(id: String, newName: String) {
        let clean = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, !Self.builtinIds.contains(id) else { return }
        let updated: [UserPlaylistInfo]? = lock.withLock {
            guard let idx = userPlaylistsCache.firstIndex(where: { $0.id == id }) else { return nil }
            userPlaylistsCache[idx].name = clean
            userPlaylistsCache[idx].locationUpdateTime = Int64(Date().timeIntervalSince1970 * 1000)
            return userPlaylistsCache
        }
        guard let updated else { return }
        try? storage.setItem(Self.keyUserList, value: Self.serializeUserListJSON(updated))
        onPlaylistsChanged?()
        onLocalPlaylistMutated?()
    }

    /// Updates only `locationUpdateTime` in memory & metadata storage without touching tracks
    /// or firing `onLocalPlaylistMutated` (avoids unnecessary cloud sync traffic on no-op checks).
    public func touchPlaylistUpdateTime(
        id: String,
        updatedTimeMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) {
        guard !Self.builtinIds.contains(id) else { return }
        let listsSnapshot: [UserPlaylistInfo]? = lock.withLock {
            guard let idx = userPlaylistsCache.firstIndex(where: { $0.id == id }) else { return nil }
            userPlaylistsCache[idx].locationUpdateTime = updatedTimeMs
            return userPlaylistsCache
        }
        guard let listsSnapshot else { return }
        try? storage.setItem(Self.keyUserList, value: Self.serializeUserListJSON(listsSnapshot))
        onPlaylistsChanged?()
    }

    public func updateOnlinePlaylistTracks(
        id: String,
        tracks: [MusicTrack],
        updatedTimeMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) {
        guard !Self.builtinIds.contains(id) else { return }
        let deduped = Self.deduplicate(tracks)
        let listsSnapshot: [UserPlaylistInfo]? = lock.withLock {
            guard let idx = userPlaylistsCache.firstIndex(where: { $0.id == id }) else { return nil }
            tracksCache[id] = deduped
            userPlaylistsCache[idx].locationUpdateTime = updatedTimeMs
            return userPlaylistsCache
        }
        guard let listsSnapshot else { return }
        try? storage.setItem(Self.keyUserList, value: Self.serializeUserListJSON(listsSnapshot))
        try? storage.replacePlaylistTracks(listId: id, tracks: deduped)
        onPlaylistsChanged?()
        onLocalPlaylistMutated?()
    }

    public func deleteUserPlaylist(id: String) {
        guard !Self.builtinIds.contains(id) else { return }
        let updated: [UserPlaylistInfo]? = lock.withLock {
            let before = userPlaylistsCache.count
            userPlaylistsCache.removeAll { $0.id == id }
            guard userPlaylistsCache.count != before else { return nil }
            tracksCache.removeValue(forKey: id)
            return userPlaylistsCache
        }
        guard let updated else { return }
        try? storage.setItem(Self.keyUserList, value: Self.serializeUserListJSON(updated))
        try? storage.deletePlaylistTracks(listId: id)
        onPlaylistsChanged?()
        onLocalPlaylistMutated?()
    }

    @discardableResult
    public func addTracks(_ incoming: [MusicTrack], to listId: String, prepend: Bool = false) -> Int {
        guard !incoming.isEmpty else { return 0 }
        let addedCount: Int = lock.withLock {
            var current = tracksCache[listId] ?? []
            var existingIds = Set(current.map(\.id))
            var toInsert: [MusicTrack] = []
            for t in incoming where existingIds.insert(t.id).inserted {
                toInsert.append(t)
            }
            guard !toInsert.isEmpty else { return 0 }
            if prepend {
                current.insert(contentsOf: toInsert, at: 0)
            } else {
                current.append(contentsOf: toInsert)
            }
            tracksCache[listId] = current
            return toInsert.count
        }
        guard addedCount > 0 else { return 0 }
        let syncable = (listId != Self.listIdLocal && listId != Self.listIdDownload)
        persistTracks(listId: listId, notifySync: syncable)
        return addedCount
    }

    public func removeTrack(trackId: String, from listId: String) {
        _ = removeTracks(trackIds: [trackId], from: listId)
    }

    @discardableResult
    public func removeTracks(trackIds: Set<String>, from listId: String) -> Int {
        guard !trackIds.isEmpty else { return 0 }
        let removedCount: Int = lock.withLock {
            var current = tracksCache[listId] ?? []
            let before = current.count
            current.removeAll { trackIds.contains($0.id) }
            let delta = before - current.count
            guard delta > 0 else { return 0 }
            tracksCache[listId] = current
            return delta
        }
        guard removedCount > 0 else { return 0 }
        let syncable = (listId != Self.listIdLocal && listId != Self.listIdDownload)
        persistTracks(listId: listId, notifySync: syncable)
        return removedCount
    }

    public func clearPlaylist(listId: String) {
        lock.withLock {
            tracksCache[listId] = []
        }
        let syncable = (listId != Self.listIdLocal && listId != Self.listIdDownload)
        persistTracks(listId: listId, notifySync: syncable)
    }

    public func searchTracks(in listId: String, query: String) -> [MusicTrack] {
        (try? storage.loadPlaylistTracks(listId: listId, searchQuery: query)) ?? []
    }

    /// Exports sync payload matching `sync-server` `playlists` module schema.
    /// Explicitly excludes `local` and `download` playlists.
    public func exportSyncPayloadObject() -> [String: Any] {
        let snapshot: ([MusicTrack], [MusicTrack], [UserPlaylistInfo], [String: [MusicTrack]]) = lock.withLock {
            (
                tracksCache[Self.listIdDefault] ?? [],
                tracksCache[Self.listIdLove] ?? [],
                userPlaylistsCache,
                tracksCache
            )
        }
        let defaultArr = snapshot.0.map { $0.toStorageDictionary() }
        let loveArr = snapshot.1.map { $0.toStorageDictionary() }
        let userArr: [[String: Any]] = snapshot.2.map { info in
            var obj = info.toJSONObject()
            let list = snapshot.3[info.id] ?? []
            obj["list"] = list.map { $0.toStorageDictionary() }
            return obj
        }
        return [
            "defaultList": defaultArr,
            "loveList": loveArr,
            "userList": userArr,
        ]
    }

    /// Applies restored or cloud-synced playlists without touching `local` or `download` playlists
    /// and without firing `onLocalPlaylistMutated`.
    public func applyRestoredPlaylists(
        defaultTracks: [MusicTrack]?,
        loveTracks: [MusicTrack]?,
        userLists: [(UserPlaylistInfo, [MusicTrack])]?
    ) {
        let removedUserIds: Set<String> = lock.withLock {
            if let defaultTracks {
                tracksCache[Self.listIdDefault] = Array(Self.deduplicate(defaultTracks).prefix(Self.maxDefaultHistory))
            }
            if let loveTracks {
                tracksCache[Self.listIdLove] = Self.deduplicate(loveTracks)
            }
            if let userLists {
                let oldIds = Set(userPlaylistsCache.map(\.id))
                var newInfos: [UserPlaylistInfo] = []
                var seen = Set<String>()
                for (info, tracks) in userLists {
                    guard !Self.builtinIds.contains(info.id), seen.insert(info.id).inserted else { continue }
                    newInfos.append(info)
                    tracksCache[info.id] = Self.deduplicate(tracks)
                }
                let removed = oldIds.subtracting(seen)
                for rmId in removed {
                    tracksCache.removeValue(forKey: rmId)
                }
                userPlaylistsCache = newInfos
                return removed
            }
            return []
        }

        if defaultTracks != nil {
            try? storage.replacePlaylistTracks(listId: Self.listIdDefault, tracks: tracks(for: Self.listIdDefault))
        }
        if loveTracks != nil {
            try? storage.replacePlaylistTracks(listId: Self.listIdLove, tracks: tracks(for: Self.listIdLove))
        }
        if userLists != nil {
            let infos = userPlaylists()
            try? storage.setItem(Self.keyUserList, value: Self.serializeUserListJSON(infos))
            for info in infos {
                try? storage.replacePlaylistTracks(listId: info.id, tracks: tracks(for: info.id))
            }
            for rmId in removedUserIds {
                try? storage.deletePlaylistTracks(listId: rmId)
            }
        }
        onPlaylistsChanged?()
    }

    public static func fetchOnlinePlaylistFull(
        fetchPage: (Int) async throws -> SongListDetailResult,
        maxPages: Int = 10,
        maxTracks: Int = 2000
    ) async throws -> OnlinePlaylistFetchResult {
        var seen = Set<String>()
        var all: [MusicTrack] = []
        var firstInfo: SongListDetailInfo?
        var page = 1
        while page <= maxPages && all.count < maxTracks {
            let res = try await fetchPage(page)
            if page == 1 {
                firstInfo = res.info
            }
            let before = all.count
            for track in res.list {
                if seen.insert(track.id).inserted {
                    all.append(track)
                    if all.count >= maxTracks { break }
                }
            }
            let addedThisPage = all.count - before
            let pageLimit = max(1, res.limit)
            let reachedEnd = res.list.isEmpty
                || addedThisPage == 0
                || (res.total > 0 && all.count >= res.total)
                || res.list.count < pageLimit
                || (page > 1 && res.page == 1)
            if reachedEnd { break }
            page += 1
        }
        return OnlinePlaylistFetchResult(info: firstInfo, tracks: all)
    }

    public static func fetchOnlinePlaylistTracks(
        fetchPage: (Int) async throws -> SongListDetailResult,
        maxPages: Int = 10,
        maxTracks: Int = 2000
    ) async throws -> [MusicTrack] {
        try await fetchOnlinePlaylistFull(fetchPage: fetchPage, maxPages: maxPages, maxTracks: maxTracks).tracks
    }

    public static func sortTracks(_ tracks: [MusicTrack], field: PlaylistSortField, order: PlaylistSortOrder) -> [MusicTrack] {
        guard tracks.count > 1 else { return tracks }
        if order == .random { return tracks.shuffled() }
        let sorted = tracks.sorted { a, b in
            let cmp: ComparisonResult
            switch field {
            case .name:
                cmp = a.name.trimmingCharacters(in: .whitespaces).localizedCompare(b.name.trimmingCharacters(in: .whitespaces))
            case .singer:
                cmp = a.singer.trimmingCharacters(in: .whitespaces).localizedCompare(b.singer.trimmingCharacters(in: .whitespaces))
            case .album:
                cmp = a.albumName.trimmingCharacters(in: .whitespaces).localizedCompare(b.albumName.trimmingCharacters(in: .whitespaces))
            case .duration:
                if a.durationSec == b.durationSec { cmp = .orderedSame }
                else { cmp = a.durationSec < b.durationSec ? .orderedAscending : .orderedDescending }
            case .source:
                cmp = a.source.localizedCompare(b.source)
            }
            if cmp != .orderedSame { return cmp == .orderedAscending }
            return a.id < b.id
        }
        return order == .desc ? sorted.reversed() : sorted
    }

    public static func parseUserListJSON(_ raw: String?) -> [UserPlaylistInfo] {
        guard let raw, !raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              let data = raw.data(using: .utf8),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            return []
        }
        var out: [UserPlaylistInfo] = []
        var seen = Set<String>()
        for obj in arr {
            guard let item = UserPlaylistInfo.fromJSONObject(obj),
                  !builtinIds.contains(item.id),
                  seen.insert(item.id).inserted else {
                continue
            }
            out.append(item)
        }
        return out
    }

    public static func serializeUserListJSON(_ lists: [UserPlaylistInfo]) -> String {
        let arr = lists.map { $0.toJSONObject() }
        guard let data = try? JSONSerialization.data(withJSONObject: arr, options: []) else {
            return "[]"
        }
        return String(decoding: data, as: UTF8.self)
    }

    private func persistTracks(listId: String, notifySync: Bool) {
        let snapshot = tracks(for: listId)
        try? storage.replacePlaylistTracks(listId: listId, tracks: snapshot)
        onPlaylistsChanged?()
        if notifySync {
            onLocalPlaylistMutated?()
        }
    }

    private static func deduplicate(_ tracks: [MusicTrack]) -> [MusicTrack] {
        var seen = Set<String>()
        return tracks.filter { seen.insert($0.id).inserted }
    }
}
