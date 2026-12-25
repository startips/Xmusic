import Foundation
import SQLite3

public enum StorageError: Error, Sendable {
    case openFailed(String)
    case sqlFailed(String)
}

/// SQLite WAL storage engine mirroring Android `XmusicStorageEngine.kt`:
/// - `kv_store` with file overflow into `xmusic_kv_blobs/` when `value.count > 262_144` **characters**
/// - `kv_meta`
/// - Relational `playlist_tracks` table with search columns & order index
public final class XmusicStorageEngine: @unchecked Sendable {
    public static let databaseFileName = "xmusic_kv.db"
    public static let blobDirectoryName = "xmusic_kv_blobs"
    public static let inlineMaxChars = 262_144

    private static let sqliteTransient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)

    private var db: OpaquePointer?
    private let lock = NSLock()
    private let blobDirURL: URL
    private var blobSeq: UInt64 = 0

    public init(directoryURL: URL, fileName: String = XmusicStorageEngine.databaseFileName) throws {
        try FileManager.default.createDirectory(at: directoryURL, withIntermediateDirectories: true)
        let blobDir = directoryURL.appendingPathComponent(Self.blobDirectoryName, isDirectory: true)
        try FileManager.default.createDirectory(at: blobDir, withIntermediateDirectories: true)
        self.blobDirURL = blobDir

        let dbURL = directoryURL.appendingPathComponent(fileName)
        var handle: OpaquePointer?
        let rc = sqlite3_open_v2(
            dbURL.path,
            &handle,
            SQLITE_OPEN_CREATE | SQLITE_OPEN_READWRITE | SQLITE_OPEN_FULLMUTEX,
            nil
        )
        guard rc == SQLITE_OK, let handle else {
            let msg = handle.map { String(cString: sqlite3_errmsg($0)) } ?? "sqlite3_open_v2 rc=\(rc)"
            if let handle { sqlite3_close(handle) }
            throw StorageError.openFailed(msg)
        }
        self.db = handle
        try configureAndMigrate()
    }

    deinit {
        if let db {
            sqlite3_close(db)
        }
    }

    public static func escapeLikeTerm(_ term: String) -> String {
        guard term.contains("\\") || term.contains("%") || term.contains("_") else { return term }
        var out = ""
        out.reserveCapacity(term.count + 4)
        for ch in term {
            if ch == "\\" || ch == "%" || ch == "_" {
                out.append("\\")
            }
            out.append(ch)
        }
        return out
    }

    private func configureAndMigrate() throws {
        try exec("PRAGMA journal_mode = WAL;")
        try exec("PRAGMA synchronous = NORMAL;")
        try exec("PRAGMA busy_timeout = 5000;")
        try exec("""
            CREATE TABLE IF NOT EXISTS kv_store (
                k TEXT PRIMARY KEY NOT NULL,
                v TEXT,
                blob_file TEXT
            );
            CREATE TABLE IF NOT EXISTS kv_meta (
                k TEXT PRIMARY KEY NOT NULL,
                v TEXT NOT NULL
            );
            CREATE TABLE IF NOT EXISTS playlist_tracks (
                list_id TEXT NOT NULL,
                track_id TEXT NOT NULL,
                pos INTEGER NOT NULL,
                payload TEXT NOT NULL,
                search_name TEXT NOT NULL DEFAULT '',
                search_singer TEXT NOT NULL DEFAULT '',
                search_album TEXT NOT NULL DEFAULT '',
                PRIMARY KEY (list_id, track_id)
            );
            CREATE INDEX IF NOT EXISTS idx_playlist_tracks_order
                ON playlist_tracks (list_id, pos);
            CREATE INDEX IF NOT EXISTS idx_playlist_tracks_search
                ON playlist_tracks (list_id, search_name);
            """)
    }

    private func exec(_ sql: String) throws {
        var errMsg: UnsafeMutablePointer<CChar>?
        let rc = sqlite3_exec(db, sql, nil, nil, &errMsg)
        if rc != SQLITE_OK {
            let msg = errMsg.map { String(cString: $0) } ?? "sqlite3_exec rc=\(rc)"
            sqlite3_free(errMsg)
            throw StorageError.sqlFailed(msg)
        }
    }

    public final class WriteTransaction {
        private let engine: XmusicStorageEngine
        fileprivate var blobsToDeleteOnCommit: [String] = []
        fileprivate var blobsCreatedInTx: [String] = []

        fileprivate init(engine: XmusicStorageEngine) {
            self.engine = engine
        }

        public func setItem(_ key: String, value: String) throws {
            let outcome = try engine.setItemLocked(key, value: value)
            if let oldBlob = outcome.oldBlobToDelete {
                blobsToDeleteOnCommit.append(oldBlob)
            }
            if let createdBlob = outcome.createdBlob {
                blobsCreatedInTx.append(createdBlob)
            }
        }

        public func replacePlaylistTracks(listId: String, tracks: [MusicTrack]) throws {
            try engine.replacePlaylistTracksLocked(listId: listId, tracks: tracks)
        }

        public func deletePlaylistTracks(listId: String) throws {
            try engine.deletePlaylistTracksLocked(listId: listId)
        }
    }

    public func performTransaction(_ body: (WriteTransaction) throws -> Void) throws {
        lock.lock()
        defer { lock.unlock() }
        let tx = WriteTransaction(engine: self)
        try exec("BEGIN IMMEDIATE;")
        do {
            try body(tx)
            try exec("COMMIT;")
        } catch {
            try? exec("ROLLBACK;")
            for blob in tx.blobsCreatedInTx {
                try? FileManager.default.removeItem(at: blobDirURL.appendingPathComponent(blob))
            }
            throw error
        }
        for blob in tx.blobsToDeleteOnCommit {
            try? FileManager.default.removeItem(at: blobDirURL.appendingPathComponent(blob))
        }
    }

    public func setItem(_ key: String, value: String) throws {
        lock.lock()
        defer { lock.unlock() }
        let outcome = try setItemLocked(key, value: value)
        if let oldBlob = outcome.oldBlobToDelete {
            try? FileManager.default.removeItem(at: blobDirURL.appendingPathComponent(oldBlob))
        }
    }

    private func setItemLocked(_ key: String, value: String) throws -> (oldBlobToDelete: String?, createdBlob: String?) {
        let oldBlob = try fetchBlobFileLocked(for: key)

        if value.count <= Self.inlineMaxChars {
            try upsertKVLocked(key: key, value: value, blobFile: nil)
            return (oldBlob, nil)
        } else {
            blobSeq &+= 1
            let hash = SdkCryptoUtils.md5Hex(key)
            let fileName = "\(hash)_\(Int64(Date().timeIntervalSince1970 * 1000))_\(blobSeq).blob"
            let targetURL = blobDirURL.appendingPathComponent(fileName)
            let tempURL = blobDirURL.appendingPathComponent("\(fileName).tmp")
            try Data(value.utf8).write(to: tempURL, options: .atomic)
            if FileManager.default.fileExists(atPath: targetURL.path) {
                try FileManager.default.removeItem(at: targetURL)
            }
            try FileManager.default.moveItem(at: tempURL, to: targetURL)
            do {
                try upsertKVLocked(key: key, value: nil, blobFile: fileName)
            } catch {
                try? FileManager.default.removeItem(at: targetURL)
                throw error
            }
            return (oldBlob, fileName)
        }
    }

    public func getItem(_ key: String) throws -> String? {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        let sql = "SELECT v, blob_file FROM kv_store WHERE k = ?;"
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
        defer { sqlite3_finalize(stmt) }
        sqlite3_bind_text(stmt, 1, key, -1, Self.sqliteTransient)
        let rc = sqlite3_step(stmt)
        if rc == SQLITE_DONE { return nil }
        guard rc == SQLITE_ROW else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }

        if sqlite3_column_type(stmt, 1) != SQLITE_NULL, let cBlob = sqlite3_column_text(stmt, 1) {
            let fileName = String(cString: cBlob)
            let blobURL = blobDirURL.appendingPathComponent(fileName)
            let data = try Data(contentsOf: blobURL)
            return String(decoding: data, as: UTF8.self)
        }
        if sqlite3_column_type(stmt, 0) != SQLITE_NULL, let cVal = sqlite3_column_text(stmt, 0) {
            return String(cString: cVal)
        }
        return nil
    }

    public func removeItem(_ key: String) throws {
        lock.lock()
        defer { lock.unlock() }
        let oldBlob = try fetchBlobFileLocked(for: key)
        var stmt: OpaquePointer?
        let sql = "DELETE FROM kv_store WHERE k = ?;"
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
        defer { sqlite3_finalize(stmt) }
        sqlite3_bind_text(stmt, 1, key, -1, Self.sqliteTransient)
        guard sqlite3_step(stmt) == SQLITE_DONE else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
        if let oldBlob {
            try? FileManager.default.removeItem(at: blobDirURL.appendingPathComponent(oldBlob))
        }
    }

    public func listKeys(withPrefix prefix: String) throws -> [String] {
        guard !prefix.isEmpty else { return [] }
        lock.lock()
        defer { lock.unlock() }
        let pattern = "\(Self.escapeLikeTerm(prefix))%"
        var stmt: OpaquePointer?
        let sql = "SELECT k FROM kv_store WHERE k LIKE ? ESCAPE '\\';"
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
        defer { sqlite3_finalize(stmt) }
        sqlite3_bind_text(stmt, 1, pattern, -1, Self.sqliteTransient)
        var keys: [String] = []
        while true {
            let rc = sqlite3_step(stmt)
            if rc == SQLITE_ROW {
                if let cStr = sqlite3_column_text(stmt, 0) {
                    keys.append(String(cString: cStr))
                }
            } else if rc == SQLITE_DONE {
                break
            } else {
                throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
            }
        }
        return keys
    }

    public func removeItems(withPrefix prefix: String) throws {
        guard !prefix.isEmpty else { return }
        lock.lock()
        defer { lock.unlock() }
        let pattern = "\(Self.escapeLikeTerm(prefix))%"

        var blobFiles: [String] = []
        var selectStmt: OpaquePointer?
        let selectSQL = "SELECT blob_file FROM kv_store WHERE k LIKE ? ESCAPE '\\' AND blob_file IS NOT NULL;"
        guard sqlite3_prepare_v2(db, selectSQL, -1, &selectStmt, nil) == SQLITE_OK else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
        defer { sqlite3_finalize(selectStmt) }
        sqlite3_bind_text(selectStmt, 1, pattern, -1, Self.sqliteTransient)
        while true {
            let rc = sqlite3_step(selectStmt)
            if rc == SQLITE_ROW {
                if let cStr = sqlite3_column_text(selectStmt, 0) {
                    blobFiles.append(String(cString: cStr))
                }
            } else if rc == SQLITE_DONE {
                break
            } else {
                throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
            }
        }

        var delStmt: OpaquePointer?
        let delSQL = "DELETE FROM kv_store WHERE k LIKE ? ESCAPE '\\';"
        guard sqlite3_prepare_v2(db, delSQL, -1, &delStmt, nil) == SQLITE_OK else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
        defer { sqlite3_finalize(delStmt) }
        sqlite3_bind_text(delStmt, 1, pattern, -1, Self.sqliteTransient)
        guard sqlite3_step(delStmt) == SQLITE_DONE else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }

        for blob in blobFiles {
            try? FileManager.default.removeItem(at: blobDirURL.appendingPathComponent(blob))
        }
    }

    public func replacePlaylistTracks(listId: String, tracks: [MusicTrack]) throws {
        try performTransaction { tx in
            try tx.replacePlaylistTracks(listId: listId, tracks: tracks)
        }
    }

    private func replacePlaylistTracksLocked(listId: String, tracks: [MusicTrack]) throws {
        try deletePlaylistTracksLocked(listId: listId)

        var insStmt: OpaquePointer?
        let insSQL = """
            INSERT OR REPLACE INTO playlist_tracks
            (list_id, track_id, pos, payload, search_name, search_singer, search_album)
            VALUES (?, ?, ?, ?, ?, ?, ?);
            """
        guard sqlite3_prepare_v2(db, insSQL, -1, &insStmt, nil) == SQLITE_OK else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
        defer { sqlite3_finalize(insStmt) }

        for (idx, track) in tracks.enumerated() {
            let payload = try track.toStorageJSONString()
            sqlite3_reset(insStmt)
            sqlite3_clear_bindings(insStmt)
            sqlite3_bind_text(insStmt, 1, listId, -1, Self.sqliteTransient)
            sqlite3_bind_text(insStmt, 2, track.id, -1, Self.sqliteTransient)
            sqlite3_bind_int64(insStmt, 3, Int64(idx))
            sqlite3_bind_text(insStmt, 4, payload, -1, Self.sqliteTransient)
            sqlite3_bind_text(insStmt, 5, track.name.lowercased(), -1, Self.sqliteTransient)
            sqlite3_bind_text(insStmt, 6, track.singer.lowercased(), -1, Self.sqliteTransient)
            sqlite3_bind_text(insStmt, 7, track.albumName.lowercased(), -1, Self.sqliteTransient)
            guard sqlite3_step(insStmt) == SQLITE_DONE else {
                throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
            }
        }
    }

    public func loadPlaylistTracks(listId: String, searchQuery: String? = nil) throws -> [MusicTrack] {
        lock.lock()
        defer { lock.unlock() }
        var stmt: OpaquePointer?
        let trimmed = searchQuery?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
        let sql: String
        if trimmed.isEmpty {
            sql = "SELECT payload FROM playlist_tracks WHERE list_id = ? ORDER BY pos ASC;"
        } else {
            sql = """
                SELECT payload FROM playlist_tracks
                WHERE list_id = ? AND (
                    search_name LIKE ? ESCAPE '\\' OR
                    search_singer LIKE ? ESCAPE '\\' OR
                    search_album LIKE ? ESCAPE '\\'
                )
                ORDER BY pos ASC;
                """
        }
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
        defer { sqlite3_finalize(stmt) }
        sqlite3_bind_text(stmt, 1, listId, -1, Self.sqliteTransient)
        if !trimmed.isEmpty {
            let pattern = "%\(Self.escapeLikeTerm(trimmed))%"
            sqlite3_bind_text(stmt, 2, pattern, -1, Self.sqliteTransient)
            sqlite3_bind_text(stmt, 3, pattern, -1, Self.sqliteTransient)
            sqlite3_bind_text(stmt, 4, pattern, -1, Self.sqliteTransient)
        }

        var result: [MusicTrack] = []
        while true {
            let rc = sqlite3_step(stmt)
            if rc == SQLITE_ROW {
                guard let cStr = sqlite3_column_text(stmt, 0) else { continue }
                let json = String(cString: cStr)
                if let track = MusicTrack.fromStorageJSONString(json) {
                    result.append(track)
                }
            } else if rc == SQLITE_DONE {
                break
            } else {
                throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
            }
        }
        return result
    }

    public func deletePlaylistTracks(listId: String) throws {
        lock.lock()
        defer { lock.unlock() }
        try deletePlaylistTracksLocked(listId: listId)
    }

    private func deletePlaylistTracksLocked(listId: String) throws {
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, "DELETE FROM playlist_tracks WHERE list_id = ?;", -1, &stmt, nil) == SQLITE_OK else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
        defer { sqlite3_finalize(stmt) }
        sqlite3_bind_text(stmt, 1, listId, -1, Self.sqliteTransient)
        guard sqlite3_step(stmt) == SQLITE_DONE else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
    }

    private func fetchBlobFileLocked(for key: String) throws -> String? {
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, "SELECT blob_file FROM kv_store WHERE k = ?;", -1, &stmt, nil) == SQLITE_OK else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
        defer { sqlite3_finalize(stmt) }
        sqlite3_bind_text(stmt, 1, key, -1, Self.sqliteTransient)
        let rc = sqlite3_step(stmt)
        if rc == SQLITE_DONE { return nil }
        guard rc == SQLITE_ROW else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
        guard sqlite3_column_type(stmt, 0) != SQLITE_NULL,
              let cStr = sqlite3_column_text(stmt, 0) else {
            return nil
        }
        return String(cString: cStr)
    }

    private func upsertKVLocked(key: String, value: String?, blobFile: String?) throws {
        var stmt: OpaquePointer?
        let sql = "INSERT OR REPLACE INTO kv_store (k, v, blob_file) VALUES (?, ?, ?);"
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
        defer { sqlite3_finalize(stmt) }
        sqlite3_bind_text(stmt, 1, key, -1, Self.sqliteTransient)
        if let value {
            sqlite3_bind_text(stmt, 2, value, -1, Self.sqliteTransient)
        } else {
            sqlite3_bind_null(stmt, 2)
        }
        if let blobFile {
            sqlite3_bind_text(stmt, 3, blobFile, -1, Self.sqliteTransient)
        } else {
            sqlite3_bind_null(stmt, 3)
        }
        guard sqlite3_step(stmt) == SQLITE_DONE else {
            throw StorageError.sqlFailed(String(cString: sqlite3_errmsg(db)))
        }
    }
}
