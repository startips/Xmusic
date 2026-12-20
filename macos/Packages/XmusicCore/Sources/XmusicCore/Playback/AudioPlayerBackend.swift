import Foundation

public enum AudioBackendState: Equatable, Sendable {
    case idle
    case buffering
    case playing
    case paused
    case ended
    case failed(message: String)
}

public struct AudioStreamRequest: Equatable, Sendable {
    public let url: URL
    public let headers: [String: String]
    public let isLocalFile: Bool
    public let cacheKey: String?

    public init(url: URL, headers: [String: String] = [:], isLocalFile: Bool = false, cacheKey: String? = nil) {
        self.url = url
        self.headers = headers
        self.isLocalFile = isLocalFile
        self.cacheKey = cacheKey
    }
}

/// Thin abstraction decoupling `PlaybackCoordinator` from Phase 1 (`AVPlayerBackend`)
/// and Phase 2 (`CoreAudioEngineBackend` with 64-bit DSP & 1024-pt FFT).
@MainActor
public protocol AudioPlayerBackend: AnyObject {
    var state: AudioBackendState { get }
    var currentTimeSec: Double { get }
    var durationSec: Double { get }
    var bufferedSec: Double { get }
    var volume: Float { get set }

    func load(_ request: AudioStreamRequest, autoPlay: Bool) async throws
    func play()
    func pause()
    func stop()
    func seek(to seconds: Double) async
    func setOutputDevice(uid: String?)
}
