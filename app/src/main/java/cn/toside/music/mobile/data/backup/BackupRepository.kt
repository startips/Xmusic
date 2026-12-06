package cn.toside.music.mobile.data.backup

import android.content.Context
import android.net.Uri
import android.os.Environment
import cn.toside.music.mobile.data.dsp.AudioEffectsRepository
import cn.toside.music.mobile.data.musicsdk.common.MusicTrack
import cn.toside.music.mobile.data.stats.ListeningStatsRepository
import cn.toside.music.mobile.data.storage.PlaylistRepository
import cn.toside.music.mobile.data.storage.SettingsRepository
import cn.toside.music.mobile.data.storage.UserPlaylistInfo
import cn.toside.music.mobile.storage.XmusicStorageEngine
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
  private val context: Context,
  private val storageEngine: XmusicStorageEngine,
  private val settingsRepository: SettingsRepository,
  private val playlistRepository: PlaylistRepository,
  private val audioEffectsRepository: AudioEffectsRepository,
  private val listeningStatsRepository: ListeningStatsRepository,
) {
  companion object {
    const val TYPE_ALL = "xmusic_all_v1"
    const val KEY_DISLIKE = "@dislike_list"

    internal fun buildAllBackupObject(
      defaultTracks: List<MusicTrack>,
      loveTracks: List<MusicTrack>,
      userLists: List<UserPlaylistInfo>,
      userListTracks: Map<String, List<MusicTrack>>,
      rawSettingsJson: String?,
      rawDislike: String?,
      rawStatsJson: String?,
      rawEqProfilesJson: String?,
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

      return JSONObject().apply {
        put("type", TYPE_ALL)
        put("version", 1)
        put("exportedAt", exportedAtMs)
        put("playList", playListObj)
        put("setting", settingObj)
        put("dislikeRules", rawDislike ?: "")
        if (statsObj != null) put("listeningStats", statsObj)
        if (eqObj != null) put("eqProfiles", eqObj)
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

    /**
     * Parses single-playlist backup files in either GZIP-compressed `.lxmc` format
     * or plain UTF-8 `.json` (`playListPart`, `playListPart_v2`, or generic `{name, list/tracks}`).
     */
    fun parseSinglePlaylistBytes(rawBytes: ByteArray): Pair<String, List<MusicTrack>> {
      require(rawBytes.isNotEmpty()) { "Empty playlist file" }
      val jsonText = if (rawBytes.size >= 2 && rawBytes[0] == 0x1f.toByte() && rawBytes[1] == 0x8b.toByte()) {
        GZIPInputStream(ByteArrayInputStream(rawBytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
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
    return buildAllBackupObject(
      defaultTracks = defaultTracks,
      loveTracks = loveTracks,
      userLists = userLists,
      userListTracks = userMap,
      rawSettingsJson = rawSettings,
      rawDislike = rawDislike,
      rawStatsJson = rawStats,
      rawEqProfilesJson = rawEq,
    ).toString(2)
  }

  suspend fun exportAllToFile(): File = withContext(Dispatchers.IO) {
    val rootDir = File(
      Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
      "Xmusic/Backups",
    )
    if (!rootDir.exists() && !rootDir.mkdirs()) {
      val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "Backups").apply { mkdirs() }
      return@withContext writeBackupFile(fallbackDir)
    }
    runCatching { writeBackupFile(rootDir) }.getOrElse {
      val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "Backups").apply { mkdirs() }
      writeBackupFile(fallbackDir)
    }
  }

  suspend fun exportAllToUri(uri: Uri) = withContext(Dispatchers.IO) {
    val json = exportAllBackupJson()
    context.contentResolver.openOutputStream(uri)?.use { out ->
      out.write(json.toByteArray(Charsets.UTF_8))
      out.flush()
    } ?: error("Cannot open output stream for backup URI")
  }

  suspend fun importBackupFromUri(uri: Uri): BackupRestoreSummary = withContext(Dispatchers.IO) {
    val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
      ?: error("Cannot read backup file")
    restoreAllBackupJson(raw)
  }

  suspend fun importSinglePlaylistFromUri(uri: Uri): Pair<UserPlaylistInfo, Int> = withContext(Dispatchers.IO) {
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
      ?: error("Cannot read playlist file")
    val (name, tracks) = parseSinglePlaylistBytes(bytes)
    val created = playlistRepository.createUserPlaylist(name = name, initialTracks = tracks)
    created to tracks.size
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
    context.contentResolver.openOutputStream(uri)?.use { out ->
      out.write(payload.toByteArray(Charsets.UTF_8))
      out.flush()
    } ?: error("Cannot open output stream for playlist export")
  }

  fun restoreAllBackupJson(rawJson: String): BackupRestoreSummary {
    val root = JSONObject(rawJson)
    val type = root.optString("type", "")
    val hasPlayList = root.has("playList") || root.has("defaultList") || root.has("loveList")
    if (type.isNotEmpty() && type != TYPE_ALL && type != "playList" && !hasPlayList) {
      error("Unsupported backup format: $type")
    }
    val (defaultList, loveList, userLists) = parsePlaylistPayload(root)
    var trackCount = 0
    if (defaultList.isNotEmpty() || root.optJSONObject("playList")?.has("defaultList") == true) {
      playlistRepository.replacePlaylistTracks(PlaylistRepository.LIST_ID_DEFAULT, defaultList)
      trackCount += defaultList.size
    }
    if (loveList.isNotEmpty() || root.optJSONObject("playList")?.has("loveList") == true) {
      playlistRepository.replacePlaylistTracks(PlaylistRepository.LIST_ID_LOVE, loveList)
      trackCount += loveList.size
    }
    if (userLists.isNotEmpty()) {
      val infos = userLists.map { it.first }
      storageEngine.setItem(
        PlaylistRepository.KEY_USER_LIST,
        JSONArray().apply { infos.forEach { put(it.toJson()) } }.toString(),
      )
      for ((info, tracks) in userLists) {
        val arr = JSONArray().apply { tracks.forEach { put(it.toStorageJson()) } }
        storageEngine.overwritePlaylistTracks(info.id, arr.toString())
        trackCount += tracks.size
      }
      playlistRepository.refreshAll()
    }

    var restoredSettings = false
    root.optJSONObject("setting")?.let { sObj ->
      storageEngine.setItem(SettingsRepository.KEY_SETTING, sObj.toString())
      val parsed = SettingsRepository.parseSettingsJson(sObj.toString())
      settingsRepository.update { parsed }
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

    return BackupRestoreSummary(
      restoredPlaylistCount = userLists.size + 2,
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
