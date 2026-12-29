import AppKit
import Metal
import MetalKit
import simd
import SwiftUI
import XmusicCore

/// 160-byte aligned uniform block matching `FluidUniforms` in `FluidBg.metal`.
struct FluidUniforms {
    var resolutionAndTime: SIMD4<Float>
    var baseColor: SIMD4<Float>
    var orb0: SIMD4<Float>
    var orb1: SIMD4<Float>
    var orb2: SIMD4<Float>
    var orb3: SIMD4<Float>
    var col0: SIMD4<Float>
    var col1: SIMD4<Float>
    var col2: SIMD4<Float>
    var col3: SIMD4<Float>
}

struct FluidPaletteColors: Equatable, Sendable {
    var base: SIMD4<Float>
    var orbs: [SIMD4<Float>]

    static func defaultForSeed(_ seed: XmusicCore.RGBColor) -> FluidPaletteColors {
        let base = SIMD4<Float>(
            Float(0.082 + seed.r * 0.04),
            Float(0.086 + seed.g * 0.04),
            Float(0.092 + seed.b * 0.05),
            1.0
        )
        let r = Float(seed.r), g = Float(seed.g), b = Float(seed.b)
        return FluidPaletteColors(
            base: base,
            orbs: [
                SIMD4<Float>(r, g, b, 0.42),
                SIMD4<Float>(min(1, r * 0.72 + 0.14), min(1, g * 0.85 + 0.10), min(1, b * 1.15 + 0.12), 0.34),
                SIMD4<Float>(min(1, r * 0.55 + 0.22), min(1, g * 0.55 + 0.12), min(1, b * 0.90 + 0.25), 0.30),
                SIMD4<Float>(r * 0.50, g * 0.58, b * 0.65, 0.26),
            ]
        )
    }
}

/// 120Hz Banding-Free Metal 4-Orb Fluid Background View ported from Android `FluidBgView.kt`.
/// - Uses non-sRGB `.bgra8Unorm` pixel format per `DESIGN.md` to avoid grey blending washout.
/// - Automatically pauses rendering (`mtkView.isPaused = true`) when paused, window occluded,
///   minimized, Low Power Mode, or Reduce Motion — guaranteeing zero idle GPU/CPU burn.
struct FluidBgMetalView: View {
    @MainActor private static let sharedMetalDevice: (any MTLDevice)? = MTLCreateSystemDefaultDevice()

    /// Pre-compiles the Metal shader library & render pipeline asynchronously off the main thread
    /// so opening Now Playing has zero first-frame hitch.
    @MainActor
    static func prewarm() {
        guard let device = sharedMetalDevice else { return }
        FluidMetalPipelineCache.shared.prewarm(device: device, pixelFormat: .bgra8Unorm)
    }

    let colors: FluidPaletteColors
    let isPlaying: Bool
    /// `false` while the hosting page is hidden, so window resizes do not redraw an invisible backdrop.
    var isVisible: Bool = true
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        if let device = Self.sharedMetalDevice {
            FluidMTKViewRepresentable(
                device: device,
                colors: colors,
                isPlaying: isPlaying,
                isVisible: isVisible,
                reduceMotion: reduceMotion
            )
        } else {
            // Headless VM / no-Metal fallback
            ZStack {
                Color(
                    red: Double(colors.base.x),
                    green: Double(colors.base.y),
                    blue: Double(colors.base.z)
                )
                if let c0 = colors.orbs.first {
                    RadialGradient(
                        colors: [
                            Color(red: Double(c0.x), green: Double(c0.y), blue: Double(c0.z), opacity: Double(c0.w)),
                            .clear,
                        ],
                        center: .topLeading,
                        startRadius: 20,
                        endRadius: 540
                    )
                }
            }
        }
    }
}

private struct FluidMTKViewRepresentable: NSViewRepresentable {
    let device: any MTLDevice
    let colors: FluidPaletteColors
    let isPlaying: Bool
    let isVisible: Bool
    let reduceMotion: Bool

    func makeCoordinator() -> FluidMetalCoordinator {
        FluidMetalCoordinator()
    }

    func makeNSView(context: Context) -> MTKView {
        let mtkView = MTKView()
        mtkView.device = device
        // Explicitly non-sRGB `.bgra8Unorm` so sRGB-space orb blending matches Android AGSL without washout.
        mtkView.colorPixelFormat = .bgra8Unorm
        mtkView.framebufferOnly = true
        mtkView.enableSetNeedsDisplay = false
        mtkView.preferredFramesPerSecond = 60
        mtkView.clearColor = MTLClearColor(red: 0.082, green: 0.086, blue: 0.090, alpha: 1.0)
        context.coordinator.attach(to: mtkView)
        context.coordinator.update(colors: colors, isPlaying: isPlaying, isVisible: isVisible, reduceMotion: reduceMotion)
        return mtkView
    }

    func updateNSView(_ nsView: MTKView, context: Context) {
        context.coordinator.update(colors: colors, isPlaying: isPlaying, isVisible: isVisible, reduceMotion: reduceMotion)
    }

    static func dismantleNSView(_ nsView: MTKView, coordinator: FluidMetalCoordinator) {
        coordinator.detach()
    }
}

@MainActor
final class FluidMetalCoordinator: NSObject, MTKViewDelegate {
    private static let transitionDurationSec: Double = 0.76
    private static let fallbackShaderSource = """
    #include <metal_stdlib>
    using namespace metal;
    struct FluidVertexOut { float4 position [[position]]; };
    struct FluidUniforms {
        float4 resolutionAndTime;
        float4 baseColor;
        float4 orb0; float4 orb1; float4 orb2; float4 orb3;
        float4 col0; float4 col1; float4 col2; float4 col3;
    };
    vertex FluidVertexOut fluidBgVertex(uint vid [[vertex_id]]) {
        constexpr float2 pos[3] = { float2(-1,-1), float2(3,-1), float2(-1,3) };
        FluidVertexOut o; o.position = float4(pos[vid], 0, 1); return o;
    }
    static inline float ign(float2 p) { return fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715)))); }
    static inline float3 blendOrb(float3 bg, float2 p, float4 orb, float4 col) {
        float d = length(p - orb.xy) / max(orb.z, 1.0);
        float alpha = clamp(col.a * (1.0 - smoothstep(0.0, 1.0, d)) * orb.w, 0.0, 1.0);
        return mix(bg, col.rgb, alpha);
    }
    fragment half4 fluidBgFragment(FluidVertexOut in [[stage_in]], constant FluidUniforms &u [[buffer(0)]]) {
        float2 fc = in.position.xy;
        float2 sr = max(u.resolutionAndTime.xy, float2(1.0));
        float t = u.resolutionAndTime.z;
        float2 uv = fc / sr;
        float md = max(sr.x, sr.y);
        float w1 = sin(uv.y * 3.1 + t * 0.45 + cos(uv.x * 2.3 - t * 0.32));
        float w2 = cos(uv.x * 2.9 - t * 0.38 + sin(uv.y * 2.5 + t * 0.27));
        float2 p = fc + (md * 0.038) * float2(w1, w2);
        float3 rgb = u.baseColor.rgb;
        rgb = blendOrb(rgb, p, u.orb0, u.col0);
        rgb = blendOrb(rgb, p, u.orb1, u.col1);
        rgb = blendOrb(rgb, p, u.orb2, u.col2);
        rgb = blendOrb(rgb, p, u.orb3, u.col3);
        rgb = clamp(rgb + (ign(fc) - 0.5) * (3.0 / 255.0), 0.0, 1.0);
        return half4(half3(rgb), half(1.0));
    }
    """

    private weak var mtkView: MTKView?
    private var commandQueue: MTLCommandQueue?
    private var pipelineState: MTLRenderPipelineState?
    private var observers: [NSObjectProtocol] = []

    private var startColors = FluidPaletteColors.defaultForSeed(XmusicThemeSeeds.defaultSeedColor)
    private var targetColors = FluidPaletteColors.defaultForSeed(XmusicThemeSeeds.defaultSeedColor)
    private var currentColors = FluidPaletteColors.defaultForSeed(XmusicThemeSeeds.defaultSeedColor)
    private var hasInitialColors = false
    private var transitionActive = false
    private var transitionStartSec: Double = 0.0

    private var isPlaying = false
    private var reduceMotion = false
    private var isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
    private var isWindowVisible = true
    private var isPageVisible = true

    private var accumulatedPhaseSec: Double = 0.0
    private var lastFrameSec: Double = 0.0

    func attach(to view: MTKView) {
        mtkView = view
        view.delegate = self

        if let device = view.device {
            let cached = FluidMetalPipelineCache.shared.resources(
                for: device,
                pixelFormat: view.colorPixelFormat,
                fallbackSource: Self.fallbackShaderSource
            )
            commandQueue = cached.commandQueue
            pipelineState = cached.pipelineState
        }

        let nc = NotificationCenter.default
        observers.append(nc.addObserver(forName: NSWindow.didChangeOcclusionStateNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.refreshWindowVisibility() }
        })
        observers.append(nc.addObserver(forName: NSWindow.didMiniaturizeNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.refreshWindowVisibility() }
        })
        observers.append(nc.addObserver(forName: NSWindow.didDeminiaturizeNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.refreshWindowVisibility() }
        })
        observers.append(nc.addObserver(forName: .NSProcessInfoPowerStateDidChange, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in
                self?.isLowPower = ProcessInfo.processInfo.isLowPowerModeEnabled
                self?.syncPauseState(drawOneFrame: false)
            }
        })
        refreshWindowVisibility()
    }

    func detach() {
        for obs in observers {
            NotificationCenter.default.removeObserver(obs)
        }
        observers.removeAll()
        mtkView?.isPaused = true
        mtkView?.delegate = nil
        mtkView = nil
    }

    func update(colors: FluidPaletteColors, isPlaying: Bool, isVisible: Bool, reduceMotion: Bool) {
        let becameVisible = isVisible && !isPageVisible
        isPageVisible = isVisible
        self.isPlaying = isPlaying
        self.reduceMotion = reduceMotion
        let normalized = normalizeColors(colors)

        if !hasInitialColors {
            hasInitialColors = true
            startColors = normalized
            targetColors = normalized
            currentColors = normalized
            syncPauseState(drawOneFrame: true)
            return
        }

        if targetColors != normalized {
            startColors = currentColors
            targetColors = normalized
            transitionStartSec = CACurrentMediaTime()
            transitionActive = !reduceMotion
            if reduceMotion {
                currentColors = normalized
            }
            syncPauseState(drawOneFrame: true)
        } else {
            syncPauseState(drawOneFrame: becameVisible)
        }
    }

    private func refreshWindowVisibility() {
        if let window = mtkView?.window {
            isWindowVisible = !window.isMiniaturized && window.occlusionState.contains(.visible)
        } else {
            isWindowVisible = true
        }
        syncPauseState(drawOneFrame: isWindowVisible)
    }

    private var shouldAnimate: Bool {
        isWindowVisible && (transitionActive || (isPlaying && !isLowPower && !reduceMotion))
    }

    private func syncPauseState(drawOneFrame: Bool) {
        guard let mtkView else { return }
        let animate = shouldAnimate
        if !animate {
            lastFrameSec = 0.0
        }
        mtkView.isPaused = !animate
        if !animate && drawOneFrame && isWindowVisible {
            mtkView.draw()
        }
    }

    func mtkView(_ view: MTKView, drawableSizeWillChange size: CGSize) {
        if !shouldAnimate && isWindowVisible && isPageVisible {
            view.draw()
        }
    }

    func draw(in view: MTKView) {
        guard let pipelineState,
              let commandQueue,
              let rpd = view.currentRenderPassDescriptor,
              let drawable = view.currentDrawable else {
            return
        }

        let nowSec = CACurrentMediaTime()
        if isPlaying && !isLowPower && !reduceMotion {
            if lastFrameSec > 0.0 {
                let dt = nowSec - lastFrameSec
                if dt > 0.0 && dt < 0.25 {
                    accumulatedPhaseSec += dt
                }
            }
            lastFrameSec = nowSec
        } else {
            lastFrameSec = 0.0
        }

        if transitionActive {
            let raw = (nowSec - transitionStartSec) / Self.transitionDurationSec
            if raw >= 1.0 {
                transitionActive = false
                currentColors = targetColors
                syncPauseState(drawOneFrame: false)
            } else {
                let clamped = Float(max(0.0, raw))
                let inv = 1.0 - clamped
                let eased = 1.0 - inv * inv * inv
                currentColors = lerpPalette(startColors, targetColors, t: eased)
            }
        }

        let w = Float(max(1.0, view.drawableSize.width))
        let h = Float(max(1.0, view.drawableSize.height))
        let maxDim = max(w, h)
        let t = accumulatedPhaseSec

        let orb0 = SIMD4<Float>(
            w * (0.20 + 0.22 * Float(sin(t * 0.48 + 0.4))),
            h * (0.20 + 0.18 * Float(cos(t * 0.39 + 0.2))),
            maxDim * (0.70 + 0.08 * Float(sin(t * 0.52))),
            1.0
        )
        let orb1 = SIMD4<Float>(
            w * (0.80 + 0.20 * Float(cos(t * 0.42 + 1.7))),
            h * (0.30 + 0.20 * Float(sin(t * 0.36 + 1.1))),
            maxDim * (0.66 + 0.08 * Float(cos(t * 0.46 + 0.8))),
            1.0
        )
        let orb2 = SIMD4<Float>(
            w * (0.28 + 0.22 * Float(cos(t * 0.35 + 3.1))),
            h * (0.72 + 0.18 * Float(sin(t * 0.44 + 2.4))),
            maxDim * (0.64 + 0.07 * Float(sin(t * 0.40 + 2.0))),
            1.0
        )
        let orb3 = SIMD4<Float>(
            w * (0.76 + 0.20 * Float(sin(t * 0.38 + 4.5))),
            h * (0.80 + 0.16 * Float(cos(t * 0.32 + 3.8))),
            maxDim * (0.72 + 0.08 * Float(cos(t * 0.39 + 3.1))),
            1.0
        )

        var uniforms = FluidUniforms(
            resolutionAndTime: SIMD4<Float>(w, h, Float(t), 0.0),
            baseColor: currentColors.base,
            orb0: orb0,
            orb1: orb1,
            orb2: orb2,
            orb3: orb3,
            col0: currentColors.orbs[0],
            col1: currentColors.orbs[1],
            col2: currentColors.orbs[2],
            col3: currentColors.orbs[3]
        )

        guard let cmdBuf = commandQueue.makeCommandBuffer(),
              let enc = cmdBuf.makeRenderCommandEncoder(descriptor: rpd) else {
            return
        }
        enc.setRenderPipelineState(pipelineState)
        enc.setFragmentBytes(&uniforms, length: MemoryLayout<FluidUniforms>.stride, index: 0)
        enc.drawPrimitives(type: .triangle, vertexStart: 0, vertexCount: 3)
        enc.endEncoding()
        cmdBuf.present(drawable)
        cmdBuf.commit()
    }

    private func normalizeColors(_ c: FluidPaletteColors) -> FluidPaletteColors {
        let orbs: [SIMD4<Float>]
        if c.orbs.count >= 4 {
            orbs = Array(c.orbs.prefix(4))
        } else if !c.orbs.isEmpty {
            orbs = (0..<4).map { c.orbs[$0 % c.orbs.count] }
        } else {
            orbs = FluidPaletteColors.defaultForSeed(XmusicThemeSeeds.defaultSeedColor).orbs
        }
        return FluidPaletteColors(base: c.base, orbs: orbs)
    }

    private func lerpPalette(_ a: FluidPaletteColors, _ b: FluidPaletteColors, t: Float) -> FluidPaletteColors {
        FluidPaletteColors(
            base: a.base + (b.base - a.base) * t,
            orbs: (0..<4).map { i in a.orbs[i] + (b.orbs[i] - a.orbs[i]) * t }
        )
    }

    static var sharedFallbackSource: String { fallbackShaderSource }
}

/// Process-wide Metal command queue & pipeline cache eliminating main-thread shader compilation
/// hitches every time the immersive Now Playing overlay opens.
@MainActor
private final class FluidMetalPipelineCache {
    static let shared = FluidMetalPipelineCache()

    struct CachedResources {
        let commandQueue: MTLCommandQueue?
        let pipelineState: MTLRenderPipelineState?
    }

    private var commandQueue: MTLCommandQueue?
    private var pipelines: [MTLPixelFormat: MTLRenderPipelineState] = [:]
    private var isPrewarming = false

    func prewarm(device: any MTLDevice, pixelFormat: MTLPixelFormat) {
        guard pipelines[pixelFormat] == nil, !isPrewarming else { return }
        isPrewarming = true
        if commandQueue == nil {
            commandQueue = device.makeCommandQueue()
        }
        let fallbackSource = FluidMetalCoordinator.sharedFallbackSource
        DispatchQueue.global(qos: .utility).async {
            let library = device.makeDefaultLibrary() ?? (try? device.makeLibrary(source: fallbackSource, options: nil))
            var builtPipeline: MTLRenderPipelineState?
            if let library,
               let vfn = library.makeFunction(name: "fluidBgVertex"),
               let ffn = library.makeFunction(name: "fluidBgFragment") {
                let desc = MTLRenderPipelineDescriptor()
                desc.vertexFunction = vfn
                desc.fragmentFunction = ffn
                desc.colorAttachments[0].pixelFormat = pixelFormat
                builtPipeline = try? device.makeRenderPipelineState(descriptor: desc)
            }
            Task { @MainActor in
                self.isPrewarming = false
                if let builtPipeline, self.pipelines[pixelFormat] == nil {
                    self.pipelines[pixelFormat] = builtPipeline
                }
            }
        }
    }

    func resources(
        for device: any MTLDevice,
        pixelFormat: MTLPixelFormat,
        fallbackSource: String
    ) -> CachedResources {
        if commandQueue == nil {
            commandQueue = device.makeCommandQueue()
        }
        if let existing = pipelines[pixelFormat] {
            return CachedResources(commandQueue: commandQueue, pipelineState: existing)
        }
        let library = device.makeDefaultLibrary() ?? (try? device.makeLibrary(source: fallbackSource, options: nil))
        var builtPipeline: MTLRenderPipelineState?
        if let library,
           let vfn = library.makeFunction(name: "fluidBgVertex"),
           let ffn = library.makeFunction(name: "fluidBgFragment") {
            let desc = MTLRenderPipelineDescriptor()
            desc.vertexFunction = vfn
            desc.fragmentFunction = ffn
            desc.colorAttachments[0].pixelFormat = pixelFormat
            builtPipeline = try? device.makeRenderPipelineState(descriptor: desc)
        }
        if let builtPipeline {
            pipelines[pixelFormat] = builtPipeline
        }
        return CachedResources(commandQueue: commandQueue, pipelineState: builtPipeline)
    }
}
