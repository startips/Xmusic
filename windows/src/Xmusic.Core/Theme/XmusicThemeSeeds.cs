namespace Xmusic.Core.Theme;

public sealed record XmusicThemeSeed(string Id, string HexColor, byte R, byte G, byte B);

/// <summary>
/// Brand theme seed palette shared 1:1 with Android (XmusicThemeSeed.kt) and macOS (XmusicThemeSeeds).
/// </summary>
public static class XmusicThemeSeeds
{
    public const string DefaultSeedId = "xmusic";
    public const string AndroidDynamicSeedId = "dynamic";

    public static readonly IReadOnlyList<XmusicThemeSeed> Options =
    [
        new("xmusic", "#4DAF7C", 0x4D, 0xAF, 0x7C),
        new("ocean",  "#3B82CE", 0x3B, 0x82, 0xCE),
        new("iris",   "#7C5CCC", 0x7C, 0x5C, 0xCC),
        new("coral",  "#DA5C72", 0xDA, 0x5C, 0x72),
        new("amber",  "#D4842A", 0xD4, 0x84, 0x2A),
        new("slate",  "#5C7682", 0x5C, 0x76, 0x82),
    ];

    public static XmusicThemeSeed Find(string? id)
    {
        if (!string.IsNullOrWhiteSpace(id))
        {
            foreach (var opt in Options)
            {
                if (string.Equals(opt.Id, id, StringComparison.OrdinalIgnoreCase))
                {
                    return opt;
                }
            }
        }
        return Options[0];
    }

    public static bool IsValidSyncedSeedId(string? id)
    {
        if (string.IsNullOrWhiteSpace(id)) return false;
        if (string.Equals(id, AndroidDynamicSeedId, StringComparison.Ordinal)) return true;
        foreach (var opt in Options)
        {
            if (string.Equals(opt.Id, id, StringComparison.Ordinal)) return true;
        }
        return false;
    }
}
