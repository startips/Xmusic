using System.IO.Compression;
using System.Net;
using System.Text.Json.Nodes;
using Xmusic.Core.Models;
using Xmusic.Core.MusicSdk;
using Xmusic.Core.Radio;
using Xmusic.Core.Storage;
using Xmusic.Core.Sync;
using Xunit;

namespace Xmusic.Core.Tests;

public sealed class CloudSyncTests : IDisposable
{
    private static readonly MusicTrack First = new("wy_1", "wy", "1", "First", "Artist");
    private static readonly MusicTrack Second = new("wy_2", "wy", "2", "Second", "Artist");
    private readonly DirectoryInfo _temp = Directory.CreateTempSubdirectory();
    private readonly XmusicStorageEngine _storage;
    private readonly PlaylistRepository _lists;
    private readonly ListeningStatsRepository _stats;
    private readonly UserApiPoolRepository _sources;
    private readonly InMemorySyncTokenStore _tokens = new();
    private readonly FakeServer _server = new();
    private readonly HttpClient _http;
    private AppSettings _settings = new();

    public CloudSyncTests()
    {
        _storage = new XmusicStorageEngine(_temp.FullName);
        _lists = new PlaylistRepository(_storage);
        _stats = new ListeningStatsRepository(_storage);
        _sources = new UserApiPoolRepository(_storage);
        _http = new HttpClient(_server);
    }

    private XmusicSyncClient Client(TimeSpan? uploadDelay = null) => new(_storage, _lists, _stats, _tokens,
        () => _settings, (settings, _) => _settings = settings, _sources.ExportSyncPayload, _sources.ApplyRemotePayload)
    {
        Http = _http,
        EnableWebSocket = false,
        UploadDelay = uploadDelay ?? TimeSpan.FromMinutes(5),
        StatsUploadDelay = uploadDelay ?? TimeSpan.FromMinutes(5),
    };

    private static async Task Pair(XmusicSyncClient client)
    {
        await client.PairAsync("https://sync.example", "test", "desktop");
        Assert.Null(client.Snapshot.LastError);
    }

    private JsonObject Config => JsonNode.Parse(_storage.GetItem(XmusicSyncClient.KeySyncConfig)!)!.AsObject();
    private bool Dirty(string module) => Config["dirtyModules"]!.AsArray().Any(n => n!.GetValue<string>() == module);

    [Fact]
    public void SyncPreservesDeviceLocalPathsWithoutSendingThem()
    {
        var track = First with { LocalPath = Path.Combine(_temp.FullName, "a.mp3") };
        _lists.AddTracks(PlaylistRepository.ListIdLocal, [track]);
        _lists.ToggleFavorite(track);
        _lists.RecordRecentPlay(track);
        _lists.CreateUserPlaylist("Test", [track]);
        var cloud = _lists.ExportSyncPayload();
        Assert.DoesNotContain("localPath", cloud.ToJsonString());
        cloud["loveList"]![0]!["localPath"] = "other.mp3";
        cloud["userList"]!.AsArray().Add(new JsonObject { ["id"] = "local", ["name"] = "Test", ["list"] = new JsonArray() });
        _lists.ApplyRemoteSyncPayload(cloud);
        Assert.Equal(track.LocalPath, Assert.Single(_lists.GetTracks(PlaylistRepository.ListIdLove)).LocalPath);
        Assert.Equal(track.LocalPath, Assert.Single(_lists.GetTracks(PlaylistRepository.ListIdLocal)).LocalPath);
        var backup = JsonNode.Parse(BackupCodec.ExportAllBackupJson(_storage, _lists, _stats, _settings))!;
        Assert.Equal(track.LocalPath, backup["playList"]!["defaultList"]![0]!["localPath"]!.GetValue<string>());
    }

    [Fact]
    public async Task PairMergesPlaylistsAndPullsExistingSettings()
    {
        _lists.ToggleFavorite(First);
        _lists.CreateUserPlaylist("From PC", [First]);
        _lists.AddTracks(PlaylistRepository.ListIdLocal, [First]);
        _server.Put(SyncModules.Playlists, new JsonObject { ["loveList"] = new JsonArray(TrackJsonCodec.ToJsonObject(Second)) });
        _server.Put(SyncModules.Settings, new JsonObject { ["common.langId"] = "zh-CN", ["common.apiSource"] = "other", ["windows.wasapiExclusive"] = true });
        _server.OnPush = (module, sent) =>
        {
            if (module == SyncModules.Playlists) sent["loveList"]!.AsArray().Add(TrackJsonCodec.ToJsonObject(Second));
            return sent;
        };

        using var client = Client();
        await Pair(client);
        var sent = _server.LastPosts[SyncModules.Playlists];
        Assert.Equal(0, sent["baseRevision"]!.GetValue<long>());
        Assert.Equal("wy_1", sent["payload"]!["loveList"]![0]!["id"]!.GetValue<string>());
        Assert.Equal("From PC", sent["payload"]!["userList"]![0]!["name"]!.GetValue<string>());
        Assert.True(_lists.IsFavorite(First.Id));
        Assert.True(_lists.IsFavorite(Second.Id));
        Assert.Single(_lists.GetTracks(PlaylistRepository.ListIdLocal));
        Assert.DoesNotContain(SyncModules.Settings, _server.LastPosts.Keys);
        Assert.Equal("zh-CN", _settings.LangId);
        Assert.False(_settings.WinWasapiExclusive);
        Assert.Empty(_settings.ApiSource);
        Assert.Empty(Config["dirtyModules"]!.AsArray());
    }

    [Theory]
    [InlineData(SyncModules.Playlists)]
    [InlineData(SyncModules.Settings)]
    public async Task PairPreservesSettingsEditedBeforeOrDuringFirstPullAndAppliesUntouchedKeys(string editDuring)
    {
        _server.Put(SyncModules.Settings, new JsonObject { ["common.langId"] = "en-US", ["player.playQuality"] = "flac" });
        using var client = Client();
        _server.BeforeReply = module =>
        {
            if (module == editDuring)
            {
                _settings = _settings with { LangId = "zh-CN" };
                client.SaveSettings(_settings, markSyncDirty: true);
            }
            return Task.CompletedTask;
        };
        await Pair(client);
        Assert.Equal("zh-CN", _settings.LangId);
        Assert.Equal("flac", _settings.PlayQuality);
        Assert.True(Dirty(SyncModules.Settings));
        _server.BeforeReply = _ => Task.CompletedTask;
        await client.SyncAllAsync();
        Assert.False(Dirty(SyncModules.Settings));
        var sent = _server.LastPosts[SyncModules.Settings];
        Assert.Equal(1, sent["baseRevision"]!.GetValue<long>());
        Assert.Equal("zh-CN", sent["payload"]!["common.langId"]!.GetValue<string>());
        Assert.Equal("flac", sent["payload"]!["player.playQuality"]!.GetValue<string>());
    }

    [Fact]
    public async Task LocalRadioChangesKeepSyncedDislikes()
    {
        using var client = Client();
        var profile = new TasteProfileStore(_storage);
        client.DislikeRulesReceived += profile.ApplyRules;
        profile.LocalRulesMutated += () => client.MarkModuleDirty(SyncModules.DislikeRules);
        await Pair(client);
        _server.Put(SyncModules.DislikeRules, new JsonObject { ["rules"] = "First@Artist" });
        await client.SyncAllAsync();
        Assert.True(profile.IsDisliked(First));
        profile.SetSeedGenres(["folk"]);
        Assert.False(Dirty(SyncModules.DislikeRules));
        profile.DislikeTrack(Second);
        Assert.True(Dirty(SyncModules.DislikeRules));
        await client.SyncAllAsync();
        Assert.Equal("First@Artist\nSecond@Artist", _server.LastPosts[SyncModules.DislikeRules]["payload"]!["rules"]!.GetValue<string>());
    }

    [Fact]
    public async Task DeviceShardSurvivesServerAggregatesBackupsRestartAndRollback()
    {
        _server.Put(SyncModules.ListeningStats, new JsonObject { ["totalSeconds"] = 100 });
        _server.OnPush = (module, sent) =>
        {
            if (module == SyncModules.ListeningStats) sent["totalSeconds"] = sent["totalSeconds"]!.GetValue<long>() + 100;
            return sent;
        };
        using var client = Client();
        await Pair(client);
        Assert.Equal(100, _stats.GetSnapshot().TotalSeconds);
        Assert.False(Dirty(SyncModules.ListeningStats));

        _stats.OnPlaybackTick(First, 20_000);
        await client.SyncAllAsync();
        Assert.Equal(120, _stats.GetSnapshot().TotalSeconds);
        _stats.OnPlaybackTick(First, 5_000);
        await client.SyncAllAsync();
        Assert.Equal(25, _server.LastPosts[SyncModules.ListeningStats]["payload"]!["totalSeconds"]!.GetValue<long>());
        Assert.Equal(125, _stats.GetSnapshot().TotalSeconds);
        Assert.False(Dirty(SyncModules.ListeningStats));

        var afterRestart = new ListeningStatsRepository(_storage);
        Assert.Equal(125, afterRestart.GetSnapshot().TotalSeconds);
        Assert.Equal(25, afterRestart.ExportSyncShard()["totalSeconds"]!.GetValue<long>());
        var backup = BackupCodec.ExportAllBackupJson(_storage, _lists, _stats, _settings);
        Assert.Equal(125, JsonNode.Parse(backup)!["listeningStats"]!["totalSeconds"]!.GetValue<long>());

        _server.Epoch++;
        _server.Put(SyncModules.ListeningStats, new JsonObject { ["totalSeconds"] = 12 });
        await client.SyncAllAsync();
        Assert.Equal(12, _stats.GetSnapshot().TotalSeconds);
        Assert.Equal(0, _stats.ExportSyncShard()["totalSeconds"]!.GetValue<long>());
        Assert.False(Dirty(SyncModules.ListeningStats));
    }

    [Theory]
    [InlineData(true, 0)]
    [InlineData(false, 32)]
    public void LegacyTotalsAreSeededOnlyForUnsyncedClients(bool synced, long expectedShard)
    {
        _storage.RemoveItem(ListeningStatsRepository.KeyLocalStatsShard);
        _storage.SetItem(ListeningStatsRepository.KeyStats, """{"totalSeconds":32}""");
        if (synced) _storage.SetItem(XmusicSyncClient.KeySyncConfig, """{"revisions":{"listening_stats":2}}""");
        var migrated = new ListeningStatsRepository(_storage);
        Assert.Equal(32, migrated.GetSnapshot().TotalSeconds);
        Assert.Equal(expectedShard, migrated.ExportSyncShard()["totalSeconds"]!.GetValue<long>());
    }

    [Fact]
    public async Task LegacyRegistrationCannotReplaceItsUnknownServerShard()
    {
        _storage.RemoveItem(ListeningStatsRepository.KeyLocalStatsShard);
        _storage.SetItem(ListeningStatsRepository.KeyStats, """{"totalSeconds":120}""");
        _storage.SetItem(XmusicSyncClient.KeySyncConfig, """
            {"deviceId":"old","serverUrl":"https://sync.example","revisions":{"listening_stats":2},"dirtyModules":["listening_stats"]}
            """);
        _tokens.SaveToken("sync_token_old", "test");
        var migrated = new ListeningStatsRepository(_storage);
        using var client = new XmusicSyncClient(_storage, _lists, migrated, _tokens, () => _settings, (_, _) => { })
            { Http = _http, EnableWebSocket = false };
        migrated.OnPlaybackTick(First, 20_000);
        await client.SyncAllAsync();
        Assert.True(client.Snapshot.StatsRequirePairing);
        Assert.DoesNotContain(SyncModules.ListeningStats, _server.LastPosts.Keys);
        Assert.Equal(140, migrated.GetSnapshot().TotalSeconds);
        Assert.Equal("old", new ListeningStatsRepository(_storage).LegacyDeviceId);
        await Pair(client);
        Assert.False(client.Snapshot.StatsRequirePairing);
        Assert.Equal(20, _server.LastPosts[SyncModules.ListeningStats]["payload"]!["totalSeconds"]!.GetValue<long>());
        Assert.Equal(120, JsonNode.Parse(_storage.GetItem(ListeningStatsRepository.KeyLegacyStats)!)!["totalSeconds"]!.GetValue<long>());
    }

    [Fact]
    public async Task RePairKeepsOnlyPlaysNotYetAcknowledged()
    {
        _stats.OnPlaybackTick(First, 30_000);
        using var client = Client();
        await Pair(client);
        _stats.OnPlaybackTick(First, 5_000);
        client.Unpair();
        _stats.OnPlaybackTick(First, 5_000);
        await Pair(client);
        Assert.Equal(10, _stats.ExportSyncShard()["totalSeconds"]!.GetValue<long>());
        Assert.False(_server.LastPosts[SyncModules.ListeningStats]["payload"]!.AsObject().ContainsKey("pending"));
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task LocalEditsDuringRequestSurviveLateResponseAndUploadOnRetry(bool push)
    {
        using var client = Client();
        await Pair(client);
        if (push) _lists.ToggleFavorite(First);
        else _server.Put(SyncModules.Playlists, new JsonObject { ["loveList"] = new JsonArray() });
        var started = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        var finish = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        _server.BeforeReply = async module =>
        {
            if (module != SyncModules.Playlists) return;
            started.TrySetResult();
            await finish.Task;
        };
        var sync = client.SyncAllAsync();
        await started.Task.WaitAsync(TimeSpan.FromSeconds(3));
        _lists.ToggleFavorite(Second);
        finish.SetResult();
        await sync;
        Assert.Null(client.Snapshot.LastError);
        Assert.True(_lists.IsFavorite(Second.Id));
        Assert.True(Dirty(SyncModules.Playlists));
        await client.SyncAllAsync();
        Assert.False(Dirty(SyncModules.Playlists));
        var uploaded = _server.LastPosts[SyncModules.Playlists]["payload"]!["loveList"]!.AsArray();
        Assert.Contains(uploaded, n => n!["id"]!.GetValue<string>() == Second.Id);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task RemovingAnItemWhileTheServerMergesCannotResurrectItOnRetry(bool mergedByName)
    {
        using var client = Client();
        _lists.ToggleFavorite(First);
        var list = _lists.CreateUserPlaylist("Mix", [First]);
        string mergedId = mergedByName ? "other_device_list" : list.Id;
        _server.Put(SyncModules.Playlists, new JsonObject());
        _server.OnPush = (module, sent) =>
        {
            if (module != SyncModules.Playlists) return sent;
            sent["loveList"]!.AsArray().Add(TrackJsonCodec.ToJsonObject(Second));
            sent["userList"]![0]!["id"] = mergedId;
            sent["userList"]![0]!["list"]!.AsArray().Add(TrackJsonCodec.ToJsonObject(Second));
            _lists.ToggleFavorite(First);
            _lists.RemoveTrack(list.Id, First.Id);
            _lists.RenameUserPlaylist(list.Id, "Updated");
            return sent;
        };
        await Pair(client);
        Assert.True(Dirty(SyncModules.Playlists));
        _server.OnPush = (_, sent) => sent;
        await client.SyncAllAsync();
        Assert.Null(client.Snapshot.LastError);
        Assert.Equal(2, _server.LastPosts[SyncModules.Playlists]["baseRevision"]!.GetValue<long>());
        Assert.Equal(Second.Id, Assert.Single(_lists.GetTracks(PlaylistRepository.ListIdLove)).Id);
        Assert.Equal(Second.Id, Assert.Single(_lists.GetTracks(mergedId)).Id);
        Assert.Equal("Updated", Assert.Single(_lists.GetUserPlaylists()).Name);
    }

    [Fact]
    public async Task ChangingTheActiveSourceDuringMergeKeepsBothLocalAndRemoteEdits()
    {
        using var client = Client();
        _sources.LocalSourcesMutated += () => client.MarkModuleDirty(SyncModules.UserApis);
        _sources.AddOrUpdate("a", "A", "", "//A");
        _sources.AddOrUpdate("b", "B", "", "//B", setActive: false);
        client.SetModuleEnabled(SyncModules.UserApis, true);
        _server.Put(SyncModules.UserApis, new JsonObject());
        _server.OnPush = (module, sent) =>
        {
            if (module != SyncModules.UserApis) return sent;
            sent["apis"]!.AsArray().Add(new JsonObject { ["id"] = "c", ["name"] = "C", ["script"] = "//C" });
            _sources.SetActive("b");
            _sources.Remove("a");
            return sent;
        };
        await Pair(client);
        Assert.True(Dirty(SyncModules.UserApis));
        _server.OnPush = (_, sent) => sent;
        await client.SyncAllAsync();
        Assert.Null(client.Snapshot.LastError);
        var retry = _server.LastPosts[SyncModules.UserApis];
        Assert.Equal(2, retry["baseRevision"]!.GetValue<long>());
        Assert.Equal("b", retry["payload"]!["activeApiId"]!.GetValue<string>());
        Assert.Equal(["b", "c"], _sources.GetSources().Select(s => s.Id).Order().ToArray());
        Assert.False(Dirty(SyncModules.UserApis));
    }

    [Fact]
    public async Task PlaybackDuringStatsUploadSurvivesRestartAndRePair()
    {
        using var client = Client();
        await Pair(client);
        _stats.OnPlaybackTick(First, 20_000);
        _server.BeforeReply = module =>
        {
            if (module == SyncModules.ListeningStats) _stats.OnPlaybackTick(First, 5_000);
            return Task.CompletedTask;
        };
        await client.SyncAllAsync();
        Assert.True(Dirty(SyncModules.ListeningStats));
        Assert.Equal(25, _stats.GetSnapshot().TotalSeconds);
        client.Dispose();
        var saved = new ListeningStatsRepository(_storage);
        using var restored = new XmusicSyncClient(_storage, _lists, saved, _tokens, () => _settings, (_, _) => { })
            { Http = _http, EnableWebSocket = false };
        restored.Unpair();
        Assert.Equal(5, saved.ExportSyncShard()["totalSeconds"]!.GetValue<long>());
    }

    [Fact]
    public async Task LocalEditsScheduleAnUploadAndUnpairCancelsPendingWork()
    {
        using var client = Client(TimeSpan.FromMilliseconds(40));
        await Pair(client);
        var uploaded = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        _server.BeforeReply = module =>
        {
            if (module == SyncModules.Playlists) uploaded.TrySetResult();
            return Task.CompletedTask;
        };
        _lists.ToggleFavorite(First);
        await uploaded.Task.WaitAsync(TimeSpan.FromSeconds(3));
        _lists.ToggleFavorite(Second);
        client.Unpair();
        Assert.Empty(Config["dirtyModules"]!.AsArray());
        Assert.Empty(Config["revisions"]!.AsObject());
    }

    [Fact]
    public async Task UserApisAreOptInAndUseTheServerSchemaInBothDirections()
    {
        _storage.SetItem(UserApiPoolRepository.KeyStore, """
            {"activeId":"a","scripts":[{"id":"a","name":"A","script":"//A","addedAtMs":42}]}
            """);
        var oldPool = new UserApiPoolRepository(_storage);
        var payload = oldPool.ExportSyncPayload();
        Assert.Equal(42, payload["apis"]![0]!["updatedAt"]!.GetValue<long>());
        Assert.Equal("a", payload["activeApiId"]!.GetValue<string>());
        _sources.ApplyRemotePayload(payload);
        using (var client = Client())
        {
            await Pair(client);
            Assert.DoesNotContain(SyncModules.UserApis, _server.LastPosts.Keys);
            client.SetModuleEnabled(SyncModules.UserApis, true);
            await client.SyncAllAsync();
            Assert.True(JsonNode.DeepEquals(payload, _server.LastPosts[SyncModules.UserApis]["payload"]));
        }
        using var restored = Client();
        Assert.True(restored.IsModuleEnabled(SyncModules.UserApis));
        _server.Put(SyncModules.UserApis, JsonNode.Parse("""
            {"activeApiId":"b","apis":[{"id":"b","name":"B","script":"//B","updatedAt":99,"version":"1.1","author":"Artist","sourceUrl":"https://example.org/source"}]}
            """)!.AsObject());
        await restored.SyncAllAsync();
        Assert.Equal("b", _sources.ActiveId);
        var reloaded = new UserApiPoolRepository(_storage);
        Assert.Equal("1.1", Assert.Single(reloaded.GetSources()).Version);
        Assert.Equal("Artist", reloaded.ExportSyncPayload()["apis"]![0]!["author"]!.GetValue<string>());
        Assert.False(Dirty(SyncModules.UserApis));
        restored.SetModuleEnabled(SyncModules.UserApis, false);
        restored.MarkModuleDirty(SyncModules.UserApis);
        Assert.False(Dirty(SyncModules.UserApis));
    }

    [Fact]
    public async Task LocalWindowBoundsSaveWithStaleBaselinePreservesFreshlyPulledCloudSettings()
    {
        _server.Put(SyncModules.Settings, new JsonObject
        {
            ["player.playQuality"] = "flac24bit",
            ["theme.id"] = "ocean",
        });

        AppSettings uiStaleBaseline = _settings; // PlayQuality = "320k", WinWindowX = null
        using var client = Client();
        await Pair(client);
        Assert.Equal("flac24bit", _settings.PlayQuality);

        // Simulate a queued UI window-move save that still holds the pre-pull UI baseline.
        var movedWindow = uiStaleBaseline with { WinWindowX = 320, WinWindowY = 180 };
        var merged = client.SaveSettings(movedWindow, markSyncDirty: false, previous: uiStaleBaseline);

        Assert.Equal("flac24bit", merged.PlayQuality);
        Assert.Equal("ocean", merged.ThemeSeedId);
        Assert.Equal(320, merged.WinWindowX);
        Assert.Equal(180, merged.WinWindowY);
        Assert.False(Dirty(SyncModules.Settings));
    }

    [Fact]
    public async Task StatsUploadWithConcurrentPlayIncludesOtherDeviceTotalAndRollbackResetsRevision()
    {
        _server.Put(SyncModules.ListeningStats, new JsonObject { ["totalSeconds"] = 100 });
        _server.OnPush = (module, sent) =>
        {
            if (module == SyncModules.ListeningStats)
            {
                sent["totalSeconds"] = sent["totalSeconds"]!.GetValue<long>() + 100;
            }
            return sent;
        };

        using var client = Client();
        await Pair(client);
        Assert.Equal(100, _stats.GetSnapshot().TotalSeconds);

        _stats.OnPlaybackTick(First, 20_000);
        _server.BeforeReply = module =>
        {
            if (module == SyncModules.ListeningStats) _stats.OnPlaybackTick(First, 5_000);
            return Task.CompletedTask;
        };
        await client.SyncAllAsync();
        _server.BeforeReply = _ => Task.CompletedTask;

        // Display must immediately include 100s (other device) + 20s (uploaded) + 5s (concurrent pending).
        Assert.Equal(125, _stats.GetSnapshot().TotalSeconds);
        Assert.True(Dirty(SyncModules.ListeningStats));

        await client.SyncAllAsync();
        Assert.Equal(125, _stats.GetSnapshot().TotalSeconds);
        Assert.False(Dirty(SyncModules.ListeningStats));

        // Simulate a server DB restore + rollback where statsEpoch increases while module revision drops to 1.
        _server.Epoch++;
        _server.ResetModuleRevision(SyncModules.ListeningStats, 1, new JsonObject { ["totalSeconds"] = 40 });
        await client.SyncAllAsync();
        Assert.Equal(40, _stats.GetSnapshot().TotalSeconds);
        Assert.Equal(0, _stats.ExportSyncShard()["totalSeconds"]!.GetValue<long>());
    }

    [Fact]
    public async Task ApplySourceMergeHandlesNullOrDuplicateRemoteApisWithoutThrowing()
    {
        using var client = Client();
        _sources.LocalSourcesMutated += () => client.MarkModuleDirty(SyncModules.UserApis);
        _sources.AddOrUpdate("a", "A", "", "//A");
        client.SetModuleEnabled(SyncModules.UserApis, true);
        _server.Put(SyncModules.UserApis, new JsonObject());
        _server.OnPush = (module, sent) =>
        {
            if (module != SyncModules.UserApis) return sent;
            _sources.AddOrUpdate("b", "B", "", "//B");
            return new JsonObject
            {
                ["apis"] = new JsonArray(
                    sent["apis"]![0]!.DeepClone(),
                    new JsonObject { ["id"] = "c", ["name"] = "C1", ["script"] = "//C1" },
                    new JsonObject { ["id"] = "c", ["name"] = "C2", ["script"] = "//C2" },
                    new JsonObject { ["name"] = "MissingId", ["script"] = "//X" }
                ),
            };
        };

        await Pair(client);
        Assert.Null(client.Snapshot.LastError);
        Assert.Equal(["a", "b", "c"], _sources.GetSources().Select(s => s.Id).Order().ToArray());
        Assert.Equal("C2", _sources.GetSources().First(s => s.Id == "c").Name);

        // Also tolerate a malformed merge response where "apis" is omitted/null while a local edit raced.
        _server.OnPush = (module, sent) =>
        {
            if (module != SyncModules.UserApis) return sent;
            _sources.AddOrUpdate("d", "D", "", "//D");
            return new JsonObject { ["apis"] = null };
        };
        await client.SyncAllAsync();
        Assert.Null(client.Snapshot.LastError);
        Assert.Contains("d", _sources.GetSources().Select(s => s.Id));
    }

    [Fact]
    public async Task BackupRestoreSeedsLocalShardWhenUnpairedAndUpdatesTasteProfileImmediately()
    {
        _lists.ToggleFavorite(First);
        _stats.OnPlaybackTick(First, 25_000);
        var sourceProfile = new TasteProfileStore(_storage);
        sourceProfile.DislikeTrack(Second);
        string backup = BackupCodec.ExportAllBackupJson(_storage, _lists, _stats, _settings);

        var targetDir = Directory.CreateTempSubdirectory();
        try
        {
            using var targetStorage = new XmusicStorageEngine(targetDir.FullName);
            var targetLists = new PlaylistRepository(targetStorage);
            var targetStats = new ListeningStatsRepository(targetStorage);
            var targetProfile = new TasteProfileStore(targetStorage);

            BackupCodec.ImportBackupJson(backup, targetStorage, targetLists, targetStats, tasteProfile: targetProfile);
            Assert.Equal(25, targetStats.GetSnapshot().TotalSeconds);
            Assert.Equal(25, targetStats.ExportSyncShard()["totalSeconds"]!.GetValue<long>());
            Assert.True(targetProfile.IsDisliked(Second));

            // Pairing after backup restore must upload the restored 25s shard instead of losing it.
            _server.OnPush = (_, sent) => sent;
            using var targetClient = new XmusicSyncClient(targetStorage, targetLists, targetStats, new InMemorySyncTokenStore(),
                () => _settings, (_, _) => { })
            {
                Http = _http,
                EnableWebSocket = false,
            };
            await Pair(targetClient);
            Assert.Equal(25, _server.LastPosts[SyncModules.ListeningStats]["payload"]!["totalSeconds"]!.GetValue<long>());
            Assert.Equal(25, targetStats.GetSnapshot().TotalSeconds);
        }
        finally
        {
            try { targetDir.Delete(recursive: true); } catch (IOException) { }
        }
    }

    public void Dispose()
    {
        _http.Dispose();
        _storage.Dispose();
        try { _temp.Delete(recursive: true); } catch (IOException) { }
    }

    private sealed class FakeServer : HttpMessageHandler
    {
        private readonly Dictionary<string, (long Rev, JsonObject Payload)> _modules = [];
        public readonly Dictionary<string, JsonObject> LastPosts = [];
        public long Epoch;
        public Func<string, JsonObject, JsonObject> OnPush = (_, payload) => payload;
        public Func<string, Task> BeforeReply = _ => Task.CompletedTask;

        public void Put(string module, JsonObject obj) => _modules[module] = (_modules.GetValueOrDefault(module).Rev + 1, obj);
        public void ResetModuleRevision(string module, long rev, JsonObject obj) => _modules[module] = (rev, obj);

        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken ct)
        {
            string module = request.RequestUri!.Segments.Last();
            if (module == "pair") return Reply(new JsonObject { ["deviceId"] = "pc", ["token"] = "test" });
            if (module == "summary")
            {
                var mods = new JsonObject();
                foreach (var (id, state) in _modules) mods[id] = new JsonObject { ["revision"] = state.Rev };
                return Reply(new JsonObject { ["modules"] = mods, ["statsEpoch"] = Epoch });
            }
            if (request.Method == HttpMethod.Post)
            {
                using var gzip = new GZipStream(await request.Content!.ReadAsStreamAsync(ct), CompressionMode.Decompress);
                var post = (await JsonNode.ParseAsync(gzip, cancellationToken: ct))!.AsObject();
                LastPosts[module] = post;
                Put(module, OnPush(module, post["payload"]!.DeepClone().AsObject()));
            }
            var current = _modules[module];
            await BeforeReply(module);
            return Reply(new JsonObject { ["revision"] = current.Rev, ["merged"] = true,
                ["payload"] = current.Payload.DeepClone(), ["statsEpoch"] = Epoch });
        }

        private static HttpResponseMessage Reply(JsonObject data) => new(HttpStatusCode.OK) { Content = new StringContent(data.ToJsonString()) };
    }
}
