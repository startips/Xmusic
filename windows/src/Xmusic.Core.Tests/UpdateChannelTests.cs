using Velopack;
using Velopack.Locators;
using Xmusic.App.Update;
using Xmusic.Core.Models;
using Xunit;

namespace Xmusic.Core.Tests;

public sealed class UpdateChannelTests : IDisposable
{
    private readonly DirectoryInfo _temp = Directory.CreateTempSubdirectory();
    private readonly Manager _stable;
    private readonly Manager _dev;
    private readonly VelopackUpdateController _controller;

    public UpdateChannelTests()
    {
        _stable = new Manager(_temp.FullName);
        _dev = new Manager(_temp.FullName);
        _controller = new VelopackUpdateController(Path.Combine(_temp.FullName, "prefs.json"),
            (channel, _) => channel == WindowsUpdateChannel.Dev ? _dev : _stable);
        _controller.SetChannel(WindowsUpdateChannel.Stable, false);
    }

    [Fact]
    public async Task PreviousFeedCheckCannotPublishAfterChannelSwitch()
    {
        var stale = new TaskCompletionSource<UpdateInfo?>(TaskCreationOptions.RunContinuationsAsynchronously);
        _stable.Check = () => stale.Task;
        _dev.Check = () => Task.FromResult<UpdateInfo?>(Release("2.0.0-dev.3"));
        var pending = _controller.CheckForUpdatesAsync(userInitiated: true);
        Assert.True(_controller.IsChecking);
        _controller.SetChannel(WindowsUpdateChannel.Dev);
        stale.SetResult(Release("1.2.0"));
        await pending;
        Assert.False(_controller.IsChecking);
        Assert.Equal("2.0.0-dev.3", _controller.AvailableVersion);
        Assert.Null(_controller.LastErrorMessage);
    }

    [Fact]
    public async Task LateDownloadAndProgressAreDiscardedEvenWhenReturningToSameChannel()
    {
        var complete = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        Action<int>? progress = null;
        CancellationToken downloadToken = default;
        _stable.Download = (report, ct) =>
        {
            progress = report;
            downloadToken = ct;
            return complete.Task;
        };
        await _controller.CheckForUpdatesAsync(true);
        var download = _controller.DownloadPendingUpdateAsync(false);
        Assert.True(_controller.IsDownloading);
        progress!(22);
        Assert.Equal(22, _controller.DownloadProgressPercent);
        _controller.SetChannel(WindowsUpdateChannel.Dev);
        Assert.True(downloadToken.IsCancellationRequested);
        _stable.Check = () => Task.FromResult<UpdateInfo?>(Release("1.3.0"));
        _controller.SetChannel(WindowsUpdateChannel.Stable);
        progress(96);
        complete.SetResult();
        await download;
        Assert.False(_controller.IsDownloading);
        Assert.False(_controller.IsDownloadedReady);
        Assert.Equal(0, _controller.DownloadProgressPercent);
        Assert.Equal("1.3.0", _controller.AvailableVersion);
        Assert.Null(_controller.LastErrorMessage);
    }

    [Fact]
    public async Task CompletedAutomaticDownloadRemainsRevocableUntilExit()
    {
        _controller.SetAutoDownloadOnQuit(true);
        await _controller.CheckForUpdatesAsync(false);
        Assert.True(_controller.IsDownloadedReady);
        Assert.Null(_controller.LastErrorMessage);
        _controller.SetChannel(WindowsUpdateChannel.Dev, false);
        Assert.False(_controller.IsDownloadedReady);
        Assert.False(_controller.HasAvailableUpdate);
        _controller.QueueInstallOnQuitIfReady();
        Assert.Null(_controller.LastErrorMessage);
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task ManualDownloadHonorsApplyOnQuitEvenWhenAutoDownloadIsDisabled(bool applyOnQuit)
    {
        _controller.SetAutoDownloadOnQuit(false);
        await _controller.CheckForUpdatesAsync(userInitiated: true);
        Assert.True(_controller.HasAvailableUpdate);
        Assert.False(_controller.IsDownloadedReady);

        await _controller.DownloadPendingUpdateAsync(applyOnQuit);
        Assert.True(_controller.IsDownloadedReady);
        Assert.Null(_controller.LastErrorMessage);

        _controller.QueueInstallOnQuitIfReady();
        // TestVelopackLocator has no Update.exe on disk, so WaitExitThenApplyUpdates throws
        // and records LastErrorMessage if and only if QueueInstallOnQuitIfReady attempted handoff.
        if (applyOnQuit)
        {
            Assert.NotNull(_controller.LastErrorMessage);
        }
        else
        {
            Assert.Null(_controller.LastErrorMessage);
        }
    }

    [Fact]
    public async Task SilentAutoDownloadFailureStaysQuietWhileManualDownloadFailureSurfacesError()
    {
        _stable.Download = (_, _) => Task.FromException(new HttpRequestException("CDN offline"));
        _dev.Download = (_, _) => Task.FromException(new HttpRequestException("GitHub offline"));
        _controller.SetAutoDownloadOnQuit(true);

        // Rebuild controller so fallback also fails cleanly during download
        var failing = new Manager(_temp.FullName)
        {
            Download = (_, _) => Task.FromException(new HttpRequestException("Network down")),
        };
        var ctrl = new VelopackUpdateController(Path.Combine(_temp.FullName, "prefs_err.json"), (_, _) => failing);
        ctrl.SetChannel(WindowsUpdateChannel.Stable, false);
        ctrl.SetAutoDownloadOnQuit(true);

        await ctrl.CheckForUpdatesAsync(userInitiated: false);
        Assert.False(ctrl.IsDownloadedReady);
        Assert.Null(ctrl.LastErrorMessage);

        await ctrl.DownloadPendingUpdateAsync(applyOnQuit: true);
        Assert.False(ctrl.IsDownloadedReady);
        Assert.Contains("Network down", ctrl.LastErrorMessage);
    }

    private static UpdateInfo Release(string version) => new(new VelopackAsset
    {
        Version = SemanticVersion.Parse(version),
        Type = VelopackAssetType.Full,
        FileName = "test.nupkg",
        PackageId = "Xmusic",
    }, false);

    private sealed class Manager(string dir) : UpdateManager("https://updates.example/", locator: new TestVelopackLocator("Xmusic", "1.0.0", dir))
    {
        public Func<Task<UpdateInfo?>> Check = () => Task.FromResult<UpdateInfo?>(Release("1.1.0"));
        public Func<Action<int>?, CancellationToken, Task> Download = (_, _) => Task.CompletedTask;
        public override Task<UpdateInfo?> CheckForUpdatesAsync() => Check();
        public override Task DownloadUpdatesAsync(UpdateInfo updates, Action<int>? progress = null, CancellationToken cancelToken = default)
            => Download(progress, cancelToken);
    }

    public void Dispose() => _temp.Delete(recursive: true);
}
