using System.Text.Json;
using System.Text.Json.Nodes;
using Xmusic.Core.Models;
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
            ["playList"] = playlists.ExportSyncPayload(),
            ["setting"] = ParseObj(rawSettings),
            ["dislikeRules"] = storage.GetItem(XmusicSyncClient.KeyDislikeRules) ?? string.Empty,
            ["listeningStats"] = stats.ExportSyncShard(),
            ["eqProfiles"] = EqPresets.ExportSyncableProfiles(storage.GetItem(EqPresets.KeyEqProfiles)),
        };

        return root.ToJsonString(new JsonSerializerOptions { WriteIndented = true });
    }

    public static (int PlaylistsRestored, bool SettingsRestored) ImportBackupJson(
        string jsonText,
        XmusicStorageEngine storage,
        PlaylistRepository playlists,
        ListeningStatsRepository stats,
        Action<AppSettings, string>? onSettingsRestored = null)
    {
        if (JsonNode.Parse(jsonText) is not JsonObject root)
        {
            throw new JsonException("Invalid backup JSON");
        }

        int restoredCount = 0;
        if (root["playList"] is JsonObject plObj || root["loveList"] is not null || root["userList"] is not null)
        {
            playlists.ApplyRemoteSyncPayload(root);
            restoredCount = playlists.GetUserPlaylists().Count + 2;
        }

        if (root["listeningStats"] is JsonObject statsObj)
        {
            stats.ApplyRemotePayload(statsObj);
        }

        if (root["dislikeRules"] is JsonValue dr && dr.TryGetValue<string>(out var rules))
        {
            storage.SetItem(XmusicSyncClient.KeyDislikeRules, rules);
        }

        if (root["eqProfiles"] is JsonObject eqObj)
        {
            storage.SetItem(EqPresets.KeyEqProfiles, eqObj.ToJsonString());
        }

        bool settingsRestored = false;
        if (root["setting"] is JsonObject setObj && setObj.Count > 0)
        {
            string merged = setObj.ToJsonString();
            storage.SetItem(SettingsCodec.KeySetting, merged);
            onSettingsRestored?.Invoke(SettingsCodec.ParseSettingsJson(merged), merged);
            settingsRestored = true;
        }

        return (restoredCount, settingsRestored);
    }

    private static JsonObject ParseObj(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return new JsonObject();
        try { return JsonNode.Parse(raw) as JsonObject ?? new JsonObject(); }
        catch (JsonException) { return new JsonObject(); }
    }
}
