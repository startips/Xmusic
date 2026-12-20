import Foundation

/// Central registry owning all 5 built-in music platform SDKs (`wy`, `kw`, `tx`, `kg`, `mg`),
/// aggregated round-robin search, and cross-source track matching.
public final class MusicSdkRegistry: Sendable {
    public let wy = WyMusicSdk()
    public let kw = KwMusicSdk()
    public let tx = TxMusicSdk()
    public let kg = KgMusicSdk()
    public let mg = MgMusicSdk()

    public let orderedSources: [String] = ["wy", "kw", "tx", "kg", "mg"]
    private let bySource: [String: any MusicPlatformSdk]

    public init() {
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

    public func searchAggregated(keyword: String, page: Int = 1, limit: Int = 20) async throws -> SearchMusicResult {
        let sdks = allSdks
        var resultsBySource: [String: SearchMusicResult] = [:]
        var firstError: Error?

        await withTaskGroup(of: (String, Result<SearchMusicResult, Error>).self) { group in
            for sdk in sdks {
                group.addTask {
                    do {
                        let res = try await sdk.searchMusic(keyword: keyword, page: page, limit: limit)
                        return (sdk.sourceId, .success(res))
                    } catch {
                        return (sdk.sourceId, .failure(error))
                    }
                }
            }
            for await (src, outcome) in group {
                switch outcome {
                case .success(let res):
                    resultsBySource[src] = res
                case .failure(let err):
                    if firstError == nil { firstError = err }
                }
            }
        }

        let orderedResults = orderedSources.compactMap { resultsBySource[$0] }
        if orderedResults.isEmpty, let firstError {
            throw firstError
        }

        var interleaved: [MusicTrack] = []
        let maxLen = orderedResults.map(\.list.count).max() ?? 0
        for i in 0..<maxLen {
            for res in orderedResults where i < res.list.count {
                interleaved.append(res.list[i])
            }
        }
        return SearchMusicResult(
            source: "all",
            list: interleaved,
            total: orderedResults.reduce(0) { $0 + $1.total },
            page: page,
            limit: limit,
            allPage: orderedResults.map(\.allPage).max() ?? 1
        )
    }

    public func findOtherSources(
        for track: MusicTrack,
        allowedSources: Set<String>? = nil,
        limit: Int = 25
    ) async -> [MusicTrack] {
        let query = "\(track.name.trimmingCharacters(in: .whitespaces)) \(track.singer.trimmingCharacters(in: .whitespaces))".trimmingCharacters(in: .whitespaces)
        guard !query.isEmpty else { return [] }
        let candidates = allSdks.filter { sdk in
            sdk.sourceId != track.source && (allowedSources == nil || allowedSources!.contains(sdk.sourceId))
        }
        guard !candidates.isEmpty else { return [] }

        var results: [SearchMusicResult] = []
        await withTaskGroup(of: SearchMusicResult?.self) { group in
            for sdk in candidates {
                group.addTask {
                    try? await sdk.searchMusic(keyword: query, page: 1, limit: limit)
                }
            }
            for await res in group {
                if let res { results.append(res) }
            }
        }
        return CrossSourceMatcher.findMatchingTracks(target: track, sourceResults: results)
    }
}
