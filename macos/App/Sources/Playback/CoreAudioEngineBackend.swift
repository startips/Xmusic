import AppKit
import AVFoundation
import CoreAudio
import Foundation
import MediaPlayer
import os
import XmusicCore

/// Fixed-capacity Float32 PCM ring buffer transferring decoded frames from background `AVAudioFile` reader
/// to the real-time CoreAudio `AVAudioSourceNode` render thread with zero audio-thread allocations.
private final class PCMRingBuffer: @unchecked Sendable {
    let channelCount: Int
    let capacityFrames: Int
    private let minWakeFrames = 4096
    private var lock = os_unfair_lock()
    private var storage: [[Float]]
    private var readPos: Int = 0
    private var writePos: Int = 0
    private var count: Int = 0
    private var eof: Bool = false
    private var generation: UInt64 = 0
    private var waitingForSpace: Bool = false
    private let spaceSemaphore = DispatchSemaphore(value: 0)

    init(channelCount: Int, capacityFrames: Int = 65_536, generation: UInt64 = 0) {
        self.channelCount = max(1, min(channelCount, 8))
        self.capacityFrames = capacityFrames
        self.generation = generation
        self.storage = (0..<self.channelCount).map { _ in [Float](repeating: 0, count: capacityFrames) }
    }

    func reset(generation: UInt64) {
        os_unfair_lock_lock(&lock)
        readPos = 0
        writePos = 0
        count = 0
        eof = false
        self.generation = generation
        let shouldSignal = waitingForSpace
        waitingForSpace = false
        os_unfair_lock_unlock(&lock)
        if shouldSignal {
            spaceSemaphore.signal()
        }
    }

    func wakeWaiters() {
        os_unfair_lock_lock(&lock)
        let shouldSignal = waitingForSpace
        waitingForSpace = false
        os_unfair_lock_unlock(&lock)
        if shouldSignal {
            spaceSemaphore.signal()
        }
    }

    func markEOF(generation: UInt64) {
        os_unfair_lock_lock(&lock)
        if self.generation == generation {
            eof = true
        }
        os_unfair_lock_unlock(&lock)
    }

    func waitForSpace(minFrames: Int, shouldContinue: () -> Bool) -> Bool {
        while true {
            if !shouldContinue() { return false }
            os_unfair_lock_lock(&lock)
            if (capacityFrames - count) >= minFrames {
                waitingForSpace = false
                os_unfair_lock_unlock(&lock)
                return true
            }
            waitingForSpace = true
            os_unfair_lock_unlock(&lock)
            spaceSemaphore.wait()
        }
    }

    func write(from buffer: AVAudioPCMBuffer, generation: UInt64) -> Int {
        guard let floatData = buffer.floatChannelData else { return 0 }
        let frames = Int(buffer.frameLength)
        guard frames > 0 else { return 0 }
        let srcChannels = Int(buffer.format.channelCount)

        os_unfair_lock_lock(&lock)
        defer { os_unfair_lock_unlock(&lock) }

        guard self.generation == generation else { return -1 }

        let writable = min(frames, capacityFrames - count)
        guard writable > 0 else { return 0 }

        let firstChunk = min(writable, capacityFrames - writePos)
        let secondChunk = writable - firstChunk

        for c in 0..<channelCount {
            let src = floatData[min(c, srcChannels - 1)]
            storage[c].withUnsafeMutableBufferPointer { dst in
                guard let base = dst.baseAddress else { return }
                base.advanced(by: writePos).update(from: src, count: firstChunk)
                if secondChunk > 0 {
                    base.update(from: src.advanced(by: firstChunk), count: secondChunk)
                }
            }
        }
        writePos = (writePos + writable) % capacityFrames
        count += writable
        return writable
    }

    /// Real-time render thread pop: returns `(framesRead, reachedEnd, generation)`.
    func read(into channels: [UnsafeMutablePointer<Float>], frameCount: Int) -> (Int, Bool, UInt64) {
        os_unfair_lock_lock(&lock)
        let readable = min(frameCount, count)
        if readable > 0 {
            let firstChunk = min(readable, capacityFrames - readPos)
            let secondChunk = readable - firstChunk
            let outChannels = min(channels.count, channelCount)
            for c in 0..<outChannels {
                storage[c].withUnsafeBufferPointer { src in
                    guard let base = src.baseAddress else { return }
                    channels[c].update(from: base.advanced(by: readPos), count: firstChunk)
                    if secondChunk > 0 {
                        channels[c].advanced(by: firstChunk).update(from: base, count: secondChunk)
                    }
                }
            }
            readPos = (readPos + readable) % capacityFrames
            count -= readable
        }
        if readable < frameCount {
            for ptr in channels {
                ptr.advanced(by: readable).initialize(repeating: 0, count: frameCount - readable)
            }
        }
        let ended = eof && count == 0 && readable == 0
        let gen = generation
        var shouldSignal = false
        if waitingForSpace && (capacityFrames - count) >= minWakeFrames {
            waitingForSpace = false
            shouldSignal = true
        }
        os_unfair_lock_unlock(&lock)

        if shouldSignal {
            spaceSemaphore.signal()
        }
        return (readable, ended, gen)
    }
}

private final class CoreAudioPlaybackStateBox: @unchecked Sendable {
    private let lock = NSLock()
    var isEnginePlaying = false
    var decodedFramesConsumed: Int64 = 0
    var seekOriginFrames: Int64 = 0
    var decodeGeneration: UInt64 = 0
    var endNotified = false

    // Sample-accurate perceptual fade envelope executed directly on CoreAudio render thread
    var fadeGain: Float = 1.0
    var fadeStartGain: Float = 1.0
    var fadeTargetGain: Float = 1.0
    var fadeTotalFrames: Int = 0
    var fadeElapsedFrames: Int = 0
    var fadePauseOnFinish: Bool = false
    var fadeEpoch: UInt64 = 0

    func withLock<T>(_ body: (CoreAudioPlaybackStateBox) -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body(self)
    }
}

private final class ChannelPointerScratch: @unchecked Sendable {
    var ptrs: [UnsafeMutablePointer<Float>]

    init(capacity: Int) {
        self.ptrs = []
        self.ptrs.reserveCapacity(max(1, capacity))
    }
}

/// Phase 2 audiophile audio engine built on native CoreAudio + `AVAudioEngine`:
/// - Uses `AudioStreamCache` (disk LRU + fast-fail HTTP 400/401/403/404/410/416) for remote streams
/// - Decodes FLAC / ALAC / MP3 / AAC / WAV via native `AVAudioFile` on a dedicated high-priority queue
/// - Runs zero-allocation 64-bit `XmusicDspProcessor` (5-Band EQ, 85Hz Bass Shelf, Loudness, ReplayGain/AGC, Limiter)
///   + live 1024-pt FFT spectrum inside `AVAudioSourceNode`
/// - Supports CoreAudio output device selection (`setOutputDevice(uid:)`)
/// - Falls back seamlessly to `AVPlayerBackend` if an exotic container cannot be opened by `AVAudioFile`.
private final class CoreAudioCleanupResources: @unchecked Sendable {
    let engine: AVAudioEngine
    var progressTimer: Timer?
    var fadeTimer: Timer?
    var configChangeObserver: NSObjectProtocol?
    var deviceMonitor: CoreAudioDeviceMonitor?
    var remoteCommandTargets: [(MPRemoteCommand, Any)] = []
    weak var ringBuffer: PCMRingBuffer?

    init(engine: AVAudioEngine) {
        self.engine = engine
    }
}

@MainActor
final class CoreAudioEngineBackend: AudioPlayerBackend {
    var onStateChanged: ((AudioBackendState) -> Void)?
    var onProgressChanged: ((Double, Double, Double) -> Void)?
    var onOutputDevicesChanged: (() -> Void)?
    var onRemoteNext: (() -> Void)?
    var onRemotePrevious: (() -> Void)?
    var onRemotePlay: (() -> Void)?
    var onRemoteTogglePlayPause: (() -> Void)?
    var onDiagnosticLog: ((LogLevel, String, String) -> Void)?

    private(set) var state: AudioBackendState = .idle {
        didSet {
            if oldValue != state {
                syncProgressTimer()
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
            engine.mainMixerNode.outputVolume = clamped
            fallbackBackend.volume = clamped
        }
    }

    var softPlayPause: Bool = true {
        didSet {
            fallbackBackend.softPlayPause = softPlayPause
        }
    }

    var hasLoadedMedia: Bool {
        if case .failed = state { return false }
        if usingFallback {
            return fallbackBackend.hasLoadedMedia
        }
        return activeFileURL != nil && state != .idle
    }

    let dspProcessor = XmusicDspProcessor()

    /// `AVPlayer` fallback playback bypasses the DSP tap, so the analyzer stays silent there.
    var hasLiveSpectrum: Bool { !usingFallback }

    let streamCache: AudioStreamCache

    private let engine = AVAudioEngine()
    private var sourceNode: AVAudioSourceNode?
    private let fallbackBackend = AVPlayerBackend(configureRemoteCommands: false)
    private var usingFallback = false
    private var isRebuildingGraph = false
    private var selectedOutputDeviceUID: String?
    private var outputRouteTracker = AudioOutputRouteTracker()
    private var loadToken: UInt64 = 0
    private var isPausedByFade = false
    private var fadeGeneration: UInt64 = 0
    private var fadeStep: Int = 0

    private let decodeQueue = DispatchQueue(label: "com.startips.xmusic.coreaudio.decode", qos: .userInteractive)
    private var activeFileURL: URL?
    private var activeFormat: AVAudioFormat?
    private var ringBuffer: PCMRingBuffer?
    private var totalFrames: AVAudioFramePosition = 0
    private var sampleRate: Double = 44100.0

    private let playbackState = CoreAudioPlaybackStateBox()
    private let cleanup: CoreAudioCleanupResources

    private var currentTrackInfo: (title: String, artist: String, album: String, duration: Double)?
    private var currentArtwork: MPMediaItemArtwork?
    private var remoteCommandsConfigured = false

    init(cacheDirectory: URL, maxCacheSizeMb: Int = 1024) {
        self.streamCache = AudioStreamCache(directoryURL: cacheDirectory, maxSizeMb: maxCacheSizeMb)
        self.cleanup = CoreAudioCleanupResources(engine: engine)
        engine.mainMixerNode.outputVolume = volume

        fallbackBackend.onStateChanged = { [weak self] st in
            guard let self, self.usingFallback else { return }
            self.state = st
        }
        fallbackBackend.onProgressChanged = { [weak self] cur, dur, buf in
            guard let self, self.usingFallback else { return }
            self.currentTimeSec = cur
            self.durationSec = dur
            self.bufferedSec = buf
            self.onProgressChanged?(cur, dur, buf)
        }

        cleanup.configChangeObserver = NotificationCenter.default.addObserver(
            forName: .AVAudioEngineConfigurationChange,
            object: engine,
            queue: nil
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                self?.handleEngineConfigurationChange()
            }
        }

        cleanup.deviceMonitor = CoreAudioDeviceMonitor { [weak self] in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.onOutputDevicesChanged?()
                self.handleOutputRouteChangeIfNeeded()
                self.fallbackBackend.setOutputDevice(uid: self.selectedOutputDeviceUID)
                if !self.usingFallback && self.activeFileURL != nil && !self.isRebuildingGraph {
                    self.applySelectedOutputDevice()
                }
            }
        }
        refreshTrackedOutputRoute()

        configureRemoteCommands()
    }

    deinit {
        playbackState.withLock { box in
            box.decodeGeneration &+= 1
            box.isEnginePlaying = false
        }
        cleanup.ringBuffer?.wakeWaiters()
        cleanup.fadeTimer?.invalidate()
        cleanup.fadeTimer = nil
        cleanup.progressTimer?.invalidate()
        cleanup.progressTimer = nil
        cleanup.deviceMonitor?.stop()
        cleanup.deviceMonitor = nil
        if let observer = cleanup.configChangeObserver {
            NotificationCenter.default.removeObserver(observer)
            cleanup.configChangeObserver = nil
        }
        for (command, token) in cleanup.remoteCommandTargets {
            command.removeTarget(token)
        }
        cleanup.remoteCommandTargets.removeAll()
        cleanup.engine.stop()
    }

    func updateDspParameters(_ params: XmusicDspParameters) {
        dspProcessor.updateParameters(params)
    }

    func setOutputDevice(uid: String?) {
        let normalized = (uid?.isEmpty == false) ? uid : nil
        fallbackBackend.setOutputDevice(uid: normalized)
        guard normalized != selectedOutputDeviceUID else { return }
        selectedOutputDeviceUID = normalized
        applySelectedOutputDevice(userInitiated: true)
    }

    func load(_ request: AudioStreamRequest, autoPlay: Bool) async throws {
        stopInternal(resetTrackInfo: false)
        let token = loadToken
        state = .buffering

        let localURL: URL
        if request.isLocalFile {
            localURL = request.url
        } else {
            let cacheKey = request.cacheKey ?? request.url.absoluteString
            do {
                localURL = try await streamCache.fetchAndCache(
                    url: request.url,
                    cacheKey: cacheKey,
                    headers: request.headers
                )
            } catch {
                if error is CancellationError || Task.isCancelled || token != loadToken {
                    throw CancellationError()
                }
                // Propagate fast-fail HTTP and empty/non-audio responses so caller can fallback to 128k or another source.
                if let cacheErr = error as? AudioCacheError {
                    onDiagnosticLog?(.warn, "StreamCache", "Stream cache rejected URL: \(cacheErr.localizedDescription)")
                    switch cacheErr {
                    case .fastFailHTTP, .emptyStream, .invalidAudioContent:
                        throw cacheErr
                    }
                }
                // Ensure CoreAudio engine is stopped before handing off to AVPlayer fallback so both never play simultaneously.
                onDiagnosticLog?(.warn, "AudioEngine", "Stream cache failed (\(error.localizedDescription)); falling back to AVPlayer")
                engine.stop()
                usingFallback = true
                try await fallbackBackend.load(request, autoPlay: autoPlay)
                return
            }
        }

        try Task.checkCancellation()
        guard token == loadToken else {
            throw CancellationError()
        }

        // Open with CoreAudio AVAudioFile; if container unsupported, fall back seamlessly to AVPlayer
        let audioFile: AVAudioFile
        do {
            audioFile = try AVAudioFile(forReading: localURL)
        } catch {
            try Task.checkCancellation()
            guard token == loadToken else {
                throw CancellationError()
            }
            onDiagnosticLog?(.warn, "AudioEngine", "AVAudioFile open failed (\(error.localizedDescription)); falling back to AVPlayer")
            engine.stop()
            usingFallback = true
            let fallbackReq = request.isLocalFile
                ? AudioStreamRequest(url: localURL, isLocalFile: true)
                : AudioStreamRequest(url: request.url, headers: request.headers, isLocalFile: false)
            try await fallbackBackend.load(fallbackReq, autoPlay: autoPlay)
            return
        }

        usingFallback = false
        let fmt = audioFile.processingFormat
        activeFileURL = localURL
        activeFormat = fmt
        totalFrames = audioFile.length
        sampleRate = max(8000.0, fmt.sampleRate)
        durationSec = Double(totalFrames) / sampleRate
        bufferedSec = durationSec
        currentTimeSec = 0.0

        let gen = playbackState.withLock { box -> UInt64 in
            box.decodeGeneration &+= 1
            box.decodedFramesConsumed = 0
            box.seekOriginFrames = 0
            box.endNotified = false
            box.isEnginePlaying = autoPlay
            return box.decodeGeneration
        }

        let ring = PCMRingBuffer(channelCount: Int(fmt.channelCount), generation: gen)
        self.ringBuffer = ring
        cleanup.ringBuffer = ring
        dspProcessor.resetState(sampleRate: sampleRate)

        try rebuildAudioGraph(format: fmt, ring: ring)
        startDecodeLoop(fileURL: localURL, startFrame: 0, ring: ring, generation: gen)

        if autoPlay {
            cancelFade()
            isPausedByFade = false
            engine.mainMixerNode.outputVolume = volume
            configureSampleFade(
                from: softPlayPause ? 0.0 : 1.0,
                to: 1.0,
                durationSec: softPlayPause ? 0.34 : 0.0,
                pauseAtEnd: false
            )
            try startEngineIfNeeded()
            state = .playing
        } else {
            state = .paused
        }
        syncProgressTimer()
        updateNowPlayingInfo()
    }

    func updateMetadata(title: String, artist: String, album: String, duration: Double) {
        currentTrackInfo = (title, artist, album, duration)
        if duration > 0 && durationSec <= 0 {
            durationSec = duration
        }
        fallbackBackend.updateMetadata(title: title, artist: artist, album: album, duration: duration)
        updateNowPlayingInfo()
    }

    func updateArtwork(_ image: NSImage?) {
        if let image {
            let size = image.size
            currentArtwork = MPMediaItemArtwork(boundsSize: size) { _ in image }
        } else {
            currentArtwork = nil
        }
        fallbackBackend.updateArtwork(image)
        updateNowPlayingInfo()
    }

    func play() {
        if usingFallback {
            fallbackBackend.play()
            return
        }
        guard activeFileURL != nil else { return }
        cancelFade()
        let wasFadingOut = isPausedByFade
        isPausedByFade = false
        engine.mainMixerNode.outputVolume = volume
        let startGain: Float = playbackState.withLock { box in
            box.isEnginePlaying = true
            return wasFadingOut ? box.fadeGain : (softPlayPause ? 0.0 : 1.0)
        }
        configureSampleFade(
            from: startGain,
            to: 1.0,
            durationSec: softPlayPause ? 0.34 : 0.0,
            pauseAtEnd: false
        )
        do {
            try startEngineIfNeeded()
        } catch {
            onDiagnosticLog?(.error, "AudioEngine", "Failed to start AVAudioEngine: \(error.localizedDescription)")
        }
        state = .playing
        updateNowPlayingInfo()
    }

    func pause() {
        pause(allowSoftFade: softPlayPause)
    }

    private func pause(allowSoftFade: Bool) {
        if usingFallback {
            fallbackBackend.pause(allowSoftFade: allowSoftFade)
            return
        }
        guard activeFileURL != nil else { return }
        cancelFade()
        if allowSoftFade && engine.isRunning && playbackState.withLock({ $0.isEnginePlaying }) {
            isPausedByFade = true
            state = .paused
            updateNowPlayingInfo()
            let currentGain = playbackState.withLock { $0.fadeGain }
            configureSampleFade(
                from: max(currentGain, 0.02),
                to: 0.0,
                durationSec: 0.28,
                pauseAtEnd: true
            )
        } else {
            isPausedByFade = false
            playbackState.withLock { box in
                box.isEnginePlaying = false
                box.fadeGain = 1.0
                box.fadeTotalFrames = 0
                box.fadePauseOnFinish = false
            }
            engine.pause()
            engine.mainMixerNode.outputVolume = volume
            state = .paused
            updateNowPlayingInfo()
        }
    }

    func stop() {
        stopInternal(resetTrackInfo: true)
        state = .idle
        updateNowPlayingInfo()
    }

    func seek(to seconds: Double) async {
        if usingFallback {
            await fallbackBackend.seek(to: seconds)
            return
        }
        guard let fileURL = activeFileURL, let ring = ringBuffer else { return }
        let clampedSec = min(max(0.0, seconds), max(0.0, durationSec))
        let targetFrame = AVAudioFramePosition(clampedSec * sampleRate)

        let gen = playbackState.withLock { box -> UInt64 in
            box.decodeGeneration &+= 1
            box.seekOriginFrames = Int64(targetFrame)
            box.decodedFramesConsumed = 0
            box.endNotified = false
            return box.decodeGeneration
        }
        ring.reset(generation: gen)
        dspProcessor.resetState(sampleRate: sampleRate)
        currentTimeSec = clampedSec
        onProgressChanged?(currentTimeSec, durationSec, bufferedSec)
        updateNowPlayingInfo()
        startDecodeLoop(fileURL: fileURL, startFrame: targetFrame, ring: ring, generation: gen)
    }

    // MARK: - CoreAudio Graph & Real-Time Render

    private func handleEngineConfigurationChange() {
        guard !isRebuildingGraph,
              !usingFallback,
              activeFileURL != nil,
              let fmt = activeFormat,
              let ring = ringBuffer else {
            return
        }
        let wasEnginePlaying = playbackState.withLock { $0.isEnginePlaying }
        let wasPlayingState = state == .playing
        let wasPausedByFade = isPausedByFade
        let deviceRemoved = refreshTrackedOutputRoute()
        let shouldResume = AudioOutputRouteTracker.shouldResumeAfterConfigurationChange(
            isPlayingState: wasPlayingState,
            isEnginePlaying: wasEnginePlaying,
            isPausedByFade: wasPausedByFade,
            deviceRemoved: deviceRemoved
        )
        do {
            try rebuildAudioGraph(format: fmt, ring: ring)
            if deviceRemoved {
                if wasPlayingState || wasPausedByFade || wasEnginePlaying {
                    onDiagnosticLog?(.info, "AudioRoute", "Output device removed during configuration change; pausing playback")
                    pause(allowSoftFade: false)
                }
            } else if shouldResume {
                try startEngineIfNeeded()
                syncProgressTimer()
            } else if wasPausedByFade || wasEnginePlaying {
                // Finish any in-flight soft pause immediately so the rebuilt graph never resumes audio.
                pause(allowSoftFade: false)
            }
        } catch {
            isPausedByFade = false
            playbackState.withLock { $0.isEnginePlaying = false }
            state = .paused
        }
    }

    private func rebuildAudioGraph(format: AVAudioFormat, ring: PCMRingBuffer) throws {
        isRebuildingGraph = true
        defer { isRebuildingGraph = false }
        engine.stop()
        if let oldNode = sourceNode {
            engine.detach(oldNode)
            sourceNode = nil
        }

        let dsp = self.dspProcessor
        let sr = format.sampleRate
        let chCount = Int(format.channelCount)
        let stateBox = self.playbackState
        let channelScratch = ChannelPointerScratch(capacity: chCount)

        let node = AVAudioSourceNode(format: format) { [weak self] _, _, frameCount, audioBufferList -> OSStatus in
            let abl = UnsafeMutableAudioBufferListPointer(audioBufferList)
            let frames = Int(frameCount)
            channelScratch.ptrs.removeAll(keepingCapacity: true)
            for i in 0..<min(abl.count, chCount) {
                if let ptr = abl[i].mData?.assumingMemoryBound(to: Float.self) {
                    channelScratch.ptrs.append(ptr)
                }
            }
            guard !channelScratch.ptrs.isEmpty else { return noErr }

            let playing = stateBox.withLock { $0.isEnginePlaying }
            if !playing {
                for ptr in channelScratch.ptrs {
                    ptr.initialize(repeating: 0, count: frames)
                }
                return noErr
            }

            let (readFrames, reachedEnd, ringGen) = ring.read(into: channelScratch.ptrs, frameCount: frames)
            if readFrames > 0 {
                dsp.processNonInterleaved(channels: channelScratch.ptrs, frameCount: frames, sampleRate: sr)
                let fadeFinishedEpoch: UInt64? = stateBox.withLock { box in
                    if box.decodeGeneration == ringGen {
                        box.decodedFramesConsumed += Int64(readFrames)
                    }
                    // Apply sample-accurate perceptual quadratic fade envelope directly to PCM samples
                    if box.fadeTotalFrames > 0 {
                        let startG = box.fadeStartGain
                        let targetG = box.fadeTargetGain
                        let total = box.fadeTotalFrames
                        let fadingIn = targetG >= startG
                        var elapsed = box.fadeElapsedFrames
                        var lastGain = box.fadeGain
                        for f in 0..<frames {
                            let t = min(1.0, Float(elapsed) / Float(max(1, total)))
                            let shaped: Float
                            if fadingIn {
                                // Smooth perceptual swell from silence (t^2)
                                shaped = startG + (targetG - startG) * (t * t)
                            } else {
                                // Smooth perceptual decay into silence ((1 - t)^2)
                                let inv = 1.0 - t
                                shaped = targetG + (startG - targetG) * (inv * inv)
                            }
                            lastGain = shaped
                            for ptr in channelScratch.ptrs {
                                ptr[f] *= shaped
                            }
                            if elapsed < total {
                                elapsed += 1
                            }
                        }
                        box.fadeElapsedFrames = elapsed
                        box.fadeGain = lastGain
                        if elapsed >= total {
                            box.fadeGain = targetG
                            box.fadeTotalFrames = 0
                            if box.fadePauseOnFinish {
                                box.fadePauseOnFinish = false
                                box.isEnginePlaying = false
                                return box.fadeEpoch
                            }
                        }
                    } else if box.fadeGain < 0.9999 {
                        let g = box.fadeGain
                        for ptr in channelScratch.ptrs {
                            for f in 0..<frames {
                                ptr[f] *= g
                            }
                        }
                    }
                    return nil
                }
                if let epoch = fadeFinishedEpoch {
                    Task { @MainActor [weak self] in
                        self?.completeSampleFadePause(epoch: epoch)
                    }
                }
            }
            if reachedEnd {
                let shouldNotify = stateBox.withLock { box -> Bool in
                    guard !box.endNotified, box.decodeGeneration == ringGen else { return false }
                    box.endNotified = true
                    box.isEnginePlaying = false
                    return true
                }
                if shouldNotify {
                    Task { @MainActor [weak self] in
                        self?.handlePlaybackEnded(generation: ringGen)
                    }
                }
            }
            return noErr
        }

        engine.attach(node)
        engine.connect(node, to: engine.mainMixerNode, format: format)
        engine.mainMixerNode.outputVolume = volume
        sourceNode = node
        if selectedOutputDeviceUID != nil {
            applySelectedOutputDevice()
        }
        refreshTrackedOutputRoute()
        engine.prepare()
    }

    private func applySelectedOutputDevice(userInitiated: Bool = false) {
        let prevRebuilding = isRebuildingGraph
        isRebuildingGraph = true
        defer { isRebuildingGraph = prevRebuilding }
        guard let outputUnit = engine.outputNode.audioUnit else {
            refreshTrackedOutputRoute(userInitiated: userInitiated)
            return
        }
        let targetID: AudioDeviceID?
        if let uid = selectedOutputDeviceUID, !uid.isEmpty {
            targetID = CoreAudioDeviceManager.resolveDeviceID(forUID: uid) ?? CoreAudioDeviceManager.defaultOutputDeviceID()
        } else {
            targetID = CoreAudioDeviceManager.defaultOutputDeviceID()
        }
        guard var devID = targetID else {
            refreshTrackedOutputRoute(userInitiated: userInitiated)
            return
        }
        let wasRunning = engine.isRunning
        let shouldRestart = wasRunning && state == .playing && !isPausedByFade
        if wasRunning { engine.pause() }
        AudioUnitSetProperty(
            outputUnit,
            kAudioOutputUnitProperty_CurrentDevice,
            kAudioUnitScope_Global,
            0,
            &devID,
            UInt32(MemoryLayout<AudioDeviceID>.size)
        )
        if shouldRestart {
            try? engine.start()
        }
        refreshTrackedOutputRoute(userInitiated: userInitiated)
    }

    /// Resolves the output device currently in use: the user-selected device when present,
    /// otherwise the system default output device.
    private func activeOutputUID(in devices: [AudioOutputDeviceInfo]) -> String? {
        if let selected = selectedOutputDeviceUID, !selected.isEmpty,
           let match = devices.first(where: { $0.uid == selected }) {
            return match.uid
        }
        if let defaultID = CoreAudioDeviceManager.defaultOutputDeviceID(),
           let match = devices.first(where: { $0.deviceID == defaultID }) {
            return match.uid
        }
        return nil
    }

    /// Re-evaluates the active output device and returns `true` if the previously active
    /// device disappeared from CoreAudio's device list.
    @discardableResult
    private func refreshTrackedOutputRoute(
        devices: [AudioOutputDeviceInfo]? = nil,
        userInitiated: Bool = false
    ) -> Bool {
        let current = devices ?? CoreAudioDeviceManager.listOutputDevices()
        let currentActive = activeOutputUID(in: current)
        return outputRouteTracker.update(
            activeUID: currentActive,
            availableUIDs: Set(current.map(\.uid)),
            userInitiated: userInitiated
        )
    }

    /// Called from CoreAudio device-change notifications. Pauses active playback when the
    /// device that was in use has been unplugged or disconnected.
    private func handleOutputRouteChangeIfNeeded() {
        let previous = outputRouteTracker.activeUID
        guard refreshTrackedOutputRoute() else { return }
        let isActive = state == .playing || isPausedByFade || (usingFallback && fallbackBackend.state == .playing)
        onDiagnosticLog?(
            .info,
            "AudioRoute",
            "Output device removed (prev=\(previous ?? "?"), active=\(outputRouteTracker.activeUID ?? "?")); "
                + (isActive ? "pausing playback immediately" : "playback not active")
        )
        if isActive {
            pause(allowSoftFade: false)
        }
    }

    private func startEngineIfNeeded() throws {
        if !engine.isRunning {
            try engine.start()
        }
    }

    private func startDecodeLoop(
        fileURL: URL,
        startFrame: AVAudioFramePosition,
        ring: PCMRingBuffer,
        generation: UInt64
    ) {
        let stateBox = self.playbackState
        decodeQueue.async { [weak self] in
            guard stateBox.withLock({ $0.decodeGeneration }) == generation else { return }
            let file: AVAudioFile
            do {
                file = try AVAudioFile(forReading: fileURL)
            } catch {
                let msg = error.localizedDescription
                Task { @MainActor [weak self] in
                    self?.handleDecodeFailure(generation: generation, message: msg)
                }
                return
            }
            let fmt = file.processingFormat
            let clampedStart = min(max(0, startFrame), file.length)
            file.framePosition = clampedStart
            let chunkFrames: AVAudioFrameCount = 4096
            guard let pcmBuf = AVAudioPCMBuffer(pcmFormat: fmt, frameCapacity: chunkFrames) else {
                Task { @MainActor [weak self] in
                    self?.handleDecodeFailure(generation: generation, message: "Failed to allocate PCM decode buffer")
                }
                return
            }

            while true {
                if stateBox.withLock({ $0.decodeGeneration }) != generation { return }
                if file.framePosition >= file.length {
                    ring.markEOF(generation: generation)
                    return
                }

                let hasSpace = ring.waitForSpace(minFrames: Int(chunkFrames)) {
                    stateBox.withLock { $0.decodeGeneration } == generation
                }
                if !hasSpace { return }

                do {
                    pcmBuf.frameLength = 0
                    try file.read(into: pcmBuf, frameCount: chunkFrames)
                    if stateBox.withLock({ $0.decodeGeneration }) != generation { return }
                    if pcmBuf.frameLength == 0 {
                        ring.markEOF(generation: generation)
                        return
                    }
                    let written = ring.write(from: pcmBuf, generation: generation)
                    if written < 0 { return }
                } catch {
                    if stateBox.withLock({ $0.decodeGeneration }) == generation {
                        let nearEnd = file.length > 0 && Double(file.framePosition) / Double(file.length) >= 0.98
                        if nearEnd {
                            ring.markEOF(generation: generation)
                        } else {
                            let msg = error.localizedDescription
                            Task { @MainActor [weak self] in
                                self?.handleDecodeFailure(generation: generation, message: msg)
                            }
                        }
                    }
                    return
                }
            }
        }
    }

    private func handleDecodeFailure(generation: UInt64, message: String) {
        guard !usingFallback else { return }
        guard playbackState.withLock({ $0.decodeGeneration }) == generation else { return }
        cancelFade()
        isPausedByFade = false
        playbackState.withLock { $0.isEnginePlaying = false }
        engine.pause()
        onDiagnosticLog?(.error, "AudioDecode", "Audio decode error: \(message)")
        state = .failed(message: message)
        updateNowPlayingInfo()
    }

    private func configureSampleFade(from startGain: Float, to targetGain: Float, durationSec: Double, pauseAtEnd: Bool) {
        let clampedStart = min(max(startGain, 0.0), 1.0)
        let clampedTarget = min(max(targetGain, 0.0), 1.0)
        let totalFrames = durationSec > 0.005 ? max(1, Int(sampleRate * durationSec)) : 0
        playbackState.withLock { box in
            box.fadeEpoch &+= 1
            box.fadeStartGain = clampedStart
            box.fadeTargetGain = clampedTarget
            box.fadeGain = totalFrames > 0 ? clampedStart : clampedTarget
            box.fadeTotalFrames = totalFrames
            box.fadeElapsedFrames = 0
            box.fadePauseOnFinish = pauseAtEnd && totalFrames > 0
        }
    }

    private func completeSampleFadePause(epoch: UInt64) {
        let isCurrent = playbackState.withLock { $0.fadeEpoch == epoch }
        guard isCurrent, isPausedByFade else { return }
        isPausedByFade = false
        engine.pause()
        playbackState.withLock { box in
            box.fadeGain = 1.0
            box.fadeTotalFrames = 0
            box.fadePauseOnFinish = false
        }
    }

    private func cancelFade() {
        fadeGeneration &+= 1
        cleanup.fadeTimer?.invalidate()
        cleanup.fadeTimer = nil
        playbackState.withLock { box in
            box.fadeEpoch &+= 1
            box.fadePauseOnFinish = false
        }
    }

    private func handlePlaybackEnded(generation: UInt64) {
        guard !usingFallback else { return }
        guard playbackState.withLock({ $0.decodeGeneration }) == generation else { return }
        engine.pause()
        currentTimeSec = durationSec
        onProgressChanged?(currentTimeSec, durationSec, bufferedSec)
        state = .ended
        updateNowPlayingInfo()
    }

    private func stopInternal(resetTrackInfo: Bool) {
        loadToken &+= 1
        cancelFade()
        isPausedByFade = false
        fallbackBackend.stop(preserveTrackInfo: !resetTrackInfo)
        usingFallback = false
        let nextGen = playbackState.withLock { box -> UInt64 in
            box.decodeGeneration &+= 1
            box.isEnginePlaying = false
            box.decodedFramesConsumed = 0
            box.seekOriginFrames = 0
            box.endNotified = false
            return box.decodeGeneration
        }
        engine.stop()
        engine.mainMixerNode.outputVolume = volume
        ringBuffer?.reset(generation: nextGen)
        dspProcessor.spectrum.reset()
        activeFileURL = nil
        currentTimeSec = 0.0
        durationSec = 0.0
        bufferedSec = 0.0
        if resetTrackInfo {
            currentTrackInfo = nil
            currentArtwork = nil
        }
        syncProgressTimer()
        onProgressChanged?(0.0, 0.0, 0.0)
    }

    private func syncProgressTimer() {
        if state == .playing && !usingFallback {
            guard cleanup.progressTimer == nil else { return }
            cleanup.progressTimer = Timer.scheduledTimer(withTimeInterval: 0.15, repeats: true) { [weak self] _ in
                Task { @MainActor in
                    guard let self, !self.usingFallback else { return }
                    let (playing, frames) = self.playbackState.withLock {
                        ($0.isEnginePlaying, $0.seekOriginFrames + $0.decodedFramesConsumed)
                    }
                    guard playing, self.sampleRate > 0 else { return }
                    let sec = min(self.durationSec, Double(frames) / self.sampleRate)
                    self.currentTimeSec = sec
                    self.onProgressChanged?(sec, self.durationSec, self.bufferedSec)
                }
            }
        } else {
            cleanup.progressTimer?.invalidate()
            cleanup.progressTimer = nil
        }
    }

    private func configureRemoteCommands() {
        guard !remoteCommandsConfigured else { return }
        remoteCommandsConfigured = true
        let center = MPRemoteCommandCenter.shared()

        let playTarget = center.playCommand.addTarget { [weak self] _ in
            Task { @MainActor in
                if let self, let onRemotePlay = self.onRemotePlay {
                    onRemotePlay()
                } else {
                    self?.play()
                }
            }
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
