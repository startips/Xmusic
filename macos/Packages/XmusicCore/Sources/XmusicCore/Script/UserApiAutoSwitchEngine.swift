import Foundation

public struct UserApiHealthSnapshot: Equatable, Sendable {
    public let apiId: String
    public let consecutiveGlobalFailures: Int
    public let globalCooldownUntilMs: Int64
    public let cooledDownPlatforms: Set<String>

    public init(
        apiId: String,
        consecutiveGlobalFailures: Int = 0,
        globalCooldownUntilMs: Int64 = 0,
        cooledDownPlatforms: Set<String> = []
    ) {
        self.apiId = apiId
        self.consecutiveGlobalFailures = consecutiveGlobalFailures
        self.globalCooldownUntilMs = globalCooldownUntilMs
        self.cooledDownPlatforms = cooledDownPlatforms
    }

    public func isGloballyCooledDown(nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Bool {
        globalCooldownUntilMs > nowMs
    }
}

public enum UserApiFailureKind: Sendable {
    case initFailed
    case unsupportedPlatform
    case resolveOrPlayError
}

public struct ApiPlatformPair: Hashable, Sendable {
    public let apiId: String
    public let platform: String

    public init(apiId: String, platform: String) {
        self.apiId = apiId
        self.platform = platform
    }
}

public struct ResolvedTrackStream: Equatable, Sendable {
    public let resolved: ResolvedMusicUrl
    public let effectiveTrack: MusicTrack
    public let apiId: String
    public let apiName: String
    public let switchedApi: Bool
    public let switchedPlatform: Bool
    public let upgradedQuality: Bool

    public init(
        resolved: ResolvedMusicUrl,
        effectiveTrack: MusicTrack,
        apiId: String,
        apiName: String,
        switchedApi: Bool,
        switchedPlatform: Bool,
        upgradedQuality: Bool
    ) {
        self.resolved = resolved
        self.effectiveTrack = effectiveTrack
        self.apiId = apiId
        self.apiName = apiName
        self.switchedApi = switchedApi
        self.switchedPlatform = switchedPlatform
        self.upgradedQuality = upgradedQuality
    }
}

/// Thread-safe circuit breaker & health tracker for custom source scripts.
public final class UserApiHealthTracker: @unchecked Sendable {
    public static let platformFailThreshold = 2
    public static let platformCooldownMs: Int64 = 120_000
    public static let globalFailThreshold = 3
    public static let globalBackoffMs: [Int64] = [60_000, 180_000, 600_000]

    private final class MutableHealth {
        var consecutiveGlobalFailures: Int = 0
        var globalCooldownLevel: Int = 0
        var globalCooldownUntilMs: Int64 = 0
        var platformFailures: [String: Int] = [:]
        var platformCooldownUntilMs: [String: Int64] = [:]
    }

    private let lock = NSLock()
    private var map: [String: MutableHealth] = [:]
    private let clockMs: @Sendable () -> Int64

    public init(clockMs: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) }) {
        self.clockMs = clockMs
    }

    public func recordSuccess(apiId: String, platform: String) {
        guard !apiId.isEmpty else { return }
        lock.withLock {
            let h = map[apiId] ?? MutableHealth()
            map[apiId] = h
            h.consecutiveGlobalFailures = 0
            h.globalCooldownLevel = 0
            h.globalCooldownUntilMs = 0
            if !platform.isEmpty {
                h.platformFailures.removeValue(forKey: platform)
                h.platformCooldownUntilMs.removeValue(forKey: platform)
            }
        }
    }

    /// Records a failure and returns `true` if [apiId] entered global cooldown.
    @discardableResult
    public func recordFailure(apiId: String, platform: String, kind: UserApiFailureKind) -> Bool {
        guard !apiId.isEmpty else { return false }
        let now = clockMs()
        return lock.withLock {
            let h = map[apiId] ?? MutableHealth()
            map[apiId] = h
            switch kind {
            case .unsupportedPlatform:
                return false
            case .initFailed:
                let idx = min(max(h.globalCooldownLevel, 0), Self.globalBackoffMs.count - 1)
                h.globalCooldownUntilMs = now + Self.globalBackoffMs[idx]
                h.globalCooldownLevel = min(h.globalCooldownLevel + 1, Self.globalBackoffMs.count - 1)
                h.consecutiveGlobalFailures = max(h.consecutiveGlobalFailures + 1, Self.globalFailThreshold)
                return true
            case .resolveOrPlayError:
                if !platform.isEmpty {
                    let pFails = (h.platformFailures[platform] ?? 0) + 1
                    h.platformFailures[platform] = pFails
                    if pFails >= Self.platformFailThreshold {
                        h.platformCooldownUntilMs[platform] = now + Self.platformCooldownMs
                    }
                }
                h.consecutiveGlobalFailures += 1
                if h.consecutiveGlobalFailures >= Self.globalFailThreshold {
                    let idx = min(max(h.globalCooldownLevel, 0), Self.globalBackoffMs.count - 1)
                    h.globalCooldownUntilMs = now + Self.globalBackoffMs[idx]
                    h.globalCooldownLevel = min(h.globalCooldownLevel + 1, Self.globalBackoffMs.count - 1)
                    return true
                }
                return false
            }
        }
    }

    public func reset(apiId: String) {
        guard !apiId.isEmpty else { return }
        lock.withLock {
            map.removeValue(forKey: apiId)
        }
    }

    public func isGloballyCooledDown(apiId: String, nowMs: Int64? = nil) -> Bool {
        let now = nowMs ?? clockMs()
        return lock.withLock {
            (map[apiId]?.globalCooldownUntilMs ?? 0) > now
        }
    }

    public func cooldownUntilMs(apiId: String, platform: String?, nowMs: Int64? = nil) -> Int64 {
        let now = nowMs ?? clockMs()
        return lock.withLock {
            guard let h = map[apiId] else { return 0 }
            let g = h.globalCooldownUntilMs > now ? h.globalCooldownUntilMs : 0
            let p: Int64
            if let platform, let pUntil = h.platformCooldownUntilMs[platform], pUntil > now {
                p = pUntil
            } else {
                p = 0
            }
            return max(g, p)
        }
    }

    public func isAvailable(apiId: String, platform: String?, nowMs: Int64? = nil) -> Bool {
        let now = nowMs ?? clockMs()
        return cooldownUntilMs(apiId: apiId, platform: platform, nowMs: now) <= now
    }

    public func snapshots(for apiIds: [String], nowMs: Int64? = nil) -> [String: UserApiHealthSnapshot] {
        let now = nowMs ?? clockMs()
        return lock.withLock {
            var out: [String: UserApiHealthSnapshot] = [:]
            for id in apiIds {
                guard let h = map[id] else {
                    out[id] = UserApiHealthSnapshot(apiId: id)
                    continue
                }
                let cooledPlatforms = Set(h.platformCooldownUntilMs.filter { $0.value > now }.keys)
                out[id] = UserApiHealthSnapshot(
                    apiId: id,
                    consecutiveGlobalFailures: h.consecutiveGlobalFailures,
                    globalCooldownUntilMs: h.globalCooldownUntilMs > now ? h.globalCooldownUntilMs : 0,
                    cooledDownPlatforms: cooledPlatforms
                )
            }
            return out
        }
    }
}

/// Pure auto-switching orchestrator with exact parity to Android's `UserApiAutoSwitchOrchestrator`:
/// 1. Standby custom source scripts on the original track first
/// 2. Cross-platform matched tracks second (ordered by `sourceOrder`)
/// 3. Quality-insufficient auto-switch keeps the best playable candidate and probes higher-capability options.
public enum UserApiAutoSwitchOrchestrator {
    private static let maxCrossPlatformOnError = 4
    private static let maxCrossPlatformOnUpgrade = 2

    public static func qualityRank(_ quality: String?) -> Int {
        switch quality?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "flac24bit", "flac32bit", "master", "atmos", "hires": return 4
        case "flac", "ape", "wav", "alac": return 3
        case "320k": return 2
        case "128k": return 1
        default: return 0
        }
    }

    public static func maxCapabilityQualityRank(_ qualities: [String]) -> Int {
        if qualities.isEmpty { return Int.max }
        var maxRank = 0
        for q in qualities {
            let r = qualityRank(q)
            if r > maxRank { maxRank = r }
        }
        return maxRank == 0 ? Int.max : maxRank
    }

    public static func orderApisByPriority(_ apis: [UserApiInfo], priorityIds: [String]) -> [UserApiInfo] {
        guard apis.count > 1, !priorityIds.isEmpty else { return apis }
        let byId = Dictionary(uniqueKeysWithValues: apis.map { ($0.id, $0) })
        var seen: Set<String> = []
        var out: [UserApiInfo] = []
        out.reserveCapacity(apis.count)
        for id in priorityIds where seen.insert(id).inserted {
            if let item = byId[id] { out.append(item) }
        }
        for api in apis where seen.insert(api.id).inserted {
            out.append(api)
        }
        return out
    }

    public static func selectCandidateApis(
        apis: [UserApiInfo],
        activeApiId: String,
        priorityIds: [String],
        disabledFallbackIds: Set<String>,
        autoSwitchApiSource: Bool,
        platform: String,
        healthTracker: UserApiHealthTracker,
        excludedPairs: Set<ApiPlatformPair> = [],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> [UserApiInfo] {
        guard !apis.isEmpty else { return [] }
        let ordered = orderApisByPriority(apis, priorityIds: priorityIds)
        let primary = ordered.first(where: { $0.id == activeApiId }) ?? ordered[0]

        let rawPool: [UserApiInfo]
        if !autoSwitchApiSource {
            rawPool = [primary]
        } else {
            var list: [UserApiInfo] = [primary]
            for api in ordered where api.id != primary.id && !disabledFallbackIds.contains(api.id) {
                list.append(api)
            }
            rawPool = list
        }
        let pool = rawPool.filter { !excludedPairs.contains(ApiPlatformPair(apiId: $0.id, platform: platform)) }
        guard pool.count > 1 else { return pool }

        var healthy: [UserApiInfo] = []
        var cooled: [(UserApiInfo, Int64)] = []
        for api in pool {
            let until = healthTracker.cooldownUntilMs(apiId: api.id, platform: platform, nowMs: nowMs)
            if until <= nowMs {
                healthy.append(api)
            } else {
                cooled.append((api, until))
            }
        }
        cooled.sort { $0.1 < $1.1 }
        healthy.append(contentsOf: cooled.map(\.0))
        return healthy
    }

    public static func pickAutoPromotionTarget(
        apis: [UserApiInfo],
        failedApiId: String,
        priorityIds: [String],
        disabledFallbackIds: Set<String>,
        healthTracker: UserApiHealthTracker,
        statusesById: [String: UserApiStatus],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> UserApiInfo? {
        let ordered = orderApisByPriority(apis, priorityIds: priorityIds)
        let eligible = ordered.filter { api in
            guard api.id != failedApiId,
                  !disabledFallbackIds.contains(api.id),
                  !healthTracker.isGloballyCooledDown(apiId: api.id, nowMs: nowMs) else {
                return false
            }
            if case .failed = statusesById[api.id] {
                return false
            }
            return true
        }
        if let ready = eligible.first(where: {
            if case .ready = statusesById[$0.id] { return true }
            return false
        }) {
            return ready
        }
        return eligible.first
    }

    public static func sortOtherSourceMatchesBySourceOrder(
        _ matches: [MusicTrack],
        sourceOrder: [String]
    ) -> [MusicTrack] {
        guard matches.count > 1, !sourceOrder.isEmpty else { return matches }
        var rankBySource: [String: Int] = [:]
        var idx = 0
        for s in sourceOrder where SettingsCodec.platformSourceIds.contains(s) && rankBySource[s] == nil {
            rankBySource[s] = idx
            idx += 1
        }
        return matches.enumerated().sorted { lhs, rhs in
            let lRank = rankBySource[lhs.element.source] ?? Int.max
            let rRank = rankBySource[rhs.element.source] ?? Int.max
            if lRank != rRank { return lRank < rRank }
            return lhs.offset < rhs.offset
        }.map(\.element)
    }

    public static func resolve(
        track: MusicTrack,
        preferredQuality: String,
        forceRefresh: Bool,
        apis: [UserApiInfo],
        activeApiId: String,
        priorityIds: [String],
        disabledFallbackIds: Set<String>,
        autoSwitchApiSource: Bool,
        autoSwitchPlatform: Bool,
        autoSwitchQuality: Bool,
        sourceOrder: [String],
        healthTracker: UserApiHealthTracker,
        excludedPairs: Set<ApiPlatformPair> = [],
        reasonTag: String = "play",
        getCachedStatus: (String) -> UserApiStatus,
        ensureApiReady: (String) async throws -> UserApiStatus,
        resolveOnApi: (String, MusicTrack, String, Bool) async throws -> ResolvedMusicUrl,
        findOtherSources: (MusicTrack, [String]) async -> [MusicTrack],
        onApiEnteredGlobalCooldown: (String) -> Void = { _ in },
        onDiagnosticLog: (String, String) -> Void = { _, _ in }
    ) async throws -> ResolvedTrackStream {
        guard !apis.isEmpty else {
            throw UserApiError.notReady("Please import and enable a custom source script in Settings")
        }
        let orderedAll = orderApisByPriority(apis, priorityIds: priorityIds)
        let primaryApi = orderedAll.first(where: { $0.id == activeApiId }) ?? orderedAll[0]
        let primaryApiId = primaryApi.id
        let targetRank = qualityRank(preferredQuality)

        var best: ResolvedTrackStream? = nil
        var firstError: Error? = nil
        var trail: [String] = []

        func emitTrailSummary(level: String, outcome: String) {
            guard !trail.isEmpty else { return }
            onDiagnosticLog(
                level,
                "[\(reasonTag)] [\(track.source)] \(track.name) (want \(preferredQuality)): \(trail.joined(separator: " -> ")) => \(outcome)"
            )
        }

        func considerCandidate(
            api: UserApiInfo,
            effectiveTrack: MusicTrack,
            resolved: ResolvedMusicUrl
        ) -> Bool {
            let prevBest = best
            let candRank = qualityRank(resolved.actualQuality)
            let prevRank = prevBest.map { qualityRank($0.resolved.actualQuality) } ?? -1
            if prevBest == nil || candRank > prevRank {
                let enriched = ResolvedMusicUrl(
                    url: resolved.url,
                    actualQuality: resolved.actualQuality,
                    apiId: api.id,
                    apiName: api.name
                )
                best = ResolvedTrackStream(
                    resolved: enriched,
                    effectiveTrack: effectiveTrack,
                    apiId: api.id,
                    apiName: api.name,
                    switchedApi: api.id != primaryApiId,
                    switchedPlatform: effectiveTrack.source != track.source,
                    upgradedQuality: prevBest != nil && candRank > prevRank
                )
            }
            let currentRank = best.map { qualityRank($0.resolved.actualQuality) } ?? -1
            return currentRank >= targetRank || (!autoSwitchQuality && best != nil)
        }

        func tryTrackOnCandidates(
            targetTrack: MusicTrack,
            qualityToRequest: String,
            forceRefreshOverride: Bool
        ) async throws -> Bool {
            let candidates = selectCandidateApis(
                apis: apis,
                activeApiId: primaryApiId,
                priorityIds: priorityIds,
                disabledFallbackIds: disabledFallbackIds,
                autoSwitchApiSource: autoSwitchApiSource,
                platform: targetTrack.source,
                healthTracker: healthTracker,
                excludedPairs: excludedPairs
            )
            for api in candidates {
                try Task.checkCancellation()
                let currentBestRank = best.map { qualityRank($0.resolved.actualQuality) } ?? -1
                let upgradingOnly = best != nil

                if case .ready(_, _, let cachedSources) = getCachedStatus(api.id) {
                    guard let cap = cachedSources[targetTrack.source], cap.actions.contains("musicUrl") else {
                        healthTracker.recordFailure(apiId: api.id, platform: targetTrack.source, kind: .unsupportedPlatform)
                        continue
                    }
                    if upgradingOnly && maxCapabilityQualityRank(cap.qualities) <= currentBestRank {
                        continue
                    }
                }

                let readyStatus: UserApiStatus
                do {
                    readyStatus = try await ensureApiReady(api.id)
                } catch is CancellationError {
                    throw CancellationError()
                } catch {
                    let cooled = healthTracker.recordFailure(apiId: api.id, platform: targetTrack.source, kind: .initFailed)
                    if cooled { onApiEnteredGlobalCooldown(api.id) }
                    if firstError == nil { firstError = error }
                    continue
                }

                guard case .ready(_, _, let sources) = readyStatus else {
                    if case .failed(_, _, let errMsg) = readyStatus {
                        let cooled = healthTracker.recordFailure(apiId: api.id, platform: targetTrack.source, kind: .initFailed)
                        if cooled { onApiEnteredGlobalCooldown(api.id) }
                        trail.append("\(api.name)/\(targetTrack.source):init-failed")
                        if firstError == nil { firstError = UserApiError.notReady(errMsg) }
                    } else if firstError == nil {
                        firstError = UserApiError.notReady("Custom source \(api.name) is not ready")
                    }
                    continue
                }

                guard let cap = sources[targetTrack.source], cap.actions.contains("musicUrl") else {
                    healthTracker.recordFailure(apiId: api.id, platform: targetTrack.source, kind: .unsupportedPlatform)
                    if firstError == nil {
                        firstError = UserApiError.unsupportedPlatform(targetTrack.source)
                    }
                    continue
                }
                if upgradingOnly && maxCapabilityQualityRank(cap.qualities) <= currentBestRank {
                    continue
                }

                do {
                    let resolved = try await resolveOnApi(api.id, targetTrack, qualityToRequest, forceRefreshOverride)
                    healthTracker.recordSuccess(apiId: api.id, platform: targetTrack.source)
                    trail.append("\(api.name)/\(targetTrack.source):\(resolved.actualQuality)")
                    let done = considerCandidate(api: api, effectiveTrack: targetTrack, resolved: resolved)
                    if done { return true }
                } catch is CancellationError {
                    throw CancellationError()
                } catch {
                    let cooled = healthTracker.recordFailure(apiId: api.id, platform: targetTrack.source, kind: .resolveOrPlayError)
                    if cooled { onApiEnteredGlobalCooldown(api.id) }
                    trail.append("\(api.name)/\(targetTrack.source):err")
                    if firstError == nil { firstError = error }
                }
            }
            return false
        }

        // Phase 1: Original track across primary + standby custom source scripts
        if try await tryTrackOnCandidates(targetTrack: track, qualityToRequest: preferredQuality, forceRefreshOverride: forceRefresh) {
            let win = best!
            if win.switchedApi || win.upgradedQuality || trail.count > 1 {
                emitTrailSummary(
                    level: win.upgradedQuality ? "info" : "warn",
                    outcome: "\(win.apiName)/\(win.effectiveTrack.source) (\(win.resolved.actualQuality))"
                )
            }
            return win
        }

        // Phase 2: Cross-platform fallback on failure OR quality downgrade
        let needsCrossPlatform = autoSwitchPlatform && (
            best == nil || (autoSwitchQuality && qualityRank(best!.resolved.actualQuality) < targetRank)
        )
        if needsCrossPlatform {
            let candidateScripts = autoSwitchApiSource
                ? orderedAll.filter { $0.id == primaryApiId || !disabledFallbackIds.contains($0.id) }
                : [primaryApi]
            let hasUnloadedStandby = candidateScripts.contains {
                if case .ready = getCachedStatus($0.id) { return false }
                return true
            }
            let allowedSources: [String]
            if hasUnloadedStandby {
                allowedSources = SettingsCodec.platformSourceIds.filter { $0 != track.source }
            } else {
                var union: Set<String> = []
                for api in candidateScripts {
                    if case .ready(_, _, let sources) = getCachedStatus(api.id) {
                        for (src, cap) in sources where src != track.source && cap.actions.contains("musicUrl") {
                            union.insert(src)
                        }
                    }
                }
                allowedSources = Array(union)
            }

            if !allowedSources.isEmpty {
                let rawAlts = await findOtherSources(track, allowedSources)
                let orderedAlts = sortOtherSourceMatchesBySourceOrder(rawAlts, sourceOrder: sourceOrder)
                let maxAlts = (best == nil) ? maxCrossPlatformOnError : maxCrossPlatformOnUpgrade
                var probed = 0
                for alt in orderedAlts {
                    if probed >= maxAlts { break }
                    let currentBestRank = best.map { qualityRank($0.resolved.actualQuality) } ?? -1
                    if best != nil && !alt.qualities.isEmpty {
                        let altMaxRank = maxCapabilityQualityRank(alt.qualities.map(\.type))
                        if altMaxRank <= currentBestRank { continue }
                    }
                    probed += 1
                    if try await tryTrackOnCandidates(targetTrack: alt, qualityToRequest: preferredQuality, forceRefreshOverride: forceRefresh) {
                        let win = best!
                        emitTrailSummary(
                            level: win.upgradedQuality ? "info" : "warn",
                            outcome: "\(win.apiName)/\(win.effectiveTrack.source) (\(win.resolved.actualQuality))"
                        )
                        return win
                    }
                }
            }
        }

        // Phase 3: Last-resort 128k fallback on original track if nothing playable was found
        if best == nil && preferredQuality != "128k" {
            if try await tryTrackOnCandidates(targetTrack: track, qualityToRequest: "128k", forceRefreshOverride: true) {
                let win = best!
                emitTrailSummary(level: "warn", outcome: "\(win.apiName)/\(win.effectiveTrack.source) (128k-fallback)")
                return win
            }
        }

        if let win = best {
            if win.switchedApi || win.switchedPlatform || win.upgradedQuality || trail.count > 1 {
                emitTrailSummary(level: "info", outcome: "\(win.apiName)/\(win.effectiveTrack.source) (\(win.resolved.actualQuality))")
            }
            return win
        }
        emitTrailSummary(level: "warn", outcome: "failed")
        throw firstError ?? UserApiError.invalidResolvedURL
    }
}
