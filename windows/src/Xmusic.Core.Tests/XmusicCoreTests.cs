using System.Net;
using Xmusic.Core.Lyric;
using Xmusic.Core.Models;
using Xmusic.Core.MusicSdk;
using Xmusic.Core.Playback;
using Xmusic.Core.Radio;
using Xmusic.Core.Security;
using Xmusic.Core.Storage;
using Xmusic.Core.Sync;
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
            WinWindowWidth = 1440,
            WinWindowHeight = 900,
            WinWindowX = 120,
            WinWindowY = 80,
            WinWindowMaximized = true,
        };

        var merged = SettingsCodec.MergeSettingsJson(androidSeedRaw, updated);
        var reparsed = SettingsCodec.ParseSettingsJson(merged);
        Assert.Equal(XmusicThemeSeeds.AndroidDynamicSeedId, reparsed.ThemeSeedId);
        Assert.True(reparsed.WinUseSystemAccent);
        Assert.True(reparsed.WinWasapiExclusive);
        Assert.Equal(ProgressEffect.Bars, reparsed.WinProgressEffect);
        Assert.Equal(InterfaceMotion.Calm, reparsed.WinInterfaceMotion);
        Assert.Equal(WindowsUpdateChannel.Dev, reparsed.WinUpdateChannel);
        Assert.Equal(1440, reparsed.WinWindowWidth);
        Assert.Equal(900, reparsed.WinWindowHeight);
        Assert.Equal(120, reparsed.WinWindowX);
        Assert.Equal(80, reparsed.WinWindowY);
        Assert.True(reparsed.WinWindowMaximized);

        var syncable = SettingsCodec.ExportSyncableSettings(merged, includeApiSource: false);
        Assert.Null(syncable["windows.useSystemAccent"]);
        Assert.Null(syncable["windows.wasapiExclusive"]);
        Assert.Null(syncable["windows.progressEffect"]);
        Assert.Null(syncable["windows.interfaceMotion"]);
        Assert.Null(syncable["windows.updateChannel"]);
        Assert.Null(syncable["windows.windowWidth"]);
        Assert.Null(syncable["windows.windowHeight"]);
        Assert.Null(syncable["windows.windowMaximized"]);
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
    [InlineData("http://198.18.0.1/fakeip-literal", false)]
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

    [Fact]
    public void ScriptUrlValidator_AllowsDnsResolvedTunFakeIp_WhileBlockingLiteralsAndOtherUla()
    {
        var fakeV4 = IPAddress.Parse("198.18.0.42");
        Assert.False(ScriptUrlValidator.ValidateIpAddress(fakeV4, allowTunFakeIp: false).IsAllowed);
        Assert.True(ScriptUrlValidator.ValidateIpAddress(fakeV4, allowTunFakeIp: true).IsAllowed);

        var fakeV6Clash = IPAddress.Parse("fc00::42");
        Assert.False(ScriptUrlValidator.ValidateIpAddress(fakeV6Clash, allowTunFakeIp: false).IsAllowed);
        Assert.True(ScriptUrlValidator.ValidateIpAddress(fakeV6Clash, allowTunFakeIp: true).IsAllowed);

        var fakeV6Legacy = IPAddress.Parse("fdfe:dcba:9876::1");
        Assert.False(ScriptUrlValidator.ValidateIpAddress(fakeV6Legacy, allowTunFakeIp: false).IsAllowed);
        Assert.True(ScriptUrlValidator.ValidateIpAddress(fakeV6Legacy, allowTunFakeIp: true).IsAllowed);

        // Non-Fake-IP ULA and loopback must remain blocked even when allowTunFakeIp is true
        Assert.False(ScriptUrlValidator.ValidateIpAddress(IPAddress.Parse("fd12:3456:789a::1"), allowTunFakeIp: true).IsAllowed);
        Assert.False(ScriptUrlValidator.ValidateIpAddress(IPAddress.Parse("127.0.0.1"), allowTunFakeIp: true).IsAllowed);
        Assert.False(ScriptUrlValidator.ValidateIpAddress(IPAddress.Parse("64:ff9b::10.0.0.1"), allowTunFakeIp: true).IsAllowed);
    }

    [Fact]
    public void LyricEngine_ParsesBilingualAndWordTimedLyrics()
    {
        var info = new LyricInfo(
            Lyric: "[offset:100]\n[00:01.00]Hello world\n[00:05.00]Second line",
            Tlyric: "[00:01.02]你好世界\n[00:05.00]第二行",
            Lxlyric: "[00:01.00]<0,500>Hello <500,600>world"
        );

        var parsed = LyricEngine.Parse(info);
        Assert.Equal(100, parsed.OffsetMs);
        Assert.True(parsed.HasWordTiming);
        Assert.Equal(2, parsed.Lines.Count);
        Assert.Equal("你好世界", parsed.Lines[0].Translation);
        Assert.Equal(2, parsed.Lines[0].SafeWords.Count);
        Assert.Equal(-1, LyricEngine.ActiveLineIndex(parsed, 500));
        Assert.Equal(0, LyricEngine.ActiveLineIndex(parsed, 1500));
        Assert.Equal(1, LyricEngine.ActiveLineIndex(parsed, 5200));
        Assert.InRange(LyricEngine.WordProgress(parsed.Lines[0].SafeWords[0], 1000, 100, 1150), 0.45, 0.55);
    }

    [Fact]
    public void QueuePlanner_SupportsAllPlayModesAndUpNextInShuffle()
    {
        var tracks = Enumerable.Range(1, 5)
            .Select(i => new MusicTrack($"wy_{i}", "wy", $"{i}", $"Song {i}", "Artist"))
            .ToList();
        var planner = new PlaybackQueuePlanner(seed: 42);
        planner.SyncQueue(tracks, "wy_1");

        Assert.Equal("wy_2", planner.AdvanceNextTrack(tracks, "wy_1", PlayMode.ListLoop, true)?.Id);
        Assert.Equal("wy_1", planner.AdvanceNextTrack(tracks, "wy_5", PlayMode.ListLoop, true)?.Id);
        Assert.Null(planner.AdvanceNextTrack(tracks, "wy_5", PlayMode.ListOrder, fromTrackEnd: true));
        Assert.Equal("wy_3", planner.AdvanceNextTrack(tracks, "wy_3", PlayMode.SingleLoop, fromTrackEnd: true)?.Id);
        Assert.Equal("wy_4", planner.AdvanceNextTrack(tracks, "wy_3", PlayMode.SingleLoop, fromTrackEnd: false)?.Id);

        planner.InsertUpNext("wy_4", "wy_1", tracks);
        Assert.Equal("wy_4", planner.PeekNextTrack(tracks, "wy_1", PlayMode.Random, true)?.Id);
    }

    [Fact]
    public void QualityBadge_SelectsHighestTier()
    {
        var track = new MusicTrack(
            "wy_1", "wy", "1", "Hi-Res Track", "Artist",
            Qualities: [new QualityInfo("128k"), new QualityInfo("320k"), new QualityInfo("flac24bit")]
        );
        Assert.Equal("HR", track.BestQualityBadge?.Text);
    }

    [Fact]
    public void StorageEngine_RoundTripsInlineAndOverflowBlobs_AndPlaylists()
    {
        string tempDir = Path.Combine(Path.GetTempPath(), "xmusic_win_test_" + Guid.NewGuid().ToString("N")[..8]);
        try
        {
            using var storage = new XmusicStorageEngine(tempDir);
            storage.SetItem("small", "hello-xmusic");
            Assert.Equal("hello-xmusic", storage.GetItem("small"));

            // > 262,144 chars triggers file blob overflow into xmusic_kv_blobs/
            string huge = new string('X', XmusicStorageEngine.InlineMaxChars + 512);
            storage.SetItem("huge_key", huge);
            Assert.Equal(huge, storage.GetItem("huge_key"));
            Assert.NotEmpty(Directory.GetFiles(Path.Combine(tempDir, XmusicStorageEngine.BlobDirectoryName)));

            var repo = new PlaylistRepository(storage);
            var t1 = new MusicTrack("wy_100", "wy", "100", "Yellow", "Coldplay", "Parachutes");
            var t2 = new MusicTrack("tx_200", "tx", "200", "Viva La Vida", "Coldplay");

            Assert.True(repo.ToggleFavorite(t1));
            Assert.True(repo.IsFavorite("wy_100"));
            repo.RecordRecentPlay(t1);
            repo.RecordRecentPlay(t2);
            Assert.Equal("tx_200", repo.GetTracks(PlaylistRepository.ListIdDefault)[0].Id);

            var custom = repo.CreateUserPlaylist("Road Trip", [t1, t2]);
            Assert.Equal(2, repo.GetTrackCount(custom.Id));
            Assert.True(repo.RenameUserPlaylist(custom.Id, "Night Drive"));
            Assert.Equal("Night Drive", repo.GetUserPlaylists()[0].Name);

            // Export + import backup round-trip
            var stats = new ListeningStatsRepository(storage);
            stats.OnPlaybackTick(t1, 16_000);
            Assert.Equal(1, stats.GetSnapshot().TotalPlays);

            string backupJson = BackupCodec.ExportAllBackupJson(storage, repo, stats, new AppSettings { ThemeSeedId = "ocean" });
            Assert.Contains("xmusic_all_v1", backupJson);
            Assert.Contains("Night Drive", backupJson);

            string restoreDir = Path.Combine(tempDir, "restore");
            using var storage2 = new XmusicStorageEngine(restoreDir);
            var repo2 = new PlaylistRepository(storage2);
            var stats2 = new ListeningStatsRepository(storage2);
            var (plCount, settingsRestored) = BackupCodec.ImportBackupJson(backupJson, storage2, repo2, stats2);
            Assert.True(plCount >= 3);
            Assert.True(settingsRestored);
            Assert.True(repo2.IsFavorite("wy_100"));
            Assert.Equal(1, stats2.GetSnapshot().TotalPlays);
        }
        finally
        {
            try { if (Directory.Exists(tempDir)) Directory.Delete(tempDir, recursive: true); } catch { }
        }
    }

    [Fact]
    public void SyncClient_EnforcesHttpsForPublicServers_AllowsLanHttp()
    {
        Assert.Equal("https://sync.example.com", XmusicSyncClient.NormalizeServerUrl("sync.example.com/"));
        Assert.Equal("http://192.168.1.50:8787", XmusicSyncClient.NormalizeServerUrl("http://192.168.1.50:8787/"));
        Assert.Equal("http://localhost:8787", XmusicSyncClient.NormalizeServerUrl("http://localhost:8787"));
        Assert.Throws<ArgumentException>(() => XmusicSyncClient.NormalizeServerUrl("http://sync.example.com"));
        Assert.Equal("wss://sync.example.com/api/v1/ws", XmusicSyncClient.ToWebSocketUrl("https://sync.example.com"));
        Assert.Equal("ws://192.168.1.50:8787/api/v1/ws", XmusicSyncClient.ToWebSocketUrl("http://192.168.1.50:8787"));
    }

    [Fact]
    public void UserApiPool_CircuitBreakerAndFailoverOrdering()
    {
        long now = 1_000_000;
        var health = new UserApiHealthTracker(() => now);
        Assert.False(health.IsCooledDown("api1", "wy"));
        health.RecordFailure("api1", "wy");
        Assert.False(health.IsCooledDown("api1", "wy"));
        health.RecordFailure("api1", "wy"); // 2nd platform failure -> 120s platform cooldown
        Assert.True(health.IsCooledDown("api1", "wy"));
        Assert.False(health.IsCooledDown("api1", "tx"));
        health.RecordFailure("api1", "tx"); // 3rd global failure -> global backoff
        Assert.True(health.IsCooledDown("api1", "tx"));
        health.RecordSuccess("api1", "wy");
        Assert.False(health.IsCooledDown("api1", "wy"));

        string tempDir = Path.Combine(Path.GetTempPath(), "xmusic_api_test_" + Guid.NewGuid().ToString("N")[..8]);
        try
        {
            using var storage = new XmusicStorageEngine(tempDir);
            var pool = new UserApiPoolRepository(storage, health);
            pool.AddOrUpdate("srcA", "Primary", "https://a.example/s.js", "//a", setActive: true);
            pool.AddOrUpdate("srcB", "Backup", "https://b.example/s.js", "//b", setActive: false);
            var ordered = pool.GetOrderedCandidates("wy", autoSwitch: true);
            Assert.Equal(["srcA", "srcB"], ordered.Select(s => s.Id).ToArray());
            health.RecordFailure("srcA", "wy", isInitFailure: true);
            Assert.Equal("srcB", pool.GetOrderedCandidates("wy", true)[0].Id);
            Assert.Equal("srcB", Assert.Single(pool.GetOrderedCandidates("wy", false, "srcB")).Id);
        }
        finally
        {
            try { if (Directory.Exists(tempDir)) Directory.Delete(tempDir, recursive: true); } catch { }
        }
    }

    [Fact]
    public void PrivateRadio_FiltersDislikedTracksAndCapsArtistDiversity()
    {
        string tempDir = Path.Combine(Path.GetTempPath(), "xmusic_radio_test_" + Guid.NewGuid().ToString("N")[..8]);
        try
        {
            using var storage = new XmusicStorageEngine(tempDir);
            var profile = new TasteProfileStore(storage);
            var playlists = new PlaylistRepository(storage);
            var stats = new ListeningStatsRepository(storage);
            var radio = new PrivateRadioEngine(profile, playlists, stats);

            var disliked = new MusicTrack("wy_1", "wy", "1", "Skip Me", "ArtistX");
            profile.DislikeTrack(disliked);
            Assert.True(profile.IsDisliked(disliked));

            var raw = new List<RadioCandidate>
            {
                new(disliked, "test", "测试", 2.0),
                new(new MusicTrack("wy_2", "wy", "2", "Song A", "Coldplay"), "test", "测试", 1.9),
                new(new MusicTrack("wy_3", "wy", "3", "Song B", "Coldplay"), "test", "测试", 1.8),
                new(new MusicTrack("wy_4", "wy", "4", "Song C", "Coldplay"), "test", "测试", 1.7), // exceeds artist cap of 2
                new(new MusicTrack("wy_5", "wy", "5", "Song D", "Jay Chou"), "test", "测试", 1.6),
            };
            var filtered = radio.RerankAndFilter(raw, limit: 10);
            Assert.Equal(["wy_2", "wy_3", "wy_5"], filtered.Select(c => c.Track.Id).ToArray());
        }
        finally
        {
            try { if (Directory.Exists(tempDir)) Directory.Delete(tempDir, recursive: true); } catch { }
        }
    }

    [Fact]
    public void CoverPaletteCalculator_ExtractsDominantHueAndFiltersMuddyPixels()
    {
        var fallback = new RgbByte(0x4D, 0xAF, 0x7C);
        // 16×16 BGRA buffer: half near-black noise, 35% vivid crimson red, 15% deep cobalt blue
        byte[] bgra = new byte[16 * 16 * 4];
        for (int i = 0; i < 256; i++)
        {
            int o = i * 4;
            if (i < 128)
            {
                // Near-black background (filtered out of hue histogram)
                bgra[o] = 12; bgra[o + 1] = 12; bgra[o + 2] = 14; bgra[o + 3] = 255;
            }
            else if (i < 216)
            {
                // Vivid warm crimson (B=68, G=52, R=226)
                bgra[o] = 68; bgra[o + 1] = 52; bgra[o + 2] = 226; bgra[o + 3] = 255;
            }
            else
            {
                // Secondary cobalt blue (B=218, G=112, R=48)
                bgra[o] = 218; bgra[o + 1] = 112; bgra[o + 2] = 48; bgra[o + 3] = 255;
            }
        }

        var palette = CoverPaletteCalculator.FromBgraPixels(bgra, fallback);
        // Primary accent and Orb0 must reflect the dominant crimson red rather than the emerald fallback
        Assert.True(palette.Accent.R > palette.Accent.G + 60 && palette.Accent.R > palette.Accent.B + 40);
        Assert.True(palette.Orb0.R > palette.Orb0.G + 50);
        // Secondary Orb1 must pick up the cobalt blue bucket
        Assert.True(palette.Orb1.B > palette.Orb1.R + 40);
        // Base remains dark atmospheric canvas (< 48 per channel)
        Assert.True(palette.Base.R < 48 && palette.Base.G < 48 && palette.Base.B < 52);

        // Monochrome gray cover falls back cleanly to the active theme seed
        byte[] gray = new byte[64 * 4];
        for (int i = 0; i < 64; i++)
        {
            int o = i * 4;
            gray[o] = gray[o + 1] = gray[o + 2] = 128;
            gray[o + 3] = 255;
        }
        var fallbackPalette = CoverPaletteCalculator.FromBgraPixels(gray, new RgbByte(0x3B, 0x82, 0xCE));
        Assert.True(fallbackPalette.Accent.B > fallbackPalette.Accent.R + 40);
    }

    [Fact]
    public void EqResponseCalculator_ReflectsPeakingGainsBassShelfAndBypass()
    {
        Span<float> curve = stackalloc float[64];
        EqResponseCalculator.SampleResponseDb(DspParameters.Flat, curve);
        foreach (float db in curve) Assert.Equal(0f, db);

        // Enable +8 dB at 60 Hz + 85 Hz bass boost, -6 dB at 3.6 kHz
        var boosted = new DspParameters(
            Enabled: true,
            Band0Mb: 800,
            Band1Mb: 0,
            Band2Mb: 0,
            Band3Mb: -600,
            Band4Mb: 300,
            BassBoostPermille: 500,
            LoudnessGainMb: 0,
            VolumeNorm: false
        );
        EqResponseCalculator.SampleResponseDb(boosted, curve, minHz: 24.0, maxHz: 18_000.0);

        // Low-frequency end (~50-80 Hz, around index 8..12) must show strong positive gain (> +8 dB)
        Assert.True(curve[10] > 8.0f, $"Expected bass boost > 8 dB, got {curve[10]}");
        // Upper-mid presence dip (~3.6 kHz, around index 48) must be negative (< -3.5 dB)
        Assert.True(curve[48] < -3.5f, $"Expected 3.6 kHz cut < -3.5 dB, got {curve[48]}");
    }

    [Fact]
    public void PlaybackRecoveryCodec_RoundTripsQueueAndResetsNearEndPosition()
    {
        var t1 = new MusicTrack("wy_100", "wy", "100", "Song A", "Artist A", "Album A", DurationSec: 210, Img: "https://example.com/a.jpg");
        var t2 = new MusicTrack("wy_200", "wy", "200", "Song B", "Artist B", "Album B", DurationSec: 185);
        var state = PlaybackRecoveryCodec.CreateState(t1, [t1, t2], positionSec: 74.35, durationSec: 210, savePosition: true);
        Assert.NotNull(state);
        string encoded = PlaybackRecoveryCodec.Encode(state!);
        var decoded = PlaybackRecoveryCodec.Decode(encoded);
        Assert.NotNull(decoded);
        Assert.Equal("wy_100", decoded!.CurrentTrack.Id);
        Assert.Equal(2, decoded.Queue.Count);
        Assert.InRange(decoded.PositionSec, 74.0, 75.0);
        Assert.Equal(210, decoded.DurationSec);

        // Near end (<3s remaining) resets resume position to 0
        var nearEnd = PlaybackRecoveryCodec.CreateState(t1, [t1], positionSec: 208.5, durationSec: 210, savePosition: true);
        Assert.Equal(0.0, nearEnd!.PositionSec);

        // savePosition=false preserves track/queue but resets position to 0
        var noSavePos = PlaybackRecoveryCodec.CreateState(t1, [t1, t2], positionSec: 90.0, durationSec: 210, savePosition: false);
        Assert.Equal(0.0, noSavePos!.PositionSec);
        Assert.Equal("wy_100", noSavePos.CurrentTrack.Id);
    }

    [Fact]
    public void ListeningStatsRepository_AlignsCrossClientSchemaArtistsTrendAndSmartPlaylist()
    {
        string tmp = Path.Combine(Path.GetTempPath(), "xmusic_stats_parity_" + Guid.NewGuid().ToString("N"));
        try
        {
            using var storage = new XmusicStorageEngine(tmp);
            var playlists = new PlaylistRepository(storage);
            var stats = new ListeningStatsRepository(storage);

            var t1 = new MusicTrack("wy_1", "wy", "1", "晴天", "周杰伦、费玉清", "叶惠美", DurationSec: 269, Img: "https://example.com/1.jpg");
            var t2 = new MusicTrack("wy_2", "wy", "2", "稻香", "周杰伦", "魔杰座", DurationSec: 223);
            var t3 = new MusicTrack("tx_3", "tx", "3", "Yellow", "Coldplay", "Parachutes", DurationSec: 266);

            stats.OnTrackSessionStarted(t1.Id);
            stats.OnPlaybackTick(t1, 20_000);
            stats.OnTrackSessionStarted(t2.Id);
            stats.OnPlaybackTick(t2, 25_000);
            stats.OnTrackSessionStarted(t3.Id);
            stats.OnPlaybackTick(t3, 18_000);

            var shard = stats.ExportSyncShard();
            // Verify wire schema parity with Android, macOS, and sync-server
            Assert.NotNull(shard["recentHistory"]);
            var recentArr = shard["recentHistory"]!.AsArray();
            Assert.Equal(3, recentArr.Count);
            Assert.Equal("tx_3", recentArr[0]!["id"]!.GetValue<string>());
            Assert.NotNull(shard["tracks"]!["wy_1"]!["musicInfo"]);

            var snap = stats.GetSnapshot();
            Assert.Equal(3, snap.TotalPlays);
            Assert.Equal(3, snap.UniqueTrackCount);
            Assert.Equal(1, snap.ActiveDaysCount);
            Assert.Equal(4, snap.SafePeriodSeconds.Count);
            Assert.Equal(snap.TotalSeconds, snap.SafePeriodSeconds.Sum());
            // Primary artist extraction merges "周杰伦、费玉清" with "周杰伦"
            Assert.Equal("周杰伦", snap.TopArtists[0].Singer);
            Assert.Equal(2, snap.TopArtists[0].PlayCount);
            Assert.Equal(2, stats.GetTopTracksForArtist("周杰伦").Count);
            Assert.Single(stats.GetTopTracksForArtist("Coldplay"));

            var trend7 = ListeningStatsRepository.BuildTrendPoints(snap.SafeDailySeconds, 7);
            Assert.Equal(7, trend7.Count);
            Assert.Equal(snap.TodaySeconds, trend7[^1].Seconds);

            int synced = stats.SyncTopPlaylist(playlists, "最常听 Top 20");
            Assert.Equal(3, synced);
            var smartPl = playlists.GetUserPlaylists().Single(p => p.Source == ListeningStatsRepository.SourceStats);
            Assert.Equal(ListeningStatsRepository.SourceListIdTop20, smartPl.SourceListId);
            Assert.Equal(3, playlists.GetTracks(smartPl.Id).Count);

            // Settings WinVolumePercent stays local-only (`windows.*`) and never leaks into cloud sync
            var s = new AppSettings { WinVolumePercent = 62 };
            string merged = SettingsCodec.MergeSettingsJson(null, s);
            Assert.Equal(62, SettingsCodec.ParseSettingsJson(merged).WinVolumePercent);
            var syncable = SettingsCodec.ExportSyncableSettings(merged, includeApiSource: true);
            Assert.False(syncable.ContainsKey("windows.volumePercent"));
        }
        finally
        {
            try { Directory.Delete(tmp, recursive: true); } catch { }
        }
    }

    [Fact]
    public void SearchHistoryRepository_DeduplicatesCapsAndPersists()
    {
        string tmp = Path.Combine(Path.GetTempPath(), "xmusic_search_hist_" + Guid.NewGuid().ToString("N"));
        try
        {
            int events = 0;
            using (var storage = new XmusicStorageEngine(tmp))
            {
                var repo = new SearchHistoryRepository(storage);
                repo.HistoryChanged += () => events++;

                for (int i = 1; i <= 25; i++)
                {
                    repo.Add($"Query {i}");
                }
                repo.Add("query 10"); // case-insensitive promotion to front

                var list = repo.GetHistory();
                Assert.Equal(SearchHistoryRepository.MaxEntries, list.Count);
                Assert.Equal("query 10", list[0]);
                Assert.Equal("Query 25", list[1]);
                Assert.True(events >= 26);
            }

            using (var storage2 = new XmusicStorageEngine(tmp))
            {
                var reloaded = new SearchHistoryRepository(storage2);
                Assert.Equal(SearchHistoryRepository.MaxEntries, reloaded.GetHistory().Count);
                Assert.Equal("query 10", reloaded.GetHistory()[0]);
                reloaded.Clear();
                Assert.Empty(reloaded.GetHistory());
            }
        }
        finally
        {
            try { Directory.Delete(tmp, recursive: true); } catch { }
        }
    }

    [Fact]
    public void ParsePlaylistImportInput_DetectsAllFivePlatformsAndPlainIds()
    {
        Assert.Equal(("wy", "3778678"), MusicSdkService.ParsePlaylistImportInput("https://music.163.com/#/playlist?id=3778678"));
        Assert.Equal(("tx", "9012345678"), MusicSdkService.ParsePlaylistImportInput("分享歌单 https://y.qq.com/n/ryqq/playlist/9012345678 快来听"));
        Assert.Equal(("kw", "3214567890"), MusicSdkService.ParsePlaylistImportInput("https://www.kuwo.cn/playlist_detail/3214567890"));
        Assert.Equal(("kg", "gcid_3zabc123_0"), MusicSdkService.ParsePlaylistImportInput("https://www.kugou.com/share/abc?global_collection_id=gcid_3zabc123_0"));
        Assert.Equal(("kg", "gcid_bare999"), MusicSdkService.ParsePlaylistImportInput("gcid_bare999"));
        Assert.Equal(("mg", "205123456"), MusicSdkService.ParsePlaylistImportInput("https://music.migu.cn/v3/music/playlist/205123456"));
        Assert.Equal(("tx", "556677"), MusicSdkService.ParsePlaylistImportInput("tx:556677"));
        Assert.Equal(("kw", "88990011"), MusicSdkService.ParsePlaylistImportInput("88990011", defaultSource: "kw"));
        Assert.Null(MusicSdkService.ParsePlaylistImportInput("not a playlist"));
    }

    [Fact]
    public void CoverPaletteCalculator_AdjustForThemeReadability_EnforcesContrastBounds()
    {
        // Bright yellow must darken cleanly on Light theme so text/icons stay legible
        var brightYellow = new RgbByte(255, 245, 90);
        var lightAdj = CoverPaletteCalculator.AdjustForThemeReadability(brightYellow, isLightTheme: true);
        Assert.True(Math.Max(lightAdj.R, Math.Max(lightAdj.G, lightAdj.B)) <= 155);

        // Deep dark purple must brighten cleanly on Dark theme so menus remain vivid
        var deepPurple = new RgbByte(52, 22, 96);
        var darkAdj = CoverPaletteCalculator.AdjustForThemeReadability(deepPurple, isLightTheme: false);
        Assert.True(Math.Max(darkAdj.R, Math.Max(darkAdj.G, darkAdj.B)) >= 190);
    }

    [Fact]
    public void AudioStreamCache_ReportsStatsAndClearsOnlyInactiveFiles()
    {
        string tmp = Path.Combine(Path.GetTempPath(), "xmusic_cache_clear_" + Guid.NewGuid().ToString("N"));
        try
        {
            var cache = new AudioStreamCache(tmp, maxSizeMb: 512);
            string k1 = AudioStreamCache.MakeKey("wy_active", "320k");
            string k2 = AudioStreamCache.MakeKey("wy_idle", "flac");
            File.WriteAllBytes(Path.Combine(tmp, k1 + ".mp3"), new byte[8192]);
            File.WriteAllBytes(Path.Combine(tmp, k2 + ".flac"), new byte[16384]);

            var (totalBytes, count) = cache.GetCacheStats();
            Assert.Equal(2, count);
            Assert.Equal(8192 + 16384, totalBytes);

            cache.MarkActive(k1);
            int removed = cache.ClearAllInactive();
            Assert.Equal(1, removed);
            Assert.NotNull(cache.TryGetCompleteFile(k1));
            Assert.Null(cache.TryGetCompleteFile(k2));

            cache.UnmarkActive(k1);
            Assert.Equal(1, cache.ClearAllInactive());
            Assert.Equal((0L, 0), cache.GetCacheStats());
        }
        finally
        {
            try { Directory.Delete(tmp, recursive: true); } catch { }
        }
    }
}
