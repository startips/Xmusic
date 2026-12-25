package com.startips.xmusic.data.backup

import android.content.Context
import android.net.Uri
import android.os.Environment
import com.startips.xmusic.data.dsp.AudioEffectsRepository
import com.startips.xmusic.data.log.AppLogRepository
import com.startips.xmusic.data.log.LogCategory
import com.startips.xmusic.data.log.LogLevel
import com.startips.xmusic.data.musicsdk.common.MusicTrack
import com.startips.xmusic.data.radio.TasteProfileRepository
import com.startips.xmusic.data.stats.ListeningStatsRepository
import com.startips.xmusic.data.storage.PlaylistRepository
import com.startips.xmusic.data.storage.SettingsRepository
import com.startips.xmusic.data.storage.UserPlaylistInfo
import com.startips.xmusic.data.storage.XmusicStorageEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream

data class BackupRestoreSummary(
  val restoredPlaylistCount: Int,
  val restoredTrackCount: Int,
  val restoredSettings: Boolean,
)

/**
 * Full-data JSON backup/restore (`xmusic_all_v1`) + Desktop `playList` schema compatibility.
 */
class BackupRepository(
  context: Context,
  private val storageEngine: XmusicStorageEngine,
  private val settingsRepository: SettingsRepository,
  private val playlistRepository: PlaylistRepository,
  private val audioEffectsRepository: AudioEffectsRepository,
  private val listeningStatsRepository: ListeningStatsRepository,
  private val tasteProfileRepository: TasteProfileRepository? = null,
  private val appLogRepository: AppLogRepository? = null,
) {
  private val appContext = context.applicationContext

  @Volatile
  var onModulesRestored: ((Set<String>) -> Unit)? = null

  companion object {
    const val TYPE_ALL = "xmusic_all_v1"
    const val KEY_DISLIKE = "@dislike_list"

    internal fun detectRestoredSyncModules(root: JSONObject): Set<String> {
      val modules = LinkedHashSet<String>()
      val (defaultList, loveList, userLists) = parsePlaylistPayload(root)
      val playObj = root.optJSONObject("playList")
        ?: if (root.has("defaultList") || root.has("loveList") || root.has("userList")) root else null
      val hasDefault = defaultList.isNotEmpty() || playObj?.has("defaultList") == true
      val hasLove = loveList.isNotEmpty() || playObj?.has("loveList") == true
      val hasUserList = userLists.isNotEmpty() || playObj?.has("userList") == true
      if (hasDefault || hasLove || hasUserList) {
        modules.add(com.startips.xmusic.data.sync.XmusicSyncClient.MODULE_PLAYLISTS)
      }
      if (root.optJSONObject("setting") != null) {
        modules.add(com.startips.xmusic.data.sync.XmusicSyncClient.MODULE_SETTINGS)
      }
      if (root.has("dislikeRules")) {
        modules.add(com.startips.xmusic.data.sync.XmusicSyncClient.MODULE_DISLIKE_RULES)
      }
      if (root.optJSONObject("listeningStats") != null) {
        modules.add(com.startips.xmusic.data.sync.XmusicSyncClient.MODULE_LISTENING_STATS)
      }
      if (root.optJSONObject("eqProfiles") != null) {
        modules.add(com.startips.xmusic.data.sync.XmusicSyncClient.MODULE_EQ_PROFILES)
      }
      return modules
    }

    internal fun buildAllBackupObject(
      defaultTracks: List<MusicTrack>,
      loveTracks: List<MusicTrack>,
      userLists: List<UserPlaylistInfo>,
      userListTracks: Map<String, List<MusicTrack>>,
      rawSettingsJson: String?,
      rawDislike: String?,
      rawStatsJson: String?,
      rawEqProfilesJson: String?,
      rawRadioProfileJson: String? = null,
      exportedAtMs: Long = System.currentTimeMillis(),
    ): JSONObject {
      val playListObj = JSONObject().apply {
        put("defaultList", JSONArray().apply { defaultTracks.forEach { put(it.toStorageJson()) } })
        put("loveList", JSONArray().apply { loveTracks.forEach { put(it.toStorageJson()) } })
        put("userList", JSONArray().apply {
          for (list in userLists) {
            put(list.toJson().apply {
              val tracks = userListTracks[list.id].orEmpty()
              put("list", JSONArray().apply { tracks.forEach { put(it.toStorageJson()) } })
            })
          }
        })
      }
      val settingObj = rawSettingsJson?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
      val statsObj = rawStatsJson?.let { runCatching { JSONObject(it) }.getOrNull() }
      val eqObj = rawEqProfilesJson?.let { runCatching { JSONObject(it) }.getOrNull() }
      val radioObj = rawRadioProfileJson?.let { runCatching { JSONObject(it) }.getOrNull() }

      return JSONObject().apply {
        put("type", TYPE_ALL)
        put("version", 1)
        put("exportedAt", exportedAtMs)
        put("playList", playListObj)
        put("setting", settingObj)
        put("dislikeRules", rawDislike ?: "")
        if (statsObj != null) put("listeningStats", statsObj)
        if (eqObj != null) put("eqProfiles", eqObj)
        if (radioObj != null) put("privateRadioProfile", radioObj)
      }
    }

    internal fun parsePlaylistPayload(root: JSONObject): Triple<List<MusicTrack>, List<MusicTrack>, List<Pair<UserPlaylistInfo, List<MusicTrack>>>> {
      val playObj = root.optJSONObject("playList")
        ?: if (root.has("defaultList") || root.has("loveList") || root.has("userList")) root else null
      if (playObj == null) return Triple(emptyList(), emptyList(), emptyList())

      val defaultList = parseTrackArray(playObj.optJSONArray("defaultList"))
      val loveList = parseTrackArray(playObj.optJSONArray("loveList"))
      val userListsArr = playObj.optJSONArray("userList")
      val userLists = mutableListOf<Pair<UserPlaylistInfo, List<MusicTrack>>>()
      if (userListsArr != null) {
        for (i in 0 until userListsArr.length()) {
          val uObj = userListsArr.optJSONObject(i) ?: continue
          val info = UserPlaylistInfo.fromJson(uObj) ?: continue
          val tracks = parseTrackArray(uObj.optJSONArray("list"))
          userLists.add(info to tracks)
        }
      }
      return Triple(defaultList, loveList, userLists)
    }

    private fun parseTrackArray(arr: JSONArray?): List<MusicTrack> {
      if (arr == null) return emptyList()
      return buildList(arr.length()) {
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          MusicTrack.fromStorageJson(obj)?.let { add(it) }
        }
      }
    }

    /**
     * Auto-detect music source platform from a pasted playlist URL or share text.
     */
    fun detectSourceFromPlaylistInput(input: String, fallbackSource: String): String {
      val lower = input.lowercase(Locale.ROOT)
      return when {
        "163.com" in lower || "163cn.tv" in lower -> "wy"
        "qq.com" in lower -> "tx"
        "kuwo.cn" in lower -> "kw"
        "kugou.com" in lower || "kugou" in lower -> "kg"
        "migu.cn" in lower -> "mg"
        else -> fallbackSource.ifBlank { "wy" }
      }
    }

    const val MAX_BACKUP_BYTES = 24 * 1024 * 1024
    const val MAX_DECOMPRESSED_PLAYLIST_BYTES = 32 * 1024 * 1024

    internal fun readCappedBytes(stream: java.io.InputStream, maxBytes: Int): ByteArray {
      val out = java.io.ByteArrayOutputStream()
      val buf = ByteArray(16 * 1024)
      var total = 0
      while (true) {
        val n = stream.read(buf)
        if (n < 0) break
        if (n == 0) continue
        total += n
        if (total > maxBytes) {
          throw java.io.IOException("File exceeds maximum allowed size ($maxBytes bytes)")
        }
        out.write(buf, 0, n)
      }
      return out.toByteArray()
    }

    fun isFullBackupJson(rawJson: String): Boolean {
      return runCatching {
        val root = JSONObject(rawJson.trim().removePrefix("\uFEFF"))
        val type = root.optString("type", "")
        if (type == TYPE_ALL || type == "playList") return@runCatching true
        if (type == "playListPart" || type == "playListPart_v2") return@runCatching false
        root.has("playList") || root.has("setting") || root.has("listeningStats") ||
          root.has("defaultList") || root.has("loveList") || root.has("userList")
      }.getOrDefault(false)
    }

    /**
     * Parses single-playlist backup files in either GZIP-compressed `.lxmc` format
     * or plain UTF-8 `.json` (`playListPart`, `playListPart_v2`, or generic `{name, list/tracks}`).
     */
    fun parseSinglePlaylistBytes(rawBytes: ByteArray): Pair<String, List<MusicTrack>> {
      require(rawBytes.isNotEmpty()) { "Empty playlist file" }
      require(rawBytes.size <= MAX_DECOMPRESSED_PLAYLIST_BYTES) { "Playlist file exceeds size limit" }
      val jsonText = if (rawBytes.size >= 2 && rawBytes[0] == 0x1f.toByte() && rawBytes[1] == 0x8b.toByte()) {
        GZIPInputStream(ByteArrayInputStream(rawBytes)).use { gis ->
          val out = java.io.ByteArrayOutputStream(minOf(rawBytes.size * 4, 65536))
          val buf = ByteArray(16 * 1024)
          var total = 0
          while (true) {
            val n = gis.read(buf)
            if (n < 0) break
            if (n == 0) continue
            total += n
            require(total <= MAX_DECOMPRESSED_PLAYLIST_BYTES) { "Decompressed playlist exceeds size limit" }
            out.write(buf, 0, n)
          }
          out.toString(Charsets.UTF_8.name())
        }
      } else {
        rawBytes.toString(Charsets.UTF_8)
      }
      val root = JSONObject(jsonText.trim().removePrefix("\uFEFF"))
      val type = root.optString("type", "")
      if (type == "playListPart" || type == "playListPart_v2") {
        val data = root.optJSONObject("data") ?: error("Missing data in $type")
        val name = data.optString("name", "").trim().ifBlank { "Imported Playlist" }
        val tracks = parseTrackArray(data.optJSONArray("list"))
        return name to tracks
      }
      if (root.has("list") || root.has("tracks")) {
        val name = root.optString("name", "").trim().ifBlank { "Imported Playlist" }
        val arr = root.optJSONArray("list") ?: root.optJSONArray("tracks")
        return name to parseTrackArray(arr)
      }
      val (defaultList, loveList, userLists) = parsePlaylistPayload(root)
      val firstUser = userLists.firstOrNull()
      if (firstUser != null) return firstUser.first.name to firstUser.second
      if (loveList.isNotEmpty()) return "Imported Favorites" to loveList
      if (defaultList.isNotEmpty()) return "Imported List" to defaultList
      error("Unsupported playlist file format")
    }
  }

  fun exportAllBackupJson(): String {
    val defaultTracks = playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_DEFAULT)
    val loveTracks = playlistRepository.getTracksSnapshot(PlaylistRepository.LIST_ID_LOVE)
    val userLists = playlistRepository.userPlaylists.value
    val userMap = userLists.associate { it.id to playlistRepository.getTracksSnapshot(it.id) }
    val rawSettings = storageEngine.getItem(SettingsRepository.KEY_SETTING)
      ?: SettingsRepository.mergeSettingsJson(null, settingsRepository.settings.value)
    val rawDislike = storageEngine.getItem(KEY_DISLIKE)
    val rawStats = storageEngine.getItem(ListeningStatsRepository.KEY_STATS)
    val rawEq = storageEngine.getItem(AudioEffectsRepository.KEY_PROFILES)
    val rawRadio = storageEngine.getItem(TasteProfileRepository.KEY_RADIO_PROFILE)
    return buildAllBackupObject(
      defaultTracks = defaultTracks,
      loveTracks = loveTracks,
      userLists = userLists,
      userListTracks = userMap,
      rawSettingsJson = rawSettings,
      rawDislike = rawDislike,
      rawStatsJson = rawStats,
      rawEqProfilesJson = rawEq,
      rawRadioProfileJson = rawRadio,
    ).toString(2)
  }

  suspend fun exportAllToFile(): File = withContext(Dispatchers.IO) {
    try {
      val rootDir = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
        "Xmusic/Backups",
      )
      val file = if (!rootDir.exists() && !rootDir.mkdirs()) {
        val fallbackDir = File(appContext.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "Backups").apply { mkdirs() }
        writeBackupFile(fallbackDir)
      } else {
        runCatching { writeBackupFile(rootDir) }.getOrElse {
          val fallbackDir = File(appContext.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "Backups").apply { mkdirs() }
          writeBackupFile(fallbackDir)
        }
      }
      appLogRepository?.log(
        LogLevel.INFO,
        LogCategory.DATA,
        "Backup",
        "Exported backup file ${file.name} (${AppLogRepository.formatByteSize(file.length())})",
      )
      file
    } catch (e: Exception) {
      appLogRepository?.log(
        LogLevel.ERROR,
        LogCategory.DATA,
        "Backup",
        "Export backup file failed: ${e.message ?: e.javaClass.simpleName}",
        e,
      )
      throw e
    }
  }

  suspend fun exportAllToUri(uri: Uri) = withContext(Dispatchers.IO) {
    try {
      val bytes = exportAllBackupJson().toByteArray(Charsets.UTF_8)
      appContext.contentResolver.openOutputStream(uri)?.use { out ->
        out.write(bytes)
        out.flush()
      } ?: error("Cannot open output stream for backup URI")
      appLogRepository?.log(
        LogLevel.INFO,
        LogCategory.DATA,
        "Backup",
        "Exported backup to URI (${AppLogRepository.formatByteSize(bytes.size.toLong())})",
      )
    } catch (e: Exception) {
      appLogRepository?.log(
        LogLevel.ERROR,
        LogCategory.DATA,
        "Backup",
        "Export backup to URI failed: ${e.message ?: e.javaClass.simpleName}",
        e,
      )
      throw e
    }
  }

  suspend fun importBackupFromUri(uri: Uri): BackupRestoreSummary = withContext(Dispatchers.IO) {
    try {
      val bytes = appContext.contentResolver.openInputStream(uri)?.use { readCappedBytes(it, MAX_BACKUP_BYTES) }
        ?: error("Cannot read backup file")
      restoreAllBackupJson(String(bytes, Charsets.UTF_8))
    } catch (e: Exception) {
      appLogRepository?.log(
        LogLevel.ERROR,
        LogCategory.DATA,
        "Backup",
        "Import backup failed: ${e.message ?: e.javaClass.simpleName}",
        e,
      )
      throw e
    }
  }

  suspend fun importSinglePlaylistFromUri(uri: Uri): Pair<UserPlaylistInfo, Int> = withContext(Dispatchers.IO) {
    try {
      val bytes = appContext.contentResolver.openInputStream(uri)?.use { readCappedBytes(it, MAX_DECOMPRESSED_PLAYLIST_BYTES) }
        ?: error("Cannot read playlist file")
      val (name, tracks) = parseSinglePlaylistBytes(bytes)
      val created = playlistRepository.createUserPlaylist(name = name, initialTracks = tracks)
      appLogRepository?.log(
        LogLevel.INFO,
        LogCategory.DATA,
        "Backup",
        "Imported playlist '$name' (${tracks.size} tracks)",
      )
      created to tracks.size
    } catch (e: Exception) {
      appLogRepository?.log(
        LogLevel.ERROR,
        LogCategory.DATA,
        "Backup",
        "Import single playlist failed: ${e.message ?: e.javaClass.simpleName}",
        e,
      )
      throw e
    }
  }

  suspend fun exportSinglePlaylistToUri(listId: String, name: String, uri: Uri) = withContext(Dispatchers.IO) {
    val tracks = playlistRepository.getTracksSnapshot(listId)
    val payload = JSONObject().apply {
      put("type", "playListPart_v2")
      put(
        "data",
        JSONObject().apply {
          put("id", listId)
          put("name", name)
          put("list", JSONArray().apply { tracks.forEach { put(it.toStorageJson()) } })
        },
      )
    }.toString(2)
    appContext.contentResolver.openOutputStream(uri)?.use { out ->
      out.write(payload.toByteArray(Charsets.UTF_8))
      out.flush()
    } ?: error("Cannot open output stream for playlist export")
  }

  suspend fun restoreAllBackupJson(rawJson: String): BackupRestoreSummary = withContext(storageEngine.ioWriteDispatcher) {
    val root = JSONObject(rawJson)
    val type = root.optString("type", "")
    val hasPlayList = root.has("playList") || root.has("defaultList") || root.has("loveList")
    if (type.isNotEmpty() && type != TYPE_ALL && type != "playList" && !hasPlayList) {
      error("Unsupported backup format: $type")
    }
    val (defaultList, loveList, userLists) = parsePlaylistPayload(root)
    val playObj = root.optJSONObject("playList")
      ?: if (root.has("defaultList") || root.has("loveList") || root.has("userList")) root else null
    val hasDefault = defaultList.isNotEmpty() || playObj?.has("defaultList") == true
    val hasLove = loveList.isNotEmpty() || playObj?.has("loveList") == true
    val hasUserList = userLists.isNotEmpty() || playObj?.has("userList") == true

    var trackCount = 0
    if (hasDefault) trackCount += defaultList.size
    if (hasLove) trackCount += loveList.size
    if (hasUserList) trackCount += userLists.sumOf { it.second.size }

    if (hasDefault || hasLove || hasUserList) {
      playlistRepository.applyRestoredPlaylists(
        defaultTracks = if (hasDefault) defaultList else null,
        loveTracks = if (hasLove) loveList else null,
        userLists = if (hasUserList) userLists else null,
      )
    }

    var restoredSettings = false
    root.optJSONObject("setting")?.let { sObj ->
      settingsRepository.applyRestoredSettingsSync(sObj.toString())
      restoredSettings = true
    }
    if (root.has("dislikeRules")) {
      storageEngine.setItem(KEY_DISLIKE, root.optString("dislikeRules", ""))
    }
    root.optJSONObject("listeningStats")?.let { statsObj ->
      storageEngine.setItem(ListeningStatsRepository.KEY_STATS, statsObj.toString())
      listeningStatsRepository.reloadFromStorage()
    }
    root.optJSONObject("eqProfiles")?.let { eqObj ->
      storageEngine.setItem(AudioEffectsRepository.KEY_PROFILES, eqObj.toString())
      audioEffectsRepository.reloadFromStorage()
    }
    root.optJSONObject("privateRadioProfile")?.let { radioObj ->
      storageEngine.setItem(TasteProfileRepository.KEY_RADIO_PROFILE, radioObj.toString())
      tasteProfileRepository?.reloadFromStorage()
    }

    val restoredSyncModules = detectRestoredSyncModules(root)
    if (restoredSyncModules.isNotEmpty()) {
      onModulesRestored?.invoke(restoredSyncModules)
    }

    val restoredPlaylistCount = (if (hasDefault) 1 else 0) +
      (if (hasLove) 1 else 0) +
      (if (hasUserList) userLists.size else 0)

    appLogRepository?.log(
      LogLevel.INFO,
      LogCategory.DATA,
      "Backup",
      "Restored backup: playlists=$restoredPlaylistCount, tracks=$trackCount, settings=$restoredSettings",
    )
    BackupRestoreSummary(
      restoredPlaylistCount = restoredPlaylistCount,
      restoredTrackCount = trackCount,
      restoredSettings = restoredSettings,
    )
  }

  private fun writeBackupFile(dir: File): File {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    val file = File(dir, "xmusic-backup-$stamp.json")
    file.writeText(exportAllBackupJson(), Charsets.UTF_8)
    return file
  }
}
