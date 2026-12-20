import Foundation

public enum AudioCacheError: Error, LocalizedError, Sendable {
    case fastFailHTTP(Int)
    case emptyStream

    public var errorDescription: String? {
        switch self {
        case .fastFailHTTP(let code): return "Audio stream rejected with HTTP \(code)"
        case .emptyStream: return "Audio stream returned empty data"
        }
    }
}

/// Disk-backed Dynamic LRU audio stream cache with fast-fail HTTP status codes (`400/401/403/404/410/416`)
/// and low-priority next-track prefetching. Mirrors Android `DynamicLruCacheEvictor`.
public actor AudioStreamCache {
    public static let fastFailCodes: Set<Int> = [400, 401, 403, 404, 410, 416]

    private let directoryURL: URL
    private let session: URLSession
    private var maxBytes: Int64
    private var inFlight: [String: Task<URL, Error>] = [:]

    public init(
        directoryURL: URL,
        maxSizeMb: Int = 1024,
        session: URLSession? = nil
    ) {
        self.directoryURL = directoryURL
        self.maxBytes = Int64(max(0, maxSizeMb)) * 1024 * 1024
        if let session {
            self.session = session
        } else {
            let cfg = URLSessionConfiguration.default
            cfg.timeoutIntervalForRequest = 20
            cfg.timeoutIntervalForResource = 180
            self.session = URLSession(configuration: cfg)
        }
        try? FileManager.default.createDirectory(at: directoryURL, withIntermediateDirectories: true)
    }

    public func setMaxSizeMb(_ mb: Int) {
        maxBytes = Int64(max(0, mb)) * 1024 * 1024
        evictIfNeeded()
    }

    public func cachedFileURL(forKey cacheKey: String) -> URL? {
        let target = fileURL(forKey: cacheKey)
        let fm = FileManager.default
        guard fm.fileExists(atPath: target.path),
              let attrs = try? fm.attributesOfItem(atPath: target.path),
              let size = attrs[.size] as? Int64,
              size >= 1024 else {
            return nil
        }
        // Touch modification date for LRU recency
        try? fm.setAttributes([.modificationDate: Date()], ofItemAtPath: target.path)
        return target
    }

    /// Downloads (or returns cached) audio stream to a local file URL suitable for zero-glitch CoreAudio `AVAudioFile` playback.
    public func fetchAndCache(
        url: URL,
        cacheKey: String,
        headers: [String: String] = [:],
        fileExtension: String? = nil
    ) async throws -> URL {
        if let existing = cachedFileURL(forKey: cacheKey) {
            return existing
        }
        if let task = inFlight[cacheKey] {
            return try await task.value
        }

        let targetURL = fileURL(forKey: cacheKey, ext: fileExtension ?? inferredExt(from: url))
        let task = Task<URL, Error> { [session, directoryURL] in
            var req = URLRequest(url: url)
            req.httpMethod = "GET"
            for (k, v) in headers {
                req.setValue(v, forHTTPHeaderField: k)
            }
            let (tempDownloadURL, response) = try await session.download(for: req)
            let status = (response as? HTTPURLResponse)?.statusCode ?? 0
            if Self.fastFailCodes.contains(status) {
                try? FileManager.default.removeItem(at: tempDownloadURL)
                throw AudioCacheError.fastFailHTTP(status)
            }
            guard (200...299).contains(status) else {
                try? FileManager.default.removeItem(at: tempDownloadURL)
                throw AudioCacheError.fastFailHTTP(status)
            }

            try FileManager.default.createDirectory(at: directoryURL, withIntermediateDirectories: true)
            let finalURL = targetURL
            if FileManager.default.fileExists(atPath: finalURL.path) {
                try? FileManager.default.removeItem(at: finalURL)
            }
            try FileManager.default.moveItem(at: tempDownloadURL, to: finalURL)
            let size = (try? FileManager.default.attributesOfItem(atPath: finalURL.path)[.size] as? Int64) ?? 0
            if size < 1024 {
                try? FileManager.default.removeItem(at: finalURL)
                throw AudioCacheError.emptyStream
            }
            return finalURL
        }

        inFlight[cacheKey] = task
        defer { inFlight.removeValue(forKey: cacheKey) }
        let resultURL = try await task.value
        evictIfNeeded()
        return resultURL
    }

    public func currentCacheSizeBytes() -> Int64 {
        let fm = FileManager.default
        guard let urls = try? fm.contentsOfDirectory(
            at: directoryURL,
            includingPropertiesForKeys: [.fileSizeKey],
            options: [.skipsHiddenFiles]
        ) else {
            return 0
        }
        var total: Int64 = 0
        for u in urls {
            if let vals = try? u.resourceValues(forKeys: [.fileSizeKey]), let sz = vals.fileSize {
                total += Int64(sz)
            }
        }
        return total
    }

    public func clearAll() {
        for task in inFlight.values { task.cancel() }
        inFlight.removeAll()
        let fm = FileManager.default
        if let urls = try? fm.contentsOfDirectory(at: directoryURL, includingPropertiesForKeys: nil) {
            for u in urls { try? fm.removeItem(at: u) }
        }
    }

    public func evictIfNeeded() {
        guard maxBytes > 0 else {
            clearAll()
            return
        }
        let fm = FileManager.default
        guard let urls = try? fm.contentsOfDirectory(
            at: directoryURL,
            includingPropertiesForKeys: [.fileSizeKey, .contentModificationDateKey],
            options: [.skipsHiddenFiles]
        ) else {
            return
        }
        struct Entry {
            let url: URL
            let size: Int64
            let mtime: Date
        }
        var entries: [Entry] = []
        var total: Int64 = 0
        for u in urls {
            guard let vals = try? u.resourceValues(forKeys: [.fileSizeKey, .contentModificationDateKey]) else { continue }
            let sz = Int64(vals.fileSize ?? 0)
            let dt = vals.contentModificationDate ?? .distantPast
            entries.append(Entry(url: u, size: sz, mtime: dt))
            total += sz
        }
        guard total > maxBytes else { return }
        entries.sort { $0.mtime < $1.mtime }
        for e in entries {
            guard total > maxBytes else { break }
            try? fm.removeItem(at: e.url)
            total -= e.size
        }
    }

    private func fileURL(forKey cacheKey: String, ext: String = "audio") -> URL {
        let hash = SdkCryptoUtils.md5Hex(cacheKey)
        let fm = FileManager.default
        if let existing = (try? fm.contentsOfDirectory(at: directoryURL, includingPropertiesForKeys: nil))?
            .first(where: { $0.deletingPathExtension().lastPathComponent == hash }) {
            return existing
        }
        let cleanExt = ext.trimmingCharacters(in: CharacterSet.alphanumerics.inverted).lowercased()
        let finalExt = cleanExt.isEmpty ? "audio" : cleanExt
        return directoryURL.appendingPathComponent("\(hash).\(finalExt)")
    }

    private func inferredExt(from url: URL) -> String {
        let ext = url.pathExtension.lowercased()
        if ["mp3", "flac", "m4a", "aac", "wav", "ogg", "opus", "alac"].contains(ext) {
            return ext
        }
        return "mp3"
    }
}
