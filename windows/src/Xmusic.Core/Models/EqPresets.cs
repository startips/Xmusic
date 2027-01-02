using System.Text.Json;
using System.Text.Json.Nodes;

namespace Xmusic.Core.Models;

public sealed record EqPresetDefinition(
    string Id,
    string NameEn,
    string NameZh,
    int[] BandsMb,
    int BassBoostPermille = 0,
    int LoudnessGainMb = 0
);

/// <summary>
/// 5-band parametric EQ presets (60 / 230 / 910 / 3600 / 14000 Hz) &amp; `@xmusic_eq_profiles_v1` sync codec
/// aligned 1:1 with Android &amp; macOS DspConfig.
/// </summary>
public static class EqPresets
{
    public const string KeyEqProfiles = "@xmusic_eq_profiles_v1";

    public static readonly IReadOnlyList<EqPresetDefinition> BuiltIn =
    [
        new("flat",       "Flat",       "原声均衡", [0, 0, 0, 0, 0]),
        new("bass",       "Bass Boost", "低音增强", [600, 350, 0, 100, 200], BassBoostPermille: 450),
        new("vocal",      "Vocal",      "人声清澈", [-200, 100, 450, 350, 100]),
        new("electronic", "Electronic", "电子律动", [500, 200, -100, 300, 450], BassBoostPermille: 300),
        new("rock",       "Rock",       "摇滚现场", [450, 150, -150, 300, 400]),
        new("classical",  "Classical",  "古典厅堂", [200, 100, -100, 200, 350]),
    ];

    public static EqPresetDefinition Find(string? id)
    {
        if (!string.IsNullOrWhiteSpace(id))
        {
            foreach (var p in BuiltIn)
            {
                if (string.Equals(p.Id, id, StringComparison.OrdinalIgnoreCase)) return p;
            }
        }
        return BuiltIn[0];
    }

    public static JsonObject ExportSyncableProfiles(string? existingRaw)
    {
        if (!string.IsNullOrWhiteSpace(existingRaw))
        {
            try
            {
                if (JsonNode.Parse(existingRaw) is JsonObject obj && (obj["customProfiles"] ?? obj["profiles"]) is JsonArray profiles)
                {
                    return new JsonObject { ["customProfiles"] = profiles.DeepClone() };
                }
            }
            catch (JsonException) { }
        }
        return new JsonObject
        {
            ["customProfiles"] = new JsonArray(),
        };
    }
}
