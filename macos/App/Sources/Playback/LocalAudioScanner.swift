import AVFoundation
import Foundation
import XmusicCore

/// Scans dropped or chosen local audio files & directories, extracting metadata via `AVURLAsset`
/// and optional sidecar `.lrc` files into `XmusicCore.MusicTrack(source: "local", ...)`.
enum LocalAudioScanner {
    static let supportedExtensions: Set<String> = [
        "mp3", "flac", "m4a", "wav", "aac", "alac", "aiff", "aif", "ogg", "opus", "caf"
    ]

    static func isAudioFile(_ url: URL) -> Bool {
        supportedExtensions.contains(url.pathExtension.lowercased())
    }

    static func volumeRootPath(for path: String) -> String? {
        guard path.hasPrefix("/Volumes/") else { return nil }
        let rest = path.dropFirst("/Volumes/".count)
        guard let slashIdx = rest.firstIndex(of: "/") else {
            return rest.isEmpty ? nil : "/Volumes/\(rest)"
        }
        let volName = rest[..<slashIdx]
        return volName.isEmpty ? nil : "/Volumes/\(volName)"
    }

    static func findMissingLocalTrackIds(
        in tracks: [XmusicCore.MusicTrack],
        fileExists: (String) -> Bool = { FileManager.default.fileExists(atPath: $0) }
    ) -> [String] {
        var missing: [String] = []
        for track in tracks {
            let path = track.localFilePath?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if path.isEmpty {
                missing.append(track.id)
                continue
            }
            if let volRoot = volumeRootPath(for: path), !fileExists(volRoot) {
                // External volume is unmounted; do not prune user's library entries.
                continue
            }
            if !fileExists(path) {
                missing.append(track.id)
            }
        }
        return missing
    }

    static func deduplicateDirectories(_ urls: [URL]) -> [URL] {
        let standardized = urls
            .map { $0.standardizedFileURL }
            .sorted { $0.path.count < $1.path.count }
        var kept: [URL] = []
        var keptPaths: [String] = []
        for url in standardized {
            let p = url.path
            let isCovered = keptPaths.contains { ancestor in
                if p == ancestor { return true }
                if ancestor == "/" { return p.hasPrefix("/") }
                return p.hasPrefix(ancestor + "/")
            }
            if !isCovered {
                kept.append(url)
                keptPaths.append(p)
            }
        }
        return kept
    }

    static func collectExistingDirectories(
        from tracks: [XmusicCore.MusicTrack],
        fileManager: FileManager = .default
    ) -> [URL] {
        var seenPaths = Set<String>()
        var dirs: [URL] = []
        for track in tracks {
            let path = track.localFilePath?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard !path.isEmpty else { continue }
            let parent = URL(fileURLWithPath: path).deletingLastPathComponent().standardizedFileURL
            let parentPath = parent.path
            var isDir: ObjCBool = false
            if seenPaths.insert(parentPath).inserted,
               fileManager.fileExists(atPath: parentPath, isDirectory: &isDir),
               isDir.boolValue {
                dirs.append(parent)
            }
        }
        return deduplicateDirectories(dirs)
    }

    static func scan(urls: [URL]) async -> [XmusicCore.MusicTrack] {
        await Task.detached(priority: .utility) {
            let fileURLs = collectAudioFiles(from: urls)
            var tracks: [XmusicCore.MusicTrack] = []
            tracks.reserveCapacity(fileURLs.count)
            for fileURL in fileURLs {
                if let track = await makeTrack(from: fileURL) {
                    tracks.append(track)
                }
            }
            return tracks
        }.value
    }

    private static func collectAudioFiles(from urls: [URL]) -> [URL] {
        var dirInputs: [URL] = []
        var fileInputs: [URL] = []
        let fm = FileManager.default
        for url in urls {
            var isDir: ObjCBool = false
            guard fm.fileExists(atPath: url.path, isDirectory: &isDir) else { continue }
            if isDir.boolValue {
                dirInputs.append(url.standardizedFileURL)
            } else if isAudioFile(url) {
                fileInputs.append(url.standardizedFileURL)
            }
        }

        let dedupedDirs = deduplicateDirectories(dirInputs)
        var seenPaths = Set<String>()
        var fileURLs: [URL] = []

        for dir in dedupedDirs {
            if let enumerator = fm.enumerator(
                at: dir,
                includingPropertiesForKeys: [.isRegularFileKey],
                options: [.skipsHiddenFiles, .skipsPackageDescendants]
            ) {
                while let child = enumerator.nextObject() as? URL {
                    guard isAudioFile(child) else { continue }
                    guard (try? child.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile) == true else { continue }
                    let std = child.standardizedFileURL
                    if seenPaths.insert(std.path).inserted {
                        fileURLs.append(std)
                    }
                }
            }
        }

        for file in fileInputs {
            guard (try? file.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile) == true else { continue }
            if seenPaths.insert(file.path).inserted {
                fileURLs.append(file)
            }
        }

        return fileURLs
    }

    private static func makeTrack(from url: URL) async -> XmusicCore.MusicTrack? {
        let path = url.standardizedFileURL.path
        let ext = url.pathExtension.lowercased()
        let stem = url.deletingPathExtension().lastPathComponent
        let asset = AVURLAsset(url: url)

        var title = ""
        var artist = ""
        var album = ""
        var durationSec = 0.0

        if let dur = try? await asset.load(.duration), dur.seconds.isFinite && dur.seconds > 0 {
            durationSec = dur.seconds
        }
        if let items = try? await asset.load(.commonMetadata) {
            for item in items {
                guard let key = item.commonKey else { continue }
                let str = (try? await item.load(.stringValue))?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                guard !str.isEmpty else { continue }
                switch key {
                case .commonKeyTitle:
                    if title.isEmpty { title = str }
                case .commonKeyArtist:
                    if artist.isEmpty { artist = str }
                case .commonKeyAlbumName:
                    if album.isEmpty { album = str }
                default:
                    break
                }
            }
        }

        if title.isEmpty {
            let parts = stem.components(separatedBy: " - ")
            if parts.count >= 2 && artist.isEmpty {
                artist = parts[0].trimmingCharacters(in: .whitespacesAndNewlines)
                title = parts.dropFirst().joined(separator: " - ").trimmingCharacters(in: .whitespacesAndNewlines)
            } else {
                title = stem
            }
        }
        if artist.isEmpty {
            artist = "Unknown Artist"
        }

        let sidecarLrcURL = url.deletingPathExtension().appendingPathExtension("lrc")
        let localLyric = try? String(contentsOf: sidecarLrcURL, encoding: .utf8)

        let hash = SdkCryptoUtils.md5Hex(path)
        let qualityType: String
        switch ext {
        case "flac", "wav", "aiff", "aif", "alac": qualityType = "flac"
        default: qualityType = "320k"
        }

        return XmusicCore.MusicTrack(
            id: "local_\(hash)",
            source: "local",
            songId: hash,
            name: title,
            singer: artist,
            albumName: album,
            interval: formatPlayTime(durationSec),
            durationSec: durationSec,
            qualities: [QualityInfo(type: qualityType)],
            localFilePath: path,
            localExt: ext,
            localLyric: localLyric
        )
    }
}
