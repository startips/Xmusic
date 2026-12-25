import AppKit
import CoreGraphics
import Foundation
import simd
import XmusicCore

/// Extracts 4 balanced fluid orb colors + deep dark base color from album artwork `NSImage`
/// so the Metal 4-Orb background smoothly adapts to the playing cover.
enum CoverPaletteExtractor {
    static func extract(from urlString: String?, fallbackSeed: XmusicCore.RGBColor) async -> FluidPaletteColors {
        await extractWithImage(from: urlString, fallbackSeed: fallbackSeed).0
    }

    static func extractWithImage(from urlString: String?, fallbackSeed: XmusicCore.RGBColor) async -> (FluidPaletteColors, NSImage?) {
        guard let urlString, !urlString.isEmpty else {
            return (.defaultForSeed(fallbackSeed), nil)
        }
        guard let image = await ArtworkImageCache.shared.loadImage(urlString: urlString, maxPixelSize: 512) else {
            return (.defaultForSeed(fallbackSeed), nil)
        }
        return (extract(from: image, fallbackSeed: fallbackSeed), image)
    }

    static func extract(from image: NSImage, fallbackSeed: XmusicCore.RGBColor) -> FluidPaletteColors {
        var rect = CGRect(origin: .zero, size: image.size)
        guard let cgImage = image.cgImage(forProposedRect: &rect, context: nil, hints: nil) else {
            return .defaultForSeed(fallbackSeed)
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
            return .defaultForSeed(fallbackSeed)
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

            // Skip near-black, near-white, or washed grey pixels when building vibrant orb buckets
            guard sat >= 0.16, lum >= 0.10, lum <= 0.90 else { continue }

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
            let w = 0.5 + sat * 1.5
            buckets[bIdx].rSum += r * w
            buckets[bIdx].gSum += g * w
            buckets[bIdx].bSum += b * w
            buckets[bIdx].weight += w
        }

        let ranked = buckets
            .filter { $0.weight > 2.0 }
            .sorted { $0.weight > $1.weight }

        guard !ranked.isEmpty else {
            return .defaultForSeed(fallbackSeed)
        }

        let alphas: [Float] = [0.46, 0.36, 0.30, 0.24]
        var orbs: [SIMD4<Float>] = []
        for i in 0..<4 {
            let b = ranked[i % ranked.count]
            let r = Float(b.rSum / b.weight)
            let g = Float(b.gSum / b.weight)
            let bl = Float(b.bSum / b.weight)
            // Keep orbs rich yet non-blinding for legibility behind white lyrics
            let factor: Float = (i >= ranked.count) ? 0.72 : 0.92
            orbs.append(SIMD4<Float>(min(1, r * factor), min(1, g * factor), min(1, bl * factor), alphas[i]))
        }

        let normCount = max(1.0, count)
        let baseR = Float(0.065 + (avgR / normCount) * 0.09)
        let baseG = Float(0.068 + (avgG / normCount) * 0.09)
        let baseB = Float(0.075 + (avgB / normCount) * 0.11)
        return FluidPaletteColors(base: SIMD4<Float>(baseR, baseG, baseB, 1.0), orbs: orbs)
    }
}
