import Foundation

public struct StatTrackEntry: Equatable, Identifiable, Sendable {
    public let id: String
    public let name: String
    public let singer: String
    public let source: String
    public let img: String?
    public let playCount: Int
    public let totalSeconds: Int64
    public let lastPlayedAt: Int64
    public let trackJSON: String?

    public init(
        id: String,
        name: String,
        singer: String,
        source: String,
        img: String?,
        playCount: Int,
        totalSeconds: Int64,
        lastPlayedAt: Int64,
        trackJSON: String? = nil
    ) {
        self.id = id
        self.name = name
        self.singer = singer
        self.source = source
        self.img = img
        self.playCount = playCount
        self.totalSeconds = totalSeconds
        self.lastPlayedAt = lastPlayedAt
        self.trackJSON = trackJSON
    }

    public func toMusicTrack() -> MusicTrack? {
        if let trackJSON, !trackJSON.isEmpty, let track = MusicTrack.fromStorageJSONString(trackJSON) {
            return track
        }
        guard !id.isEmpty, !source.isEmpty else { return nil }
        let prefix = "\(source)_"
        let songId = id.hasPrefix(prefix) ? String(id.dropFirst(prefix.count)) : id
        return MusicTrack(id: id, source: source, songId: songId, name: name, singer: singer, albumName: "", img: img)
    }
}

public struct RecentPlayEntry: Equatable, Identifiable, Sendable {
    public let id: String
    public let name: String
    public let singer: String
    public let source: String
    public let img: String?
    public let playedAt: Int64

    public init(id: String, name: String, singer: String, source: String, img: String?, playedAt: Int64) {
        self.id = id
        self.name = name
        self.singer = singer
        self.source = source
        self.img = img
        self.playedAt = playedAt
    }
}

public struct ArtistStat: Equatable, Identifiable, Sendable {
    public var id: String { singer }
    public let singer: String
    public let playCount: Int
    public let totalSeconds: Int64
}

public struct TrendPoint: Equatable, Identifiable, Sendable {
    public var id: String { dateKey }
    public let dateKey: String
    public let label: String
    public let seconds: Int64

    public init(dateKey: String, label: String, seconds: Int64) {
        self.dateKey = dateKey
        self.label = label
        self.seconds = seconds
    }
}

public struct ListeningStatsSnapshot: Equatable, Sendable {
    public var totalSeconds: Int64
    public var totalPlays: Int
    public var todaySeconds: Int64
    public var weekSeconds: Int64
    public var streakDays: Int
    public var dailySeconds: [String: Int64]
    public var hourlySeconds: [Int64]
    public var topArtists: [ArtistStat]
    public var topTracks: [StatTrackEntry]
    public var recentHistory: [RecentPlayEntry]

    /// 4 listening periods aligned with Android `ListeningStatsSheet`:
    /// 0: Morning (05–11), 1: Afternoon (12–17), 2: Evening (18–22), 3: Night (23, 00–04).
    public var periodSeconds: [Int64] {
        var buckets: [Int64] = [0, 0, 0, 0]
        for hour in 0..<min(24, hourlySeconds.count) {
            let val = max(0, hourlySeconds[hour])
            switch hour {
            case 5...11: buckets[0] += val
            case 12...17: buckets[1] += val
            case 18...22: buckets[2] += val
            default: buckets[3] += val
            }
        }
        return buckets
    }

    public init(
        totalSeconds: Int64 = 0,
        totalPlays: Int = 0,
        todaySeconds: Int64 = 0,
        weekSeconds: Int64 = 0,
        streakDays: Int = 0,
        dailySeconds: [String: Int64] = [:],
        hourlySeconds: [Int64] = Array(repeating: 0, count: 24),
        topArtists: [ArtistStat] = [],
        topTracks: [StatTrackEntry] = [],
        recentHistory: [RecentPlayEntry] = []
    ) {
        self.totalSeconds = totalSeconds
        self.totalPlays = totalPlays
        self.todaySeconds = todaySeconds
        self.weekSeconds = weekSeconds
        self.streakDays = streakDays
        self.dailySeconds = dailySeconds
        self.hourlySeconds = hourlySeconds
        self.topArtists = topArtists
        self.topTracks = topTracks
        self.recentHistory = recentHistory
    }
}

public struct RawStatsData: Equatable, Sendable {
    public var totalSeconds: Int64
    public var totalPlays: Int
    public var dailySeconds: [String: Int64]
    public var hourlySeconds: [Int64]
    public var tracks: [String: StatTrackEntry]
    public var recentHistory: [RecentPlayEntry]

    public init(
        totalSeconds: Int64 = 0,
        totalPlays: Int = 0,
        dailySeconds: [String: Int64] = [:],
        hourlySeconds: [Int64] = Array(repeating: 0, count: 24),
        tracks: [String: StatTrackEntry] = [:],
        recentHistory: [RecentPlayEntry] = []
    ) {
        self.totalSeconds = totalSeconds
        self.totalPlays = totalPlays
        self.dailySeconds = dailySeconds
        self.hourlySeconds = hourlySeconds.count == 24 ? hourlySeconds : Array(repeating: 0, count: 24)
        self.tracks = tracks
        self.recentHistory = recentHistory
    }
}

/// Qualifies a listening session only after accumulated playback exceeds 15 seconds (mirrors Android `ListeningStatsSessionTracker`).
public final class ListeningStatsSessionTracker: @unchecked Sendable {
    public static let minValidPlayMs: Int64 = 15_000

    public struct TickResult: Equatable, Sendable {
        public let justQualified: Bool
        public let secondsToRecord: Int64
    }

    private let lock = NSLock()
    private let minValidPlayMs: Int64
    private var activeTrackId: String?
    private var accumulatedPlayMs: Int64 = 0
    private var qualified = false
    private var pendingSubSecondMs: Int64 = 0

    public init(minValidPlayMs: Int64 = ListeningStatsSessionTracker.minValidPlayMs) {
        self.minValidPlayMs = minValidPlayMs
    }

    private func resetSessionLocked(trackId: String?) {
        activeTrackId = trackId
        accumulatedPlayMs = 0
        qualified = false
        pendingSubSecondMs = 0
    }

    public func onTrackSessionStarted(trackId: String, preserveIfSameTrack: Bool = false) {
        lock.withLock {
            if preserveIfSameTrack && activeTrackId == trackId { return }
            resetSessionLocked(trackId: trackId)
        }
    }

    public func reset() {
        lock.withLock {
            resetSessionLocked(trackId: nil)
        }
    }

    public func onPlaybackTick(trackId: String, elapsedMs: Int64) -> TickResult {
        guard elapsedMs > 0 else { return TickResult(justQualified: false, secondsToRecord: 0) }
        return lock.withLock {
            if activeTrackId != trackId {
                resetSessionLocked(trackId: trackId)
            }
            if !qualified {
                accumulatedPlayMs += elapsedMs
                if accumulatedPlayMs > minValidPlayMs {
                    qualified = true
                    let wholeSec = accumulatedPlayMs / 1000
                    pendingSubSecondMs = accumulatedPlayMs % 1000
                    return TickResult(justQualified: true, secondsToRecord: wholeSec)
                }
                return TickResult(justQualified: false, secondsToRecord: 0)
            }
            pendingSubSecondMs += elapsedMs
            if pendingSubSecondMs >= 1000 {
                let wholeSec = pendingSubSecondMs / 1000
                pendingSubSecondMs %= 1000
                return TickResult(justQualified: false, secondsToRecord: wholeSec)
            }
            return TickResult(justQualified: false, secondsToRecord: 0)
        }
    }
}

/// On-device listening stats repository compatible with `@xmusic_listening_stats_v1` & `@xmusic_listening_stats_local_v1`
/// and Go `sync-server` per-device shard aggregation.
public final class ListeningStatsRepository: @unchecked Sendable {
    public static let keyStats = "@xmusic_listening_stats_v1"
    public static let keyLocalStatsShard = "@xmusic_listening_stats_local_v1"
    public static let sourceStats = "xmusic_stats"
    public static let sourceListIdTop20 = "stats_top_20"
    public static let sourceListIdTop50Legacy = "stats_top_50"
    public static let sourceListIdArtistPrefix = "stats_artist_"
    private static let maxTrackEntries = 500
    private static let maxRecentHistory = 120
    private static let maxDailyKeys = 365
    private static let maxTopArtists = 16
    private static let maxTopTracks = 20
    private static let artistSplitChars = CharacterSet(charactersIn: "、/&,，;；")

    public var onStatsChanged: (@Sendable (ListeningStatsSnapshot) -> Void)?
    public var onLocalStatsMutated: (@Sendable () -> Void)?

    private let storage: XmusicStorageEngine
    private let writeQueue = DispatchQueue(label: "com.startips.xmusic.stats.write")
    private let lock = NSLock()
    private var displayRaw = RawStatsData()
    private var localShardRaw = RawStatsData()

    public init(storage: XmusicStorageEngine) {
        self.storage = storage
        reloadFromStorage(resetLocalShard: false)
    }

    public func flushSync() {
        writeQueue.sync {}
    }

    public func reloadFromStorage(resetLocalShard: Bool = false) {
        let snap: ListeningStatsSnapshot = writeQueue.sync {
            let display = Self.parseStatsJSON(try? storage.getItem(Self.keyStats))
            let shardStr = try? storage.getItem(Self.keyLocalStatsShard)
            let shard: RawStatsData
            if resetLocalShard {
                shard = display
                try? storage.setItem(Self.keyLocalStatsShard, value: Self.serializeStatsJSON(shard))
            } else if let shardStr, !shardStr.isEmpty {
                shard = Self.parseStatsJSON(shardStr)
            } else {
                // Legacy bootstrap: seed local shard from display stats once if missing
                shard = display
                if display.totalPlays > 0 || display.totalSeconds > 0 {
                    try? storage.setItem(Self.keyLocalStatsShard, value: Self.serializeStatsJSON(shard))
                }
            }
            return lock.withLock {
                displayRaw = display
                localShardRaw = shard
                return Self.buildSnapshot(from: displayRaw)
            }
        }
        onStatsChanged?(snap)
    }

    public func snapshot() -> ListeningStatsSnapshot {
        lock.withLock { Self.buildSnapshot(from: displayRaw) }
    }

    public func recordQualifiedPlay(track: MusicTrack, incrementPlayCount: Bool, deltaSeconds: Int64, now: Date = Date()) {
        guard incrementPlayCount || deltaSeconds > 0 else { return }
        let dateKey = Self.formatISODate(now)
        let hour = Calendar.current.component(.hour, from: now)
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        let trackJSON = try? track.toStorageJSONString()

        let snap: ListeningStatsSnapshot = writeQueue.sync {
            let (displaySerialized, shardSerialized, built): (String, String, ListeningStatsSnapshot) = lock.withLock {
                Self.applyEvent(
                    to: &displayRaw,
                    track: track,
                    trackJSON: trackJSON,
                    incrementPlayCount: incrementPlayCount,
                    deltaSeconds: deltaSeconds,
                    dateKey: dateKey,
                    hour: hour,
                    nowMs: nowMs
                )
                Self.applyEvent(
                    to: &localShardRaw,
                    track: track,
                    trackJSON: trackJSON,
                    incrementPlayCount: incrementPlayCount,
                    deltaSeconds: deltaSeconds,
                    dateKey: dateKey,
                    hour: hour,
                    nowMs: nowMs
                )
                return (
                    Self.serializeStatsJSON(displayRaw),
                    Self.serializeStatsJSON(localShardRaw),
                    Self.buildSnapshot(from: displayRaw)
                )
            }
            try? storage.performTransaction { tx in
                try tx.setItem(Self.keyStats, value: displaySerialized)
                try tx.setItem(Self.keyLocalStatsShard, value: shardSerialized)
            }
            return built
        }
        onStatsChanged?(snap)
        onLocalStatsMutated?()
    }

    public func resolveTracksForStatsPlaylist(sourceListId: String) -> [MusicTrack] {
        guard Self.isValidStatsSourceListId(sourceListId) else { return [] }
        let artistFilter = Self.parseArtistFilter(from: sourceListId)
        let entries = lock.withLock { Array(displayRaw.tracks.values) }
        return Self.filterTopTracksForArtist(entries, artistFilter: artistFilter, limit: Self.maxTopTracks)
            .compactMap { $0.toMusicTrack() }
    }

    public func topTracksForArtist(_ artist: String?, limit: Int = 20) -> [StatTrackEntry] {
        let entries = lock.withLock { Array(displayRaw.tracks.values) }
        return Self.filterTopTracksForArtist(entries, artistFilter: artist, limit: limit)
    }

    public func resolveRecentTrack(_ entry: RecentPlayEntry) -> MusicTrack? {
        if let stored = lock.withLock({ displayRaw.tracks[entry.id] }),
           let track = stored.toMusicTrack() {
            return track
        }
        guard !entry.id.isEmpty, !entry.source.isEmpty else { return nil }
        let prefix = "\(entry.source)_"
        let songId = entry.id.hasPrefix(prefix) ? String(entry.id.dropFirst(prefix.count)) : entry.id
        return MusicTrack(
            id: entry.id,
            source: entry.source,
            songId: songId,
            name: entry.name,
            singer: entry.singer,
            albumName: "",
            img: entry.img
        )
    }

    public static func buildTrendPoints(
        dailySeconds: [String: Int64],
        days: Int,
        today: Date = Date()
    ) -> [TrendPoint] {
        let count = max(1, days)
        let cal = Calendar.current
        var points: [TrendPoint] = []
        points.reserveCapacity(count)
        for offset in stride(from: count - 1, through: 0, by: -1) {
            guard let date = cal.date(byAdding: .day, value: -offset, to: today) else { continue }
            let key = formatISODate(date)
            let label = String(key.suffix(5)) // MM-dd
            points.append(TrendPoint(dateKey: key, label: label, seconds: max(0, dailySeconds[key] ?? 0)))
        }
        return points
    }

    public static func isValidStatsSourceListId(_ sourceListId: String?) -> Bool {
        let sid = sourceListId?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if sid == sourceListIdTop20 || sid == sourceListIdTop50Legacy { return true }
        guard sid.hasPrefix(sourceListIdArtistPrefix) else { return false }
        let artist = String(sid.dropFirst(sourceListIdArtistPrefix.count)).trimmingCharacters(in: .whitespacesAndNewlines)
        return !artist.isEmpty
    }

    public static func parseArtistFilter(from sourceListId: String?) -> String? {
        let sid = sourceListId?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if sid == sourceListIdTop20 || sid == sourceListIdTop50Legacy { return nil }
        guard sid.hasPrefix(sourceListIdArtistPrefix) else { return nil }
        let artist = String(sid.dropFirst(sourceListIdArtistPrefix.count)).trimmingCharacters(in: .whitespacesAndNewlines)
        return artist.isEmpty ? nil : artist
    }

    public static func filterTopTracksForArtist(
        _ entries: [StatTrackEntry],
        artistFilter: String?,
        limit: Int = 20
    ) -> [StatTrackEntry] {
        guard limit > 0 else { return [] }
        let sortedCompare: (StatTrackEntry, StatTrackEntry) -> Bool = { a, b in
            if a.playCount != b.playCount { return a.playCount > b.playCount }
            if a.totalSeconds != b.totalSeconds { return a.totalSeconds > b.totalSeconds }
            return a.lastPlayedAt > b.lastPlayedAt
        }
        guard let artistFilter else {
            return Array(entries.sorted(by: sortedCompare).prefix(limit))
        }
        let trimmedFilter = artistFilter.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedFilter.isEmpty else {
            return Array(entries.sorted(by: sortedCompare).prefix(limit))
        }
        let targetKey = extractPrimarySinger(trimmedFilter).lowercased()
        guard !targetKey.isEmpty else { return [] }
        return Array(
            entries.filter { entry in
                let tokens = entry.singer
                    .components(separatedBy: artistSplitChars)
                    .map { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }
                    .filter { !$0.isEmpty }
                return tokens.contains(targetKey)
            }
            .sorted(by: sortedCompare)
            .prefix(limit)
        )
    }

    public func exportLocalShardObject() -> [String: Any] {
        let shard = lock.withLock { localShardRaw }
        return Self.toJSONObject(shard)
    }

    /// Resets this Mac's local sync shard (e.g. after server-side listening_stats rollback
    /// advances `statsEpoch`) so pre-rollback plays are not double-counted onto `__baseline__`.
    public func resetLocalShard() {
        writeQueue.sync {
            let empty = RawStatsData()
            lock.withLock {
                localShardRaw = empty
            }
            try? storage.setItem(Self.keyLocalStatsShard, value: Self.serializeStatsJSON(empty))
        }
    }

    public func applySyncedAggregatedStats(_ remoteObj: [String: Any]) {
        guard let data = try? JSONSerialization.data(withJSONObject: remoteObj),
              let raw = String(data: data, encoding: .utf8) else {
            return
        }
        let parsed = Self.parseStatsJSON(raw)
        let snap: ListeningStatsSnapshot = writeQueue.sync {
            let built: ListeningStatsSnapshot = lock.withLock {
                displayRaw = parsed
                return Self.buildSnapshot(from: displayRaw)
            }
            try? storage.setItem(Self.keyStats, value: Self.serializeStatsJSON(parsed))
            return built
        }
        onStatsChanged?(snap)
    }

    private static func applyEvent(
        to target: inout RawStatsData,
        track: MusicTrack,
        trackJSON: String?,
        incrementPlayCount: Bool,
        deltaSeconds: Int64,
        dateKey: String,
        hour: Int,
        nowMs: Int64
    ) {
        if incrementPlayCount {
            target.totalPlays += 1
        }
        if deltaSeconds > 0 {
            target.totalSeconds += deltaSeconds
            target.dailySeconds[dateKey, default: 0] += deltaSeconds
            if (0..<24).contains(hour) {
                target.hourlySeconds[hour] += deltaSeconds
            }
        }
        let prev = target.tracks[track.id]
        target.tracks[track.id] = StatTrackEntry(
            id: track.id,
            name: track.name,
            singer: track.singer,
            source: track.source,
            img: track.img ?? prev?.img,
            playCount: (prev?.playCount ?? 0) + (incrementPlayCount ? 1 : 0),
            totalSeconds: (prev?.totalSeconds ?? 0) + max(0, deltaSeconds),
            lastPlayedAt: nowMs,
            trackJSON: trackJSON ?? prev?.trackJSON
        )
        if incrementPlayCount {
            target.recentHistory.removeAll { $0.id == track.id }
            target.recentHistory.insert(
                RecentPlayEntry(
                    id: track.id,
                    name: track.name,
                    singer: track.singer,
                    source: track.source,
                    img: track.img,
                    playedAt: nowMs
                ),
                at: 0
            )
            if target.recentHistory.count > maxRecentHistory {
                target.recentHistory.removeLast(target.recentHistory.count - maxRecentHistory)
            }
        }
        trimIfNeeded(&target)
    }

    private static func trimIfNeeded(_ data: inout RawStatsData) {
        if data.dailySeconds.count > maxDailyKeys {
            let sortedKeys = data.dailySeconds.keys.sorted()
            for key in sortedKeys.prefix(data.dailySeconds.count - maxDailyKeys) {
                data.dailySeconds.removeValue(forKey: key)
            }
        }
        if data.tracks.count > maxTrackEntries {
            let keep = Set(
                data.tracks.values
                    .sorted { ($0.playCount, $0.totalSeconds, $0.lastPlayedAt) > ($1.playCount, $1.totalSeconds, $1.lastPlayedAt) }
                    .prefix(maxTrackEntries)
                    .map(\.id)
            )
            data.tracks = data.tracks.filter { keep.contains($0.key) }
        }
    }

    public static func buildSnapshot(from raw: RawStatsData, today: Date = Date()) -> ListeningStatsSnapshot {
        let cal = Calendar.current
        let todayKey = formatISODate(today)
        let todaySec = raw.dailySeconds[todayKey] ?? 0
        var weekSec: Int64 = 0
        for offset in 0..<7 {
            if let d = cal.date(byAdding: .day, value: -offset, to: today) {
                weekSec += raw.dailySeconds[formatISODate(d)] ?? 0
            }
        }
        var streak = 0
        var cursor = today
        if (raw.dailySeconds[todayKey] ?? 0) <= 0, let yest = cal.date(byAdding: .day, value: -1, to: today) {
            cursor = yest
        }
        while (raw.dailySeconds[formatISODate(cursor)] ?? 0) > 0 {
            streak += 1
            guard let prev = cal.date(byAdding: .day, value: -1, to: cursor) else { break }
            cursor = prev
        }

        var artistAgg: [String: (name: String, plays: Int, sec: Int64)] = [:]
        for t in raw.tracks.values {
            let primary = extractPrimarySinger(t.singer)
            guard !primary.isEmpty else { continue }
            let key = primary.lowercased()
            let cur = artistAgg[key] ?? (primary, 0, 0)
            artistAgg[key] = (cur.name, cur.plays + t.playCount, cur.sec + t.totalSeconds)
        }
        let topArtists = artistAgg.values
            .map { ArtistStat(singer: $0.name, playCount: $0.plays, totalSeconds: $0.sec) }
            .sorted { ($0.playCount, $0.totalSeconds) > ($1.playCount, $1.totalSeconds) }
            .prefix(maxTopArtists)

        let topTracks = raw.tracks.values
            .sorted { ($0.playCount, $0.totalSeconds, $0.lastPlayedAt) > ($1.playCount, $1.totalSeconds, $1.lastPlayedAt) }
            .prefix(maxTopTracks)

        return ListeningStatsSnapshot(
            totalSeconds: raw.totalSeconds,
            totalPlays: raw.totalPlays,
            todaySeconds: todaySec,
            weekSeconds: weekSec,
            streakDays: streak,
            dailySeconds: raw.dailySeconds,
            hourlySeconds: raw.hourlySeconds,
            topArtists: Array(topArtists),
            topTracks: Array(topTracks),
            recentHistory: raw.recentHistory
        )
    }

    public static func extractPrimarySinger(_ singer: String) -> String {
        let trimmed = singer.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        let first = trimmed.components(separatedBy: artistSplitChars).first?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return first.isEmpty ? trimmed : first
    }

    public static func parseStatsJSON(_ raw: String?) -> RawStatsData {
        guard let raw, !raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              let data = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return RawStatsData()
        }
        var daily: [String: Int64] = [:]
        if let dObj = obj["dailySeconds"] as? [String: Any] {
            for (k, v) in dObj {
                let sec = (v as? NSNumber)?.int64Value ?? 0
                if sec > 0 { daily[k] = sec }
            }
        }
        var hourly = Array(repeating: Int64(0), count: 24)
        if let hArr = obj["hourlySeconds"] as? [Any] {
            for i in 0..<min(24, hArr.count) {
                hourly[i] = max(0, (hArr[i] as? NSNumber)?.int64Value ?? 0)
            }
        }
        var tracks: [String: StatTrackEntry] = [:]
        if let tObj = obj["tracks"] as? [String: Any] {
            for (id, rawItem) in tObj {
                guard let item = rawItem as? [String: Any] else { continue }
                let musicInfoObj = item["musicInfo"] as? [String: Any]
                let musicInfoStr: String? = musicInfoObj.flatMap {
                    (try? JSONSerialization.data(withJSONObject: $0)).map { String(decoding: $0, as: UTF8.self) }
                }
                let img = (item["img"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                    ?? ((musicInfoObj?["meta"] as? [String: Any])?["picUrl"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                tracks[id] = StatTrackEntry(
                    id: id,
                    name: (item["name"] as? String) ?? (musicInfoObj?["name"] as? String) ?? "",
                    singer: (item["singer"] as? String) ?? (musicInfoObj?["singer"] as? String) ?? "",
                    source: (item["source"] as? String) ?? (musicInfoObj?["source"] as? String) ?? "",
                    img: img,
                    playCount: max(0, (item["playCount"] as? NSNumber)?.intValue ?? 0),
                    totalSeconds: max(0, (item["totalSeconds"] as? NSNumber)?.int64Value ?? 0),
                    lastPlayedAt: (item["lastPlayedAt"] as? NSNumber)?.int64Value ?? 0,
                    trackJSON: musicInfoStr
                )
            }
        }
        var recent: [RecentPlayEntry] = []
        if let rArr = obj["recentHistory"] as? [[String: Any]] {
            for item in rArr {
                guard let id = (item["id"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !id.isEmpty else {
                    continue
                }
                recent.append(
                    RecentPlayEntry(
                        id: id,
                        name: (item["name"] as? String) ?? "",
                        singer: (item["singer"] as? String) ?? "",
                        source: (item["source"] as? String) ?? "",
                        img: (item["img"] as? String).flatMap { $0.isEmpty ? nil : $0 },
                        playedAt: (item["playedAt"] as? NSNumber)?.int64Value ?? 0
                    )
                )
            }
        }
        return RawStatsData(
            totalSeconds: max(0, (obj["totalSeconds"] as? NSNumber)?.int64Value ?? 0),
            totalPlays: max(0, (obj["totalPlays"] as? NSNumber)?.intValue ?? 0),
            dailySeconds: daily,
            hourlySeconds: hourly,
            tracks: tracks,
            recentHistory: recent
        )
    }

    public static func toJSONObject(_ data: RawStatsData) -> [String: Any] {
        var tracksObj: [String: Any] = [:]
        for (id, entry) in data.tracks {
            var item: [String: Any] = [
                "id": entry.id,
                "name": entry.name,
                "singer": entry.singer,
                "source": entry.source,
                "playCount": entry.playCount,
                "totalSeconds": entry.totalSeconds,
                "lastPlayedAt": entry.lastPlayedAt,
            ]
            if let img = entry.img, !img.isEmpty { item["img"] = img }
            if let tj = entry.trackJSON,
               let td = tj.data(using: .utf8),
               let tDict = try? JSONSerialization.jsonObject(with: td) as? [String: Any] {
                item["musicInfo"] = tDict
            }
            tracksObj[id] = item
        }
        let recentArr: [[String: Any]] = data.recentHistory.map { r in
            var item: [String: Any] = [
                "id": r.id,
                "name": r.name,
                "singer": r.singer,
                "source": r.source,
                "playedAt": r.playedAt,
            ]
            if let img = r.img, !img.isEmpty { item["img"] = img }
            return item
        }
        return [
            "totalSeconds": data.totalSeconds,
            "totalPlays": data.totalPlays,
            "dailySeconds": data.dailySeconds,
            "hourlySeconds": data.hourlySeconds,
            "tracks": tracksObj,
            "recentHistory": recentArr,
        ]
    }

    public static func serializeStatsJSON(_ data: RawStatsData) -> String {
        let obj = toJSONObject(data)
        guard let bytes = try? JSONSerialization.data(withJSONObject: obj, options: [.sortedKeys]) else {
            return "{}"
        }
        return String(decoding: bytes, as: UTF8.self)
    }

    private static func formatISODate(_ date: Date) -> String {
        let comps = Calendar.current.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", comps.year ?? 1970, comps.month ?? 1, comps.day ?? 1)
    }
}
