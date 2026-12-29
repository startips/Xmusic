import Foundation
import XmusicSdk

/// Thread-safe holder sharing the app's registered `NativeXmusicSdk` instance so
/// `CrossSourceMatcher` and `UserApiRepository` avoid redundant WASM/QuickJS runtimes and `try!`.
final class SharedNativeSdkBox: @unchecked Sendable {
    static let shared = SharedNativeSdkBox()

    private let lock = NSLock()
    private weak var registeredSdk: NativeXmusicSdk?

    func register(_ sdk: NativeXmusicSdk) {
        lock.withLock { registeredSdk = sdk }
    }

    func currentRegistered() -> NativeXmusicSdk? {
        lock.withLock { registeredSdk }
    }

    static func makeSdk(cacheDir: String?) -> NativeXmusicSdk? {
        if let created = try? NativeXmusicSdk(
            http: AppleHostHttpClient(),
            config: NativeSdkConfig(cacheDir: cacheDir, hotUpdatePublicKeyB64: nil, hotUpdateManifestUrl: nil)
        ) {
            return created
        }
        if cacheDir != nil {
            return try? NativeXmusicSdk(
                http: AppleHostHttpClient(),
                config: NativeSdkConfig(cacheDir: nil, hotUpdatePublicKeyB64: nil, hotUpdateManifestUrl: nil)
            )
        }
        return nil
    }
}

/// Pure cross-source track matcher delegated to the Rust `xmusic-sdk` core
/// (1:1 port of `findMusic` and `versionChars` across Android/macOS/iOS/Desktop/Web).
public enum CrossSourceMatcher {
    public static func findMatchingTracks(
        target: MusicTrack,
        sourceResults: [SearchMusicResult]
    ) -> [MusicTrack] {
        guard let sdk = SharedNativeSdkBox.shared.currentRegistered()
            ?? SharedNativeSdkBox.makeSdk(cacheDir: nil) else {
            return []
        }
        let res = (try? sdk.findMatchingTracks(
            target: target.toNative(),
            sourceResults: sourceResults.map { $0.toNative() }
        )) ?? []
        return res.map { $0.toModel() }
    }
}

/// Thin Swift adapter implementing all 13 `MusicPlatformSdk` methods over a hot-updatable Rust `wasmi` source.
public class RustMusicPlatformSdk: MusicPlatformSdk, @unchecked Sendable {
    public let sourceId: String
    fileprivate let nativeSdk: NativeXmusicSdk

    init(sourceId: String, nativeSdk: NativeXmusicSdk) {
        self.sourceId = sourceId
        self.nativeSdk = nativeSdk
    }

    public func searchMusic(keyword: String, page: Int = 1, limit: Int = 30) async throws -> SearchMusicResult {
        try await runBlocking { [nativeSdk, sourceId] in
            try nativeSdk.searchMusic(source: sourceId, keyword: keyword, page: Int32(page), limit: Int32(limit)).toModel()
        }
    }

    public func getHotSearch() async throws -> [String] {
        try await runBlocking { [nativeSdk, sourceId] in
            try nativeSdk.getHotSearch(source: sourceId)
        }
    }

    public func getSearchTips(keyword: String) async throws -> [String] {
        try await runBlocking { [nativeSdk, sourceId] in
            try nativeSdk.getSearchTipsForSource(source: sourceId, keyword: keyword)
        }
    }

    public func getLeaderboards() -> [LeaderboardItem] {
        ((try? nativeSdk.getLeaderboards(source: sourceId)) ?? []).map { $0.toModel() }
    }

    public func getLeaderboardDetail(bangId: String, page: Int = 1) async throws -> LeaderboardDetailResult {
        try await runBlocking { [nativeSdk, sourceId] in
            try nativeSdk.getLeaderboardDetail(source: sourceId, bangId: bangId, page: Int32(page)).toModel()
        }
    }

    public func getSongListTags() async throws -> SongListTagsResult {
        try await runBlocking { [nativeSdk, sourceId] in
            try nativeSdk.getSongListTags(source: sourceId).toModel()
        }
    }

    public func getSongLists(sortId: String = "hot", tagId: String = "", page: Int = 1) async throws -> SongListPageResult {
        try await runBlocking { [nativeSdk, sourceId] in
            try nativeSdk.getSongLists(source: sourceId, sortId: sortId, tagId: tagId, page: Int32(page)).toModel()
        }
    }

    public func getSongListDetail(id: String, page: Int = 1) async throws -> SongListDetailResult {
        try await runBlocking { [nativeSdk, sourceId] in
            try nativeSdk.getSongListDetail(source: sourceId, id: id, page: Int32(page)).toModel()
        }
    }

    public func searchSongLists(keyword: String, page: Int = 1, limit: Int = 20) async throws -> SongListPageResult {
        try await runBlocking { [nativeSdk, sourceId] in
            try nativeSdk.searchSongLists(source: sourceId, keyword: keyword, page: Int32(page), limit: Int32(limit)).toModel()
        }
    }

    public func getLyric(track: MusicTrack) async throws -> LyricInfo {
        try await runBlocking { [nativeSdk, sourceId] in
            try nativeSdk.getLyric(source: sourceId, track: track.toNative()).toModel()
        }
    }

    public func getComments(track: MusicTrack, page: Int = 1, limit: Int = 20) async throws -> CommentPageResult {
        try await runBlocking { [nativeSdk, sourceId] in
            try nativeSdk.getComments(source: sourceId, track: track.toNative(), page: Int32(page), limit: Int32(limit)).toModel()
        }
    }

    public func getHotComments(track: MusicTrack, page: Int = 1, limit: Int = 100) async throws -> CommentPageResult {
        try await runBlocking { [nativeSdk, sourceId] in
            try nativeSdk.getHotComments(source: sourceId, track: track.toNative(), page: Int32(page), limit: Int32(limit)).toModel()
        }
    }

    public func getPicUrl(track: MusicTrack) async throws -> String? {
        try await runBlocking { [nativeSdk, sourceId] in
            try nativeSdk.getPicUrl(source: sourceId, track: track.toNative())
        }
    }
}

public final class WyPlatformSdk: RustMusicPlatformSdk, @unchecked Sendable {
    public func getRelatedPlaylists(track: MusicTrack, limit: Int = 4) async throws -> [SongListItem] {
        try await runBlocking { [nativeSdk] in
            try nativeSdk.getWyRelatedPlaylists(track: track.toNative(), limit: Int32(limit)).map { $0.toModel() }
        }
    }
}

public final class TxPlatformSdk: RustMusicPlatformSdk, @unchecked Sendable {
    public func getTrackRelations(track: MusicTrack, songNum: Int = 16, playlistNum: Int = 4) async throws -> TxTrackRelationResult {
        try await runBlocking { [nativeSdk] in
            try nativeSdk.getTxTrackRelations(track: track.toNative(), songNum: Int32(songNum), playlistNum: Int32(playlistNum)).toModel()
        }
    }
}

/// Central registry owning all 5 built-in music platform SDKs (`wy`, `kw`, `tx`, `kg`, `mg`),
/// aggregated round-robin search, cross-source track matching, and Ed25519 hot-update controls
/// backed by `startips/xmusic-sdk`.
public final class MusicSdkRegistry: @unchecked Sendable {
    public let nativeSdk: NativeXmusicSdk
    public let wy: WyPlatformSdk
    public let kw: RustMusicPlatformSdk
    public let tx: TxPlatformSdk
    public let kg: RustMusicPlatformSdk
    public let mg: RustMusicPlatformSdk

    public let orderedSources: [String]
    private let bySource: [String: any MusicPlatformSdk]

    public convenience init(cacheDirectory: URL? = nil) {
        let dir = cacheDirectory ?? FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)
            .first?
            .appendingPathComponent("Xmusic/sdk-cache", isDirectory: true)
        if let dir {
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        }
        guard let sdk = SharedNativeSdkBox.makeSdk(cacheDir: dir?.path) else {
            preconditionFailure("Failed to initialize NativeXmusicSdk even without cache directory")
        }
        self.init(nativeSdk: sdk)
    }

    public init(nativeSdk: NativeXmusicSdk) {
        self.nativeSdk = nativeSdk
        SharedNativeSdkBox.shared.register(nativeSdk)
        self.wy = WyPlatformSdk(sourceId: "wy", nativeSdk: nativeSdk)
        self.kw = RustMusicPlatformSdk(sourceId: "kw", nativeSdk: nativeSdk)
        self.tx = TxPlatformSdk(sourceId: "tx", nativeSdk: nativeSdk)
        self.kg = RustMusicPlatformSdk(sourceId: "kg", nativeSdk: nativeSdk)
        self.mg = RustMusicPlatformSdk(sourceId: "mg", nativeSdk: nativeSdk)
        self.orderedSources = nativeSdk.orderedSources()
        self.bySource = [
            "wy": wy,
            "kw": kw,
            "tx": tx,
            "kg": kg,
            "mg": mg,
        ]
    }

    public func get(_ sourceId: String) -> (any MusicPlatformSdk)? {
        bySource[sourceId]
    }

    public var allSdks: [any MusicPlatformSdk] {
        orderedSources.compactMap { bySource[$0] }
    }

    public func getSearchTips(keyword: String) async throws -> [String] {
        try await runBlocking { [nativeSdk] in
            try nativeSdk.getSearchTips(keyword: keyword)
        }
    }

    public func extractMiguPlaylistId(_ raw: String) -> String? {
        try? nativeSdk.extractMiguPlaylistId(raw: raw)
    }

    public static var coreVersion: String {
        XmusicSdk.sdkCoreVersion()
    }

    public func currentSourcesInfo() -> SourcesBundleInfo {
        nativeSdk.currentSourcesInfo().toModel()
    }

    public func checkAndApplyHotUpdate(manifestUrlOverride: String? = nil) async throws -> HotUpdateOutcome {
        try await runBlocking { [nativeSdk] in
            try nativeSdk.checkAndApplyHotUpdate(manifestUrlOverride: manifestUrlOverride).toModel()
        }
    }

    public func rollbackToBuiltin() async throws -> SourcesBundleInfo {
        try await runBlocking { [nativeSdk] in
            try nativeSdk.rollbackToBuiltin().toModel()
        }
    }

    public func searchAggregated(keyword: String, page: Int = 1, limit: Int = 20) async throws -> SearchMusicResult {
        try await runBlocking { [nativeSdk] in
            try nativeSdk.searchAggregated(keyword: keyword, page: Int32(page), limit: Int32(limit)).toModel()
        }
    }

    public func searchSongListsAggregated(
        keyword: String,
        page: Int = 1,
        limit: Int = 15
    ) async -> (list: [SongListItem], hasMore: Bool) {
        let targetIds = ["wy", "kw", "tx"]
        let sdks: [(Int, any MusicPlatformSdk)] = targetIds.enumerated().compactMap { idx, src in
            guard let sdk = bySource[src] else { return nil }
            return (idx, sdk)
        }
        guard !sdks.isEmpty else { return ([], false) }

        var pagesByOrder: [Int: SongListPageResult] = [:]
        await withTaskGroup(of: (Int, SongListPageResult?).self) { group in
            for (idx, sdk) in sdks {
                group.addTask {
                    let result = try? await sdk.searchSongLists(keyword: keyword, page: page, limit: limit)
                    return (idx, result)
                }
            }
            for await (idx, result) in group {
                if let result {
                    pagesByOrder[idx] = result
                }
            }
        }

        let orderedPages = pagesByOrder.keys.sorted().compactMap { pagesByOrder[$0] }
        let interleaved = Self.interleaveUniqueSongLists(orderedPages.map(\.list))
        let hasMore = orderedPages.contains { !$0.list.isEmpty && page * max(1, $0.limit) < $0.total }
        return (interleaved, hasMore)
    }

    public static func interleaveUniqueSongLists(_ lists: [[SongListItem]]) -> [SongListItem] {
        let maxLen = lists.map(\.count).max() ?? 0
        guard maxLen > 0 else { return [] }
        var seen = Set<String>()
        var result: [SongListItem] = []
        for idx in 0..<maxLen {
            for list in lists where idx < list.count {
                let item = list[idx]
                let key = "\(item.source)|\(item.id)"
                if seen.insert(key).inserted {
                    result.append(item)
                }
            }
        }
        return result
    }

    public static func mergeUniqueSongLists(
        existing: [SongListItem],
        incoming: [SongListItem]
    ) -> (merged: [SongListItem], addedCount: Int) {
        var seen = Set<String>()
        var combined: [SongListItem] = []
        combined.reserveCapacity(existing.count + incoming.count)
        for item in existing {
            if seen.insert("\(item.source)|\(item.id)").inserted {
                combined.append(item)
            }
        }
        let baseCount = combined.count
        for item in incoming {
            if seen.insert("\(item.source)|\(item.id)").inserted {
                combined.append(item)
            }
        }
        return (combined, combined.count - baseCount)
    }

    public func findOtherSources(
        for track: MusicTrack,
        allowedSources: Set<String>? = nil,
        limit: Int = 25
    ) async -> [MusicTrack] {
        let allowed = allowedSources.map { Array($0) }
        return (try? await runBlocking { [nativeSdk] in
            try nativeSdk.findOtherSources(track: track.toNative(), allowedSources: allowed, limit: Int32(limit)).map { $0.toModel() }
        }) ?? []
    }
}

private let sdkWorkQueue = DispatchQueue(label: "com.startips.xmusic.sdk.ffi", qos: .userInitiated, attributes: .concurrent)

func runBlocking<T: Sendable>(_ work: @escaping @Sendable () throws -> T) async throws -> T {
    try await withCheckedThrowingContinuation { cont in
        sdkWorkQueue.async {
            do {
                cont.resume(returning: try work())
            } catch {
                cont.resume(throwing: error)
            }
        }
    }
}
