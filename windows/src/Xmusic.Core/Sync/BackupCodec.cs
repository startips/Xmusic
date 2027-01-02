using System.Text.Json;
using System.Text.Json.Nodes;
using Xmusic.Core.Models;
using Xmusic.Core.Radio;
using Xmusic.Core.Storage;

namespace Xmusic.Core.Sync;

/// <summary>
/// Cross-platform full backup export/restore (`xmusic_all_v1`) compatible with Android &amp; macOS BackupCodec.
/// </summary>
public static class BackupCodec
{
    public const string TypeAll = "xmusic_all_v1";

    public static string ExportAllBackupJson(
        XmusicStorageEngine storage,
        PlaylistRepository playlists,
        ListeningStatsRepository stats,
        AppSettings currentSettings)
    {
        string rawSettings = storage.GetItem(SettingsCodec.KeySetting)
            ?? SettingsCodec.MergeSettingsJson(null, currentSettings);

        var root = new JsonObject
        {
            ["type"] = TypeAll,
            ["version"] = 1,
            ["exportedAt"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
            ["playList"] = playlists.ExportSnapshot(includeLocalPaths: true),
            ["setting"] = ParseObj(rawSettings),
            ["dislikeRules"] = storage.GetItem(XmusicSyncClient.KeyDislikeRules) ?? string.Empty,
            ["listeningStats"] = stats.ExportDisplayStats(),
            ["eqProfiles"] = EqPresets.ExportSyncableProfiles(storage.GetItem(EqPresets.KeyEqProfiles)),
        };

        return root.ToJsonString(new JsonSerializerOptions { WriteIndented = true });
    }

    public static (int PlaylistsRestored, bool SettingsRestored) ImportBackupJson(
        string jsonText,
        XmusicStorageEngine storage,
        PlaylistRepository playlists,
        ListeningStatsRepository stats,
        Action<AppSettings, string>? onSettingsRestored = null,
        TasteProfileStore? tasteProfile = null,
        XmusicSyncClient? syncClient = null)
    {
        if (JsonNode.Parse(jsonText) is not JsonObject root)
        {
            throw new JsonException("Invalid backup JSON");
        }

        int restoredCount = 0;
        if (root["playList"] is JsonObject || root["loveList"] is not null || root["userList"] is not null)
        {
            playlists.ApplyRemoteSyncPayload(root, fromBackup: true);
            restoredCount = playlists.GetUserPlaylists().Count + 2;
        }

        if (root["listeningStats"] is JsonObject statsObj)
        {
            bool isPaired = syncClient?.IsPaired ?? HasStoredSyncPairing(storage);
            stats.RestoreFromBackup(statsObj, seedLocalShard: !isPaired);
        }

        if (root["dislikeRules"] is JsonValue dr && dr.TryGetValue<string>(out var rules))
        {
            storage.SetItem(XmusicSyncClient.KeyDislikeRules, rules);
            tasteProfile?.ApplyRules(rules);
            syncClient?.MarkModuleDirty(SyncModules.DislikeRules);
        }

        if (root["eqProfiles"] is JsonObject eqObj)
        {
            string normalizedEq = EqPresets.ExportSyncableProfiles(eqObj.ToJsonString()).ToJsonString();
            storage.SetItem(EqPresets.KeyEqProfiles, normalizedEq);
            syncClient?.MarkModuleDirty(SyncModules.EqProfiles);
        }

        bool settingsRestored = false;
        if (root["setting"] is JsonObject setObj && setObj.Count > 0)
        {
            string merged = setObj.ToJsonString();
            storage.SetItem(SettingsCodec.KeySetting, merged);
            onSettingsRestored?.Invoke(SettingsCodec.ParseSettingsJson(merged), merged);
            syncClient?.MarkModuleDirty(SyncModules.Settings);
            settingsRestored = true;
        }

        return (restoredCount, settingsRestored);
    }

    private static bool HasStoredSyncPairing(XmusicStorageEngine storage)
    {
        var cfg = ParseObj(storage.GetItem(XmusicSyncClient.KeySyncConfig));
        string? serverUrl = cfg["serverUrl"] is JsonValue sv && sv.TryGetValue<string>(out var s) ? s.Trim() : null;
        string? deviceId = cfg["deviceId"] is JsonValue dv && dv.TryGetValue<string>(out var d) ? d.Trim() : null;
        return !string.IsNullOrEmpty(serverUrl) && !string.IsNullOrEmpty(deviceId);
    }

    private static JsonObject ParseObj(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return new JsonObject();
        try { return JsonNode.Parse(raw) as JsonObject ?? new JsonObject(); }
        catch (JsonException) { return new JsonObject(); }
    }
}
