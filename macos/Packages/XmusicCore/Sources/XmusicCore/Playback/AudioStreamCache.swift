import Foundation

public enum AudioCacheError: Error, LocalizedError, Sendable {
    case fastFailHTTP(Int)
    case emptyStream
    case invalidAudioContent

    public var errorDescription: String? {
        switch self {
        case .fastFailHTTP(let code): return "Audio stream rejected with HTTP \(code)"
        case .emptyStream: return "Audio stream returned empty data"
        case .invalidAudioContent: return "Audio stream did not return valid audio data"
        }
    }
}

/// Disk-backed Dynamic LRU audio stream cache with:
/// - Fast-fail HTTP status codes (`400/401/403/404/410/416`)
/// - Magic-byte + MIME-type container detection (`flac`/`m4a`/`mp3`/`wav`/`ogg`) so `AVAudioFile` never mismatches extensions
/// - HTML/JSON error-page rejection even when a CDN replies HTTP 200
/// - Standard desktop `User-Agent` header injection.
public actor AudioStreamCache {
    public static let fastFailCodes: Set<Int> = [400, 401, 403, 404, 410, 416]
    private static let defaultUserAgent =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private struct DownloadEntry {
        let task: Task<URL, Error>
        var foregroundWaiterIds: Set<UUID>
        var isPrefetch: Bool
    }

    private let directoryURL: URL
    private let session: URLSession
    private var maxBytes: Int64
    private var inFlight: [String: DownloadEntry] = [:]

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
        let next = Int64(max(0, mb)) * 1024 * 1024
        guard next != maxBytes else { return }
        maxBytes = next
        evictIfNeeded()
    }

    public func cachedFileURL(forKey cacheKey: String) -> URL? {
        guard let existing = findExistingFile(forKey: cacheKey) else { return nil }
        let fm = FileManager.default
        guard let attrs = try? fm.attributesOfItem(atPath: existing.path),
              let size = attrs[.size] as? Int64,
              size >= 4096 else {
            try? fm.removeItem(at: existing)
            return nil
        }
        // Validate cached file isn't a stale HTML/JSON error page from earlier runs
        if Self.detectAudioExtension(fileURL: existing, mimeType: nil, fallbackURL: existing) == nil {
            try? fm.removeItem(at: existing)
            return nil
        }
        try? fm.setAttributes([.modificationDate: Date()], ofItemAtPath: existing.path)
        return existing
    }

    public func hasCachedFile(forKey cacheKey: String) -> Bool {
        cachedFileURL(forKey: cacheKey) != nil
    }

    public func fetchAndCache(
        url: URL,
        cacheKey: String,
        headers: [String: String] = [:],
        fileExtension: String? = nil
    ) async throws -> URL {
        if let existing = cachedFileURL(forKey: cacheKey) {
            return existing
        }

        let waiterId = UUID()
        let task: Task<URL, Error>
        if var existingEntry = inFlight[cacheKey] {
            existingEntry.foregroundWaiterIds.insert(waiterId)
            existingEntry.isPrefetch = false
            inFlight[cacheKey] = existingEntry
            task = existingEntry.task
        } else {
            task = makeDownloadTask(
                url: url,
                cacheKey: cacheKey,
                headers: headers,
                fileExtension: fileExtension,
                priority: .userInitiated
            )
            inFlight[cacheKey] = DownloadEntry(task: task, foregroundWaiterIds: [waiterId], isPrefetch: false)
        }

        defer {
            releaseForegroundWaiter(cacheKey: cacheKey, waiterId: waiterId, cancelIfLast: false)
        }
        let resultURL = try await withTaskCancellationHandler {
            try await task.value
        } onCancel: {
            Task { [weak self] in
                await self?.releaseForegroundWaiter(cacheKey: cacheKey, waiterId: waiterId, cancelIfLast: true)
            }
        }
        try Task.checkCancellation()
        evictIfNeeded(protecting: resultURL)
        return resultURL
    }

    private func releaseForegroundWaiter(cacheKey: String, waiterId: UUID, cancelIfLast: Bool) {
        guard var entry = inFlight[cacheKey] else { return }
        guard entry.foregroundWaiterIds.remove(waiterId) != nil else { return }
        if entry.foregroundWaiterIds.isEmpty && !entry.isPrefetch {
            if cancelIfLast {
                entry.task.cancel()
            }
            inFlight.removeValue(forKey: cacheKey)
        } else {
            inFlight[cacheKey] = entry
        }
    }

    /// Best-effort background pre-cache for the upcoming track.
    /// - Shares the download seamlessly if foreground playback joins the same `cacheKey`.
    /// - Never interrupts foreground playback when `cancelPrefetch` is called.
    @discardableResult
    public func prefetch(
        url: URL,
        cacheKey: String,
        headers: [String: String] = [:],
        fileExtension: String? = nil
    ) async -> URL? {
        guard maxBytes > 0 else { return nil }
        if let existing = cachedFileURL(forKey: cacheKey) {
            return existing
        }

        let task: Task<URL, Error>
        if let existingEntry = inFlight[cacheKey] {
            task = existingEntry.task
        } else {
            task = makeDownloadTask(
                url: url,
                cacheKey: cacheKey,
                headers: headers,
                fileExtension: fileExtension,
                priority: .utility
            )
            inFlight[cacheKey] = DownloadEntry(task: task, foregroundWaiterIds: [], isPrefetch: true)
        }

        defer {
            if let entry = inFlight[cacheKey], entry.foregroundWaiterIds.isEmpty, entry.isPrefetch {
                inFlight.removeValue(forKey: cacheKey)
            }
        }

        do {
            let resultURL = try await task.value
            evictIfNeeded(protecting: resultURL)
            return resultURL
        } catch {
            return nil
        }
    }

    /// Cancels a background prefetch download unless active playback has already attached to it.
    public func cancelPrefetch(forKey cacheKey: String) {
        guard let entry = inFlight[cacheKey], entry.isPrefetch, entry.foregroundWaiterIds.isEmpty else { return }
        entry.task.cancel()
        inFlight.removeValue(forKey: cacheKey)
    }

    /// Cancels all pure background prefetch downloads without affecting active playback.
    public func cancelAllPrefetches() {
        let keys = inFlight.compactMap { (key, entry) in
            (entry.isPrefetch && entry.foregroundWaiterIds.isEmpty) ? key : nil
        }
        for key in keys {
            inFlight[key]?.task.cancel()
            inFlight.removeValue(forKey: key)
        }
    }

    private func makeDownloadTask(
        url: URL,
        cacheKey: String,
        headers: [String: String],
        fileExtension: String?,
        priority: TaskPriority
    ) -> Task<URL, Error> {
        let hash = SdkCryptoUtils.md5Hex(cacheKey)
        return Task<URL, Error>(priority: priority) { [session, directoryURL] in
            var req = URLRequest(url: url)
            req.httpMethod = "GET"
            req.setValue(Self.defaultUserAgent, forHTTPHeaderField: "User-Agent")
            for (k, v) in headers {
                req.setValue(v, forHTTPHeaderField: k)
            }
            try Task.checkCancellation()
            let (tempDownloadURL, response) = try await session.download(for: req)
            let http = response as? HTTPURLResponse
            let status = http?.statusCode ?? 0
            if Self.fastFailCodes.contains(status) || !(200...299).contains(status) {
                try? FileManager.default.removeItem(at: tempDownloadURL)
                throw AudioCacheError.fastFailHTTP(status)
            }

            let size = (try? FileManager.default.attributesOfItem(atPath: tempDownloadURL.path)[.size] as? Int64) ?? 0
            if size < 4096 {
                try? FileManager.default.removeItem(at: tempDownloadURL)
                throw AudioCacheError.emptyStream
            }

            guard let detectedExt = Self.detectAudioExtension(
                fileURL: tempDownloadURL,
                mimeType: http?.mimeType,
                fallbackURL: url,
                preferredExt: fileExtension
            ) else {
                try? FileManager.default.removeItem(at: tempDownloadURL)
                throw AudioCacheError.invalidAudioContent
            }

            try FileManager.default.createDirectory(at: directoryURL, withIntermediateDirectories: true)
            let finalURL = directoryURL.appendingPathComponent("\(hash).\(detectedExt)")
            if FileManager.default.fileExists(atPath: finalURL.path) {
                try? FileManager.default.removeItem(at: finalURL)
            }
            try FileManager.default.moveItem(at: tempDownloadURL, to: finalURL)
            return finalURL
        }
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
        for entry in inFlight.values { entry.task.cancel() }
        inFlight.removeAll()
        let fm = FileManager.default
        if let urls = try? fm.contentsOfDirectory(at: directoryURL, includingPropertiesForKeys: nil) {
            for u in urls { try? fm.removeItem(at: u) }
        }
    }

    public func evictIfNeeded(protecting protectedURL: URL? = nil) {
        let protectedPath = protectedURL?.standardizedFileURL.path
        let fm = FileManager.default
        guard maxBytes > 0 else {
            // When cache cap is 0 MB, remove older cached files while preserving the just-downloaded
            // active track (and never aborting unrelated in-flight downloads).
            if let urls = try? fm.contentsOfDirectory(at: directoryURL, includingPropertiesForKeys: nil) {
                for u in urls {
                    if let protectedPath, u.standardizedFileURL.path == protectedPath { continue }
                    try? fm.removeItem(at: u)
                }
            }
            return
        }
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
            if let protectedPath, e.url.standardizedFileURL.path == protectedPath { continue }
            try? fm.removeItem(at: e.url)
            total -= e.size
        }
    }

    /// Inspects file header magic bytes and HTTP MIME type to determine the exact container extension
    /// required by CoreAudio `AVAudioFile`. Returns `nil` for HTML/JSON/XML error payloads.
    public static func detectAudioExtension(
        fileURL: URL,
        mimeType: String?,
        fallbackURL: URL,
        preferredExt: String? = nil
    ) -> String? {
        if let mime = mimeType?.lowercased() {
            if mime.contains("text/html") || mime.contains("application/json") || mime.contains("text/plain") || mime.contains("application/xml") {
                return nil
            }
        }
        guard let handle = try? FileHandle(forReadingFrom: fileURL) else { return nil }
        defer { try? handle.close() }
        let headerData = (try? handle.read(upToCount: 32)) ?? Data()
        let bytes = [UInt8](headerData)
        guard bytes.count >= 12 else { return nil }

        // Reject HTML / XML / JSON error bodies disguised with HTTP 200
        let trimmedPrefix = String(decoding: bytes.prefix(24), as: UTF8.self)
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
        if trimmedPrefix.hasPrefix("<!doctype")
            || trimmedPrefix.hasPrefix("<html")
            || trimmedPrefix.hasPrefix("<?xml")
            || trimmedPrefix.hasPrefix("{") {
            return nil
        }

        // Magic-byte signatures
        // fLaC
        if bytes[0] == 0x66 && bytes[1] == 0x4C && bytes[2] == 0x61 && bytes[3] == 0x43 {
            return "flac"
        }
        // MP4 / M4A / ALAC: bytes 4..7 == "ftyp"
        if bytes[4] == 0x66 && bytes[5] == 0x74 && bytes[6] == 0x79 && bytes[7] == 0x70 {
            return "m4a"
        }
        // RIFF....WAVE
        if bytes[0] == 0x52 && bytes[1] == 0x49 && bytes[2] == 0x46 && bytes[3] == 0x46
            && bytes[8] == 0x57 && bytes[9] == 0x41 && bytes[10] == 0x56 && bytes[11] == 0x45 {
            return "wav"
        }
        // OggS
        if bytes[0] == 0x4F && bytes[1] == 0x67 && bytes[2] == 0x67 && bytes[3] == 0x53 {
            return "ogg"
        }
        // ID3 tag (MP3)
        if bytes[0] == 0x49 && bytes[1] == 0x44 && bytes[2] == 0x33 {
            return "mp3"
        }
        // ADTS AAC or MPEG frame sync (0xFF 0xE0+)
        if bytes[0] == 0xFF && (bytes[1] & 0xE0) == 0xE0 {
            let layer = (bytes[1] >> 1) & 0x03
            return layer == 0 ? "aac" : "mp3"
        }

        // Fallback to MIME type
        if let mime = mimeType?.lowercased() {
            if mime.contains("flac") { return "flac" }
            if mime.contains("mp4") || mime.contains("m4a") { return "m4a" }
            if mime.contains("aac") { return "aac" }
            if mime.contains("mpeg") || mime.contains("mp3") { return "mp3" }
            if mime.contains("wav") { return "wav" }
            if mime.contains("ogg") { return "ogg" }
        }

        // Fallback to URL or preferred extension
        let candidates = [preferredExt, fallbackURL.pathExtension]
        for raw in candidates {
            if let ext = raw?.lowercased(),
               ["mp3", "flac", "m4a", "aac", "wav", "ogg", "opus", "alac"].contains(ext) {
                return ext
            }
        }
        return "mp3"
    }

    private func findExistingFile(forKey cacheKey: String) -> URL? {
        let hash = SdkCryptoUtils.md5Hex(cacheKey)
        let fm = FileManager.default
        return (try? fm.contentsOfDirectory(at: directoryURL, includingPropertiesForKeys: nil))?
            .first(where: { $0.deletingPathExtension().lastPathComponent == hash })
    }
}
