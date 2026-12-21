import AppKit
import ImageIO
import SwiftUI

/// High-performance in-memory `NSCache` + background `ImageIO` downsampling image loader.
/// Replaces uncached SwiftUI `AsyncImage` to deliver buttery 120Hz scrolling in 100-row track tables & card grids.
final class ArtworkImageCache: @unchecked Sendable {
    static let shared = ArtworkImageCache()

    private let cache: NSCache<NSString, NSImage> = {
        let c = NSCache<NSString, NSImage>()
        c.countLimit = 300
        c.totalCostLimit = 48 * 1024 * 1024
        return c
    }()

    private let session: URLSession = {
        let cfg = URLSessionConfiguration.default
        cfg.urlCache = URLCache(memoryCapacity: 24 * 1024 * 1024, diskCapacity: 120 * 1024 * 1024)
        cfg.requestCachePolicy = .returnCacheDataElseLoad
        cfg.timeoutIntervalForRequest = 15
        return URLSession(configuration: cfg)
    }()

    func cachedImage(for key: String) -> NSImage? {
        cache.object(forKey: key as NSString)
    }

    func loadImage(urlString: String, maxPixelSize: Int) async -> NSImage? {
        let key = "\(maxPixelSize)|\(urlString)"
        if let hit = cache.object(forKey: key as NSString) {
            return hit
        }
        guard let url = URL(string: urlString) else { return nil }
        do {
            let (data, response) = try await session.data(from: url)
            if let http = response as? HTTPURLResponse, !(200...299).contains(http.statusCode) {
                return nil
            }
            let image: NSImage? = await Task.detached(priority: .userInitiated) {
                Self.downsample(data: data, maxPixelSize: maxPixelSize)
            }.value
            if let image {
                let cost = maxPixelSize * maxPixelSize * 4
                cache.setObject(image, forKey: key as NSString, cost: cost)
            }
            return image
        } catch {
            return nil
        }
    }

    private static func downsample(data: Data, maxPixelSize: Int) -> NSImage? {
        guard let src = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary) else {
            return NSImage(data: data)
        }
        let opts: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: max(32, maxPixelSize),
        ]
        guard let cg = CGImageSourceCreateThumbnailAtIndex(src, 0, opts as CFDictionary) else {
            return NSImage(data: data)
        }
        return NSImage(cgImage: cg, size: NSSize(width: cg.width, height: cg.height))
    }
}

struct CachedAsyncImage<Placeholder: View>: View {
    let urlString: String?
    let maxPixelSize: Int
    @ViewBuilder let placeholder: () -> Placeholder

    @State private var loadedImage: NSImage?
    @State private var loadedKey: String = ""

    var body: some View {
        let currentKey = urlString.map { "\(maxPixelSize)|\($0)" } ?? ""
        let displayImage = (loadedKey == currentKey ? loadedImage : nil)
            ?? (currentKey.isEmpty ? nil : ArtworkImageCache.shared.cachedImage(for: currentKey))

        Group {
            if let img = displayImage {
                Image(nsImage: img)
                    .resizable()
                    .scaledToFill()
            } else {
                placeholder()
            }
        }
        .task(id: currentKey) {
            guard let urlString, !urlString.isEmpty else {
                loadedImage = nil
                loadedKey = ""
                return
            }
            if let hit = ArtworkImageCache.shared.cachedImage(for: currentKey) {
                loadedImage = hit
                loadedKey = currentKey
                return
            }
            if let fetched = await ArtworkImageCache.shared.loadImage(urlString: urlString, maxPixelSize: maxPixelSize) {
                guard !Task.isCancelled else { return }
                loadedImage = fetched
                loadedKey = currentKey
            }
        }
    }
}
