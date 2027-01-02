using System.Net;
using uniffi.xmusic_sdk_ffi;
using Xmusic.Core.Models;
using Xmusic.Core.MusicSdk;
using Xmusic.Core.Playback;
using Xmusic.Core.Security;
using Xunit;

namespace Xmusic.Core.Tests;

public sealed class SourceAndPlaybackTests
{
    [Fact]
    public void DelayedEndFromPreviousSelectionCannotSkipResolvingOrPlayingTrack()
    {
        using var session = new PlaybackSession();
        var first = new MusicTrack("wy_1", "wy", "1", "A", "Artist");
        var second = new MusicTrack("wy_2", "wy", "2", "B", "Artist");
        var a = session.Select(first);
        Assert.True(session.TryStart(a));
        var b = session.Select(second);
        Assert.True(a.IsCancellationRequested);
        Assert.False(session.TryEnd(a));
        Assert.False(session.TryEnd(b));
        Assert.True(session.TryStart(b));
        Assert.False(session.TryStart(b)); // resume
        Assert.False(session.TryEnd(a));
        Assert.Equal(second, session.Track);
        Assert.True(session.TryEnd(b));
        Assert.False(session.TryEnd(b));
        var repeat = session.Select(second);
        Assert.True(session.TryStart(repeat));
        Assert.False(session.TryEnd(b));
        Assert.True(session.TryEnd(repeat));
    }

    [Fact]
    public void FailedNewSourceOrReplacementKeepsWorkingEnvironment()
    {
        var live = new Dictionary<string, NativeUserApiStatus>();
        string? active = null;
        var runtime = new CustomSourceRuntime(
            (script, _) => live[script.id] = script.script switch
            {
                "bad" => new NativeUserApiStatus.Failed(script.id, script.name, "invalid"),
                "waiting" => new NativeUserApiStatus.Initializing(script.id, script.name),
                _ => new NativeUserApiStatus.Ready(script.id, script.name, new()),
            },
            id => live[id],
            id => { active = id; return true; },
            id => live.Remove(id));
        var source = new NativeUserApiScriptInfo("a", "A", "", "", "", "", "ok");
        runtime.Load(source, 1000, true);
        string first = runtime.NativeId("a");
        Assert.Throws<InvalidOperationException>(() => runtime.Load(source with { id = "b", script = "bad" }, 1000, true));
        Assert.Throws<InvalidOperationException>(() => runtime.Load(source with { script = "bad" }, 1000, true));
        Assert.Throws<InvalidOperationException>(() => runtime.Load(source with { script = "waiting" }, 1000, true));
        Assert.Equal(first, active);
        Assert.Equal(first, runtime.NativeId("a"));
        Assert.Equal("a", runtime.ActiveId);
        Assert.Single(live);
        runtime.Load(source with { script = "updated" }, 1000, true);
        Assert.NotEqual(first, active);
        Assert.Equal(active, runtime.NativeId("a"));
        Assert.Single(live);
        runtime.Unload("a");
        Assert.Empty(live);
        Assert.Null(runtime.ActiveId);
    }

    [Fact]
    public async Task SourceAndAudioDownloadsApplyTheSameDestinationPolicyBeforeIo()
    {
        var dir = Directory.CreateTempSubdirectory();
        try
        {
            const string url = "https://localhost/";
            using var sdk = new MusicSdkService(dir.FullName);
            await Assert.ThrowsAsync<BlockedDestinationException>(() => sdk.FetchCustomSourceScriptAsync(url));
            await Assert.ThrowsAsync<BlockedDestinationException>(() => sdk.LoadCustomSourceFromUrlAsync(url));
            var cache = new AudioStreamCache(dir.FullName);
            await Assert.ThrowsAsync<BlockedDestinationException>(() => cache.GetOrDownloadAsync("audio", url, default));
            Assert.Empty(dir.GetFiles());
            Assert.Throws<BlockedDestinationException>(() => PublicHttp.CheckAddresses("music.example", []));
            Assert.Throws<BlockedDestinationException>(() => PublicHttp.CheckAddresses("music.example",
                [IPAddress.Parse("192.0.2.1"), IPAddress.Loopback]));
        }
        finally { dir.Delete(true); }
    }

    [Fact]
    public async Task ScriptSizeIsBoundedWhenResponseLengthIsUnknown()
    {
        using var content = new StreamContent(new MemoryStream(new byte[ScriptUrlValidator.MaxDecompressedResponseBytes + 1]));
        content.Headers.ContentLength = null;
        await Assert.ThrowsAsync<HttpRequestException>(() => PublicHttp.ReadBodyCappedAsync(content, default));
    }

    [Fact]
    public void RedirectPolicyIdentifiesOriginChangesAndSensitiveHeaders()
    {
        var origin = new Uri("https://api.music.example:8443/v1/song");
        Assert.True(WindowsHostHttpClient.IsSameOrigin(origin, new Uri("https://api.music.example:8443/v2/stream")));
        Assert.False(WindowsHostHttpClient.IsSameOrigin(origin, new Uri("https://cdn.other.example:8443/v2/stream")));
        Assert.False(WindowsHostHttpClient.IsSameOrigin(origin, new Uri("http://api.music.example:8443/v2/stream")));
        Assert.False(WindowsHostHttpClient.IsSameOrigin(origin, new Uri("https://api.music.example/v2/stream")));

        Assert.True(WindowsHostHttpClient.IsSensitiveRedirectHeader("Authorization"));
        Assert.True(WindowsHostHttpClient.IsSensitiveRedirectHeader("cookie"));
        Assert.True(WindowsHostHttpClient.IsSensitiveRedirectHeader("Proxy-Authorization"));
        Assert.False(WindowsHostHttpClient.IsSensitiveRedirectHeader("User-Agent"));
    }

    [Fact]
    public void AudioStreamCacheLookupMatchesMinimumValidBytesBoundary()
    {
        var dir = Directory.CreateTempSubdirectory();
        try
        {
            var cache = new AudioStreamCache(dir.FullName);
            string key = AudioStreamCache.MakeKey("wy_1", "320k");
            string path = Path.Combine(dir.FullName, key + ".mp3");

            File.WriteAllBytes(path, new byte[AudioStreamCache.MinValidAudioBytes - 1]);
            Assert.Null(cache.TryGetCompleteFile(key));

            File.WriteAllBytes(path, new byte[AudioStreamCache.MinValidAudioBytes]);
            Assert.Equal(path, cache.TryGetCompleteFile(key));
        }
        finally
        {
            dir.Delete(recursive: true);
        }
    }
}
