import AppKit
import AVFoundation
import Foundation
import MediaPlayer
import XmusicCore

/// Phase 1 audio backend using native `AVPlayer`:
/// - Uses `AVURLAssetHTTPHeaderFieldsKey` for CDN Referer/User-Agent headers
/// - Uses smooth `player.volume` ramping instead of `AVAudioMix` for remote streams
/// - Bridges macOS media keys and Control Center via `MPNowPlayingInfoCenter` / `MPRemoteCommandCenter`
private final class AVPlayerCleanupResources: @unchecked Sendable {
    let player: AVPlayer
    var timeObserver: Any?
    var statusObservation: NSKeyValueObservation?
    var endObserver: NSObjectProtocol?
    var fadeTimer: Timer?
    var remoteCommandTargets: [(MPRemoteCommand, Any)] = []

    init(player: AVPlayer) {
        self.player = player
    }
}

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

    var volume: Float = 1.0 {
        didSet {
            let clamped = min(max(volume, 0.0), 1.0)
            if clamped != volume { volume = clamped }
            if cleanup.fadeTimer == nil && !isPausedByFade {
                player.volume = clamped
            }
        }
    }

    var softPlayPause: Bool = true

    private let player = AVPlayer()
    private let cleanup: AVPlayerCleanupResources
    private var isPausedByFade = false
    private var shouldAutoPlayWhenReady = false
    private var selectedOutputDeviceUID: String?
    private var fadeGeneration: UInt64 = 0
    private var fadeStep: Int = 0
    private var currentTrackInfo: (title: String, artist: String, album: String, duration: Double)?
    private var currentArtwork: MPMediaItemArtwork?
    private var remoteCommandsConfigured = false
    private var loadContinuation: CheckedContinuation<Void, Error>?
    private var loadContinuationItemId: ObjectIdentifier?
    private var loadTimeoutTask: Task<Void, Never>?

    var hasLoadedMedia: Bool {
        guard let item = player.currentItem else { return false }
        if case .failed = state { return false }
        return item.status != .failed && state != .idle
    }

    init(configureRemoteCommands shouldConfigureRemoteCommands: Bool = true) {
        self.cleanup = AVPlayerCleanupResources(player: player)
        player.automaticallyWaitsToMinimizeStalling = true
        player.volume = volume
        installPeriodicObserver()
        if shouldConfigureRemoteCommands {
            configureRemoteCommands()
        }
    }

    deinit {
        cleanup.fadeTimer?.invalidate()
        cleanup.fadeTimer = nil
        cleanup.statusObservation?.invalidate()
        cleanup.statusObservation = nil
        if let endObserver = cleanup.endObserver {
            NotificationCenter.default.removeObserver(endObserver)
            cleanup.endObserver = nil
        }
        if let timeObserver = cleanup.timeObserver {
            cleanup.player.removeTimeObserver(timeObserver)
            cleanup.timeObserver = nil
        }
        for (command, token) in cleanup.remoteCommandTargets {
            command.removeTarget(token)
        }
        cleanup.remoteCommandTargets.removeAll()
        cleanup.player.pause()
        cleanup.player.replaceCurrentItem(with: nil)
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

        let itemId = ObjectIdentifier(item)
        cleanup.endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime,
            object: item,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor in
                guard let self, self.player.currentItem.map(ObjectIdentifier.init) == itemId else { return }
                self.shouldAutoPlayWhenReady = false
                self.state = .ended
                self.updateNowPlayingInfo()
            }
        }

        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
                self.loadContinuation = continuation
                self.loadContinuationItemId = itemId

                self.cleanup.statusObservation = item.observe(\.status, options: [.initial, .new]) { [weak self] observed, _ in
                    Task { @MainActor in
                        guard let self, self.player.currentItem === observed else { return }
                        switch observed.status {
                        case .failed:
                            self.shouldAutoPlayWhenReady = false
                            let err = observed.error ?? NSError(
                                domain: "Xmusic.AVPlayer",
                                code: -1,
                                userInfo: [NSLocalizedDescriptionKey: "Playback failed"]
                            )
                            self.state = .failed(message: err.localizedDescription)
                            self.completePendingLoad(for: itemId, result: .failure(err))
                        case .readyToPlay:
                            let rawDur = observed.duration.seconds
                            if rawDur.isFinite && rawDur > 0 {
                                self.durationSec = rawDur
                            }
                            if self.shouldAutoPlayWhenReady {
                                self.shouldAutoPlayWhenReady = false
                                self.isPausedByFade = false
                                if self.player.rate == 0 {
                                    self.player.play()
                                }
                                if self.softPlayPause {
                                    self.rampVolume(to: self.volume, durationSec: 0.32, pauseAtEnd: false)
                                } else {
                                    self.player.volume = self.volume
                                }
                                self.state = .playing
                            } else if self.state == .buffering && self.player.rate > 0 {
                                self.state = .playing
                            }
                            self.updateNowPlayingInfo()
                            self.completePendingLoad(for: itemId, result: .success(()))
                        default:
                            break
                        }
                    }
                }

                self.loadTimeoutTask?.cancel()
                self.loadTimeoutTask = Task { @MainActor [weak self] in
                    try? await Task.sleep(nanoseconds: 15_000_000_000)
                    guard let self, !Task.isCancelled else { return }
                    let err = NSError(
                        domain: "Xmusic.AVPlayer",
                        code: NSURLErrorTimedOut,
                        userInfo: [NSLocalizedDescriptionKey: "Timed out waiting for stream to become playable"]
                    )
                    if self.loadContinuationItemId == itemId {
                        self.state = .failed(message: err.localizedDescription)
                        self.completePendingLoad(for: itemId, result: .failure(err))
                    }
                }

                self.player.replaceCurrentItem(with: item)
                if autoPlay {
                    self.isPausedByFade = false
                    self.shouldAutoPlayWhenReady = true
                    self.cancelFade()
                    self.player.volume = self.softPlayPause ? 0.0 : self.volume
                    self.player.play()
                    self.updateNowPlayingInfo()
                } else {
                    self.shouldAutoPlayWhenReady = false
                    self.state = .paused
                }
            }
        } onCancel: {
            Task { @MainActor [weak self] in
                guard let self else { return }
                if self.loadContinuationItemId == itemId {
                    self.completePendingLoad(for: itemId, result: .failure(CancellationError()))
                }
            }
        }
    }

    private func completePendingLoad(for itemId: ObjectIdentifier?, result: Result<Void, Error>) {
        if let itemId, let activeId = loadContinuationItemId, itemId != activeId {
            return
        }
        loadTimeoutTask?.cancel()
        loadTimeoutTask = nil
        guard let cont = loadContinuation else { return }
        loadContinuation = nil
        loadContinuationItemId = nil
        switch result {
        case .success:
            cont.resume()
        case .failure(let error):
            cont.resume(throwing: error)
        }
    }

    func updateMetadata(title: String, artist: String, album: String, duration: Double) {
        currentTrackInfo = (title, artist, album, duration)
        if duration > 0 && durationSec <= 0 {
            durationSec = duration
        }
        updateNowPlayingInfo()
    }

    func updateArtwork(_ image: NSImage?) {
        if let image {
            let size = image.size
            currentArtwork = MPMediaItemArtwork(boundsSize: size) { _ in image }
        } else {
            currentArtwork = nil
        }
        updateNowPlayingInfo()
    }

    func play() {
        guard let item = player.currentItem else { return }
        isPausedByFade = false
        cancelFade()
        if item.status != .readyToPlay {
            shouldAutoPlayWhenReady = true
            player.volume = softPlayPause ? 0.0 : volume
            player.play()
            state = .buffering
            updateNowPlayingInfo()
            return
        }
        shouldAutoPlayWhenReady = false
        if softPlayPause {
            player.volume = 0.0
            player.play()
            rampVolume(to: volume, durationSec: 0.32, pauseAtEnd: false)
        } else {
            player.volume = volume
            player.play()
        }
        state = .playing
        updateNowPlayingInfo()
    }

    func pause() {
        pause(allowSoftFade: softPlayPause)
    }

    func pause(allowSoftFade: Bool) {
        guard player.currentItem != nil else { return }
        shouldAutoPlayWhenReady = false
        cancelFade()
        if state == .buffering || !allowSoftFade {
            player.pause()
            player.volume = volume
            isPausedByFade = false
        } else if player.rate > 0 {
            isPausedByFade = true
            rampVolume(to: 0.0, durationSec: 0.26, pauseAtEnd: true)
        } else {
            player.pause()
        }
        state = .paused
        updateNowPlayingInfo()
    }

    func stop() {
        stop(preserveTrackInfo: false)
    }

    func stop(preserveTrackInfo: Bool) {
        stopInternal(resetTrackInfo: !preserveTrackInfo)
        state = .idle
        if !preserveTrackInfo {
            updateNowPlayingInfo()
        }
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
        let normalized = (uid?.isEmpty == false) ? uid : nil
        selectedOutputDeviceUID = normalized
        if let normalized, CoreAudioDeviceManager.resolveDeviceID(forUID: normalized) != nil {
            player.audioOutputDeviceUniqueID = normalized
        } else {
            player.audioOutputDeviceUniqueID = nil
        }
    }

    private func stopInternal(resetTrackInfo: Bool) {
        completePendingLoad(for: nil, result: .failure(CancellationError()))
        cancelFade()
        isPausedByFade = false
        shouldAutoPlayWhenReady = false
        if let endObserver = cleanup.endObserver {
            NotificationCenter.default.removeObserver(endObserver)
            cleanup.endObserver = nil
        }
        cleanup.statusObservation?.invalidate()
        cleanup.statusObservation = nil
        player.pause()
        player.replaceCurrentItem(with: nil)
        currentTimeSec = 0.0
        durationSec = 0.0
        bufferedSec = 0.0
        if resetTrackInfo {
            currentTrackInfo = nil
            currentArtwork = nil
        }
        onProgressChanged?(0.0, 0.0, 0.0)
    }

    private func installPeriodicObserver() {
        let interval = CMTime(seconds: 0.2, preferredTimescale: 600)
        cleanup.timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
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
                        self.shouldAutoPlayWhenReady = false
                        if self.player.volume == 0 && self.volume > 0 && self.cleanup.fadeTimer == nil {
                            if self.softPlayPause {
                                self.rampVolume(to: self.volume, durationSec: 0.18, pauseAtEnd: false)
                            } else {
                                self.player.volume = self.volume
                            }
                        }
                        self.state = .playing
                    }
                }
                self.onProgressChanged?(self.currentTimeSec, self.durationSec, self.bufferedSec)
            }
        }
    }

    private func rampVolume(to target: Float, durationSec: Double, pauseAtEnd: Bool) {
        let steps = 20
        let stepInterval = max(0.01, durationSec / Double(steps))
        let start = player.volume
        let fadingIn = target >= start
        fadeGeneration &+= 1
        let token = fadeGeneration
        fadeStep = 0
        cleanup.fadeTimer?.invalidate()
        let timer = Timer(timeInterval: stepInterval, repeats: true) { [weak self] timer in
            Task { @MainActor in
                guard let self, self.fadeGeneration == token else {
                    timer.invalidate()
                    return
                }
                self.fadeStep += 1
                let t = Float(min(1.0, Double(self.fadeStep) / Double(steps)))
                if fadingIn {
                    self.player.volume = start + (target - start) * (t * t)
                } else {
                    let inv = 1.0 - t
                    self.player.volume = target + (start - target) * (inv * inv)
                }
                if self.fadeStep >= steps {
                    timer.invalidate()
                    self.cleanup.fadeTimer = nil
                    if pauseAtEnd {
                        self.player.pause()
                        self.player.volume = self.volume
                        self.isPausedByFade = false
                    }
                }
            }
        }
        RunLoop.main.add(timer, forMode: .common)
        cleanup.fadeTimer = timer
    }

    private func cancelFade() {
        fadeGeneration &+= 1
        cleanup.fadeTimer?.invalidate()
        cleanup.fadeTimer = nil
    }

    private func configureRemoteCommands() {
        guard !remoteCommandsConfigured else { return }
        remoteCommandsConfigured = true
        let center = MPRemoteCommandCenter.shared()

        let playTarget = center.playCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.play() }
            return .success
        }
        let pauseTarget = center.pauseCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.pause() }
            return .success
        }
        let toggleTarget = center.togglePlayPauseCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.onRemoteTogglePlayPause?() }
            return .success
        }
        let nextTarget = center.nextTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.onRemoteNext?() }
            return .success
        }
        let prevTarget = center.previousTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.onRemotePrevious?() }
            return .success
        }
        let seekTarget = center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let posEvent = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            let target = posEvent.positionTime
            Task { @MainActor in await self?.seek(to: target) }
            return .success
        }
        cleanup.remoteCommandTargets = [
            (center.playCommand, playTarget),
            (center.pauseCommand, pauseTarget),
            (center.togglePlayPauseCommand, toggleTarget),
            (center.nextTrackCommand, nextTarget),
            (center.previousTrackCommand, prevTarget),
            (center.changePlaybackPositionCommand, seekTarget),
        ]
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
        if let currentArtwork {
            dict[MPMediaItemPropertyArtwork] = currentArtwork
        }
        center.nowPlayingInfo = dict
    }
}
