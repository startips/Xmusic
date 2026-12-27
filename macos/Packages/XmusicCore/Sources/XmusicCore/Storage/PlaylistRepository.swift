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
    private let writeQueue = DispatchQueue(label: "com.startips.xmusic.playlist.write")
    private let lock = NSLock()
    private var userPlaylistsCache: [UserPlaylistInfo] = []
    private var tracksCache: [String: [MusicTrack]] = [:]
    private var listWriteGeneration: [String: UInt64] = [:]

    public init(storage: XmusicStorageEngine) {
        self.storage = storage
        reloadFromStorage()
    }

    public func flushSync() {
        writeQueue.sync {}
    }

    private func enqueueListWriteLocked(listId: String, tracks: [MusicTrack]) {
        let gen = (listWriteGeneration[listId] ?? 0) &+ 1
        listWriteGeneration[listId] = gen
        let storage = self.storage
        writeQueue.async { [weak self] in
            guard let self else { return }
            let isLatest = self.lock.withLock { self.listWriteGeneration[listId] == gen }
            guard isLatest else { return }
            try? storage.replacePlaylistTracks(listId: listId, tracks: tracks)
        }
    }

    private func enqueueUserListMetaWriteLocked(_ listsSnapshot: [UserPlaylistInfo]) {
        let storage = self.storage
        let serialized = Self.serializeUserListJSON(listsSnapshot)
        writeQueue.async {
            try? storage.setItem(Self.keyUserList, value: serialized)
        }
    }

    public func reloadFromStorage() {
        writeQueue.sync {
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
        }
        onPlaylistsChanged?()
    }

    public func userPlaylists() -> [UserPlaylistInfo] {
        lock.withLock { userPlaylistsCache }
    }

    public func tracks(for listId: String) -> [MusicTrack] {
        lock.withLock { tracksCache[listId] ?? [] }
    }

    public func trackCount(for listId: String) -> Int {
        lock.withLock { tracksCache[listId]?.count ?? 0 }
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
            let fav: Bool
            if let idx = current.firstIndex(where: { $0.id == track.id }) {
                current.remove(at: idx)
                fav = false
            } else {
                current.insert(track, at: 0)
                fav = true
            }
            tracksCache[Self.listIdLove] = current
            enqueueListWriteLocked(listId: Self.listIdLove, tracks: current)
            return fav
        }
        onPlaylistsChanged?()
        onLocalPlaylistMutated?()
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
            enqueueListWriteLocked(listId: Self.listIdDefault, tracks: current)
        }
        onPlaylistsChanged?()
        onLocalPlaylistMutated?()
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
        let (result, changed, syncable): (UserPlaylistInfo, Bool, Bool) = lock.withLock {
            if let sourceListId, !sourceListId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                if let existing = userPlaylistsCache.first(where: { $0.source == source && $0.sourceListId == sourceListId }) {
                    if !initialTracks.isEmpty {
                        let added = addTracksLocked(initialTracks, to: existing.id, prepend: false)
                        return (existing, added.changed, added.syncable)
                    }
                    return (existing, false, false)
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
            userPlaylistsCache.append(info)
            tracksCache[info.id] = deduped
            let listsSnapshot = userPlaylistsCache
            let gen = (listWriteGeneration[info.id] ?? 0) &+ 1
            listWriteGeneration[info.id] = gen
            let serialized = Self.serializeUserListJSON(listsSnapshot)
            let storage = self.storage
            writeQueue.async {
                try? storage.performTransaction { tx in
                    try tx.setItem(Self.keyUserList, value: serialized)
                    try tx.replacePlaylistTracks(listId: info.id, tracks: deduped)
                }
            }
            return (info, true, true)
        }
        if changed { onPlaylistsChanged?() }
        if syncable { onLocalPlaylistMutated?() }
        return result
    }

    public func renameUserPlaylist(id: String, newName: String) {
        let clean = newName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty, !Self.builtinIds.contains(id) else { return }
        let didUpdate: Bool = lock.withLock {
            guard let idx = userPlaylistsCache.firstIndex(where: { $0.id == id }) else { return false }
            userPlaylistsCache[idx].name = clean
            userPlaylistsCache[idx].locationUpdateTime = Int64(Date().timeIntervalSince1970 * 1000)
            enqueueUserListMetaWriteLocked(userPlaylistsCache)
            return true
        }
        guard didUpdate else { return }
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
        let didUpdate: Bool = lock.withLock {
            guard let idx = userPlaylistsCache.firstIndex(where: { $0.id == id }) else { return false }
            userPlaylistsCache[idx].locationUpdateTime = updatedTimeMs
            enqueueUserListMetaWriteLocked(userPlaylistsCache)
            return true
        }
        guard didUpdate else { return }
        onPlaylistsChanged?()
    }

    public func updateOnlinePlaylistTracks(
        id: String,
        tracks: [MusicTrack],
        updatedTimeMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) {
        guard !Self.builtinIds.contains(id) else { return }
        let deduped = Self.deduplicate(tracks)
        let didUpdate: Bool = lock.withLock {
            guard let idx = userPlaylistsCache.firstIndex(where: { $0.id == id }) else { return false }
            tracksCache[id] = deduped
            userPlaylistsCache[idx].locationUpdateTime = updatedTimeMs
            let gen = (listWriteGeneration[id] ?? 0) &+ 1
            listWriteGeneration[id] = gen
            let serialized = Self.serializeUserListJSON(userPlaylistsCache)
            let storage = self.storage
            writeQueue.async {
                try? storage.performTransaction { tx in
                    try tx.setItem(Self.keyUserList, value: serialized)
                    try tx.replacePlaylistTracks(listId: id, tracks: deduped)
                }
            }
            return true
        }
        guard didUpdate else { return }
        onPlaylistsChanged?()
        onLocalPlaylistMutated?()
    }

    public func deleteUserPlaylist(id: String) {
        guard !Self.builtinIds.contains(id) else { return }
        let didDelete: Bool = lock.withLock {
            let before = userPlaylistsCache.count
            userPlaylistsCache.removeAll { $0.id == id }
            guard userPlaylistsCache.count != before else { return false }
            tracksCache.removeValue(forKey: id)
            let gen = (listWriteGeneration[id] ?? 0) &+ 1
            listWriteGeneration[id] = gen
            let serialized = Self.serializeUserListJSON(userPlaylistsCache)
            let storage = self.storage
            writeQueue.async {
                try? storage.performTransaction { tx in
                    try tx.setItem(Self.keyUserList, value: serialized)
                    try tx.deletePlaylistTracks(listId: id)
                }
            }
            return true
        }
        guard didDelete else { return }
        onPlaylistsChanged?()
        onLocalPlaylistMutated?()
    }

    public func reorderUserPlaylists(orderedIds: [String]) {
        guard orderedIds.count > 1 else { return }
        let didReorder: Bool = lock.withLock {
            let current = userPlaylistsCache
            guard current.count > 1 else { return false }
            let byId = Dictionary(uniqueKeysWithValues: current.map { ($0.id, $0) })
            var reordered: [UserPlaylistInfo] = []
            var seen = Set<String>()
            for id in orderedIds {
                if let info = byId[id], seen.insert(id).inserted {
                    reordered.append(info)
                }
            }
            for info in current where seen.insert(info.id).inserted {
                reordered.append(info)
            }
            guard reordered.map(\.id) != current.map(\.id) else { return false }
            userPlaylistsCache = reordered
            enqueueUserListMetaWriteLocked(reordered)
            return true
        }
        guard didReorder else { return }
        onPlaylistsChanged?()
        onLocalPlaylistMutated?()
    }

    public static func normalizePlaylistSourceListId(
        source: String,
        rawInput: String,
        miguExtractor: (String) -> String? = { _ in nil }
    ) -> String {
        let trimmed = rawInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        if source == "mg" {
            if let extracted = miguExtractor(trimmed),
               !extracted.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                return extracted.trimmingCharacters(in: .whitespacesAndNewlines)
            }
            return trimmed
        }
        let patterns = [
            #"(?:id|disstid|playlistId)=(\d+)"#,
            #"/playlist/(\d+)"#,
        ]
        let nsRange = NSRange(trimmed.startIndex..<trimmed.endIndex, in: trimmed)
        for pattern in patterns {
            if let regex = try? NSRegularExpression(pattern: pattern),
               let match = regex.firstMatch(in: trimmed, range: nsRange),
               match.numberOfRanges >= 2,
               let range = Range(match.range(at: 1), in: trimmed) {
                return String(trimmed[range])
            }
        }
        return trimmed
    }

    @discardableResult
    public func addTracks(_ incoming: [MusicTrack], to listId: String, prepend: Bool = false) -> Int {
        guard !incoming.isEmpty else { return 0 }
        let res = lock.withLock {
            addTracksLocked(incoming, to: listId, prepend: prepend)
        }
        guard res.addedCount > 0 else { return 0 }
        if res.changed { onPlaylistsChanged?() }
        if res.syncable { onLocalPlaylistMutated?() }
        return res.addedCount
    }

    private func addTracksLocked(
        _ incoming: [MusicTrack],
        to listId: String,
        prepend: Bool
    ) -> (addedCount: Int, changed: Bool, syncable: Bool) {
        var current = tracksCache[listId] ?? []
        var existingIds = Set(current.map(\.id))
        var toInsert: [MusicTrack] = []
        for t in incoming where existingIds.insert(t.id).inserted {
            toInsert.append(t)
        }
        guard !toInsert.isEmpty else { return (0, false, false) }
        if prepend {
            current.insert(contentsOf: toInsert, at: 0)
        } else {
            current.append(contentsOf: toInsert)
        }
        tracksCache[listId] = current
        enqueueListWriteLocked(listId: listId, tracks: current)
        let syncable = (listId != Self.listIdLocal && listId != Self.listIdDownload)
        return (toInsert.count, true, syncable)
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
            enqueueListWriteLocked(listId: listId, tracks: current)
            return delta
        }
        guard removedCount > 0 else { return 0 }
        let syncable = (listId != Self.listIdLocal && listId != Self.listIdDownload)
        onPlaylistsChanged?()
        if syncable { onLocalPlaylistMutated?() }
        return removedCount
    }

    public func clearPlaylist(listId: String) {
        lock.withLock {
            tracksCache[listId] = []
            enqueueListWriteLocked(listId: listId, tracks: [])
        }
        let syncable = (listId != Self.listIdLocal && listId != Self.listIdDownload)
        onPlaylistsChanged?()
        if syncable { onLocalPlaylistMutated?() }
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
        writeQueue.sync {
            let snapshot: (
                defaultSnap: [MusicTrack]?,
                loveSnap: [MusicTrack]?,
                infosSnap: [UserPlaylistInfo]?,
                userTracksSnap: [String: [MusicTrack]],
                removedIds: Set<String>
            ) = lock.withLock {
                var defSnap: [MusicTrack]? = nil
                var lvSnap: [MusicTrack]? = nil
                if let defaultTracks {
                    let dedup = Array(Self.deduplicate(defaultTracks).prefix(Self.maxDefaultHistory))
                    tracksCache[Self.listIdDefault] = dedup
                    defSnap = dedup
                }
                if let loveTracks {
                    let dedup = Self.deduplicate(loveTracks)
                    tracksCache[Self.listIdLove] = dedup
                    lvSnap = dedup
                }
                var infosSnap: [UserPlaylistInfo]? = nil
                var userTracksSnap: [String: [MusicTrack]] = [:]
                var removed: Set<String> = []
                if let userLists {
                    let oldIds = Set(userPlaylistsCache.map(\.id))
                    var newInfos: [UserPlaylistInfo] = []
                    var seen = Set<String>()
                    for (info, tracks) in userLists {
                        guard !Self.builtinIds.contains(info.id), seen.insert(info.id).inserted else { continue }
                        let dedup = Self.deduplicate(tracks)
                        newInfos.append(info)
                        tracksCache[info.id] = dedup
                        userTracksSnap[info.id] = dedup
                    }
                    removed = oldIds.subtracting(seen)
                    for rmId in removed {
                        tracksCache.removeValue(forKey: rmId)
                    }
                    userPlaylistsCache = newInfos
                    infosSnap = newInfos
                }
                return (defSnap, lvSnap, infosSnap, userTracksSnap, removed)
            }

            try? storage.performTransaction { tx in
                if let defSnap = snapshot.defaultSnap {
                    try tx.replacePlaylistTracks(listId: Self.listIdDefault, tracks: defSnap)
                }
                if let lvSnap = snapshot.loveSnap {
                    try tx.replacePlaylistTracks(listId: Self.listIdLove, tracks: lvSnap)
                }
                if let infosSnap = snapshot.infosSnap {
                    try tx.setItem(Self.keyUserList, value: Self.serializeUserListJSON(infosSnap))
                    for info in infosSnap {
                        try tx.replacePlaylistTracks(listId: info.id, tracks: snapshot.userTracksSnap[info.id] ?? [])
                    }
                    for rmId in snapshot.removedIds where !Self.builtinIds.contains(rmId) {
                        try tx.deletePlaylistTracks(listId: rmId)
                    }
                }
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

    private static func deduplicate(_ tracks: [MusicTrack]) -> [MusicTrack] {
        var seen = Set<String>()
        return tracks.filter { seen.insert($0.id).inserted }
    }
}
