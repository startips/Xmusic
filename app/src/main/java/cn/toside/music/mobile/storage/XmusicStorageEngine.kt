package cn.toside.music.mobile.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * High-performance SQLite WAL storage engine combining:
 * 1) Key-value store with transparent versioned file-overflow storage (> 256K chars),
 *    eliminating Android's 2MB CursorWindow limit and legacy AsyncStorage sharding.
 * 2) Relational `playlist_tracks` table enabling O(k) add/remove/update/reorder mutations
 *    without re-serializing entire multi-thousand-song playlists, with lazy lossless migration
 *    from legacy `@list__<id>` JSON blobs.
 */
class XmusicStorageEngine private constructor(
  appContext: Context,
) : SQLiteOpenHelper(appContext, DB_NAME, null, DB_VERSION) {

  companion object {
    private const val TAG = "XmusicStorageEngine"
    private const val DB_NAME = "xmusic_kv.db"
    private const val DB_VERSION = 3
    private const val TABLE_KV = "kv_store"
    private const val TABLE_META = "kv_meta"
    private const val TABLE_PLAYLIST_TRACKS = "playlist_tracks"
    private const val META_MIGRATED_KEY = "legacy_migrated_v1"
    private const val LEGACY_LIST_PREFIX = "@list__"

    private const val PART_KEY_PREFIX = "@___PART___"
    private const val PART_KEY_ARR_PREFIX = "@___PART_A___"
    private const val INLINE_MAX_CHARS = 262_144
    private const val BLOB_DIR_NAME = "xmusic_kv_blobs"

    @Volatile
    private var instance: XmusicStorageEngine? = null

    fun getInstance(context: Context): XmusicStorageEngine {
      return instance ?: synchronized(this) {
        instance ?: XmusicStorageEngine(context.applicationContext).also { instance = it }
      }
    }

    /**
     * Reassemble legacy sharded entries (`@___PART___` and `@___PART_A___`) into flat key-value pairs.
     * Pure helper exposed for unit testing.
     */
    internal fun reassembleLegacyEntries(rawMap: Map<String, String>): Map<String, String> {
      val shardKeys = HashSet<String>()
      for ((_, value) in rawMap) {
        when {
          value.startsWith(PART_KEY_ARR_PREFIX) -> {
            parseJsonStringArray(value.removePrefix(PART_KEY_ARR_PREFIX))?.forEach { shardKeys.add(it) }
          }
          value.startsWith(PART_KEY_PREFIX) -> {
            value.removePrefix(PART_KEY_PREFIX).split(',').forEach {
              if (it.isNotEmpty()) shardKeys.add(it)
            }
          }
        }
      }

      val result = LinkedHashMap<String, String>(rawMap.size)
      for ((key, value) in rawMap) {
        if (key in shardKeys || key.startsWith(PART_KEY_PREFIX) || key.startsWith(PART_KEY_ARR_PREFIX)) {
          continue
        }
        when {
          value.startsWith(PART_KEY_ARR_PREFIX) -> {
            val parts = parseJsonStringArray(value.removePrefix(PART_KEY_ARR_PREFIX))
            if (parts != null) {
              val assembled = concatParts(parts, rawMap)
              if (assembled != null) result[key] = assembled
            }
          }
          value.startsWith(PART_KEY_PREFIX) -> {
            val parts = value.removePrefix(PART_KEY_PREFIX).split(',').filter { it.isNotEmpty() }
            val assembled = concatParts(parts, rawMap)
            if (assembled != null) result[key] = assembled
          }
          else -> result[key] = value
        }
      }
      return result
    }

    internal fun extractSearchFields(obj: JSONObject): Triple<String, String, String> {
      val name = obj.optString("name", "").lowercase(Locale.ROOT)
      val singer = obj.optString("singer", "").lowercase(Locale.ROOT)
      val album = obj.optJSONObject("meta")?.optString("albumName", "")?.lowercase(Locale.ROOT).orEmpty()
      return Triple(name, singer, album)
    }

    internal fun escapeLikeTerm(term: String): String {
      if (term.indexOf('\\') < 0 && term.indexOf('%') < 0 && term.indexOf('_') < 0) return term
      val sb = StringBuilder(term.length + 4)
      for (ch in term) {
        when (ch) {
          '\\', '%', '_' -> {
            sb.append('\\')
            sb.append(ch)
          }
          else -> sb.append(ch)
        }
      }
      return sb.toString()
    }

    internal fun parsePlaylistJsonEntriesStrict(tracksJsonArray: String): List<Pair<String, String>> {
      if (tracksJsonArray.isBlank()) return emptyList()
      val arr = JSONArray(tracksJsonArray)
      val out = ArrayList<Pair<String, String>>(arr.length())
      val seen = HashSet<String>(arr.length())
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val id = obj.optString("id", "")
        if (id.isEmpty() || !seen.add(id)) continue
        out.add(id to obj.toString())
      }
      return out
    }

    /**
     * Extract ordered (trackId, rawJsonPayload) pairs from a serialized JSON array of tracks.
     * Pure helper exposed for unit testing.
     */
    internal fun parsePlaylistJsonEntries(tracksJsonArray: String): List<Pair<String, String>> {
      return try {
        parsePlaylistJsonEntriesStrict(tracksJsonArray)
      } catch (e: Exception) {
        Log.w(TAG, "Failed parsing playlist JSON array: ${e.message}")
        emptyList()
      }
    }

    /**
     * Compute deterministic O(k) insertion positions for adding [count] tracks without shifting existing rows.
     * Pure helper exposed for unit testing.
     */
    internal fun computeInsertPositions(
      minPos: Long?,
      maxPos: Long?,
      count: Int,
      atTop: Boolean,
    ): LongArray {
      if (count <= 0) return LongArray(0)
      return if (atTop) {
        val base = (minPos ?: 0L) - count.toLong()
        LongArray(count) { idx -> base + idx.toLong() }
      } else {
        val base = (maxPos ?: -1L) + 1L
        LongArray(count) { idx -> base + idx.toLong() }
      }
    }

    private fun parseJsonStringArray(jsonStr: String): List<String>? {
      return try {
        val arr = JSONArray(jsonStr)
        List(arr.length()) { idx -> arr.optString(idx, "") }.filter { it.isNotEmpty() }
      } catch (_: Exception) {
        null
      }
    }

    private fun concatParts(parts: List<String>, rawMap: Map<String, String>): String? {
      if (parts.isEmpty()) return null
      val sb = StringBuilder()
      for (partKey in parts) {
        val chunk = rawMap[partKey] ?: return null
        sb.append(chunk)
      }
      return sb.toString()
    }
  }

  private val appContext: Context = appContext.applicationContext
  internal val context: Context
    get() = appContext
  private val blobDir: File = File(this.appContext.filesDir, BLOB_DIR_NAME)
  private val migrationLock = Any()
  private val writeLock = Any()
  private val blobSeq = AtomicLong(0L)

  @OptIn(ExperimentalCoroutinesApi::class)
  val ioWriteDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

  @Volatile
  private var migrationChecked = false

  override fun onConfigure(db: SQLiteDatabase) {
    super.onConfigure(db)
    db.enableWriteAheadLogging()
    try {
      db.rawQuery("PRAGMA synchronous = NORMAL", null).use { it.moveToFirst() }
      db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
    } catch (_: Exception) {}
  }

  override fun onCreate(db: SQLiteDatabase) {
    createBaseTables(db)
    db.execSQL(
      "CREATE INDEX IF NOT EXISTS idx_playlist_tracks_search " +
        "ON $TABLE_PLAYLIST_TRACKS (list_id, search_name)"
    )
  }

  private fun createBaseTables(db: SQLiteDatabase) {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS $TABLE_KV (" +
        "k TEXT PRIMARY KEY NOT NULL, " +
        "v TEXT, " +
        "blob_file TEXT" +
        ")"
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS $TABLE_META (" +
        "k TEXT PRIMARY KEY NOT NULL, " +
        "v TEXT NOT NULL" +
        ")"
    )
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS $TABLE_PLAYLIST_TRACKS (" +
        "list_id TEXT NOT NULL, " +
        "track_id TEXT NOT NULL, " +
        "pos INTEGER NOT NULL, " +
        "payload TEXT NOT NULL, " +
        "search_name TEXT NOT NULL DEFAULT '', " +
        "search_singer TEXT NOT NULL DEFAULT '', " +
        "search_album TEXT NOT NULL DEFAULT '', " +
        "PRIMARY KEY (list_id, track_id)" +
        ")"
    )
    db.execSQL(
      "CREATE INDEX IF NOT EXISTS idx_playlist_tracks_order " +
        "ON $TABLE_PLAYLIST_TRACKS (list_id, pos)"
    )
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    createBaseTables(db)
    if (oldVersion < 3) {
      val existingCols = HashSet<String>()
      db.rawQuery("PRAGMA table_info($TABLE_PLAYLIST_TRACKS)", null).use { cursor ->
        while (cursor.moveToNext()) {
          cursor.getString(1)?.let { existingCols.add(it) }
        }
      }
      if ("search_name" !in existingCols) {
        db.execSQL("ALTER TABLE $TABLE_PLAYLIST_TRACKS ADD COLUMN search_name TEXT NOT NULL DEFAULT ''")
      }
      if ("search_singer" !in existingCols) {
        db.execSQL("ALTER TABLE $TABLE_PLAYLIST_TRACKS ADD COLUMN search_singer TEXT NOT NULL DEFAULT ''")
      }
      if ("search_album" !in existingCols) {
        db.execSQL("ALTER TABLE $TABLE_PLAYLIST_TRACKS ADD COLUMN search_album TEXT NOT NULL DEFAULT ''")
      }
      val backfillRows = ArrayList<Triple<String, String, Triple<String, String, String>>>()
      db.rawQuery("SELECT list_id, track_id, payload FROM $TABLE_PLAYLIST_TRACKS", null).use { c ->
        while (c.moveToNext()) {
          val listId = c.getString(0) ?: continue
          val trackId = c.getString(1) ?: continue
          val payload = c.getString(2) ?: continue
          val obj = try { JSONObject(payload) } catch (_: Exception) { null } ?: continue
          backfillRows.add(Triple(listId, trackId, extractSearchFields(obj)))
        }
      }
      if (backfillRows.isNotEmpty()) {
        val stmt = db.compileStatement(
          "UPDATE $TABLE_PLAYLIST_TRACKS SET search_name = ?, search_singer = ?, search_album = ? " +
            "WHERE list_id = ? AND track_id = ?"
        )
        try {
          for ((listId, trackId, fields) in backfillRows) {
            stmt.clearBindings()
            stmt.bindString(1, fields.first)
            stmt.bindString(2, fields.second)
            stmt.bindString(3, fields.third)
            stmt.bindString(4, listId)
            stmt.bindString(5, trackId)
            stmt.executeUpdateDelete()
          }
        } finally {
          stmt.close()
        }
      }
    }
    db.execSQL(
      "CREATE INDEX IF NOT EXISTS idx_playlist_tracks_search " +
        "ON $TABLE_PLAYLIST_TRACKS (list_id, search_name)"
    )
  }

  private fun ensureReady(): SQLiteDatabase {
    val db = writableDatabase
    if (!migrationChecked) {
      synchronized(migrationLock) {
        if (!migrationChecked) {
          cleanupStaleTempBlobs()
          migrateLegacyIfNeeded(db)
          migrationChecked = true
        }
      }
    }
    return db
  }

  private fun cleanupStaleTempBlobs() {
    if (!blobDir.exists()) return
    blobDir.listFiles()?.forEach { file ->
      if (file.name.endsWith(".tmp")) {
        try { file.delete() } catch (_: Exception) {}
      }
    }
  }

  private fun migrateLegacyIfNeeded(db: SQLiteDatabase) {
    val alreadyMigrated = db.rawQuery(
      "SELECT v FROM $TABLE_META WHERE k = ?",
      arrayOf(META_MIGRATED_KEY),
    ).use { cursor ->
      cursor.moveToFirst() && cursor.getString(0) == "1"
    }
    if (alreadyMigrated) return

    val rawLegacy = LinkedHashMap<String, String>()
    // Read older RKStorage first, then newer Room-based AsyncStorage so newer entries win on conflict.
    val rkOk = readLegacyDb(appContext.getDatabasePath("RKStorage"), "catalystLocalStorage", rawLegacy)
    val asyncOk = readLegacyDb(appContext.getDatabasePath("AsyncStorage"), "Storage", rawLegacy)
    if (!rkOk || !asyncOk) {
      Log.w(TAG, "Legacy DB read incomplete (rkOk=$rkOk, asyncOk=$asyncOk); deferring migration mark")
      return
    }

    if (rawLegacy.isNotEmpty()) {
      val assembled = reassembleLegacyEntries(rawLegacy)
      val obsoleteBlobs = ArrayList<String>()
      val createdBlobs = ArrayList<String>()
      var committed = false
      db.beginTransactionNonExclusive()
      try {
        for ((k, v) in assembled) {
          writeEntryLocked(db, k, v, obsoleteBlobs, createdBlobs)
        }
        markLegacyMigrated(db)
        db.setTransactionSuccessful()
        committed = true
        Log.i(TAG, "Migrated ${assembled.size} entries from legacy AsyncStorage")
      } catch (e: Exception) {
        Log.e(TAG, "Legacy migration failed; will retry on next launch", e)
        throw e
      } finally {
        db.endTransaction()
        if (!committed) {
          deleteBlobFilesQuietly(createdBlobs)
        }
      }
      deleteBlobFilesQuietly(obsoleteBlobs)
    } else {
      markLegacyMigrated(db)
    }
  }

  private fun markLegacyMigrated(db: SQLiteDatabase) {
    val meta = ContentValues().apply {
      put("k", META_MIGRATED_KEY)
      put("v", "1")
    }
    db.insertWithOnConflict(TABLE_META, null, meta, SQLiteDatabase.CONFLICT_REPLACE)
  }

  private fun readLegacyDb(
    dbFile: File,
    tableName: String,
    out: MutableMap<String, String>,
  ): Boolean {
    if (!dbFile.exists() || dbFile.length() == 0L) return true
    var legacyDb: SQLiteDatabase? = null
    return try {
      legacyDb = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
      val tableExists = legacyDb.rawQuery(
        "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
        arrayOf(tableName),
      ).use { it.moveToFirst() }
      if (!tableExists) return true

      val largeKeys = ArrayList<Pair<String, Int>>()
      legacyDb.rawQuery(
        "SELECT key, CASE WHEN LENGTH(value) <= $INLINE_MAX_CHARS THEN value ELSE NULL END, LENGTH(value) " +
          "FROM $tableName WHERE key IS NOT NULL AND value IS NOT NULL",
        null,
      ).use { cursor ->
        while (cursor.moveToNext()) {
          val key = cursor.getString(0) ?: continue
          val inlineVal = if (cursor.isNull(1)) null else cursor.getString(1)
          val totalLen = cursor.getInt(2)
          if (inlineVal != null) {
            out[key] = inlineVal
          } else if (totalLen > 0) {
            largeKeys.add(key to totalLen)
          }
        }
      }

      for ((key, totalLen) in largeKeys) {
        val sb = StringBuilder(totalLen)
        var offset = 1
        while (offset <= totalLen) {
          val chunk = legacyDb.rawQuery(
            "SELECT SUBSTR(value, ?, ?) FROM $tableName WHERE key = ?",
            arrayOf(offset.toString(), INLINE_MAX_CHARS.toString(), key),
          ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
          if (chunk.isNullOrEmpty()) break
          sb.append(chunk)
          offset += INLINE_MAX_CHARS
        }
        out[key] = sb.toString()
      }
      true
    } catch (e: Exception) {
      Log.w(TAG, "Failed reading legacy db ${dbFile.name}:$tableName", e)
      false
    } finally {
      try { legacyDb?.close() } catch (_: Exception) {}
    }
  }

  // ---- Generic Key-Value Store ----

  fun getItem(key: String): String? {
    val db = ensureReady()
    return readEntry(db, key)
  }

  fun setItem(key: String, value: String) {
    synchronized(writeLock) {
      val db = ensureReady()
      val obsoleteBlobs = ArrayList<String>(1)
      val createdBlobs = ArrayList<String>(1)
      var committed = false
      db.beginTransactionNonExclusive()
      try {
        writeEntryLocked(db, key, value, obsoleteBlobs, createdBlobs)
        db.setTransactionSuccessful()
        committed = true
      } finally {
        db.endTransaction()
        if (!committed) {
          deleteBlobFilesQuietly(createdBlobs)
        }
      }
      deleteBlobFilesQuietly(obsoleteBlobs)
    }
  }

  fun removeItem(key: String) {
    synchronized(writeLock) {
      val db = ensureReady()
      val obsoleteBlobs = ArrayList<String>(1)
      db.beginTransactionNonExclusive()
      try {
        removeEntryLocked(db, key, obsoleteBlobs)
        db.setTransactionSuccessful()
      } finally {
        db.endTransaction()
      }
      deleteBlobFilesQuietly(obsoleteBlobs)
    }
  }

  fun getAllKeys(): List<String> {
    val db = ensureReady()
    val keys = ArrayList<String>()
    db.rawQuery("SELECT k FROM $TABLE_KV", null).use { cursor ->
      while (cursor.moveToNext()) {
        cursor.getString(0)?.let { keys.add(it) }
      }
    }
    return keys
  }

  fun multiGet(keys: List<String>): List<Pair<String, String?>> {
    if (keys.isEmpty()) return emptyList()
    val db = ensureReady()
    val uniqueKeys = keys.distinct()
    val resolvedMap = HashMap<String, String?>(uniqueKeys.size)
    val chunkSize = 900
    var offset = 0
    while (offset < uniqueKeys.size) {
      val end = minOf(offset + chunkSize, uniqueKeys.size)
      val chunk = uniqueKeys.subList(offset, end)
      val placeholders = chunk.joinToString(",") { "?" }
      val retryBlobKeys = ArrayList<String>()
      db.rawQuery(
        "SELECT k, v, blob_file FROM $TABLE_KV WHERE k IN ($placeholders)",
        chunk.toTypedArray(),
      ).use { cursor ->
        while (cursor.moveToNext()) {
          val k = cursor.getString(0) ?: continue
          val inlineVal = if (cursor.isNull(1)) null else cursor.getString(1)
          if (inlineVal != null) {
            resolvedMap[k] = inlineVal
            continue
          }
          val blobFileName = if (cursor.isNull(2)) null else cursor.getString(2)
          if (blobFileName.isNullOrEmpty()) {
            resolvedMap[k] = null
            continue
          }
          val blobFile = File(blobDir, blobFileName)
          if (!blobFile.exists()) {
            retryBlobKeys.add(k)
          } else {
            resolvedMap[k] = try {
              blobFile.readText(StandardCharsets.UTF_8)
            } catch (_: java.io.FileNotFoundException) {
              retryBlobKeys.add(k)
              null
            } catch (_: Exception) {
              null
            }
          }
        }
      }
      for (retryKey in retryBlobKeys) {
        resolvedMap[retryKey] = readEntry(db, retryKey)
      }
      offset = end
    }
    return keys.map { key -> key to resolvedMap[key] }
  }

  fun multiSet(entries: List<Pair<String, String>>) {
    if (entries.isEmpty()) return
    synchronized(writeLock) {
      val db = ensureReady()
      val obsoleteBlobs = ArrayList<String>()
      val createdBlobs = ArrayList<String>()
      var committed = false
      db.beginTransactionNonExclusive()
      try {
        for ((k, v) in entries) {
          writeEntryLocked(db, k, v, obsoleteBlobs, createdBlobs)
        }
        db.setTransactionSuccessful()
        committed = true
      } finally {
        db.endTransaction()
        if (!committed) {
          deleteBlobFilesQuietly(createdBlobs)
        }
      }
      deleteBlobFilesQuietly(obsoleteBlobs)
    }
  }

  fun multiRemove(keys: List<String>) {
    if (keys.isEmpty()) return
    synchronized(writeLock) {
      val db = ensureReady()
      val obsoleteBlobs = ArrayList<String>()
      db.beginTransactionNonExclusive()
      try {
        for (k in keys) {
          removeEntryLocked(db, k, obsoleteBlobs)
        }
        db.setTransactionSuccessful()
      } finally {
        db.endTransaction()
      }
      deleteBlobFilesQuietly(obsoleteBlobs)
    }
  }

  fun clear() {
    synchronized(writeLock) {
      val db = ensureReady()
      db.beginTransactionNonExclusive()
      try {
        db.delete(TABLE_KV, null, null)
        db.delete(TABLE_PLAYLIST_TRACKS, null, null)
        markLegacyMigrated(db)
        db.setTransactionSuccessful()
      } finally {
        db.endTransaction()
      }
      if (blobDir.exists()) {
        blobDir.listFiles()?.forEach { file ->
          try { file.delete() } catch (_: Exception) {}
        }
      }
    }
  }

  // ---- Relational Playlist Engine (O(k) mutations + transparent legacy migration) ----

  private fun hasLegacyPlaylistBlob(db: SQLiteDatabase, listId: String): Boolean {
    return db.rawQuery(
      "SELECT 1 FROM $TABLE_KV WHERE k = ? LIMIT 1",
      arrayOf("$LEGACY_LIST_PREFIX$listId"),
    ).use { it.moveToFirst() }
  }

  private fun migrateLegacyPlaylistIfNeeded(db: SQLiteDatabase, listId: String) {
    if (!hasLegacyPlaylistBlob(db, listId)) return
    synchronized(writeLock) {
      val obsoleteBlobs = ArrayList<String>(1)
      db.beginTransactionNonExclusive()
      try {
        migrateLegacyPlaylistInTransaction(db, listId, obsoleteBlobs)
        db.setTransactionSuccessful()
      } finally {
        db.endTransaction()
      }
      deleteBlobFilesQuietly(obsoleteBlobs)
    }
  }

  private fun migrateLegacyPlaylistInTransaction(
    db: SQLiteDatabase,
    listId: String,
    obsoleteBlobs: MutableList<String>,
  ) {
    val legacyKey = "$LEGACY_LIST_PREFIX$listId"
    val rawJson = readEntry(db, legacyKey) ?: return
    val existingCount = db.rawQuery(
      "SELECT COUNT(*) FROM $TABLE_PLAYLIST_TRACKS WHERE list_id = ?",
      arrayOf(listId),
    ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

    if (existingCount == 0L && rawJson.isNotBlank()) {
      val entries = try {
        parsePlaylistJsonEntriesStrict(rawJson)
      } catch (e: Exception) {
        Log.w(TAG, "Refusing to delete unparseable legacy playlist '$listId': ${e.message}")
        return
      }
      if (entries.isNotEmpty()) {
        val stmt = db.compileStatement(
          "INSERT OR REPLACE INTO $TABLE_PLAYLIST_TRACKS " +
            "(list_id, track_id, pos, payload, search_name, search_singer, search_album) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?)"
        )
        try {
          for (i in entries.indices) {
            val (trackId, payload) = entries[i]
            val fields = try {
              extractSearchFields(JSONObject(payload))
            } catch (_: Exception) {
              Triple("", "", "")
            }
            stmt.clearBindings()
            stmt.bindString(1, listId)
            stmt.bindString(2, trackId)
            stmt.bindLong(3, i.toLong())
            stmt.bindString(4, payload)
            stmt.bindString(5, fields.first)
            stmt.bindString(6, fields.second)
            stmt.bindString(7, fields.third)
            stmt.executeInsert()
          }
        } finally {
          stmt.close()
        }
        Log.i(TAG, "Migrated legacy playlist '$listId' (${entries.size} tracks) to relational table")
      }
    }
    removeEntryLocked(db, legacyKey, obsoleteBlobs)
  }

  fun getPlaylistTracksJson(listId: String): String {
    val db = ensureReady()
    migrateLegacyPlaylistIfNeeded(db, listId)
    val sb = StringBuilder(4096)
    sb.append('[')
    var first = true
    db.rawQuery(
      "SELECT payload FROM $TABLE_PLAYLIST_TRACKS WHERE list_id = ? ORDER BY pos ASC",
      arrayOf(listId),
    ).use { cursor ->
      while (cursor.moveToNext()) {
        val payload = cursor.getString(0) ?: continue
        if (!first) sb.append(',')
        first = false
        sb.append(payload)
      }
    }
    sb.append(']')
    return sb.toString()
  }

  fun overwritePlaylistTracks(listId: String, tracksJsonArray: String) {
    val entries = parsePlaylistJsonEntriesStrict(tracksJsonArray)
    synchronized(writeLock) {
      val db = ensureReady()
      val obsoleteBlobs = ArrayList<String>(1)
      db.beginTransactionNonExclusive()
      try {
        overwritePlaylistTracksInTransaction(db, listId, entries, obsoleteBlobs)
        db.setTransactionSuccessful()
      } finally {
        db.endTransaction()
      }
      deleteBlobFilesQuietly(obsoleteBlobs)
    }
  }

  /**
   * Atomically restores default/love/user playlists, `@user_list` metadata, and removes
   * orphaned rows of deleted user playlists inside a single SQLite transaction.
   */
  fun restorePlaylistsTransaction(
    defaultTracksJson: String?,
    loveTracksJson: String?,
    userListMetaKey: String = "@user_list",
    userListMetaJson: String?,
    userListTracksById: Map<String, String>?,
    obsoleteUserListIds: List<String> = emptyList(),
  ) {
    val parsedDefault = defaultTracksJson?.let { parsePlaylistJsonEntriesStrict(it) }
    val parsedLove = loveTracksJson?.let { parsePlaylistJsonEntriesStrict(it) }
    val parsedUserMap = userListTracksById?.mapValues { (_, raw) -> parsePlaylistJsonEntriesStrict(raw) }

    synchronized(writeLock) {
      val db = ensureReady()
      val obsoleteBlobs = ArrayList<String>()
      val createdBlobs = ArrayList<String>()
      var committed = false
      db.beginTransactionNonExclusive()
      try {
        if (parsedDefault != null) {
          overwritePlaylistTracksInTransaction(db, "default", parsedDefault, obsoleteBlobs)
        }
        if (parsedLove != null) {
          overwritePlaylistTracksInTransaction(db, "love", parsedLove, obsoleteBlobs)
        }
        for (obsoleteId in obsoleteUserListIds) {
          db.delete(TABLE_PLAYLIST_TRACKS, "list_id = ?", arrayOf(obsoleteId))
          removeEntryLocked(db, "$LEGACY_LIST_PREFIX$obsoleteId", obsoleteBlobs)
        }
        if (userListMetaJson != null) {
          writeEntryLocked(db, userListMetaKey, userListMetaJson, obsoleteBlobs, createdBlobs)
        }
        if (parsedUserMap != null) {
          for ((listId, entries) in parsedUserMap) {
            overwritePlaylistTracksInTransaction(db, listId, entries, obsoleteBlobs)
          }
        }
        db.setTransactionSuccessful()
        committed = true
      } finally {
        db.endTransaction()
        if (!committed) {
          deleteBlobFilesQuietly(createdBlobs)
        }
      }
      deleteBlobFilesQuietly(obsoleteBlobs)
    }
  }

  private fun overwritePlaylistTracksInTransaction(
    db: SQLiteDatabase,
    listId: String,
    entries: List<Pair<String, String>>,
    obsoleteBlobs: MutableList<String>,
  ) {
    db.delete(TABLE_PLAYLIST_TRACKS, "list_id = ?", arrayOf(listId))
    removeEntryLocked(db, "$LEGACY_LIST_PREFIX$listId", obsoleteBlobs)
    if (entries.isNotEmpty()) {
      val stmt = db.compileStatement(
        "INSERT OR REPLACE INTO $TABLE_PLAYLIST_TRACKS " +
          "(list_id, track_id, pos, payload, search_name, search_singer, search_album) " +
          "VALUES (?, ?, ?, ?, ?, ?, ?)"
      )
      try {
        for (i in entries.indices) {
          val (trackId, payload) = entries[i]
          val fields = try {
            extractSearchFields(JSONObject(payload))
          } catch (_: Exception) {
            Triple("", "", "")
          }
          stmt.clearBindings()
          stmt.bindString(1, listId)
          stmt.bindString(2, trackId)
          stmt.bindLong(3, i.toLong())
          stmt.bindString(4, payload)
          stmt.bindString(5, fields.first)
          stmt.bindString(6, fields.second)
          stmt.bindString(7, fields.third)
          stmt.executeInsert()
        }
      } finally {
        stmt.close()
      }
    }
  }

  fun addPlaylistTracks(listId: String, tracksJsonArray: String, atTop: Boolean) {
    val entries = parsePlaylistJsonEntries(tracksJsonArray)
    if (entries.isEmpty()) return
    synchronized(writeLock) {
      val db = ensureReady()
      val obsoleteBlobs = ArrayList<String>(1)
      db.beginTransactionNonExclusive()
      try {
        migrateLegacyPlaylistInTransaction(db, listId, obsoleteBlobs)
        var minPos: Long? = null
        var maxPos: Long? = null
        db.rawQuery(
          "SELECT MIN(pos), MAX(pos) FROM $TABLE_PLAYLIST_TRACKS WHERE list_id = ?",
          arrayOf(listId),
        ).use { c ->
          if (c.moveToFirst()) {
            if (!c.isNull(0)) minPos = c.getLong(0)
            if (!c.isNull(1)) maxPos = c.getLong(1)
          }
        }
        val positions = computeInsertPositions(minPos, maxPos, entries.size, atTop)
        val stmt = db.compileStatement(
          "INSERT OR IGNORE INTO $TABLE_PLAYLIST_TRACKS " +
            "(list_id, track_id, pos, payload, search_name, search_singer, search_album) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?)"
        )
        try {
          for (i in entries.indices) {
            val (trackId, payload) = entries[i]
            val fields = try {
              extractSearchFields(JSONObject(payload))
            } catch (_: Exception) {
              Triple("", "", "")
            }
            stmt.clearBindings()
            stmt.bindString(1, listId)
            stmt.bindString(2, trackId)
            stmt.bindLong(3, positions[i])
            stmt.bindString(4, payload)
            stmt.bindString(5, fields.first)
            stmt.bindString(6, fields.second)
            stmt.bindString(7, fields.third)
            stmt.executeInsert()
          }
        } finally {
          stmt.close()
        }
        db.setTransactionSuccessful()
      } finally {
        db.endTransaction()
      }
      deleteBlobFilesQuietly(obsoleteBlobs)
    }
  }

  fun removePlaylistTracks(listId: String, trackIds: List<String>) {
    if (trackIds.isEmpty()) return
    synchronized(writeLock) {
      val db = ensureReady()
      val obsoleteBlobs = ArrayList<String>(1)
      db.beginTransactionNonExclusive()
      try {
        migrateLegacyPlaylistInTransaction(db, listId, obsoleteBlobs)
        val stmt = db.compileStatement(
          "DELETE FROM $TABLE_PLAYLIST_TRACKS WHERE list_id = ? AND track_id = ?"
        )
        try {
          for (trackId in trackIds) {
            stmt.clearBindings()
            stmt.bindString(1, listId)
            stmt.bindString(2, trackId)
            stmt.executeUpdateDelete()
          }
        } finally {
          stmt.close()
        }
        db.setTransactionSuccessful()
      } finally {
        db.endTransaction()
      }
      deleteBlobFilesQuietly(obsoleteBlobs)
    }
  }

  fun updatePlaylistTracks(updatesJsonArray: String) {
    if (updatesJsonArray.isBlank()) return
    val arr = try {
      JSONArray(updatesJsonArray)
    } catch (_: Exception) {
      return
    }
    if (arr.length() == 0) return

    synchronized(writeLock) {
      val db = ensureReady()
      val obsoleteBlobs = ArrayList<String>()
      val migratedLists = HashSet<String>()
      db.beginTransactionNonExclusive()
      try {
        val stmt = db.compileStatement(
          "UPDATE $TABLE_PLAYLIST_TRACKS SET payload = ?, search_name = ?, search_singer = ?, search_album = ? " +
            "WHERE list_id = ? AND track_id = ?"
        )
        try {
          for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val listId = item.optString("id", "")
            val musicObj = item.optJSONObject("musicInfo") ?: continue
            val trackId = musicObj.optString("id", "")
            if (listId.isEmpty() || trackId.isEmpty()) continue
            if (migratedLists.add(listId)) {
              migrateLegacyPlaylistInTransaction(db, listId, obsoleteBlobs)
            }
            val fields = extractSearchFields(musicObj)
            stmt.clearBindings()
            stmt.bindString(1, musicObj.toString())
            stmt.bindString(2, fields.first)
            stmt.bindString(3, fields.second)
            stmt.bindString(4, fields.third)
            stmt.bindString(5, listId)
            stmt.bindString(6, trackId)
            stmt.executeUpdateDelete()
          }
        } finally {
          stmt.close()
        }
        db.setTransactionSuccessful()
      } finally {
        db.endTransaction()
      }
      deleteBlobFilesQuietly(obsoleteBlobs)
    }
  }

  fun reorderPlaylistTracks(listId: String, orderedTrackIds: List<String>) {
    if (orderedTrackIds.isEmpty()) return
    synchronized(writeLock) {
      val db = ensureReady()
      val obsoleteBlobs = ArrayList<String>(1)
      db.beginTransactionNonExclusive()
      try {
        migrateLegacyPlaylistInTransaction(db, listId, obsoleteBlobs)
        val stmt = db.compileStatement(
          "UPDATE $TABLE_PLAYLIST_TRACKS SET pos = ? WHERE list_id = ? AND track_id = ?"
        )
        try {
          for (i in orderedTrackIds.indices) {
            stmt.clearBindings()
            stmt.bindLong(1, i.toLong())
            stmt.bindString(2, listId)
            stmt.bindString(3, orderedTrackIds[i])
            stmt.executeUpdateDelete()
          }
        } finally {
          stmt.close()
        }
        db.setTransactionSuccessful()
      } finally {
        db.endTransaction()
      }
      deleteBlobFilesQuietly(obsoleteBlobs)
    }
  }

  fun clearPlaylistTracks(listIds: List<String>) {
    if (listIds.isEmpty()) return
    synchronized(writeLock) {
      val db = ensureReady()
      val obsoleteBlobs = ArrayList<String>(listIds.size)
      db.beginTransactionNonExclusive()
      try {
        for (listId in listIds) {
          db.delete(TABLE_PLAYLIST_TRACKS, "list_id = ?", arrayOf(listId))
          removeEntryLocked(db, "$LEGACY_LIST_PREFIX$listId", obsoleteBlobs)
        }
        db.setTransactionSuccessful()
      } finally {
        db.endTransaction()
      }
      deleteBlobFilesQuietly(obsoleteBlobs)
    }
  }

  fun searchPlaylistTracks(listId: String, keyword: String): List<String> {
    val trimmed = keyword.trim().lowercase(Locale.ROOT)
    if (trimmed.isEmpty()) return emptyList()
    val db = ensureReady()
    migrateLegacyPlaylistIfNeeded(db, listId)
    val terms = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (terms.isEmpty()) return emptyList()

    val where = StringBuilder("list_id = ?")
    val args = ArrayList<String>(1 + terms.size * 3)
    args.add(listId)
    for (term in terms) {
      val pattern = "%${escapeLikeTerm(term)}%"
      where.append(" AND (search_name LIKE ? ESCAPE '\\' OR search_singer LIKE ? ESCAPE '\\' OR search_album LIKE ? ESCAPE '\\')")
      args.add(pattern)
      args.add(pattern)
      args.add(pattern)
    }
    val ids = ArrayList<String>()
    db.rawQuery(
      "SELECT track_id FROM $TABLE_PLAYLIST_TRACKS WHERE $where ORDER BY pos ASC",
      args.toTypedArray(),
    ).use { c ->
      while (c.moveToNext()) {
        c.getString(0)?.let { ids.add(it) }
      }
    }
    return ids
  }

  // ---- Internal KV & Blob Helpers ----

  private fun readEntry(db: SQLiteDatabase, key: String): String? {
    for (attempt in 0..1) {
      var missingBlob = false
      val value = db.rawQuery(
        "SELECT v, blob_file FROM $TABLE_KV WHERE k = ?",
        arrayOf(key),
      ).use { cursor ->
        if (!cursor.moveToFirst()) return null
        val inlineVal = if (cursor.isNull(0)) null else cursor.getString(0)
        if (inlineVal != null) return inlineVal
        val blobFileName = if (cursor.isNull(1)) null else cursor.getString(1)
        if (blobFileName.isNullOrEmpty()) return null
        val blobFile = File(blobDir, blobFileName)
        if (!blobFile.exists()) {
          missingBlob = true
          null
        } else {
          try {
            blobFile.readText(StandardCharsets.UTF_8)
          } catch (_: java.io.FileNotFoundException) {
            missingBlob = true
            null
          } catch (_: Exception) {
            null
          }
        }
      }
      if (value != null || !missingBlob) return value
    }
    return null
  }

  private fun writeEntryLocked(
    db: SQLiteDatabase,
    key: String,
    value: String,
    obsoleteBlobs: MutableList<String>,
    createdBlobs: MutableList<String>? = null,
  ) {
    val existingBlob = db.rawQuery(
      "SELECT blob_file FROM $TABLE_KV WHERE k = ?",
      arrayOf(key),
    ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }

    if (value.length <= INLINE_MAX_CHARS) {
      val cv = ContentValues().apply {
        put("k", key)
        put("v", value)
        putNull("blob_file")
      }
      db.insertWithOnConflict(TABLE_KV, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
      if (!existingBlob.isNullOrEmpty()) {
        obsoleteBlobs.add(existingBlob)
      }
    } else {
      if (!blobDir.exists()) blobDir.mkdirs()
      val versionTag = "${System.currentTimeMillis()}_${blobSeq.incrementAndGet()}"
      val fileName = "${sha256Hex(key)}_$versionTag.dat"
      val tmpFile = File(blobDir, "$fileName.tmp")
      val targetFile = File(blobDir, fileName)
      try {
        FileOutputStream(tmpFile).use { fos ->
          fos.write(value.toByteArray(StandardCharsets.UTF_8))
          fos.flush()
          runCatching { fos.fd.sync() }
        }
      } catch (t: Throwable) {
        runCatching { tmpFile.delete() }
        throw t
      }
      if (!tmpFile.renameTo(targetFile)) {
        tmpFile.delete()
        throw IllegalStateException("Failed to write storage blob for key: $key")
      }
      createdBlobs?.add(fileName)
      val cv = ContentValues().apply {
        put("k", key)
        putNull("v")
        put("blob_file", fileName)
      }
      db.insertWithOnConflict(TABLE_KV, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
      if (!existingBlob.isNullOrEmpty() && existingBlob != fileName) {
        obsoleteBlobs.add(existingBlob)
      }
    }
  }

  private fun removeEntryLocked(
    db: SQLiteDatabase,
    key: String,
    obsoleteBlobs: MutableList<String>,
  ) {
    val existingBlob = db.rawQuery(
      "SELECT blob_file FROM $TABLE_KV WHERE k = ?",
      arrayOf(key),
    ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }

    db.delete(TABLE_KV, "k = ?", arrayOf(key))
    if (!existingBlob.isNullOrEmpty()) {
      obsoleteBlobs.add(existingBlob)
    }
  }

  private fun deleteBlobFilesQuietly(fileNames: List<String>) {
    for (name in fileNames) {
      try {
        File(blobDir, name).delete()
      } catch (_: Exception) {}
    }
  }

  private fun sha256Hex(input: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8))
    val sb = StringBuilder(bytes.size * 2)
    for (b in bytes) {
      sb.append(String.format(Locale.US, "%02x", b))
    }
    return sb.toString()
  }
}
