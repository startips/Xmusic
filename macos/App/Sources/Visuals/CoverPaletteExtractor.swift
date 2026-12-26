import AppKit
import CoreGraphics
import Foundation
import simd
import XmusicCore

/// Extracts balanced fluid orb colors, deep dark base color, and a calibrated WCAG-friendly
/// dynamic UI accent color from album artwork `NSImage` so both the Metal 4-Orb background
/// and the app-wide accent color seamlessly adapt to the playing track.
enum CoverPaletteExtractor {
    struct ExtractionResult: Sendable {
        let fluidColors: FluidPaletteColors
        let accentColor: XmusicCore.RGBColor?
    }

    static func extract(from urlString: String?, fallbackSeed: XmusicCore.RGBColor) async -> FluidPaletteColors {
        await extractWithImage(from: urlString, fallbackSeed: fallbackSeed).0
    }

    static func extractWithImage(from urlString: String?, fallbackSeed: XmusicCore.RGBColor) async -> (FluidPaletteColors, NSImage?) {
        let (res, img) = await extractFull(from: urlString, fallbackSeed: fallbackSeed)
        return (res.fluidColors, img)
    }

    static func extractFull(from urlString: String?, fallbackSeed: XmusicCore.RGBColor) async -> (ExtractionResult, NSImage?) {
        guard let urlString, !urlString.isEmpty else {
            return (ExtractionResult(fluidColors: .defaultForSeed(fallbackSeed), accentColor: nil), nil)
        }
        guard let image = await ArtworkImageCache.shared.loadImage(urlString: urlString, maxPixelSize: 512) else {
            return (ExtractionResult(fluidColors: .defaultForSeed(fallbackSeed), accentColor: nil), nil)
        }
        return (extractResult(from: image, fallbackSeed: fallbackSeed), image)
    }

    static func extract(from image: NSImage, fallbackSeed: XmusicCore.RGBColor) -> FluidPaletteColors {
        extractResult(from: image, fallbackSeed: fallbackSeed).fluidColors
    }

    static func extractResult(from image: NSImage, fallbackSeed: XmusicCore.RGBColor) -> ExtractionResult {
        var rect = CGRect(origin: .zero, size: image.size)
        guard let cgImage = image.cgImage(forProposedRect: &rect, context: nil, hints: nil) else {
            return ExtractionResult(fluidColors: .defaultForSeed(fallbackSeed), accentColor: nil)
        }

        let size = 32
        let bytesPerPixel = 4
        let bytesPerRow = size * bytesPerPixel
        var pixels = [UInt8](repeating: 0, count: size * size * bytesPerPixel)

        guard let ctx = CGContext(
            data: &pixels,
            width: size,
            height: size,
            bitsPerComponent: 8,
            bytesPerRow: bytesPerRow,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
        ) else {
            return ExtractionResult(fluidColors: .defaultForSeed(fallbackSeed), accentColor: nil)
        }
        ctx.interpolationQuality = .low
        ctx.draw(cgImage, in: CGRect(x: 0, y: 0, width: size, height: size))

        struct Bucket {
            var rSum: Double = 0
            var gSum: Double = 0
            var bSum: Double = 0
            var weight: Double = 0
        }

        // 12 hue buckets (30 degrees each)
        var buckets = Array(repeating: Bucket(), count: 12)
        var avgR = 0.0, avgG = 0.0, avgB = 0.0
        var count = 0.0

        for idx in stride(from: 0, to: pixels.count, by: 4) {
            let r = Double(pixels[idx]) / 255.0
            let g = Double(pixels[idx + 1]) / 255.0
            let b = Double(pixels[idx + 2]) / 255.0
            let a = Double(pixels[idx + 3]) / 255.0
            guard a > 0.2 else { continue }

            avgR += r; avgG += g; avgB += b; count += 1.0

            let maxC = max(r, g, b)
            let minC = min(r, g, b)
            let delta = maxC - minC
            let sat = maxC > 0.001 ? delta / maxC : 0.0
            let lum = 0.299 * r + 0.587 * g + 0.114 * b

            guard sat >= 0.14, lum >= 0.08, lum <= 0.92 else { continue }

            var hue = 0.0
            if delta > 0.001 {
                if maxC == r {
                    hue = ((g - b) / delta).truncatingRemainder(dividingBy: 6.0)
                } else if maxC == g {
                    hue = (b - r) / delta + 2.0
                } else {
                    hue = (r - g) / delta + 4.0
                }
                hue *= 60.0
                if hue < 0 { hue += 360.0 }
            }
            let bIdx = min(11, max(0, Int(hue / 30.0)))
            let w = 0.5 + sat * 1.8
            buckets[bIdx].rSum += r * w
            buckets[bIdx].gSum += g * w
            buckets[bIdx].bSum += b * w
            buckets[bIdx].weight += w
        }

        let ranked = buckets
            .filter { $0.weight > 1.5 }
            .sorted { $0.weight > $1.weight }

        guard !ranked.isEmpty else {
            return ExtractionResult(fluidColors: .defaultForSeed(fallbackSeed), accentColor: nil)
        }

        // Rich, clearly perceptible 4-orb colors so dynamicBg ON vs OFF is unmistakable
        let alphas: [Float] = [0.68, 0.54, 0.44, 0.36]
        var orbs: [SIMD4<Float>] = []
        for i in 0..<4 {
            let b = ranked[i % ranked.count]
            let rawR = b.rSum / b.weight
            let rawG = b.gSum / b.weight
            let rawB = b.bSum / b.weight
            let boosted = boostColor(r: rawR, g: rawG, b: rawB, minSat: 0.42, targetBrightness: i == 0 ? 0.72 : 0.60)
            orbs.append(SIMD4<Float>(Float(boosted.r), Float(boosted.g), Float(boosted.b), alphas[i]))
        }

        let normCount = max(1.0, count)
        let baseR = Float(0.055 + (avgR / normCount) * 0.11)
        let baseG = Float(0.058 + (avgG / normCount) * 0.11)
        let baseB = Float(0.068 + (avgB / normCount) * 0.13)
        let fluid = FluidPaletteColors(base: SIMD4<Float>(baseR, baseG, baseB, 1.0), orbs: orbs)

        // Calibrated dynamic UI accent color (vibrant, crisp on both dark & light macOS surfaces)
        let primary = ranked[0]
        let accent = boostColor(
            r: primary.rSum / primary.weight,
            g: primary.gSum / primary.weight,
            b: primary.bSum / primary.weight,
            minSat: 0.48,
            targetBrightness: 0.78
        )
        return ExtractionResult(fluidColors: fluid, accentColor: accent)
    }

    private static func boostColor(
        r: Double,
        g: Double,
        b: Double,
        minSat: Double,
        targetBrightness: Double
    ) -> XmusicCore.RGBColor {
        let color = NSColor(srgbRed: r, green: g, blue: b, alpha: 1.0)
        var h: CGFloat = 0, s: CGFloat = 0, v: CGFloat = 0, a: CGFloat = 0
        color.getHue(&h, saturation: &s, brightness: &v, alpha: &a)
        let newS = min(0.86, max(CGFloat(minSat), s * 1.18))
        let newV = min(0.88, max(CGFloat(targetBrightness) * 0.82, min(CGFloat(targetBrightness), v * 1.15)))
        let adjusted = NSColor(calibratedHue: h, saturation: newS, brightness: newV, alpha: 1.0)
            .usingColorSpace(.sRGB) ?? color
        return XmusicCore.RGBColor(
            r: Double(adjusted.redComponent),
            g: Double(adjusted.greenComponent),
            b: Double(adjusted.blueComponent)
        )
    }
}
