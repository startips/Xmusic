import Foundation

/// Immutable DSP parameter snapshot mirrored from Android `XmusicDspConfig`.
public struct XmusicDspParameters: Equatable, Sendable {
    public var enabled: Bool
    public var bands: [Int]           // 5 bands in millibels (-1500...1500) at 60/230/910/3600/14000 Hz
    public var bassBoost: Int         // 0...1000 per mille -> 0...9 dB @ 85 Hz low-shelf
    public var loudnessGain: Int      // 0...1500 millibels
    public var volumeNorm: Bool
    public var replayGainDb: Float    // NaN when unavailable (triggers slow RMS AGC fallback)
    public var replayPeak: Float      // NaN when unavailable

    public init(
        enabled: Bool = false,
        bands: [Int] = [0, 0, 0, 0, 0],
        bassBoost: Int = 0,
        loudnessGain: Int = 0,
        volumeNorm: Bool = false,
        replayGainDb: Float = .nan,
        replayPeak: Float = .nan
    ) {
        self.enabled = enabled
        self.bands = DspConfig.clampBands(bands)
        self.bassBoost = min(max(bassBoost, 0), 1000)
        self.loudnessGain = min(max(loudnessGain, 0), DspConfig.settingsMaxLoudnessGainMb)
        self.volumeNorm = volumeNorm
        self.replayGainDb = replayGainDb
        self.replayPeak = replayPeak
    }
}

public struct SpectrumSnapshot: Equatable, Sendable {
    public let bars: [Float]          // 32 normalized log-spaced bars (0...1)
    public let bass: Float
    public let mid: Float
    public let treble: Float

    public static let silent = SpectrumSnapshot(
        bars: Array(repeating: 0, count: 32),
        bass: 0,
        mid: 0,
        treble: 0
    )
}

/// Real-time-safe 1024-pt Radix-2 Hann-windowed FFT spectrum engine.
/// Zero work when `consumerCount == 0`.
public final class AudioSpectrumAnalyzer: @unchecked Sendable {
    public static let fftSize = DspConfig.fftSize // 1024
    public static let barCount = 32
    private static let staleTimeoutNs: UInt64 = 650_000_000

    private let lock = NSLock()
    private var consumerCount = 0
    private var ring = [Float](repeating: 0, count: AudioSpectrumAnalyzer.fftSize)
    private var writeIndex = 0
    private var sampleRate: Double = 44100.0
    private var hasNewAudio = false
    private var lastPushUptimeNs: UInt64 = 0

    private let hannWindow: [Float]
    private var smoothedBars = [Float](repeating: 0, count: AudioSpectrumAnalyzer.barCount)

    public init() {
        let n = Self.fftSize
        var w = [Float](repeating: 0, count: n)
        for i in 0..<n {
            w[i] = 0.5 * (1.0 - cosf(2.0 * Float.pi * Float(i) / Float(n - 1)))
        }
        self.hannWindow = w
    }

    public func registerConsumer() {
        lock.withLock { consumerCount += 1 }
    }

    public func unregisterConsumer() {
        lock.withLock {
            consumerCount = max(0, consumerCount - 1)
            if consumerCount == 0 {
                hasNewAudio = false
                lastPushUptimeNs = 0
                for i in 0..<smoothedBars.count { smoothedBars[i] = 0 }
            }
        }
    }

    public var hasConsumers: Bool {
        lock.withLock { consumerCount > 0 }
    }

    /// Non-blocking consumer check safe for CoreAudio real-time render threads.
    public func hasActiveConsumersTry() -> Bool {
        guard lock.try() else { return false }
        defer { lock.unlock() }
        return consumerCount > 0
    }

    public func reset() {
        lock.withLock {
            for i in 0..<ring.count { ring[i] = 0 }
            for i in 0..<smoothedBars.count { smoothedBars[i] = 0 }
            writeIndex = 0
            hasNewAudio = false
            lastPushUptimeNs = 0
        }
    }

    public func pushMonoSamples(_ samples: UnsafePointer<Float>, count: Int, sampleRate: Double) {
        guard count > 0 else { return }
        guard lock.try() else { return } // Never block real-time audio thread!
        defer { lock.unlock() }
        guard consumerCount > 0 else { return }
        self.sampleRate = max(8000.0, sampleRate)
        let n = Self.fftSize
        let start = max(0, count - n)
        for i in start..<count {
            let s = samples[i]
            ring[writeIndex] = s.isFinite ? s : 0.0
            writeIndex = (writeIndex + 1) & (n - 1)
        }
        hasNewAudio = true
        lastPushUptimeNs = DispatchTime.now().uptimeNanoseconds
    }

    public func pushMonoSample(_ sample: Float, sampleRate: Double) {
        guard lock.try() else { return }
        defer { lock.unlock() }
        guard consumerCount > 0 else { return }
        self.sampleRate = max(8000.0, sampleRate)
        ring[writeIndex] = sample.isFinite ? sample : 0.0
        writeIndex = (writeIndex + 1) & (Self.fftSize - 1)
        hasNewAudio = true
        lastPushUptimeNs = DispatchTime.now().uptimeNanoseconds
    }

    public func sampleSpectrum() -> SpectrumSnapshot {
        let n = Self.fftSize
        var localReal = [Float](repeating: 0, count: n)
        var localImag = [Float](repeating: 0, count: n)
        var localSampleRate = 44100.0
        var active = false
        let nowNs = DispatchTime.now().uptimeNanoseconds

        lock.withLock {
            if hasNewAudio && lastPushUptimeNs > 0 && (nowNs &- lastPushUptimeNs) <= Self.staleTimeoutNs {
                active = true
                localSampleRate = sampleRate
                for i in 0..<n {
                    let idx = (writeIndex + i) & (n - 1)
                    localReal[i] = ring[idx] * hannWindow[i]
                }
            } else {
                hasNewAudio = false
            }
        }

        if !active {
            var decayedCopy: [Float]?
            lock.withLock {
                var anyNonZero = false
                for i in 0..<Self.barCount {
                    smoothedBars[i] *= 0.78
                    if !smoothedBars[i].isFinite || smoothedBars[i] < 0.004 {
                        smoothedBars[i] = 0
                    } else {
                        anyNonZero = true
                    }
                }
                if anyNonZero {
                    decayedCopy = smoothedBars
                }
            }
            guard let decayedCopy else { return .silent }
            return buildSnapshot(from: decayedCopy)
        }

        radix2FFT(real: &localReal, imag: &localImag)

        let half = n / 2
        let nyquist = localSampleRate * 0.5
        let binWidth = nyquist / Double(half)
        // Bin 0 is DC, so start no lower than the first usable bin (matters for Hi-Res sample rates).
        let minFreq = max(32.0, binWidth)
        let maxFreq = min(16_000.0, nyquist * 0.92)
        let logRatio = log(maxFreq / minFreq)
        let normScale = 2.0 / Float(n)

        var rawBars = [Float](repeating: 0, count: Self.barCount)
        for b in 0..<Self.barCount {
            let f0 = minFreq * exp(logRatio * Double(b) / Double(Self.barCount))
            let f1 = minFreq * exp(logRatio * Double(b + 1) / Double(Self.barCount))
            var peak: Float = 0.0
            if f1 - f0 < binWidth {
                // Bars narrower than one FFT bin interpolate between neighbours; otherwise several
                // bass bars would read the same bin and move in lockstep.
                let pos = min(max((f0 * f1).squareRoot() / binWidth, 1.0), Double(half - 1))
                let lower = Int(pos)
                let upper = min(lower + 1, half - 1)
                let frac = Float(pos - Double(lower))
                let magLower = hypotf(localReal[lower], localImag[lower])
                let magUpper = hypotf(localReal[upper], localImag[upper])
                let mag = (magLower + (magUpper - magLower) * frac) * normScale
                if mag.isFinite { peak = mag }
            } else {
                let bin0 = max(1, min(half - 1, Int(f0 / binWidth)))
                let bin1 = max(bin0 + 1, min(half, Int(f1 / binWidth) + 1))
                for k in bin0..<bin1 {
                    let mag = hypotf(localReal[k], localImag[k]) * normScale
                    if mag.isFinite && mag > peak { peak = mag }
                }
            }
            // Convert linear magnitude to perceptual dB scale (-58 dB .. -6 dB -> 0..1)
            let db = 20.0 * log10f(max(peak, 1e-5))
            let normalized = min(max((db + 58.0) / 52.0, 0.0), 1.0)
            rawBars[b] = normalized.isFinite ? normalized : 0.0
        }

        let snapshotBars: [Float] = lock.withLock {
            for b in 0..<Self.barCount {
                let prev = smoothedBars[b].isFinite ? smoothedBars[b] : 0.0
                let normalized = rawBars[b]
                let coeff: Float = normalized > prev ? 0.58 : 0.24
                smoothedBars[b] = prev + (normalized - prev) * coeff
            }
            return smoothedBars
        }

        return buildSnapshot(from: snapshotBars)
    }

    private func buildSnapshot(from bars: [Float]) -> SpectrumSnapshot {
        let bass = bars[0..<6].reduce(0, +) / 6.0
        let mid = bars[6..<18].reduce(0, +) / 12.0
        let treble = bars[18..<32].reduce(0, +) / 14.0
        return SpectrumSnapshot(bars: bars, bass: bass, mid: mid, treble: treble)
    }

    private func radix2FFT(real: inout [Float], imag: inout [Float]) {
        let n = real.count
        var j = 0
        for i in 1..<n {
            var bit = n >> 1
            while (j & bit) != 0 {
                j ^= bit
                bit >>= 1
            }
            j ^= bit
            if i < j {
                real.swapAt(i, j)
                imag.swapAt(i, j)
            }
        }
        var len = 2
        while len <= n {
            let halfLen = len >> 1
            let angle = -2.0 * Float.pi / Float(len)
            let wLenR = cosf(angle)
            let wLenI = sinf(angle)
            var i = 0
            while i < n {
                var wR: Float = 1.0
                var wI: Float = 0.0
                for k in 0..<halfLen {
                    let uR = real[i + k]
                    let uI = imag[i + k]
                    let vR = real[i + k + halfLen] * wR - imag[i + k + halfLen] * wI
                    let vI = real[i + k + halfLen] * wI + imag[i + k + halfLen] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + halfLen] = uR - vR
                    imag[i + k + halfLen] = uI - vI
                    let nextR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextR
                }
                i += len
            }
            len <<= 1
        }
    }
}

/// 64-bit internal / 32-bit float zero-allocation DSP processor mirroring Android `XmusicDspAudioProcessor.kt` 1:1:
/// - 5-band parametric peaking EQ (60 / 230 / 910 / 3600 / 14000 Hz, Q = 0.85)
/// - 85 Hz low-shelf bass boost (Q = 0.7071)
/// - Loudness gain
/// - ReplayGain + slow 1.5s adaptive RMS AGC normalization
/// - Stereo-linked envelope limiter (ceiling = 0.96, 100ms release)
/// - Smooth 35ms wet/dry crossfade + 10ms cosine flush de-click ramp
public final class XmusicDspProcessor: @unchecked Sendable {
    private static let numStages = 6 // 5 peaking bands + 1 bass shelf
    private static let maxChannels = 8
    private static let flushDeclickMs = 10.0
    private static let agcTargetRms = 0.18
    private static let agcSilenceGateSq = 0.004 * 0.004

    private let paramLock = NSLock()
    private var pendingParams = XmusicDspParameters()
    private var configVersion: UInt64 = 1
    private var resetEpoch: UInt64 = 1

    private var appliedConfigVersion: UInt64 = 0
    private var appliedResetEpoch: UInt64 = 0
    private var appliedSampleRate: Double = 0
    private var localEnabled = false
    private var localNormEnabled = false
    private var localReplayGainDb: Float = .nan
    private var localReplayPeak: Float = .nan
    private var loudnessLinear: Double = 1.0
    private var replayGainLinear: Double = 1.0
    private var anyStageActive = false

    private var limiterEnv: Double = 0.0
    private var limiterGain: Double = 1.0
    private var currentNormGain: Double = 1.0
    private var agcRmsSq: Double = agcTargetRms * agcTargetRms

    private var b0 = [Double](repeating: 1.0, count: numStages)
    private var b1 = [Double](repeating: 0.0, count: numStages)
    private var b2 = [Double](repeating: 0.0, count: numStages)
    private var a1 = [Double](repeating: 0.0, count: numStages)
    private var a2 = [Double](repeating: 0.0, count: numStages)
    private var stageActive = [Bool](repeating: false, count: numStages)
    private var z1 = [Double](repeating: 0.0, count: numStages * maxChannels)
    private var z2 = [Double](repeating: 0.0, count: numStages * maxChannels)
    private var frameBuf = [Double](repeating: 0.0, count: maxChannels)
    private var monoScratch = [Float](repeating: 0.0, count: 4096)

    private var wetMix: Float = 0.0
    private var rampTotalFrames: Int = 0
    private var rampFramesDone: Int = 0

    public let spectrum: AudioSpectrumAnalyzer

    public init(spectrum: AudioSpectrumAnalyzer = AudioSpectrumAnalyzer()) {
        self.spectrum = spectrum
    }

    public func updateParameters(_ params: XmusicDspParameters) {
        paramLock.withLock {
            pendingParams = params
            configVersion &+= 1
        }
    }

    public func currentParameters() -> XmusicDspParameters {
        paramLock.withLock { pendingParams }
    }

    /// Requests an audio-thread-safe state reset (delay lines, limiter, AGC, and flush de-click ramp).
    /// Safe to invoke from `@MainActor` while CoreAudio is actively rendering: the actual state mutation
    /// is deferred to the top of `processNonInterleaved(...)` on the render thread via `resetEpoch`.
    public func resetState(sampleRate: Double = 44100.0) {
        _ = sampleRate
        paramLock.withLock {
            resetEpoch &+= 1
        }
        spectrum.reset()
    }

    private func applyResetOnAudioThread(sampleRate: Double, params: XmusicDspParameters) {
        zeroDelayLines()
        appliedConfigVersion = 0
        appliedSampleRate = 0
        localEnabled = params.enabled
        localNormEnabled = params.volumeNorm
        wetMix = params.enabled ? 1.0 : 0.0
        anyStageActive = false
        replayGainLinear = 1.0
        limiterEnv = 0.0
        limiterGain = 1.0
        agcRmsSq = Self.agcTargetRms * Self.agcTargetRms
        currentNormGain = 1.0
        let sr = sampleRate > 0 ? sampleRate : 44100.0
        rampTotalFrames = max(1, Int((sr * Self.flushDeclickMs) / 1000.0))
        rampFramesDone = 0
    }

    /// Processes non-interleaved 32-bit float audio buffers in place (zero allocations on audio thread).
    public func processNonInterleaved(
        channels: [UnsafeMutablePointer<Float>],
        frameCount: Int,
        sampleRate: Double
    ) {
        let chCount = min(channels.count, Self.maxChannels)
        guard chCount > 0, frameCount > 0, sampleRate > 0 else { return }

        rebuildCoeffsIfNeeded(sampleRate: sampleRate)
        let tapSpectrum = spectrum.hasActiveConsumersTry()

        if !localEnabled
            && !localNormEnabled
            && wetMix <= 0.0001
            && abs(currentNormGain - 1.0) < 0.001
            && rampFramesDone >= rampTotalFrames {
            if wetMix > 0.0 {
                wetMix = 0.0
                for s in 0..<Self.numStages { setIdentityStage(s) }
                loudnessLinear = 1.0
                zeroDelayLines()
            }
            currentNormGain = 1.0
            limiterEnv = 0.0
            limiterGain = 1.0
            if tapSpectrum {
                let invCh = 1.0 / Float(chCount)
                let scratchCap = monoScratch.count
                var offset = 0
                while offset < frameCount {
                    let chunk = min(scratchCap, frameCount - offset)
                    for i in 0..<chunk {
                        let f = offset + i
                        var mono: Float = 0.0
                        for c in 0..<chCount {
                            let s = channels[c][f]
                            if s.isFinite { mono += s }
                        }
                        monoScratch[i] = mono * invCh
                    }
                    monoScratch.withUnsafeBufferPointer { ptr in
                        if let base = ptr.baseAddress {
                            spectrum.pushMonoSamples(base, count: chunk, sampleRate: sampleRate)
                        }
                    }
                    offset += chunk
                }
            }
            return
        }

        let targetWet: Float = localEnabled ? 1.0 : 0.0
        let wetStep: Float = 1.0 / max(64.0, Float(sampleRate) * 0.035)
        let invCh = 1.0 / Double(chCount)
        let limReleaseMul = exp(-1.0 / max(1.0, sampleRate * 0.100))
        let agcAlpha = 1.0 - exp(-1.0 / max(1.0, sampleRate * 1.5))
        let fastNormSlew = 1.0 - exp(-1.0 / max(1.0, sampleRate * 0.040))
        let hasReplayGain = localReplayGainDb.isFinite
        var monoCount = 0
        let scratchCap = monoScratch.count

        for f in 0..<frameCount {
            if wetMix < targetWet {
                wetMix = min(targetWet, wetMix + wetStep)
            } else if wetMix > targetWet {
                wetMix = max(targetWet, wetMix - wetStep)
            }

            let env: Double
            if rampFramesDone < rampTotalFrames {
                rampFramesDone += 1
                let p = Double(rampFramesDone) / Double(rampTotalFrames)
                env = 0.5 * (1.0 - cos(.pi * p))
            } else {
                env = 1.0
            }

            let runDsp = wetMix > 0.0001
            var frameSqSum = 0.0

            for c in 0..<chCount {
                let rawX = Double(channels[c][f])
                let x = rawX.isFinite ? rawX : 0.0
                let sample: Double
                if runDsp {
                    var wet = x
                    if anyStageActive {
                        for s in 0..<Self.numStages where stageActive[s] {
                            let idx = s * Self.maxChannels + c
                            var v = b0[s] * wet + z1[idx]
                            let nz1 = b1[s] * wet - a1[s] * v + z2[idx]
                            let nz2 = b2[s] * wet - a2[s] * v
                            if !v.isFinite {
                                z1[idx] = 0.0
                                z2[idx] = 0.0
                                v = 0.0
                            } else {
                                z1[idx] = nz1
                                z2[idx] = nz2
                            }
                            wet = v
                        }
                    }
                    wet *= loudnessLinear
                    sample = x + (wet - x) * Double(wetMix)
                } else {
                    sample = x
                }
                frameBuf[c] = sample
                frameSqSum += sample * sample
            }

            let runNorm = localNormEnabled || abs(currentNormGain - 1.0) > 0.0005
            if runNorm {
                let targetNorm: Double
                if !localNormEnabled {
                    targetNorm = 1.0
                } else if hasReplayGain {
                    targetNorm = replayGainLinear
                } else {
                    let frameSq = frameSqSum * invCh
                    if frameSq > Self.agcSilenceGateSq {
                        agcRmsSq += agcAlpha * (frameSq - agcRmsSq)
                    }
                    let raw = Self.agcTargetRms / sqrt(max(agcRmsSq, 1e-7))
                    targetNorm = min(max(raw, 0.45), 2.0)
                }
                let slew = (!localNormEnabled || hasReplayGain) ? fastNormSlew : agcAlpha
                currentNormGain += slew * (targetNorm - currentNormGain)
                for c in 0..<chCount {
                    frameBuf[c] *= currentNormGain
                }
            } else {
                currentNormGain = 1.0
            }

            if runDsp || runNorm {
                var framePeak = 0.0
                for c in 0..<chCount {
                    let a = abs(frameBuf[c])
                    if a > framePeak { framePeak = a }
                }
                if framePeak > limiterEnv {
                    limiterEnv = framePeak
                } else {
                    limiterEnv = max(framePeak, limiterEnv * limReleaseMul)
                }
                limiterGain = limiterEnv > DspConfig.limiterCeiling ? (DspConfig.limiterCeiling / limiterEnv) : 1.0
                if limiterGain < 0.9999 {
                    for c in 0..<chCount {
                        frameBuf[c] *= limiterGain
                    }
                }
            } else {
                limiterEnv = 0.0
                limiterGain = 1.0
            }

            var monoSum = 0.0
            for c in 0..<chCount {
                var y = frameBuf[c] * env
                if !y.isFinite { y = 0.0 }
                else if y > 1.0 { y = 1.0 }
                else if y < -1.0 { y = -1.0 }
                channels[c][f] = Float(y)
                if tapSpectrum { monoSum += y }
            }
            if tapSpectrum {
                monoScratch[monoCount] = Float(monoSum * invCh)
                monoCount += 1
                if monoCount == scratchCap {
                    monoScratch.withUnsafeBufferPointer { ptr in
                        if let base = ptr.baseAddress {
                            spectrum.pushMonoSamples(base, count: scratchCap, sampleRate: sampleRate)
                        }
                    }
                    monoCount = 0
                }
            }
        }
        if tapSpectrum && monoCount > 0 {
            let pendingCount = monoCount
            monoScratch.withUnsafeBufferPointer { ptr in
                if let base = ptr.baseAddress {
                    spectrum.pushMonoSamples(base, count: pendingCount, sampleRate: sampleRate)
                }
            }
        }
    }

    private func zeroDelayLines() {
        for i in 0..<z1.count {
            z1[i] = 0.0
            z2[i] = 0.0
        }
    }

    private func setIdentityStage(_ s: Int) {
        b0[s] = 1.0
        b1[s] = 0.0
        b2[s] = 0.0
        a1[s] = 0.0
        a2[s] = 0.0
        stageActive[s] = false
    }

    private func rebuildCoeffsIfNeeded(sampleRate: Double) {
        var ver: UInt64 = 0
        var reqReset: UInt64 = 0
        var snap = XmusicDspParameters()
        guard paramLock.try() else { return }
        ver = configVersion
        reqReset = resetEpoch
        let needsReset = appliedResetEpoch != reqReset
        if !needsReset && appliedConfigVersion == ver && appliedSampleRate == sampleRate {
            paramLock.unlock()
            return
        }
        snap = pendingParams
        paramLock.unlock()

        if needsReset {
            applyResetOnAudioThread(sampleRate: sampleRate, params: snap)
            appliedResetEpoch = reqReset
        }

        localNormEnabled = snap.volumeNorm
        localReplayGainDb = snap.replayGainDb
        localReplayPeak = snap.replayPeak
        if localReplayGainDb.isFinite {
            let clampedDb = Double(min(max(localReplayGainDb, -12.0), 6.0))
            var g = pow(10.0, clampedDb / 20.0)
            if localReplayPeak.isFinite && localReplayPeak > 0.01 {
                g = min(g, 0.98 / Double(localReplayPeak))
            }
            replayGainLinear = min(max(g, 0.25), 2.5)
        } else {
            replayGainLinear = 1.0
        }

        if !localEnabled && snap.enabled && wetMix <= 0.001 {
            zeroDelayLines()
        }

        localEnabled = snap.enabled
        appliedSampleRate = sampleRate
        appliedConfigVersion = ver

        if !snap.enabled || sampleRate <= 0 {
            if sampleRate <= 0 || wetMix <= 0.0001 {
                for s in 0..<Self.numStages { setIdentityStage(s) }
                anyStageActive = false
                loudnessLinear = 1.0
            }
            return
        }

        for i in 0..<5 {
            let coeffs = DspConfig.peakingCoeffs(
                centerFreqHz: Double(DspConfig.centerFreqsHz[i]),
                gainMillibels: snap.bands[i],
                sampleRate: sampleRate
            )
            b0[i] = coeffs.b0
            b1[i] = coeffs.b1
            b2[i] = coeffs.b2
            a1[i] = coeffs.a1
            a2[i] = coeffs.a2
            stageActive[i] = coeffs.active
        }

        let shelf = DspConfig.lowShelfCoeffs(bassBoostPerMille: snap.bassBoost, sampleRate: sampleRate)
        b0[5] = shelf.b0
        b1[5] = shelf.b1
        b2[5] = shelf.b2
        a1[5] = shelf.a1
        a2[5] = shelf.a2
        stageActive[5] = shelf.active

        anyStageActive = stageActive.contains(true)
        loudnessLinear = snap.loudnessGain > 0 ? pow(10.0, Double(snap.loudnessGain) / 2000.0) : 1.0
    }
}
