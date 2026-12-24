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

    static func findMissingLocalTrackIds(
        in tracks: [XmusicCore.MusicTrack],
        fileExists: (String) -> Bool = { FileManager.default.fileExists(atPath: $0) }
    ) -> [String] {
        var missing: [String] = []
        for track in tracks {
            let path = track.localFilePath?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if path.isEmpty || !fileExists(path) {
                missing.append(track.id)
            }
        }
        return missing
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
        return dirs
    }

    static func scan(urls: [URL]) async -> [XmusicCore.MusicTrack] {
        let fileURLs = collectAudioFiles(from: urls)
        var tracks: [XmusicCore.MusicTrack] = []
        tracks.reserveCapacity(fileURLs.count)
        for fileURL in fileURLs {
            if let track = await makeTrack(from: fileURL) {
                tracks.append(track)
            }
        }
        return tracks
    }

    private static func collectAudioFiles(from urls: [URL]) -> [URL] {
        var fileURLs: [URL] = []
        let fm = FileManager.default
        for url in urls {
            var isDir: ObjCBool = false
            guard fm.fileExists(atPath: url.path, isDirectory: &isDir) else { continue }
            if isDir.boolValue {
                if let enumerator = fm.enumerator(
                    at: url,
                    includingPropertiesForKeys: [.isRegularFileKey],
                    options: [.skipsHiddenFiles]
                ) {
                    while let child = enumerator.nextObject() as? URL {
                        if isAudioFile(child) {
                            fileURLs.append(child)
                        }
                    }
                }
            } else if isAudioFile(url) {
                fileURLs.append(url)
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
