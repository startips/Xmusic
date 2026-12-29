import Foundation

public struct BrowseCacheEntry<Value: Sendable>: Sendable {
    public let value: Value
    public let cachedAtMs: Int64

    public init(value: Value, cachedAtMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) {
        self.value = value
        self.cachedAtMs = cachedAtMs
    }

    public func isFresh(ttlSec: TimeInterval, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Bool {
        let ageMs = nowMs - cachedAtMs
        return ageMs >= 0 && ageMs <= Int64(ttlSec * 1000.0)
    }
}

public struct CachedSongListSearch: Equatable, Sendable {
    public let list: [SongListItem]
    public let hasMore: Bool

    public init(list: [SongListItem], hasMore: Bool) {
        self.list = list
        self.hasMore = hasMore
    }
}

public struct BrowseCacheLookup<Value: Sendable>: Sendable {
    public let data: Value
    public let isStale: Bool

    public init(data: Value, isStale: Bool) {
        self.data = data
        self.isStale = isStale
    }
}

/// Two-tier (in-memory + SQLite KV disk) browse cache mirroring Android `BrowseCacheRepository`:
/// - Zero-frame synchronous memory peeks for instant tab/source switching
/// - SQLite KV disk persistence (`@browse_cache__*`) for instant startup across relaunches
/// - 30-minute list TTL + Stale-While-Revalidate (SWR) semantics
/// - Bounded in-memory search result cache (10-minute TTL)
/// - Per-source last selected leaderboard / songlist state restoration.
public final class BrowseCacheRepository: @unchecked Sendable {
    public static let keyPrefix = "@browse_cache__"
    public static let diskIndexKey = "@browse_cache__index_v1"
    public static let searchHistoryKey = "@search_history_v1"
    public static let listTTLSec: TimeInterval = 30.0 * 60.0
    public static let searchTTLSec: TimeInterval = 10.0 * 60.0
    public static let defaultMaxDiskEntries = 80
    public static let diskMaxAgeSec: TimeInterval = 7.0 * 24.0 * 3600.0
    private static let maxMemEntries = 60
    private static let maxSearchEntries = 30
    private static let maxSearchHistoryEntries = 20

    private let storage: XmusicStorageEngine?
    private let maxDiskEntries: Int
    private let lock = NSLock()

    private var songListsMem: [String: BrowseCacheEntry<SongListPageResult>] = [:]
    private var songListTagsMem: [String: BrowseCacheEntry<SongListTagsResult>] = [:]
    private var songListDetailMem: [String: BrowseCacheEntry<SongListDetailResult>] = [:]
    private var leaderboardDetailMem: [String: BrowseCacheEntry<LeaderboardDetailResult>] = [:]
    private var hotSearchMem: [String: BrowseCacheEntry<[String]>] = [:]
    private var commentsMem: [String: BrowseCacheEntry<CommentPageResult>] = [:]
    private var searchMem: [String: BrowseCacheEntry<[MusicTrack]>] = [:]
    private var searchSongListsMem: [String: BrowseCacheEntry<CachedSongListSearch>] = [:]
    private var lastLeaderboardIdBySource: [String: String] = [:]
    private var lastSongListTagBySource: [String: String] = [:]
    private var diskIndex: [String: Int64]?

    public init(storage: XmusicStorageEngine? = nil, maxDiskEntries: Int = defaultMaxDiskEntries) {
        self.storage = storage
        self.maxDiskEntries = max(1, maxDiskEntries)
    }

    // MARK: - Per-source UI Selection Memory

    public func lastLeaderboardId(forSource source: String) -> String? {
        lock.withLock { lastLeaderboardIdBySource[source] }
    }

    public func setLastLeaderboardId(_ boardId: String, forSource source: String) {
        lock.withLock { lastLeaderboardIdBySource[source] = boardId }
    }

    public func lastSongListTag(forSource source: String) -> String {
        lock.withLock { lastSongListTagBySource[source] ?? "" }
    }

    public func setLastSongListTag(_ tagId: String, forSource source: String) {
        lock.withLock { lastSongListTagBySource[source] = tagId }
    }

    // MARK: - Persistent Search History

    public func loadSearchHistory() -> [String] {
        guard let raw = try? storage?.getItem(Self.searchHistoryKey),
              let data = raw.data(using: .utf8),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [String] else {
            return []
        }
        var seen = Set<String>()
        var out: [String] = []
        for item in arr {
            let trimmed = item.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { continue }
            let key = trimmed.lowercased()
            if seen.insert(key).inserted {
                out.append(trimmed)
                if out.count >= Self.maxSearchHistoryEntries { break }
            }
        }
        return out
    }

    @discardableResult
    public func recordSearchHistory(_ keyword: String) -> [String] {
        let trimmed = keyword.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return loadSearchHistory() }
        var list = loadSearchHistory().filter { $0.caseInsensitiveCompare(trimmed) != .orderedSame }
        list.insert(trimmed, at: 0)
        if list.count > Self.maxSearchHistoryEntries {
            list = Array(list.prefix(Self.maxSearchHistoryEntries))
        }
        if let data = try? JSONSerialization.data(withJSONObject: list) {
            try? storage?.setItem(Self.searchHistoryKey, value: String(decoding: data, as: UTF8.self))
        }
        return list
    }

    public func clearSearchHistory() {
        try? storage?.removeItem(Self.searchHistoryKey)
    }

    // MARK: - Synchronous Memory Peekers (0ms Tab Switch Restoration)

    public func peekSongLists(source: String, sortId: String = "hot", tagId: String = "", page: Int = 1) -> BrowseCacheLookup<SongListPageResult>? {
        let key = Self.songListMemKey(source: source, sortId: sortId, tagId: tagId, page: page)
        return lock.withLock {
            guard let entry = songListsMem[key] else { return nil }
            return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.listTTLSec))
        }
    }

    public func peekSongListDetail(source: String, playlistId: String) -> BrowseCacheLookup<SongListDetailResult>? {
        let key = Self.detailMemKey(source: source, id: playlistId)
        return lock.withLock {
            guard let entry = songListDetailMem[key] else { return nil }
            return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.listTTLSec))
        }
    }

    public func peekLeaderboardDetail(source: String, bangId: String) -> BrowseCacheLookup<LeaderboardDetailResult>? {
        let key = Self.detailMemKey(source: source, id: bangId)
        return lock.withLock {
            guard let entry = leaderboardDetailMem[key] else { return nil }
            return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.listTTLSec))
        }
    }

    public func peekSearch(sourceFilter: String, keyword: String) -> BrowseCacheLookup<[MusicTrack]>? {
        let key = Self.searchMemKey(sourceFilter: sourceFilter, keyword: keyword)
        return lock.withLock {
            guard let entry = searchMem[key] else { return nil }
            return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.searchTTLSec))
        }
    }

    public func peekSearchSongLists(sourceFilter: String, keyword: String) -> BrowseCacheLookup<CachedSongListSearch>? {
        let key = Self.searchMemKey(sourceFilter: sourceFilter, keyword: keyword)
        return lock.withLock {
            guard let entry = searchSongListsMem[key] else { return nil }
            return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.searchTTLSec))
        }
    }

    public func peekHotSearch(source: String) -> BrowseCacheLookup<[String]>? {
        return lock.withLock {
            guard let entry = hotSearchMem[source] else { return nil }
            return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.listTTLSec))
        }
    }

    public func peekSongListTags(source: String) -> BrowseCacheLookup<SongListTagsResult>? {
        return lock.withLock {
            guard let entry = songListTagsMem[source] else { return nil }
            return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.listTTLSec))
        }
    }

    public func peekComments(source: String, trackId: String, tab: String, page: Int = 1) -> BrowseCacheLookup<CommentPageResult>? {
        let key = Self.commentsMemKey(source: source, trackId: trackId, tab: tab, page: page)
        return lock.withLock {
            guard let entry = commentsMem[key] else { return nil }
            return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.listTTLSec))
        }
    }

    // MARK: - Disk-Fallback Readers (Run off Main Thread)

    public func loadSongListsFromDisk(source: String, sortId: String = "hot", tagId: String = "", page: Int = 1) -> BrowseCacheLookup<SongListPageResult>? {
        if let mem = peekSongLists(source: source, sortId: sortId, tagId: tagId, page: page) {
            return mem
        }
        guard let raw = try? storage?.getItem(Self.songListDiskKey(source: source, sortId: sortId, tagId: tagId, page: page)),
              let entry = Self.parseSongListPage(raw) else {
            return nil
        }
        let mKey = Self.songListMemKey(source: source, sortId: sortId, tagId: tagId, page: page)
        lock.withLock { Self.putBounded(&songListsMem, key: mKey, value: entry, maxCount: Self.maxMemEntries) }
        return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.listTTLSec))
    }

    public func loadSongListDetailFromDisk(source: String, playlistId: String) -> BrowseCacheLookup<SongListDetailResult>? {
        if let mem = peekSongListDetail(source: source, playlistId: playlistId) {
            return mem
        }
        guard let raw = try? storage?.getItem(Self.songListDetailDiskKey(source: source, playlistId: playlistId)),
              let entry = Self.parseSongListDetail(raw) else {
            return nil
        }
        let mKey = Self.detailMemKey(source: source, id: playlistId)
        lock.withLock { Self.putBounded(&songListDetailMem, key: mKey, value: entry, maxCount: Self.maxMemEntries) }
        return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.listTTLSec))
    }

    public func loadLeaderboardDetailFromDisk(source: String, bangId: String) -> BrowseCacheLookup<LeaderboardDetailResult>? {
        if let mem = peekLeaderboardDetail(source: source, bangId: bangId) {
            return mem
        }
        guard let raw = try? storage?.getItem(Self.leaderboardDetailDiskKey(source: source, bangId: bangId)),
              let entry = Self.parseLeaderboardDetail(raw) else {
            return nil
        }
        let mKey = Self.detailMemKey(source: source, id: bangId)
        lock.withLock { Self.putBounded(&leaderboardDetailMem, key: mKey, value: entry, maxCount: Self.maxMemEntries) }
        return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.listTTLSec))
    }

    public func loadHotSearchFromDisk(source: String) -> BrowseCacheLookup<[String]>? {
        if let mem = peekHotSearch(source: source) {
            return mem
        }
        guard let raw = try? storage?.getItem(Self.hotSearchDiskKey(source: source)),
              let entry = Self.parseHotSearch(raw) else {
            return nil
        }
        lock.withLock { Self.putBounded(&hotSearchMem, key: source, value: entry, maxCount: Self.maxMemEntries) }
        return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.listTTLSec))
    }

    public func loadSongListTagsFromDisk(source: String) -> BrowseCacheLookup<SongListTagsResult>? {
        if let mem = peekSongListTags(source: source) {
            return mem
        }
        guard let raw = try? storage?.getItem(Self.songListTagsDiskKey(source: source)),
              let entry = Self.parseSongListTags(raw) else {
            return nil
        }
        lock.withLock { Self.putBounded(&songListTagsMem, key: source, value: entry, maxCount: Self.maxMemEntries) }
        return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.listTTLSec))
    }

    public func loadCommentsFromDisk(source: String, trackId: String, tab: String, page: Int = 1) -> BrowseCacheLookup<CommentPageResult>? {
        if let mem = peekComments(source: source, trackId: trackId, tab: tab, page: page) {
            return mem
        }
        guard let raw = try? storage?.getItem(Self.commentsDiskKey(source: source, trackId: trackId, tab: tab, page: page)),
              let entry = Self.parseCommentPage(raw) else {
            return nil
        }
        let mKey = Self.commentsMemKey(source: source, trackId: trackId, tab: tab, page: page)
        lock.withLock { Self.putBounded(&commentsMem, key: mKey, value: entry, maxCount: Self.maxMemEntries) }
        return BrowseCacheLookup(data: entry.value, isStale: !entry.isFresh(ttlSec: Self.listTTLSec))
    }

    // MARK: - Write-Through Memory + Disk Persistence

    public func saveSongLists(_ result: SongListPageResult, sortId: String = "hot", tagId: String = "") {
        guard !result.list.isEmpty else { return }
        let entry = BrowseCacheEntry(value: result)
        let mKey = Self.songListMemKey(source: result.source, sortId: sortId, tagId: tagId, page: result.page)
        lock.withLock { Self.putBounded(&songListsMem, key: mKey, value: entry, maxCount: Self.maxMemEntries) }
        if let storage, let json = Self.serializeSongListPage(entry) {
            let diskKey = Self.songListDiskKey(source: result.source, sortId: sortId, tagId: tagId, page: result.page)
            writeDiskEntry(storage: storage, key: diskKey, json: json, cachedAtMs: entry.cachedAtMs)
        }
    }

    public func saveSongListDetail(_ result: SongListDetailResult, playlistId: String) {
        guard !result.list.isEmpty else { return }
        let entry = BrowseCacheEntry(value: result)
        let mKey = Self.detailMemKey(source: result.source, id: playlistId)
        lock.withLock { Self.putBounded(&songListDetailMem, key: mKey, value: entry, maxCount: Self.maxMemEntries) }
        if let storage, let json = Self.serializeSongListDetail(entry) {
            let diskKey = Self.songListDetailDiskKey(source: result.source, playlistId: playlistId)
            writeDiskEntry(storage: storage, key: diskKey, json: json, cachedAtMs: entry.cachedAtMs)
        }
    }

    public func saveLeaderboardDetail(_ result: LeaderboardDetailResult, bangId: String) {
        guard !result.list.isEmpty else { return }
        let entry = BrowseCacheEntry(value: result)
        let mKey = Self.detailMemKey(source: result.source, id: bangId)
        lock.withLock { Self.putBounded(&leaderboardDetailMem, key: mKey, value: entry, maxCount: Self.maxMemEntries) }
        if let storage, let json = Self.serializeLeaderboardDetail(entry) {
            let diskKey = Self.leaderboardDetailDiskKey(source: result.source, bangId: bangId)
            writeDiskEntry(storage: storage, key: diskKey, json: json, cachedAtMs: entry.cachedAtMs)
        }
    }

    public func saveSearch(sourceFilter: String, keyword: String, tracks: [MusicTrack]) {
        guard !tracks.isEmpty else { return }
        let entry = BrowseCacheEntry(value: tracks)
        let mKey = Self.searchMemKey(sourceFilter: sourceFilter, keyword: keyword)
        lock.withLock { Self.putBounded(&searchMem, key: mKey, value: entry, maxCount: Self.maxSearchEntries) }
    }

    public func saveSearchSongLists(sourceFilter: String, keyword: String, list: [SongListItem], hasMore: Bool) {
        guard !list.isEmpty else { return }
        let entry = BrowseCacheEntry(value: CachedSongListSearch(list: list, hasMore: hasMore))
        let mKey = Self.searchMemKey(sourceFilter: sourceFilter, keyword: keyword)
        lock.withLock { Self.putBounded(&searchSongListsMem, key: mKey, value: entry, maxCount: Self.maxSearchEntries) }
    }

    public func saveHotSearch(source: String, words: [String]) {
        guard !words.isEmpty else { return }
        let entry = BrowseCacheEntry(value: words)
        lock.withLock { Self.putBounded(&hotSearchMem, key: source, value: entry, maxCount: Self.maxMemEntries) }
        if let storage, let json = Self.serializeHotSearch(entry) {
            let diskKey = Self.hotSearchDiskKey(source: source)
            writeDiskEntry(storage: storage, key: diskKey, json: json, cachedAtMs: entry.cachedAtMs)
        }
    }

    public func saveSongListTags(source: String, result: SongListTagsResult) {
        guard !result.hotTags.isEmpty || !result.tags.isEmpty else { return }
        let entry = BrowseCacheEntry(value: result)
        lock.withLock { Self.putBounded(&songListTagsMem, key: source, value: entry, maxCount: Self.maxMemEntries) }
        if let storage, let json = Self.serializeSongListTags(entry) {
            let diskKey = Self.songListTagsDiskKey(source: source)
            writeDiskEntry(storage: storage, key: diskKey, json: json, cachedAtMs: entry.cachedAtMs)
        }
    }

    public func saveComments(_ result: CommentPageResult, trackId: String, tab: String) {
        guard !result.comments.isEmpty else { return }
        let entry = BrowseCacheEntry(value: result)
        let mKey = Self.commentsMemKey(source: result.source, trackId: trackId, tab: tab, page: result.page)
        lock.withLock { Self.putBounded(&commentsMem, key: mKey, value: entry, maxCount: Self.maxMemEntries) }
        if let storage, let json = Self.serializeCommentPage(entry) {
            let diskKey = Self.commentsDiskKey(source: result.source, trackId: trackId, tab: tab, page: result.page)
            writeDiskEntry(storage: storage, key: diskKey, json: json, cachedAtMs: entry.cachedAtMs)
        }
    }

    /// Clears all in-memory and SQLite disk browse cache entries.
    public func clearAll() {
        lock.withLock {
            songListsMem.removeAll()
            songListTagsMem.removeAll()
            songListDetailMem.removeAll()
            leaderboardDetailMem.removeAll()
            hotSearchMem.removeAll()
            commentsMem.removeAll()
            searchMem.removeAll()
            searchSongListsMem.removeAll()
            diskIndex = nil
        }
        try? storage?.removeItems(withPrefix: Self.keyPrefix)
    }

    private func writeDiskEntry(storage: XmusicStorageEngine, key: String, json: String, cachedAtMs: Int64) {
        try? storage.setItem(key, value: json)
        let eviction: (toDelete: [String], serializedIndex: String?) = lock.withLock {
            var index = loadDiskIndexLocked(storage: storage)
            index[key] = cachedAtMs
            let cutoffMs = cachedAtMs - Int64(Self.diskMaxAgeSec * 1000.0)
            var removed: [String] = []
            for (k, ts) in index where k != key && ts > 0 && ts < cutoffMs {
                removed.append(k)
            }
            for k in removed { index.removeValue(forKey: k) }
            if index.count > maxDiskEntries {
                let overflow = index
                    .filter { $0.key != key }
                    .sorted { $0.value < $1.value }
                    .prefix(index.count - maxDiskEntries)
                    .map(\.key)
                for k in overflow {
                    index.removeValue(forKey: k)
                    removed.append(k)
                }
            }
            diskIndex = index
            let serialized = (try? JSONSerialization.data(withJSONObject: index, options: []))
                .map { String(decoding: $0, as: UTF8.self) }
            return (removed, serialized)
        }
        for staleKey in eviction.toDelete {
            try? storage.removeItem(staleKey)
        }
        if let serialized = eviction.serializedIndex {
            try? storage.setItem(Self.diskIndexKey, value: serialized)
        }
    }

    private func loadDiskIndexLocked(storage: XmusicStorageEngine) -> [String: Int64] {
        if let existing = diskIndex {
            return existing
        }
        var loaded: [String: Int64] = [:]
        if let raw = try? storage.getItem(Self.diskIndexKey),
           let data = raw.data(using: .utf8),
           let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            for (k, v) in obj where k != Self.diskIndexKey {
                if let n = v as? NSNumber {
                    loaded[k] = n.int64Value
                }
            }
        }
        // Reconcile any pre-index legacy disk cache keys so eviction bounds them too.
        if let allKeys = try? storage.listKeys(withPrefix: Self.keyPrefix) {
            for k in allKeys where k != Self.diskIndexKey && loaded[k] == nil {
                loaded[k] = 0
            }
        }
        diskIndex = loaded
        return loaded
    }

    // MARK: - Key Helpers

    private static func songListMemKey(source: String, sortId: String, tagId: String, page: Int) -> String {
        "\(source)|\(sortId)|\(tagId)|\(page)"
    }

    private static func detailMemKey(source: String, id: String) -> String {
        "\(source)|\(id)"
    }

    private static func searchMemKey(sourceFilter: String, keyword: String) -> String {
        "\(sourceFilter)|\(keyword.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())"
    }

    private static func songListDiskKey(source: String, sortId: String, tagId: String, page: Int) -> String {
        let hash = SdkCryptoUtils.md5Hex("\(source)|\(sortId)|\(tagId)|\(page)")
        return "\(keyPrefix)songlist_\(source)_\(hash)"
    }

    private static func songListDetailDiskKey(source: String, playlistId: String) -> String {
        let hash = SdkCryptoUtils.md5Hex("\(source)|\(playlistId)")
        return "\(keyPrefix)songlist_detail_\(source)_\(hash)"
    }

    private static func leaderboardDetailDiskKey(source: String, bangId: String) -> String {
        let hash = SdkCryptoUtils.md5Hex("\(source)|\(bangId)")
        return "\(keyPrefix)board_detail_\(source)_\(hash)"
    }

    private static func hotSearchDiskKey(source: String) -> String {
        "\(keyPrefix)hot_search_\(source)"
    }

    private static func songListTagsDiskKey(source: String) -> String {
        "\(keyPrefix)songlist_tags_\(source)"
    }

    private static func commentsMemKey(source: String, trackId: String, tab: String, page: Int) -> String {
        "\(source)|\(trackId)|\(tab)|\(page)"
    }

    private static func commentsDiskKey(source: String, trackId: String, tab: String, page: Int) -> String {
        let hash = SdkCryptoUtils.md5Hex("\(source)|\(trackId)|\(tab)|\(page)")
        return "\(keyPrefix)comments_\(source)_\(hash)"
    }

    private static func putBounded<T>(_ map: inout [String: BrowseCacheEntry<T>], key: String, value: BrowseCacheEntry<T>, maxCount: Int) {
        if map.count >= maxCount, map[key] == nil {
            if let oldest = map.min(by: { $0.value.cachedAtMs < $1.value.cachedAtMs })?.key {
                map.removeValue(forKey: oldest)
            }
        }
        map[key] = value
    }

    // MARK: - JSON Codecs

    static func serializeSongListPage(_ entry: BrowseCacheEntry<SongListPageResult>) -> String? {
        let items: [[String: Any]] = entry.value.list.map { item in
            [
                "id": item.id,
                "name": item.name,
                "author": item.author,
                "img": item.img ?? NSNull(),
                "playCount": item.playCount ?? NSNull(),
                "time": item.time,
                "total": item.total,
                "desc": item.desc ?? NSNull(),
                "source": item.source,
            ]
        }
        let root: [String: Any] = [
            "ts": entry.cachedAtMs,
            "source": entry.value.source,
            "total": entry.value.total,
            "page": entry.value.page,
            "limit": entry.value.limit,
            "items": items,
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: root) else { return nil }
        return String(decoding: data, as: UTF8.self)
    }

    static func parseSongListPage(_ raw: String?) -> BrowseCacheEntry<SongListPageResult>? {
        guard let raw, let data = raw.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let itemsArr = root["items"] as? [[String: Any]] else {
            return nil
        }
        let ts = (root["ts"] as? NSNumber)?.int64Value ?? 0
        let source = (root["source"] as? String) ?? ""
        var list: [SongListItem] = []
        list.reserveCapacity(itemsArr.count)
        for obj in itemsArr {
            guard let id = obj["id"] as? String, !id.isEmpty else { continue }
            list.append(SongListItem(
                id: id,
                name: (obj["name"] as? String) ?? "",
                author: (obj["author"] as? String) ?? "",
                img: (obj["img"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                playCount: (obj["playCount"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                time: (obj["time"] as? String) ?? "",
                total: (obj["total"] as? NSNumber)?.intValue ?? 0,
                desc: (obj["desc"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                source: (obj["source"] as? String) ?? source
            ))
        }
        guard !list.isEmpty else { return nil }
        let pageRes = SongListPageResult(
            list: list,
            total: (root["total"] as? NSNumber)?.intValue ?? list.count,
            page: (root["page"] as? NSNumber)?.intValue ?? 1,
            limit: (root["limit"] as? NSNumber)?.intValue ?? list.count,
            source: source
        )
        return BrowseCacheEntry(value: pageRes, cachedAtMs: ts)
    }

    static func serializeSongListDetail(_ entry: BrowseCacheEntry<SongListDetailResult>) -> String? {
        let info = entry.value.info
        let infoObj: [String: Any] = [
            "name": info.name,
            "img": info.img ?? NSNull(),
            "desc": info.desc ?? NSNull(),
            "author": info.author,
            "playCount": info.playCount ?? NSNull(),
        ]
        let root: [String: Any] = [
            "ts": entry.cachedAtMs,
            "source": entry.value.source,
            "page": entry.value.page,
            "limit": entry.value.limit,
            "total": entry.value.total,
            "info": infoObj,
            "list": entry.value.list.map { $0.toStorageDictionary() },
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: root) else { return nil }
        return String(decoding: data, as: UTF8.self)
    }

    static func parseSongListDetail(_ raw: String?) -> BrowseCacheEntry<SongListDetailResult>? {
        guard let raw, let data = raw.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let listArr = root["list"] as? [[String: Any]] else {
            return nil
        }
        let ts = (root["ts"] as? NSNumber)?.int64Value ?? 0
        let tracks = listArr.compactMap { MusicTrack.fromStorageDictionary($0) }
        guard !tracks.isEmpty else { return nil }
        let infoObj = root["info"] as? [String: Any]
        let info = SongListDetailInfo(
            name: (infoObj?["name"] as? String) ?? "",
            img: (infoObj?["img"] as? String).flatMap { $0.isEmpty ? nil : $0 },
            desc: (infoObj?["desc"] as? String).flatMap { $0.isEmpty ? nil : $0 },
            author: (infoObj?["author"] as? String) ?? "",
            playCount: (infoObj?["playCount"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        )
        let detail = SongListDetailResult(
            list: tracks,
            page: (root["page"] as? NSNumber)?.intValue ?? 1,
            limit: (root["limit"] as? NSNumber)?.intValue ?? tracks.count,
            total: (root["total"] as? NSNumber)?.intValue ?? tracks.count,
            source: (root["source"] as? String) ?? "",
            info: info
        )
        return BrowseCacheEntry(value: detail, cachedAtMs: ts)
    }

    static func serializeLeaderboardDetail(_ entry: BrowseCacheEntry<LeaderboardDetailResult>) -> String? {
        let root: [String: Any] = [
            "ts": entry.cachedAtMs,
            "source": entry.value.source,
            "page": entry.value.page,
            "limit": entry.value.limit,
            "total": entry.value.total,
            "list": entry.value.list.map { $0.toStorageDictionary() },
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: root) else { return nil }
        return String(decoding: data, as: UTF8.self)
    }

    static func parseLeaderboardDetail(_ raw: String?) -> BrowseCacheEntry<LeaderboardDetailResult>? {
        guard let raw, let data = raw.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let listArr = root["list"] as? [[String: Any]] else {
            return nil
        }
        let ts = (root["ts"] as? NSNumber)?.int64Value ?? 0
        let tracks = listArr.compactMap { MusicTrack.fromStorageDictionary($0) }
        guard !tracks.isEmpty else { return nil }
        let detail = LeaderboardDetailResult(
            source: (root["source"] as? String) ?? "",
            list: tracks,
            total: (root["total"] as? NSNumber)?.intValue ?? tracks.count,
            page: (root["page"] as? NSNumber)?.intValue ?? 1,
            limit: (root["limit"] as? NSNumber)?.intValue ?? tracks.count
        )
        return BrowseCacheEntry(value: detail, cachedAtMs: ts)
    }

    static func serializeHotSearch(_ entry: BrowseCacheEntry<[String]>) -> String? {
        let root: [String: Any] = [
            "ts": entry.cachedAtMs,
            "words": entry.value,
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: root) else { return nil }
        return String(decoding: data, as: UTF8.self)
    }

    static func parseHotSearch(_ raw: String?) -> BrowseCacheEntry<[String]>? {
        guard let raw, let data = raw.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let words = root["words"] as? [String],
              !words.isEmpty else {
            return nil
        }
        let ts = (root["ts"] as? NSNumber)?.int64Value ?? 0
        return BrowseCacheEntry(value: words, cachedAtMs: ts)
    }

    static func serializeSongListTags(_ entry: BrowseCacheEntry<SongListTagsResult>) -> String? {
        func encodeTag(_ tag: SongListTag) -> [String: Any] {
            [
                "id": tag.id,
                "name": tag.name,
                "parentId": tag.parentId,
                "parentName": tag.parentName,
                "source": tag.source,
            ]
        }
        let groups: [[String: Any]] = entry.value.tags.map { g in
            [
                "name": g.name,
                "source": g.source,
                "list": g.list.map(encodeTag),
            ]
        }
        let root: [String: Any] = [
            "ts": entry.cachedAtMs,
            "source": entry.value.source,
            "hotTags": entry.value.hotTags.map(encodeTag),
            "tags": groups,
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: root) else { return nil }
        return String(decoding: data, as: UTF8.self)
    }

    static func parseSongListTags(_ raw: String?) -> BrowseCacheEntry<SongListTagsResult>? {
        guard let raw, let data = raw.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return nil
        }
        let ts = (root["ts"] as? NSNumber)?.int64Value ?? 0
        let source = (root["source"] as? String) ?? ""
        func decodeTag(_ obj: [String: Any]) -> SongListTag? {
            guard let id = obj["id"] as? String, !id.isEmpty,
                  let name = obj["name"] as? String, !name.isEmpty else { return nil }
            return SongListTag(
                id: id,
                name: name,
                parentId: (obj["parentId"] as? String) ?? "",
                parentName: (obj["parentName"] as? String) ?? "",
                source: (obj["source"] as? String) ?? source
            )
        }
        let hotTags = ((root["hotTags"] as? [[String: Any]]) ?? []).compactMap(decodeTag)
        let groups: [SongListTagGroup] = ((root["tags"] as? [[String: Any]]) ?? []).compactMap { gObj in
            guard let name = gObj["name"] as? String else { return nil }
            let list = ((gObj["list"] as? [[String: Any]]) ?? []).compactMap(decodeTag)
            guard !list.isEmpty else { return nil }
            return SongListTagGroup(name: name, list: list, source: (gObj["source"] as? String) ?? source)
        }
        guard !hotTags.isEmpty || !groups.isEmpty else { return nil }
        return BrowseCacheEntry(
            value: SongListTagsResult(tags: groups, hotTags: hotTags, source: source),
            cachedAtMs: ts
        )
    }

    static func serializeCommentPage(_ entry: BrowseCacheEntry<CommentPageResult>) -> String? {
        func encodeItem(_ item: CommentItem) -> [String: Any] {
            [
                "id": item.id,
                "text": item.text,
                "timeMs": item.timeMs,
                "timeStr": item.timeStr,
                "location": item.location ?? NSNull(),
                "userName": item.userName,
                "avatar": item.avatar ?? NSNull(),
                "likedCount": item.likedCount ?? NSNull(),
                "reply": item.reply.map(encodeItem),
            ]
        }
        let root: [String: Any] = [
            "ts": entry.cachedAtMs,
            "source": entry.value.source,
            "total": entry.value.total,
            "page": entry.value.page,
            "limit": entry.value.limit,
            "maxPage": entry.value.maxPage,
            "comments": entry.value.comments.map(encodeItem),
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: root) else { return nil }
        return String(decoding: data, as: UTF8.self)
    }

    static func parseCommentPage(_ raw: String?) -> BrowseCacheEntry<CommentPageResult>? {
        guard let raw, let data = raw.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let arr = root["comments"] as? [[String: Any]] else {
            return nil
        }
        let ts = (root["ts"] as? NSNumber)?.int64Value ?? 0
        func decodeItem(_ obj: [String: Any]) -> CommentItem? {
            guard let id = obj["id"] as? String, !id.isEmpty,
                  let text = obj["text"] as? String else { return nil }
            let replies = ((obj["reply"] as? [[String: Any]]) ?? []).compactMap(decodeItem)
            return CommentItem(
                id: id,
                text: text,
                timeMs: (obj["timeMs"] as? NSNumber)?.int64Value ?? 0,
                timeStr: (obj["timeStr"] as? String) ?? "",
                location: (obj["location"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                userName: (obj["userName"] as? String) ?? "",
                avatar: (obj["avatar"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                likedCount: (obj["likedCount"] as? NSNumber)?.intValue,
                reply: replies
            )
        }
        let comments = arr.compactMap(decodeItem)
        guard !comments.isEmpty else { return nil }
        let res = CommentPageResult(
            source: (root["source"] as? String) ?? "",
            comments: comments,
            total: (root["total"] as? NSNumber)?.intValue ?? comments.count,
            page: (root["page"] as? NSNumber)?.intValue ?? 1,
            limit: (root["limit"] as? NSNumber)?.intValue ?? comments.count,
            maxPage: (root["maxPage"] as? NSNumber)?.intValue ?? 1
        )
        return BrowseCacheEntry(value: res, cachedAtMs: ts)
    }
}
