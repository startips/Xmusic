import Foundation

public struct EqCustomProfile: Codable, Equatable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var bands: [Int]
    public var bassBoost: Int
    public var loudnessGain: Int
    public var updatedAt: Int64

    public init(id: String, name: String, bands: [Int], bassBoost: Int, loudnessGain: Int, updatedAt: Int64) {
        self.id = id
        self.name = name
        self.bands = bands
        self.bassBoost = bassBoost
        self.loudnessGain = loudnessGain
        self.updatedAt = updatedAt
    }
}

public struct BiquadCoeffs: Equatable, Sendable {
    public let b0: Double
    public let b1: Double
    public let b2: Double
    public let a1: Double
    public let a2: Double
    public let active: Bool

    public static let identity = BiquadCoeffs(b0: 1.0, b1: 0.0, b2: 0.0, a1: 0.0, a2: 0.0, active: false)
}

/// Exact parameter parity with Android `XmusicDspAudioProcessor.kt` & `AudioEffectsRepository.kt`.
public enum DspConfig {
    public static let keyProfiles = "@xmusic_eq_profiles_v1"
    public static let centerFreqsHz: [Int] = [60, 230, 910, 3600, 14000]
    public static let peakingQ: Double = 0.85
    public static let bassShelfHz: Double = 85.0
    public static let bassShelfQ: Double = 0.7071067811865476
    public static let limiterCeiling: Double = 0.96
    public static let fftSize: Int = 1024

    /// Matches Android `AudioEffectsRepository.loudnessGain` upper bound (1200 mB).
    /// Note: `SettingsRepository.kt` permits up to 1500 mB; keep explicit until Android aligns.
    public static let profileMaxLoudnessGainMb: Int = 1200
    public static let settingsMaxLoudnessGainMb: Int = 1500

    public static let builtinPresets: [String: [Int]] = [
        "flat": [0, 0, 0, 0, 0],
        "pop": [-100, 280, 450, 180, -120],
        "rock": [480, 260, -140, 320, 500],
        "classical": [420, 260, -160, 340, 420],
        "jazz": [360, 180, -140, 220, 440],
        "vocal": [-220, 120, 520, 380, 80],
        "bass": [680, 450, 60, -80, -120],
    ]

    public static func clampBands(_ raw: [Int]) -> [Int] {
        (0..<5).map { idx in
            let v = idx < raw.count ? raw[idx] : 0
            return min(max(v, -1500), 1500)
        }
    }

    public static func peakingCoeffs(centerFreqHz: Double, gainMillibels: Int, sampleRate: Double) -> BiquadCoeffs {
        guard sampleRate > 0, abs(gainMillibels) >= 5, centerFreqHz < sampleRate * 0.45 else {
            return .identity
        }
        let gainDb = Double(gainMillibels) / 100.0
        let amp = pow(10.0, gainDb / 40.0)
        let w0 = (2.0 * .pi * centerFreqHz) / sampleRate
        let cosW0 = cos(w0)
        let alpha = sin(w0) / (2.0 * peakingQ)
        let a0 = 1.0 + alpha / amp
        let b1 = (-2.0 * cosW0) / a0
        return BiquadCoeffs(
            b0: (1.0 + alpha * amp) / a0,
            b1: b1,
            b2: (1.0 - alpha * amp) / a0,
            a1: b1,
            a2: (1.0 - alpha / amp) / a0,
            active: true
        )
    }

    public static func lowShelfCoeffs(bassBoostPerMille: Int, sampleRate: Double) -> BiquadCoeffs {
        guard sampleRate > 0, bassBoostPerMille > 0, bassShelfHz < sampleRate * 0.45 else {
            return .identity
        }
        let gainDb = (Double(bassBoostPerMille) / 1000.0) * 9.0
        let amp = pow(10.0, gainDb / 40.0)
        let w0 = (2.0 * .pi * bassShelfHz) / sampleRate
        let cosW0 = cos(w0)
        let sinW0 = sin(w0)
        let twoSqrtAAlpha = 2.0 * sqrt(amp) * (sinW0 / (2.0 * bassShelfQ))
        let a0 = (amp + 1.0) + (amp - 1.0) * cosW0 + twoSqrtAAlpha
        return BiquadCoeffs(
            b0: (amp * ((amp + 1.0) - (amp - 1.0) * cosW0 + twoSqrtAAlpha)) / a0,
            b1: (2.0 * amp * ((amp - 1.0) - (amp + 1.0) * cosW0)) / a0,
            b2: (amp * ((amp + 1.0) - (amp - 1.0) * cosW0 - twoSqrtAAlpha)) / a0,
            a1: (-2.0 * ((amp - 1.0) + (amp + 1.0) * cosW0)) / a0,
            a2: ((amp + 1.0) + (amp - 1.0) * cosW0 - twoSqrtAAlpha) / a0,
            active: true
        )
    }

    /// Serializes custom EQ profiles while preserving local keys like `deviceProfiles`.
    public static func serializeProfilesJSON(existingRaw: String?, profiles: [EqCustomProfile]) throws -> String {
        var root: [String: Any] = [:]
        if let existingRaw,
           let data = existingRaw.data(using: .utf8),
           let parsed = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            root = parsed
        }
        let arr: [[String: Any]] = profiles.map { p in
            [
                "id": p.id,
                "name": p.name,
                "bands": clampBands(p.bands),
                "bassBoost": min(max(p.bassBoost, 0), 1000),
                "loudnessGain": min(max(p.loudnessGain, 0), profileMaxLoudnessGainMb),
                "updatedAt": p.updatedAt,
            ]
        }
        root["customProfiles"] = arr
        let data = try JSONSerialization.data(withJSONObject: root, options: [.sortedKeys])
        return String(decoding: data, as: UTF8.self)
    }

    /// Parses custom EQ profiles from stored or synced JSON object (`{"customProfiles": [...]}`).
    public static func parseCustomProfiles(from root: [String: Any]) -> [EqCustomProfile] {
        guard let arr = root["customProfiles"] as? [[String: Any]] else { return [] }
        return arr.compactMap { obj in
            guard let id = (obj["id"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !id.isEmpty,
                  let name = (obj["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !name.isEmpty else {
                return nil
            }
            let rawBands = (obj["bands"] as? [Any])?.compactMap { ($0 as? NSNumber)?.intValue } ?? []
            let bass = (obj["bassBoost"] as? NSNumber)?.intValue ?? 0
            let loud = (obj["loudnessGain"] as? NSNumber)?.intValue ?? 0
            let updatedAt = (obj["updatedAt"] as? NSNumber)?.int64Value ?? 0
            return EqCustomProfile(
                id: id,
                name: name,
                bands: clampBands(rawBands),
                bassBoost: min(max(bass, 0), 1000),
                loudnessGain: min(max(loud, 0), profileMaxLoudnessGainMb),
                updatedAt: updatedAt
            )
        }
    }

    public static func exportSyncableProfilesObject(existingRaw: String?) -> [String: Any] {
        guard let existingRaw,
              let data = existingRaw.data(using: .utf8),
              let parsed = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return ["customProfiles": []]
        }
        let profiles = parseCustomProfiles(from: parsed)
        let arr: [[String: Any]] = profiles.map { p in
            [
                "id": p.id,
                "name": p.name,
                "bands": clampBands(p.bands),
                "bassBoost": min(max(p.bassBoost, 0), 1000),
                "loudnessGain": min(max(p.loudnessGain, 0), profileMaxLoudnessGainMb),
                "updatedAt": p.updatedAt,
            ]
        }
        return ["customProfiles": arr]
    }
}
