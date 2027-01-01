using System.Globalization;

namespace Xmusic.App.Localization;

/// <summary>
/// Runtime zh-CN / en-US localization table enabling instant language switching without restart.
/// Keys mirror `Strings/zh-CN/Resources.resw` and `Strings/en-US/Resources.resw`.
/// </summary>
public static class AppStrings
{
    public static bool IsChinese { get; private set; } = DetectDefaultChinese();

    public static void SetLanguage(string? langId)
    {
        if (string.IsNullOrWhiteSpace(langId))
        {
            IsChinese = DetectDefaultChinese();
            return;
        }
        IsChinese = langId.StartsWith("zh", StringComparison.OrdinalIgnoreCase);
    }

    private static bool DetectDefaultChinese()
    {
        try
        {
            return CultureInfo.CurrentUICulture.Name.StartsWith("zh", StringComparison.OrdinalIgnoreCase);
        }
        catch
        {
            return false;
        }
    }

    public static string T(string en, string zh) => IsChinese ? zh : en;
}
