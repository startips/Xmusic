using System.Net;
using Xmusic.Core.Models;
using Xmusic.Core.Playback;
using Xmusic.Core.Security;
using Xmusic.Core.Theme;
using Xunit;

namespace Xmusic.Core.Tests;

public sealed class XmusicCoreTests
{
    [Fact]
    public void SettingsCodec_RoundTripsWindowsLocalKeys_AndExcludesFromSync()
    {
        const string androidSeedRaw = """{"theme.id":"dynamic","android.customFlag":true,"macos.useSystemAccent":true}""";
        var parsed = SettingsCodec.ParseSettingsJson(androidSeedRaw);
        Assert.Equal(XmusicThemeSeeds.AndroidDynamicSeedId, parsed.ThemeSeedId);
        Assert.Equal(InterfaceMotion.Lively, parsed.WinInterfaceMotion);
        Assert.Equal(ProgressEffect.Wave, parsed.WinProgressEffect);
        Assert.Null(parsed.WinUpdateChannel);

        var updated = parsed with
        {
            WinUseSystemAccent = true,
            WinWasapiExclusive = true,
            WinProgressEffect = ProgressEffect.Bars,
            WinInterfaceMotion = InterfaceMotion.Calm,
            WinUpdateChannel = WindowsUpdateChannel.Dev,
        };

        var merged = SettingsCodec.MergeSettingsJson(androidSeedRaw, updated);
        var reparsed = SettingsCodec.ParseSettingsJson(merged);
        Assert.Equal(XmusicThemeSeeds.AndroidDynamicSeedId, reparsed.ThemeSeedId);
        Assert.True(reparsed.WinUseSystemAccent);
        Assert.True(reparsed.WinWasapiExclusive);
        Assert.Equal(ProgressEffect.Bars, reparsed.WinProgressEffect);
        Assert.Equal(InterfaceMotion.Calm, reparsed.WinInterfaceMotion);
        Assert.Equal(WindowsUpdateChannel.Dev, reparsed.WinUpdateChannel);

        var syncable = SettingsCodec.ExportSyncableSettings(merged, includeApiSource: false);
        Assert.Null(syncable["windows.useSystemAccent"]);
        Assert.Null(syncable["windows.wasapiExclusive"]);
        Assert.Null(syncable["windows.progressEffect"]);
        Assert.Null(syncable["windows.interfaceMotion"]);
        Assert.Null(syncable["windows.updateChannel"]);
        Assert.Null(syncable["macos.useSystemAccent"]);
        Assert.Null(syncable["common.apiSource"]);
        Assert.Equal("dynamic", syncable["theme.id"]?.GetValue<string>());
        Assert.True(syncable["android.customFlag"]?.GetValue<bool>());
    }

    [Fact]
    public void DspEngine_SanitizesNaN_AndEnforcesCeilingLimiter()
    {
        var dsp = new XmusicDspEngine(48000);
        dsp.Configure(48000, new DspParameters(true, 1200, 600, 0, 0, 0, 800, 1200, false));

        float[] buf = [float.NaN, float.PositiveInfinity, 2.5f, -2.5f, 1.8f, -1.8f];
        dsp.ProcessStereoInterleaved(buf);

        foreach (var s in buf)
        {
            Assert.True(float.IsFinite(s));
            Assert.InRange(s, -(float)XmusicDspEngine.LimiterCeiling - 1e-4f, (float)XmusicDspEngine.LimiterCeiling + 1e-4f);
        }
    }

    [Fact]
    public void SpectrumAnalyzer_DetectsLowFrequencyBeatEnergy()
    {
        var analyzer = new AudioSpectrumAnalyzer();
        float[] sine = new float[AudioSpectrumAnalyzer.FftSize];
        for (int i = 0; i < sine.Length; i++)
        {
            sine[i] = 0.8f * MathF.Sin(2f * MathF.PI * 100f * i / 48000f);
        }
        analyzer.SubmitMonoSamples(sine);

        Span<float> bands = stackalloc float[AudioSpectrumAnalyzer.BandCount];
        float bass = analyzer.SampleBands(bands);
        Assert.True(bass > 0.25f, $"Expected strong bass energy, got {bass}");
    }

    [Theory]
    [InlineData("https://music.163.com/api/search", true)]
    [InlineData("http://127.0.0.1:8080/test", false)]
    [InlineData("http://10.0.0.1/internal", false)]
    [InlineData("http://100.64.0.1/cgnat", false)]
    [InlineData("http://169.254.169.254/latest/meta-data", false)]
    [InlineData("http://192.168.1.1/admin", false)]
    [InlineData("http://[fc00::1]/ula", false)]
    [InlineData("http://[fe80::1%25eth0]/zone", false)]
    [InlineData("http://printer.local/status", false)]
    [InlineData("file:///C:/Windows/System32/cmd.exe", false)]
    public void ScriptUrlValidator_FailClosedRules(string url, bool expectedAllowed)
    {
        var res = ScriptUrlValidator.ValidateStatic(url);
        Assert.Equal(expectedAllowed, res.IsAllowed);
    }

    [Fact]
    public void ScriptUrlValidator_BlocksMappedIpv4Loopback()
    {
        var mapped = IPAddress.Parse("::ffff:127.0.0.1");
        Assert.False(ScriptUrlValidator.ValidateIpAddress(mapped).IsAllowed);
    }
}
