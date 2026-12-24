import AVFoundation
import Foundation
import MediaPlayer
import XmusicCore

/// Phase 1 audio backend using native `AVPlayer`:
/// - Uses `AVURLAssetHTTPHeaderFieldsKey` for CDN Referer/User-Agent headers
/// - Uses smooth `player.volume` ramping instead of `AVAudioMix` for remote streams
/// - Bridges macOS media keys and Control Center via `MPNowPlayingInfoCenter` / `MPRemoteCommandCenter`
@MainActor
final class AVPlayerBackend: AudioPlayerBackend {
    var onStateChanged: ((AudioBackendState) -> Void)?
    var onProgressChanged: ((Double, Double, Double) -> Void)?
    var onRemoteNext: (() -> Void)?
    var onRemotePrevious: (() -> Void)?
    var onRemoteTogglePlayPause: (() -> Void)?

    private(set) var state: AudioBackendState = .idle {
        didSet {
            if oldValue != state {
                onStateChanged?(state)
            }
        }
    }
    private(set) var currentTimeSec: Double = 0.0
    private(set) var durationSec: Double = 0.0
    private(set) var bufferedSec: Double = 0.0

    var volume: Float = 0.8 {
        didSet {
            let clamped = min(max(volume, 0.0), 1.0)
            if clamped != volume { volume = clamped }
            if fadeTimer == nil && !isPausedByFade {
                player.volume = clamped
            }
        }
    }

    var softPlayPause: Bool = true

    private let player = AVPlayer()
    private var timeObserver: Any?
    private var statusObservation: NSKeyValueObservation?
    private var endObserver: NSObjectProtocol?
    private var fadeTimer: Timer?
    private var isPausedByFade = false
    private var currentTrackInfo: (title: String, artist: String, album: String, duration: Double)?
    private var remoteCommandsConfigured = false

    init(configureRemoteCommands shouldConfigureRemoteCommands: Bool = true) {
        player.automaticallyWaitsToMinimizeStalling = true
        player.volume = volume
        installPeriodicObserver()
        if shouldConfigureRemoteCommands {
            configureRemoteCommands()
        }
    }

    func load(_ request: AudioStreamRequest, autoPlay: Bool) async throws {
        stopInternal(resetTrackInfo: false)
        state = .buffering

        let asset: AVURLAsset
        if request.isLocalFile || request.headers.isEmpty {
            asset = AVURLAsset(url: request.url)
        } else {
            asset = AVURLAsset(url: request.url, options: ["AVURLAssetHTTPHeaderFieldsKey": request.headers])
        }
        let item = AVPlayerItem(asset: asset)

        endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime,
            object: item,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in
                self?.state = .ended
                self?.updateNowPlayingInfo()
            }
        }

        statusObservation = item.observe(\.status, options: [.new]) { [weak self] observed, _ in
            Task { @MainActor in
                guard let self else { return }
                switch observed.status {
                case .failed:
                    let msg = observed.error?.localizedDescription ?? "Playback failed"
                    self.state = .failed(message: msg)
                case .readyToPlay:
                    let rawDur = observed.duration.seconds
                    if rawDur.isFinite && rawDur > 0 {
                        self.durationSec = rawDur
                    }
                    if self.state == .buffering && self.player.rate > 0 {
                        self.state = .playing
                    }
                    self.updateNowPlayingInfo()
                default:
                    break
                }
            }
        }

        player.replaceCurrentItem(with: item)
        if autoPlay {
            isPausedByFade = false
            cancelFade()
            if softPlayPause {
                player.volume = 0.0
                player.play()
                rampVolume(to: volume, durationSec: 0.18, pauseAtEnd: false)
            } else {
                player.volume = volume
                player.play()
            }
            state = .playing
            updateNowPlayingInfo()
        } else {
            state = .paused
        }
    }

    func updateMetadata(title: String, artist: String, album: String, duration: Double) {
        currentTrackInfo = (title, artist, album, duration)
        if duration > 0 && durationSec <= 0 {
            durationSec = duration
        }
        updateNowPlayingInfo()
    }

    func play() {
        guard player.currentItem != nil else { return }
        isPausedByFade = false
        cancelFade()
        if softPlayPause {
            player.volume = 0.0
            player.play()
            rampVolume(to: volume, durationSec: 0.18, pauseAtEnd: false)
        } else {
            player.volume = volume
            player.play()
        }
        state = .playing
        updateNowPlayingInfo()
    }

    func pause() {
        guard player.currentItem != nil else { return }
        cancelFade()
        if softPlayPause && player.rate > 0 {
            isPausedByFade = true
            rampVolume(to: 0.0, durationSec: 0.14, pauseAtEnd: true)
        } else {
            player.pause()
        }
        state = .paused
        updateNowPlayingInfo()
    }

    func stop() {
        stopInternal(resetTrackInfo: true)
        state = .idle
        updateNowPlayingInfo()
    }

    func seek(to seconds: Double) async {
        guard player.currentItem != nil else { return }
        let target = CMTime(seconds: max(0.0, seconds), preferredTimescale: 600)
        await player.seek(to: target, toleranceBefore: .zero, toleranceAfter: .zero)
        currentTimeSec = max(0.0, seconds)
        onProgressChanged?(currentTimeSec, durationSec, bufferedSec)
        updateNowPlayingInfo()
    }

    func setOutputDevice(uid: String?) {
        // CoreAudio output device routing arrives with Phase 2 (`CoreAudioEngineBackend`).
        _ = uid
    }

    private func stopInternal(resetTrackInfo: Bool) {
        cancelFade()
        isPausedByFade = false
        if let endObserver {
            NotificationCenter.default.removeObserver(endObserver)
            self.endObserver = nil
        }
        statusObservation?.invalidate()
        statusObservation = nil
        player.pause()
        player.replaceCurrentItem(with: nil)
        currentTimeSec = 0.0
        durationSec = 0.0
        bufferedSec = 0.0
        if resetTrackInfo {
            currentTrackInfo = nil
        }
        onProgressChanged?(0.0, 0.0, 0.0)
    }

    private func installPeriodicObserver() {
        let interval = CMTime(seconds: 0.2, preferredTimescale: 600)
        timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
            Task { @MainActor in
                guard let self else { return }
                let sec = time.seconds
                if sec.isFinite && sec >= 0 {
                    self.currentTimeSec = sec
                }
                if let item = self.player.currentItem {
                    let dur = item.duration.seconds
                    if dur.isFinite && dur > 0 {
                        self.durationSec = dur
                    }
                    if let range = item.loadedTimeRanges.last?.timeRangeValue {
                        let end = range.start.seconds + range.duration.seconds
                        if end.isFinite && end >= 0 {
                            self.bufferedSec = end
                        }
                    }
                    if self.state == .buffering && self.player.rate > 0 && item.isPlaybackLikelyToKeepUp {
                        self.state = .playing
                    }
                }
                self.onProgressChanged?(self.currentTimeSec, self.durationSec, self.bufferedSec)
            }
        }
    }

    private func rampVolume(to target: Float, durationSec: Double, pauseAtEnd: Bool) {
        let steps = 10
        let stepInterval = max(0.01, durationSec / Double(steps))
        let start = player.volume
        var currentStep = 0
        fadeTimer = Timer.scheduledTimer(withTimeInterval: stepInterval, repeats: true) { [weak self] timer in
            Task { @MainActor in
                guard let self else {
                    timer.invalidate()
                    return
                }
                currentStep += 1
                let t = Float(min(1.0, Double(currentStep) / Double(steps)))
                self.player.volume = start + (target - start) * t
                if currentStep >= steps {
                    timer.invalidate()
                    self.fadeTimer = nil
                    if pauseAtEnd {
                        self.player.pause()
                        self.player.volume = self.volume
                        self.isPausedByFade = false
                    }
                }
            }
        }
    }

    private func cancelFade() {
        fadeTimer?.invalidate()
        fadeTimer = nil
    }

    private func configureRemoteCommands() {
        guard !remoteCommandsConfigured else { return }
        remoteCommandsConfigured = true
        let center = MPRemoteCommandCenter.shared()

        center.playCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.play() }
            return .success
        }
        center.pauseCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.pause() }
            return .success
        }
        center.togglePlayPauseCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.onRemoteTogglePlayPause?() }
            return .success
        }
        center.nextTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.onRemoteNext?() }
            return .success
        }
        center.previousTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.onRemotePrevious?() }
            return .success
        }
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let posEvent = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            let target = posEvent.positionTime
            Task { @MainActor in await self?.seek(to: target) }
            return .success
        }
    }

    private func updateNowPlayingInfo() {
        let center = MPNowPlayingInfoCenter.default()
        guard let info = currentTrackInfo else {
            center.nowPlayingInfo = nil
            return
        }
        var dict: [String: Any] = [
            MPMediaItemPropertyTitle: info.title,
            MPMediaItemPropertyArtist: info.artist,
            MPMediaItemPropertyAlbumTitle: info.album,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: currentTimeSec,
            MPNowPlayingInfoPropertyPlaybackRate: state == .playing ? 1.0 : 0.0,
        ]
        let dur = durationSec > 0 ? durationSec : info.duration
        if dur > 0 {
            dict[MPMediaItemPropertyPlaybackDuration] = dur
        }
        center.nowPlayingInfo = dict
    }
}
