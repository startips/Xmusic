import Foundation

public enum RadioReasonType: String, Codable, Equatable, Sendable {
    case similarTrack = "SIMILAR_TRACK"
    case playlistCooccurrence = "PLAYLIST_COOCCURRENCE"
    case favoriteArtist = "FAVORITE_ARTIST"
    case nostalgicFavorite = "NOSTALGIC_FAVORITE"
    case styleExplore = "STYLE_EXPLORE"
}

public struct RadioTrackReason: Equatable, Sendable {
    public let type: RadioReasonType
    public let detail: String

    public init(type: RadioReasonType, detail: String = "") {
        self.type = type
        self.detail = detail
    }
}

public struct DislikedRadioTrack: Codable, Equatable, Identifiable, Sendable {
    public var id: String { trackId.isEmpty ? titleKey : trackId }
    public let trackId: String
    public let titleKey: String
    public let name: String
    public let singer: String
    public let dislikedAtMs: Int64
}

public struct ArtistAffinity: Equatable, Identifiable, Sendable {
    public var id: String { normalizedKey }
    public let displayName: String
    public let normalizedKey: String
    public let score: Double
}

public struct RadioGenreSpec: Identifiable, Equatable, Sendable {
    public let id: String
    public let searchKeywords: [String]
    public let wyTagName: String
    public let wyBangIds: [String]
    public let txBangIds: [String]
    public let matchKeywords: [String]
}

/// Exact parity with Android `RadioGenreCatalog`.
public enum RadioGenreCatalog {
    public static let all: [RadioGenreSpec] = [
        RadioGenreSpec(id: "mandopop", searchKeywords: ["华语流行", "华语精选"], wyTagName: "华语", wyBangIds: ["3778678", "19723756", "3779629"], txBangIds: ["26", "4", "5"], matchKeywords: ["华语", "国语", "流行", "周杰伦", "陈奕迅", "林俊杰", "邓紫棋", "薛之谦", "毛不易"]),
        RadioGenreSpec(id: "cantopop", searchKeywords: ["粤语经典", "港乐"], wyTagName: "粤语", wyBangIds: ["3778678", "2884035"], txBangIds: ["59", "26"], matchKeywords: ["粤语", "港乐", "香港", "张国荣", "张学友", "王菲", "beyond", "陈慧娴", "林子祥"]),
        RadioGenreSpec(id: "western", searchKeywords: ["欧美流行", "欧美精选"], wyTagName: "欧美", wyBangIds: ["2809513713", "60198", "180106"], txBangIds: ["3"], matchKeywords: ["欧美", "英文", "english", "pop", "billboard", "taylor", "coldplay", "ed sheeran", "adele"]),
        RadioGenreSpec(id: "folk", searchKeywords: ["华语民谣", "民谣吉他"], wyTagName: "民谣", wyBangIds: ["5059661515", "2884035"], txBangIds: ["52", "5"], matchKeywords: ["民谣", "吉他", "赵雷", "房东的猫", "陈粒", "好妹妹", "宋冬野", "郭顶", "焦迈奇"]),
        RadioGenreSpec(id: "rock", searchKeywords: ["华语摇滚", "独立摇滚"], wyTagName: "摇滚", wyBangIds: ["5059633707", "2884035"], txBangIds: ["52", "26"], matchKeywords: ["摇滚", "乐队", "rock", "独立", "草东", "万能青年旅店", "告五人", "五月天", "落日飞车"]),
        RadioGenreSpec(id: "rap", searchKeywords: ["中文说唱", "R&B"], wyTagName: "说唱", wyBangIds: ["991319590", "3779629"], txBangIds: ["58", "26"], matchKeywords: ["说唱", "rap", "hiphop", "r&b", "嘻哈", "陶喆", "方大同", "热狗", "法老", "马思唯"]),
        RadioGenreSpec(id: "acg", searchKeywords: ["ACG动漫", "日系二次元"], wyTagName: "ACG", wyBangIds: ["71385702", "3001835560", "3001795926"], txBangIds: ["72", "73"], matchKeywords: ["acg", "动漫", "二次元", "番剧", "vocaloid", "游戏", "yoasobi", "米津玄师", "泽野弘之", "初音"]),
        RadioGenreSpec(id: "jkpop", searchKeywords: ["日语流行", "韩语流行"], wyTagName: "日语", wyBangIds: ["5059644681", "745956260", "60131"], txBangIds: ["17", "16"], matchKeywords: ["日语", "日系", "j-pop", "韩语", "k-pop", "kpop", "iu", "藤井风", "宇多田光", "aimyon"]),
        RadioGenreSpec(id: "guofeng", searchKeywords: ["古风国风", "国风新韵"], wyTagName: "古风", wyBangIds: ["5059642708", "2884035"], txBangIds: ["65"], matchKeywords: ["古风", "国风", "戏腔", "中国风", "许嵩", "银临", "河图", "周深", "双笙"]),
        RadioGenreSpec(id: "light", searchKeywords: ["轻音乐助眠", "安静纯音乐"], wyTagName: "轻音乐", wyBangIds: ["71384707", "5059661515"], txBangIds: ["29", "52"], matchKeywords: ["轻音乐", "纯音乐", "钢琴", "治愈", "助眠", "深夜", "爵士", "jazz", "lo-fi", "lofi", "久石让", "坂本龙一"]),
    ]

    public static func find(_ id: String) -> RadioGenreSpec? {
        all.first { $0.id == id }
    }
}

public struct DislikeRule: Equatable, Sendable {
    public let namePart: String?
    public let singerPart: String?

    public func matches(name: String, singer: String) -> Bool {
        let normName = name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let normSinger = singer.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let nameOk = namePart == nil || normName == namePart
        let singerOk = singerPart == nil || normSinger.contains(singerPart!)
        return nameOk && singerOk
    }
}

public struct TasteProfileSummary: Equatable, Sendable {
    public var topArtists: [ArtistAffinity]
    public var preferredGenres: [String]
    public var seedGenreIds: [String]
    public var dislikedTracks: [DislikedRadioTrack]
    public var needsColdStart: Bool
    public var totalSignals: Int

    public init(
        topArtists: [ArtistAffinity] = [],
        preferredGenres: [String] = [],
        seedGenreIds: [String] = [],
        dislikedTracks: [DislikedRadioTrack] = [],
        needsColdStart: Bool = false,
        totalSignals: Int = 0
    ) {
        self.topArtists = topArtists
        self.preferredGenres = preferredGenres
        self.seedGenreIds = seedGenreIds
        self.dislikedTracks = dislikedTracks
        self.needsColdStart = needsColdStart
        self.totalSignals = totalSignals
    }
}

public struct RadioCandidate: Identifiable, Equatable, Sendable {
    public var id: String { track.id }
    public let track: MusicTrack
    public let reason: RadioTrackReason
    public let score: Double
}

/// On-device Taste Profile Store compatible with `@xmusic_private_radio_profile_v1` & `@dislike_list`.
public final class TasteProfileStore: @unchecked Sendable {
    public static let keyRadioProfile = "@xmusic_private_radio_profile_v1"
    private static let earlySkipCooldownMs: Int64 = 24 * 3_600_000
    private static let maxDislikedTracks = 300
    private static let maxArtistFeedback = 200
    private static let maxRecentSkips = 80

    private struct ArtistFeedback: Codable {
        var displayName: String
        var delta: Double
        var updatedAtMs: Int64

        init(displayName: String, delta: Double, updatedAtMs: Int64) {
            self.displayName = displayName
            self.delta = delta
            self.updatedAtMs = updatedAtMs
        }

        private enum CodingKeys: String, CodingKey {
            case displayName, delta, updatedAtMs
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            displayName = try c.decodeIfPresent(String.self, forKey: .displayName) ?? ""
            delta = try c.decodeIfPresent(Double.self, forKey: .delta) ?? 0.0
            updatedAtMs = try c.decodeIfPresent(Int64.self, forKey: .updatedAtMs) ?? 0
        }
    }

    private struct SkipRecord: Codable {
        var titleKey: String
        var skippedAtMs: Int64

        init(titleKey: String, skippedAtMs: Int64) {
            self.titleKey = titleKey
            self.skippedAtMs = skippedAtMs
        }

        private enum CodingKeys: String, CodingKey {
            case titleKey, skippedAtMs
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            titleKey = try c.decodeIfPresent(String.self, forKey: .titleKey) ?? ""
            skippedAtMs = try c.decodeIfPresent(Int64.self, forKey: .skippedAtMs) ?? 0
        }
    }

    private struct PersistedProfile: Codable {
        var seedGenreIds: [String] = []
        var dislikedTracks: [DislikedRadioTrack] = []
        var artistFeedback: [String: ArtistFeedback] = [:]
        var recentSkips: [SkipRecord] = []

        init() {}

        private enum CodingKeys: String, CodingKey {
            case seedGenreIds, dislikedTracks, artistFeedback, recentSkips
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            seedGenreIds = try c.decodeIfPresent([String].self, forKey: .seedGenreIds) ?? []
            dislikedTracks = try c.decodeIfPresent([DislikedRadioTrack].self, forKey: .dislikedTracks) ?? []
            artistFeedback = try c.decodeIfPresent([String: ArtistFeedback].self, forKey: .artistFeedback) ?? [:]
            recentSkips = try c.decodeIfPresent([SkipRecord].self, forKey: .recentSkips) ?? []
        }
    }

    private static func pruneArtistFeedback(_ map: inout [String: ArtistFeedback]) {
        guard map.count > maxArtistFeedback else { return }
        let sortedKeys = map.sorted { $0.value.updatedAtMs < $1.value.updatedAtMs }.map(\.key)
        let excess = map.count - maxArtistFeedback
        for i in 0..<excess {
            map.removeValue(forKey: sortedKeys[i])
        }
    }

    private let storage: XmusicStorageEngine
    private let playlists: PlaylistRepository
    private let stats: ListeningStatsRepository
    private let writeQueue = DispatchQueue(label: "com.startips.xmusic.taste.write")
    private let lock = NSLock()
    private var profile = PersistedProfile()

    public init(storage: XmusicStorageEngine, playlists: PlaylistRepository, stats: ListeningStatsRepository) {
        self.storage = storage
        self.playlists = playlists
        self.stats = stats
        reloadFromStorage()
    }

    public func flushSync() {
        writeQueue.sync {}
    }

    public func reloadFromStorage() {
        writeQueue.sync {
            if let raw = try? storage.getItem(Self.keyRadioProfile),
               let data = raw.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(PersistedProfile.self, from: data) {
                lock.withLock { profile = decoded }
            }
        }
    }

    public func setSeedGenres(_ genreIds: [String]) {
        let valid = Array(Set(genreIds.filter { RadioGenreCatalog.find($0) != nil })).sorted().prefix(4)
        writeQueue.sync {
            let snapshot: PersistedProfile = lock.withLock {
                profile.seedGenreIds = Array(valid)
                return profile
            }
            persist(snapshot)
        }
    }

    public func recordPositiveSignal(_ track: MusicTrack, strong: Bool) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let artist = ListeningStatsRepository.extractPrimarySinger(track.singer)
        let key = artist.lowercased()
        guard !key.isEmpty else { return }
        let boost = strong ? 2.2 : 0.75
        writeQueue.sync {
            let snapshot: PersistedProfile = lock.withLock {
                let prev = profile.artistFeedback[key]?.delta ?? 0.0
                let next = min(max(prev + boost, -12.0), 12.0)
                profile.artistFeedback[key] = ArtistFeedback(displayName: artist, delta: next, updatedAtMs: nowMs)
                Self.pruneArtistFeedback(&profile.artistFeedback)
                return profile
            }
            persist(snapshot)
        }
    }

    public func recordSkip(_ track: MusicTrack) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let titleKey = Self.trackTitleKey(track)
        let artist = ListeningStatsRepository.extractPrimarySinger(track.singer)
        let key = artist.lowercased()
        writeQueue.sync {
            let snapshot: PersistedProfile = lock.withLock {
                profile.recentSkips.removeAll { $0.titleKey == titleKey }
                profile.recentSkips.insert(SkipRecord(titleKey: titleKey, skippedAtMs: nowMs), at: 0)
                if profile.recentSkips.count > Self.maxRecentSkips {
                    profile.recentSkips.removeLast(profile.recentSkips.count - Self.maxRecentSkips)
                }
                if !key.isEmpty {
                    let prev = profile.artistFeedback[key]?.delta ?? 0.0
                    let next = min(max(prev - 0.65, -12.0), 12.0)
                    profile.artistFeedback[key] = ArtistFeedback(displayName: artist, delta: next, updatedAtMs: nowMs)
                    Self.pruneArtistFeedback(&profile.artistFeedback)
                }
                return profile
            }
            persist(snapshot)
        }
    }

    public func recordDislike(_ track: MusicTrack) {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let titleKey = Self.trackTitleKey(track)
        let artist = ListeningStatsRepository.extractPrimarySinger(track.singer)
        let key = artist.lowercased()
        let entry = DislikedRadioTrack(
            trackId: track.id,
            titleKey: titleKey,
            name: track.name,
            singer: track.singer,
            dislikedAtMs: nowMs
        )
        writeQueue.sync {
            let snapshot: PersistedProfile = lock.withLock {
                profile.dislikedTracks.removeAll { $0.trackId == track.id || $0.titleKey == titleKey }
                profile.dislikedTracks.insert(entry, at: 0)
                if profile.dislikedTracks.count > Self.maxDislikedTracks {
                    profile.dislikedTracks.removeLast(profile.dislikedTracks.count - Self.maxDislikedTracks)
                }
                if !key.isEmpty {
                    let prev = profile.artistFeedback[key]?.delta ?? 0.0
                    let next = min(max(prev - 2.8, -12.0), 12.0)
                    profile.artistFeedback[key] = ArtistFeedback(displayName: artist, delta: next, updatedAtMs: nowMs)
                    Self.pruneArtistFeedback(&profile.artistFeedback)
                }
                return profile
            }
            persist(snapshot)
        }
    }

    public func loadDislikeRules() -> [DislikeRule] {
        Self.parseDislikeRules(try? storage.getItem(BackupCodec.keyDislike))
    }

    public func isBlocked(
        _ track: MusicTrack,
        rules preloadedRules: [DislikeRule]? = nil,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> Bool {
        let rules = preloadedRules ?? loadDislikeRules()
        for r in rules where r.matches(name: track.name, singer: track.singer) {
            return true
        }
        let titleKey = Self.trackTitleKey(track)
        return lock.withLock {
            if profile.dislikedTracks.contains(where: { $0.trackId == track.id || $0.titleKey == titleKey }) {
                return true
            }
            if profile.recentSkips.contains(where: { $0.titleKey == titleKey && (nowMs - $0.skippedAtMs) < Self.earlySkipCooldownMs }) {
                return true
            }
            return false
        }
    }

    public func buildSummary() -> TasteProfileSummary {
        let love = playlists.tracks(for: PlaylistRepository.listIdLove)
        let statSnap = stats.snapshot()
        let persisted = lock.withLock { profile }

        var artistScores: [String: (name: String, score: Double)] = [:]
        func addArtist(_ rawSinger: String, weight: Double) {
            let name = ListeningStatsRepository.extractPrimarySinger(rawSinger)
            let key = name.lowercased()
            guard !key.isEmpty else { return }
            let cur = artistScores[key] ?? (name, 0.0)
            artistScores[key] = (cur.name, cur.score + weight)
        }

        for t in love { addArtist(t.singer, weight: 3.0) }
        for a in statSnap.topArtists { addArtist(a.singer, weight: log(Double(a.playCount) + 1.0) * 2.5) }
        for (key, fb) in persisted.artistFeedback {
            let cur = artistScores[key] ?? (fb.displayName, 0.0)
            artistScores[key] = (cur.name, cur.score + fb.delta)
        }

        let topArtists = artistScores
            .filter { $0.value.score > 0.2 }
            .map { ArtistAffinity(displayName: $0.value.name, normalizedKey: $0.key, score: $0.value.score) }
            .sorted { $0.score > $1.score }
            .prefix(12)

        // Infer preferred genres from library/stats keywords + explicit seeds
        var genreScores: [String: Double] = [:]
        for gid in persisted.seedGenreIds { genreScores[gid, default: 0] += 5.0 }
        let sampleTexts = love.prefix(40).map { "\($0.name) \($0.singer) \($0.albumName)".lowercased() }
            + statSnap.topTracks.prefix(20).map { "\($0.name) \($0.singer)".lowercased() }
        for g in RadioGenreCatalog.all {
            for txt in sampleTexts {
                if g.matchKeywords.contains(where: { txt.contains($0.lowercased()) }) {
                    genreScores[g.id, default: 0] += 1.0
                }
            }
        }
        let preferredGenres = genreScores
            .sorted { $0.value > $1.value }
            .map(\.key)

        let totalSignals = love.count + statSnap.totalPlays + persisted.seedGenreIds.count
        return TasteProfileSummary(
            topArtists: Array(topArtists),
            preferredGenres: preferredGenres.isEmpty ? ["mandopop", "western"] : preferredGenres,
            seedGenreIds: persisted.seedGenreIds,
            dislikedTracks: persisted.dislikedTracks,
            needsColdStart: totalSignals < 3,
            totalSignals: totalSignals
        )
    }

    public static func parseDislikeRules(_ raw: String?) -> [DislikeRule] {
        guard let raw, !raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return [] }
        var rules: [DislikeRule] = []
        for rawLine in raw.components(separatedBy: CharacterSet.newlines) {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !line.isEmpty, !line.hasPrefix("#") else { continue }
            if let atIdx = line.firstIndex(of: "@") {
                let n = line[..<atIdx].trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                let s = line[line.index(after: atIdx)...].trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                if !n.isEmpty || !s.isEmpty {
                    rules.append(DislikeRule(namePart: n.isEmpty ? nil : n, singerPart: s.isEmpty ? nil : s))
                }
            } else {
                rules.append(DislikeRule(namePart: line.lowercased(), singerPart: nil))
            }
        }
        return rules
    }

    public static func trackTitleKey(_ track: MusicTrack) -> String {
        let artist = ListeningStatsRepository.extractPrimarySinger(track.singer).lowercased()
        let title = track.name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return "\(title)|\(artist)"
    }

    private func persist(_ snapshot: PersistedProfile) {
        if let data = try? JSONEncoder().encode(snapshot) {
            try? storage.setItem(Self.keyRadioProfile, value: String(decoding: data, as: UTF8.self))
        }
    }
}

/// Multi-channel Private Radio queue generator combining user library, favorite artists, and genre charts.
public actor PrivateRadioEngine {
    private let tasteStore: TasteProfileStore
    private let playlists: PlaylistRepository
    private let sdkRegistry: MusicSdkRegistry

    public init(tasteStore: TasteProfileStore, playlists: PlaylistRepository, sdkRegistry: MusicSdkRegistry) {
        self.tasteStore = tasteStore
        self.playlists = playlists
        self.sdkRegistry = sdkRegistry
    }

    public func generateBatch(excludingIds: Set<String> = [], targetCount: Int = 18) async -> [RadioCandidate] {
        let summary = tasteStore.buildSummary()
        let dislikeRules = tasteStore.loadDislikeRules()
        var candidates: [RadioCandidate] = []
        var seenKeys = Set<String>()

        func appendIfValid(_ track: MusicTrack, reason: RadioTrackReason, baseScore: Double) {
            guard !excludingIds.contains(track.id), !tasteStore.isBlocked(track, rules: dislikeRules) else { return }
            let key = TasteProfileStore.trackTitleKey(track)
            guard seenKeys.insert(key).inserted else { return }
            let jitter = Double.random(in: 0.0...0.35)
            candidates.append(RadioCandidate(track: track, reason: reason, score: baseScore + jitter))
        }

        // Channel 1: Nostalgic favorites from local library (capped at 4 per batch)
        let love = playlists.tracks(for: PlaylistRepository.listIdLove).shuffled()
        for t in love.prefix(4) {
            appendIfValid(t, reason: RadioTrackReason(type: .nostalgicFavorite, detail: t.singer), baseScore: 2.4)
        }

        // Channel 2: Favorite artists fresh tracks via WY/TX search
        let topArtists = Array(summary.topArtists.prefix(3))
        await withTaskGroup(of: (ArtistAffinity, [MusicTrack]).self) { group in
            for artist in topArtists {
                group.addTask { [sdkRegistry] in
                    if let wy = try? await sdkRegistry.wy.searchMusic(keyword: artist.displayName, page: 1, limit: 12), !wy.list.isEmpty {
                        return (artist, wy.list)
                    }
                    let tx = try? await sdkRegistry.tx.searchMusic(keyword: artist.displayName, page: 1, limit: 12)
                    return (artist, tx?.list ?? [])
                }
            }
            for await (artist, tracks) in group {
                for t in tracks.shuffled().prefix(5) {
                    appendIfValid(
                        t,
                        reason: RadioTrackReason(type: .favoriteArtist, detail: artist.displayName),
                        baseScore: 2.8 + min(artist.score * 0.15, 1.5)
                    )
                }
            }
        }

        // Channel 3: Genre exploration via WY/TX leaderboards & keyword search
        let genreIds = Array((summary.seedGenreIds + summary.preferredGenres).prefix(2))
        let genres = genreIds.compactMap { RadioGenreCatalog.find($0) }
        await withTaskGroup(of: (RadioGenreSpec, [MusicTrack]).self) { group in
            for genre in genres {
                group.addTask { [sdkRegistry] in
                    if let bangId = genre.wyBangIds.first,
                       let board = try? await sdkRegistry.wy.getLeaderboardDetail(bangId: bangId, page: 1),
                       !board.list.isEmpty {
                        return (genre, board.list)
                    }
                    if let kw = genre.searchKeywords.first,
                       let res = try? await sdkRegistry.tx.searchMusic(keyword: kw, page: 1, limit: 15) {
                        return (genre, res.list)
                    }
                    return (genre, [])
                }
            }
            for await (genre, tracks) in group {
                for t in tracks.shuffled().prefix(8) {
                    appendIfValid(
                        t,
                        reason: RadioTrackReason(type: .styleExplore, detail: genre.wyTagName),
                        baseScore: 2.0
                    )
                }
            }
        }

        // Rank & space out artists so no two consecutive tracks share the same primary singer
        let sorted = candidates.sorted { $0.score > $1.score }
        var spaced: [RadioCandidate] = []
        var pool = sorted
        var lastArtist = ""
        while !pool.isEmpty && spaced.count < targetCount {
            if let idx = pool.firstIndex(where: {
                ListeningStatsRepository.extractPrimarySinger($0.track.singer).lowercased() != lastArtist
            }) {
                let picked = pool.remove(at: idx)
                lastArtist = ListeningStatsRepository.extractPrimarySinger(picked.track.singer).lowercased()
                spaced.append(picked)
            } else {
                spaced.append(pool.removeFirst())
            }
        }
        return spaced
    }
}
