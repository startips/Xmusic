import Foundation

public enum LogLevel: String, CaseIterable, Codable, Sendable {
    case info = "I"
    case warn = "W"
    case error = "E"

    public static func fromToken(_ token: String) -> LogLevel {
        switch token.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() {
        case "E", "ERROR":
            return .error
        case "W", "WARN", "WARNING":
            return .warn
        default:
            return .info
        }
    }
}

public enum LogCategory: String, CaseIterable, Codable, Sendable, Identifiable {
    case app = "APP"
    case playback = "PLAY"
    case sdk = "SDK"
    case userApi = "API"
    case radio = "RADIO"
    case data = "DATA"
    case sync = "SYNC"
    case crash = "CRASH"

    public var id: String { rawValue }

    public static func fromToken(_ token: String) -> LogCategory {
        switch token.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() {
        case "PLAY", "PLAYBACK":
            return .playback
        case "SDK", "PLATFORM":
            return .sdk
        case "API", "USER_API":
            return .userApi
        case "RADIO", "ROAM":
            return .radio
        case "DATA", "DOWNLOAD", "LOCAL", "BACKUP", "UPDATE":
            return .data
        case "SYNC", "WEBDAV":
            return .sync
        case "CRASH":
            return .crash
        default:
            return .app
        }
    }
}

public struct LogEntry: Equatable, Identifiable, Sendable {
    public let id: Int64
    public let timestampMs: Int64
    public let level: LogLevel
    public let category: LogCategory
    public let tag: String
    public let message: String

    public init(
        id: Int64,
        timestampMs: Int64,
        level: LogLevel,
        category: LogCategory,
        tag: String,
        message: String
    ) {
        self.id = id
        self.timestampMs = timestampMs
        self.level = level
        self.category = category
        self.tag = tag
        self.message = message
    }
}

/// On-device runtime log repository mirroring Android `AppLogRepository.kt`:
/// - Backed by `<directoryURL>/runtime.log` (default `~/Library/Logs/Xmusic/runtime.log`)
/// - Strict 5 MB file cap with newline-safe 4 MB rotation
/// - 1000-entry in-memory ring buffer
/// - Automatic secret/token/header/query redaction
/// - Honors `AppSettings.enableUserApiLog` and `AppSettings.enableSyncLog` for INFO entries while
///   always recording WARN, ERROR, and CRASH diagnostics.
public final class AppLogRepository: @unchecked Sendable {
    public static let maxLogFileBytes: Int64 = 5 * 1024 * 1024
    public static let trimTargetBytes: Int64 = 4 * 1024 * 1024
    public static let maxMemoryEntries: Int = 1000

    private static let lineRegex = try! NSRegularExpression(
        pattern: #"^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}) \[([IWE])] \[([A-Z_]+)/([^\]]+)] (.*)$"#
    )
    private static let authHeaderRegex = try! NSRegularExpression(
        pattern: #"(?i)\b(Authorization\s*[:=]\s*(?:Bearer|Basic)\s+)[^\s,;]+"#
    )
    private static let bareBearerRegex = try! NSRegularExpression(
        pattern: #"(?i)\b(Bearer\s+)[^\s,;]+"#
    )
    private static let urlUserinfoRegex = try! NSRegularExpression(
        pattern: #"(https?://[^/\s:@]+:)[^@\s/]+(@)"#
    )
    private static let querySecretRegex = try! NSRegularExpression(
        pattern: #"(?i)([?&](?:password|passwd|pass|token|access_token|authKey|syncKey|pairCode|secret|cookie|vkey|key)=)[^&\s]+"#
    )
    private static let jsonSecretRegex = try! NSRegularExpression(
        pattern: #"(?i)("(?:password|passwd|pass|token|access_token|authKey|syncKey|pairCode|secret|cookie)"\s*:\s*")[^"]+(")"#
    )

    private static let timestampFormatterLock = NSLock()
    private static let timestampFormatter: DateFormatter = {
        let df = DateFormatter()
        df.locale = Locale(identifier: "en_US_POSIX")
        df.dateFormat = "yyyy-MM-dd HH:mm:ss.SSS"
        return df
    }()

    private static let headerFormatter: DateFormatter = {
        let df = DateFormatter()
        df.locale = Locale(identifier: "en_US_POSIX")
        df.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return df
    }()

    public let logFileURL: URL
    public var onLogsChanged: (@Sendable ([LogEntry], Int64) -> Void)?

    private let getSettings: @Sendable () -> AppSettings
    private let ioQueue = DispatchQueue(label: "com.startips.xmusic.log.io", qos: .utility)
    private let stateLock = NSLock()
    private var entries: [LogEntry] = []
    private var fileSizeBytes: Int64 = 0
    private var nextLiveId: Int64 = 1
    private var nextDiskId: Int64 = -1
    private var clearGeneration: Int64 = 0
    private var flushedLiveIds: Set<Int64> = []

    public init(directoryURL: URL, getSettings: @escaping @Sendable () -> AppSettings) {
        self.logFileURL = directoryURL.appendingPathComponent("runtime.log", isDirectory: false)
        self.getSettings = getSettings
        refreshFromDisk()
    }

    public func snapshot() -> (entries: [LogEntry], fileSizeBytes: Int64) {
        stateLock.withLock { (entries, fileSizeBytes) }
    }

    public func log(
        level: LogLevel,
        category: LogCategory,
        tag: String,
        message: String,
        alwaysRecord: Bool = false
    ) {
        guard alwaysRecord || shouldRecord(level: level, category: category) else { return }
        let trimmed = message.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        let redacted = Self.redactSensitive(trimmed)
        guard !redacted.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }

        let nowMs = Int64(Date().timeIntervalSince1970 * 1000.0)
        let (entry, entriesCopy, sizeCopy): (LogEntry, [LogEntry], Int64) = stateLock.withLock {
            let id = nextLiveId
            nextLiveId += 1
            let item = LogEntry(
                id: id,
                timestampMs: nowMs,
                level: level,
                category: category,
                tag: tag,
                message: redacted
            )
            entries.append(item)
            if entries.count > Self.maxMemoryEntries {
                entries.removeFirst(entries.count - Self.maxMemoryEntries)
            }
            return (item, entries, fileSizeBytes)
        }
        onLogsChanged?(entriesCopy, sizeCopy)

        let line = Self.formatEntryLine(entry) + "\n"
        let entryId = entry.id
        ioQueue.async { [weak self] in
            self?.appendLineToDisk(entryId: entryId, line: line)
        }
    }

    public func refreshFromDisk() {
        let gen = stateLock.withLock { clearGeneration }
        ioQueue.async { [weak self] in
            guard let self else { return }
            let fm = FileManager.default
            guard fm.fileExists(atPath: self.logFileURL.path),
                  let data = try? Data(contentsOf: self.logFileURL) else {
                let (entriesCopy, changed): ([LogEntry], Bool) = self.stateLock.withLock {
                    let prev = self.fileSizeBytes
                    self.fileSizeBytes = 0
                    return (self.entries, prev != 0)
                }
                if changed {
                    self.onLogsChanged?(entriesCopy, 0)
                }
                return
            }

            let diskSize = Int64(data.count)
            let text = String(decoding: data, as: UTF8.self)
            let rawLines = text.split(omittingEmptySubsequences: true) { $0 == "\n" || $0 == "\r" }
            let tailLines = rawLines.count > Self.maxMemoryEntries
                ? Array(rawLines.suffix(Self.maxMemoryEntries))
                : Array(rawLines)

            let parsed: [LogEntry] = self.stateLock.withLock {
                tailLines.compactMap { sub -> LogEntry? in
                    let id = self.nextDiskId
                    self.nextDiskId -= 1
                    return Self.parseLogLine(String(sub), id: id)
                }
            }

            let (merged, sizeCopy): ([LogEntry], Int64) = self.stateLock.withLock {
                guard self.clearGeneration == gen else {
                    return (self.entries, self.fileSizeBytes)
                }
                self.fileSizeBytes = diskSize
                if !parsed.isEmpty {
                    let unflushed = self.entries.filter { $0.id > 0 && !self.flushedLiveIds.contains($0.id) }
                    let combined = parsed + unflushed
                    self.entries = combined.count > Self.maxMemoryEntries
                        ? Array(combined.suffix(Self.maxMemoryEntries))
                        : combined
                }
                return (self.entries, self.fileSizeBytes)
            }
            self.onLogsChanged?(merged, sizeCopy)
        }
    }

    public func clearLogs() {
        stateLock.withLock {
            clearGeneration += 1
            entries.removeAll()
            fileSizeBytes = 0
            flushedLiveIds.removeAll()
        }
        onLogsChanged?([], 0)

        ioQueue.async { [weak self] in
            guard let self else { return }
            let dir = self.logFileURL.deletingLastPathComponent()
            try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try? Data().write(to: self.logFileURL, options: .atomic)
            self.stateLock.withLock {
                self.flushedLiveIds.removeAll()
                self.fileSizeBytes = 0
            }
            let snap = self.snapshot()
            self.onLogsChanged?(snap.entries, snap.fileSizeBytes)
        }
    }

    public func flushSync() {
        ioQueue.sync {}
    }

    public func buildDiagnosticsHeader(
        appVersion: String,
        buildNumber: String,
        activeApiSummary: String? = nil,
        sdkVersion: String = ""
    ) -> String {
        let st = getSettings()
        let ts = Self.timestampFormatterLock.withLock {
            Self.headerFormatter.string(from: Date())
        }
        let osVer = ProcessInfo.processInfo.operatingSystemVersionString
        let sdkPart = sdkVersion.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "" : " · SDK v\(sdkVersion)"
        var lines: [String] = [
            "=== Xmusic Runtime Diagnostics ===",
            "Exported: \(ts)",
            "App: v\(appVersion.isEmpty ? "0.0.0" : appVersion) (\(buildNumber.isEmpty ? "0" : buildNumber))\(sdkPart) · macOS",
            "OS: \(osVer)",
            "Theme: \(st.themeMode.rawValue)/\(st.themeSeedId) · Quality: \(st.playQuality) · CacheLimit: \(st.cacheMaxSizeMb)MB",
        ]
        if let activeApiSummary, !activeApiSummary.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            lines.append("UserApis: \(activeApiSummary)")
        }
        lines.append("==================================")
        return lines.joined(separator: "\n")
    }

    public func buildExportText(
        entries customEntries: [LogEntry]? = nil,
        includeHeader: Bool = true,
        appVersion: String = "",
        buildNumber: String = "",
        activeApiSummary: String? = nil,
        sdkVersion: String = ""
    ) -> String {
        let list = customEntries ?? snapshot().entries
        let body = list.map { Self.formatEntryLine($0) }.joined(separator: "\n")
        guard includeHeader else { return body }
        let header = buildDiagnosticsHeader(
            appVersion: appVersion,
            buildNumber: buildNumber,
            activeApiSummary: activeApiSummary,
            sdkVersion: sdkVersion
        )
        return body.isEmpty ? header : "\(header)\n\(body)"
    }

    public func readFullDiskLogWithHeader(
        appVersion: String,
        buildNumber: String,
        activeApiSummary: String? = nil,
        sdkVersion: String = ""
    ) -> String {
        flushSync()
        let header = buildDiagnosticsHeader(
            appVersion: appVersion,
            buildNumber: buildNumber,
            activeApiSummary: activeApiSummary,
            sdkVersion: sdkVersion
        )
        let diskBody: String = ioQueue.sync {
            if let data = try? Data(contentsOf: self.logFileURL), !data.isEmpty {
                return String(decoding: data, as: UTF8.self)
            }
            return self.buildExportText(includeHeader: false)
        }
        let trimmedBody = diskBody.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmedBody.isEmpty ? header : "\(header)\n\(trimmedBody)\n"
    }

    // MARK: - Helpers

    private func shouldRecord(level: LogLevel, category: LogCategory) -> Bool {
        if level == .error || level == .warn || category == .crash {
            return true
        }
        let st = getSettings()
        switch category {
        case .userApi:
            return st.enableUserApiLog
        case .sync:
            return st.enableSyncLog
        case .app, .playback, .sdk, .radio, .data, .crash:
            return true
        }
    }

    private func appendLineToDisk(entryId: Int64, line: String) {
        let dir = logFileURL.deletingLastPathComponent()
        do {
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            let lineData = Data(line.utf8)
            if FileManager.default.fileExists(atPath: logFileURL.path) {
                let handle = try FileHandle(forWritingTo: logFileURL)
                defer { try? handle.close() }
                try handle.seekToEnd()
                try handle.write(contentsOf: lineData)
            } else {
                try lineData.write(to: logFileURL, options: .atomic)
            }

            let attrs = try? FileManager.default.attributesOfItem(atPath: logFileURL.path)
            var currentSize = (attrs?[.size] as? NSNumber)?.int64Value ?? Int64(lineData.count)
            if currentSize > Self.maxLogFileBytes,
               let raw = try? Data(contentsOf: logFileURL) {
                let trimmed = Self.trimLogBytesIfNeeded(
                    raw,
                    maxBytes: Int(Self.maxLogFileBytes),
                    targetBytes: Int(Self.trimTargetBytes)
                )
                try trimmed.write(to: logFileURL, options: .atomic)
                currentSize = Int64(trimmed.count)
            }

            let (entriesCopy, sizeCopy): ([LogEntry], Int64) = stateLock.withLock {
                flushedLiveIds.insert(entryId)
                if flushedLiveIds.count > Self.maxMemoryEntries * 2 {
                    let cutoff = entryId - Int64(Self.maxMemoryEntries)
                    flushedLiveIds = flushedLiveIds.filter { $0 >= cutoff }
                }
                fileSizeBytes = currentSize
                return (entries, fileSizeBytes)
            }
            onLogsChanged?(entriesCopy, sizeCopy)
        } catch {
            // Disk logging is best-effort and must never interrupt playback or UI.
        }
    }

    public static func redactSensitive(_ text: String) -> String {
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return text }
        var out = text
        out = replaceRegex(authHeaderRegex, in: out, template: "$1***")
        out = replaceRegex(bareBearerRegex, in: out, template: "$1***")
        out = replaceRegex(urlUserinfoRegex, in: out, template: "$1***$2")
        out = replaceRegex(querySecretRegex, in: out, template: "$1***")
        out = replaceRegex(jsonSecretRegex, in: out, template: "$1***$2")
        return out
    }

    private static func replaceRegex(_ regex: NSRegularExpression, in text: String, template: String) -> String {
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        return regex.stringByReplacingMatches(in: text, options: [], range: range, withTemplate: template)
    }

    public static func trimLogBytesIfNeeded(
        _ data: Data,
        maxBytes: Int = Int(maxLogFileBytes),
        targetBytes: Int = Int(trimTargetBytes)
    ) -> Data {
        guard data.count > maxBytes else { return data }
        let safeTarget = min(max(targetBytes, 1), maxBytes)
        var start = max(0, data.count - safeTarget)
        if start > 0 {
            var nl = start
            while nl < data.count && data[nl] != 0x0A {
                nl += 1
            }
            if nl + 1 < data.count {
                start = nl + 1
            }
        }
        return Data(data[start..<data.count])
    }

    public static func formatEntryLine(_ entry: LogEntry) -> String {
        let ts = timestampFormatterLock.withLock {
            timestampFormatter.string(from: Date(timeIntervalSince1970: Double(entry.timestampMs) / 1000.0))
        }
        let safeTag = entry.tag
            .replacingOccurrences(of: "]", with: "_")
            .replacingOccurrences(of: "\n", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let tagLabel = safeTag.isEmpty ? "Core" : safeTag
        let safeMsg = entry.message
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .replacingOccurrences(of: "\n", with: " | ")
        return "\(ts) [\(entry.level.rawValue)] [\(entry.category.rawValue)/\(tagLabel)] \(safeMsg)"
    }

    public static func parseLogLine(_ line: String, id: Int64) -> LogEntry? {
        let trimmed = line.trimmingCharacters(in: CharacterSet(charactersIn: "\r\n"))
        guard !trimmed.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        let range = NSRange(trimmed.startIndex..<trimmed.endIndex, in: trimmed)
        if let match = lineRegex.firstMatch(in: trimmed, options: [], range: range),
           match.numberOfRanges == 6,
           let tsRange = Range(match.range(at: 1), in: trimmed),
           let lvlRange = Range(match.range(at: 2), in: trimmed),
           let catRange = Range(match.range(at: 3), in: trimmed),
           let tagRange = Range(match.range(at: 4), in: trimmed),
           let msgRange = Range(match.range(at: 5), in: trimmed) {
            let tsStr = String(trimmed[tsRange])
            let tsMs: Int64 = timestampFormatterLock.withLock {
                if let date = timestampFormatter.date(from: tsStr) {
                    return Int64(date.timeIntervalSince1970 * 1000.0)
                }
                return Int64(Date().timeIntervalSince1970 * 1000.0)
            }
            return LogEntry(
                id: id,
                timestampMs: tsMs,
                level: LogLevel.fromToken(String(trimmed[lvlRange])),
                category: LogCategory.fromToken(String(trimmed[catRange])),
                tag: String(trimmed[tagRange]),
                message: String(trimmed[msgRange]).replacingOccurrences(of: " | ", with: "\n")
            )
        }
        return LogEntry(
            id: id,
            timestampMs: Int64(Date().timeIntervalSince1970 * 1000.0),
            level: .info,
            category: .app,
            tag: "Raw",
            message: trimmed
        )
    }

    public static func formatByteSize(_ bytes: Int64) -> String {
        let safe = max(0, bytes)
        if safe < 1024 {
            return "\(safe) B"
        } else if safe < 1024 * 1024 {
            return String(format: "%.1f KB", Double(safe) / 1024.0)
        } else {
            return String(format: "%.2f MB", Double(safe) / (1024.0 * 1024.0))
        }
    }
}
