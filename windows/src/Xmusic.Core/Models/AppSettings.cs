using System.Text.Json;
using System.Text.Json.Nodes;
using Xmusic.Core.Theme;

namespace Xmusic.Core.Models;

public enum ThemeMode { System, Light, Dark }
public enum PlayMode { ListLoop, SingleLoop, Random, ListOrder }
public enum ProgressEffect { Wave, Bars, Off }
public enum InterfaceMotion { Lively, Calm }
public enum WindowsBackdropStyle { MicaAlt, Mica, Acrylic, None }
public enum WindowsUpdateChannel { Stable, Dev }

public sealed record AppSettings
{
    public ThemeMode ThemeMode { get; init; } = ThemeMode.System;
    public string ThemeSeedId { get; init; } = XmusicThemeSeeds.DefaultSeedId;
    public string? CustomSeedColor { get; init; }
    public bool DynamicBg { get; init; } = true;
    public bool DynamicCoverColor { get; init; } = true;
    public string? LangId { get; init; }
    public string ApiSource { get; init; } = string.Empty;
    public bool AutoSwitchApiSource { get; init; } = true;
    public bool AutoSwitchPlatform { get; init; } = true;
    public bool AutoSwitchQuality { get; init; } = true;
    public string PlayQuality { get; init; } = "320k";
    public bool ShowLyricTranslation { get; init; } = true;
    public bool ShowLyricRoma { get; init; }
    public bool ShowAlbumName { get; init; }
    public int CacheMaxSizeMb { get; init; } = 1024;
    public bool EqEnabled { get; init; }
    public string EqPreset { get; init; } = "flat";
    public int[] EqBands { get; init; } = [0, 0, 0, 0, 0];
    public int BassBoost { get; init; }
    public int LoudnessGain { get; init; }
    public bool VolumeNorm { get; init; }
    public bool SoftPlayPause { get; init; } = true;
    public bool SavePlayTime { get; init; } = true;
    public int CrossfadeDurationSec { get; init; } = 2;
    public bool DesktopLyricEnabled { get; init; }
    public bool DesktopLyricLocked { get; init; }
    public int DesktopLyricFontSize { get; init; } = 18;
    public string UpdateChannel { get; init; } = "stable";

    // Windows-local settings (`windows.*` prefix — strictly excluded from cloud sync)
    public bool WinUseSystemAccent { get; init; }
    public WindowsBackdropStyle WinBackdropStyle { get; init; } = WindowsBackdropStyle.MicaAlt;
    public bool WinMinimizeToTrayOnClose { get; init; } = true;
    public string? WinOutputDeviceId { get; init; }
    public bool WinWasapiExclusive { get; init; }
    public PlayMode WinPlayMode { get; init; } = PlayMode.ListLoop;
    public ProgressEffect WinProgressEffect { get; init; } = ProgressEffect.Wave;
    public InterfaceMotion WinInterfaceMotion { get; init; } = InterfaceMotion.Lively;
    public WindowsUpdateChannel? WinUpdateChannel { get; init; }
    public int? WinWindowWidth { get; init; }
    public int? WinWindowHeight { get; init; }
    public int? WinWindowX { get; init; }
    public int? WinWindowY { get; init; }
    public bool WinWindowMaximized { get; init; }
    public int WinVolumePercent { get; init; } = 85;
}

/// <summary>
/// AOT-safe `@setting_v1` JSON codec that preserves unknown cross-platform keys verbatim
/// and strictly honors Android/macOS/Windows local-only sync exclusion boundaries.
/// </summary>
public static class SettingsCodec
{
    public const string KeySetting = "@setting_v1";
    public const string WinLocalPrefix = "windows.";
    public const string MacLocalPrefix = "macos.";

    public static readonly IReadOnlySet<string> LocalOnlySettingKeys = new HashSet<string>(StringComparer.Ordinal)
    {
        "desktopLyric.enable",
        "desktopLyric.isLock",
        "player.cacheSize",
        "common.isEnableUserApiLog",
        "common.isEnableSyncLog",
        "car.mode",
        "car.uiScalePercent",
        "car.keepScreenOn",
        "car.ignoreAudioFocus",
    };

    public static readonly IReadOnlySet<string> ApiSourceSettingKeys = new HashSet<string>(StringComparer.Ordinal)
    {
        "common.apiSource",
        "common.apiSourcePriority",
        "common.apiSourceDisabledFallbackIds",
    };

    public static bool IsLocalOnlyKey(string key) =>
        LocalOnlySettingKeys.Contains(key)
        || key.StartsWith(WinLocalPrefix, StringComparison.Ordinal)
        || key.StartsWith(MacLocalPrefix, StringComparison.Ordinal);

    public static AppSettings ParseSettingsJson(string? rawJson)
    {
        var obj = ParseJsonObject(rawJson);
        var bands = new int[5];
        if (obj["player.eqBands"] is JsonArray arr && arr.Count == 5)
        {
            for (int i = 0; i < 5; i++)
            {
                bands[i] = Math.Clamp(GetInt(arr[i], 0), -1500, 1500);
            }
        }

        var seedId = GetNonEmptyString(obj["theme.id"]);
        if (!XmusicThemeSeeds.IsValidSyncedSeedId(seedId))
        {
            seedId = XmusicThemeSeeds.DefaultSeedId;
        }

        return new AppSettings
        {
            ThemeMode = ParseThemeMode(GetNonEmptyString(obj["common.themeMode"])),
            ThemeSeedId = seedId!,
            CustomSeedColor = GetNonEmptyString(obj["theme.customSeed"]),
            DynamicBg = GetBool(obj["theme.dynamicBg"], true),
            DynamicCoverColor = GetBool(obj["theme.dynamicCoverColor"], true),
            LangId = GetNonEmptyString(obj["common.langId"]),
            ApiSource = GetNonEmptyString(obj["common.apiSource"]) ?? string.Empty,
            AutoSwitchApiSource = GetBool(obj["player.autoSwitchApiSource"], true),
            AutoSwitchPlatform = GetBool(obj["player.autoSwitchPlatform"], true),
            AutoSwitchQuality = GetBool(obj["player.autoSwitchQuality"], true),
            PlayQuality = GetNonEmptyString(obj["player.playQuality"]) ?? "320k",
            ShowLyricTranslation = GetBool(obj["player.isShowLyricTranslation"], true),
            ShowLyricRoma = GetBool(obj["player.isShowLyricRoma"], false),
            ShowAlbumName = GetBool(obj["list.isShowAlbumName"], false),
            CacheMaxSizeMb = Math.Clamp(GetInt(obj["player.cacheSize"], 1024), 0, 65_536),
            EqEnabled = GetBool(obj["player.eqEnabled"], false),
            EqPreset = GetNonEmptyString(obj["player.eqPreset"]) ?? "flat",
            EqBands = bands,
            BassBoost = Math.Clamp(GetInt(obj["player.bassBoost"], 0), 0, 1000),
            LoudnessGain = Math.Clamp(GetInt(obj["player.loudnessGain"], 0), 0, 1500),
            VolumeNorm = GetBool(obj["player.volumeNorm"], false),
            SoftPlayPause = GetBool(obj["player.isSoftPlayPause"], true),
            SavePlayTime = GetBool(obj["player.isSavePlayTime"], true),
            CrossfadeDurationSec = Math.Clamp(GetInt(obj["player.crossfadeDuration"], 2), 0, 12),
            DesktopLyricEnabled = GetBool(obj["desktopLyric.enable"], false),
            DesktopLyricLocked = GetBool(obj["desktopLyric.isLock"], false),
            DesktopLyricFontSize = Math.Clamp(GetInt(obj["desktopLyric.textSize"], 18), 12, 32),
            UpdateChannel = GetNonEmptyString(obj["common.updateChannel"]) == "dev" ? "dev" : "stable",
            WinUseSystemAccent = GetBool(obj["windows.useSystemAccent"], false),
            WinBackdropStyle = ParseBackdropStyle(GetNonEmptyString(obj["windows.backdropStyle"])),
            WinMinimizeToTrayOnClose = GetBool(obj["windows.minimizeToTrayOnClose"], true),
            WinOutputDeviceId = GetNonEmptyString(obj["windows.outputDeviceId"]),
            WinWasapiExclusive = GetBool(obj["windows.wasapiExclusive"], false),
            WinPlayMode = ParsePlayMode(GetNonEmptyString(obj["windows.playMode"])),
            WinProgressEffect = ParseProgressEffect(GetNonEmptyString(obj["windows.progressEffect"])),
            WinInterfaceMotion = ParseInterfaceMotion(GetNonEmptyString(obj["windows.interfaceMotion"])),
            WinUpdateChannel = ParseUpdateChannel(GetNonEmptyString(obj["windows.updateChannel"])),
            WinWindowWidth = GetOptionalInt(obj["windows.windowWidth"], 780, 7680),
            WinWindowHeight = GetOptionalInt(obj["windows.windowHeight"], 540, 4320),
            WinWindowX = GetOptionalInt(obj["windows.windowX"], -16384, 16384),
            WinWindowY = GetOptionalInt(obj["windows.windowY"], -16384, 16384),
            WinWindowMaximized = GetBool(obj["windows.windowMaximized"], false),
            WinVolumePercent = Math.Clamp(GetInt(obj["windows.volumePercent"], 85), 0, 100),
        };
    }

    public static string MergeSettingsJson(string? existingRawJson, AppSettings settings)
    {
        var obj = ParseJsonObject(existingRawJson);
        obj["version"] ??= "2.1";
        obj["common.themeMode"] = settings.ThemeMode switch
        {
            ThemeMode.Light => "light",
            ThemeMode.Dark => "dark",
            _ => "system",
        };
        obj["theme.id"] = XmusicThemeSeeds.IsValidSyncedSeedId(settings.ThemeSeedId)
            ? settings.ThemeSeedId
            : XmusicThemeSeeds.DefaultSeedId;
        obj["theme.customSeed"] = string.IsNullOrEmpty(settings.CustomSeedColor) ? null : settings.CustomSeedColor;
        obj["theme.dynamicBg"] = settings.DynamicBg;
        obj["theme.dynamicCoverColor"] = settings.DynamicCoverColor;
        obj["common.langId"] = string.IsNullOrEmpty(settings.LangId) ? null : settings.LangId;
        obj["common.apiSource"] = settings.ApiSource;
        obj["player.autoSwitchApiSource"] = settings.AutoSwitchApiSource;
        obj["player.autoSwitchPlatform"] = settings.AutoSwitchPlatform;
        obj["player.autoSwitchQuality"] = settings.AutoSwitchQuality;
        obj["player.playQuality"] = settings.PlayQuality;
        obj["player.isShowLyricTranslation"] = settings.ShowLyricTranslation;
        obj["player.isShowLyricRoma"] = settings.ShowLyricRoma;
        obj["list.isShowAlbumName"] = settings.ShowAlbumName;
        obj["player.cacheSize"] = Math.Clamp(settings.CacheMaxSizeMb, 0, 65_536).ToString();
        obj["player.eqEnabled"] = settings.EqEnabled;
        obj["player.eqPreset"] = settings.EqPreset;

        var bands = new JsonArray();
        var srcBands = settings.EqBands.Length == 5 ? settings.EqBands : [0, 0, 0, 0, 0];
        for (int i = 0; i < 5; i++)
        {
            bands.Add((JsonNode)JsonValue.Create(Math.Clamp(srcBands[i], -1500, 1500)));
        }
        obj["player.eqBands"] = bands;

        obj["player.bassBoost"] = Math.Clamp(settings.BassBoost, 0, 1000);
        obj["player.loudnessGain"] = Math.Clamp(settings.LoudnessGain, 0, 1500);
        obj["player.volumeNorm"] = settings.VolumeNorm;
        obj["player.isSoftPlayPause"] = settings.SoftPlayPause;
        obj["player.isSavePlayTime"] = settings.SavePlayTime;
        obj["player.crossfadeDuration"] = Math.Clamp(settings.CrossfadeDurationSec, 0, 12).ToString();
        obj["desktopLyric.enable"] = settings.DesktopLyricEnabled;
        obj["desktopLyric.isLock"] = settings.DesktopLyricLocked;
        obj["desktopLyric.textSize"] = Math.Clamp(settings.DesktopLyricFontSize, 12, 32);
        obj["common.updateChannel"] = settings.UpdateChannel == "dev" ? "dev" : "stable";

        obj["windows.useSystemAccent"] = settings.WinUseSystemAccent;
        obj["windows.backdropStyle"] = settings.WinBackdropStyle switch
        {
            WindowsBackdropStyle.Mica => "mica",
            WindowsBackdropStyle.Acrylic => "acrylic",
            WindowsBackdropStyle.None => "none",
            _ => "micaAlt",
        };
        obj["windows.minimizeToTrayOnClose"] = settings.WinMinimizeToTrayOnClose;
        if (!string.IsNullOrEmpty(settings.WinOutputDeviceId))
        {
            obj["windows.outputDeviceId"] = settings.WinOutputDeviceId;
        }
        else
        {
            obj.Remove("windows.outputDeviceId");
        }
        obj["windows.wasapiExclusive"] = settings.WinWasapiExclusive;
        obj["windows.playMode"] = settings.WinPlayMode switch
        {
            PlayMode.SingleLoop => "singleLoop",
            PlayMode.Random => "random",
            PlayMode.ListOrder => "listOrder",
            _ => "listLoop",
        };
        obj["windows.progressEffect"] = settings.WinProgressEffect switch
        {
            ProgressEffect.Bars => "bars",
            ProgressEffect.Off => "off",
            _ => "wave",
        };
        obj["windows.interfaceMotion"] = settings.WinInterfaceMotion == InterfaceMotion.Calm ? "calm" : "lively";
        if (settings.WinUpdateChannel is { } ch)
        {
            obj["windows.updateChannel"] = ch == WindowsUpdateChannel.Dev ? "dev" : "stable";
        }
        else
        {
            obj.Remove("windows.updateChannel");
        }

        if (settings.WinWindowWidth is { } ww) obj["windows.windowWidth"] = Math.Clamp(ww, 780, 7680);
        else obj.Remove("windows.windowWidth");
        if (settings.WinWindowHeight is { } wh) obj["windows.windowHeight"] = Math.Clamp(wh, 540, 4320);
        else obj.Remove("windows.windowHeight");
        if (settings.WinWindowX is { } wx) obj["windows.windowX"] = Math.Clamp(wx, -16384, 16384);
        else obj.Remove("windows.windowX");
        if (settings.WinWindowY is { } wy) obj["windows.windowY"] = Math.Clamp(wy, -16384, 16384);
        else obj.Remove("windows.windowY");
        obj["windows.windowMaximized"] = settings.WinWindowMaximized;
        obj["windows.volumePercent"] = Math.Clamp(settings.WinVolumePercent, 0, 100);

        return SerializeSortedJson(obj);
    }

    /// <summary>
    /// Applies only keys changed between <paramref name="previous"/> and <paramref name="current"/>
    /// onto <paramref name="existingRawJson"/>, so a UI-thread save (such as window bounds) never
    /// overwrites cloud settings pulled in the background while a UI callback was queued.
    /// </summary>
    public static string MergeSettingsDeltaJson(string? existingRawJson, AppSettings previous, AppSettings current)
    {
        if (string.IsNullOrWhiteSpace(existingRawJson))
        {
            return MergeSettingsJson(null, current);
        }

        var obj = ParseJsonObject(existingRawJson);
        var prevObj = ParseJsonObject(MergeSettingsJson(null, previous));
        var currObj = ParseJsonObject(MergeSettingsJson(null, current));
        obj["version"] ??= "2.1";

        foreach (var (key, currVal) in currObj)
        {
            if (!prevObj.TryGetPropertyValue(key, out var prevVal) || !JsonNode.DeepEquals(prevVal, currVal))
            {
                obj[key] = currVal?.DeepClone();
            }
        }
        foreach (var (key, _) in prevObj)
        {
            if (!currObj.ContainsKey(key))
            {
                obj.Remove(key);
            }
        }

        return SerializeSortedJson(obj);
    }

    public static JsonObject ExportSyncableSettings(string? rawJson, bool includeApiSource)
    {
        var src = ParseJsonObject(rawJson);
        var outObj = new JsonObject();
        foreach (var kv in src.OrderBy(k => k.Key, StringComparer.Ordinal))
        {
            if (IsLocalOnlyKey(kv.Key)) continue;
            if (!includeApiSource && ApiSourceSettingKeys.Contains(kv.Key)) continue;
            outObj[kv.Key] = kv.Value?.DeepClone();
        }
        return outObj;
    }

    private static JsonObject ParseJsonObject(string? rawJson)
    {
        if (string.IsNullOrWhiteSpace(rawJson)) return new JsonObject();
        try
        {
            return JsonNode.Parse(rawJson) as JsonObject ?? new JsonObject();
        }
        catch (JsonException)
        {
            return new JsonObject();
        }
    }

    private static string SerializeSortedJson(JsonObject obj)
    {
        var sorted = new JsonObject();
        foreach (var kv in obj.OrderBy(k => k.Key, StringComparer.Ordinal))
        {
            sorted[kv.Key] = kv.Value?.DeepClone();
        }
        return sorted.ToJsonString();
    }

    private static string? GetNonEmptyString(JsonNode? node)
    {
        if (node is JsonValue v && v.TryGetValue<string>(out var s))
        {
            var trimmed = s.Trim();
            return trimmed.Length > 0 ? trimmed : null;
        }
        return null;
    }

    private static bool GetBool(JsonNode? node, bool fallback)
    {
        if (node is JsonValue v)
        {
            if (v.TryGetValue<bool>(out var b)) return b;
            if (v.TryGetValue<string>(out var s) && bool.TryParse(s, out var parsed)) return parsed;
        }
        return fallback;
    }

    private static int GetInt(JsonNode? node, int fallback)
    {
        if (node is JsonValue v)
        {
            if (v.TryGetValue<int>(out var i)) return i;
            if (v.TryGetValue<double>(out var d)) return (int)Math.Round(d);
            if (v.TryGetValue<string>(out var s) && int.TryParse(s, out var parsed)) return parsed;
        }
        return fallback;
    }

    private static int? GetOptionalInt(JsonNode? node, int min, int max)
    {
        if (node is JsonValue v)
        {
            if (v.TryGetValue<int>(out var i)) return Math.Clamp(i, min, max);
            if (v.TryGetValue<double>(out var d)) return Math.Clamp((int)Math.Round(d), min, max);
            if (v.TryGetValue<string>(out var s) && int.TryParse(s, out var parsed)) return Math.Clamp(parsed, min, max);
        }
        return null;
    }

    private static ThemeMode ParseThemeMode(string? s) => s?.ToLowerInvariant() switch
    {
        "light" => ThemeMode.Light,
        "dark" => ThemeMode.Dark,
        _ => ThemeMode.System,
    };

    private static PlayMode ParsePlayMode(string? s) => s switch
    {
        "singleLoop" => PlayMode.SingleLoop,
        "random" => PlayMode.Random,
        "listOrder" => PlayMode.ListOrder,
        _ => PlayMode.ListLoop,
    };

    private static ProgressEffect ParseProgressEffect(string? s) => s?.ToLowerInvariant() switch
    {
        "bars" => ProgressEffect.Bars,
        "off" => ProgressEffect.Off,
        _ => ProgressEffect.Wave,
    };

    private static InterfaceMotion ParseInterfaceMotion(string? s) => s?.ToLowerInvariant() switch
    {
        "calm" => InterfaceMotion.Calm,
        _ => InterfaceMotion.Lively,
    };

    private static WindowsBackdropStyle ParseBackdropStyle(string? s) => s?.ToLowerInvariant() switch
    {
        "mica" => WindowsBackdropStyle.Mica,
        "acrylic" => WindowsBackdropStyle.Acrylic,
        "none" => WindowsBackdropStyle.None,
        _ => WindowsBackdropStyle.MicaAlt,
    };

    private static WindowsUpdateChannel? ParseUpdateChannel(string? s) => s?.ToLowerInvariant() switch
    {
        "stable" => WindowsUpdateChannel.Stable,
        "dev" => WindowsUpdateChannel.Dev,
        _ => null,
    };
}
